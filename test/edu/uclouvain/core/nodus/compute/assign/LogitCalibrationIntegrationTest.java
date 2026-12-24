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

package edu.uclouvain.core.nodus.compute.assign;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.compute.modalsplit.LogitCalibration;
import edu.uclouvain.core.nodus.compute.modalsplit.LogitCalibrationSettings;
import edu.uclouvain.core.nodus.compute.modalsplit.ModalTransform;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/** End-to-end calibration with actual routing, modal splitting, cost files and result tables. */
@ResourceLock("JDBCUtils")
@ResourceLock(Resources.SYSTEM_OUT)
@Timeout(30)
class LogitCalibrationIntegrationTest {
  @TempDir Path directory;
  private final ByteArrayOutputStream output = new ByteArrayOutputStream();
  private PrintStream originalOutput;
  private PrintStream capturedOutput;

  @BeforeEach
  void captureDiagnostics() {
    originalOutput = System.out;
    capturedOutput = new PrintStream(output, true, StandardCharsets.UTF_8);
    System.setOut(capturedOutput);
  }

  @AfterEach
  void restoreOutput() {
    System.setOut(originalOutput);
    capturedOutput.close();
  }

  @Test
  void fastAndExactFitBothGroupsAndAssignObservedDemandWithoutScripts() throws Exception {
    for (boolean hsql : new boolean[] {false, true}) {
      for (boolean exact : new boolean[] {false, true}) {
        try (AssignmentTestProject project = project(hsql)) {
          AssignmentParameters parameters = parameters(project);
          estimate(project, parameters, exact);
          selectObservedDemand(project, parameters);
          project.run(
              exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2);
          assertCoefficients(parameters.getCostFunctions());
          assertEquals(1110, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
          assertEquals(12, project.number("SELECT COUNT(*) FROM mini_paths1_header"));
          assertEquals(
              30,
              project.number(
                  "SELECT qty FROM mini_paths1_header WHERE grp=0 AND org=1 AND ldmode=2"),
              1e-3);
          assertEquals(
              320,
              project.number(
                  "SELECT qty FROM mini_paths1_header WHERE grp=0 AND org=5 AND ldmode=1"),
              1e-3);
          assertEquals(
              "observed_total",
              parameters.getODMatrix(),
              "Assignment uses its explicit OD selection");
          assertNoTemporaryTables(project);
          String file = Files.readString(directory.resolve("model.costs"));
          assertTrue(file.contains("# Keep this user comment"));
          assertTrue(file.contains("# Group 0:"));
          assertTrue(file.contains("# Group 1:"));
          assertTrue(file.contains("mv.2,1 = BASECOST"));
        }
      }
    }
  }

  @Test
  void changesOfMeansWithinAModeRemainUnimodalDuringCalibrationAndAssignment() throws Exception {
    for (boolean exact : new boolean[] {false, true}) {
      try (AssignmentTestProject project = project(false, true)) {
        AssignmentParameters parameters = parameters(project);
        Files.writeString(
            parameters.getCostFunctionsPath(),
            "ALLOWED_MEANS.2,2 = 2\n"
                + "ld.2,2 = 0\nul.2,2 = 0\ntr.2,2 = 0\nmv.2,2 = BASECOST\n"
                + "tp.2,1-2,2 = 0.25\ntp@2,1-2,2 = 300\n",
            java.nio.file.StandardOpenOption.APPEND);
        parameters.setCostFunctions("model.costs");
        parameters.setKeepOnlyCheapestIntermodalPath(true);
        estimate(project, parameters, exact);
        assertCoefficients(parameters.getCostFunctions());
        selectObservedDemand(project, parameters);
        project.run(
            exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2);
        assertEquals(12, project.number("SELECT COUNT(*) FROM mini_paths1_header"));
        assertEquals(
            6,
            project.number(
                "SELECT COUNT(*) FROM mini_paths1_header WHERE ldmode=2 AND ulmode=2"
                    + " AND ldmeans=1 AND ulmeans=2 AND nbtrans=1"
                    + " AND tpcost=0.25 AND tpduration=300"));
        assertEquals(
            0,
            project.number(
                "SELECT MAX(ABS(p.qty - r.qty)) FROM mini_paths1_header p"
                    + " JOIN observed_rail r ON p.grp=r.grp AND p.org=r.org AND p.dst=r.dst"
                    + " WHERE p.ldmode=2"),
            1e-3);
      }
    }
  }

  @Test
  void jointlyEstimatesAndAssignsBothGroupsWithEveryBuiltInMethod() throws Exception {
    for (String method : new String[] {"MNL", "MNP", "Proportional"}) {
      try (AssignmentTestProject project = project()) {
        final AssignmentParameters parameters = parameters(project);
        parameters.setModalSplitMethodName(method);
        final boolean probit = "MNP".equals(method);
        final boolean proportional = "Proportional".equals(method);
        if (probit || proportional) {
          setJointObservations(project, probit);
        }
        project.panel.prepareRun(2);
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          calibration.setJointCommodityGroups(true);
          assertTrue(calibration.estimateToTable(false, "joint_params", true));
        }
        parameters.setCostFunctions("model.costs");
        final String parameterQuery =
            "SELECT CAST(PARAM_VALUE AS DOUBLE) FROM joint_params WHERE PARAM_KEY=";
        for (int group = 0; group < 2; group++) {
          if (proportional) {
            assertEquals(0.5,
                project.number(parameterQuery + "'proportional.costFactor.2." + group + "'"),
                1e-7);
          } else {
            final String prefix = probit ? "probit." : "";
            assertEquals(probit ? -Math.sqrt(2) / (2 * Math.log(2)) : -2,
                project.number(parameterQuery + "'" + prefix + "log(cost).1." + group + "'"),
                1e-7);
            assertEquals(probit ? group / Math.sqrt(2) : Math.log(1.5 * (group + 1)),
                project.number(parameterQuery + "'" + prefix + "(intercept).2." + group + "'"),
                1e-7);
          }
        }
        assertTrue(Files.readString(parameters.getCostFunctionsPath())
            .contains("# Commodity-group estimation: Joint across groups"));
        assertTrue(Files.readString(directory.resolve("model_params.html"))
            .contains("Joint commodity-group estimation"));
        assertEquals(0, project.number(
            "SELECT COUNT(*) FROM joint_params WHERE PARAM_KEY LIKE 'pivot.%'"
                + " AND ABS(CAST(PARAM_VALUE AS DOUBLE)) > 1e-5"));
        selectObservedDemand(project, parameters);
        for (boolean exact : new boolean[] {false, true}) {
          project.run(
              exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2);
          assertEquals(12, project.number("SELECT COUNT(*) FROM mini_paths1_header"));
          assertEquals(0, project.number(
              "SELECT MAX(ABS(p.qty - r.qty)) FROM mini_paths1_header p"
                  + " JOIN observed_rail r ON p.grp=r.grp AND p.org=r.org AND p.dst=r.dst"
                  + " WHERE p.ldmode=2"), 1e-3);
        }
      }
    }
  }

  private void setJointObservations(AssignmentTestProject project, boolean probit)
      throws Exception {
    // Independent standard-normal CDF values at [-0.5, 0, 0.5, 1].
    double[] normalProbabilities = {
      0.3085375387259869, 0.5, 0.6914624612740131, 0.8413447460685429
    };
    for (int group = 0; group < 2; group++) {
      for (int row = 0; row < 3; row++) {
        final double adjustedRailCost = 0.5 * (1 << row);
        final double roadShare = probit
            ? normalProbabilities[row + 1 - group] : adjustedRailCost / (1 + adjustedRailCost);
        final int quantity = 100 * (group + 1);
        final String where = " WHERE grp=" + group + " AND org=" + (2 * row + 1);
        project.execute("UPDATE observed_road SET qty=" + quantity * roadShare + where);
        project.execute("UPDATE observed_rail SET qty=" + quantity * (1 - roadShare) + where);
      }
    }
  }

