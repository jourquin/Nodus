/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.compute.results;

import static edu.uclouvain.core.nodus.compute.results.DetailedPathSelection.field;

import com.bbn.openmap.Environment;
import com.bbn.openmap.layer.shape.jung.JungVirtualLink;
import com.bbn.openmap.layer.shape.jung.JungVirtualNode;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.costs.VehiclesParser;
import edu.uclouvain.core.nodus.compute.virtual.VirtualLink;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.MessageFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Reconstructs path traversals from the saved movements and the virtual-network topology. */
public final class DetailedPathVirtualNetwork {
  private static final I18n i18n = Environment.getI18n();
  private static final int QUERY_BATCH_SIZE = 250;

  private DetailedPathVirtualNetwork() {}

  /**
   * Reads the scoped virtual links at a real node or link, aggregating across the selected routes
   * and periods. A scoped unit cost is available when the assignment records an unambiguous cost
   * for every contributing traversal.
   *
   * @param project the project that owns the results
   * @param selection routes selected by the current map display
   * @param node whether the inspected object is a real node
   * @param objectId the real node or link ID
   * @return virtual links with path quantities and vehicle counts
   * @throws SQLException if saved results cannot identify the traversals at this object
   * @throws IOException if the scenario's vehicle characteristics cannot be read
   */
  public static List<JungVirtualLink> read(
      NodusProject project, DetailedPathSelection selection, boolean node, int objectId)
      throws SQLException, IOException {
    Set<Integer> ids = selection.pathIds();
    if (ids == null) {
      throw new SQLException(
          i18n.get(
              DetailedPathVirtualNetwork.class,
              "Path_id_required",
              "Include the saved PATHIDX column after the first five columns in the path query."));
    }
    if (ids.isEmpty()) {
      return Collections.emptyList();
    }
    int scenario = selection.getScenario();
    Map<String, Total> totals = new LinkedHashMap<>();
    Connection connection = project.getMainJDBCConnection();
    try (Statement statement = connection.createStatement()) {
      Map<Integer, Route> routes = readRoutes(project, scenario, statement, ids);
      Map<Integer, List<Route>> routesByGroup = new LinkedHashMap<>();
      for (Route route : routes.values()) {
        routesByGroup.computeIfAbsent(route.group, group -> new ArrayList<>()).add(route);
      }

      String networkTable =
          project.getLocalProperty(
                  NodusC.PROP_VNET_TABLE,
                  project.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_VNET)
              + scenario;
      boolean hasType = JDBCUtils.hasField(networkTable, NodusC.DBF_VIRTUAL_LINK_TYPE);
      VehiclesParser vehicles =
          LinkResults.loadVehiclesParser(
              scenario, LinkResults.getCostFunctionsFileName(project, scenario));
      if (vehicles == null) {
        throw new IOException(
            i18n.get(
                DetailedPathVirtualNetwork.class,
                "Invalid_vehicles",
                "The scenario's vehicle characteristics could not be loaded."));
      }
      for (Map.Entry<Integer, List<Route>> group : routesByGroup.entrySet()) {
        Set<Integer> groupLinks = new TreeSet<>();
        for (Route route : group.getValue()) {
          groupLinks.addAll(route.realLinks);
        }
        Map<String, Arc> arcs =
            readArcs(project, statement, networkTable, hasType, group.getKey(), groupLinks);
        Map<String, List<Arc>> outgoing = new HashMap<>();
        Set<Integer> linksAtObject = new TreeSet<>();
        for (Arc arc : arcs.values()) {
          outgoing.computeIfAbsent(arc.begin.toString(), key -> new ArrayList<>()).add(arc);
          if (node) {
            if (Math.abs(arc.begin.getNode()) == objectId) {
              linksAtObject.add(arc.begin.getLink());
            }
            if (Math.abs(arc.end.getNode()) == objectId) {
              linksAtObject.add(arc.end.getLink());
            }
          }
        }
        if (!node) {
          linksAtObject.add(objectId);
        }
        for (Route route : group.getValue()) {
          boolean touchesObject =
              (node && (route.origin == objectId || route.destination == objectId))
                  || !Collections.disjoint(route.realLinks, linksAtObject);
          if (touchesObject) {
            for (Map.Entry<Arc, Integer> entry :
                route.traversalsAt(outgoing, node, objectId).entrySet()) {
              Arc arc = entry.getKey();
              Total total = totals.computeIfAbsent(arc.key, key -> new Total(arc));
              total.add(arc, route, entry.getValue(), vehicles);
            }
          }
        }
      }
    }
    return totals.values().stream().map(Total::toVirtualLink).collect(Collectors.toList());
  }

