/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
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

package edu.uclouvain.core.nodus.compute.modalsplit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.assign.AssignmentParameters;
import edu.uclouvain.core.nodus.compute.assign.AssignmentTestProject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

class ModalParameterTableTest {
  @TempDir Path directory;

  @Test
  @ResourceLock("JDBCUtils")
  void standaloneEstimationSavesAReusableCalibratedCopy() throws Exception {
    String original =
        "# Master transport costs\nld.1,1=0\nul.1,1=0\ntr.1,1=0\nmv.1,1=BASECOST\n"
            + "ld.2,1=0\nul.2,1=0\ntr.2,1=0\nmv.2,1=BASECOST\n";
    Path source = directory.resolve("master.costs");
    Files.writeString(source, original);
    for (boolean hsql : new boolean[] {false, true}) {
      try (AssignmentTestProject project =
          new AssignmentTestProject(
              directory,
              6,
              new double[][] {
                {11, 1, 2, 1, 0}, {12, 1, 2, 1, 0},
                {13, 3, 4, 1, 0}, {14, 3, 4, 2, 0},
                {15, 5, 6, 1, 0}, {16, 5, 6, 4, 0}
              },
              hsql)) {
        for (int row : new int[] {1, 3, 5}) {
          project.getLinkLayers()[0].getModel().setValueAt(2.0, row, NodusC.DBF_IDX_MODE);
        }
        project.execute("CREATE TABLE road (grp INT,org INT,dst INT,qty DOUBLE)");
        project.execute("CREATE TABLE rail (grp INT,org INT,dst INT,qty DOUBLE)");
        project.execute("INSERT INTO road VALUES (0,1,2,20), (0,3,4,80), (0,5,6,320)");
        project.execute("INSERT INTO rail VALUES (0,1,2,30), (0,3,4,30), (0,5,6,30)");
        AssignmentParameters parameters = project.parameters(1);
        parameters.setModalSplitMethodName("MNL");
        parameters.setCostFunctions(source.getFileName().toString());
        Path output = directory.resolve("calibrated.costs");
        LogitCalibrationSettings settings =
            new LogitCalibrationSettings(1, Map.of(1, "road", 2, "rail"));
        ModalEstimationOutput selection =
            ModalEstimationOutput.prepare(source, output, "", settings);
        assertEquals(hsql, selection.requiresConfirmation());
        assertEquals("calibrated_params", selection.parameterTable());
        assertFalse(selection.parameterTableExists(project.getMainJDBCConnection()));
        assertFalse(selection.mergedTableExists(project.getMainJDBCConnection()));
        //String table = selection.parameterTable();
        project.prepareRun(1);
        try (LogitCalibration estimation = new LogitCalibration(parameters, settings)) {
          assertTrue(estimation.estimateToTable(false, false, 8, false, false, selection));
        }
        assertEquals(original, Files.readString(source));
        assertEquals(original
            + "# BEGIN NODUS MODAL ESTIMATION SETTINGS\n"
            + "# Modal-choice method: Multinomial logit (MNL)\n"
            + "# Commodity-group estimation: Separate by group\n"
            + "# Source cost functions: master.costs\n"
            + "# Routing: Fast multi-flow\n"
            + "# Routing costs: Base definitions, one search per mode/means, no cost markup\n"
            + "# Maximum detour ratio: 0 (unlimited)\n"
            + "# Worker threads: 1\n"
            + "# Reference mode: 1\n"
            + "# Observed OD table, mode 1: road\n"
            + "# Observed OD table, mode 2: rail\n"
            + "# Merged OD table: None\n"
            + "# Cost coefficients: Conditional (shared across modes)\n"
            + "# Cost transformation: Natural log (ln)\n"
            + "# Include transit time: No\n"
            + "# Upper bound on cost coefficients: 0\n"
            + "# Estimate pivots: No\n"
            + "# END NODUS MODAL ESTIMATION SETTINGS\n"
            + "@paramTable=calibrated_params\n", Files.readString(output));
        assertNull(parameters.getCostFunctions().getProperty("@paramTable"));
        assertTrue(Files.exists(directory.resolve("calibrated_params.html")));
        assertFalse(Files.exists(directory.resolve("master_params.html")));
        assertEquals(
            "MNL", ModalParameterTable.methodForCostFile(project.getMainJDBCConnection(), output));
      }
    }
  }

