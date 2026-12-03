/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.compute.assign;

import static edu.uclouvain.core.nodus.compute.assign.ComputingTimesTestSupport.capture;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.bbn.openmap.Environment;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.compute.assign.workers.AssignmentWorker;
import edu.uclouvain.core.nodus.compute.modalsplit.ModalSplitMethod;
import edu.uclouvain.core.nodus.compute.modalsplit.PathsForMode;
import edu.uclouvain.core.nodus.compute.modalsplit.Proportional;
import edu.uclouvain.core.nodus.compute.od.ODCell;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.opentest4j.AssertionFailedError;

/** Verifies console statistics and executable SQL from real assignment workers. */
@Tag("integration")
@ResourceLock("JDBCUtils")
@ResourceLock(Resources.SYSTEM_OUT)
@Timeout(30)
class AssignmentLostPathsIntegrationTest {
  @TempDir Path directory;

  @TestFactory
  List<DynamicTest> everyAssignmentReportsStatisticsAndSavesCleanupSqlOnBothDatabases() {
    List<DynamicTest> tests = new ArrayList<>();
    for (boolean hsql : new boolean[] {false, true}) {
      for (int method = 0; method <= 8; method++) {
        final int selectedMethod = method;
        List<String> models =
            isMultiFlow(method) ? List.of("Proportional", "MNL", "MNP") : List.of("Proportional");
        for (String model : models) {
          tests.add(
              dynamicTest(
                  "method=" + method + "/" + model + "/HSQLDB=" + hsql,
                  () -> verifyLostPaths(hsql, selectedMethod, model)));
        }
      }
    }
    return tests;
  }

  private static boolean isMultiFlow(int method) {
    return method == Assignment.FAST_MULTI_FLOW || method == Assignment.EXACT_MULTI_FLOW;
  }

  private void verifyLostPaths(boolean hsql, int method, String modalChoice) throws Exception {
    try (AssignmentTestProject project = disconnectedProject(hsql)) {
      final String table = hsql ? "mini-od" : "mini_od";
      final String quotedTable = hsql ? "\"mini-od\"" : "\"MINI_OD\"";
      AssignmentParameters parameters = parameters(project, method);
      if (hsql) {
        project.execute("ALTER TABLE mini_od RENAME TO " + quotedTable);
      }
      parameters.setODMatrix(table);
      parameters.setModalSplitMethodName(modalChoice);
      Assignment assignment = assignment(parameters, method);
      int defaultsWarnings = "Proportional".equals(modalChoice) ? 0 : 1;
      String output = capture(() -> project.run(assignment, 2, defaultsWarnings));
      assertEquals(300, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 0.001);
      assertFalse(output.contains("No path:"), output);
      assertFalse(output.contains("delete from "));
      assertEquals(4, project.number("SELECT COUNT(*) FROM " + quotedTable));
      Path script = script(output);
      assertEquals(directory.toAbsolutePath(), script.getParent());
      String sql = Files.readString(script);
      assertTrue(sql.contains("-- Scenario: 1\n"));
      assertTrue(sql.contains("-- Description: Test assignment café\n-- continued\n"));
      assertTrue(
          sql.contains(
              "-- Assignment method: "
                  + assignment.getClass().getSuperclass().getSimpleName()
                  + "\n"));
      assertTrue(sql.contains("-- OD table: " + table + "\n"));
      assertTrue(sql.contains("-- OD filter: qty > 0\n"));
      assertTrue(sql.contains("-- Assignment started: "));
      assertTrue(sql.contains("-- Assignment status: completed\n"));
      assertTrue(sql.contains("-- Threads: 4\n"));
      assertStatistics(output, sql, "Mode", "Mode", 1);
      assertStatistics(output, sql, "Pairs", "Affected directed OD pairs", 2);
      assertStatistics(output, sql, "Keys", "OD/group cleanup keys", 2);
      assertStatistics(output, sql, "Loaded_records", "Loaded OD records", 4);
      assertStatistics(output, sql, "Loaded_quantity", "Loaded quantity (OD units)", quantity(360));
      assertStatistics(output, sql, "Unassigned_records", "Unassigned OD records", 2);
      assertStatistics(
          output, sql, "Unassigned_quantity", "Unassigned quantity (OD units)", quantity(60));
      assertStatistics(output, sql, "Share", "Share of loaded quantity", percent(60.0 / 360));
      List<String> statements =
          sql.lines()
              .filter(line -> !line.startsWith("--"))
              .filter(line -> !line.isBlank())
              .collect(Collectors.toList());
      assertEquals(
          List.of(
              "delete from " + quotedTable + " where grp=1 and org=1 and dst=4;",
              "delete from " + quotedTable + " where grp=2 and org=3 and dst=2;"),
          statements);
      for (String statement : statements) {
        project.execute(statement);
      }
      assertEquals(
          List.of(List.of("1", "1", "2"), List.of("2", "3", "4")),
          project.rows("SELECT grp,org,dst FROM " + quotedTable + " ORDER BY grp"));
    }
  }

