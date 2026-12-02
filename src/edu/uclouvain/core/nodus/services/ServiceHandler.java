/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 *
 * <p>Center for Operations Research and Econometrics (CORE)
 *
 * <p>http://www.uclouvain.be
 *
 * <p>This file is part of Nodus.
 *
 * <p>Nodus is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * <p>This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * <p>You should have received a copy of the GNU General Public License along with this program. If
 * not, see http://www.gnu.org/licenses/.
 */

package edu.uclouvain.core.nodus.services;

import com.bbn.openmap.Environment;
import com.bbn.openmap.event.NavMouseMode;
import com.bbn.openmap.event.SelectMouseMode;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.omGraphics.OMPoint;
import com.bbn.openmap.omGraphics.OMPoly;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.assign.shortestpath.AdjacencyNode;
import edu.uclouvain.core.nodus.compute.assign.shortestpath.BinaryHeapDijkstra;
import edu.uclouvain.core.nodus.compute.real.RealLink;
import edu.uclouvain.core.nodus.compute.real.RealLinkInitializer;
import edu.uclouvain.core.nodus.compute.virtual.VirtualLink;
import edu.uclouvain.core.nodus.compute.virtual.VirtualNode;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.services.gui.ServicesDlg;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Paint;
import java.awt.Stroke;
import java.awt.event.MouseEvent;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import javax.swing.JOptionPane;

/**
 * This class manages the editing process for services.
 *
 * @author Galina Iassinovskaia and Bart Jourquin
 */
public class ServiceHandler {

  private static I18n i18n = Environment.getI18n();

  private static final int TYPE_LINK = 1;
  private static final int TYPE_NODE = 0;

  private static final float SHORTEST_PATH_NODE_PICK_DISTANCE = 12.0f;

  /** Current service to edit. */
  private TransportService currentService;

  private ServicesDlg serviceEditorDlg;

  private Connection jdbcConnection;

  private NodusEsriLayer[] linkLayer;

  private boolean listening = false;

  boolean mustBeSaved = false;

  private NodusEsriLayer[] nodeLayer;

  private NodusProject nodusProject;

  private String servicesHeaderTableName;

  private String servicesLinksTableName;

  /** Visibility state of link graphics hidden by the line-view mode. */
  private Map<OMGraphic, Boolean> lineViewGraphicVisibility = new HashMap<>();

  /** Layers touched by the service map filters. */
  private Set<NodusEsriLayer> lineViewLayers = new HashSet<>();

  /** Original visibility of layers affected by the irrelevant-layer filter. */
  private Map<NodusEsriLayer, Boolean> lineViewLayerVisibility = new HashMap<>();

  /** Services ordered by name and indexed by numeric ID. */
  private ServiceRegistry services = new ServiceRegistry();

  /** Highest concrete means supported over every link of each service. */
  private Map<Integer, Integer> serviceMaximumMeans = new HashMap<>();

  /** Ordered service-link occurrences grouped by physical link ID. */
  private Map<Integer, LinkedList<ServiceLinkOccurrence>> serviceLinkOccurrencesForVirtualNetwork =
      new HashMap<>();

  private String serviceStopsTableName;

  /** True when service editing expects origin/destination node clicks instead of link clicks. */
  private boolean shortestPathSelectionEnabled = false;

  /** Ordered nodes selected while creating a shortest-path service line. */
  private LinkedList<Integer> shortestPathNodeIds = new LinkedList<>();

  /** Physical link that can be used while computing a service path. */
  private static class ServicePathEdge {

    int node1;
    int node2;
    int layerIndex;
    int rowIndex;
    RealLink realLink;
    double weight;

    ServicePathEdge(
        int node1, int node2, int layerIndex, int rowIndex, RealLink realLink, double weight) {
      this.node1 = node1;
      this.node2 = node2;
      this.layerIndex = layerIndex;
      this.rowIndex = rowIndex;
      this.realLink = realLink;
      this.weight = weight;
    }
  }

  /** Dense adjacency graph passed to the shortest-path implementation. */
  private static class ServicePathGraph {

    AdjacencyNode[] graph;
    Map<Integer, Integer> nodeToGraphIndex;

    ServicePathGraph(AdjacencyNode[] graph, Map<Integer, Integer> nodeToGraphIndex) {
      this.graph = graph;
      this.nodeToGraphIndex = nodeToGraphIndex;
    }
  }

  /** Undirected real link endpoints used while validating service-line topology. */
  private static class ServiceEdgeKey {

    int node1;
    int node2;

    ServiceEdgeKey(int firstNode, int secondNode) {
      node1 = Math.min(firstNode, secondNode);
      node2 = Math.max(firstNode, secondNode);
    }

    @Override
    public boolean equals(Object other) {
      if (!(other instanceof ServiceEdgeKey)) {
        return false;
      }
      ServiceEdgeKey otherKey = (ServiceEdgeKey) other;
      return node1 == otherKey.node1 && node2 == otherKey.node2;
    }

    @Override
    public int hashCode() {
      return 31 * node1 + node2;
    }
  }

  /** One occurrence of a physical link in an ordered service route. */
  public static final class ServiceLinkOccurrence {

    private final int pathIndex;
    private final int routeEndNodeId;
    private final int serviceId;

    ServiceLinkOccurrence(int serviceId, int pathIndex, int routeEndNodeId) {
      this.serviceId = serviceId;
      this.pathIndex = pathIndex;
      this.routeEndNodeId = routeEndNodeId;
    }

    /**
     * Returns the zero-based position of this link in the service route.
     *
     * @return The route position.
     */
    public int getPathIndex() {
      return pathIndex;
    }

    /**
     * Returns the node reached after this link in the stored route direction.
     *
     * @return The route-end node ID.
     */
    public int getRouteEndNodeId() {
      return routeEndNodeId;
    }

    /**
     * Returns the numeric service ID.
     *
     * @return The service ID.
     */
    public int getServiceId() {
      return serviceId;
    }
  }

  /**
   * Creates a new ServiceHandler.
   *
   * @param nodusProject A Nodus project.
   */
  public ServiceHandler(NodusProject nodusProject) {
    this(nodusProject, true);
  }

  /**
   * Loads services with an optional desktop editor.
   * When the editor is disabled, only the service data methods should be used.
   *
   * @param nodusProject A Nodus project.
   * @param withGUI Whether to create the service editor for interactive use.
   */
  public ServiceHandler(NodusProject nodusProject, boolean withGUI) {
    this.nodusProject = nodusProject;

    linkLayer = nodusProject.getLinkLayers();
    nodeLayer = nodusProject.getNodeLayers();

    refreshTableNames();

    // Load the stored services
    loadService();

    // Prepare the GUI
    if (withGUI) {
      serviceEditorDlg = new ServicesDlg(this);
    }
  }

  /** Updates storage names after a project prefix change while retaining the service draft. */
  public void refreshTableNames() {
    String defaultName =
        nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_SERVICES;
    String name = nodusProject.getLocalProperty(NodusC.PROP_SERVICES_TABLE_PREFIX, defaultName);
    servicesHeaderTableName = JDBCUtils.getCompliantIdentifier(name + NodusC.SUFFIX_HEADER);
    servicesLinksTableName = JDBCUtils.getCompliantIdentifier(name + NodusC.SUFFIX_SERVICES_LINKS);
    serviceStopsTableName = JDBCUtils.getCompliantIdentifier(name + NodusC.SUFFIX_SERVICES_STOPS);
  }

  /**
   * Adds or removes a link to the service.
   *
   * @param omg The link to add or remove. Must be an OMPoly
   * @param record The DBF Record attached to the link.
   * @return True on success
   */
  public boolean addOrRemoveLink(OMGraphic omg, List<Object> record) {
    return addOrRemoveLink(omg, record, null);
  }

  /**
   * Adds or removes a link to the service.
   *
   * @param omg The link to add or remove. Must be an OMPoly
   * @param record The DBF Record attached to the link.
   * @param mouseEvent Mouse event that selected the graphic.
   * @return True on success
   */
  public boolean addOrRemoveLink(OMGraphic omg, List<Object> record, MouseEvent mouseEvent) {

    if (shortestPathSelectionEnabled) {
      return addShortestPathNode(omg, mouseEvent);
    }

    // Only polylines can be taken into account
    if (!(omg instanceof OMPoly)) {
      logServiceLineEdit(
          "Log_Selected_graphic_not_link",
          "Selected graphic cannot be added because it is not a link");
      return false;
    }

    // All the chunks must belong to the same mode
    int linkId = getLinkId(record);
    int mode = JDBCUtils.getInt(record.get(NodusC.DBF_IDX_MODE));
    int means = JDBCUtils.getInt(record.get(NodusC.DBF_IDX_MEANS));

    if (currentService.getNbLinks() == 0) {
      currentService.setMode((byte) JDBCUtils.getInt(record.get(NodusC.DBF_IDX_MODE)));
    } else {
      if (JDBCUtils.getInt(record.get(NodusC.DBF_IDX_MODE)) != currentService.getMode()) {
        logServiceLineEdit(
            "Log_Mode_mismatch",
            "{0} cannot be added because its mode {1} differs from the service line mode {2}",
            formatLink(linkId),
            formatIdentifier(mode),
            formatIdentifier(currentService.getMode()));
        return false;
      }
    }

    int node1 = JDBCUtils.getInt(record.get(NodusC.DBF_IDX_NODE1));
    int node2 = JDBCUtils.getInt(record.get(NodusC.DBF_IDX_NODE2));

    int n1 = getNbOccurences(node1);
    int n2 = getNbOccurences(node2);

    /* Add or remove chunk */
    if (currentService.contains(omg)) {
      if (currentService.getNbLinks() > 1 && n1 > 1 && n2 > 1) {
        logServiceLineEdit(
            "Log_Link_inside_line",
            "{0} cannot be removed because it is inside the current service line",
            formatLink(linkId));
        return false;
      }
      omg.deselect();
      currentService.removeChunk(omg);
      removeUnusedStops();
      logServiceLineEdit("Log_Link_removed", "{0} removed from line", formatLink(linkId));
    } else {

      if (currentService.getNbLinks() == 0) {
        if (!isValidServiceEndpoint(node1) && !isValidServiceEndpoint(node2)) {
          logServiceLineEdit(
              "Log_First_link_requires_operations",
              "{0} cannot be added because the first link of a line must be connected to a node"
                  + " with operations",
              formatLink(linkId));
          return false;
        }
        currentService.addChunk(omg);
        addStopNode(n1, node1);
        addStopNode(n2, node2);
        logServiceLineEdit("Log_Link_added", "{0} added to line", formatLink(linkId));
      } else {
        if (n1 > 0 && n2 > 0) {
          logServiceLineEdit(
              "Log_Both_end_nodes_in_line",
              "{0} cannot be added because both end nodes already belong to the service line",
              formatLink(linkId));
          return false;
        }

        int[] routeNodes = getOrderedServiceRouteNodes(currentService);
        int routeStartNode = routeNodes == null ? -1 : routeNodes[0];
        int routeEndNode = routeNodes == null ? -1 : routeNodes[routeNodes.length - 1];
        boolean connectsToRouteStart = node1 == routeStartNode || node2 == routeStartNode;
        boolean connectsToRouteEnd = node1 == routeEndNode || node2 == routeEndNode;

        if (connectsToRouteStart || connectsToRouteEnd) {
          if (connectsToRouteStart) {
            currentService.addFirstChunk(omg);
          } else {
            currentService.addChunk(omg);
          }
          addStopNode(n1, node1);
          addStopNode(n2, node2);
          logServiceLineEdit("Log_Link_added", "{0} added to line", formatLink(linkId));
        } else {
          logServiceLineEdit(
              "Log_Not_connected_to_one_end",
              "{0} cannot be added because it is not connected to an end of the current service"
                  + " route",
              formatLink(linkId));
          return false;
        }
      }
    }
    serviceEditorDlg.loadModeMeans((byte) mode, (byte) means);
    repaintLinkLayers();
    paintService(true);

    mustBeSaved = true;
    if (serviceEditorDlg != null) {
      serviceEditorDlg.markServicesChanged();
    }
    return true;
  }