  @Test
  @ResourceLock("JDBCUtils")
  void assignmentReadsCurrentParametersWithoutEndingProjectTransaction() throws Exception {
    Path costs = Files.writeString(
        directory.resolve("calibrated.costs"), "@paramTable=calibrated_params\n");
    try (AssignmentTestProject project = new AssignmentTestProject(directory);
        Connection writer = DriverManager.getConnection(
            project.getLocalProperty(NodusC.PROP_JDBC_URL), "sa", "")) {
      Connection main = project.getMainJDBCConnection();
      main.commit();
      main.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
      try (Statement statement = writer.createStatement()) {
        statement.executeUpdate("CREATE TABLE pending (id INT)");
      }
      Properties old = new Properties();
      old.setProperty(ModalParameterTable.METHOD, "MNL");
      ModalParameterTable.save(writer, "calibrated_params", old);
      assertEquals("MNL", ModalParameterTable.methodForCostFile(main, costs));
      try (Statement statement = main.createStatement()) {
        statement.executeUpdate("INSERT INTO pending VALUES (1)");
      }

      Properties fitted = new Properties();
      fitted.setProperty(ModalParameterTable.METHOD, "MNP");
      fitted.setProperty("beta.0", "-2.5");
      ModalParameterTable.save(writer, "calibrated_params", fitted);
      assertEquals("MNL", ModalParameterTable.methodForCostFile(main, costs));
      assertEquals("MNP", ModalParameterTable.methodForProjectCostFile(project, costs));

      AssignmentParameters assignment = project.parameters(1);
      assignment.setCostFunctions(costs.getFileName().toString());
      assertEquals("-2.5", ModalParameterTable.load(assignment, "MNP").getProperty("beta.0"));
      assertFalse(main.getAutoCommit());
      assertEquals(Connection.TRANSACTION_REPEATABLE_READ, main.getTransactionIsolation());
      try (Statement statement = writer.createStatement();
          ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM pending")) {
        assertTrue(rows.next());
        assertEquals(0, rows.getInt(1));
      }
      try (Statement statement = main.createStatement();
          ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM pending")) {
        assertTrue(rows.next());
        assertEquals(1, rows.getInt(1));
      }
      main.rollback();
    }
  }

  @Test
  void hyphenatedTableCanBeReplacedInHsqldbUsingItsStoredSpelling() throws Exception {
    try (Connection connection = DriverManager.getConnection("jdbc:hsqldb:mem:" + UUID.randomUUID(),
        "sa", "")) {
      final String table = ModalParameterTable.nameForCostFile("mnl-pivot.costs");
      Properties initial = new Properties();
      initial.setProperty(ModalParameterTable.METHOD, "MNL");
      ModalParameterTable.save(connection, "MNL-PIVOT_PARAMS", initial);
      assertTrue(ModalParameterTable.exists(connection, table));
      Properties replacement = new Properties();
      replacement.setProperty(ModalParameterTable.METHOD, "MNP");
      ModalParameterTable.save(connection, table, replacement);

      Path costs = Files.writeString(directory.resolve("mnl-pivot.costs"), "@paramTable=" + table);
      assertEquals("MNP", ModalParameterTable.methodForCostFile(connection, costs));
      try (Statement statement = connection.createStatement();
          ResultSet rows = statement.executeQuery("SELECT param_value FROM \"MNL-PIVOT_PARAMS\"")) {
        assertTrue(rows.next());
        assertEquals("MNP", rows.getString(1));
        assertFalse(rows.next());
      }
    }
  }

  @Test
  void costFileStemDeterminesTheParameterTableName() {
    assertEquals(
        "NodusEstimated_params", ModalParameterTable.nameForCostFile("NodusEstimated.costs"));
    assertEquals(
        "lineas - Copy_params", ModalParameterTable.nameForCostFile("lineas - Copy.costs"));
    assertEquals(
        "MoreBoxCox-best_params", ModalParameterTable.nameForCostFile("MoreBoxCox-best.costs"));
    assertEquals("123_params", ModalParameterTable.nameForCostFile("123.costs"));
    assertThrows(
        IllegalArgumentException.class, () -> ModalParameterTable.nameForCostFile("model.csv"));
    assertThrows(
        IllegalArgumentException.class,
        () -> ModalParameterTable.nameForCostFile("model.v2.costs"));
    assertThrows(
        IllegalArgumentException.class,
        () -> ModalParameterTable.nameForCostFile("x".repeat(58) + ".costs"));
  }