  @Test
  void bothBivariateModelsUseTheSavedTransformationsInFastAndExactAssignment() throws Exception {
    for (boolean probit : new boolean[] {false, true}) {
      try (AssignmentTestProject project = project()) {
        AssignmentParameters parameters = parameters(project);
        Files.writeString(
            parameters.getCostFunctionsPath(),
            "mv@1,1 = 100\nmv@2,1 = 100 + 25*BASECOST*BASECOST\n"
                + "ld@1,1 = 60\nld@2,1 = 120\n",
            java.nio.file.StandardOpenOption.APPEND);
        parameters.setCostFunctions("model.costs");
        parameters.setModalSplitMethodName(probit ? "MNP" : "MNL");
        double timeCoefficient = probit ? -7.2 : -0.8;
        // Independent normal CDF of the binary utility difference divided by sqrt(2).
        double[] probitRailShares = {0.57015810240066689, 0.47933542623906805, 0.27471384951297673};
        double[] expectedRoad = new double[3];
        for (int row = 0; row < 3; row++) {
          double railCost = 1 << row;
          double railTime = 100 + 25 * railCost * railCost;
          double costDifference = probit ? Math.log(railCost) : railCost - 1;
          double timeDifference = probit
              ? (railTime - 100) / 3600 : Math.log((railTime + 120) / 160);
          double railUtility = 0.3 - 0.25 * costDifference + timeCoefficient * timeDifference;
          double railShare = probit
              ? probitRailShares[row]
              : 1 / (1 + Math.exp(-railUtility));
          expectedRoad[row] = 100 * (1 - railShare);
          String where = " WHERE org=" + (2 * row + 1);
          project.execute("UPDATE observed_road SET qty=" + expectedRoad[row] + where);
          project.execute("UPDATE observed_rail SET qty=" + (100 * railShare) + where);
        }
        project.panel.prepareRun(2);
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          calibration.setVariables(probit, true, !probit);
          calibration.setConditionalTime(true);
          calibration.setTransitTimeOptions(probit, probit);
          assertTrue(calibration.estimateToTable(probit, "bivariate_params", true));
        }
        String timeKey = probit ? "@nodus.mnp.time.0" : "@nodus.mnl.logTime.0";
        assertEquals(timeCoefficient, project.number(
            "SELECT CAST(PARAM_VALUE AS DOUBLE) FROM bivariate_params WHERE PARAM_KEY='"
                + timeKey + "'"), 1e-7);
        String interceptKey = probit ? "probit.(intercept).2.0" : "(intercept).2.0";
        assertEquals(0.3, project.number(
            "SELECT CAST(PARAM_VALUE AS DOUBLE) FROM bivariate_params WHERE PARAM_KEY='"
                + interceptKey + "'"), 1e-7);
        String scope = probit ? "Moving time only" : "Complete route duration";
        String units = probit ? "hours" : "seconds";
        String output = Files.readString(parameters.getCostFunctionsPath());
        assertTrue(output.contains("# Transit-time definition: " + scope));
        assertTrue(output.contains("# Include transit time: Yes (" + units + ")"));
        String report = Files.readString(directory.resolve("model_params.html"));
        assertTrue(report.contains("Transit-time definition</td><td>" + scope));
        assertTrue(report.contains("duration in " + units)
            || report.contains("Duration in " + units));
        assertEquals(probit ? 2 : 0, project.number(
            "SELECT COUNT(*) FROM bivariate_params WHERE PARAM_KEY LIKE '%timeDefinition.%'"));
        // Any estimated pivot is within the calibration tolerance for these exact observations.
        assertEquals(0, project.number(
            "SELECT COUNT(*) FROM bivariate_params WHERE PARAM_KEY LIKE 'pivot.%'"
                + " AND ABS(CAST(PARAM_VALUE AS DOUBLE)) > 1e-5"));
        parameters.setCostFunctions("model.costs");
        for (boolean exact : new boolean[] {false, true}) {
          project.run(
              exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2);
          for (int row = 0; row < 3; row++) {
            assertEquals(expectedRoad[row], project.number(
                "SELECT qty FROM mini_paths1_header WHERE grp=0 AND ldmode=1 AND org="
                    + (2 * row + 1)), 1e-3);
          }
        }
      }
    }
  }

  @Test
  void defaultBivariateSpecificationFitsAndReusesModeSpecificTimeSlopes() throws Exception {
    int[] roadCosts = {1, 2, 3, 4, 5};
    int[] railCosts = {3, 1, 5, 2, 4};
    double[][] links = new double[2 * roadCosts.length][];
    for (int row = 0; row < roadCosts.length; row++) {
      int origin = 2 * row + 1;
      links[2 * row] = new double[] {10 + 2 * row, origin, origin + 1, roadCosts[row], 0};
      links[2 * row + 1] = new double[] {11 + 2 * row, origin, origin + 1, railCosts[row], 0};
    }
    // Independent normal CDF of the binary utility difference divided by sqrt(2).
    double[] probitRailShares = {0.11150867381473588, 0.44669217132386807, 0.1032755243512222,
        0.5467822895826111, 0.36697147535925811};
    for (boolean probit : new boolean[] {false, true}) {
      try (AssignmentTestProject project =
          new AssignmentTestProject(directory, links.length, links)) {
        project.execute("CREATE TABLE observed_road (grp INT,org INT,dst INT,qty DOUBLE)");
        project.execute("CREATE TABLE observed_rail (grp INT,org INT,dst INT,qty DOUBLE)");
        double roadSlope = probit ? -0.4 : -0.001;
        double railSlope = probit ? -0.6 : -0.002;
        for (int row = 0; row < roadCosts.length; row++) {
          project.links.getModel().setValueAt(2.0, 2 * row + 1, NodusC.DBF_IDX_MODE);
          double roadTime = 100 + 30 * roadCosts[row] * roadCosts[row];
          double railTime = 100 + 25 * railCosts[row] * railCosts[row];
          double railUtility = 0.3 - 0.25 * (railCosts[row] - roadCosts[row])
              + railSlope * railTime - roadSlope * roadTime;
          double railShare = probit ? probitRailShares[row] : 1 / (1 + Math.exp(-railUtility));
          int origin = 2 * row + 1;
          String od = "(0," + origin + "," + (origin + 1) + ",";
          project.execute("INSERT INTO observed_road VALUES " + od + (100 * (1 - railShare)) + ")");
          project.execute("INSERT INTO observed_rail VALUES " + od + (100 * railShare) + ")");
          project.execute("INSERT INTO mini_od VALUES " + od + "100)");
        }
        AssignmentParameters parameters = parameters(project);
        Files.writeString(
            parameters.getCostFunctionsPath(),
            "mv@1,1 = 100 + 30*BASECOST*BASECOST\nmv@2,1 = 100 + 25*BASECOST*BASECOST\n",
            java.nio.file.StandardOpenOption.APPEND);
        parameters.setCostFunctions("model.costs");
        parameters.setModalSplitMethodName(probit ? "MNP" : "MNL");
        parameters.setThreads(1);
        project.panel.prepareRun(1);
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          calibration.setVariables(false, true, probit);
          assertTrue(calibration.estimateToTable(probit, "mode_time_params", true));
        }
        String savedCosts = Files.readString(parameters.getCostFunctionsPath());
        assertTrue(savedCosts.contains(probit ? "# Modal-choice method: Multinomial probit (MNP)"
            : "# Modal-choice method: Multinomial logit (MNL)"));
        assertTrue(savedCosts.contains("# Cost coefficients: Conditional (shared across modes)"));
        assertTrue(savedCosts.contains("# Observed OD table, mode 2: observed_rail"));
        assertTrue(savedCosts.contains("# Include transit time: Yes (seconds)"));
        assertTrue(savedCosts.contains("# Transit-time coefficients: Mode-specific"));
        assertTrue(savedCosts.contains("# Transit-time transformation: "
            + (probit ? "Natural log (ln)" : "None")));
        assertTrue(savedCosts.contains("# Estimate pivots: Yes"));
        assertTrue(savedCosts.contains("# END NODUS MODAL ESTIMATION SETTINGS\n"
            + "@paramTable=mode_time_params\n"));
        String timePrefix = probit ? "@nodus.mnp.logTime." : "@nodus.mnl.time.";
        String select = "SELECT CAST(PARAM_VALUE AS DOUBLE) FROM mode_time_params WHERE PARAM_KEY=";
        assertEquals(roadSlope, project.number(select + "'" + timePrefix + "1.0'"), 1e-7);
        assertEquals(railSlope, project.number(select + "'" + timePrefix + "2.0'"), 1e-7);
        assertEquals(0, project.number(
            "SELECT COUNT(*) FROM mode_time_params WHERE PARAM_KEY LIKE 'pivot.%'"
                + " AND ABS(CAST(PARAM_VALUE AS DOUBLE)) > 1e-5"));
        assertTrue(Files.readString(directory.resolve("model_params.html"))
            .contains("transit-time coef., mode 2"));
        parameters.setCostFunctions("model.costs");
        for (boolean exact : new boolean[] {false, true}) {
          project.run(
              exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 1);
          assertEquals(0, project.number(
              "SELECT MAX(ABS(p.qty - r.qty)) FROM mini_paths1_header p"
                  + " JOIN observed_rail r ON p.org=r.org WHERE p.ldmode=2"), 1e-3);
        }
      }
    }
  }

  @Test
  void generalizedLogitReusesTheSelectedDurationAndUnitInEstimationAndAssignment()
      throws Exception {
    for (boolean movingOnly : new boolean[] {false, true}) {
      for (boolean hours : new boolean[] {false, true}) {
        verifyGeneralizedCost(false, true, movingOnly, hours, ModalTransform.LOG);
      }
    }
  }

  @Test
  void generalizedProbitSavesAndAssignsModeSpecificValuesOfTime() throws Exception {
    verifyGeneralizedCost(true, false, false, true, ModalTransform.LOG);
    verifyGeneralizedCost(true, false, true, true, ModalTransform.LOG);
  }

  @Test
  void generalizedCostReusesRawCostsAndTheFittedBoxCoxExponentInAssignment() throws Exception {
    verifyGeneralizedCost(false, false, true, true, ModalTransform.NONE);
    verifyGeneralizedCost(false, false, false, false, ModalTransform.BOX_COX);
  }

  @Test
  void exogenousVotUsesModeAndMeansRatesFromTheFittedSnapshot() throws Exception {
    verifyGeneralizedCost(false, false, true, true, ModalTransform.NONE, true);
    verifyGeneralizedCost(false, false, false, false, ModalTransform.BOX_COX, true);
    verifyGeneralizedCost(true, false, false, true, ModalTransform.LOG, true);
  }

  @Test
  void costOnlyLogitAndProbitCanUseExogenousVot() throws Exception {
    verifyGeneralizedCost(false, true, true, false, ModalTransform.LOG, true, false);
    verifyGeneralizedCost(true, false, false, true, ModalTransform.LOG, true, false);
  }

  private void verifyGeneralizedCost(boolean probit, boolean shared, boolean movingOnly,
      boolean hours, ModalTransform transform) throws Exception {
    verifyGeneralizedCost(probit, shared, movingOnly, hours, transform, false);
  }

  private void verifyGeneralizedCost(boolean probit, boolean shared, boolean movingOnly,
      boolean hours, ModalTransform transform, boolean fixedVot) throws Exception {
    verifyGeneralizedCost(probit, shared, movingOnly, hours, transform, fixedVot, true);
  }

  private void verifyGeneralizedCost(boolean probit, boolean shared, boolean movingOnly,
      boolean hours, ModalTransform transform, boolean fixedVot, boolean generalized)
      throws Exception {
    int[] roadCosts = {2, 4, 6, 8, 10, 3, 7, 5};
    int[] railCosts = {6, 3, 10, 4, 8, 2, 9, 7};
    double[][] links = new double[2 * roadCosts.length][];
    for (int row = 0; row < roadCosts.length; row++) {
      int origin = 2 * row + 1;
      links[2 * row] = new double[] {10 + 2 * row, origin, origin + 1, roadCosts[row], 0};
      links[2 * row + 1] = new double[] {11 + 2 * row, origin, origin + 1, railCosts[row], 0};
    }
    try (AssignmentTestProject project =
        new AssignmentTestProject(directory, links.length, links)) {
      project.execute("CREATE TABLE observed_road (grp INT,org INT,dst INT,qty DOUBLE)");
      project.execute("CREATE TABLE observed_rail (grp INT,org INT,dst INT,qty DOUBLE)");
      double roadValue = shared ? 0.008 : 0;
      double railValue = shared ? 0.008 : 0.013;
      double lambda = 0.65;
      double slope = transform == ModalTransform.LOG
          ? -1.2 : transform == ModalTransform.NONE ? -0.09 : -0.3;
      // Binary probit with independent unit-variance errors gives p(rail) = Φ(railUtility / √2).
      double[] probitRailShares = movingOnly
          ? new double[] {0.041502731376446333, 0.3726215652962025, 0.06552290847136494,
              0.47848084205681707, 0.22415052700268379, 0.4262531300318093, 0.10983888255985957,
              0.12258606368485614}
          : new double[] {0.03589371800792068, 0.31178255049315995, 0.06181840332759858,
              0.43191377145153004, 0.2115294552928213, 0.3322498243343861, 0.10333431256620895,
              0.11216193840223199};
      for (int row = 0; row < roadCosts.length; row++) {
        project.links.getModel().setValueAt(2.0, 2 * row + 1, NodusC.DBF_IDX_MODE);
        double roadTime = 100 + 30 * roadCosts[row] * roadCosts[row] + (movingOnly ? 0 : 60);
        double railTime = 100 + 25 * railCosts[row] * railCosts[row] + (movingOnly ? 0 : 120);
        double road = roadCosts[row] + roadValue * roadTime;
        double rail = railCosts[row] + railValue * railTime;
        double difference = transform == ModalTransform.LOG ? Math.log(rail / road)
            : transform == ModalTransform.BOX_COX
                ? (Math.pow(rail, lambda) - Math.pow(road, lambda)) / lambda : rail - road;
        double railShare = probit ? probitRailShares[row]
            : 1 / (1 + Math.exp(-0.25 - slope * difference));
        int origin = 2 * row + 1;
        String od = "(0," + origin + "," + (origin + 1) + ",";
        project.execute("INSERT INTO observed_road VALUES " + od + (100 * (1 - railShare)) + ")");
        project.execute("INSERT INTO observed_rail VALUES " + od + (100 * railShare) + ")");
        project.execute("INSERT INTO mini_od VALUES " + od + "100)");
      }
      AssignmentParameters parameters = parameters(project);
      Files.writeString(
          parameters.getCostFunctionsPath(),
          "mv@1,1 = 100 + 30*BASECOST*BASECOST\nmv@2,1 = 100 + 25*BASECOST*BASECOST\n"
              + "ld@1,1 = 60\nld@2,1 = 120\n",
          java.nio.file.StandardOpenOption.APPEND);
      if (fixedVot) {
        Files.writeString(parameters.getCostFunctionsPath(),
            "VOT.1.0 = " + roadValue * 3600 + "\nVOT.2.0 = 5\nVOT.2,1.0 = "
                + railValue * 3600 + "\n",
            java.nio.file.StandardOpenOption.APPEND);
      }
      parameters.setCostFunctions("model.costs");
      parameters.setModalSplitMethodName(probit ? "MNP" : "MNL");
      parameters.setThreads(1);
      project.panel.prepareRun(1);
      try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
        calibration.setGeneralizedCost(generalized);
        calibration.setExogenousVot(fixedVot);
        calibration.setGeneralizedCostTransform(transform);
        calibration.setVariables(transform, false, ModalTransform.NONE);
        calibration.setConditionalTime(shared);
        calibration.setTransitTimeOptions(movingOnly, hours);
        calibration.setBoxCoxLimit(2);
        calibration.setComputeElasticities(true);
        assertTrue(calibration.estimateToTable(false, "generalized_params", true));
        assertEquals(!fixedVot && roadValue == 0, calibration.hasNonPositiveTimeValues());
      }
      double unitScale = hours ? 3600 : 1;
      String select = "SELECT CAST(PARAM_VALUE AS DOUBLE) FROM generalized_params WHERE PARAM_KEY=";
      String modelPrefix = probit ? "@nodus.mnp." : "@nodus.mnl.";
      String timeKey = modelPrefix + "generalizedTimeValue.";
      final String scope = movingOnly ? "Moving time only" : "Complete route duration";
      final String units = hours ? "hours" : "seconds";
      String definition = (movingOnly ? "MOVING_" : "COMPLETE_") + (hours ? "HOURS" : "SECONDS");
      String storedTimeDefinition = "SELECT COUNT(*) FROM generalized_params WHERE PARAM_KEY='"
          + modelPrefix + "timeDefinition.0'";
      if (movingOnly || hours) {
        assertEquals(
            1, project.number(storedTimeDefinition + " AND PARAM_VALUE='" + definition + "'"));
      } else {
        assertEquals(0, project.number(storedTimeDefinition));
      }
      if (fixedVot) {
        assertEquals(1, project.number("SELECT COUNT(*) FROM generalized_params WHERE PARAM_KEY='"
            + modelPrefix + "generalizedExogenousVot.0' AND PARAM_VALUE='true'"));
        assertEquals(railValue * 3600,
            project.number(select + "'" + modelPrefix + "exogenousVotRate.VOT.2,1.0.0'"), 1e-12);
        assertEquals(0, project.number("SELECT COUNT(*) FROM generalized_params WHERE PARAM_KEY"
            + " LIKE '" + timeKey + "%'"));
      } else {
        assertEquals(roadValue * unitScale,
            project.number(select + "'" + timeKey + (shared ? "0" : "1.0") + "'"),
            2e-6 * unitScale);
        if (!shared) {
          assertEquals(railValue * unitScale,
              project.number(select + "'" + timeKey + "2.0'"), 2e-6 * unitScale);
        }
      }
      String coefficientPrefix = probit ? "probit." : "";
      String slopeKey = transform == ModalTransform.LOG
          ? coefficientPrefix + "log(cost)." : modelPrefix + "cost.";
      assertEquals(slope, project.number(select + "'" + slopeKey + "1.0'"), 1e-4);
      if (transform == ModalTransform.BOX_COX) {
        assertEquals(lambda, project.number(select + "'" + modelPrefix + "boxCoxCost.0'"), 1e-4);
      }
      assertEquals(
          0.25, project.number(select + "'" + coefficientPrefix + "(intercept).2.0'"), 1e-4);
      // The one-dimensional Box–Cox profile can leave small residuals at the fitted exponent.
      double pivotTolerance = fixedVot && transform == ModalTransform.BOX_COX ? 1e-4 : 1e-5;
      assertEquals(0, project.number(
          "SELECT COALESCE(MAX(ABS(CAST(PARAM_VALUE AS DOUBLE))), 0) FROM generalized_params"
              + " WHERE PARAM_KEY LIKE 'pivot.%'"), pivotTolerance);
      String costsFile = Files.readString(parameters.getCostFunctionsPath());
      assertTrue(costsFile.contains("# Transit-time definition: " + scope));
      assertTrue(costsFile.contains("# Transit-time unit: " + units));
      assertTrue(costsFile.contains(fixedVot
          ? "# Value of time: Fixed from the source cost functions"
          : "# Value of time: Estimated per commodity group, "
              + (shared ? "shared across modes" : "mode-specific") + ", lower bound 0"));
      String report = Files.readString(directory.resolve("model_params.html"));
      String elasticities = Files.readString(directory.resolve("model_elasticities.html"));
      assertTrue(report.contains("href=\"model_elasticities.html\""));
      assertFalse(report.contains("Monetary cost elasticities"));
      assertTrue(elasticities.contains("href=\"model_params.html\""));
      assertTrue(elasticities.contains("Monetary cost elasticities"));
      assertTrue(elasticities.contains("Transit-time elasticities"));
      assertTrue(elasticities.contains("The estimated pivots are included and held fixed."));
      if (transform == ModalTransform.BOX_COX) {
        assertTrue(costsFile.contains("Generalized-cost transformation: Box-Cox"));
        assertTrue(report.contains("Generalized-cost Box–Cox lambda"));
      } else if (transform == ModalTransform.NONE) {
        assertTrue(costsFile.contains("Generalized-cost transformation: None"));
      }
      String timeUnits = "cost units per " + (hours ? "hour" : "second");
      assertTrue(report.contains(scope + " in " + units));
      if (fixedVot) {
        assertTrue(report.contains("Fixed from the source cost functions"));
        assertFalse(report.contains("improvement over zero value of time"));
        // Assignment must reuse the rates linked to the fitted coefficients.
        Files.writeString(parameters.getCostFunctionsPath(),
            "\nVOT.1.0 = 100\nVOT.2,1.0 = 0\n", java.nio.file.StandardOpenOption.APPEND);
      } else {
        assertTrue(report.contains(timeUnits));
      }
      if (!shared && !fixedVot) {
        assertTrue(report.contains(timeUnits + "), mode 1"));
        assertTrue(report.contains(timeUnits + "), mode 2"));
        assertTrue(report.contains("At zero lower bound"));
      }
      parameters.setCostFunctions("model.costs");
      for (boolean exact : new boolean[] {false, true}) {
        project.run(
            exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 1);
        assertEquals(roadCosts.length,
            project.number("SELECT COUNT(*) FROM mini_paths1_header WHERE ldmode=2"));
        assertEquals(0, project.number(
            "SELECT MAX(ABS(p.qty - r.qty)) FROM mini_paths1_header p"
                + " JOIN observed_rail r ON p.org=r.org WHERE p.ldmode=2"), 1e-3);
      }
    }
  }

  @Test
  void bivariateExogenousVotPreservesSeparateTransformsAndModeSpecificSlopes() throws Exception {
    int[] costs = {2, 6, 4, 3, 6, 10, 8, 4, 10, 8, 3, 2, 7, 9, 5, 7};
    double[][] links = new double[costs.length][];
    for (int i = 0; i < costs.length; i++) {
      int origin = (i / 2) * 2 + 1;
      links[i] = new double[] {10 + i, origin, origin + 1, costs[i], 0};
    }
    double costReference = Math.exp(java.util.Arrays.stream(costs).mapToDouble(Math::log)
        .average().orElseThrow());
    double timeReference = Math.exp(java.util.stream.IntStream.range(0, costs.length)
        .mapToDouble(i -> Math.log(bivariateDuration(costs[i], i % 2))).average().orElseThrow());
    final double lambda = 0.6;
    try (AssignmentTestProject project =
        new AssignmentTestProject(directory, costs.length, links)) {
      project.execute("CREATE TABLE observed_road (grp INT,org INT,dst INT,qty DOUBLE)");
      project.execute("CREATE TABLE observed_rail (grp INT,org INT,dst INT,qty DOUBLE)");
      for (int i = 0; i < costs.length; i += 2) {
        project.links.getModel().setValueAt(2.0, i + 1, NodusC.DBF_IDX_MODE);
        double road = bivariateFeature(
            costs[i], bivariateDuration(costs[i], 0), 0.5, costReference, timeReference, lambda);
        double rail = bivariateFeature(costs[i + 1], bivariateDuration(costs[i + 1], 1),
            1.25, costReference, timeReference, lambda);
        double railShare = 1 / (1 + Math.exp(-(0.4 - 1.4 * rail + 0.7 * road)));
        String od = "(0," + (i + 1) + "," + (i + 2) + ",";
        project.execute("INSERT INTO observed_road VALUES " + od + (100 * (1 - railShare)) + ")");
        project.execute("INSERT INTO observed_rail VALUES " + od + (100 * railShare) + ")");
        project.execute("INSERT INTO mini_od VALUES " + od + "100)");
      }
      AssignmentParameters parameters = parameters(project);
      Files.writeString(parameters.getCostFunctionsPath(),
          "mv@1,1 = 3600*(0.5 + 0.2*BASECOST*BASECOST)\n"
              + "mv@2,1 = 3600*(1 + 0.12*BASECOST*BASECOST)\n"
              + "VOT.1.0 = 0.5\nVOT.2.0 = 1.25\n", java.nio.file.StandardOpenOption.APPEND);
      parameters.setCostFunctions("model.costs");
      project.panel.prepareRun(1);
      try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
        calibration.setConditional(false);
        calibration.setVariables(ModalTransform.LOG, true, ModalTransform.BOX_COX);
        calibration.setExogenousVot(true);
        calibration.setTransitTimeOptions(false, true);
        assertTrue(calibration.estimateToTable(false, "fixed_bivariate", false));
      }
      String select = "SELECT CAST(PARAM_VALUE AS DOUBLE) FROM fixed_bivariate WHERE PARAM_KEY=";
      assertEquals(-0.7, project.number(select + "'log(cost).1.0'"), 2e-4);
      assertEquals(-1.4, project.number(select + "'log(cost).2.0'"), 2e-4);
      assertEquals(lambda,
          project.number(select + "'@nodus.mnl.exogenousVotTimeLambda.0'"), 2e-4);
      String report = Files.readString(directory.resolve("model_params.html"));
      assertTrue(report.contains("VOT reference duration (hours)"));
      assertTrue(report.contains("Transit-time Box–Cox lambda"));
      parameters.setCostFunctions("model.costs");
      for (boolean exact : new boolean[] {false, true}) {
        project.run(
            exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 1);
        assertEquals(0, project.number(
            "SELECT MAX(ABS(p.qty - r.qty)) FROM mini_paths1_header p"
                + " JOIN observed_rail r ON p.org=r.org WHERE p.ldmode=2"), 1e-3);
      }
    }
  }

  private static double bivariateDuration(double cost, int mode) {
    return mode == 0 ? 0.5 + 0.2 * cost * cost : 1 + 0.12 * cost * cost;
  }

  private static double bivariateFeature(double cost, double duration, double vot,
      double costReference, double timeReference, double lambda) {
    return Math.log(cost) + vot / costReference * timeReference
        * (Math.pow(duration / timeReference, lambda) - 1) / lambda;
  }

  @Test
  void proportionalReusesFixedVotWithAJointBoxCoxFit() throws Exception {
    try (AssignmentTestProject project = project()) {
      double lambda = 0.7;
      for (int group = 0; group < 2; group++) {
        double total = 100 * (group + 1);
        for (int row = 0; row < 3; row++) {
          double roadCost = 2 + group;
          double railCost = (1 << row) + 2 + group;
          double roadWeight = lambda / (Math.pow(roadCost, lambda) - 1);
          double railWeight = lambda / (2 * (Math.pow(railCost, lambda) - 1));
          double rail = total * railWeight / (roadWeight + railWeight);
          String where = " WHERE grp=" + group + " AND org=" + (2 * row + 1);
          project.execute("UPDATE observed_road SET qty=" + (total - rail) + where);
          project.execute("UPDATE observed_rail SET qty=" + rail + where);
        }
      }
      AssignmentParameters parameters = parameters(project);
      Files.writeString(parameters.getCostFunctionsPath(),
          "mv@1,1 = 3600\nmv@2,1 = 7200\n"
              + "VOT.1.0 = 1\nVOT.1.1 = 2\nVOT.2.0 = 1\nVOT.2.1 = 1.5\n",
          java.nio.file.StandardOpenOption.APPEND);
      parameters.setCostFunctions("model.costs");
      parameters.setModalSplitMethodName("Proportional");
      project.properties.setProperty("mode.2", "Rail <express> & freight");
      project.panel.prepareRun(2);
      try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
        calibration.setJointCommodityGroups(true);
        calibration.setVariables(ModalTransform.BOX_COX, false, ModalTransform.NONE);
        calibration.setExogenousVot(true);
        calibration.setComputeElasticities(true);
        assertTrue(calibration.estimateToTable(false, "fixed_prop", true));
      }
      String select = "SELECT CAST(PARAM_VALUE AS DOUBLE) FROM fixed_prop WHERE PARAM_KEY=";
      assertEquals(lambda,
          project.number(select + "'@nodus.proportional.boxCoxCost.0'"), 2e-4);
      assertEquals(2, project.number(select + "'proportional.costFactor.2.1'"), 2e-4);
      String report = Files.readString(directory.resolve("model_params.html"));
      assertTrue(report.contains("Fixed from the source cost functions"));
      assertTrue(report.contains("<td>Cost factor, Rail &lt;express&gt; &amp; freight</td>"));
      assertTrue(report.contains("<td>Cost factor, mode 1</td>"));
      assertTrue(report.contains("<td>Rail &lt;express&gt; &amp; freight</td>"));
      String elasticities = Files.readString(directory.resolve("model_elasticities.html"));
      assertTrue(elasticities.contains("<h3>All commodity groups</h3>"));
      assertTrue(elasticities.contains("<th scope='col'>Rail &lt;express&gt; &amp; freight</th>"));
      assertTrue(elasticities.contains("<th scope='row'>Mode 1</th>"));
      assertTrue(elasticities.contains("Transit-time elasticities"));
      parameters.setCostFunctions("model.costs");
      for (boolean exact : new boolean[] {false, true}) {
        project.run(
            exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2);
        assertEquals(0, project.number(
            "SELECT MAX(ABS(p.qty - r.qty)) FROM mini_paths1_header p"
                + " JOIN observed_rail r ON p.org=r.org AND p.grp=r.grp WHERE p.ldmode=2"), 1e-3);
      }
    }
  }

  @Test
  void boxCoxCostExponentIsEstimatedReportedAndReusedFromTheParameterTable() throws Exception {
    for (int limit : new int[] {4, 6}) {
      try (AssignmentTestProject project = project()) {
        double lambda = limit - 0.5;
        for (int origin : new int[] {1, 3, 5}) {
          int railCost = 1 << ((origin - 1) / 2);
          double railUtility = 0.3 - 0.004 * (Math.pow(railCost, lambda) - 1) / lambda;
          double rail = 100 / (1 + Math.exp(-railUtility));
          project.execute("UPDATE observed_road SET qty=" + (100 - rail) + " WHERE org=" + origin);
          project.execute("UPDATE observed_rail SET qty=" + rail + " WHERE org=" + origin);
        }
        AssignmentParameters parameters = parameters(project);
        project.panel.prepareRun(2);
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          calibration.setVariables(ModalTransform.BOX_COX, false, ModalTransform.NONE);
          if (limit != 4) {
            calibration.setBoxCoxLimit(limit);
          }
          assertTrue(calibration.estimateToTable(false, "box_cox_params", false));
          assertFalse(calibration.hasNonNegativeCoefficients());
        }
        assertEquals(lambda, project.number("SELECT CAST(PARAM_VALUE AS DOUBLE) FROM box_cox_params"
            + " WHERE PARAM_KEY='@nodus.mnl.boxCoxCost.0'"), 0.001);
        String report = Files.readString(directory.resolve("model_params.html"));
        assertTrue(report.contains("Cost Box–Cox lambda"));
        assertTrue(report.contains("the interval [−" + limit + ", " + limit + "]"));
        assertTrue(Files.readString(parameters.getCostFunctionsPath())
            .contains("range -" + limit + " to +" + limit));
        parameters.setCostFunctions("model.costs");
        selectObservedDemand(project, parameters);
        project.run(new ExactMFAssignment(parameters), 2);
        assertEquals(6, project.number("SELECT COUNT(*) FROM mini_paths1_header WHERE ldmode=2"));
        assertEquals(0, project.number(
            "SELECT MAX(ABS(p.qty - r.qty)) FROM mini_paths1_header p"
                + " JOIN observed_rail r ON p.org=r.org AND p.grp=r.grp WHERE p.ldmode=2"), 1e-3);
      }
    }
  }

  @Test
  void missingParametersWarnOncePerAssignmentAndUseDefaultsAcrossGroupsAndWorkers()
      throws Exception {
    for (String method : new String[] {"MNL", "MNP"}) {
      for (boolean exact : new boolean[] {false, true}) {
        try (AssignmentTestProject project = project()) {
          AssignmentParameters parameters = parameters(project);
          parameters.setModalSplitMethodName(method);
          byte[] originalFile = Files.readAllBytes(parameters.getCostFunctionsPath());
          Properties originalCosts = (Properties) parameters.getCostFunctions().clone();
          for (int repeat = 0; repeat < 2; repeat++) {
            project.run(
                exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2, 1);
            assertEquals(900, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
            assertEquals(
                50,
                project.number(
                    "SELECT qty FROM mini_paths1_header WHERE grp=0 AND org=1 AND ldmode=1"),
                1e-3);
            double roadShare = "MNL".equals(method) ? 0.7310585786300049 : 0.7602499389065233;
            for (int group = 0; group < 2; group++) {
              assertEquals(
                  100 * (group + 1) * roadShare,
                  project.number(
                      "SELECT qty FROM mini_paths1_header WHERE grp="
                          + group
                          + " AND org=3 AND ldmode=1"),
                  1e-3);
            }
          }
          assertArrayEquals(originalFile, Files.readAllBytes(parameters.getCostFunctionsPath()));
          assertEquals(originalCosts, parameters.getCostFunctions());
        }
      }
    }
  }

  @Test
  void everyModelCanSaveAsWithoutUsingOrModifyingTheOldOutputCosts() throws Exception {
    for (String method : new String[] {"MNL", "MNP", "Proportional"}) {
      for (boolean exists : new boolean[] {false, true}) {
        try (AssignmentTestProject project = project()) {
          AssignmentParameters parameters =
              "MNP".equals(method)
                  ? probitParameters(project)
                  : "Proportional".equals(method)
                      ? proportionalParameters(project)
                      : parameters(project);
          Path source = parameters.getCostFunctionsPath();
          final byte[] original = Files.readAllBytes(source);
          Path target = directory.resolve(method + "-" + exists + ".costs");
          if (exists) {
            Files.writeString(
                target, "# Old output must not supply routing costs\nmv.1,1 = INVALID\n");
          }
          project.panel.prepareRun(2);
          try (LogitCalibration calibration =
              new LogitCalibration(parameters, settings(parameters))) {
            assertTrue(calibration.estimate(false, target));
          }
          assertArrayEquals(original, Files.readAllBytes(source));
          String saved = Files.readString(target);
          assertTrue(saved.contains("# Keep this user comment"));
          assertTrue(saved.contains("# BEGIN NODUS ESTIMATED " + method));
          assertTrue(saved.contains("mv.2,1 = BASECOST"));
          assertFalse(saved.contains("INVALID"));
          assertEquals(source, parameters.getCostFunctionsPath());
          assertNoTemporaryTables(project);
          // The saved file is available to a later, separately configured assignment.
          parameters.setCostFunctions(target.getFileName().toString());
          project.run(new FastMFAssignment(parameters), 2);
          assertEquals(900, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
        }
      }
    }
  }

  @Test
  void saveAsCancellationAndFitFailureLeaveSourceAndOutputUntouched() throws Exception {
    for (boolean exists : new boolean[] {false, true}) {
      for (boolean cancel : new boolean[] {false, true}) {
        try (AssignmentTestProject project = project()) {
          AssignmentParameters parameters = parameters(project);
          final byte[] original = Files.readAllBytes(parameters.getCostFunctionsPath());
          Path target = directory.resolve("output-" + exists + "-" + cancel + ".costs");
          if (exists) {
            Files.writeString(target, "# Keep the previous output\n");
          }
          project.panel.prepareRun(2);
          if (cancel) {
            project.panel.cancelAt = "Saving MNL coefficients";
          } else {
            project.execute("UPDATE observed_rail SET qty=0 WHERE grp=1");
          }
          try (LogitCalibration calibration =
              new LogitCalibration(parameters, settings(parameters))) {
            if (cancel) {
              assertThrows(
                  java.util.concurrent.CancellationException.class,
                  () -> calibration.estimate(false, target));
            } else {
              assertThrows(
                  IllegalArgumentException.class, () -> calibration.estimate(false, target));
            }
          }
          assertArrayEquals(original, Files.readAllBytes(parameters.getCostFunctionsPath()));
          if (exists) {
            assertEquals("# Keep the previous output\n", Files.readString(target));
          } else {
            assertFalse(Files.exists(target));
          }
          assertNoTemporaryTables(project);
        }
      }
    }
  }

  @Test
  void proportionalFitsFactorsAndReusesThemForBothRoutingMethodsAndDatabases() throws Exception {
    for (boolean hsql : new boolean[] {false, true}) {
      for (boolean exact : new boolean[] {false, true}) {
        try (AssignmentTestProject project = project(hsql)) {
          final AssignmentParameters parameters = proportionalParameters(project);
          estimate(project, parameters, exact);
          assertEquals(
              0.5,
              Double.parseDouble(
                  parameters.getCostFunctions().getProperty("proportional.costFactor.2.0")),
              1e-8);
          assertEquals(
              2,
              Double.parseDouble(
                  parameters.getCostFunctions().getProperty("proportional.costFactor.2.1")),
              1e-8);
          assertEquals(
              "1.0", parameters.getCostFunctions().getProperty("proportional.costFactor.1.0"));
          assertEquals("1", parameters.getCostFunctions().getProperty("proportional.reference.0"));
          assertEquals(
              "4", parameters.getCostFunctions().getProperty("proportional.costFactor.2.9"));
          assertEquals("-7", parameters.getCostFunctions().getProperty("log(cost).1.0"));
          assertEquals("-8", parameters.getCostFunctions().getProperty("probit.log(cost).1.0"));
          String report = Files.readString(directory.resolve("model.costs"));
          assertTrue(report.contains("# Cost factors (modes [1, 2]):"));
          assertTrue(report.contains("# Cost-factor SEs (delta method):"));
          assertTrue(report.contains("unadjusted proportional log-likelihood="));
          final byte[] saved = Files.readAllBytes(directory.resolve("model.costs"));
          // Reload, as a later normal assignment would, on separate forecast demand.
          parameters.setCostFunctions("model.costs");
          project.run(
              exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2);
          assertEquals(900, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
          assertEquals(
              50,
              project.number(
                  "SELECT qty FROM mini_paths1_header WHERE grp=0 AND org=3 AND ldmode=2"),
              1e-3);
          assertEquals(
              40,
              project.number(
                  "SELECT qty FROM mini_paths1_header WHERE grp=1 AND org=3 AND ldmode=2"),
              1e-3);
          assertArrayEquals(saved, Files.readAllBytes(directory.resolve("model.costs")));
          assertEquals("mini_od", parameters.getODMatrix());
          assertNoTemporaryTables(project);
        }
      }
    }
  }

  @Test
  void proportionalSkipsUnroutableObservationsWithoutConsoleLogging() throws Exception {
    try (AssignmentTestProject project = project()) {
      final AssignmentParameters parameters = proportionalParameters(project);
      project.links.getModel().setValueAt(0.0, 1, NodusC.DBF_IDX_ENABLED);
      project.panel.prepareRun(2);
      output.reset();
      try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
        calibration.setComputeElasticities(true);
        assertTrue(calibration.estimate(false));
      }
      assertEquals("", output.toString(StandardCharsets.UTF_8));
      assertTrue(Files.readString(directory.resolve("model_params.html"))
          .contains("href=\"model_elasticities.html\""));
      assertTrue(Files.readString(directory.resolve("model_elasticities.html"))
          .contains("href=\"model_params.html\""));
      assertTrue(
          Files.readString(directory.resolve("model.costs")).contains("skipped 2 of 6 OD records"));
      assertEquals(
          0.5,
          Double.parseDouble(
              parameters.getCostFunctions().getProperty("proportional.costFactor.2.0")),
          1e-8);
      assertEquals(
          2,
          Double.parseDouble(
              parameters.getCostFunctions().getProperty("proportional.costFactor.2.1")),
          1e-8);
      assertNoTemporaryTables(project);
    }
  }

  @Test
  void proportionalCancellationAndLaterGroupFailureDoNotSaveAnyEstimates() throws Exception {
    for (boolean cancelled : new boolean[] {false, true}) {
      try (AssignmentTestProject project = project()) {
        final AssignmentParameters parameters = proportionalParameters(project);
        project.panel.prepareRun(2);
        if (cancelled) {
          project.panel.cancelAt = "Estimating Proportional for group";
          project.panel.cancelAfterChecks = 2;
        } else {
          project.execute("UPDATE observed_rail SET qty=0 WHERE grp=1");
        }
        project.execute("CREATE TABLE mini_paths1_header (sentinel INT)");
        project.execute("INSERT INTO mini_paths1_header VALUES (83)");
        final byte[] before = Files.readAllBytes(directory.resolve("model.costs"));
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          if (cancelled) {
            assertThrows(
                java.util.concurrent.CancellationException.class,
                () -> calibration.estimate(false));
          } else {
            Exception failure =
                assertThrows(IllegalArgumentException.class, () -> calibration.estimate(false));
            assertTrue(failure.getMessage().contains("Proportional group 1"));
          }
        }
        assertArrayEquals(before, Files.readAllBytes(directory.resolve("model.costs")));
        assertEquals(83, project.number("SELECT sentinel FROM mini_paths1_header"));
        assertEquals("mini_od", parameters.getODMatrix());
        assertNoTemporaryTables(project);
      }
    }
  }

  private AssignmentParameters proportionalParameters(AssignmentTestProject project)
      throws Exception {
    AssignmentParameters parameters = parameters(project);
    parameters.setModalSplitMethodName("Proportional");
    for (int group = 0; group < 2; group++) {
      double factor = group == 0 ? 0.5 : 2;
      for (int row = 0; row < 3; row++) {
        double adjustedCost = factor * Math.pow(2, row);
        double rail = 100 / (1 + adjustedCost);
        String where = " WHERE grp=" + group + " AND org=" + (2 * row + 1);
        project.execute("UPDATE observed_road SET qty=" + (100 - rail) + where);
        project.execute("UPDATE observed_rail SET qty=" + rail + where);
      }
    }
    Files.writeString(
        directory.resolve("model.costs"),
        "log(cost).1.0 = -7\nprobit.log(cost).1.0 = -8\n"
            + "proportional.reference.9 = 1\nproportional.costFactor.1.9 = 1\n"
            + "proportional.costFactor.2.9 = 4\n",
        java.nio.file.StandardOpenOption.APPEND);
    parameters.setCostFunctions("model.costs");
    return parameters;
  }

  @Test
  @SuppressWarnings("deprecation") // Both values of the legacy logging argument must be ignored.
  void estimationWritesCoverageWithoutConsoleLogging() throws Exception {
    for (boolean probit : new boolean[] {false, true}) {
      Properties quietCoefficients = null;
      for (boolean logging : new boolean[] {false, true}) {
        try (AssignmentTestProject project = project()) {
          AssignmentParameters parameters =
              probit ? probitParameters(project) : parameters(project);
          parameters.getCostFunctions().setProperty(NodusC.VARNAME_MAX_DETOUR_REF_MODE, "1");
          // Exclude one OD pair in each group, keeping two cost ratios for identification.
          project.links.getModel().setValueAt(0.0, 1, NodusC.DBF_IDX_ENABLED);
          project.panel.prepareRun(2);
          output.reset();
          try (LogitCalibration calibration =
              new LogitCalibration(parameters, settings(parameters), logging)) {
            assertTrue(calibration.estimate(probit));
          }
          assertEquals("", output.toString(StandardCharsets.UTF_8));
          if (logging) {
            assertEquals(quietCoefficients, parameters.getCostFunctions());
          } else {
            quietCoefficients = (Properties) parameters.getCostFunctions().clone();
          }
          String report = Files.readString(directory.resolve("model.costs"));
          assertTrue(report.contains("skipping OD record:"));
          assertTrue(report.contains("calibration coverage [all groups/modes]"));
          assertTrue(report.contains("skipped 2 of 6 OD records"));
          assertTrue(report.contains("# Group 0:"));
          assertTrue(report.contains("# Group 1:"));
          assertNoTemporaryTables(project);
        }
      }
    }
  }

  @Test
  void emptyCalibrationPreservesTheCostFileWithoutTerminalOutput() throws Exception {
    for (boolean probit : new boolean[] {false, true}) {
      try (AssignmentTestProject project = project()) {
        final AssignmentParameters parameters =
            probit ? probitParameters(project) : parameters(project);
        for (int row : new int[] {1, 3, 5}) {
          project.links.getModel().setValueAt(0.0, row, NodusC.DBF_IDX_ENABLED);
        }
        final byte[] before = Files.readAllBytes(directory.resolve("model.costs"));
        project.panel.prepareRun(2);
        output.reset();
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          assertFalse(calibration.estimate(probit));
        }
        assertEquals("", output.toString(StandardCharsets.UTF_8));
        assertArrayEquals(before, Files.readAllBytes(directory.resolve("model.costs")));
        assertNoTemporaryTables(project);
      }
    }
  }

  @Test
  void calibrationIgnoresAssignmentScenarioAndAlternativeRouteControls() throws Exception {
    for (boolean hsql : new boolean[] {false, true}) {
      for (boolean exact : new boolean[] {false, true}) {
        try (AssignmentTestProject project = project(hsql)) {
          AssignmentParameters parameters = parameters(project);
          // A stale scenario selection would change the cost ratio and fitted intercept.
          Files.writeString(
              directory.resolve("model.costs"),
              "1.mv.2,1 = 100 * BASECOST\n",
              java.nio.file.StandardOpenOption.APPEND);
          parameters.setCostFunctions("model.costs");
          parameters.setScenario(1);
          parameters.setNbIterations(9);
          parameters.setCostMarkup(0.75);
          estimate(project, parameters, exact);
          assertCoefficients(parameters.getCostFunctions());
          // Calibration must not change the controls later used for a normal assignment.
          assertEquals(1, parameters.getScenario());
          assertEquals(9, parameters.getNbIterations());
          assertEquals(0.75, parameters.getCostMarkup());
          String report = Files.readString(directory.resolve("model.costs"));
          assertTrue(report.contains("base costs (no numbered scenario overrides)"));
          assertTrue(report.contains("one search per mode/means, no cost markup"));
          assertEquals("100 * BASECOST", parameters.getCostFunctions().getProperty("1.mv.2,1"));
        }
      }
    }
  }

  @Test
  void unavailableModesWithZeroFlowAndDuplicateRowsAreHandled() throws Exception {
    try (AssignmentTestProject project = project()) {
      final AssignmentParameters parameters = parameters(project);
      project.links.getModel().setValueAt(0.0, 1, NodusC.DBF_IDX_ENABLED);
      project.execute("UPDATE observed_rail SET qty=0 WHERE org=1");
      project.execute("UPDATE observed_road SET qty=10 WHERE grp=0 AND org=1");
      project.execute("INSERT INTO observed_road VALUES (0,1,2,10), (0,1,2,NULL)");
      estimate(project, parameters, true);
      selectObservedDemand(project, parameters);
      project.run(new ExactMFAssignment(parameters), 2);
      assertCoefficients(parameters.getCostFunctions());
      assertEquals(1020, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
      assertEquals(10, project.number("SELECT COUNT(*) FROM mini_paths1_header"));
      assertCoverage(
          Files.readString(directory.resolve("model.costs")),
          "all groups/modes",
          "skipped records=0/6 (0.000%)",
          "observed quantity=1020.0",
          "unroutable quantity=0.0 (0.000%)",
          "other excluded quantity=0.0");
      assertNoTemporaryTables(project);
    }
  }

  @Test
  void cancellationAfterRoutingDoesNotSaveCoefficientsOrResults() throws Exception {
    try (AssignmentTestProject project = project()) {
      final AssignmentParameters parameters = parameters(project);
      project.panel.prepareRun(2);
      project.panel.cancelAt = "Estimating MNL for group";
      project.execute("CREATE TABLE mini_paths1_header (sentinel INT)");
      project.execute("INSERT INTO mini_paths1_header VALUES (31)");
      byte[] before = Files.readAllBytes(directory.resolve("model.costs"));
      try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
        assertThrows(
            java.util.concurrent.CancellationException.class, () -> calibration.estimate(false));
      }
      assertArrayEquals(before, Files.readAllBytes(directory.resolve("model.costs")));
      assertEquals(31, project.number("SELECT sentinel FROM mini_paths1_header"));
      assertNoTemporaryTables(project);
    }
  }

  @Test
  void cancellationDuringEitherParallelFitIsNotReportedAsAFailedFit() throws Exception {
    for (boolean probit : new boolean[] {false, true}) {
      try (AssignmentTestProject project = project()) {
        final AssignmentParameters parameters =
            probit ? probitParameters(project) : parameters(project);
        project.panel.prepareRun(2);
        project.panel.cancelAt = "Estimating " + (probit ? "MNP" : "MNL") + " for group";
        // Let both groups be submitted, then cancel while waiting for fitted results.
        project.panel.cancelAfterChecks = 3;
        project.execute("CREATE TABLE mini_paths1_header (sentinel INT)");
        project.execute("INSERT INTO mini_paths1_header VALUES (37)");
        byte[] before = Files.readAllBytes(directory.resolve("model.costs"));
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          assertThrows(
              java.util.concurrent.CancellationException.class, () -> calibration.estimate(false));
        }
        assertArrayEquals(before, Files.readAllBytes(directory.resolve("model.costs")));
        assertEquals(37, project.number("SELECT sentinel FROM mini_paths1_header"));
        assertEquals("mini_od", parameters.getODMatrix());
        assertNoTemporaryTables(project);
      }
    }
  }

  @Test
  void calibrationAndStoredCoefficientsBothWorkOnSeparateForecastDemand() throws Exception {
    try (AssignmentTestProject project = project()) {
      final AssignmentParameters parameters = parameters(project);
      estimate(project, parameters, false);
      project.run(new FastMFAssignment(parameters), 2);
      assertCoefficients(parameters.getCostFunctions());
      assertEquals(900, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
      assertEquals(
          60,
          project.number("SELECT qty FROM mini_paths1_header WHERE grp=0 AND org=1 AND ldmode=2"),
          1e-3);
      final byte[] saved = Files.readAllBytes(directory.resolve("model.costs"));
      project.properties.setProperty(
          LogitCalibrationSettings.PROPERTY,
          new LogitCalibrationSettings(1, Map.of(1, "no_such_table", 2, "neither_this_one"))
              .encode());
      output.reset();
      parameters.setCostFunctions("model.costs");
      project.run(new ExactMFAssignment(parameters), 2);
      assertEquals(900, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
      assertEquals(
          60,
          project.number("SELECT qty FROM mini_paths1_header WHERE grp=0 AND org=1 AND ldmode=2"),
          1e-3);
      assertArrayEquals(saved, Files.readAllBytes(directory.resolve("model.costs")));
      assertFalse(output.toString(StandardCharsets.UTF_8).contains("calibration"));
    }
  }

  @Test
  void invalidTargetsDoNotReplaceCostsOrExistingScenarioResults() throws Exception {
    try (AssignmentTestProject project = project()) {
      final AssignmentParameters parameters = parameters(project);
      project.execute("CREATE TABLE mini_paths1_header (sentinel INT)");
      project.execute("INSERT INTO mini_paths1_header VALUES (17)");
      project.execute("UPDATE observed_road SET qty=-1 WHERE grp=1");
      byte[] before = Files.readAllBytes(directory.resolve("model.costs"));
      try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
        assertThrows(IllegalArgumentException.class, () -> calibration.estimate(false));
      }
      assertArrayEquals(before, Files.readAllBytes(directory.resolve("model.costs")));
      assertEquals(17, project.number("SELECT sentinel FROM mini_paths1_header"));
      assertNoTemporaryTables(project);
    }
  }

  @Test
  void unidentifiedModelsFailBeforeUpdatingTheCostFile() throws Exception {
    try (AssignmentTestProject project = project()) {
      final AssignmentParameters parameters = parameters(project);
      project.panel.prepareRun(2);
      project.execute("CREATE TABLE mini_paths1_header (sentinel INT)");
      project.execute("INSERT INTO mini_paths1_header VALUES (23)");
      project.execute("UPDATE observed_rail SET qty=0");
      byte[] before = Files.readAllBytes(directory.resolve("model.costs"));
      try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
        Exception failure =
            assertThrows(IllegalArgumentException.class, () -> calibration.estimate(false));
        assertTrue(failure.getMessage().contains("group "));
      }
      assertEquals("", output.toString(StandardCharsets.UTF_8));
      assertArrayEquals(before, Files.readAllBytes(directory.resolve("model.costs")));
      assertEquals(23, project.number("SELECT sentinel FROM mini_paths1_header"));
      assertNoTemporaryTables(project);
    }
  }

  @Test
  void missingRoutesAreLoggedAndWholeObservationsAreSkippedDuringEstimation() throws Exception {
    for (boolean probit : new boolean[] {false, true}) {
      for (boolean hsql : new boolean[] {false, true}) {
        for (boolean exact : new boolean[] {false, true}) {
          try (AssignmentTestProject project = project(hsql)) {
            output.reset();
            final AssignmentParameters parameters =
                probit ? probitParameters(project) : parameters(project);
            project.links.getModel().setValueAt(0.0, 1, NodusC.DBF_IDX_ENABLED);
            String odClass = JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_CLASS);
            project.execute("ALTER TABLE observed_road ADD " + odClass + " INT DEFAULT 0");
            project.execute("ALTER TABLE observed_rail ADD " + odClass + " INT DEFAULT 0");
            // Same OD in another class, with no observed rail demand, must remain usable.
            project.execute("INSERT INTO observed_road VALUES (0,1,2,15,1), (0,99,100,5,0)");
            project.execute("INSERT INTO observed_rail VALUES (0,99,100,7,0)");
            estimate(project, parameters, exact);
            String log = Files.readString(directory.resolve("model.costs"));
            assertEquals(
                3, log.lines().filter(line -> line.contains("skipping OD record:")).count());
            assertTrue(log.contains("group=0, org=1, dst=2, class=0"));
            assertTrue(log.contains("group=1, org=1, dst=2, class=0"));
            assertTrue(log.contains("group=0, org=99, dst=100, class=0"));
            assertTrue(
                log.contains("mode(s) 1 (observed quantity=5.0), 2 (observed quantity=7.0)"));
            assertTrue(log.contains("skipped 3 of 8 OD records"));
            assertTrue(log.contains("Exclusions apply only to estimation"));
            assertTrue(
                log.contains("excluded quantity=" + (probit ? "92.0" : "142.0") + "; retained 5."));
            assertCoverage(
                log,
                "all groups/modes",
                "skipped records=3/8 (37.500%)",
                "missing-route records=3",
                "observed quantity=" + (probit ? "707.0" : "1137.0"),
                "excluded quantity=" + (probit ? "92.0 (13.013%)" : "142.0 (12.489%)"),
                "unroutable quantity=" + (probit ? "52.0 (7.355%)" : "102.0 (8.971%)"),
                "other excluded quantity=40.0");
            assertCoverage(
                log,
                "group=1",
                "skipped records=1/3 (33.333%)",
                "observed quantity=" + (probit ? "200.0" : "600.0"),
                "excluded quantity=" + (probit ? "40.0 (20.000%)" : "80.0 (13.333%)"),
                "unroutable quantity=" + (probit ? "20.0 (10.000%)" : "60.0 (10.000%)"),
                "other excluded quantity=20.0");
            assertCoverage(
                log,
                "mode=2",
                "skipped records=3/7 (42.857%)",
                "missing-route records=3",
                "observed quantity=" + (probit ? "127.0" : "277.0"),
                "unroutable quantity=" + (probit ? "47.0 (37.008%)" : "97.0 (35.018%)"),
                "other excluded quantity=0.0");
            assertCoverage(
                log,
                "group=0, mode=1",
                "skipped records=2/5 (40.000%)",
                "missing-route records=1",
                "observed quantity=440.0",
                "excluded quantity=25.0 (5.682%)",
                "unroutable quantity=5.0 (1.136%)",
                "other excluded quantity=20.0");
            String costFile = Files.readString(directory.resolve("model.costs"));
            assertTrue(costFile.contains("calibration coverage [all groups/modes]"));
            assertTrue(
                Files.readString(directory.resolve("model.costs"))
                    .contains("skipped 3 of 8 OD records"));
            if (probit) {
              assertTrue(
                  Double.isFinite(
                      Double.parseDouble(
                          parameters.getCostFunctions().getProperty("probit.log(cost).1.0"))));
            } else {
              assertCoefficients(parameters.getCostFunctions());
            }
            assertEquals(
                probit ? 707 : 1137,
                project.number("SELECT SUM(qty) FROM observed_road")
                    + project.number("SELECT SUM(qty) FROM observed_rail"),
                1e-3);
            assertEquals("mini_od", parameters.getODMatrix());
            assertNoTemporaryTables(project);
          }
        }
      }
    }
  }

  @Test
  void userCanExplicitlyAssignAnObservedTotalIncludingExcludedCalibrationRecords()
      throws Exception {
    for (boolean probit : new boolean[] {false, true}) {
      for (boolean hsql : new boolean[] {false, true}) {
        for (boolean exact : new boolean[] {false, true}) {
          try (AssignmentTestProject project = project(hsql)) {
            output.reset();
            AssignmentParameters parameters =
                probit ? probitParameters(project) : parameters(project);
            project.links.getModel().setValueAt(0.0, 1, NodusC.DBF_IDX_ENABLED);
            estimate(project, parameters, exact);
            selectObservedDemand(project, parameters);
            project.run(
                exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2);
            String log = Files.readString(directory.resolve("model.costs"));
            assertTrue(log.contains("skipped 2 of 6 OD records"));
            assertTrue(log.contains("Exclusions apply only to estimation"));
            assertEquals(
                probit ? 680 : 1110,
                project.number("SELECT SUM(qty) FROM mini_paths1_header"),
                1e-3);
            // Calibration drops these records; assignment reallocates their full sums to road.
            assertEquals(
                probit ? 40 : 50,
                project.number(
                    "SELECT qty FROM mini_paths1_header WHERE grp=0 AND org=1 AND ldmode=1"),
                1e-3);
            assertEquals(
                probit ? 40 : 80,
                project.number(
                    "SELECT qty FROM mini_paths1_header WHERE grp=1 AND org=1 AND ldmode=1"),
                1e-3);
            assertEquals(10, project.number("SELECT COUNT(*) FROM mini_paths1_header"));
            if (probit) {
              assertTrue(
                  Double.isFinite(
                      Double.parseDouble(
                          parameters.getCostFunctions().getProperty("probit.log(cost).1.0"))));
            } else {
              assertCoefficients(parameters.getCostFunctions());
            }
            assertTrue(
                Files.readString(directory.resolve("model.costs"))
                    .contains("Exclusions apply only to estimation"));
            assertEquals("observed_total", parameters.getODMatrix());
            assertNoTemporaryTables(project);
          }
        }
      }
    }
  }

  @Test
  void skippingCalibrationObservationsDoesNotFilterSeparateForecastDemand() throws Exception {
    for (boolean probit : new boolean[] {false, true}) {
      try (AssignmentTestProject project = project()) {
        AssignmentParameters parameters = probit ? probitParameters(project) : parameters(project);
        project.links.getModel().setValueAt(0.0, 1, NodusC.DBF_IDX_ENABLED);
        estimate(project, parameters, false);
        project.run(new FastMFAssignment(parameters), 2);
        assertEquals(900, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
        assertEquals(
            300, project.number("SELECT SUM(qty) FROM mini_paths1_header WHERE org=1"), 1e-3);
        assertEquals("mini_od", parameters.getODMatrix());
        assertNoTemporaryTables(project);
      }
    }
  }

  @Test
  void skippingEveryObservationStopsWithoutDialogOrChangesToFilesAndResults() throws Exception {
    for (boolean probit : new boolean[] {false, true}) {
      try (AssignmentTestProject project = project()) {
        output.reset();
        final AssignmentParameters parameters =
            probit ? probitParameters(project) : parameters(project);
        for (int row : new int[] {1, 3, 5}) {
          project.links.getModel().setValueAt(0.0, row, NodusC.DBF_IDX_ENABLED);
        }
        project.execute("CREATE TABLE mini_paths1_header (sentinel INT)");
        project.execute("INSERT INTO mini_paths1_header VALUES (61)");
        final byte[] before = Files.readAllBytes(directory.resolve("model.costs"));
        project.panel.prepareRun(2);
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          assertFalse(calibration.estimate(false));
        }
        assertEquals("", output.toString(StandardCharsets.UTF_8));
        assertArrayEquals(before, Files.readAllBytes(directory.resolve("model.costs")));
        assertEquals(61, project.number("SELECT sentinel FROM mini_paths1_header"));
        assertEquals("mini_od", parameters.getODMatrix());
        assertTrue(project.panel.getAssignmentMenuItem().isEnabled());
        assertNoTemporaryTables(project);
      }
    }
  }

  @Test
  void interruptionLeavesFilesAndScenarioTablesUntouched() throws Exception {
    try (AssignmentTestProject project = project()) {
      final AssignmentParameters parameters = parameters(project);
      byte[] before = Files.readAllBytes(directory.resolve("model.costs"));
      try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
        Thread.currentThread().interrupt();
        try {
          assertThrows(
              java.util.concurrent.CancellationException.class, () -> calibration.estimate(false));
        } finally {
          Thread.interrupted();
        }
      }
      assertArrayEquals(before, Files.readAllBytes(directory.resolve("model.costs")));
      assertNoTemporaryTables(project);
    }
  }

  @Test
  void modeSpecificFitsPersistAndAssignWithPivotsForBothModels() throws Exception {
    for (boolean probit : new boolean[] {false, true}) {
      try (AssignmentTestProject project = project()) {
        AssignmentParameters parameters = parameters(project);
        parameters.setModalSplitMethodName(probit ? "MNP" : "MNL");
        project.links.getModel().setValueAt(2.0, 2, 9); // Road cost on OD 3 -> 4.
        double beta = probit ? -Math.sqrt(2) / (2 * Math.log(2)) : -1;
        for (int group = 0; group < 2; group++) {
          for (int row = 0; row < 3; row++) {
            double roadCost = row == 1 ? 2 : 1;
            double railCost = Math.pow(2, row);
            double difference =
                beta * Math.log(roadCost)
                    - ((probit ? 0 : Math.log(1.5 * (group + 1))) + 2 * beta * Math.log(railCost));
            double roadShare =
                probit
                    ? new double[] {0.5, 0.6914624612740131, 0.9772498680518208}[row]
                    : 1 / (1 + Math.exp(-difference));
            String where = " WHERE grp=" + group + " AND org=" + (2 * row + 1);
            project.execute("UPDATE observed_road SET qty=" + 100 * roadShare + where);
            project.execute("UPDATE observed_rail SET qty=" + 100 * (1 - roadShare) + where);
          }
        }
        project.panel.prepareRun(2);
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          calibration.setConditional(false);
          assertTrue(calibration.estimateToTable(false, "specific_params", true));
        }
        String prefix = probit ? "probit." : "";
        for (int group = 0; group < 2; group++) {
          assertEquals(
              beta,
              project.number(
                  "SELECT param_value FROM specific_params WHERE param_key='"
                      + prefix
                      + "log(cost).1."
                      + group
                      + "'"),
              1e-6);
          assertEquals(
              2 * beta,
              project.number(
                  "SELECT param_value FROM specific_params WHERE param_key='"
                      + prefix
                      + "log(cost).2."
                      + group
                      + "'"),
              1e-6);
        }
        assertTrue(
            Files.readString(directory.resolve("model_params.html"))
                .contains("Log-cost coef., mode "));
        assertFalse(Files.exists(directory.resolve("model_params.txt")));
        String htmlReport = Files.readString(directory.resolve("model_params.html"));
        assertTrue(htmlReport.contains("<h3>Commodity group"));
        assertTrue(htmlReport.contains("Final log-likelihood"));
        assertTrue(htmlReport.contains("T-statistic (zero null)"));
        assertTrue(htmlReport.contains("not robust or clustered"));
        parameters.setCostFunctions("model.costs");
        selectObservedDemand(project, parameters);
        project.run(new FastMFAssignment(parameters), 2);
        for (int group = 0; group < 2; group++) {
          for (int origin : new int[] {1, 3, 5}) {
            double expected =
                project.number(
                    "SELECT qty FROM observed_road WHERE grp=" + group + " AND org=" + origin);
            assertEquals(
                expected,
                project.number(
                    "SELECT qty FROM mini_paths1_header WHERE grp="
                        + group
                        + " AND org="
                        + origin
                        + " AND ldmode=1"),
                1e-3);
          }
        }
        assertNoTemporaryTables(project);
      }
    }
  }

  @Test
  void probitSavesAndFlagsCostCoefficientsAtZero() throws Exception {
    for (boolean zero : new boolean[] {false, true}) {
      try (AssignmentTestProject project = project()) {
        AssignmentParameters parameters = parameters(project);
        parameters.setModalSplitMethodName("MNP");
        for (int origin : new int[] {1, 3, 5}) {
          double rail = zero ? 20 : 20 * Math.pow(2, (origin - 1) / 2);
          project.execute("UPDATE observed_road SET qty=20 WHERE org=" + origin);
          project.execute("UPDATE observed_rail SET qty=" + rail + " WHERE org=" + origin);
        }
        project.panel.prepareRun(2);
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          assertTrue(calibration.estimateToTable(false, "bounded_params", false));
          assertTrue(calibration.hasNonNegativeCoefficients());
        }
        Path report = directory.resolve("model_params.html");
        assertTrue(Files.readString(report).contains("At zero upper bound"));
        assertEquals(4, project.number("SELECT COUNT(*) FROM bounded_params"
            + " WHERE param_key LIKE 'probit.log(cost).%' AND CAST(param_value AS DOUBLE)=0"));
        assertNoTemporaryTables(project);
      }
    }
  }

  @Test
  void logitSavesAZeroBoundCostCoefficient() throws Exception {
    try (AssignmentTestProject project = project()) {
      AssignmentParameters parameters = parameters(project);
      parameters.setModalSplitMethodName("MNL");
      for (int origin : new int[] {1, 3, 5}) {
        project.execute("UPDATE observed_road SET qty=20 WHERE org=" + origin);
        project.execute("UPDATE observed_rail SET qty=20 WHERE org=" + origin);
      }
      project.panel.prepareRun(2);
      try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
        assertTrue(calibration.estimateToTable(false, "bounded_params", false));
      }
      for (int group = 0; group < 2; group++) {
        assertEquals(
            0,
            project.number(
                "SELECT param_value FROM bounded_params WHERE param_key='log(cost).1."
                    + group
                    + "'"),
            1e-8);
        assertEquals(
            0,
            project.number(
                "SELECT param_value FROM bounded_params WHERE param_key='log(cost).2."
                    + group
                    + "'"),
            1e-8);
      }
      assertTrue(
          Files.readString(directory.resolve("model_params.html"))
              .contains("At zero upper bound; curvature SE only"));
      assertNoTemporaryTables(project);
    }
  }

  @Test
  void probitFitsBothGroupsAndReusesSavedCoefficientsForForecasts() throws Exception {
    for (boolean hsql : new boolean[] {false, true}) {
      for (boolean exact : new boolean[] {false, true}) {
        try (AssignmentTestProject project = project(hsql)) {
          AssignmentParameters parameters = probitParameters(project);
          setKnownProbitObservations(project);
          estimate(project, parameters, exact);
          selectObservedDemand(project, parameters);
          project.run(
              exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2);
          assertEquals(
              -Math.sqrt(2) / Math.log(2),
              Double.parseDouble(parameters.getCostFunctions().getProperty("probit.log(cost).1.0")),
              1e-7);
          assertEquals(
              -Math.sqrt(2) / (2 * Math.log(2)),
              Double.parseDouble(parameters.getCostFunctions().getProperty("probit.log(cost).1.1")),
              1e-7);
          assertEquals("-7", parameters.getCostFunctions().getProperty("probit.log(cost).1.9"));
          assertEquals("1", parameters.getCostFunctions().getProperty("probit.reference.9"));
          assertEquals("-99", parameters.getCostFunctions().getProperty("log(cost).1.0"));
          assertEquals(600, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
          assertEquals(
              97.72498680518208,
              project.number(
                  "SELECT qty FROM mini_paths1_header WHERE grp=0 AND org=5 AND ldmode=1"),
              1e-3);
          assertEquals(
              30.85375387259869,
              project.number(
                  "SELECT qty FROM mini_paths1_header WHERE grp=1 AND org=3 AND ldmode=2"),
              1e-3);
          assertEquals("observed_total", parameters.getODMatrix());
          assertNoTemporaryTables(project);
          final byte[] saved = Files.readAllBytes(directory.resolve("model.costs"));
          String report = Files.readString(directory.resolve("model.costs"));
          assertTrue(report.contains("# Log-cost SE="));
          assertTrue(report.contains("independent N(0,1)"));
          assertTrue(report.contains("# Group 0:"));
          assertTrue(report.contains("# Group 1:"));
          parameters.setODMatrix("mini_od");
          parameters.setCostFunctions("model.costs");
          project.run(
              exact ? new ExactMFAssignment(parameters) : new FastMFAssignment(parameters), 2);
          assertEquals(900, project.number("SELECT SUM(qty) FROM mini_paths1_header"), 1e-3);
          assertEquals(
              15.86552539314571,
              project.number(
                  "SELECT qty FROM mini_paths1_header WHERE grp=0 AND org=3 AND ldmode=2"),
              1e-3);
          assertEquals(
              61.70750774519738,
              project.number(
                  "SELECT qty FROM mini_paths1_header WHERE grp=1 AND org=3 AND ldmode=2"),
              1e-3);
          assertArrayEquals(saved, Files.readAllBytes(directory.resolve("model.costs")));
        }
      }
    }
  }

  @Test
  void probitFailuresAndCancellationPreserveAllGroupsAndPreviousResults() throws Exception {
    for (String reason : new String[] {"rank", "separation", "cancel"}) {
      try (AssignmentTestProject project = project()) {
        final AssignmentParameters parameters = probitParameters(project);
        project.panel.prepareRun(2);
        project.execute("CREATE TABLE mini_paths1_header (sentinel INT)");
        project.execute("INSERT INTO mini_paths1_header VALUES (53)");
        if (reason.equals("rank")) {
          project.execute("DELETE FROM observed_road WHERE grp=1 AND org<>3");
          project.execute("DELETE FROM observed_rail WHERE grp=1 AND org<>3");
        } else if (reason.equals("separation")) {
          project.execute("UPDATE observed_rail SET qty=0 WHERE grp=1");
        } else {
          project.panel.cancelAt = "Saving MNP coefficients";
        }
        byte[] before = Files.readAllBytes(directory.resolve("model.costs"));
        try (LogitCalibration calibration =
            new LogitCalibration(parameters, settings(parameters))) {
          if (reason.equals("cancel")) {
            assertThrows(
                java.util.concurrent.CancellationException.class,
                () -> calibration.estimate(false));
          } else {
            Exception failure =
                assertThrows(IllegalArgumentException.class, () -> calibration.estimate(false));
            assertTrue(failure.getMessage().contains("MNP group 1"));
          }
        }
        assertArrayEquals(before, Files.readAllBytes(directory.resolve("model.costs")));
        assertEquals(53, project.number("SELECT sentinel FROM mini_paths1_header"));
        assertEquals("mini_od", parameters.getODMatrix());
        assertNoTemporaryTables(project);
      }
    }
  }

  private LogitCalibrationSettings settings(AssignmentParameters parameters) {
    return new LogitCalibrationSettings(1, Map.of(1, "observed_road", 2, "observed_rail"));
  }

  private void estimate(
      AssignmentTestProject project, AssignmentParameters parameters, boolean exact)
      throws Exception {
    project.panel.prepareRun(2);
    project.execute("CREATE TABLE mini_paths1_header (sentinel INT)");
    project.execute("INSERT INTO mini_paths1_header VALUES (73)");
    final String selectedDemand = parameters.getODMatrix();
    try (LogitCalibration calibration = new LogitCalibration(parameters, settings(parameters))) {
      assertTrue(calibration.estimate(exact));
    }
    assertFalse(project.panel.routingProgressLengths.isEmpty());
    assertTrue(
        project.panel.routingProgressLengths.stream().allMatch(length -> length > 0),
        "Routing progress must start before any assignment worker advances it");
    assertFalse(project.panel.fittingProgressLengths.isEmpty());
    assertTrue(
        project.panel.fittingProgressLengths.stream().allMatch(length -> length == 0),
        "Fitting must stay indeterminate regardless of cancellation-check count");
    assertEquals(
        73,
        project.number("SELECT sentinel FROM mini_paths1_header"),
        "Successful estimation must preserve existing assignment results");
    assertEquals(selectedDemand, parameters.getODMatrix());
    assertNoTemporaryTables(project);
    project.execute("DROP TABLE mini_paths1_header");
  }

  private void selectObservedDemand(AssignmentTestProject project, AssignmentParameters parameters)
      throws Exception {
    // A normal, explicitly selected OD table, independent of the estimator's temporary data.
    project.execute("CREATE TABLE observed_total (grp INT, org INT, dst INT, qty DOUBLE)");
    project.execute(
        "INSERT INTO observed_total SELECT grp, org, dst, SUM(qty) AS qty "
            + "FROM (SELECT * FROM observed_road UNION ALL SELECT * FROM observed_rail) AS demand "
            + "GROUP BY grp, org, dst");
    parameters.setODMatrix("observed_total");
  }

  private AssignmentParameters probitParameters(AssignmentTestProject project) throws Exception {
    project.execute("UPDATE observed_rail SET qty=20");
    project.execute("UPDATE observed_road SET qty=40 WHERE grp=1 AND org=3");
    project.execute("UPDATE observed_road SET qty=80 WHERE grp=1 AND org=5");
    AssignmentParameters parameters = parameters(project);
    Files.writeString(
        directory.resolve("model.costs"),
        "probit.reference.9 = 1\nprobit.log(cost).1.9 = -7\nlog(cost).1.0 = -99\n",
        java.nio.file.StandardOpenOption.APPEND);
    parameters.setCostFunctions("model.costs");
    parameters.setModalSplitMethodName("MNP");
    return parameters;
  }

  private void setKnownProbitObservations(AssignmentTestProject project) throws Exception {
    // Independent standard-normal CDF values at [0,1,2] and [0,0.5,1].
    double[][] probabilities = {
      {0.5, 0.8413447460685429, 0.9772498680518208},
      {0.5, 0.6914624612740131, 0.8413447460685429}
    };
    for (int group = 0; group < 2; group++) {
      for (int row = 0; row < 3; row++) {
        String where = " WHERE grp=" + group + " AND org=" + (2 * row + 1);
        double road = 100 * probabilities[group][row];
        project.execute("UPDATE observed_road SET qty=" + road + where);
        project.execute("UPDATE observed_rail SET qty=" + (100 - road) + where);
      }
    }
  }

  private AssignmentTestProject project() throws Exception {
    return project(false);
  }

  private AssignmentTestProject project(boolean hsql) throws Exception {
    return project(hsql, false);
  }

  private AssignmentTestProject project(boolean hsql, boolean changeMeans) throws Exception {
    AssignmentTestProject project =
        new AssignmentTestProject(
            directory,
            changeMeans ? 9 : 6,
            changeMeans
                ? new double[][] {
                  {11, 1, 2, 1, 0}, {12, 1, 7, 0.25, 0}, {17, 7, 2, 0.5, 0},
                  {13, 3, 4, 1, 0}, {14, 3, 8, 0.25, 0}, {18, 8, 4, 1.5, 0},
                  {15, 5, 6, 1, 0}, {16, 5, 9, 0.25, 0}, {19, 9, 6, 3.5, 0}
                }
                : new double[][] {
                  {11, 1, 2, 1, 0}, {12, 1, 2, 1, 0},
                  {13, 3, 4, 1, 0}, {14, 3, 4, 2, 0},
                  {15, 5, 6, 1, 0}, {16, 5, 6, 4, 0}
                },
            hsql);
    for (int row : changeMeans ? new int[] {1, 2, 4, 5, 7, 8} : new int[] {1, 3, 5}) {
      project.links.getModel().setValueAt(2.0, row, NodusC.DBF_IDX_MODE);
    }
    if (changeMeans) {
      for (int row : new int[] {2, 5, 8}) {
        project.links.getModel().setValueAt(2.0, row, NodusC.DBF_IDX_MEANS);
      }
      for (int node : new int[] {7, 8, 9}) {
        project.setNodeHandling(node, NodusC.HANDLING_TRANSHIP);
      }
    }
    project.execute("CREATE TABLE observed_road (grp INT,org INT,dst INT,qty DOUBLE)");
    project.execute("CREATE TABLE observed_rail (grp INT,org INT,dst INT,qty DOUBLE)");
    for (int group = 0; group < 2; group++) {
      for (int row = 0; row < 3; row++) {
        int origin = 2 * row + 1;
        int destination = origin + 1;
        double road = 20 * Math.pow(4, row);
        int rail = 30 * (group + 1);
        project.execute(
            "INSERT INTO observed_road VALUES ("
                + group
                + ","
                + origin
                + ","
                + destination
                + ","
                + road
                + ")");
        project.execute(
            "INSERT INTO observed_rail VALUES ("
                + group
                + ","
                + origin
                + ","
                + destination
                + ","
                + rail
                + ")");
        project.execute(
            "INSERT INTO mini_od VALUES ("
                + group
                + ","
                + origin
                + ","
                + destination
                + ","
                + 100 * (group + 1)
                + ")");
      }
    }
    return project;
  }

  private AssignmentParameters parameters(AssignmentTestProject project) throws Exception {
    Files.writeString(
        directory.resolve("model.costs"),
        "# Keep this user comment\n"
            + "ld.1,1 = 0\nul.1,1 = 0\ntr.1,1 = 0\nmv.1,1 = BASECOST\n"
            + "ld.2,1 = 0\nul.2,1 = 0\ntr.2,1 = 0\nmv.2,1 = BASECOST\n");
    AssignmentParameters parameters = project.parameters(2);
    parameters.setCostFunctions("model.costs");
    parameters.setModalSplitMethodName("MNL");
    return parameters;
  }

  private void assertCoverage(String log, String scope, String... fields) {
    String coverage =
        log.lines()
            .filter(line -> line.contains("calibration coverage [" + scope + "]: "))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Missing coverage for " + scope));
    for (String field : fields) {
      assertTrue(coverage.contains(field), "Expected " + field + " in " + coverage);
    }
  }

  private void assertCoefficients(Properties coefficients) {
    for (int group = 0; group < 2; group++) {
      assertEquals(-2, Double.parseDouble(coefficients.getProperty("log(cost).1." + group)), 1e-6);
      assertEquals(
          Math.log(1.5 * (group + 1)),
          Double.parseDouble(coefficients.getProperty("(intercept).2." + group)),
          1e-6);
    }
  }

  private void assertNoTemporaryTables(AssignmentTestProject project) throws Exception {
    assertEquals(
        0,
        project.number(
            "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES "
                + "WHERE TABLE_NAME LIKE 'NODUS_MNL_%'"));
  }
}