  @Test
  void cancelledRunsRetainTheirDiagnosticsAndRetriesPreserveEarlierScripts() throws Exception {
    try (AssignmentTestProject project = disconnectedProject(false)) {
      AssignmentParameters parameters = parameters(project, Assignment.ALL_OR_NOTHING);
      Assignment cancelled =
          new AllOrNothingAssignment(parameters) {
            @Override
            void displayConsoleIfNeeded() {}

            @Override
            public boolean assign() {
              super.assign();
              return false;
            }
          };
      Path first = script(capture(() -> project.runCancelled(cancelled, 2)));
      String original = Files.readString(first);
      assertTrue(original.contains("-- Assignment status: failed/cancelled\n"));
      String partial = label("Partial", "Partial results from a failed or cancelled assignment.");
      assertTrue(original.lines().anyMatch(("-- " + partial)::equals), original);
      Path second = script(capture(() -> project.run(assignment(parameters, 0), 2)));
      assertFalse(first.equals(second));
      assertEquals(original, Files.readString(first));
      assertTrue(Files.readString(second).contains("-- Assignment status: completed\n"));
      assertEquals(4, project.number("SELECT COUNT(*) FROM mini_od"));
    }
  }

  @Test
  void scriptWriteFailureWarnsWithoutInvalidatingAssignmentResults() throws Exception {
    try (AssignmentTestProject project = disconnectedProject(false)) {
      Path blocked = Files.writeString(directory.resolve("blocked"), "Keep this file");
      project.properties.setProperty(NodusC.PROP_PROJECT_DOTPATH, blocked + java.io.File.separator);
      AssignmentParameters parameters = parameters(project, Assignment.ALL_OR_NOTHING);
      String output = capture(() -> project.run(assignment(parameters, 0), 2, 1));
      assertFalse(output.contains("No path:"), output);
      assertFalse(output.contains("Lost-path SQL script:"));
      String unassigned =
          statistic("Unassigned_quantity", "Unassigned quantity (OD units)", quantity(60));
      assertTrue(output.lines().anyMatch(unassigned::equals), output);
      assertEquals("Keep this file", Files.readString(blocked));
      assertEquals(300, project.number("SELECT SUM(qty) FROM mini_paths1_header"));
      assertEquals(4, project.number("SELECT COUNT(*) FROM mini_od"));
    }
  }

  @Test
  void disabledLoggingAndFullyRoutableDemandDoNotCreateScripts() throws Exception {
    try (AssignmentTestProject project = disconnectedProject(false)) {
      AssignmentParameters parameters = parameters(project, Assignment.ALL_OR_NOTHING);
      parameters.setLogLostPaths(false);
      String disabled = capture(() -> project.run(assignment(parameters, 0), 2));
      assertFalse(disabled.contains("No path:"));
      assertFalse(disabled.contains(label("Title", "Lost-path statistics")), disabled);
      project.execute("DELETE FROM mini_od WHERE (org=1 AND dst=4) OR (org=3 AND dst=2)");
      parameters.setLogLostPaths(true);
      String output = capture(() -> project.run(assignment(parameters, 0), 2));
      assertFalse(output.contains("No path:"));
      assertFalse(output.contains("Lost-path SQL script:"));
      String pairs = statistic("Pairs", "Affected directed OD pairs", 0);
      String share = statistic("Share", "Share of loaded quantity", percent(0));
      assertTrue(output.lines().anyMatch(pairs::equals), output);
      assertTrue(output.lines().anyMatch(share::equals), output);
      try (var files = Files.list(directory)) {
        assertFalse(files.anyMatch(file -> file.toString().endsWith(".sql")));
      }
    }
  }

  @Test
  void multiFlowContinuesWithLoggingDisabled() throws Exception {
    for (int method : new int[] {Assignment.FAST_MULTI_FLOW, Assignment.EXACT_MULTI_FLOW}) {
      try (AssignmentTestProject project = disconnectedProject(false)) {
        AssignmentParameters parameters = parameters(project, method);
        parameters.setModalSplitMethodName("MNL");
        parameters.setLogLostPaths(false);
        String output = capture(() -> project.run(assignment(parameters, method), 2, 1));
        assertFalse(output.contains("No path:"));
        assertFalse(output.contains("Lost-path SQL script:"));
        assertEquals(300, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 0.001);
      }
    }
  }