  @Test
  void costFileMethodLookupUsesTheLinkedTable() throws Exception {
    Path costs = directory.resolve("choice.costs");
    for (String jdbc : List.of("jdbc:h2:mem:", "jdbc:hsqldb:mem:")) {
      try (Connection connection =
          DriverManager.getConnection(jdbc + UUID.randomUUID(), "sa", "")) {
        Files.writeString(costs, "mv.1,1=BASECOST\n");
        assertNull(ModalParameterTable.methodForCostFile(connection, costs));

        String table = "choice params";
        Properties values = new Properties();
        values.setProperty(ModalParameterTable.METHOD, "MNP");
        ModalParameterTable.save(connection, table, values);
        Files.writeString(costs, "mv.1,1=BASECOST\n@paramTable=" + table + "\n");
        assertEquals("MNP", ModalParameterTable.methodForCostFile(connection, costs));

        values.remove(ModalParameterTable.METHOD);
        ModalParameterTable.save(connection, table, values);
        assertNull(ModalParameterTable.methodForCostFile(connection, costs));

        // A missing declaration allows a plugin; an explicitly blank declaration is invalid.
        values.setProperty(ModalParameterTable.METHOD, " ");
        ModalParameterTable.save(connection, table, values);
        assertThrows(
            SQLException.class, () -> ModalParameterTable.methodForCostFile(connection, costs));
      }
    }
  }

  @Test
  void pluginParameterTablesWithoutNodusMetadataLeaveTheMethodSelectionAvailable()
      throws Exception {
    Path costs = directory.resolve("model1.costs");
    Files.writeString(costs, "mv.1,1=BASECOST\n@paramTable=modal_choice_params_model1\n");
    for (String jdbc : List.of("jdbc:h2:mem:", "jdbc:hsqldb:mem:")) {
      try (Connection connection =
          DriverManager.getConnection(jdbc + UUID.randomUUID(), "sa", "")) {
        // The Calibrated OD modal choice plugin owns these keys and does not require a method row.
        try (Statement statement = connection.createStatement()) {
          statement.executeUpdate(
              "CREATE TABLE modal_choice_params_model1"
                  + " (param_key VARCHAR(191), param_value VARCHAR(4096))");
          statement.executeUpdate(
              "INSERT INTO modal_choice_params_model1 VALUES"
                  + " ('@MC.Plugin','CalibratedODModalChoice'),('mc.b_cost_iww','-1')");
        }
        assertNull(ModalParameterTable.methodForCostFile(connection, costs));

        // Automatic selection is optional; embedded methods still validate their table metadata.
        NodusProject project =
            new NodusProject(null) {
              @Override
              public Connection getMainJDBCConnection() {
                return connection;
              }
            };
        AssignmentParameters assignment = new AssignmentParameters(project);
        Properties properties = new Properties();
        properties.setProperty(ModalParameterTable.POINTER, "modal_choice_params_model1");
        assignment.setCostFunctions(properties);
        for (String method : List.of("MNL", "MNP", "Proportional")) {
          assertThrows(
              IllegalArgumentException.class, () -> ModalParameterTable.load(assignment, method));
        }
        try (Statement statement = connection.createStatement();
            ResultSet rows =
                statement.executeQuery("SELECT COUNT(*) FROM modal_choice_params_model1")) {
          assertTrue(rows.next());
          assertEquals(2, rows.getInt(1));
        }
      }
    }
  }

  @Test
  void costFileMethodLookupStillReportsUnreadableFilesAndMissingTables() throws Exception {
    Path costs = directory.resolve("missing.costs");
    for (String jdbc : List.of("jdbc:h2:mem:", "jdbc:hsqldb:mem:")) {
      Files.deleteIfExists(costs);
      try (Connection connection =
          DriverManager.getConnection(jdbc + UUID.randomUUID(), "sa", "")) {
        assertThrows(
            IOException.class, () -> ModalParameterTable.methodForCostFile(connection, costs));
        Files.writeString(costs, "mv.1,1=BASECOST\n@paramTable=missing_table\n");
        assertThrows(
            SQLException.class, () -> ModalParameterTable.methodForCostFile(connection, costs));
      }
    }
  }

