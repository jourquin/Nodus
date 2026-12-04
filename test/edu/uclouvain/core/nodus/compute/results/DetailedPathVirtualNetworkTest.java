/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.compute.results;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.layer.shape.jung.JungVirtualLink;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.compute.virtual.VirtualLink;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

@ResourceLock("JDBCUtils")
class DetailedPathVirtualNetworkTest {
  @TempDir Path directory;

  @Test
  void savedPathQueryScopesBothLinksAndNodesOnH2() throws Exception {
    savedPathQueryScopesBothLinksAndNodes(false);
  }

  @Test
  void savedPathQueryScopesBothLinksAndNodesOnHsql() throws Exception {
    savedPathQueryScopesBothLinksAndNodes(true);
  }

  private void savedPathQueryScopesBothLinksAndNodes(boolean hsql) throws Exception {
    try (ResultsFixture fixture = new ResultsFixture(directory, hsql)) {
      selectionTables(fixture);
      fixture.execute(
          "INSERT INTO results0_header VALUES "
              + "(1, 1, 1, 3, 11, 0, 1), (2, 2, 1, 3, 9, 0, 1), (3, 1, 4, 3, 100, 0, 1)");
      fixture.execute(
          "INSERT INTO results0_detail VALUES "
              + "(1, 20, 1, 1), (2, 10, 1, 1), (1, 10, 1, 1), (2, 20, 1, 1),"
              + "(3, -40, 1, 1), (3, 20, 1, 1)");
      arc(fixture, -1, 0, -1, 10, 0, 2, 11, 9);
      arc(fixture, -1, 10, 2, 10, 0, 0, 11, 9);
      arc(fixture, 2, 10, -2, 20, 0, 1, 11, 9);
      arc(fixture, -2, 20, 3, 20, 0, 0, 111, 9);
      arc(fixture, 3, 20, 3, 0, 0, 3, 111, 9);
      arc(fixture, -3, 20, 2, 20, 0, 0, 400, 0);
      arc(fixture, -4, 0, -4, 40, 0, 2, 100, 0);
      arc(fixture, -4, 40, 2, 40, 0, 0, 100, 0);
      arc(fixture, 2, 40, -2, 20, 0, 1, 100, 0);
      String legacy =
          DetailedPathSelection.defaultQuery(fixture.project, 0)
              .replace(", \"RESULTS0_DETAIL\".\"PATHIDX\"", "")
              .replace("\"RESULTS0_DETAIL\"", "RESULTS0_DETAIL")
              .replace("\"RESULTS0_HEADER\"", "RESULTS0_HEADER")
              .replace(".\"PATHIDX\"", ".PATHIDX")
              .replace(".\"LINK\"", ".LINK")
              .replace("= ?? AND", "IN (1, 2) AND")
              .replaceFirst("= \\?{3}", "= 1")
              .replaceFirst("= \\?{3}", "= 3");
      assertFalse(legacy.contains(", RESULTS0_DETAIL.PATHIDX FROM"));
      ResultsFixture.Links map = new ResultsFixture.Links(fixture, false, false);
      SwingUtilities.invokeAndWait(() -> assertTrue(map.displayPath(legacy)));

      DetailedPathSelection selection = DetailedPathSelection.displayedOn(fixture.panel);
      assertNotNull(selection);
      assertEquals(Set.of(1, 2), selection.pathIds());
      assertEquals(20, fixture.object(true, 20).getResult());
      fixture.properties.setProperty(NodusC.PROP_SCENARIO, "1");
      assertNull(DetailedPathSelection.displayedOn(fixture.panel));
      fixture.properties.remove(NodusC.PROP_SCENARIO);

      JungVirtualLink movement = only(fixture, selection, false, 20);
      assertEquals(-2, movement.getOriginJungVirtualNode().getNode());
      assertEquals(3, movement.getDestinationJungVirtualNode().getNode());
      assertTotals(movement, VirtualLink.TYPE_MOVE, 20, 5);
      assertEquals(3.9, movement.getUnitCost(), 1e-9);

      JungVirtualLink transit = only(fixture, selection, true, 2);
      assertTotals(transit, VirtualLink.TYPE_TRANSIT, 20, 5);
      assertEquals(10, transit.getOriginJungVirtualNode().getLink());
      assertTotals(only(fixture, selection, true, 1), VirtualLink.TYPE_LOAD, 20, 5);
      assertTotals(only(fixture, selection, true, 3), VirtualLink.TYPE_UNLOAD, 20, 5);
      assertTrue(DetailedPathVirtualNetwork.read(fixture.project, selection, true, 4).isEmpty());

      SwingUtilities.invokeAndWait(
          () -> assertTrue(map.displayVolumes("SELECT 20, 120 FROM results0_header")));
      assertNull(DetailedPathSelection.displayedOn(fixture.panel));
      fixture.assertClean();
    }
  }

  @Test
  void generatedQueriesQuoteConfiguredPrefixesAndRetainTheTimeFilter() throws Exception {
    try (ResultsFixture fixture = new ResultsFixture(directory, true)) {
      selectionTables(fixture);
      fixture.execute(
          "INSERT INTO results0_header VALUES (1, 1, 1, 3, 11, 0, 1), (2, 1, 1, 3, 9, 30, 1)");
      fixture.execute("INSERT INTO results0_detail VALUES (1, 10, 1, 1), (2, 20, 1, 1)");
      fixture.execute("ALTER TABLE results0_header RENAME TO \"MY-PATH0_HEADER\"");
      fixture.execute("ALTER TABLE results0_detail RENAME TO \"MY-PATH0_DETAIL\"");
      fixture.properties.setProperty(NodusC.PROP_PATH_TABLE_PREFIX, "my-path");
      String query = DetailedPathSelection.defaultQuery(fixture.project, 0);
      assertTrue(query.contains("\"TIME\" = ???"));
      String sql = query.replace("= ?? AND", "= 1 AND")
          .replaceFirst("= \\?{3}", "= 1").replaceFirst("= \\?{3}", "= 3").replace("???", "30");
      ResultsFixture.Links map = new ResultsFixture.Links(fixture, false, false);
      SwingUtilities.invokeAndWait(() -> assertTrue(map.displayPath(sql)));
      assertEquals(Set.of(2), DetailedPathSelection.displayedOn(fixture.panel).pathIds());
    }
  }