  private static Map<Integer, Route> readRoutes(
      NodusProject project, int scenario, Statement statement, Set<Integer> ids)
      throws SQLException {
    String header = field(DetailedPathSelection.pathTable(project, scenario, NodusC.SUFFIX_HEADER));
    String detail = field(DetailedPathSelection.pathTable(project, scenario, NodusC.SUFFIX_DETAIL));
    String path = field(NodusC.DBF_PATH_INDEX);
    String group = field(NodusC.DBF_GROUP);
    String origin = field(NodusC.DBF_ORIGIN);
    String destination = field(NodusC.DBF_DESTINATION);
    String qty = field(NodusC.DBF_QUANTITY);
    String unload = field(NodusC.DBF_ULMODE);
    Map<Integer, Route> routes = new LinkedHashMap<>();
    for (String batch : batches(ids)) {
      // A dynamic assignment can write a header for each leg of the same route.
      String descriptors = String.join(", ", path, group, origin, destination, qty);
      try (ResultSet rows =
          statement.executeQuery(
              "SELECT "
                  + descriptors
                  + ", MAX("
                  + unload
                  + ") FROM "
                  + header
                  + " WHERE "
                  + path
                  + " IN ("
                  + batch
                  + ") GROUP BY "
                  + descriptors)) {
        while (rows.next()) {
          Route route = new Route(rows);
          if (routes.putIfAbsent(route.id, route) != null) {
            throw unresolved(route.id);
          }
        }
      }
      try (ResultSet rows =
          statement.executeQuery(
              "SELECT "
                  + String.join(
                      ", ",
                      path,
                      field(NodusC.DBF_LINK),
                      field(NodusC.DBF_MODE),
                      field(NodusC.DBF_MEANS))
                  + " FROM "
                  + detail
                  + " WHERE "
                  + path
                  + " IN ("
                  + batch
                  + ")")) {
        while (rows.next()) {
          Route route = routes.get(rows.getInt(1));
          if (route == null) {
            throw unresolved(rows.getInt(1));
          }
          int link = rows.getInt(2);
          route.realLinks.add(Math.abs(link));
          route.movements.merge(movementKey(link, rows.getInt(3), rows.getInt(4)), 1, Integer::sum);
          route.length++;
        }
      }
    }
    for (int id : ids) {
      if (!routes.containsKey(id) || routes.get(id).length == 0) {
        throw unresolved(id);
      }
    }
    return routes;
  }

  private static Map<String, Arc> readArcs(
      NodusProject project,
      Statement statement,
      String table,
      boolean hasType,
      int group,
      Set<Integer> links)
      throws SQLException {
    String link1 = field(NodusC.DBF_LINK1);
    String link2 = field(NodusC.DBF_LINK2);
    String descriptors =
        String.join(
            ", ",
            field(NodusC.DBF_NODE1),
            link1,
            field(NodusC.DBF_MODE1),
            field(NodusC.DBF_MEANS1),
            field(NodusC.DBF_SERVICE1),
            field(NodusC.DBF_NODE2),
            link2,
            field(NodusC.DBF_MODE2),
            field(NodusC.DBF_MEANS2),
            field(NodusC.DBF_SERVICE2));
    String type = hasType ? field(NodusC.DBF_VIRTUAL_LINK_TYPE) : "-1";
    Map<String, Arc> arcs = new LinkedHashMap<>();
    for (String batch : batches(links)) {
      String sql =
          "SELECT DISTINCT "
              + descriptors
              + ", "
              + type
              + ", "
              + field(NodusC.DBF_UNITCOST + group)
              + " FROM "
              + field(table)
              + " WHERE "
              + field(NodusC.DBF_QUANTITY + group)
              + " > 0 AND ("
              + link1
              + " IN ("
              + batch
              + ") OR "
              + link2
              + " IN ("
              + batch
              + "))";
      try (ResultSet rows = statement.executeQuery(sql)) {
        while (rows.next()) {
          Arc arc = new Arc(project, rows);
          Arc existing = arcs.putIfAbsent(arc.key, arc);
          if (existing != null && !Objects.equals(existing.cost, arc.cost)) {
            // Detail rows have no traversal period. A varying cost cannot be attributed safely.
            existing.cost = null;
          }
        }
      }
    }
    return arcs;
  }