  @Test
  void pivotsAreBoundedAndRestoreOppositeObservedSharesForAllEmbeddedModels() {
    for (String method : List.of("MNL", "MNP", "Proportional")) {
      LogCostChoiceEstimate behavioral =
          new LogCostChoiceEstimate(
              new double[] {0, -1}, new double[] {0, 0}, 0, 0, 0, 200, 2, 0, "MNP".equals(method));
      Properties output = new Properties();
      int count =
          ModalPivotEstimator.estimate(
              List.of(
                  new ModalPivotEstimator.Row(
                      0, 10, 20, new double[] {10, 10}, new double[] {90, 10}),
                  new ModalPivotEstimator.Row(
                      0, 30, 40, new double[] {10, 10}, new double[] {10, 90})),
              Map.of(0, behavioral),
              new int[] {1, 2},
              0,
              method,
              8,
              output,
              () -> true);
      assertEquals(2, count);
      double low = ModalParameterTable.pivot(output, 2, 10, 20, 0, 8);
      double high = ModalParameterTable.pivot(output, 2, 30, 40, 0, 8);
      assertTrue(low < 0 && low >= -8, method);
      assertTrue(high > 0 && high <= 8, method);
      assertEquals(0, ModalParameterTable.pivot(output, 1, 10, 20, 0, 8));
      assertEquals(0, ModalParameterTable.pivot(output, 2, 99, 99, 0, 8));
    }
  }

  @Test
  void pivotEstimationHonorsCancellationBeforeFitting() {
    LogCostChoiceEstimate behavioral =
        new LogCostChoiceEstimate(
            new double[] {0, -1}, new double[] {0, 0}, 0, 0, 0, 100, 1, 0, false);
    assertThrows(
        java.util.concurrent.CancellationException.class,
        () ->
            ModalPivotEstimator.estimate(
                List.of(
                    new ModalPivotEstimator.Row(
                        0, 10, 20, new double[] {10, 10}, new double[] {90, 10})),
                Map.of(0, behavioral),
                new int[] {1, 2},
                0,
                "MNL",
                8,
                new Properties(),
                () -> false));
  }

  @Test
  void chosenPivotBoundIsAppliedAndValidated() {
    LogCostChoiceEstimate behavioral =
        new LogCostChoiceEstimate(
            new double[] {0, 0}, new double[] {0, 0}, 0, 0, 0, 100, 1, 0, false);
    Properties output = new Properties();
    ModalPivotEstimator.estimate(
        List.of(
            new ModalPivotEstimator.Row(0, 10, 20, new double[] {10, 10}, new double[] {99, 1})),
        Map.of(0, behavioral),
        new int[] {1, 2},
        0,
        "MNL",
        0.5,
        output,
        () -> true);
    assertEquals("pivot.2.10.20.0", ModalParameterTable.pivotKey(2, 10, 20, 0));
    assertEquals(-0.5, ModalParameterTable.pivot(output, 2, 10, 20, 0, 0.5));
    output.setProperty(ModalParameterTable.PIVOT_MAX_ABS, "0.5");
    assertEquals(0.5, ModalParameterTable.pivotMaxAbs(output));
    assertThrows(
        IllegalArgumentException.class,
        () -> ModalParameterTable.pivot(output, 2, 10, 20, 0, 0.25));
    assertThrows(IllegalArgumentException.class, () -> ModalParameterTable.validatePivotMaxAbs(0));
  }