  @Test
  void countsRepeatedMovementsAndDoesNotCountDynamicHeadersTwice() throws Exception {
    try (ResultsFixture fixture = new ResultsFixture(directory, false)) {
      selectionTables(fixture);
      fixture.execute(
          "INSERT INTO results0_header VALUES (1, 1, 1, 3, 11, 0, 0), (1, 1, 1, 3, 11, 30, 1)");
      fixture.execute(
          "INSERT INTO results0_detail VALUES "
              + "(1, 10, 1, 1), (1, 10, 1, 1), (1, 20, 1, 1), (1, 40, 1, 1), (1, -30, 1, 1)");
      arc(fixture, -1, 0, -1, 10, 0, 2, 11, 0);
      arc(fixture, -1, 10, 2, 10, 0, 0, 22, 0);
      arc(fixture, 2, 10, -2, 40, 0, 1, 11, 0);
      arc(fixture, -2, 40, 4, 40, 0, 0, 11, 0);
      arc(fixture, 4, 40, -4, 30, 0, 1, 11, 0);
      arc(fixture, -4, 30, 1, 30, 0, 0, 11, 0);
      arc(fixture, 1, 30, -1, 10, 0, 1, 11, 0);
      arc(fixture, 2, 10, -2, 20, 0, 1, 11, 0);
      arc(fixture, -2, 20, 3, 20, 0, 0, 11, 0);
      arc(fixture, 3, 20, 3, 0, 0, 3, 11, 0);

      DetailedPathSelection selection = new DetailedPathSelection(0, Set.of(1));
      assertTotals(only(fixture, selection, false, 10), VirtualLink.TYPE_MOVE, 22, 4);
      assertEquals(2, DetailedPathVirtualNetwork.read(fixture.project, selection, true, 2).size());
    }
  }

  @Test
  void refusesToAttributeFlowWhenTwoServicesFitTheSameSavedMovement() throws Exception {
    try (ResultsFixture fixture = new ResultsFixture(directory, false)) {
      selectionTables(fixture);
      fixture.execute("INSERT INTO results0_header VALUES (1, 1, 1, 2, 11, 0, 1)");
      fixture.execute("INSERT INTO results0_detail VALUES (1, 10, 1, 1)");
      for (int service : List.of(1, 2)) {
        arc(fixture, -1, 0, -1, 10, service, 2, 20, 0);
        arc(fixture, -1, 10, 2, 10, service, 0, 20, 0);
        arc(fixture, 2, 10, 2, 0, service, 3, 20, 0);
      }

      DetailedPathSelection selection = new DetailedPathSelection(0, Set.of(1));
      assertThrows(
          SQLException.class,
          () -> DetailedPathVirtualNetwork.read(fixture.project, selection, false, 10));
      assertThrows(
          SQLException.class,
          () ->
              DetailedPathVirtualNetwork.read(
                  fixture.project, new DetailedPathSelection(0, null), true, 2));
    }
  }

  private static void selectionTables(ResultsFixture fixture) throws SQLException {
    fixture.execute(
        "CREATE TABLE results0_header "
            + "(pathidx INTEGER, grp INTEGER, org INTEGER, dst INTEGER, qty DECIMAL(13,3), "
            + "\"TIME\" INTEGER, "
            + NodusC.DBF_ULMODE
            + " INTEGER)");
    fixture.execute(
        "CREATE TABLE results0_detail "
            + "(pathidx INTEGER, link INTEGER, mode INTEGER, means INTEGER)");
    fixture.execute(
        "CREATE TABLE results_vnet0 "
            + "(node1 INTEGER, link1 INTEGER, mode1 INTEGER, means1 INTEGER, service1 INTEGER, "
            + "node2 INTEGER, link2 INTEGER, mode2 INTEGER, means2 INTEGER, service2 INTEGER, "
            + "vtype INTEGER, qty1 INTEGER, qty2 INTEGER, ucost1 INTEGER, ucost2 INTEGER)");
  }

  private static void arc(
      ResultsFixture fixture,
      int from,
      int link1,
      int to,
      int link2,
      int service,
      int type,
      int qty1,
      int qty2)
      throws SQLException {
    int fromMode = link1 == 0 ? 0 : 1;
    int toMode = link2 == 0 ? 0 : 1;
    fixture.execute(
        String.format(
            "INSERT INTO results_vnet0 VALUES (%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,3,5)",
            from,
            link1,
            fromMode,
            fromMode,
            fromMode * service,
            to,
            link2,
            toMode,
            toMode,
            toMode * service,
            type,
            qty1,
            qty2));
  }

  private static JungVirtualLink only(
      ResultsFixture fixture, DetailedPathSelection selection, boolean node, int id)
      throws Exception {
    List<JungVirtualLink> rows =
        DetailedPathVirtualNetwork.read(fixture.project, selection, node, id);
    assertEquals(1, rows.size());
    return rows.get(0);
  }

  private static void assertTotals(JungVirtualLink link, int type, double qty, double vehicles) {
    assertEquals(type, link.getType());
    assertEquals(qty, link.getQuantity());
    assertEquals(vehicles, link.getVehicles());
  }
}