  /**
   * Adds a node while creating a service line from a computed shortest path.
   *
   * @param omg The selected graphic. Must be a node.
   * @return True when the selection was handled.
   */
  private boolean addShortestPathNode(OMGraphic omg, MouseEvent mouseEvent) {
    Integer selectedNodeId = getShortestPathSelectedNodeId(omg, mouseEvent);
    if (selectedNodeId == null) {
      logServiceLineEdit(
          "Log_Shortest_path_select_node",
          "Select origin and destination nodes while shortest-path service creation is active");
      return false;
    }

    int mode = serviceEditorDlg == null ? Integer.MIN_VALUE : serviceEditorDlg.getEditorMode();
    int means = serviceEditorDlg == null ? Integer.MIN_VALUE : serviceEditorDlg.getEditorMeans();
    if (mode == Integer.MIN_VALUE || means == Integer.MIN_VALUE) {
      if (serviceEditorDlg != null) {
        serviceEditorDlg.showShortestPathModeMeansRequired();
      }
      logServiceLineEdit(
          "Log_Shortest_path_error",
          "{0}",
          i18n.get(
              ServiceHandler.class,
              "Shortest_path_invalid_mode_means",
              "Enter a valid mode and means before selecting the destination node"));
      return false;
    }

    int nodeId = selectedNodeId.intValue();
    if (shortestPathNodeIds.isEmpty() && !isValidServiceEndpoint(nodeId)) {
      showShortestPathError(
          MessageFormat.format(
              i18n.get(
                  ServiceHandler.class,
                  "Shortest_path_invalid_endpoint",
                  "Node {0} does not allow service endpoint operations"),
              formatIdentifier(nodeId)));
      return false;
    }

    if (!isNodeConnectedToServiceModeMeans(nodeId, mode, means)) {
      showShortestPathError(
          MessageFormat.format(
              i18n.get(
                  ServiceHandler.class,
                  "Shortest_path_node_not_connected",
                  "Node {0} cannot be selected because it is not connected to any enabled link"
                      + " supporting mode {1}, means {2}"),
              formatIdentifier(nodeId),
              formatIdentifier(mode),
              formatIdentifier(means)));
      return false;
    }

    Integer nodeIdValue = Integer.valueOf(nodeId);
    if (shortestPathNodeIds.contains(nodeIdValue)) {
      if (serviceEditorDlg != null) {
        serviceEditorDlg.showShortestPathRouteNodes(shortestPathNodeIds);
      }
      return true;
    }

    shortestPathNodeIds.add(nodeIdValue);
    if (serviceEditorDlg != null) {
      serviceEditorDlg.showShortestPathRouteNodes(shortestPathNodeIds);
    }
    logServiceLineEdit(
        "Log_Shortest_path_node_selected", "Node {0} selected", formatIdentifier(nodeId));
    return true;
  }

  /**
   * Computes the current shortest-path route selection and replaces the edited service path.
   *
   * @return True if the shortest-path service line was computed.
   */
  public boolean computeShortestPathSelection() {
    int mode = serviceEditorDlg == null ? Integer.MIN_VALUE : serviceEditorDlg.getEditorMode();
    int means = serviceEditorDlg == null ? Integer.MIN_VALUE : serviceEditorDlg.getEditorMeans();
    if (mode == Integer.MIN_VALUE || means == Integer.MIN_VALUE) {
      if (serviceEditorDlg != null) {
        serviceEditorDlg.showShortestPathModeMeansRequired();
      }
      logServiceLineEdit(
          "Log_Shortest_path_error",
          "{0}",
          i18n.get(
              ServiceHandler.class,
              "Shortest_path_invalid_mode_means",
              "Enter a valid mode and means before computing the service line"));
      return false;
    }
    if (shortestPathNodeIds.size() < 2) {
      if (serviceEditorDlg != null) {
        serviceEditorDlg.showShortestPathRouteNodes(shortestPathNodeIds);
      }
      logServiceLineEdit(
          "Log_Shortest_path_error",
          "{0}",
          i18n.get(
              ServiceHandler.class,
              "Shortest_path_not_enough_nodes",
              "Select at least an origin and a destination node"));
      return false;
    }

    int originNodeId = shortestPathNodeIds.getFirst().intValue();
    int destinationNodeId = shortestPathNodeIds.getLast().intValue();
    String routeNodeIds = formatRouteNodeIds(shortestPathNodeIds);
    boolean hasRouteWaypoints = shortestPathNodeIds.size() > 2;
    try {
      LinkedList<Integer> linkIds = findShortestServicePath(shortestPathNodeIds, mode, means);
      replaceCurrentServicePath(linkIds, shortestPathNodeIds, mode, means);
      shortestPathNodeIds.clear();
      if (serviceEditorDlg != null) {
        serviceEditorDlg.showShortestPathComputed(originNodeId, destinationNodeId);
        serviceEditorDlg.markServicesChanged();
      }
      if (hasRouteWaypoints) {
        logServiceLineEdit(
            "Log_Shortest_path_route_computed",
            "Shortest path computed through nodes {0}",
            routeNodeIds);
      } else {
        logServiceLineEdit(
            "Log_Shortest_path_computed",
            "Shortest path computed from node {0} to node {1}",
            formatIdentifier(originNodeId),
            formatIdentifier(destinationNodeId));
      }
      return true;
    } catch (Exception ex) {
      showShortestPathError(ex.getMessage());
      return false;
    }
  }

  /**
   * Adds a services list to the given link.
   *
   * @param servicesList The list of services to associate to a link.
   * @param linkId The ID of the link the services list must be associated to.
   */
  public void addServicesToLink(int linkId, LinkedList<String> servicesList) {
    OMGraphic omglink = getOMGraphic(linkId, TYPE_LINK);

    Iterator<String> it = servicesList.iterator();
    while (it.hasNext()) {
      String serviceName = it.next();
      TransportService s = services.get(serviceName);
      s.addChunk(omglink);
    }
  }

  /**
   * Replaces each occurrence of a split physical link, preserving service route order.
   *
   * @param original Original graphic, no longer in its layer.
   * @param firstId ID of the retained link from the original origin to the inserted node.
   * @param secondId ID of the new link from the inserted node to the original destination.
   * @param origin Original origin node ID.
   * @param destination Original destination node ID.
   */
  public void splitServiceLink(
      OMGraphic original, int firstId, int secondId, int origin, int destination) {
    final OMGraphic first = getOMGraphic(firstId, TYPE_LINK);
    final OMGraphic second = getOMGraphic(secondId, TYPE_LINK);
    for (TransportService service : services.values()) {
      if (!service.contains(original)) {
        continue;
      }
      final LinkedList<OMGraphic> route = service.getLinks();
      int[][] endpoints = new int[route.size()][];
      boolean valid = true;
      for (int i = 0; i < route.size(); i++) {
        endpoints[i] = route.get(i) == original
            ? new int[] {origin, destination} : getLinkEndpointNodeIds(route.get(i));
        valid &= endpoints[i] != null;
      }
      int[] walk = null;
      if (valid) {
        walk = buildRouteNodes(endpoints, endpoints[0][0]);
        if (walk == null) {
          walk = buildRouteNodes(endpoints, endpoints[0][1]);
        }
      }
      final LinkedList<OMGraphic> replacement = new LinkedList<>();
      for (int i = 0; i < route.size(); i++) {
        if (route.get(i) == original) {
          boolean reverse = walk != null && walk[i] == destination;
          replacement.add(reverse ? second : first);
          replacement.add(reverse ? first : second);
        } else {
          replacement.add(route.get(i));
        }
      }
      route.clear();
      route.addAll(replacement);
      mustBeSaved();
    }
  }

  /** Adds a stop node to the service. */
  private void addStopNode(int occurences, int nodeId) {
    if (occurences < 1) {
      if (isValidServiceEndpoint(nodeId) && !currentService.contains(nodeId)) {
        currentService.addStop(nodeId);
      }
    }
  }

  /** Formats and prints a service line edit message for the terminal. */
  private void logServiceLineEdit(String key, String defaultPattern, Object... args) {
    String message =
        MessageFormat.format(i18n.get(ServiceHandler.class, key, defaultPattern), args);
    System.out.println(
        MessageFormat.format(
            i18n.get(ServiceHandler.class, "Log_Prefix", "[Services] {0}"), message));
  }

  /** Returns the link ID stored in a DBF record. */
  private int getLinkId(List<Object> record) {
    return JDBCUtils.getInt(record.get(NodusC.DBF_IDX_NUM));
  }

  /** Formats a link ID for service line edit messages. */
  private String formatLink(int linkId) {
    if (linkId == Integer.MIN_VALUE) {
      return i18n.get(ServiceHandler.class, "Log_Unknown_link", "Link <unknown>");
    }
    return MessageFormat.format(
        i18n.get(ServiceHandler.class, "Log_Link", "Link {0}"), formatIdentifier(linkId));
  }

  /** Formats an identifier without locale-specific grouping separators. */
  private String formatIdentifier(int identifier) {
    return Integer.toString(identifier);
  }

  /** Formats an ordered route node list for service log messages. */
  private String formatRouteNodeIds(List<Integer> routeNodeIds) {
    StringBuilder buffer = new StringBuilder();
    for (Integer nodeId : routeNodeIds) {
      if (buffer.length() > 0) {
        buffer.append(" -> ");
      }
      buffer.append(formatIdentifier(nodeId.intValue()));
    }
    return buffer.toString();
  }

  /** Notify that the service needs to be saved. */
  public void mustBeSaved() {
    mustBeSaved = true;
  }

  /**
   * Saves pending service changes immediately, if any.
   *
   * @return True if there was nothing to save or if the save succeeded.
   */
  public boolean savePendingChanges() {
    if (!mustBeSaved) {
      markServiceEditorSaved();
      return true;
    }
    if (saveServices()) {
      mustBeSaved = false;
      markServiceEditorSaved();
      return true;
    }
    return false;
  }

  /** Synchronizes the service editor dirty state after services are persisted. */
  private void markServiceEditorSaved() {
    if (serviceEditorDlg != null) {
      serviceEditorDlg.markServicesSaved();
    }
  }

  /** Synchronizes the service editor window flags with the global preferences. */
  public void syncServiceEditorAlwaysOnTop() {
    if (serviceEditorDlg != null) {
      serviceEditorDlg.syncAlwaysOnTop();
    }
  }

  /**
   * Enables or disables node-click shortest-path service creation.
   *
   * @param enabled True to select origin/destination nodes instead of links.
   */
  public void setShortestPathSelectionEnabled(boolean enabled) {
    shortestPathSelectionEnabled = enabled;
    shortestPathNodeIds.clear();
    if (serviceEditorDlg != null) {
      serviceEditorDlg.showShortestPathSelectionEnabled(enabled);
    }
  }

  /**
   * Tests if node-click shortest-path service creation is active.
   *
   * @return True if shortest-path creation is active.
   */
  public boolean isShortestPathSelectionEnabled() {
    return shortestPathSelectionEnabled;
  }

  /** Clears any origin node already selected for shortest-path service creation. */
  public void resetShortestPathOriginSelection() {
    shortestPathNodeIds.clear();
  }

  /**
   * Gets the number of nodes selected for shortest-path service creation.
   *
   * @return Number of selected route nodes.
   */
  public int getShortestPathSelectionCount() {
    return shortestPathNodeIds.size();
  }