  @Test
  void tableReplacesItsRowsOnBothSupportedEmbeddedDatabases() throws Exception {
    for (String jdbc : List.of("jdbc:h2:mem:", "jdbc:hsqldb:mem:")) {
      try (Connection connection =
          DriverManager.getConnection(jdbc + UUID.randomUUID(), "sa", "")) {
        Properties values = new Properties();
        values.setProperty(ModalParameterTable.METHOD, "MNL");
        values.setProperty("mnl.reference.0", "1");
        values.setProperty(ModalParameterTable.pivotKey(2, 10, 20, 0), "-2");
        ModalParameterTable.save(connection, "modal_params", values);
        assertTrue(ModalParameterTable.exists(connection, "modal_params"));
        try (ResultSet columns =
            connection.getMetaData().getColumns(null, null, "MODAL_PARAMS", "PARAM_KEY")) {
          assertTrue(columns.next());
          assertEquals(191, columns.getInt("COLUMN_SIZE"));
        }
        values.remove(ModalParameterTable.pivotKey(2, 10, 20, 0));
        ModalParameterTable.save(connection, "modal_params", values);
        try (Statement statement = connection.createStatement();
            ResultSet rows =
                statement.executeQuery(
                    "SELECT COUNT(*) FROM modal_params WHERE param_type='calibration'")) {
          rows.next();
          assertEquals(0, rows.getInt(1));
        }
      }
    }
  }

  @Test
  void costFileNamesWithSpacesAndHyphensWorkOnBothDatabases() throws Exception {
    String table = ModalParameterTable.nameForCostFile("lineas - Copy.costs");
    for (String jdbc : List.of("jdbc:h2:mem:", "jdbc:hsqldb:mem:")) {
      try (Connection connection =
          DriverManager.getConnection(jdbc + UUID.randomUUID(), "sa", "")) {
        Properties values = new Properties();
        values.setProperty(ModalParameterTable.METHOD, "MNL");
        ModalParameterTable.save(connection, table, values);
        assertTrue(ModalParameterTable.exists(connection, table));
        ModalParameterTable.checkSchema(connection, table);
        values.setProperty("mnl.reference.0", "1");
        ModalParameterTable.save(connection, table, values);
        String quote = connection.getMetaData().getIdentifierQuoteString();
        try (Statement statement = connection.createStatement();
            ResultSet rows =
                statement.executeQuery("SELECT COUNT(*) FROM " + quote + table + quote)) {
          assertTrue(rows.next());
          assertEquals(2, rows.getInt(1));
        }
      }
    }
  }