  private static List<String> batches(Set<Integer> values) {
    List<Integer> sorted = new ArrayList<>(new TreeSet<>(values));
    List<String> batches = new ArrayList<>();
    for (int from = 0; from < sorted.size(); from += QUERY_BATCH_SIZE) {
      batches.add(
          sorted
              .subList(from, Math.min(from + QUERY_BATCH_SIZE, sorted.size()))
              .stream()
              .map(String::valueOf)
              .collect(Collectors.joining(", ")));
    }
    return batches;
  }

  private static String movementKey(int signedLink, int mode, int means) {
    return signedLink + ":" + mode + ":" + means;
  }

  private static SQLException unresolved(int pathId) {
    return new SQLException(
        MessageFormat.format(
            i18n.get(
                DetailedPathVirtualNetwork.class,
                "Unresolved_path",
                "The saved data cannot identify the virtual links at this object for path {0}."),
            Integer.toString(pathId)));
  }

  private static final class Arc {
    final JungVirtualNode begin;
    final JungVirtualNode end;
    final String key;
    final int type;
    final String movement;
    Double cost;

    Arc(NodusProject project, ResultSet rows) throws SQLException {
      begin = virtualNode(rows, 1);
      end = virtualNode(rows, 6);
      int savedType = rows.getInt(11);
      if (savedType < VirtualLink.TYPE_MOVE || savedType > VirtualLink.TYPE_STOP) {
        savedType = JungVirtualLink.inferType(begin, end);
        if (savedType == VirtualLink.TYPE_TRANSIT
            && begin.getService() > 0
            && project
                .getServiceHandler()
                .isNodeStopService(Math.abs(begin.getNode()), begin.getService())) {
          savedType = VirtualLink.TYPE_STOP;
        }
      }
      type = savedType;
      key = begin + "#" + end + "#" + type;
      if (type == VirtualLink.TYPE_MOVE) {
        int direction = Math.abs(begin.getNode()) > Math.abs(end.getNode()) ? -1 : 1;
        movement = movementKey(direction * begin.getLink(), begin.getMode(), begin.getMeans());
      } else {
        movement = null;
      }
      cost = rows.getDouble(12);
      if (rows.wasNull()) {
        cost = null;
      }
    }

    private static JungVirtualNode virtualNode(ResultSet rows, int column) throws SQLException {
      return new JungVirtualNode(
          rows.getInt(column),
          rows.getInt(column + 1),
          rows.getByte(column + 2),
          rows.getByte(column + 3),
          rows.getInt(column + 4));
    }

    boolean isAt(boolean node, int objectId) {
      return node
          ? Math.abs(begin.getNode()) == objectId && Math.abs(end.getNode()) == objectId
          : type == VirtualLink.TYPE_MOVE
              && begin.getLink() == objectId
              && end.getLink() == objectId;
    }
  }

  private static final class Route {
    final int id;
    final int group;
    final int origin;
    final int destination;
    final double quantity;
    final boolean unloads;
    final Map<String, Integer> movements = new HashMap<>();
    final Set<Integer> realLinks = new TreeSet<>();
    int length;

    Route(ResultSet rows) throws SQLException {
      id = rows.getInt(1);
      group = rows.getInt(2);
      origin = rows.getInt(3);
      destination = rows.getInt(4);
      quantity = ResultDisplay.value(rows, 5);
      unloads = rows.getInt(6) > 0;
    }