  /**
   * Returns the enabled link modes available in the loaded link layers.
   *
   * @return Sorted mode IDs.
   */
  public List<Integer> getAvailableServiceModes() {
    TreeSet<Integer> modes = new TreeSet<>();
    if (linkLayer == null) {
      return new LinkedList<>();
    }

    for (NodusEsriLayer element : linkLayer) {
      for (int row = 0; row < element.getModel().getRowCount(); row++) {
        List<Object> values = element.getModel().getRecord(row);
        if (values == null || values.size() <= NodusC.DBF_IDX_MODE) {
          continue;
        }
        if (JDBCUtils.getInt(values.get(NodusC.DBF_IDX_ENABLED)) != 0) {
          int mode = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_MODE));
          if (mode > 0 && mode < NodusC.MAXMM) {
            modes.add(Integer.valueOf(mode));
          }
        }
      }
    }

    return new LinkedList<>(modes);
  }

  /**
   * Returns the service means available for a mode in the loaded link layers.
   *
   * @param mode Transport mode.
   * @return Sorted means IDs.
   */
  public List<Integer> getAvailableServiceMeans(int mode) {
    TreeSet<Integer> means = new TreeSet<>();
    if (linkLayer == null) {
      return new LinkedList<>();
    }

    for (NodusEsriLayer element : linkLayer) {
      for (int row = 0; row < element.getModel().getRowCount(); row++) {
        List<Object> values = element.getModel().getRecord(row);
        if (values == null || values.size() <= NodusC.DBF_IDX_MEANS) {
          continue;
        }
        if (JDBCUtils.getInt(values.get(NodusC.DBF_IDX_ENABLED)) != 0
            && JDBCUtils.getInt(values.get(NodusC.DBF_IDX_MODE)) == mode) {
          int maxMeans = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_MEANS));
          for (int currentMeans = 1; currentMeans <= maxMeans; currentMeans++) {
            means.add(Integer.valueOf(currentMeans));
          }
        }
      }
    }

    return new LinkedList<>(means);
  }

  /**
   * Computes the shortest physical path between two nodes for a mode/means pair.
   *
   * <p>The path is computed on enabled real links whose mode matches {@code mode} and whose means
   * value supports {@code means}. In Nodus link data, a link with means {@code n} supports means
   * {@code 1..n}. When means is {@link TransportService#ALL_MEANS}, means 1 is used to compute the
   * path. The attached {@link RealLink#getLength()} value is used as the edge weight.
   *
   * @param originNodeId Origin node ID.
   * @param destinationNodeId Destination node ID.
   * @param mode Transport mode.
   * @param means Transport means, or {@link TransportService#ALL_MEANS}.
   * @return The ordered link IDs of the shortest path.
   */
  public LinkedList<Integer> findShortestServicePath(
      int originNodeId, int destinationNodeId, int mode, int means) {

    validateServicePathParameters(originNodeId, destinationNodeId, mode, means);
    LinkedList<Integer> routeNodeIds = new LinkedList<>();
    routeNodeIds.add(Integer.valueOf(originNodeId));
    routeNodeIds.add(Integer.valueOf(destinationNodeId));
    return findShortestServicePath(routeNodeIds, mode, means);
  }

  /**
   * Computes the shortest physical path through a sequence of selected route nodes.
   *
   * <p>When {@code means} is {@link TransportService#ALL_MEANS}, the path is computed for means 1.
   * The saved service is later expanded through the highest means supported by every link of the
   * resulting line.
   *
   * @param routeNodeIds Ordered route nodes. The first and last nodes are the service endpoints.
   * @param mode Transport mode.
   * @param means Transport means, or {@link TransportService#ALL_MEANS}.
   * @return The ordered link IDs of the concatenated shortest path.
   */
  public LinkedList<Integer> findShortestServicePath(
      List<Integer> routeNodeIds, int mode, int means) {

    validateServicePathParameters(routeNodeIds, mode, means);

    int pathMeans = means == TransportService.ALL_MEANS ? 1 : means;
    ServicePathGraph servicePathGraph = buildServicePathGraph(mode, pathMeans);
    LinkedList<Integer> linkIds = new LinkedList<>();
    for (int i = 0; i < routeNodeIds.size() - 1; i++) {
      appendShortestServicePathSegment(
          servicePathGraph,
          routeNodeIds.get(i).intValue(),
          routeNodeIds.get(i + 1).intValue(),
          mode,
          means,
          linkIds);
    }
    return linkIds;
  }

  /**
   * Creates or replaces a service line from an ordered list of link IDs and optionally saves it.
   *
   * @param serviceId Numeric service ID.
   * @param serviceName Service name. When blank, a default name based on the ID is used.
   * @param mode Transport mode.
   * @param means Transport means, or {@link TransportService#ALL_MEANS}.
   * @param frequency Annualized service frequency.
   * @param linkIds Ordered link IDs that compose the service.
   * @param stopNodeIds Optional stop node IDs. When null or empty, the service end nodes are used.
   * @param overwriteExistingService True to replace an existing service with the same ID or name.
   * @param saveImmediately True to write the service tables immediately.
   * @return The created service.
   */
  public TransportService createOrReplaceServiceFromLinkIds(
      int serviceId,
      String serviceName,
      int mode,
      int means,
      int frequency,
      List<Integer> linkIds,
      List<Integer> stopNodeIds,
      boolean overwriteExistingService,
      boolean saveImmediately) {

    validateServiceHeader(serviceId, serviceName, mode, means, frequency);
    if (linkIds == null || linkIds.isEmpty()) {
      throw new IllegalArgumentException("The service line has no links.");
    }

    String normalizedName = normalizeServiceName(serviceId, serviceName);
    validateServiceCanBeSaved(serviceId, normalizedName, overwriteExistingService);
    TransportService service =
        new TransportService(serviceId, normalizedName, (byte) mode, (byte) means, frequency);

    for (Integer linkId : linkIds) {
      if (linkId == null) {
        throw new IllegalArgumentException("The service line contains an empty link ID.");
      }
      OMGraphic graphic = getOMGraphic(linkId.intValue(), TYPE_LINK);
      if (graphic == null) {
        throw new IllegalArgumentException(
            MessageFormat.format("Link {0} was not found.", formatIdentifier(linkId)));
      }
      validateServiceLinkModeMeans(linkId.intValue(), mode, means);
      service.addChunk(graphic);
    }

    if (stopNodeIds == null || stopNodeIds.isEmpty()) {
      for (Integer endNodeId : getServiceEndNodes(service)) {
        service.addStop(endNodeId);
      }
    } else {
      for (Integer stopNodeId : stopNodeIds) {
        if (stopNodeId == null) {
          throw new IllegalArgumentException("The service line contains an empty stop node ID.");
        }
        if (getOMGraphic(stopNodeId.intValue(), TYPE_NODE) == null) {
          throw new IllegalArgumentException(
              MessageFormat.format("Stop node {0} was not found.", formatIdentifier(stopNodeId)));
        }
        service.addStop(stopNodeId.intValue());
      }
    }

    String validationMessage = getServiceLineValidationMessage(service);
    if (validationMessage != null) {
      throw new IllegalArgumentException(
          MessageFormat.format("The service line is not valid because {0}.", validationMessage));
    }

    saveService(service);
    mustBeSaved();
    if (serviceEditorDlg != null) {
      serviceEditorDlg.markServicesChanged();
    }

    if (saveImmediately && !savePendingChanges()) {
      throw new IllegalStateException("The service line could not be saved in the database.");
    }

    return service;
  }

  /**
   * Computes the shortest path between two nodes, creates/replaces the corresponding service, and
   * saves it in the services tables.
   *
   * @param serviceId Numeric service ID.
   * @param originNodeId Origin node ID.
   * @param destinationNodeId Destination node ID.
   * @param mode Transport mode.
   * @param means Transport means, or {@link TransportService#ALL_MEANS}.
   * @param frequency Annualized service frequency.
   * @return The created service.
   */
  public TransportService createShortestPathService(
      int serviceId, int originNodeId, int destinationNodeId, int mode, int means, int frequency) {
    return createShortestPathService(
        serviceId, null, originNodeId, destinationNodeId, mode, means, frequency, false, true);
  }

  /**
   * Computes the shortest path between two nodes and creates/replaces the corresponding service.
   *
   * @param serviceId Numeric service ID.
   * @param serviceName Service name. When blank, a default name based on the ID is used.
   * @param originNodeId Origin node ID.
   * @param destinationNodeId Destination node ID.
   * @param mode Transport mode.
   * @param means Transport means, or {@link TransportService#ALL_MEANS}.
   * @param frequency Annualized service frequency.
   * @param overwriteExistingService True to replace an existing service with the same ID or name.
   * @param saveImmediately True to write the service tables immediately.
   * @return The created service.
   */
  public TransportService createShortestPathService(
      int serviceId,
      String serviceName,
      int originNodeId,
      int destinationNodeId,
      int mode,
      int means,
      int frequency,
      boolean overwriteExistingService,
      boolean saveImmediately) {

    validateServiceHeader(serviceId, serviceName, mode, means, frequency);
    LinkedList<Integer> linkIds =
        findShortestServicePath(originNodeId, destinationNodeId, mode, means);
    LinkedList<Integer> stopNodeIds = new LinkedList<>();
    stopNodeIds.add(originNodeId);
    stopNodeIds.add(destinationNodeId);
    return createOrReplaceServiceFromLinkIds(
        serviceId,
        serviceName,
        mode,
        means,
        frequency,
        linkIds,
        stopNodeIds,
        overwriteExistingService,
        saveImmediately);
  }

  /** Discards pending service changes and reloads the services stored in the database. */
  public void discardPendingChanges() {
    clearLineView();
    setShortestPathSelectionEnabled(false);
    resetService();
    if (services != null) {
      services.clear();
    }
    serviceMaximumMeans.clear();
    serviceLinkOccurrencesForVirtualNetwork.clear();
    loadService();
    mustBeSaved = false;
    if (serviceEditorDlg != null) {
      serviceEditorDlg.servicesReloaded();
    }
  }

  /** Closes the service manager and saves the services in the database if needed. */
  public void close() {

    try {
      if (mustBeSaved) {
        savePendingChanges();
      }
    } finally {
      dispose();
    }
  }

  /** Releases references held by the service manager. */
  public void dispose() {
    clearLineView();
    setShortestPathSelectionEnabled(false);
    resetService();
    listening = false;
    mustBeSaved = false;

    if (serviceEditorDlg != null) {
      serviceEditorDlg.disposeFromServiceHandler();
      serviceEditorDlg = null;
    }

    if (services != null) {
      services.clear();
    }
    serviceMaximumMeans.clear();
    serviceLinkOccurrencesForVirtualNetwork.clear();

    jdbcConnection = null;
    linkLayer = null;
    nodeLayer = null;
    nodusProject = null;
    lineViewGraphicVisibility = null;
    lineViewLayers = null;
    lineViewLayerVisibility = null;
    servicesHeaderTableName = null;
    servicesLinksTableName = null;
    serviceStopsTableName = null;
  }

  /** Saves the services in the database without discarding the last saved rows on failure. */
  private boolean saveServices() {
    try {
      jdbcConnection = nodusProject.getMainJDBCConnection();
      if (jdbcConnection == null) {
        return false;
      }
      final boolean isolated =
          serviceDatabase(jdbcConnection).needsPreparation() && hasCommittingSchemaChanges();
      if (isolated) {
        // DDL can commit even with auto-commit disabled. Keep both schema preparation and the
        // replacement transaction off the caller's connection, including automatic migration.
        try (Connection connection = openSchemaConnection()) {
          final String schema = jdbcConnection.getSchema();
          if (schema != null) {
            connection.setSchema(schema);
          }
          saveServices(connection, true);
        }
      } else {
        saveServices(jdbcConnection, false);
      }
      return true;
    } catch (Exception failure) {
      reportDatabaseError(failure);
      return false;
    }
  }

  /** Replaces service rows, rolling back only this operation if it fails. */
  private void saveServices(Connection connection, boolean isolated) throws Exception {
    Savepoint savepoint = null;
    boolean restoreAutoCommit = false;
    Exception failure = null;
    try {
      final ServiceDatabase database = serviceDatabase(connection);
      if (isolated) {
        // On engines with committing DDL, finish it before creating the data savepoint.
        database.prepare(false);
      }
      if (connection.getAutoCommit()) {
        connection.setAutoCommit(false);
        restoreAutoCommit = true;
      }
      savepoint = connection.setSavepoint();
      if (!isolated) {
        // Transactional DDL belongs inside the savepoint. An ordinary save performs no DDL.
        database.prepare(false);
      }
      try (Statement statement = connection.createStatement()) {
        for (String table : new String[] {
            servicesLinksTableName, serviceStopsTableName, servicesHeaderTableName}) {
          statement.executeUpdate("DELETE FROM " + JDBCUtils.getQuotedCompliantIdentifier(table));
        }
      }

      Map<String, TransportService> servicesToSave = new TreeMap<>();
      for (Map.Entry<String, TransportService> entry : services.entrySet()) {
        servicesToSave.put(entry.getKey(), entry.getValue());
      }
      int maxBatchSize = nodusProject.getSqlBatchSize();
      database.insert(
          servicesToSave,
          graphic -> getOMGraphicID(graphic, TYPE_LINK),
          JDBCUtils.hasBatchSupport(),
          maxBatchSize);
      connection.commit();
    } catch (Exception ex) {
      failure = ex;
      if (savepoint != null) {
        try {
          connection.rollback(savepoint);
        } catch (SQLException rollbackEx) {
          // Restoring auto-commit here could commit a partially replaced service set.
          restoreAutoCommit = false;
          failure.addSuppressed(rollbackEx);
        }
      }
    } finally {
      if (restoreAutoCommit) {
        try {
          connection.setAutoCommit(true);
        } catch (SQLException restoreEx) {
          if (failure == null) {
            failure = restoreEx;
          } else {
            failure.addSuppressed(restoreEx);
          }
        }
      }
    }
    if (failure != null) {
      throw failure;
    }
  }

  private ServiceDatabase serviceDatabase(Connection connection) {
    return new ServiceDatabase(
        connection, servicesHeaderTableName, servicesLinksTableName, serviceStopsTableName);
  }

  private boolean hasCommittingSchemaChanges() throws SQLException {
    return !jdbcConnection.getMetaData().supportsDataDefinitionAndDataManipulationTransactions()
        || jdbcConnection.getMetaData().dataDefinitionCausesTransactionCommit();
  }

  /** Opens an owned connection without changing the shared JDBCUtils connection. */
  private Connection openSchemaConnection() throws SQLException {
    final String url =
        nodusProject.getLocalProperty(NodusC.PROP_JDBC_URL, jdbcConnection.getMetaData().getURL());
    final String user =
        nodusProject.getLocalProperty(NodusC.PROP_JDBC_USERNAME,
            jdbcConnection.getMetaData().getUserName());
    final String password = nodusProject.getLocalProperty(NodusC.PROP_JDBC_PASSWORD, "");
    return DriverManager.getConnection(url, user, password);
  }

  /**
   * Returns the NodusMapPanel associated to the project.
   *
   * @return The NodusMapPanel
   */
  public NodusMapPanel getNodusMapPanel() {
    return nodusProject.getNodusMapPanel();
  }

  /**
   * Retrieves the frequency of a given service.
   *
   * @param serviceId The ID of the service.
   * @return The frequency on the service.
   */
  public int frequencyByService(int serviceId) {
    TransportService service = getServiceById(serviceId);
    return service == null ? 0 : service.getFrequency();
  }

  /**
   * Returns the service currently handled by this ServiceHandler.
   *
   * @return The current service.
   */
  public TransportService getCurrentService() {
    return currentService;
  }

  /**
   * Retrieves the transportation means for the given service ID.
   *
   * @param serviceId service number
   * @return The transportation means of the service, or {@link TransportService#ALL_MEANS}.
   */
  public int getMeansForService(int serviceId) {
    TransportService service = getServiceById(serviceId);
    return service == null ? 0 : service.getMeans();
  }

  /**
   * Tests whether a service applies to a concrete mode/means pair during virtual-network
   * generation.
   *
   * <p>A service stored with means {@link TransportService#ALL_MEANS} is expanded only through the
   * highest means supported by every link of its line. Generated virtual nodes therefore always
   * retain a positive, concrete means value.
   *
   * @param serviceId Service ID.
   * @param mode Concrete transport mode.
   * @param means Concrete transport means.
   * @return true if the service applies to the mode/means pair.
   */
  public boolean serviceSupportsModeMeans(int serviceId, int mode, int means) {
    if (means < 1) {
      return false;
    }

    TransportService service = getServiceById(serviceId);
    if (service == null || service.getMode() != mode) {
      return false;
    }

    Integer maximumMeans = serviceMaximumMeans.get(Integer.valueOf(serviceId));
    if (maximumMeans == null) {
      maximumMeans = Integer.valueOf(getMaximumMeansForService(service));
    }
    return means <= maximumMeans.intValue()
        && (service.getMeans() == TransportService.ALL_MEANS || service.getMeans() == means);
  }

  /**
   * Returns the number of occurrences of the given node ID in the current service.
   *
   * @param nodeId The ID of the node.
   * @return The number of occurrences of the node in the current service.
   */
  private int getNbOccurences(int nodeId) {
    return getNbOccurences(currentService, nodeId);
  }

  /**
   * Returns the number of occurrences of the given node ID in a service.
   *
   * @param service The service to inspect.
   * @param nodeId The ID of the node.
   * @return The number of occurrences of the node in the service.
   */
  private int getNbOccurences(TransportService service, int nodeId) {

    Iterator<OMGraphic> it = service.getLinks().iterator();
    int nbOccurences = 0;
    while (it.hasNext()) {
      OMGraphic omg = it.next();
      // Get the end nodes of this graphic
      for (NodusEsriLayer element : linkLayer) {
        int idx = element.getEsriGraphicList().indexOf(omg);
        if (idx != -1) {
          int n1 = JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_NODE1));

          int n2 = JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_NODE2));
          if (nodeId == n1 || nodeId == n2) {
            nbOccurences++;
          }
          break;
        }
      }
    }

    return nbOccurences;
  }

  /**
   * Checks if all service end nodes allow operations.
   *
   * @param service The service to check.
   * @return True if the service has at least two valid end nodes and no invalid end node.
   */
  public boolean hasValidEndNodes(TransportService service) {
    return getServiceLineValidationMessage(service) == null;
  }

  /**
   * Validates a service line and returns a user-readable reason if it is invalid.
   *
   * @param service The service to check.
   * @return null if the service line is valid, otherwise the reason why it is invalid.
   */
  public String getServiceLineValidationMessage(TransportService service) {
    if (service == null || service.getNbLinks() == 0) {
      return i18n.get(ServiceHandler.class, "InvalidLine_No_links", "the line has no links");
    }

    if (!isValidModeMeans(service.getMode(), service.getMeans())) {
      return i18n.get(
          ServiceHandler.class,
          "InvalidLine_Invalid_mode_means",
          "the service mode or means is invalid");
    }

    LinkedList<Integer> endNodes = new LinkedList<>();
    LinkedList<int[]> serviceEdges = new LinkedList<>();
    Set<Integer> serviceNodes = new HashSet<>();
    Iterator<OMGraphic> it = service.getLinks().iterator();
    while (it.hasNext()) {
      OMGraphic link = it.next();
      int[] nodes = getLinkEndpointNodeIds(link);
      if (nodes == null) {
        return i18n.get(
            ServiceHandler.class,
            "InvalidLine_Link_not_found",
            "one of the links was not found in the network");
      }
      int[] linkData = getServiceLinkData(link);
      if (linkData == null) {
        return i18n.get(
            ServiceHandler.class,
            "InvalidLine_Link_not_found",
            "one of the links was not found in the network");
      }
      if (linkData[1] != service.getMode()) {
        return MessageFormat.format(
            i18n.get(
                ServiceHandler.class,
                "InvalidLine_Mode_mismatch",
                "{0} has mode {1}, but the service uses mode {2}"),
            formatLink(linkData[0]),
            formatIdentifier(linkData[1]),
            formatIdentifier(service.getMode()));
      }
      if (linkData[2] < 1
          || service.getMeans() != TransportService.ALL_MEANS && service.getMeans() > linkData[2]) {
        return MessageFormat.format(
            i18n.get(
                ServiceHandler.class,
                "InvalidLine_Means_mismatch",
                "{0} supports means 1 through {1}, but the service uses means {2}"),
            formatLink(linkData[0]),
            formatIdentifier(linkData[2]),
            formatIdentifier(service.getMeans()));
      }
      serviceEdges.add(nodes);
      serviceNodes.add(nodes[0]);
      serviceNodes.add(nodes[1]);
      if (getNbOccurences(service, nodes[0]) == 1 && !endNodes.contains(nodes[0])) {
        endNodes.add(nodes[0]);
      }
      if (getNbOccurences(service, nodes[1]) == 1 && !endNodes.contains(nodes[1])) {
        endNodes.add(nodes[1]);
      }
    }

    if (!isConnectedService(serviceEdges)) {
      return i18n.get(
          ServiceHandler.class,
          "InvalidLine_Disconnected",
          "the links do not form a single connected line");
    }

    if (getOrderedServiceRouteNodes(service) == null) {
      return i18n.get(
          ServiceHandler.class,
          "InvalidLine_Unordered",
          "the links are not stored in travel order");
    }

    if (hasUnsupportedServiceCycle(serviceEdges, serviceNodes, endNodes, service.getStopNodes())) {
      return i18n.get(ServiceHandler.class, "InvalidLine_Cycle", "the line contains a cycle");
    }

    if (endNodes.size() < 2) {
      return i18n.get(
          ServiceHandler.class,
          "InvalidLine_Not_enough_end_nodes",
          "the line has less than two end nodes");
    }

    LinkedList<Integer> invalidEndNodes = new LinkedList<>();
    Iterator<Integer> endNodeIterator = endNodes.iterator();
    while (endNodeIterator.hasNext()) {
      Integer endNode = endNodeIterator.next();
      if (!isValidServiceEndpoint(endNode)) {
        invalidEndNodes.add(endNode);
      }
    }

    if (!invalidEndNodes.isEmpty()) {
      return MessageFormat.format(
          i18n.get(
              ServiceHandler.class,
              "InvalidLine_Invalid_end_nodes",
              "end node(s) {0} do not allow operations"),
          formatNodeList(invalidEndNodes));
    }

    return null;
  }

  /**
   * Checks if the service contains a real cycle.
   *
   * <p>A route computed through an intermediate stop may legitimately enter and leave a dead-end
   * station over the same access branch. This repeats every edge of that branch in the service
   * walk, but does not create a distinct network cycle.
   */
  private boolean hasUnsupportedServiceCycle(
      LinkedList<int[]> serviceEdges,
      Set<Integer> serviceNodes,
      LinkedList<Integer> endNodes,
      LinkedList<Integer> stopNodes) {
    if (serviceEdges.size() <= serviceNodes.size() - 1) {
      return false;
    }

    Map<ServiceEdgeKey, Integer> edgeOccurrences = new HashMap<>();
    for (int[] edge : serviceEdges) {
      ServiceEdgeKey edgeKey = new ServiceEdgeKey(edge[0], edge[1]);
      Integer count = edgeOccurrences.get(edgeKey);
      edgeOccurrences.put(edgeKey, count == null ? 1 : count.intValue() + 1);
    }

    if (edgeOccurrences.size() > serviceNodes.size() - 1) {
      return true;
    }

    Set<ServiceEdgeKey> repeatedEdges = new HashSet<>();
    for (Map.Entry<ServiceEdgeKey, Integer> entry : edgeOccurrences.entrySet()) {
      if (entry.getValue().intValue() == 1) {
        continue;
      }
      if (entry.getValue().intValue() != 2) {
        return true;
      }
      repeatedEdges.add(entry.getKey());
    }

    Set<Integer> endNodeIds = new HashSet<>(endNodes);
    Set<Integer> stopNodeIds = new HashSet<>(stopNodes);
    stopNodeIds.removeAll(endNodeIds);
    Map<Integer, Integer> uniqueNodeDegrees = getUniqueNodeDegrees(edgeOccurrences.keySet());
    return hasRepeatedBranchWithoutStop(repeatedEdges, stopNodeIds, endNodeIds, uniqueNodeDegrees);
  }

  /** Returns true if a connected group of repeated edges has no legitimate intermediate stop. */
  private boolean hasRepeatedBranchWithoutStop(
      Set<ServiceEdgeKey> repeatedEdges,
      Set<Integer> stopNodeIds,
      Set<Integer> endNodeIds,
      Map<Integer, Integer> uniqueNodeDegrees) {
    Set<ServiceEdgeKey> remainingEdges = new HashSet<>(repeatedEdges);
    while (!remainingEdges.isEmpty()) {
      Iterator<ServiceEdgeKey> firstEdgeIterator = remainingEdges.iterator();
      ServiceEdgeKey firstEdge = firstEdgeIterator.next();
      firstEdgeIterator.remove();

      Set<Integer> componentNodes = new HashSet<>();
      componentNodes.add(Integer.valueOf(firstEdge.node1));
      componentNodes.add(Integer.valueOf(firstEdge.node2));
      collectConnectedRepeatedEdges(remainingEdges, componentNodes);

      if (!containsAllowedRepeatedBranchStop(
          componentNodes, stopNodeIds, endNodeIds, uniqueNodeDegrees)) {
        return true;
      }
    }
    return false;
  }

  /** Adds to a component every remaining repeated edge connected to one of its nodes. */
  private void collectConnectedRepeatedEdges(
      Set<ServiceEdgeKey> remainingEdges, Set<Integer> componentNodes) {
    boolean expanded;
    do {
      expanded = false;
      Iterator<ServiceEdgeKey> edgeIterator = remainingEdges.iterator();
      while (edgeIterator.hasNext()) {
        ServiceEdgeKey edge = edgeIterator.next();
        if (componentNodes.contains(Integer.valueOf(edge.node1))
            || componentNodes.contains(Integer.valueOf(edge.node2))) {
          componentNodes.add(Integer.valueOf(edge.node1));
          componentNodes.add(Integer.valueOf(edge.node2));
          edgeIterator.remove();
          expanded = true;
        }
      }
    } while (expanded);
  }

  /** Computes node degrees in the graph formed by unique service edges. */
  private Map<Integer, Integer> getUniqueNodeDegrees(Set<ServiceEdgeKey> edgeKeys) {
    Map<Integer, Integer> nodeDegrees = new HashMap<>();
    Iterator<ServiceEdgeKey> it = edgeKeys.iterator();
    while (it.hasNext()) {
      ServiceEdgeKey edgeKey = it.next();
      addNodeOccurrence(nodeDegrees, edgeKey.node1);
      addNodeOccurrence(nodeDegrees, edgeKey.node2);
    }
    return nodeDegrees;
  }

  /** Tests if a repeated branch contains a legitimate intermediate station. */
  private boolean containsAllowedRepeatedBranchStop(
      Set<Integer> componentNodes,
      Set<Integer> stopNodeIds,
      Set<Integer> endNodeIds,
      Map<Integer, Integer> uniqueNodeDegrees) {
    Iterator<Integer> it = stopNodeIds.iterator();
    while (it.hasNext()) {
      int stopNodeId = it.next().intValue();
      if (componentNodes.contains(Integer.valueOf(stopNodeId))) {
        return true;
      }
    }

    // Older services may not have persisted intermediate waypoints as stops.
    it = componentNodes.iterator();
    while (it.hasNext()) {
      if (isAllowedRepeatedConnectorLeaf(it.next().intValue(), endNodeIds, uniqueNodeDegrees)) {
        return true;
      }
    }
    return false;
  }

  /** Tests if a node can be the dead-end side of a repeated connector. */
  private boolean isAllowedRepeatedConnectorLeaf(
      int nodeId, Set<Integer> endNodeIds, Map<Integer, Integer> uniqueNodeDegrees) {
    Integer degree = uniqueNodeDegrees.get(Integer.valueOf(nodeId));
    if (degree == null || degree.intValue() != 1 || endNodeIds.contains(Integer.valueOf(nodeId))) {
      return false;
    }
    return isValidServiceEndpoint(nodeId);
  }

  /** Checks if all service links belong to a single connected graph component. */
  private boolean isConnectedService(LinkedList<int[]> serviceEdges) {
    if (serviceEdges.isEmpty()) {
      return false;
    }

    Set<Integer> connectedNodes = new HashSet<>();
    LinkedList<int[]> remainingEdges = new LinkedList<>(serviceEdges);
    int[] firstEdge = remainingEdges.removeFirst();
    connectedNodes.add(firstEdge[0]);
    connectedNodes.add(firstEdge[1]);

    boolean expanded;
    do {
      expanded = false;
      Iterator<int[]> edgeIterator = remainingEdges.iterator();
      while (edgeIterator.hasNext()) {
        int[] edge = edgeIterator.next();
        if (connectedNodes.contains(edge[0]) || connectedNodes.contains(edge[1])) {
          connectedNodes.add(edge[0]);
          connectedNodes.add(edge[1]);
          edgeIterator.remove();
          expanded = true;
        }
      }
    } while (expanded);

    return remainingEdges.isEmpty();
  }

  /**
   * Checks if a node can be used as the start or end of a service.
   *
   * @param nodeId The node ID.
   * @return True if transport operations are allowed at this node.
   */
  private boolean isValidServiceEndpoint(int nodeId) {
    int handling = getTranship(nodeId);
    if (handling > NodusC.SERVICE_CHANGE) {
      handling -= NodusC.SERVICE_CHANGE + 1;
    }
    return handling > NodusC.HANDLING_NONE && handling <= NodusC.SERVICE_CHANGE;
  }

  /**
   * Returns the endpoint node IDs of a service link.
   *
   * @param link The link.
   * @return The two endpoint node IDs, or null if the link is not found.
   */
  private int[] getLinkEndpointNodeIds(OMGraphic link) {
    for (NodusEsriLayer element : linkLayer) {
      int idx = element.getEsriGraphicList().indexOf(link);
      if (idx != -1) {
        return new int[] {
          JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_NODE1)),
          JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_NODE2))
        };
      }
    }

    return null;
  }

  /**
   * Returns the link ID, mode, maximum means and enabled state of a service link.
   *
   * @param link The link.
   * @return The link data, or null if the link is not found.
   */
  private int[] getServiceLinkData(OMGraphic link) {
    for (NodusEsriLayer element : linkLayer) {
      int idx = element.getEsriGraphicList().indexOf(link);
      if (idx != -1) {
        return new int[] {
          JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_NUM)),
          JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_MODE)),
          JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_MEANS)),
          JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_ENABLED))
        };
      }
    }

    return null;
  }

  /** Formats node IDs without locale-specific grouping separators. */
  private String formatNodeList(LinkedList<Integer> nodeIds) {
    StringBuilder builder = new StringBuilder();
    Iterator<Integer> it = nodeIds.iterator();
    while (it.hasNext()) {
      if (builder.length() != 0) {
        builder.append(", ");
      }
      builder.append(formatIdentifier(it.next()));
    }
    return builder.toString();
  }

  /** Removes stop nodes that no longer belong to any selected service link. */
  private void removeUnusedStops() {
    Iterator<Integer> it = currentService.getStopNodes().iterator();
    while (it.hasNext()) {
      if (getNbOccurences(it.next()) == 0) {
        it.remove();
      }
    }
  }

  /**
   * Gets a numeric ID for a new service.
   *
   * @return The first available numeric ID.
   */
  public int getNewServiceId() {

    int newId = 1;

    do {
      // Iterate over the values in the map
      Iterator<TransportService> it = services.values().iterator();
      boolean found = false;
      while (it.hasNext()) {
        // Get value
        TransportService line = it.next();
        if (line.getId() == newId) {
          found = true;
          break;
        }
      }

      if (!found) {
        return newId;
      } else {
        newId++;
      }
    } while (true);
  }

  /** Validates the editable scalar values of a generated service. */
  private void validateServiceHeader(
      int serviceId, String serviceName, int mode, int means, int frequency) {
    if (serviceId < 1 || serviceId > 9999) {
      throw new IllegalArgumentException("The service ID must be between 1 and 9999.");
    }
    if (normalizeServiceName(serviceId, serviceName).length() > 30) {
      throw new IllegalArgumentException("The service name must not exceed 30 characters.");
    }
    validateModeMeans(mode, means);
    if (frequency < 0 || frequency > 99999) {
      throw new IllegalArgumentException("The annualized frequency must be between 0 and 99999.");
    }
  }

  /** Checks whether saving a generated service would overwrite an existing one. */
  private void validateServiceCanBeSaved(
      int serviceId, String serviceName, boolean overwriteExistingService) {
    if (overwriteExistingService) {
      return;
    }

    Iterator<Map.Entry<String, TransportService>> it = services.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<String, TransportService> entry = it.next();
      TransportService service = entry.getValue();
      if (service.getId() == serviceId) {
        throw new IllegalArgumentException(
            MessageFormat.format(
                "Service ID {0} already exists. Set overwriteExistingService to true to replace"
                    + " it.",
                formatIdentifier(serviceId)));
      }
      if (entry.getKey().equals(serviceName)) {
        throw new IllegalArgumentException(
            MessageFormat.format(
                "Service name \"{0}\" already exists. Set overwriteExistingService to true to"
                    + " replace it.",
                serviceName));
      }
    }
  }

  /** Validates a mode/means pair. */
  private void validateModeMeans(int mode, int means) {
    if (mode < 1 || mode >= NodusC.MAXMM) {
      throw new IllegalArgumentException(
          MessageFormat.format(
              "The mode must be between 1 and {0}.", formatIdentifier(NodusC.MAXMM - 1)));
    }
    if (means != TransportService.ALL_MEANS && (means < 1 || means >= NodusC.MAXMM)) {
      throw new IllegalArgumentException(
          MessageFormat.format(
              "The means must be -1 or between 1 and {0}.", formatIdentifier(NodusC.MAXMM - 1)));
    }
  }

  /** Returns true for a valid service mode and either a concrete means or the wildcard. */
  private boolean isValidModeMeans(int mode, int means) {
    return mode >= 1
        && mode < NodusC.MAXMM
        && (means == TransportService.ALL_MEANS || means >= 1 && means < NodusC.MAXMM);
  }

  /** Validates the endpoints and mode/means pair used for a generated service path. */
  private void validateServicePathParameters(
      int originNodeId, int destinationNodeId, int mode, int means) {
    validateModeMeans(mode, means);
    if (originNodeId == destinationNodeId) {
      throw new IllegalArgumentException("The origin and destination nodes must be different.");
    }
    validateServiceEndpoint(originNodeId, "Origin");
    validateServiceEndpoint(destinationNodeId, "Destination");
  }

  /** Validates the node sequence used for a generated service path with optional waypoints. */
  private void validateServicePathParameters(List<Integer> routeNodeIds, int mode, int means) {
    validateModeMeans(mode, means);
    if (routeNodeIds == null || routeNodeIds.size() < 2) {
      throw new IllegalArgumentException("Select at least an origin and a destination node.");
    }

    Set<Integer> uniqueNodeIds = new HashSet<>();
    for (int i = 0; i < routeNodeIds.size(); i++) {
      Integer nodeId = routeNodeIds.get(i);
      if (nodeId == null) {
        throw new IllegalArgumentException("The route contains an empty node.");
      }
      if (!uniqueNodeIds.add(nodeId)) {
        throw new IllegalArgumentException(
            MessageFormat.format("Node {0} is selected more than once.", formatIdentifier(nodeId)));
      }
      if (!nodeExists(nodeId.intValue())) {
        throw new IllegalArgumentException(
            MessageFormat.format("Node {0} was not found.", formatIdentifier(nodeId)));
      }
    }

    validateServiceEndpoint(routeNodeIds.get(0).intValue(), "Origin");
    validateServiceEndpoint(routeNodeIds.get(routeNodeIds.size() - 1).intValue(), "Destination");
  }

  /** Validates one endpoint of a generated service path. */
  private void validateServiceEndpoint(int nodeId, String label) {
    if (!nodeExists(nodeId)) {
      throw new IllegalArgumentException(
          MessageFormat.format("{0} node {1} was not found.", label, formatIdentifier(nodeId)));
    }
    if (!isValidServiceEndpoint(nodeId)) {
      throw new IllegalArgumentException(
          MessageFormat.format(
              "{0} node {1} does not allow operations.", label, formatIdentifier(nodeId)));
    }
  }

  /** Returns the default service name when no name is provided. */
  private String normalizeServiceName(int serviceId, String serviceName) {
    if (serviceName == null || serviceName.isBlank()) {
      return "Service " + serviceId;
    }
    return serviceName.trim();
  }

  /** Tests whether a node ID exists in one of the loaded node layers. */
  private boolean nodeExists(int nodeId) {
    for (NodusEsriLayer element : nodeLayer) {
      if (element.getNumIndex(nodeId) != -1) {
        return true;
      }
    }
    return false;
  }

  /** Builds the graph used to compute service paths for a mode/means pair. */
  private ServicePathGraph buildServicePathGraph(int mode, int means) {
    LinkedList<ServicePathEdge> edges = new LinkedList<>();
    Map<Integer, Integer> nodeToGraphIndex = new HashMap<>();

    for (int layer = 0; layer < linkLayer.length; layer++) {
      NodusEsriLayer element = linkLayer[layer];
      for (int row = 0; row < element.getModel().getRowCount(); row++) {
        List<Object> values = element.getModel().getRecord(row);
        if (!isLinkUsableForService(values, mode, means)) {
          continue;
        }

        int linkId = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NUM));
        int node1 = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NODE1));
        int node2 = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NODE2));
        OMGraphic graphic = element.getEsriGraphicList().getOMGraphicAt(row);
        RealLink realLink = getServicePathRealLink(linkId, graphic, values);
        edges.add(
            new ServicePathEdge(
                node1, node2, layer, row, realLink, getServicePathWeight(linkId, realLink)));
        registerServicePathNode(nodeToGraphIndex, node1);
        registerServicePathNode(nodeToGraphIndex, node2);
      }
    }

    AdjacencyNode[] graph = new AdjacencyNode[nodeToGraphIndex.size() + 1];
    Map<Integer, VirtualNode> virtualNodes = new HashMap<>();
    for (Map.Entry<Integer, Integer> entry : nodeToGraphIndex.entrySet()) {
      int realNodeId = entry.getKey().intValue();
      int graphIndex = entry.getValue().intValue();
      VirtualNode virtualNode = createServicePathVirtualNode(graphIndex, realNodeId, mode, means);
      virtualNodes.put(Integer.valueOf(realNodeId), virtualNode);
      graph[graphIndex] = new AdjacencyNode(virtualNode);
    }

    Collections.sort(
        edges,
        (edge1, edge2) -> {
          int fromCompare = Integer.compare(edge1.node1, edge2.node1);
          if (fromCompare != 0) {
            return fromCompare;
          }
          int toCompare = Integer.compare(edge1.node2, edge2.node2);
          if (toCompare != 0) {
            return toCompare;
          }
          return Double.compare(edge1.weight, edge2.weight);
        });

    int virtualLinkId = 1;
    for (ServicePathEdge edge : edges) {
      virtualLinkId =
          addServicePathAdjacency(graph, nodeToGraphIndex, virtualNodes, edge, true, virtualLinkId);
      virtualLinkId =
          addServicePathAdjacency(
              graph, nodeToGraphIndex, virtualNodes, edge, false, virtualLinkId);
    }

    return new ServicePathGraph(graph, nodeToGraphIndex);
  }

  /** Registers a real node in the dense graph index used by the shortest-path implementation. */
  private void registerServicePathNode(Map<Integer, Integer> nodeToGraphIndex, int nodeId) {
    if (nodeToGraphIndex.containsKey(Integer.valueOf(nodeId))) {
      return;
    }

    Integer graphIndex = Integer.valueOf(nodeToGraphIndex.size() + 1);
    nodeToGraphIndex.put(Integer.valueOf(nodeId), graphIndex);
  }

  /** Creates the lightweight virtual node needed by AdjacencyNode. */
  private VirtualNode createServicePathVirtualNode(
      int graphIndex, int realNodeId, int mode, int means) {
    OMGraphic nodeGraphic = getOMGraphic(realNodeId, TYPE_NODE);
    double latitude = 0.0;
    double longitude = 0.0;
    if (nodeGraphic instanceof OMPoint) {
      OMPoint point = (OMPoint) nodeGraphic;
      latitude = point.getLat();
      longitude = point.getLon();
    }

    return new VirtualNode(
        graphIndex, realNodeId, 0, (byte) mode, (byte) means, (short) 0, latitude, longitude);
  }

  /** Adds one directed edge to the dense service path graph. */
  private int addServicePathAdjacency(
      AdjacencyNode[] graph,
      Map<Integer, Integer> nodeToGraphIndex,
      Map<Integer, VirtualNode> virtualNodes,
      ServicePathEdge edge,
      boolean forward,
      int virtualLinkId) {
    int fromNode = forward ? edge.node1 : edge.node2;
    int toNode = forward ? edge.node2 : edge.node1;
    int fromGraphIndex = nodeToGraphIndex.get(Integer.valueOf(fromNode)).intValue();
    VirtualNode beginVirtualNode = virtualNodes.get(Integer.valueOf(fromNode));
    VirtualNode endVirtualNode = virtualNodes.get(Integer.valueOf(toNode));
    VirtualLink virtualLink =
        new VirtualLink(
            virtualLinkId++,
            edge.layerIndex,
            edge.rowIndex,
            beginVirtualNode,
            endVirtualNode,
            edge.realLink);
    virtualLink.setNbGroups(1, 1);
    virtualLink.setCost((byte) 0, edge.weight);

    AdjacencyNode current = graph[fromGraphIndex];
    while (current.nextNode != null) {
      current = current.nextNode;
    }
    current.setNext(new AdjacencyNode(endVirtualNode), (byte) 0, virtualLink);
    return virtualLinkId;
  }

  /** Rebuilds the ordered real link list from a shortest-path predecessor tree. */
  private void rebuildShortestServicePath(
      ServicePathGraph servicePathGraph,
      int[] predecessors,
      double[] weights,
      int originGraphIndex,
      int destinationGraphIndex,
      int originNodeId,
      int destinationNodeId,
      int mode,
      int means,
      LinkedList<Integer> linkIds) {
    int currentNode = destinationGraphIndex;
    while (currentNode != originGraphIndex) {
      int predecessor = predecessors[currentNode];
      if (predecessor == 0) {
        throw new IllegalArgumentException(
            MessageFormat.format(
                "No path found between nodes {0} and {1} for mode {2}, means {3}.",
                formatIdentifier(originNodeId),
                formatIdentifier(destinationNodeId),
                formatIdentifier(mode),
                formatIdentifier(means)));
      }

      VirtualLink virtualLink =
          findServicePathPredecessorLink(servicePathGraph.graph, predecessor, currentNode, weights);
      if (virtualLink == null) {
        throw new IllegalArgumentException("The computed service path cannot be rebuilt.");
      }
      linkIds.addFirst(getServicePathLinkId(virtualLink));
      currentNode = predecessor;
    }
  }

  /** Appends the shortest path segment between two selected route nodes. */
  private void appendShortestServicePathSegment(
      ServicePathGraph servicePathGraph,
      int originNodeId,
      int destinationNodeId,
      int mode,
      int means,
      LinkedList<Integer> linkIds) {
    Integer originGraphIndex = servicePathGraph.nodeToGraphIndex.get(Integer.valueOf(originNodeId));
    if (originGraphIndex == null) {
      throw new IllegalArgumentException(
          MessageFormat.format(
              "Node {0} is not connected to any enabled link for mode {1}, means {2}.",
              formatIdentifier(originNodeId), formatIdentifier(mode), formatIdentifier(means)));
    }
    Integer destinationGraphIndex =
        servicePathGraph.nodeToGraphIndex.get(Integer.valueOf(destinationNodeId));
    if (destinationGraphIndex == null) {
      throw new IllegalArgumentException(
          MessageFormat.format(
              "Node {0} is not connected to any enabled link for mode {1}, means {2}.",
              formatIdentifier(destinationNodeId),
              formatIdentifier(mode),
              formatIdentifier(means)));
    }

    BinaryHeapDijkstra shortestPath = new BinaryHeapDijkstra(servicePathGraph.graph);
    shortestPath.compute(originGraphIndex.intValue(), destinationGraphIndex.intValue());

    LinkedList<Integer> segmentLinkIds = new LinkedList<>();
    rebuildShortestServicePath(
        servicePathGraph,
        shortestPath.getPredecessors(),
        shortestPath.getWeights(),
        originGraphIndex.intValue(),
        destinationGraphIndex.intValue(),
        originNodeId,
        destinationNodeId,
        mode,
        means,
        segmentLinkIds);
    linkIds.addAll(segmentLinkIds);
  }

  /** Finds the virtual link used between one predecessor and the current node. */
  private VirtualLink findServicePathPredecessorLink(
      AdjacencyNode[] graph, int predecessor, int currentNode, double[] weights) {
    AdjacencyNode adjacency = graph[predecessor];
    while (adjacency != null && adjacency.nextNode != null) {
      if (adjacency.endVirtualNode == currentNode
          && Math.abs(weights[currentNode] - weights[predecessor] - adjacency.edgeWeight) < 1e-9) {
        return adjacency.virtualLink;
      }
      adjacency = adjacency.nextNode;
    }

    adjacency = graph[predecessor];
    while (adjacency != null && adjacency.nextNode != null) {
      if (adjacency.endVirtualNode == currentNode) {
        return adjacency.virtualLink;
      }
      adjacency = adjacency.nextNode;
    }
    return null;
  }

  /** Returns the real link ID represented by a service path virtual link. */
  private int getServicePathLinkId(VirtualLink virtualLink) {
    List<Object> values =
        linkLayer[virtualLink.getLayerIndex()].getModel().getRecord(virtualLink.getIndexInLayer());
    return getLinkId(values);
  }

  /**
   * Returns true when a real link can be used by a generated service.
   *
   * <p>The all-means wildcard accepts every link of the selected mode with at least one means. A
   * complete wildcard service is subsequently capped to the smallest means value along its line.
   */
  private boolean isLinkUsableForService(List<Object> values, int mode, int means) {
    if (values == null || values.size() <= NodusC.DBF_IDX_MEANS) {
      return false;
    }

    int enabled = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_ENABLED));
    int linkMode = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_MODE));
    int linkMeans = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_MEANS));
    boolean supportedMeans =
        means == TransportService.ALL_MEANS ? linkMeans >= 1 : means >= 1 && means <= linkMeans;
    return enabled != 0 && linkMode == mode && supportedMeans;
  }

  /** Returns true when a node touches at least one link usable by the generated service. */
  private boolean isNodeConnectedToServiceModeMeans(int nodeId, int mode, int means) {
    if (linkLayer == null) {
      return false;
    }

    for (NodusEsriLayer element : linkLayer) {
      for (int row = 0; row < element.getModel().getRowCount(); row++) {
        List<Object> values = element.getModel().getRecord(row);
        if (!isLinkUsableForService(values, mode, means)) {
          continue;
        }
        int node1 = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NODE1));
        int node2 = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NODE2));
        if (node1 == nodeId || node2 == nodeId) {
          return true;
        }
      }
    }
    return false;
  }

  /** Returns the RealLink used by the service path graph. */
  private RealLink getServicePathRealLink(int linkId, OMGraphic graphic, List<Object> values) {
    if (graphic == null) {
      throw new IllegalStateException(
          MessageFormat.format("Link {0} has no graphic.", formatIdentifier(linkId)));
    }

    OMGraphic node1 = getOMGraphic(JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NODE1)), TYPE_NODE);
    OMGraphic node2 = getOMGraphic(JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NODE2)), TYPE_NODE);
    return RealLinkInitializer.initializeRealLink(graphic, values, node1, node2, false);
  }

  /** Returns the non-negative RealLink length used as weight in the service path graph. */
  private double getServicePathWeight(int linkId, RealLink realLink) {
    double length = realLink.getLength();
    if (Double.isFinite(length) && length >= 0) {
      return length;
    }

    throw new IllegalStateException(
        MessageFormat.format("Link {0} has no valid RealLink length.", formatIdentifier(linkId)));
  }

  /** Validates that a link supports the requested service mode/means pair. */
  private void validateServiceLinkModeMeans(int linkId, int mode, int means) {
    for (NodusEsriLayer element : linkLayer) {
      int row = element.getNumIndex(linkId);
      if (row == -1) {
        continue;
      }
      List<Object> values = element.getModel().getRecord(row);
      if (isLinkUsableForService(values, mode, means)) {
        return;
      }

      throw new IllegalArgumentException(
          MessageFormat.format(
              "Link {0} is not enabled or does not support mode {1}, means {2}.",
              formatIdentifier(linkId), formatIdentifier(mode), formatIdentifier(means)));
    }
  }

  /** Returns the end nodes of a service line. */
  private LinkedList<Integer> getServiceEndNodes(TransportService service) {
    Map<Integer, Integer> occurrences = new HashMap<>();
    Iterator<OMGraphic> it = service.getLinks().iterator();
    while (it.hasNext()) {
      int[] endpoints = getLinkEndpointNodeIds(it.next());
      if (endpoints == null) {
        continue;
      }
      addNodeOccurrence(occurrences, endpoints[0]);
      addNodeOccurrence(occurrences, endpoints[1]);
    }

    LinkedList<Integer> endNodes = new LinkedList<>();
    for (Map.Entry<Integer, Integer> entry : occurrences.entrySet()) {
      if (entry.getValue().intValue() == 1) {
        endNodes.add(entry.getKey());
      }
    }
    Collections.sort(endNodes);
    return endNodes;
  }

  /**
   * Returns the node walk represented by the ordered links of a service.
   *
   * <p>Each link occurrence is kept separately, so a dead-end access link may appear twice in
   * succession or at different positions in the route.
   */
  private int[] getOrderedServiceRouteNodes(TransportService service) {
    if (service == null || service.getNbLinks() == 0) {
      return null;
    }

    int[][] endpoints = new int[service.getNbLinks()][];
    for (int i = 0; i < endpoints.length; i++) {
      endpoints[i] = getLinkEndpointNodeIds(service.getLinks().get(i));
      if (endpoints[i] == null) {
        return null;
      }
    }

    int[] routeNodes = buildRouteNodes(endpoints, endpoints[0][0]);
    if (routeNodes != null) {
      return routeNodes;
    }
    return buildRouteNodes(endpoints, endpoints[0][1]);
  }

  /** Builds a route node sequence by orienting the first undirected link from a given endpoint. */
  private int[] buildRouteNodes(int[][] endpoints, int startNodeId) {
    int[] routeNodes = new int[endpoints.length + 1];
    routeNodes[0] = startNodeId;
    for (int i = 0; i < endpoints.length; i++) {
      if (!containsNode(endpoints[i], routeNodes[i])) {
        return null;
      }
      routeNodes[i + 1] = otherEndpoint(endpoints[i], routeNodes[i]);
    }
    return routeNodes;
  }

  /** Returns true if an undirected edge contains a node. */
  private boolean containsNode(int[] endpoints, int nodeId) {
    return endpoints[0] == nodeId || endpoints[1] == nodeId;
  }

  /** Returns the endpoint opposite the supplied node on an undirected edge. */
  private int otherEndpoint(int[] endpoints, int nodeId) {
    return endpoints[0] == nodeId ? endpoints[1] : endpoints[0];
  }

  /** Increments a node occurrence count. */
  private void addNodeOccurrence(Map<Integer, Integer> occurrences, int nodeId) {
    Integer count = occurrences.get(nodeId);
    occurrences.put(nodeId, count == null ? 1 : count.intValue() + 1);
  }

  /** Replaces the currently edited service path with a computed route. */
  private void replaceCurrentServicePath(
      LinkedList<Integer> linkIds, List<Integer> routeNodeIds, int mode, int means) {
    if (currentService == null) {
      currentService = new TransportService(getNewServiceId());
    }

    paintService(false);

    LinkedList<OMGraphic> links = new LinkedList<>();
    Iterator<Integer> it = linkIds.iterator();
    while (it.hasNext()) {
      int linkId = it.next().intValue();
      OMGraphic link = getOMGraphic(linkId, TYPE_LINK);
      if (link == null) {
        throw new IllegalArgumentException(
            MessageFormat.format("Link {0} was not found.", formatIdentifier(linkId)));
      }
      links.add(link);
    }

    currentService.setChunks(links);
    currentService.setStops(new LinkedList<>(routeNodeIds));
    currentService.setMode(mode);
    currentService.setMeans(means);

    String validationMessage = getServiceLineValidationMessage(currentService);
    if (validationMessage != null) {
      throw new IllegalArgumentException(
          MessageFormat.format("The service line is not valid because {0}.", validationMessage));
    }

    repaintLinkLayers();
    paintService(true);
  }

  /** Displays a shortest-path creation error. */
  private void showShortestPathError(String message) {
    if (message == null || message.isBlank()) {
      message =
          i18n.get(
              ServiceHandler.class,
              "Shortest_path_error",
              "The shortest-path service line could not be computed");
    }
    logServiceLineEdit("Log_Shortest_path_error", "{0}", message);
    JOptionPane.showMessageDialog(
        nodusProject.getMainFrame(), message, NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);
  }

  /**
   * Get the graphic associated to the given link ID.
   *
   * @param linkId The ID of the link (polyline).
   * @param type Type of the element 0 = Node, 1 = Link.
   * @return The graphic, or null if not found.
   */
  private OMGraphic getOMGraphic(int linkId, int type) {
    switch (type) {
      case TYPE_NODE:
        for (NodusEsriLayer element : nodeLayer) {
          int idx = element.getNumIndex(linkId);
          if (idx != -1) {
            return element.getEsriGraphicList().getOMGraphicAt(idx);
          }
        }
        break;

      case TYPE_LINK:
        for (NodusEsriLayer element : linkLayer) {
          int idx = element.getNumIndex(linkId);
          if (idx != -1) {
            return element.getEsriGraphicList().getOMGraphicAt(idx);
          }
        }
        break;
      default:
        break;
    }

    System.err.println("Line chunk " + linkId + " not found!");
    return null;
  }

  /**
   * Resolves the node selected for shortest-path service creation.
   *
   * @param omg Graphic reported by the layer.
   * @param mouseEvent Mouse event that selected the graphic.
   * @return The selected node ID, or null when no nearby node can be found.
   */
  private Integer getShortestPathSelectedNodeId(OMGraphic omg, MouseEvent mouseEvent) {
    int nodeId = getNodeIdForGraphic(omg);
    if (nodeId != -1) {
      return Integer.valueOf(nodeId);
    }

    if (mouseEvent == null) {
      return null;
    }

    return getClosestNodeId(mouseEvent.getX(), mouseEvent.getY());
  }

  /**
   * Gets the ID associated to a node graphic without logging failures.
   *
   * @param omg Graphic to look up.
   * @return The node ID, or -1 if the graphic is not in a node layer.
   */
  private int getNodeIdForGraphic(OMGraphic omg) {
    if (omg == null || nodeLayer == null) {
      return -1;
    }

    for (NodusEsriLayer element : nodeLayer) {
      if (element == null || element.getEsriGraphicList() == null) {
        continue;
      }
      int idx = element.getEsriGraphicList().indexOf(omg);
      if (idx != -1) {
        return JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_NUM));
      }
    }
    return -1;
  }

  /**
   * Finds the closest visible node around a map click.
   *
   * @param x Mouse x-coordinate.
   * @param y Mouse y-coordinate.
   * @return The closest node ID, or null when the click is not close enough to a node.
   */
  private Integer getClosestNodeId(int x, int y) {
    if (nodeLayer == null) {
      return null;
    }

    Integer closestNodeId = null;
    float closestDistance = SHORTEST_PATH_NODE_PICK_DISTANCE;
    for (NodusEsriLayer element : nodeLayer) {
      if (element == null || !element.isVisible() || element.getEsriGraphicList() == null) {
        continue;
      }
      for (int i = 0; i < element.getEsriGraphicList().size(); i++) {
        OMGraphic nodeGraphic = element.getEsriGraphicList().getOMGraphicAt(i);
        if (nodeGraphic == null || !nodeGraphic.isVisible()) {
          continue;
        }

        float distance = nodeGraphic.distance(x, y);
        if (distance <= closestDistance) {
          closestDistance = distance;
          closestNodeId =
              Integer.valueOf(
                  JDBCUtils.getInt(element.getModel().getValueAt(i, NodusC.DBF_IDX_NUM)));
        }
      }
    }

    return closestNodeId;
  }

  /**
   * Gets the ID associated to a given graphic.
   *
   * @param omg The graphic for which the ID must be found.
   * @param type Type of the element 0 = Node, 1 = Polyline
   * @return the ID of the graphic, or -1 if not found.
   */
  private int getOMGraphicID(OMGraphic omg, int type) {
    switch (type) {
      case TYPE_NODE:
        for (NodusEsriLayer element : nodeLayer) {
          int idx = element.getEsriGraphicList().indexOf(omg);
          if (idx != -1) {
            return JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_NUM));
          }
        }
        break;

      case TYPE_LINK:
        for (NodusEsriLayer element : linkLayer) {

          int idx = element.getEsriGraphicList().indexOf(omg);
          if (idx != -1) {
            return JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_NUM));
          }
        }
        break;

      default:
        break;
    }

    System.err.println("Graphic not found!");
    return -1;
  }

  /**
   * Returns the TransportService which name is passed as parameter.
   *
   * @param serviceName The name of the service.
   * @return The TransportService, or null if not found.
   */
  public TransportService getService(String serviceName) {
    return services.get(serviceName);
  }

  /**
   * Returns the name of the table that contains the headers of the services.
   *
   * @return The table name.
   */
  public String getServiceHeaderTableName() {
    return servicesHeaderTableName;
  }

  /**
   * Finds the ID of the service which name is passed as parameter.
   *
   * @param serviceName The name of the service.
   * @return The ID of the service, or -1 if not found.
   */
  public int getServiceId(String serviceName) {

    TransportService l = services.get(serviceName);
    if (l == null) {
      return -1;
    }
    return l.getId();
  }

  /**
   * Returns the name of the details table for the service.
   *
   * @return The name of the details detable.
   */
  public String getServiceLinkDetailTableName() {
    return servicesLinksTableName;
  }

  /**
   * Retrieves the list of the names of the services that use a given link.
   *
   * @param linkId The ID of the link.
   * @return Linked list of service names.
   */
  public LinkedList<String> getServiceNamesForLink(int linkId) {
    LinkedList<String> serviceNames = new LinkedList<>();

    OMGraphic omg = getOMGraphic(linkId, TYPE_LINK);

    Iterator<String> it = getServiceNamesIterator();
    while (it.hasNext()) {
      String currentName = it.next();
      TransportService s = services.get(currentName);
      if (s.contains(omg)) {
        serviceNames.add(currentName);
      }
    }
    return serviceNames;
  }

  /**
   * Retrieves the list of service IDs that use a given link.
   *
   * @param linkId The ID of the link.
   * @return Linked list of service IDs.
   */
  public LinkedList<Integer> getServicesForLink(int linkId) {
    LinkedList<Integer> serviceIds = new LinkedList<>();

    OMGraphic omg = getOMGraphic(linkId, TYPE_LINK);
    if (omg == null) {
      return serviceIds;
    }

    Iterator<TransportService> it = services.values().iterator();
    while (it.hasNext()) {
      TransportService service = it.next();
      if (service.contains(omg)) {
        serviceIds.add(Integer.valueOf(service.getId()));
      }
    }
    return serviceIds;
  }

  /**
   * Returns every ordered service-route occurrence that uses a physical link.
   *
   * <p>The same service can occur more than once when a route enters and leaves a dead-end stop
   * over the same access link.
   *
   * @param linkId The physical link ID.
   * @return Ordered route occurrences for the link.
   */
  public LinkedList<ServiceLinkOccurrence> getServiceLinkOccurrencesForLink(int linkId) {
    LinkedList<ServiceLinkOccurrence> occurrences =
        serviceLinkOccurrencesForVirtualNetwork.get(Integer.valueOf(linkId));
    return occurrences == null ? new LinkedList<>() : occurrences;
  }

  /**
   * Tests whether a service uses a given link.
   *
   * @param serviceName The service name.
   * @param linkId The link ID.
   * @return true if the service exists and contains the link.
   */
  public boolean serviceUsesLink(String serviceName, int linkId) {
    TransportService service = services.get(serviceName);
    if (service == null) {
      return false;
    }

    OMGraphic omg = getOMGraphic(linkId, TYPE_LINK);
    return omg != null && service.contains(omg);
  }

  /**
   * Retrieves a Map containing the list of services that pass along a given node.
   *
   * @param nodeId The ID of the node to check.
   * @return A TreeMap containing the services. The Boolean value associated to each name is set to
   *     true if the service stops at this node.
   */
  public TreeMap<String, Boolean> getServiceNamesForNode(int nodeId) {

    TreeMap<String, Boolean> serviceNames = new TreeMap<>();
    ;
    List<Object> values;
    for (NodusEsriLayer element : linkLayer) {
      for (int i = 0; i < element.getModel().getRowCount(); i++) {
        values = element.getModel().getRecord(i);
        int node1Id = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NODE1));
        int node2Id = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NODE2));
        if (nodeId == node1Id || nodeId == node2Id) {
          int linkId = JDBCUtils.getInt(values.get(NodusC.DBF_IDX_NUM));
          OMGraphic omg = getOMGraphic(linkId, TYPE_LINK);
          Iterator<String> it = getServiceNamesIterator();
          while (it.hasNext()) {
            String currentName = it.next();
            TransportService s = services.get(currentName);
            if (s.contains(omg)) {
              if (s.contains(nodeId)) {
                if (!serviceNames.containsKey(currentName) || serviceNames.get(currentName)) {
                  serviceNames.put(s.getName(), true);
                }
              } else {
                serviceNames.put(s.getName(), false);
              }
            }
          }
        }
      }
    }
    return serviceNames;
  }

  /**
   * Gets an iterator on the service names.
   *
   * @return The iterator on the service names.
   */
  public Iterator<String> getServiceNamesIterator() {
    return services.namesIterator();
  }

  /**
   * Returns the name of the table that contains the details of the stop nodes.
   *
   * @return The name of the table that contains the details of the stop nodes.
   */
  public String getServiceStopDetailTableName() {
    return serviceStopsTableName;
  }

  /**
   * Retrieves the value of the "tranship" field of a node.
   *
   * @param nodeId The ID of a node.
   * @return The value of the "tranship" field of the node.
   */
  public int getTranship(int nodeId) {
    for (NodusEsriLayer element : nodeLayer) {
      int idx = element.getNumIndex(nodeId);
      if (idx != -1) {
        OMGraphic omg = element.getEsriGraphicList().getOMGraphicAt(idx);
        int id = element.getEsriGraphicList().indexOf(omg);
        if (id != -1) {
          return JDBCUtils.getInt(element.getModel().getValueAt(idx, NodusC.DBF_IDX_TRANSHIP));
        }
      }
    }

    return -1;
  }

  /**
   * Tests if the service editor GUI is currently displayed.
   *
   * @return True if the dialog box is visible.
   */
  public boolean isGUIVisible() {
    return serviceEditorDlg.isVisible();
  }

  /**
   * Returns true if the service manager is listening, i.e. if links can be added or removed.
   *
   * @return True if links can be added or removed.
   */
  public boolean isListening() {
    return listening;
  }

  /**
   * Checks if a node is a stop point for a service.
   *
   * @param nodeId The ID of a node.
   * @param serviceId The ID of a service
   * @return True if the node corresponds to a stop point along the service.
   */
  public boolean isNodeStopService(int nodeId, int serviceId) {
    return services.containsStop(serviceId, nodeId);
  }

  /** Loads service tables imported after the project opened, without replacing pending edits. */
  void loadServicesForEditor() {
    if (mustBeSaved
        || !services.isEmpty()
        || (serviceEditorDlg != null && serviceEditorDlg.isVisible())) {
      return;
    }
    if (JDBCUtils.tableExists(servicesHeaderTableName)
        && JDBCUtils.tableExists(servicesLinksTableName)
        && JDBCUtils.tableExists(serviceStopsTableName)) {
      loadService();
    }
  }

  /** Load the services from the database. */
  private void loadService() {

    // Tables must exists
    if (!JDBCUtils.tableExists(servicesHeaderTableName)) {
      return;
    }

    // OK, load
    try {
      // connect to database and execute query
      jdbcConnection = nodusProject.getMainJDBCConnection();
      boolean linksHavePathIndex =
          JDBCUtils.hasField(servicesLinksTableName, NodusC.DBF_PATH_INDEX);

      ServiceDatabase database =
          new ServiceDatabase(
              jdbcConnection,
              servicesHeaderTableName,
              servicesLinksTableName,
              serviceStopsTableName);
      List<TransportService> loaded =
          database.load(linksHavePathIndex, linkId -> getOMGraphic(linkId, TYPE_LINK));
      for (TransportService service : loaded) {
        services.put(service.getName(), service);
      }

      final boolean saveAttempted = validateLoadedServices();
      if (!linksHavePathIndex && !saveAttempted && !saveServices()) {
        // Keep the loaded route order available for retry if its migration could not be saved.
        mustBeSaved = true;
      }

    } catch (Exception ex) {
      reportDatabaseError(ex);
    }
  }

  /**
   * Presents a service persistence error.
   *
   * @param error Database or service loading failure.
   */
  protected void reportDatabaseError(Exception error) {
    JOptionPane.showMessageDialog(null, error.toString(), "SQL error", JOptionPane.ERROR_MESSAGE);
  }

  /**
   * Asks whether invalid loaded services should be deleted.
   *
   * @param details Descriptions of the invalid service lines.
   * @return True if deletion was requested.
   */
  protected boolean confirmInvalidServicesDeletion(String details) {
    return JOptionPane.showConfirmDialog(
            nodusProject.getMainFrame(),
            MessageFormat.format(
                i18n.get(
                    ServiceHandler.class,
                    "InvalidLine_Delete_question",
                    "The following service lines are invalid:\n\n{0}\nDelete them from the"
                        + " database tables?"),
                details),
            NodusC.APPNAME,
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION;
  }

  /** Warns about invalid services and returns whether their deletion required a save attempt. */
  private boolean validateLoadedServices() {
    if (services.isEmpty()) {
      return false;
    }

    ArrayList<String> invalidServiceNames = new ArrayList<>();
    StringBuilder invalidServices = new StringBuilder();
    Iterator<TransportService> it = services.values().iterator();
    while (it.hasNext()) {
      TransportService service = it.next();
      String reason = getServiceLineValidationMessage(service);
      if (reason != null) {
        invalidServiceNames.add(service.getName());
        invalidServices
            .append(
                MessageFormat.format(
                    i18n.get(
                        ServiceHandler.class,
                        "InvalidLine_List_item",
                        "Line {0} ({1}) is not valid because {2}."),
                    formatIdentifier(service.getId()),
                    service.getName(),
                    reason))
            .append('\n');
      }
    }

    if (invalidServiceNames.isEmpty()) {
      return false;
    }

    if (confirmInvalidServicesDeletion(invalidServices.toString())) {
      Iterator<String> invalidServiceNameIterator = invalidServiceNames.iterator();
      while (invalidServiceNameIterator.hasNext()) {
        services.remove(invalidServiceNameIterator.next());
      }
      mustBeSaved = !saveServices();
      return true;
    }
    return false;
  }

  /**
   * Displays a service given by its name.
   *
   * @param serviceName Name of the service to display.
   */
  public void displayService(String serviceName) {

    paintService(false);
    repaintLinkLayers();

    // Get the line to edit
    TransportService s = services.get(serviceName);
    if (s == null) {
      s = new TransportService(getNewServiceId());
      if (serviceName.compareTo("") != 0) {
        services.put(serviceName, s);
      }
    }
    currentService = s;
    if (serviceEditorDlg.isVisible()) {

      serviceEditorDlg.selectService(serviceName);
    }
    paintService(true);
  }

  /** Restores the map visibility from before the service map filters were applied. */
  public void clearLineView() {
    if (lineViewGraphicVisibility == null || lineViewLayerVisibility == null) {
      return;
    }

    for (Map.Entry<OMGraphic, Boolean> entry : lineViewGraphicVisibility.entrySet()) {
      OMGraphic graphic = entry.getKey();
      if (graphic != null) {
        graphic.setVisible(entry.getValue().booleanValue());
      }
    }

    for (Map.Entry<NodusEsriLayer, Boolean> entry : lineViewLayerVisibility.entrySet()) {
      NodusEsriLayer layer = entry.getKey();
      if (layer != null) {
        boolean visible = entry.getValue().booleanValue();
        layer.setVisible(visible);
        if (layer.getLocationHandler() != null) {
          layer.getLocationHandler().setVisible(visible);
        }
      }
    }

    repaintLineViewLayers();
    lineViewGraphicVisibility.clear();
    lineViewLayerVisibility.clear();
    lineViewLayers.clear();
  }

  /**
   * Filters the map so only links belonging to the selected service remain visible on their layers.
   *
   * @param service The service to isolate on the map.
   */
  public void displayLineView(TransportService service) {
    displayLineView(service, false);
  }

  /**
   * Filters the map so only links belonging to the selected service remain visible on the layers
   * touched by that service.
   *
   * @param service The service to isolate on the map.
   * @param hideIrrelevantLayers True to hide complete node and link layers that do not contain any
   *     part of the service.
   */
  public void displayLineView(TransportService service, boolean hideIrrelevantLayers) {
    displayServiceMapView(service, true, hideIrrelevantLayers);
  }

  /**
   * Applies the two service map filters independently.
   *
   * @param service The selected service, or null to restore the normal view.
   * @param lineView True to hide non-service links on layers touched by the service.
   * @param hideIrrelevantLayers True to hide entire layers unrelated to the service.
   */
  public void displayServiceMapView(
      TransportService service, boolean lineView, boolean hideIrrelevantLayers) {
    clearLineView();
    if ((!lineView && !hideIrrelevantLayers)
        || service == null
        || service.getNbLinks() == 0
        || linkLayer == null) {
      return;
    }

    Set<OMGraphic> serviceLinks = new HashSet<>(service.getLinks());
    if (lineView) {
      hideNonServiceLinks(serviceLinks);
    }
    if (hideIrrelevantLayers) {
      hideIrrelevantLineViewLayers(serviceLinks);
    }
    repaintLineViewLayers();
  }

  /** Hides non-service links on layers touched by the service. */
  private void hideNonServiceLinks(Set<OMGraphic> serviceLinks) {
    for (NodusEsriLayer element : linkLayer) {
      if (element == null || !lineViewLayerContainsServiceLink(element, serviceLinks)) {
        continue;
      }

      lineViewLayers.add(element);
      Iterator<?> it = element.getEsriGraphicList().iterator();
      while (it.hasNext()) {
        OMGraphic graphic = (OMGraphic) it.next();
        if (graphic != null) {
          boolean wasVisible = graphic.isVisible();
          lineViewGraphicVisibility.put(graphic, Boolean.valueOf(wasVisible));
          graphic.setVisible(serviceLinks.contains(graphic) && wasVisible);
        }
      }
    }
  }

  /** Hides link layers without a service link and node layers without a service-link endpoint. */
  private void hideIrrelevantLineViewLayers(Set<OMGraphic> serviceLinks) {
    Set<Integer> serviceNodeIds = getLineViewServiceNodeIds(serviceLinks);

    for (NodusEsriLayer layer : linkLayer) {
      setLineViewLayerRelevant(layer, lineViewLayerContainsServiceLink(layer, serviceLinks));
    }
    if (nodeLayer != null) {
      for (NodusEsriLayer layer : nodeLayer) {
        setLineViewLayerRelevant(layer, lineViewLayerContainsServiceNode(layer, serviceNodeIds));
      }
    }
  }

  /** Returns all node IDs touched by the selected service links. */
  private Set<Integer> getLineViewServiceNodeIds(Set<OMGraphic> serviceLinks) {
    Set<Integer> serviceNodeIds = new HashSet<>();
    for (NodusEsriLayer layer : linkLayer) {
      if (layer == null || layer.getEsriGraphicList() == null || layer.getModel() == null) {
        continue;
      }
      for (OMGraphic serviceLink : serviceLinks) {
        int row = layer.getEsriGraphicList().indexOf(serviceLink);
        if (row != -1) {
          List<Object> record = layer.getModel().getRecord(row);
          serviceNodeIds.add(Integer.valueOf(JDBCUtils.getInt(record.get(NodusC.DBF_IDX_NODE1))));
          serviceNodeIds.add(Integer.valueOf(JDBCUtils.getInt(record.get(NodusC.DBF_IDX_NODE2))));
        }
      }
    }
    return serviceNodeIds;
  }

  /** Returns true when a node layer contains an endpoint of a selected service link. */
  private boolean lineViewLayerContainsServiceNode(
      NodusEsriLayer layer, Set<Integer> serviceNodeIds) {
    if (layer == null) {
      return false;
    }
    for (Integer nodeId : serviceNodeIds) {
      if (layer.getNumIndex(nodeId.intValue()) != -1) {
        return true;
      }
    }
    return false;
  }

  /** Hides an irrelevant layer while preserving its previous visibility. */
  private void setLineViewLayerRelevant(NodusEsriLayer layer, boolean relevant) {
    if (layer == null) {
      return;
    }
    lineViewLayerVisibility.put(layer, Boolean.valueOf(layer.isVisible()));
    lineViewLayers.add(layer);
    if (!relevant) {
      layer.setVisible(false);
      if (layer.getLocationHandler() != null) {
        layer.getLocationHandler().setVisible(false);
      }
    }
  }

  /** Returns true if a layer contains at least one link of the given service. */
  private boolean lineViewLayerContainsServiceLink(
      NodusEsriLayer layer, Set<OMGraphic> serviceLinks) {
    if (layer == null || layer.getEsriGraphicList() == null) {
      return false;
    }
    Iterator<OMGraphic> it = serviceLinks.iterator();
    while (it.hasNext()) {
      if (layer.getEsriGraphicList().contains(it.next())) {
        return true;
      }
    }
    return false;
  }

  /** Repaints the layers touched by the line-view mode. */
  private void repaintLineViewLayers() {
    if (lineViewLayers == null) {
      return;
    }
    for (NodusEsriLayer layer : lineViewLayers) {
      if (layer != null) {
        layer.repaint();
      }
    }
  }

  /** Repaints all link layers so deselected service links are actually cleared from the map. */
  private void repaintLinkLayers() {
    for (NodusEsriLayer element : linkLayer) {
      element.repaint();
    }
  }

  /** Associate the service ID to the real links. */
  public void loadServicesForVirtualNetwork() {
    serviceMaximumMeans.clear();
    serviceLinkOccurrencesForVirtualNetwork.clear();

    // * Clear the already loaded lines
    for (NodusEsriLayer element : linkLayer) {
      Iterator<?> it = element.getEsriGraphicList().iterator();
      while (it.hasNext()) {
        OMGraphic omg = (OMGraphic) it.next();
        RealLink rl = (RealLink) omg.getAttribute(0);
        rl.clearServices();
      }
    }

    /* Load the real links with the list of line id they belong to */
    Iterator<TransportService> it = services.values().iterator();
    while (it.hasNext()) {
      TransportService s = it.next();
      Integer serviceId = Integer.valueOf(s.getId());
      serviceMaximumMeans.put(serviceId, Integer.valueOf(getMaximumMeansForService(s)));
      int[] routeNodes = getOrderedServiceRouteNodes(s);
      Iterator<OMGraphic> it2 = s.getLinks().iterator();
      int pathIndex = 0;
      while (it2.hasNext()) {
        OMGraphic omg = it2.next();
        RealLink rl = (RealLink) omg.getAttribute(0);
        rl.addService(s.getId());

        int linkId = getOMGraphicID(omg, TYPE_LINK);
        if (linkId != -1 && routeNodes != null) {
          Integer linkKey = Integer.valueOf(linkId);
          LinkedList<ServiceLinkOccurrence> occurrences =
              serviceLinkOccurrencesForVirtualNetwork.get(linkKey);
          if (occurrences == null) {
            occurrences = new LinkedList<>();
            serviceLinkOccurrencesForVirtualNetwork.put(linkKey, occurrences);
          }
          occurrences.add(
              new ServiceLinkOccurrence(s.getId(), pathIndex, routeNodes[pathIndex + 1]));
        }
        pathIndex++;
      }
    }
  }

  /** Returns a service by numeric ID, or null when no such service exists. */
  private TransportService getServiceById(int serviceId) {
    return services.getById(serviceId);
  }

  /** Returns the highest means supported by every enabled link of a service line. */
  private int getMaximumMeansForService(TransportService service) {
    int maximumMeans = NodusC.MAXMM - 1;
    boolean foundLink = false;
    Iterator<OMGraphic> it = service.getLinks().iterator();
    while (it.hasNext()) {
      int[] linkData = getServiceLinkData(it.next());
      if (linkData == null || linkData[3] == 0 || linkData[1] != service.getMode()) {
        return 0;
      }
      maximumMeans = Math.min(maximumMeans, linkData[2]);
      foundLink = true;
    }
    return foundLink ? Math.max(0, maximumMeans) : 0;
  }

  /**
   * Update the display of the service.
   *
   * @param select If true, the service will be selected (highlighted) on the map.
   */
  public void paintService(boolean select) {
    if (currentService == null || currentService.getNbLinks() == 0 || nodusProject == null) {
      return;
    }

    Graphics serviceGraphics = nodusProject.getNodusMapPanel().getMapBean().getGraphics();
    if (serviceGraphics == null) {
      return;
    }

    try {
      Iterator<OMGraphic> it = currentService.getLinks().iterator();
      while (it.hasNext()) {
        OMGraphic omg = it.next();
        if (omg != null) {
          omg.setSelectPaint(java.awt.Color.GREEN);
          omg.setSelected(select);
          omg.render(serviceGraphics);
        }
      }
    } finally {
      serviceGraphics.dispose();
    }
  }

  /**
   * Draws the edited route above a link layer without relying on its transient selection state.
   *
   * @param graphics The graphics context to draw on.
   * @param visibleGraphics The list of graphics currently visible on the map.
   */
  public void renderCurrentServiceOverlay(Graphics graphics, OMGraphicList visibleGraphics) {
    if (graphics == null || visibleGraphics == null || currentService == null) {
      return;
    }

    Set<OMGraphic> serviceLinks = new HashSet<>(currentService.getLinks());
    Graphics overlayGraphics = graphics.create();
    try {
      renderServiceLinksInList(overlayGraphics, visibleGraphics, serviceLinks);
    } finally {
      overlayGraphics.dispose();
    }
  }

  private void renderServiceLinksInList(
      Graphics graphics, OMGraphicList visibleGraphics, Set<OMGraphic> serviceLinks) {
    for (OMGraphic graphic : visibleGraphics) {
      if (graphic instanceof OMGraphicList) {
        renderServiceLinksInList(graphics, (OMGraphicList) graphic, serviceLinks);
      } else if (graphic != null && graphic.isVisible() && serviceLinks.remove(graphic)) {
        Paint selectPaint = graphic.getSelectPaint();
        Stroke stroke = graphic.getStroke();
        boolean selected = graphic.isSelected();
        try {
          graphic.setSelectPaint(Color.GREEN);
          graphic.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
          graphic.setSelected(true);
          graphic.render(graphics);
        } finally {
          graphic.setSelected(selected);
          graphic.setStroke(stroke);
          graphic.setSelectPaint(selectPaint);
        }
      }
    }
  }

  /**
   * Removes service from the list.
   *
   * @param serviceName Name of the service to remove.
   */
  public void removeService(String serviceName) {

    // Get the service to edit
    TransportService s = services.get(serviceName);

    if (s != null) {
      currentService = s;
      paintService(false);
      services.remove(serviceName);
      currentService = null;
      setListening(false);
      mustBeSaved();
    }
  }

  /** Resets the currently edited service. */
  public void resetService() {
    shortestPathNodeIds.clear();
    if (currentService != null) {
      setListening(false);
      paintService(false);
      currentService = null;
      repaintLinkLayers();
    }
  }

  /** Prepares empty header/detail database tables to store the services. */
  public void resetServicesTables() {
    try {
      jdbcConnection = nodusProject.getMainJDBCConnection();
      if (jdbcConnection == null) {
        throw new SQLException("No project database connection");
      }
      if (hasCommittingSchemaChanges()) {
        try (Connection connection = openSchemaConnection()) {
          final String schema = jdbcConnection.getSchema();
          if (schema != null) {
            connection.setSchema(schema);
          }
          serviceDatabase(connection).prepare(true);
        }
      } else {
        serviceDatabase(jdbcConnection).prepare(true);
      }
    } catch (SQLException ex) {
      reportDatabaseError(ex);
    }
  }

  /**
   * Saves a service in the list.
   *
   * @param service The service to save.
   */
  public void saveService(TransportService service) {
    services.save(service);
  }

  /**
   * Set the state of the editing process.
   *
   * @param listening If true, links can be added/removed.
   */
  public void setListening(boolean listening) {
    this.listening = listening;
    if (listening) {
      // Set the appropriate mouse mode
      nodusProject.getNodusMapPanel().setActiveMouseMode(SelectMouseMode.modeID);
    } else {
      nodusProject.getNodusMapPanel().setActiveMouseMode(NavMouseMode.modeID);
    }
  }

  /**
   * Sets the stops of the service.
   *
   * @param nodeId The ID of the node.
   * @param serviceNames A TreeMap containing all the services the node belongs to.
   */
  public void setStops(int nodeId, TreeMap<String, Boolean> serviceNames) {
    Iterator<String> it = serviceNames.keySet().iterator();
    while (it.hasNext()) {
      String serviceName = it.next();
      TransportService s = services.get(serviceName);
      if (s.contains(nodeId)) {
        s.removeStop(nodeId);
      }
      if (serviceNames.get(serviceName)) {
        s.addStop(nodeId);
      }
    }

    mustBeSaved();
  }

  /** Displays the GUI. */
  public void showGUI() {
    loadServicesForEditor();
    serviceEditorDlg.showAllServices();
  }

  /**
   * Displays the GUI restricted to services that use a given link.
   *
   * @param linkId The link ID.
   */
  public void showGUIForLink(int linkId) {
    loadServicesForEditor();
    serviceEditorDlg.showServicesForLink(linkId);
  }
}