  @Test
  void oversizedParameterKeyIsRejectedBeforeCreatingTable() throws Exception {
    try (Connection connection =
        DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "")) {
      Properties values = new Properties();
      values.setProperty("x".repeat(192), "1");
      assertThrows(
          IllegalArgumentException.class,
          () -> ModalParameterTable.save(connection, "modal_params", values));
      assertFalse(ModalParameterTable.exists(connection, "modal_params"));
    }
  }

  @Test
  void largeParameterSetIsSavedAcrossBulkChunks() throws Exception {
    try (Connection connection =
        DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "")) {
      Properties values = new Properties();
      values.setProperty(ModalParameterTable.METHOD, "MNL");
      for (int destination = 1; destination <= 6000; destination++) {
        values.setProperty(ModalParameterTable.pivotKey(2, 1, destination, 0), "0.5");
      }
      ModalParameterTable.save(connection, "modal_params", values);
      try (Statement statement = connection.createStatement();
          ResultSet rows =
              statement.executeQuery(
                  "SELECT COUNT(*) FROM modal_params WHERE param_type='calibration'")) {
        assertTrue(rows.next());
        assertEquals(6000, rows.getInt(1));
      }
    }
  }

  @Test
  void cancellationRetainsPreviousTableContents() throws Exception {
    for (String jdbc : List.of("jdbc:h2:mem:", "jdbc:hsqldb:mem:")) {
      try (Connection connection =
          DriverManager.getConnection(jdbc + UUID.randomUUID(), "sa", "")) {
        Properties old = new Properties();
        old.setProperty(ModalParameterTable.METHOD, "MNL");
        ModalParameterTable.save(connection, "modal_params", old);
        Properties replacement = new Properties();
        replacement.setProperty(ModalParameterTable.METHOD, "MNP");
        assertThrows(
            java.util.concurrent.CancellationException.class,
            () -> ModalParameterTable.save(connection, "modal_params", replacement, () -> false));
        try (Statement statement = connection.createStatement();
            ResultSet rows =
                statement.executeQuery(
                    "SELECT param_value FROM modal_params WHERE param_key='@nodus.method'")) {
          assertTrue(rows.next());
          assertEquals("MNL", rows.getString(1));
        }
      }
    }
  }

  @Test
  void successfulSaveDoesNotCommitCallerTransaction() throws Exception {
    for (String jdbc : List.of("jdbc:h2:mem:", "jdbc:hsqldb:mem:")) {
      try (Connection connection =
          DriverManager.getConnection(jdbc + UUID.randomUUID(), "sa", "")) {
        Properties old = new Properties();
        old.setProperty(ModalParameterTable.METHOD, "MNL");
        ModalParameterTable.save(connection, "modal_params", old);
        try (Statement statement = connection.createStatement()) {
          statement.executeUpdate("CREATE TABLE pending (id INT)");
        }
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
          statement.executeUpdate("INSERT INTO pending VALUES (1)");
        }
        Properties replacement = new Properties();
        replacement.setProperty(ModalParameterTable.METHOD, "MNP");
        ModalParameterTable.save(connection, "modal_params", replacement);
        assertFalse(connection.getAutoCommit());
        connection.rollback();
        try (Statement statement = connection.createStatement();
            ResultSet pending = statement.executeQuery("SELECT COUNT(*) FROM pending")) {
          assertTrue(pending.next());
          assertEquals(0, pending.getInt(1));
        }
        try (Statement statement = connection.createStatement();
            ResultSet parameter =
                statement.executeQuery(
                    "SELECT param_value FROM modal_params WHERE param_key='@nodus.method'")) {
          assertTrue(parameter.next());
          assertEquals("MNL", parameter.getString(1));
        }
      }
    }
  }

  @Test
  void nontransactionalDdlCannotCommitCallerWork() throws Exception {
    for (String jdbc : List.of("jdbc:h2:mem:", "jdbc:hsqldb:mem:")) {
      try (Connection connection =
          DriverManager.getConnection(jdbc + UUID.randomUUID(), "sa", "")) {
        try (Statement statement = connection.createStatement()) {
          statement.executeUpdate("CREATE TABLE pending (id INT)");
        }
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
          statement.executeUpdate("INSERT INTO pending VALUES (1)");
        }
        Properties values = new Properties();
        values.setProperty(ModalParameterTable.METHOD, "MNL");
        assertThrows(
            java.sql.SQLException.class,
            () -> ModalParameterTable.save(connection, "new_params", values));
        connection.rollback();
        assertFalse(ModalParameterTable.exists(connection, "new_params"));
        try (Statement statement = connection.createStatement();
            ResultSet pending = statement.executeQuery("SELECT COUNT(*) FROM pending")) {
          assertTrue(pending.next());
          assertEquals(0, pending.getInt(1));
        }
      }
    }
  }

  @Test
  void fileFailureRollsBackParameterRowsAndRestoresEarlierOutput() throws Exception {
    try (Connection connection =
        DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "")) {
      Properties old = new Properties();
      old.setProperty(ModalParameterTable.METHOD, "MNL");
      ModalParameterTable.save(connection, "modal_params", old);
      Path costFile = directory.resolve("model.costs");
      String original = "mv.1,1=BASECOST\n@paramTable=modal_params\n";
      Files.writeString(costFile, original);
      LogitCostFile.Target target = LogitCostFile.target(costFile, costFile);
      Properties replacement = new Properties();
      replacement.setProperty(ModalParameterTable.METHOD, "MNP");
      // Reusing the cost-file path as the report destination makes the report write
      // succeed, then forces the guarded cost-file replacement to fail.
      assertThrows(
          java.io.IOException.class,
          () ->
              LogitCalibration.saveTableOutputs(
                  connection,
                  "modal_params",
                  replacement,
                  target,
                  costFile,
                  new StringBuilder("# report\n"),
                  () -> true));
      assertEquals(original, Files.readString(costFile));
      try (Statement statement = connection.createStatement();
          ResultSet parameter =
              statement.executeQuery(
                  "SELECT param_value FROM modal_params WHERE param_key='@nodus.method'")) {
        assertTrue(parameter.next());
        assertEquals("MNL", parameter.getString(1));
      }
    }
  }

  @TestFactory
  Stream<DynamicTest> keepingDestinationUpdatesParametersAndOnlyRewritesAnOutdatedLink() {
    return Stream.of("calibrated_params", "old_params", "")
        .map(link -> dynamicTest(link.isEmpty() ? "missing link" : link, () -> verifyKeep(link)));
  }

  private void verifyKeep(String oldLink) throws Exception {
    try (Connection connection =
        DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "")) {
      Path folder = Files.createTempDirectory(directory, "keep-");
      final Path source = folder.resolve("master.costs");
      final Path output = folder.resolve("calibrated.costs");
      final Path report = folder.resolve("calibrated_params.html");
      final String table = ModalParameterTable.nameForCostFile(output.getFileName().toString());
      final String sourceCosts = "mv.1,1=BASECOST\n";
      final String customCosts =
          "# Edited destination\r\nmv.1,1=LENGTH * \\\r\n    UNITCOST\r\nUNITCOST=3\r\n"
              + "mv.1,1.2=9\r\nlog(cost).1.0=-2\r\n";
      Files.writeString(source, sourceCosts);
      Files.writeString(output, customCosts + (oldLink.isEmpty() ? "" : "@paramTable=" + oldLink));
      Files.setLastModifiedTime(output, FileTime.fromMillis(123_456_000));
      final FileTime previousTime = Files.getLastModifiedTime(output);
      final LogitCostFile.Target target = LogitCostFile.target(source, output).keepingDestination();
      Properties old = new Properties();
      old.setProperty(ModalParameterTable.METHOD, "MNL");
      ModalParameterTable.save(connection, table, old);
      ModalParameterTable.save(connection, "old_params", old);
      Properties replacement = new Properties();
      replacement.setProperty(ModalParameterTable.METHOD, "MNP");
      replacement.setProperty("probit.log(cost).1.0", "-3");

      LogitCalibration.saveTableOutputs(
          connection, table, replacement, target, report, new StringBuilder(), () -> true);

      assertEquals(sourceCosts, Files.readString(source));
      if (table.equals(oldLink)) {
        assertEquals(customCosts + "@paramTable=" + table, Files.readString(output));
        assertEquals(previousTime, Files.getLastModifiedTime(output));
      } else {
        assertEquals(customCosts + "@paramTable=" + table + "\r\n", Files.readString(output));
      }
      assertEquals("MNP", ModalParameterTable.methodForCostFile(connection, output));
      try (Statement statement = connection.createStatement();
          ResultSet unchanged = statement.executeQuery("SELECT param_value FROM old_params")) {
        assertTrue(unchanged.next());
        assertEquals("MNL", unchanged.getString(1));
      }
      assertTrue(Files.isRegularFile(report));
    }
  }

  @TestFactory
  Stream<DynamicTest> cancellationAfterFileInstallationRestoresFilesAndParameterRows() {
    return Stream.of(
        dynamicTest("update source", () -> verifyCancellationAfterSave(false)),
        dynamicTest("keep destination", () -> verifyCancellationAfterSave(true)));
  }

  private void verifyCancellationAfterSave(boolean keepDestination) throws Exception {
    try (Connection connection =
        DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "")) {
      Properties old = new Properties();
      old.setProperty(ModalParameterTable.METHOD, "MNL");
      ModalParameterTable.save(connection, "modal_params", old);
      Path folder = Files.createTempDirectory(directory, "cancel-");
      Path costFile = folder.resolve("model.costs");
      Path reportFile = folder.resolve("model_params.html");
      Path elasticitiesFile = folder.resolve("model_elasticities.html");
      String pointer = keepDestination ? "old_params" : "modal_params";
      String originalCost = "mv.1,1=BASECOST\n@paramTable=" + pointer + "\n";
      String originalReport = "previous estimation\n"
          + ModalEstimationReport.elasticityLink(elasticitiesFile);
      String originalElasticities = "previous elasticities\n"
          + ModalEstimationReport.parameterLink(reportFile);
      Files.writeString(costFile, originalCost);
      Files.writeString(reportFile, originalReport);
      Files.writeString(elasticitiesFile, originalElasticities);
      final LogitCostFile.Target target;
      if (keepDestination) {
        Path source = folder.resolve("master.costs");
        Files.writeString(source, "mv.1,1=LENGTH\n");
        target = LogitCostFile.target(source, costFile).keepingDestination();
      } else {
        target = LogitCostFile.target(costFile, costFile);
      }
      Properties replacement = new Properties();
      replacement.setProperty(ModalParameterTable.METHOD, "MNP");
      int[] checks = {0};
      assertThrows(
          java.util.concurrent.CancellationException.class,
          () ->
              LogitCalibration.saveTableOutputs(
                  connection,
                  "modal_params",
                  replacement,
                  target,
                  reportFile,
                  new StringBuilder("# new report\n"),
                  () -> ++checks[0] == 1,
                  () -> {},
                  "<h2>New parameters</h2>",
                  keepDestination ? "" : "<h2>New elasticities</h2>",
                  List.of()));
      assertEquals(originalCost, Files.readString(costFile));
      assertEquals(originalReport, Files.readString(reportFile));
      assertEquals(originalElasticities, Files.readString(elasticitiesFile));
      try (Statement statement = connection.createStatement();
          ResultSet parameter =
              statement.executeQuery(
                  "SELECT param_value FROM modal_params WHERE param_key='@nodus.method'")) {
        assertTrue(parameter.next());
        assertEquals("MNL", parameter.getString(1));
      }
      if (keepDestination) {
        LogitCalibration.saveTableOutputs(connection, "modal_params", replacement, target,
            reportFile, new StringBuilder(), () -> true);
        assertFalse(Files.exists(elasticitiesFile));
        assertFalse(Files.readString(reportFile).contains("model_elasticities.html"));
      }
    }
  }

  @Test
  void cancellationAfterCopyInstallationRemovesTheNewFile() throws Exception {
    try (Connection connection =
        DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "")) {
      Properties old = new Properties();
      old.setProperty(ModalParameterTable.METHOD, "MNL");
      ModalParameterTable.save(connection, "calibrated_params", old);
      Path source = directory.resolve("master.costs");
      Path output = directory.resolve("calibrated.costs");
      Path reportFile = directory.resolve("calibrated_params.html");
      Files.writeString(source, "mv.1,1=BASECOST\n");
      LogitCostFile.Target target = LogitCostFile.target(source, output);
      Properties replacement = new Properties();
      replacement.setProperty(ModalParameterTable.METHOD, "MNP");
      int[] checks = {0};
      assertThrows(
          java.util.concurrent.CancellationException.class,
          () ->
              LogitCalibration.saveTableOutputs(
                  connection,
                  "calibrated_params",
                  replacement,
                  target,
                  reportFile,
                  new StringBuilder("# new report\n"),
                  () -> ++checks[0] == 1));
      assertEquals("mv.1,1=BASECOST\n", Files.readString(source));
      assertFalse(Files.exists(output));
      assertFalse(Files.exists(reportFile));
    }
  }

  @Test
  void unrelatedTableCannotBeReplaced() throws Exception {
    try (Connection connection =
        DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "")) {
      try (Statement statement = connection.createStatement()) {
        statement.executeUpdate("CREATE TABLE observed_od (grp INT, qty DOUBLE)");
        statement.executeUpdate("INSERT INTO observed_od VALUES (0, 12)");
      }
      Properties values = new Properties();
      values.setProperty(ModalParameterTable.METHOD, "MNL");
      assertThrows(
          java.sql.SQLException.class,
          () -> ModalParameterTable.save(connection, "observed_od", values));
      try (Statement statement = connection.createStatement();
          ResultSet rows = statement.executeQuery("SELECT qty FROM observed_od")) {
        assertTrue(rows.next());
        assertEquals(12, rows.getDouble(1));
      }
    }
  }

  @Test
  void costFileKeepsTransportFormulasAndOnlyPointsToParameterTable() throws Exception {
    Path file = directory.resolve("model.costs");
    Files.writeString(
        file,
        "# transport cost\nmv.1,1 = BASECOST\nlog(cost).1.0 = -2\n"
            + "probit.log(cost).1.0 = -3\nproportional.costFactor.1.0 = 1\n");
    Properties saved =
        LogitCostFile.saveParameterTable(LogitCostFile.target(file, file), "modal_params")
            .properties;
    String text = Files.readString(file);
    assertTrue(text.contains("# transport cost\n"));
    assertEquals("BASECOST", saved.getProperty("mv.1,1"));
    assertEquals("modal_params", saved.getProperty("@paramTable"));
    assertFalse(text.contains("log(cost).1.0"));
    assertFalse(text.contains("proportional.costFactor.1.0"));
  }
}