    /**
     * Saved movement rows have no order or service ID. Follow compatible virtual links from the
     * origin, consuming exactly the saved occurrences. Accept a result only when all compatible
     * walks agree about the virtual links used at the inspected object.
     */
    Map<Arc, Integer> traversalsAt(Map<String, List<Arc>> outgoing, boolean node, int objectId)
        throws SQLException {
      String start = new JungVirtualNode(-origin, 0, (byte) 0, (byte) 0, 0).toString();
      String end = new JungVirtualNode(destination, 0, (byte) 0, (byte) 0, 0).toString();
      Deque<Iterator<Arc>> choices = new ArrayDeque<>();
      choices.push(outgoing.getOrDefault(start, Collections.emptyList()).iterator());
      Deque<Arc> traversed = new ArrayDeque<>();
      Map<String, Integer> available = new HashMap<>(movements);
      Map<Arc, Integer> atObject = new LinkedHashMap<>();
      Map<Arc, Integer> solution = null;
      int remaining = length;
      // Bound the search when the saved descriptors admit many alternative service sequences.
      long attempts = 0;
      long searchLimit = Math.max(100_000L, 100L * length);
      while (!choices.isEmpty()) {
        Iterator<Arc> next = choices.peek();
        if (!next.hasNext()) {
          choices.pop();
          if (!traversed.isEmpty()) {
            Arc undone = traversed.pop();
            if (undone.movement != null) {
              available.merge(undone.movement, 1, Integer::sum);
              remaining++;
            }
            if (undone.isAt(node, objectId)) {
              atObject.compute(undone, (arc, count) -> count == 1 ? null : count - 1);
            }
          }
          continue;
        }
        if (++attempts > searchLimit) {
          throw unresolved(id);
        }
        Arc arc = next.next();
        String target = arc.end.toString();
        if (traversed.size() >= 2L * length + 1
            || (arc.type == VirtualLink.TYPE_UNLOAD
                && (!unloads || remaining != 0 || !end.equals(target)))) {
          continue;
        }
        if (arc.movement != null) {
          int count = available.getOrDefault(arc.movement, 0);
          if (count == 0) {
            continue;
          }
          available.put(arc.movement, count - 1);
          remaining--;
        }
        traversed.push(arc);
        if (arc.isAt(node, objectId)) {
          atObject.merge(arc, 1, Integer::sum);
        }
        boolean finished =
            arc.type == VirtualLink.TYPE_UNLOAD
                || (!unloads && remaining == 0 && arc.movement != null);
        if (finished) {
          if (solution != null && !solution.equals(atObject)) {
            throw unresolved(id);
          }
          if (solution == null) {
            solution = new LinkedHashMap<>(atObject);
          }
          choices.push(Collections.emptyIterator());
        } else {
          choices.push(outgoing.getOrDefault(target, Collections.emptyList()).iterator());
        }
      }
      if (solution == null) {
        throw unresolved(id);
      }
      return solution;
    }
  }

  private static final class Total {
    final Arc link;
    double quantity;
    double vehicles;
    double weightedCost;
    boolean costAvailable = true;

    Total(Arc link) {
      this.link = link;
    }

    void add(Arc arc, Route route, int occurrences, VehiclesParser parser) {
      double volume = occurrences * route.quantity;
      quantity += volume;
      if (arc.cost == null) {
        costAvailable = false;
      } else {
        weightedCost += volume * arc.cost;
      }
      switch (arc.type) {
        case VirtualLink.TYPE_MOVE:
        case VirtualLink.TYPE_TRANSIT:
        case VirtualLink.TYPE_LOAD:
        case VirtualLink.TYPE_UNLOAD:
          JungVirtualNode vehicle = arc.type == VirtualLink.TYPE_LOAD ? arc.end : arc.begin;
          double load = parser.getAverageLoad(route.group, vehicle.getMode(), vehicle.getMeans());
          vehicles +=
              occurrences
                  * Math.copySign(Math.ceil(Math.abs(route.quantity) / load), route.quantity);
          break;
        default:
          break;
      }
    }

    JungVirtualLink toVirtualLink() {
      return new JungVirtualLink(
          link.begin,
          link.end,
          quantity,
          costAvailable && quantity != 0 ? weightedCost / quantity : Double.NaN,
          vehicles,
          0,
          link.type);
    }
  }
}