  @Test
  void multiFlowCountsUnassignedRecordsSeparatelyFromCleanupKeys() throws Exception {
    for (int method : new int[] {Assignment.FAST_MULTI_FLOW, Assignment.EXACT_MULTI_FLOW}) {
      try (AssignmentTestProject project = disconnectedProject(false)) {
        project.execute("ALTER TABLE mini_od ADD class INTEGER DEFAULT 0");
        project.execute("INSERT INTO mini_od (grp, org, dst, qty, class) VALUES (1,1,4,5,1)");
        AssignmentParameters parameters = parameters(project, method);
        parameters.setModalSplitMethodName("Proportional");
        parameters.setWhereStmt("(org=1 AND dst=4) OR (org=3 AND dst=2)");
        String output = capture(() -> project.run(assignment(parameters, method), 2));
        assertEquals(0, project.number("SELECT COUNT(*) FROM mini_paths1_header"));
        String sql = Files.readString(script(output));
        assertStatistics(output, sql, "Pairs", "Affected directed OD pairs", 2);
        assertStatistics(output, sql, "Keys", "OD/group cleanup keys", 2);
        assertStatistics(output, sql, "Loaded_records", "Loaded OD records", 3);
        assertStatistics(output, sql, "Unassigned_records", "Unassigned OD records", 3);
        assertStatistics(
            output, sql, "Unassigned_quantity", "Unassigned quantity (OD units)", quantity(65));
        assertStatistics(output, sql, "Share", "Share of loaded quantity", percent(1));
      }
    }
  }

  @Test
  void iterativeAssignmentCountsFilteredRowsOnceAcrossGroupsAndPasses() throws Exception {
    try (AssignmentTestProject project = disconnectedProject(false)) {
      project.execute(
          "INSERT INTO mini_od VALUES (2,1,4,5),(1,1,1,1000),(1,1,99,2000),(1,1,2,9999)");
      AssignmentParameters parameters = parameters(project, Assignment.INCREMENTAL);
      parameters.setWhereStmt("qty < 5000");
      String output = capture(() -> project.run(assignment(parameters, Assignment.INCREMENTAL), 2));
      String sql = Files.readString(script(output));
      assertStatistics(output, sql, "Pairs", "Affected directed OD pairs", 2);
      assertStatistics(output, sql, "Keys", "OD/group cleanup keys", 3);
      assertStatistics(output, sql, "Loaded_records", "Loaded OD records", 5);
      assertStatistics(output, sql, "Loaded_quantity", "Loaded quantity (OD units)", quantity(365));
      assertStatistics(output, sql, "Unassigned_records", "Unassigned OD records", 3);
      assertStatistics(
          output, sql, "Unassigned_quantity", "Unassigned quantity (OD units)", quantity(65));
      assertStatistics(output, sql, "Share", "Share of loaded quantity", percent(65.0 / 365));
    }
  }

  @Test
  void mixedModeAssignmentReportsCombinedLosses() throws Exception {
    try (AssignmentTestProject project = disconnectedProject(false)) {
      AssignmentParameters parameters = parameters(project, Assignment.ALL_OR_NOTHING);
      // Supply an additional modal alternative while retaining the disconnected fixture.
      project.links.getModel().setValueAt(2.0, 1, NodusC.DBF_IDX_MODE);
      for (String variable : List.of("ld", "ul", "tr", "mv", "AVGLOAD", "PCU")) {
        parameters.getCostFunctions().setProperty(
            variable + ".2,1", parameters.getCostFunctions().getProperty(variable + ".1,1"));
      }
      String output =
          capture(() -> project.run(assignment(parameters, Assignment.ALL_OR_NOTHING), 2));
      String sql = Files.readString(script(output));
      assertStatistics(output, sql, "Modes", "Modes (combined)", "1, 2");
      assertStatistics(output, sql, "Share", "Share of loaded quantity", percent(60.0 / 360));
    }
  }

  private static void assertStatistics(
      String output, String sql, String key, String fallback, Object value) {
    String expected = statistic(key, fallback, value);
    assertTrue(output.lines().anyMatch(expected::equals), output);
    assertTrue(sql.lines().anyMatch(("-- " + expected)::equals), sql);
  }

  private static String statistic(String key, String fallback, Object value) {
    return label(key, fallback) + ": " + value;
  }

  private static String label(String key, String fallback) {
    return Environment.getI18n().get(AssignmentLostPaths.class, key, fallback);
  }

  private static String quantity(double value) {
    NumberFormat format = NumberFormat.getNumberInstance();
    format.setMinimumFractionDigits(1);
    return format.format(value);
  }

  private static String percent(double share) {
    NumberFormat format = NumberFormat.getPercentInstance();
    format.setMaximumFractionDigits(4);
    return format.format(share);
  }

  @Test
  void modalChoiceFailureOnFeasibleRoutesRemainsAnAssignmentError() throws Exception {
    try (AssignmentTestProject project = disconnectedProject(false)) {
      AssignmentParameters parameters = parameters(project, Assignment.FAST_MULTI_FLOW);
      parameters.setLogLostPaths(false);
      ModalSplitMethod rejectingMethod =
          new Proportional(project) {
            @Override
            public boolean split(ODCell demand, List<PathsForMode> modes) {
              assertFalse(modes.isEmpty());
              return false;
            }
          };
      FastMFAssignment assignment =
          new FastMFAssignment(parameters) {
            @Override
            public ModalSplitMethod getModalSplitMethod() {
              return rejectingMethod;
            }
          };
      project.panel.prepareRun(2);
      AssertionFailedError failure = assertThrows(AssertionFailedError.class, assignment::run);
      String pattern =
          Environment.getI18n().get(
              AssignmentWorker.class,
              "Modal_split_failed",
              "Modal choice method {0} failed for group {1}, OD {2} to {3}.");
      String message = failure.getMessage();
      // Either worker can be the first to report a failure on its feasible route.
      assertTrue(
          message.contains(MessageFormat.format(pattern, "Proportional", "1", "1", "2"))
              || message.contains(MessageFormat.format(pattern, "Proportional", "2", "3", "4")),
          message);
      assertFalse(JDBCUtils.tableExists("mini_paths1_header"));
    }
  }

  private AssignmentTestProject disconnectedProject(boolean hsql) throws Exception {
    AssignmentTestProject project =
        new AssignmentTestProject(
            directory, 4, new double[][] {{11, 1, 2, 1, 0}, {12, 3, 4, 1, 0}}, hsql);
    project.execute(
        "INSERT INTO mini_od VALUES " + "(1,1,2,100),(1,1,4,20),(2,3,2,40),(2,3,4,200)");
    project.properties.setProperty(
        NodusC.PROP_ASSIGNMENT_DESCRIPTION + 1, "Test assignment café\ncontinued");
    return project;
  }

  private AssignmentParameters parameters(AssignmentTestProject project, int method)
      throws Exception {
    AssignmentParameters parameters = project.parameters(4);
    parameters.setLogLostPaths(true);
    parameters.setWhereStmt("qty > 0");
    parameters.setNbIterations(3);
    parameters.setPrecision(0);
    parameters.setCostMarkup(1);
    if (method == Assignment.AON_TIME_DEPENDENT || method == Assignment.DYNAMIC_TIME_DEPENDENT) {
      project.execute("ALTER TABLE mini_od ADD time INTEGER DEFAULT 10");
      parameters.setTimeDependent(true);
      parameters.getCostFunctions().setProperty(NodusC.VARNAME_STARTTIME, "10");
      parameters.getCostFunctions().setProperty(NodusC.VARNAME_ENDTIME, "16");
      parameters.getCostFunctions().setProperty(NodusC.VARNAME_TIMESLICE, "2");
    }
    return parameters;
  }

  private Assignment assignment(AssignmentParameters parameters, int method) {
    switch (method) {
      case Assignment.ALL_OR_NOTHING:
        return new AllOrNothingAssignment(parameters) {
          @Override
          void displayConsoleIfNeeded() {}
        };
      case Assignment.MSA:
        return new MSAAssignment(parameters) {
          @Override
          void displayConsoleIfNeeded() {}
        };
      case Assignment.INCREMENTAL:
        return new IncrementalAssignment(parameters) {
          @Override
          void displayConsoleIfNeeded() {}
        };
      case Assignment.FRANK_WOLFE:
        return new FrankWolfeAssignment(parameters) {
          @Override
          void displayConsoleIfNeeded() {}
        };
      case Assignment.INCREMENTAL_FRANK_WOLFE:
        return new IncFrankWolfeAssignment(parameters) {
          @Override
          void displayConsoleIfNeeded() {}
        };
      case Assignment.FAST_MULTI_FLOW:
        return new FastMFAssignment(parameters) {
          @Override
          void displayConsoleIfNeeded() {}
        };
      case Assignment.EXACT_MULTI_FLOW:
        return new ExactMFAssignment(parameters) {
          @Override
          void displayConsoleIfNeeded() {}
        };
      case Assignment.AON_TIME_DEPENDENT:
        return new StaticAoNTimeDependentAssignment(parameters) {
          @Override
          void displayConsoleIfNeeded() {}
        };
      case Assignment.DYNAMIC_TIME_DEPENDENT:
        return new DynamicTimeDependentAssignment(parameters) {
          @Override
          void displayConsoleIfNeeded() {}
        };
      default:
        throw new IllegalArgumentException("Unknown method: " + method);
    }
  }

  private Path script(String output) {
    return Path.of(
        output
            .lines()
            .filter(line -> line.startsWith("Lost-path SQL script: "))
            .findFirst()
            .orElseThrow()
            .substring("Lost-path SQL script: ".length()));
  }
}
