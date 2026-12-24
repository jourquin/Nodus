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

import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.compute.assign.Assignment;
import edu.uclouvain.core.nodus.compute.assign.AssignmentParameters;
import edu.uclouvain.core.nodus.compute.costs.CostParser;
import edu.uclouvain.core.nodus.compute.modalsplit.gui.ModalChoiceEstimationDlg;
import edu.uclouvain.core.nodus.compute.od.ODCell;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.project.TransportNames;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Coordinates standalone modal estimation from observed OD tables.
 *
 * <p>Despite its historical name, this workflow supports logit, probit and proportional cost
 * factors. {@link ModalChoiceEstimationDlg} supplies the selected method, cost file, observed-table
 * mapping and routing controls. The workflow reads the union of observed {@code (group, origin,
 * destination, class)} records, sums duplicate quantities within each mode, and uses a uniquely
 * named scratch OD table to request modal costs from the normal routing code. No path or volume
 * result tables are published and no assignment scripts run.
 *
 * <p>The selected file supplies base costs, with commodity/class overrides; numbered scenario
 * overrides are ignored. Routing makes one search per mode/means without markup and records the
 * cheapest admissible unimodal cost. Temporary equal shares ensure every feasible alternative is
 * visited, independently of its observed quantity. Costs remain in memory and are never averaged
 * over routes. Missing modes with zero observed flow are valid; positive observed flow without a
 * route excludes the entire OD record from the fit, preserving the retained observations' shares.
 *
 * <p>Commodity groups can be fitted separately or jointly. In both cases each OD/class record
 * retains its route costs and observed quantities. The dialog saves a parameter table and an HTML
 * report named {@code <cost-file-stem>_params.html}. It records the estimation settings above the
 * {@code @paramTable} link in the output cost file. The earlier cost-file
 * overloads remain available for existing scripted callers. A successful in-place save also
 * refreshes the caller's in-memory cost properties. The caller's assignment OD selection, scenario
 * and routing controls remain unchanged.
 * Exclusions apply only to estimation and never filter a subsequent assignment's demand.
 *
 * <p>Use a fresh instance for one estimation and close it in a try-with-resources block. The class
 * owns its scratch table but borrows the project's JDBC connection, which it never closes. It uses
 * isolated connections for scratch-table DDL and parameter saving so database DDL cannot commit
 * unrelated project changes. The caller must serialize computations using the project's assignment
 * resources; this workflow is not reentrant. Routing workers share the observation map only while
 * its keys are stable and own distinct OD records. After routing, commodity-group fits and their
 * likelihood batches share a bounded worker pool. Workers share no JDBC connection; the
 * coordinating thread saves the completed result once.
 *
 * <p>Preparation and fitting report indeterminate progress; routing reports its own progress.
 * Cancellation is propagated as {@link CancellationException}, not a failed statistical fit.
 * Closing after success, failure or cancellation removes the scratch demand table.
 */
public final class LogitCalibration implements AutoCloseable {
  /** Smallest allowed symmetric bound for Box–Cox exponents. */
  public static final int MIN_BOX_COX_LIMIT = BoxCoxProfile.MIN_LIMIT;
  /** Default symmetric bound for Box–Cox exponents. */
  public static final int DEFAULT_BOX_COX_LIMIT = BoxCoxProfile.DEFAULT_LIMIT;
  /** Largest allowed symmetric bound for Box–Cox exponents. */
  public static final int MAX_BOX_COX_LIMIT = BoxCoxProfile.MAX_LIMIT;

  private final AssignmentParameters parameters;
  private final LogitCalibrationSettings settings;
  private final ModalEstimationReport reportRenderer;
  private final Connection connection;
  private final Map<String, Observation> observations = new LinkedHashMap<>();
  private final int[] modes;
  private final String method;
  private String outputTable;
  private String mergedTable = "";
  private boolean overwriteMergedTable;
  private boolean estimatePivots;
  private boolean computeElasticities;
  private boolean conditional = true;
  private ModalTransform costTransform;
  private int boxCoxLimit = BoxCoxProfile.DEFAULT_LIMIT;
  private boolean withTime;
  private boolean generalizedCost;
  private boolean exogenousVot;
  private ModalTransform generalizedCostTransform = ModalTransform.LOG;
  private ModalTransitTime transitTime = ModalTransitTime.COMPLETE_SECONDS;
  private ModalTransform timeTransform = ModalTransform.NONE;
  private boolean nonNegativeCoefficients;
  private boolean nonPositiveTimeValues;
  private boolean conditionalTime;
  private boolean jointCommodityGroups;
  private double pivotMaxAbs = ModalParameterTable.DEFAULT_PIVOT_MAX_ABS;
  private final StringBuilder skippedDetails = new StringBuilder();
  private String temporaryTable;
  private Connection scratchConnection;

  /**
   * Creates a standalone estimator.
   *
   * @param parameters cost file, modal method, detour and threads; scenario, routing iterations,
   *     markup and OD selection are not used
   * @param settings observed modal tables and reference mode
   */
  public LogitCalibration(AssignmentParameters parameters, LogitCalibrationSettings settings) {
    this(parameters, settings, false);
  }

  /**
   * Selects common or mode-specific cost coefficients before starting estimation.
   *
   * @param conditional true for a common coefficient, false for mode-specific logit/probit slopes
   */
  public void setConditional(boolean conditional) {
    this.conditional = conditional;
  }

  /**
   * Selects whether the commodity groups share fitted parameters.
   *
   * @param joint true to share sensitivities in Logit and Probit, or modal factors in Proportional
   */
  public void setJointCommodityGroups(boolean joint) {
    jointCommodityGroups = joint;
  }

  /**
   * Saves the fitted model's cost and transit-time elasticities in a companion HTML report.
   *
   * @param enabled whether to compute elasticities after fitting
   */
  public void setComputeElasticities(boolean enabled) {
    computeElasticities = enabled;
  }

  /**
   * Selects the explanatory variables and their natural-log transformations.
   *
   * @param logCost transform the transport cost
   * @param withTime include the transit time of the cheapest admissible modal route
   * @param logTime transform the transit time when included
   */
  public void setVariables(boolean logCost, boolean withTime, boolean logTime) {
    setVariables(ModalTransform.fromLog(logCost), withTime, ModalTransform.fromLog(logTime));
  }

  /**
   * Selects the variables and how their values enter the modal model.
   *
   * @param cost transformation of transport cost
   * @param withTime whether to include a separate transit-time term
   * @param time transformation of transit time when included as a separate term
   */
  public void setVariables(ModalTransform cost, boolean withTime, ModalTransform time) {
    this.costTransform = java.util.Objects.requireNonNull(cost);
    this.withTime = withTime;
    this.timeTransform = withTime ? java.util.Objects.requireNonNull(time) : ModalTransform.NONE;
  }

  /**
   * Sets the absolute lower and upper search bound for both Box–Cox exponents.
   *
   * @param limit positive integer from 2 through 6
   */
  public void setBoxCoxLimit(int limit) {
    boxCoxLimit = BoxCoxProfile.validateLimit(limit);
  }

  /**
   * Selects the path duration and units for transit time before transformation.
   *
   * @param movingOnly true to use the movement portion of the route
   * @param hours true to use hours instead of seconds
   */
  public void setTransitTimeOptions(boolean movingOnly, boolean hours) {
    transitTime = ModalTransitTime.of(movingOnly, hours);
  }

  /**
   * Fits one common slope on generalized cost per commodity group.
   *
   * @param enabled whether to use the generalized-cost specification for logit or probit
   */
  public void setGeneralizedCost(boolean enabled) {
    generalizedCost = enabled;
  }

  /**
   * Uses fixed value-of-time rates from the source cost functions.
   *
   * @param enabled whether to hold VOT fixed instead of estimating it
   */
  public void setExogenousVot(boolean enabled) {
    exogenousVot = enabled;
  }

  /**
   * Selects the transformation of generalized cost.
   *
   * @param transform transformation applied after adding the value-of-time charge
   */
  public void setGeneralizedCostTransform(ModalTransform transform) {
    generalizedCostTransform = java.util.Objects.requireNonNull(transform);
  }

  private boolean usesTransitTime() {
    return withTime || generalizedCost || exogenousVot;
  }

  private boolean usesSeparateVotTransforms() {
    return exogenousVot && withTime && !generalizedCost
        && (costTransform != ModalTransform.NONE || timeTransform != ModalTransform.NONE)
        && !"Proportional".equals(method);
  }

  /**
   * Indicates whether a cost or transit-time coefficient hit its upper bound during estimation.
   *
   * @return true if any fitted cost or transit-time slope reached the zero upper bound
   */
  public boolean hasNonNegativeCoefficients() {
    return nonNegativeCoefficients;
  }

  /**
   * Indicates whether a generalized-cost value of time hit its lower bound during estimation.
   *
   * @return true if any fitted generalized-cost value of time reached the zero lower bound
   */
  public boolean hasNonPositiveTimeValues() {
    return nonPositiveTimeValues;
  }

  /**
   * Selects whether the transit-time coefficient or generalized-cost value of time is shared.
   *
   * @param conditionalTime true for a common coefficient, false for one coefficient per mode
   */
  public void setConditionalTime(boolean conditionalTime) {
    this.conditionalTime = conditionalTime;
  }

  /**
   * Creates a standalone estimator; no assignment is launched and no scenario is replaced.
   *
   * <p>The former terminal-logging argument is ignored; diagnostics are saved with the estimate.
   *
   * @param parameters cost file, modal method, detour and threads; scenario, routing iterations,
   *     markup and OD selection are not used
   * @param settings observed modal tables and reference mode
   * @param logToTerminal retained for binary compatibility; ignored
   */
  @Deprecated
  public LogitCalibration(
      AssignmentParameters parameters, LogitCalibrationSettings settings, boolean logToTerminal) {
    this.parameters = parameters;
    method = parameters.getModalSplitMethodName();
    costTransform = ModalTransform.fromLog(!"Proportional".equals(method));
    this.settings = settings;
    reportRenderer = new ModalEstimationReport(
        mode -> TransportNames.modeName(parameters.getNodusProject()::getProperty, mode));
    connection = parameters.getNodusProject().getMainJDBCConnection();
    modes = settings.getTables().keySet().stream().mapToInt(Integer::intValue).toArray();
  }

  /**
   * Fits and saves coefficients using a temporary sum of the observed modal matrices.
   *
   * <p>Routing only discovers feasible alternatives and their costs. This operation does not
   * publish path or volume results, run assignment scripts, or alter the selected assignment OD
   * matrix. Callers must close the estimator to remove its temporary demand table, including on
   * failure or cancellation. All groups must fit before the cost file is updated.
   *
   * @param exact whether to use exact multi-flow routing
   * @return false when every observed OD record was skipped because of missing routes
   * @throws CancellationException when interruption or the progress control cancels the operation
   * @throws Exception if data validation, routing, estimation or saving fails
   */
  public boolean estimate(boolean exact) throws Exception {
    return estimate(exact, parameters.getCostFunctionsPath());
  }

  /**
   * Fits using the selected source cost file and saves its updated contents to another file.
   *
   * <p>Calling this overload authorizes replacement of an existing output. Interactive callers must
   * confirm that replacement first. The source and destination are checked for intervening edits
   * before saving; failure or cancellation leaves both untouched. Routing always uses the source,
   * and the caller's selected source path remains unchanged.
   *
   * @param exact Whether to use exact multi-flow routing
   * @param output File to create or replace with source costs and estimated parameters
   * @return False when every observed OD record was skipped because of missing routes
   * @throws Exception If validation, routing, estimation or saving fails, or on cancellation
   */
  public boolean estimate(boolean exact, java.nio.file.Path output) throws Exception {
    return estimate(exact, LogitCostFile.target(parameters.getCostFunctionsPath(), output));
  }

  /** Runs a dialog-approved save using the destination snapshot captured before confirmation. */
  boolean estimate(boolean exact, LogitCostFile.Target target) throws Exception {
    nonNegativeCoefficients = false;
    nonPositiveTimeValues = false;
    if (!LogitCalibrationSettings.supportsMethod(method)) {
      throw new IllegalArgumentException("Unsupported calibration method: " + method);
    }
    settings.validate();
    target.checkUnchanged();
    final java.nio.file.Path htmlFile =
        reportPath(outputTable == null ? target.source : target.file);
    final byte[] original = target.original;
    Properties sourceCosts = new Properties();
    sourceCosts.load(new ByteArrayInputStream(original));
    Properties fixedRates = new Properties();
    if (exogenousVot) {
      fixedRates = CostParser.baseValueOfTimeProperties(sourceCosts);
      if (fixedRates.isEmpty()) {
        throw new IllegalArgumentException("The source cost file contains no base VOT values");
      }
    }
    if (usesTransitTime()) {
      if ("Proportional".equals(method) && (withTime || generalizedCost)) {
        throw new IllegalArgumentException(
            "Proportional estimation requires a single modal cost variable");
      }
      if (!CostParser.hasDurationFunctions(sourceCosts)) {
        throw new IllegalArgumentException(
            "Cost and transit-time estimation requires transit-time functions in the source file");
      }
      if (target.keepsDestination()) {
        Properties outputCosts = new Properties();
        outputCosts.load(new ByteArrayInputStream(target.previous));
        if (!CostParser.hasDurationFunctions(outputCosts)) {
          throw new IllegalArgumentException(
              "The destination cost file needs transit-time functions for the estimated model");
        }
      }
    }
    parameters.getNodusProject().getNodusMapPanel().startProgress(0);
    try {
      for (int column = 0; column < modes.length; column++) {
        readTable(settings.getTables().get(modes[column]), column);
      }
      observations.values().removeIf(row -> row.total() == 0);
      if (observations.isEmpty()) {
        throw new IllegalArgumentException(
            "The observed modal matrices contain no positive demand");
      }
      createDemandTable();
    } finally {
      parameters.getNodusProject().getNodusMapPanel().stopProgress();
    }
    AssignmentParameters preliminary = preliminaryParameters(sourceCosts);
    parameters.getNodusProject().getNodusMapPanel().startProgress(0);
    try {
      checkCancelled("Computing " + method + " calibration costs");
      Assignment.computeModalChoiceCosts(preliminary, exact, new Collector(), scratchConnection);
    } finally {
      parameters.getNodusProject().getNodusMapPanel().stopProgress();
    }

    String skippedSummary;
    parameters.getNodusProject().getNodusMapPanel().startProgress(0);
    try {
      skippedSummary = skipUnroutableObservations();
    } finally {
      parameters.getNodusProject().getNodusMapPanel().stopProgress();
    }
    if (observations.isEmpty()) {
      if (outputTable != null) {
        ReportFiles reports = new ReportFiles(htmlFile, "");
        reports.install(
            "<h2>No usable observations</h2><p>No coefficients were saved.</p>",
            method
                + " calibration: no usable OD observations remain."
                + " No coefficients were saved.\n"
                + skippedSummary
                + skippedDetails);
      }
      return false;
    }
    Map<Integer, List<Observation>> groups = new TreeMap<>();
    for (Observation row : observations.values()) {
      groups.computeIfAbsent(row.group, key -> new ArrayList<>()).add(row);
    }
    final Properties fitted = new Properties();
    if (exogenousVot) {
      applyExogenousVot(fixedRates);
      String prefix = ModalParameterTable.modelPrefix(method)
          + ExogenousVot.RATE;
      // Keep generic fallbacks with the coefficients for each group, even after a partial refit.
      for (int group : groups.keySet()) {
        CostParser.baseValueOfTimeProperties(fixedRates, group).forEach((key, rate) ->
            fitted.setProperty(prefix + key + "." + group, rate.toString()));
      }
    }
    StringBuilder report = new StringBuilder("# Estimated by Nodus at " + Instant.now() + "\n");
    report.append("# Observed matrices: ").append(settings.encode()).append('\n');
    report.append("# Commodity-group estimation: ").append(commodityEstimation()).append('\n');
    report.append("# Model: ").append(method).append('\n');
    if (generalizedCost) {
      report.append("# Generalized cost: cost + value of time * duration\n");
      report.append("# Generalized-cost transformation: ")
          .append(transformDescription(generalizedCostTransform)).append('\n');
      report.append("# Transit-time definition: ").append(transitTime.scope()).append(" in ")
          .append(transitTime.units()).append('\n');
      report.append("# ").append(generalizedVotDescription()).append('\n');
    } else {
      if (!"Proportional".equals(method)) {
        report
            .append("# Cost coefficients: ")
            .append(conditional ? "conditional (common)" : "mode-specific")
            .append(", transform=").append(costTransform)
            .append("; cost coefficients bounded above by zero.\n");
      }
      if (withTime && !exogenousVot) {
        report.append("# Transit-time coefficients: ")
            .append(conditionalTime ? "conditional (common)" : "mode-specific")
            .append(", transform=").append(timeTransform)
            .append("; ").append(transitTime.scope()).append(" in ").append(transitTime.units())
            .append("; coefficients bounded above by zero.\n");
      }
      if (exogenousVot) {
        report.append("# ").append(generalizedVotDescription()).append('\n')
            .append("# Transit-time definition: ").append(transitTime.scope()).append(" in ")
            .append(transitTime.units()).append('\n')
            .append("# ").append(exogenousVotFeatureDescription()).append('\n');
      }
    }
    report
        .append("# Routing: ")
        .append(exact ? "Exact multi-flow" : "Fast multi-flow")
        .append(", base costs (no numbered scenario overrides), one search per mode/means")
        .append(", no cost markup")
        .append(", max detour=")
        .append(parameters.getMaxDetour())
        .append('\n');
    skippedSummary.lines().forEach(line -> report.append("# ").append(line).append('\n'));
    report.append("# Reference mode: ").append(settings.getReferenceMode()).append('\n');
    if ("MNP".equals(method)) {
      report.append("# Probit errors: independent N(0,1); deterministic normal integration.\n");
    } else if ("Proportional".equals(method)) {
      report.append("# Modal shares proportional to 1/(k*transformed cost)"
          + "; reference factor k=1.\n")
          .append("# Cost transform: ").append(costTransform).append('\n');
      report.append("# Positive modal cost factors; inverse-weight exponent fixed at -1.\n");
    }
    report.append("# Cost per mode: cheapest admissible route; no averaging across routes.\n");
    report.append("# SEs use original quantities as frequency weights; not robust/clustered.\n");
    parameters.getNodusProject().getNodusMapPanel().startProgress(0);
    try {
      Map<Integer, GroupFit> results = fitGroups(groups, fitted);
      StringBuilder htmlGroups = new StringBuilder();
      if (jointCommodityGroups) {
        List<LogCostChoiceEstimate> estimates = new ArrayList<>(results.size());
        results.values().forEach(result -> estimates.add(result.estimate));
        htmlGroups.append(ModalEstimationReport.joint(modes.length, estimates));
      }
      StringBuilder htmlPivots = new StringBuilder();
      int pivotCount = 0;
      for (GroupFit result : results.values()) {
        report.append(result.report);
        htmlGroups.append(result.behavioralHtml);
        if (!result.pivotHtml.isEmpty()) {
          htmlPivots.append("<h3>Commodity group ").append(result.group).append("</h3>")
              .append(result.pivotHtml);
        }
        pivotCount += result.pivots;
        nonNegativeCoefficients |= result.nonNegativeCoefficients;
        nonPositiveTimeValues |= result.nonPositiveTimeValues;
      }
      final String htmlLayers =
          ModalEstimationReport.layers(htmlGroups.toString(), htmlPivots.toString());
      String elasticityTables = "";
      if (computeElasticities) {
        Map<Integer, ModalElasticities.Result> byGroup = new TreeMap<>();
        results.forEach((group, fit) -> byGroup.put(group, fit.elasticities));
        elasticityTables = reportRenderer.elasticities(modes, byGroup, usesTransitTime(),
            transitTime, outputTable != null && estimatePivots);
      }
      checkCancelled("Saving " + method + " coefficients");
      report.append(skippedDetails);
      if (outputTable != null) {
        fitted.setProperty(ModalParameterTable.METHOD, method);
        fitted.setProperty(ModalParameterTable.PIVOTS, Boolean.toString(estimatePivots));
        if (estimatePivots) {
          fitted.setProperty(ModalParameterTable.PIVOT_MAX_ABS, Double.toString(pivotMaxAbs));
        }
        report
            .append("# Pivot calibration: ")
            .append(
                estimatePivots
                    ? "mode_od_group, 80 iterations maximum, damping=0.7, "
                        + "maximum step=2, absolute bound="
                        + pivotMaxAbs
                        + ", epsilon=1e-6 tonnes"
                    : "disabled")
            .append('\n');
        if (estimatePivots) {
          report
              .append("# Estimated bounded OD/group pivot constants: ")
              .append(pivotCount)
              .append('\n');
        }
        java.util.TreeSet<String> reportedKeys = new java.util.TreeSet<>();
        for (String key : fitted.stringPropertyNames()) {
          if (!key.startsWith("pivot.")) {
            reportedKeys.add(key);
          }
        }
        for (String key : reportedKeys) {
          report.append(key).append('=').append(fitted.getProperty(key)).append('\n');
        }
        try (Connection parameterConnection =
                ModalParameterTable.openIndependentConnection(
                    parameters.getNodusProject(), connection);
            ModalMatrixMerge.Prepared merge =
                mergedTable.isEmpty()
                    ? null
                    : ModalMatrixMerge.prepare(
                        parameterConnection,
                        connection,
                        mergedTable,
                        settings.getTables().values(),
                        outputTable,
                        overwriteMergedTable)) {
          Properties saved =
              saveTableOutputs(
                  parameterConnection,
                  outputTable,
                  fitted,
                  target,
                  htmlFile,
                  report,
                  () ->
                      !Thread.currentThread().isInterrupted()
                          && parameters
                              .getNodusProject()
                              .getNodusMapPanel()
                              .updateProgress("Saving modal parameters"),
                  merge == null ? () -> {} : merge::write,
                  htmlLayers,
                  elasticityTables,
                  estimationSettings(exact, target));
          if (merge != null) {
            merge.complete();
          }
          if (!target.isCopy()) {
            parameters.getCostFunctions().clear();
            parameters.getCostFunctions().putAll(saved);
          }
        }
      } else {
        ReportFiles reports = new ReportFiles(htmlFile, elasticityTables);
        Properties saved;
        try {
          reports.install(htmlLayers, report.toString());
          saved = LogitCostFile.save(target, original, fitted, report.toString(), method);
        } catch (Exception failure) {
          try {
            reports.restore();
          } catch (IOException recovery) {
            failure.addSuppressed(recovery);
          }
          throw failure;
        }
        parameters.getCostFunctions().clear();
        parameters.getCostFunctions().putAll(saved);
      }
    } finally {
      parameters.getNodusProject().getNodusMapPanel().stopProgress();
    }
    return true;
  }

  /**
   * Fits the behavioral model and optional OD/group pivots into a named parameter table.
   *
   * @param exact whether to use exact multi-flow routing
   * @param table name of the parameter table to create or replace
   * @param pivots whether to estimate OD/group pivot constants
   * @return false when every observed OD record was skipped because of missing routes
   * @throws Exception if validation, routing, estimation or saving fails, or on cancellation
   */
  public boolean estimateToTable(boolean exact, String table, boolean pivots) throws Exception {
    return estimateToTable(exact, table, pivots, ModalParameterTable.DEFAULT_PIVOT_MAX_ABS);
  }

  /**
   * Fits the selected model with an optional user-chosen bound on OD/group pivots.
   *
   * @param exact whether to use exact multi-flow routing
   * @param table name of the parameter table to create or replace
   * @param pivots whether to estimate OD/group pivot constants
   * @param maxAbs maximum absolute value of an estimated pivot
   * @return false when every observed OD record was skipped because of missing routes
   * @throws Exception if validation, routing, estimation or saving fails, or on cancellation
   */
  public boolean estimateToTable(boolean exact, String table, boolean pivots, double maxAbs)
      throws Exception {
    return estimateToTable(exact, table, pivots, maxAbs, "", false);
  }

  /**
   * Saves an optional merged assignment matrix in the same transaction as the parameters.
   *
   * @param exact whether to use exact multi-flow routing
   * @param table name of the parameter table to create or replace
   * @param pivots whether to estimate OD/group pivot constants
   * @param maxAbs maximum absolute value of an estimated pivot
   * @param mergedMatrix name of the optional merged assignment matrix
   * @param overwrite whether an existing merged matrix may be replaced
   * @return false when every observed OD record was skipped because of missing routes
   * @throws Exception if validation, routing, estimation or saving fails, or on cancellation
   */
  public boolean estimateToTable(
      boolean exact,
      String table,
      boolean pivots,
      double maxAbs,
      String mergedMatrix,
      boolean overwrite)
      throws Exception {
    java.nio.file.Path source = parameters.getCostFunctionsPath();
    return estimateToTable(
        exact,
        table,
        pivots,
        maxAbs,
        mergedMatrix,
        overwrite,
        LogitCostFile.target(source, source));
  }

  /**
   * Fits the model and saves its parameters using the output prepared before confirmation.
   *
   * @param exact whether to use exact multi-flow routing
   * @param pivots whether to estimate OD/group pivot constants
   * @param maxAbs maximum absolute value of an estimated pivot
   * @param merge whether to save the requested merged matrix
   * @param overwrite whether an existing merged matrix may be replaced
   * @param output the confirmed output selection
   * @return false when every observed OD record was skipped because of missing routes
   * @throws Exception if validation, routing, estimation or saving fails, or on cancellation
   */
  public boolean estimateToTable(boolean exact, boolean pivots, double maxAbs, boolean merge,
      boolean overwrite, ModalEstimationOutput output) throws Exception {
    return estimateToTable(exact, output.parameterTable(), pivots, maxAbs,
        merge ? output.mergedTable() : "", overwrite, output.target);
  }

  /** Saves table-backed estimates using the source and the confirmed output snapshot. */
  boolean estimateToTable(
      boolean exact,
      String table,
      boolean pivots,
      double maxAbs,
      String mergedMatrix,
      boolean overwrite,
      LogitCostFile.Target target)
      throws Exception {
    outputTable = ModalParameterTable.validateName(table);
    mergedTable = ModalMatrixMerge.validateName(mergedMatrix, settings.getTables().values(), table);
    overwriteMergedTable = overwrite;
    estimatePivots = pivots;
    pivotMaxAbs = ModalParameterTable.validatePivotMaxAbs(maxAbs);
    java.nio.file.Path report = reportPath(target.file);
    if (Files.exists(report) && (!Files.isRegularFile(report) || !Files.isWritable(report))) {
      throw new java.io.IOException("Cannot replace estimation report: " + report);
    }
    return estimate(exact, target);
  }

  /**
   * Removes whole OD records having positive observed flow on at least one unroutable mode.
   *
   * <p>Coverage denominators use the original observations in each group/mode scope. Excluded
   * quantity includes both genuinely unroutable flow and otherwise routable flow discarded with the
   * same record. Modal record counts include positive modal demand only. The returned report is
   * preserved for the estimation report.
   */
  private String skipUnroutableObservations() throws Exception {
    final int total = observations.size();
    List<Observation> skipped = new ArrayList<>();
    RouteStatistics overall = new RouteStatistics();
    RouteStatistics[] byMode = newRouteStatistics();
    Map<Integer, RouteStatistics> byGroup = new TreeMap<>();
    Map<Integer, RouteStatistics[]> byGroupAndMode = new TreeMap<>();
    int checked = 0;
    Iterator<Observation> iterator = observations.values().iterator();
    while (iterator.hasNext()) {
      if (checked++ % 256 == 0) {
        checkCancelled("Checking calibration routes");
      }
      Observation row = iterator.next();
      List<String> missing = new ArrayList<>();
      double unroutableQuantity = 0;
      for (int mode = 0; mode < modes.length; mode++) {
        if (row.quantities[mode] > 0 && !Double.isFinite(row.costs[mode])) {
          missing.add(modes[mode] + " (observed quantity=" + row.quantities[mode] + ")");
          unroutableQuantity += row.quantities[mode];
        }
      }
      final boolean excluded = !missing.isEmpty();
      overall.add(row.total(), unroutableQuantity, excluded);
      byGroup
          .computeIfAbsent(row.group, key -> new RouteStatistics())
          .add(row.total(), unroutableQuantity, excluded);
      RouteStatistics[] groupModes =
          byGroupAndMode.computeIfAbsent(row.group, key -> newRouteStatistics());
      for (int mode = 0; mode < modes.length; mode++) {
        double missingQuantity = Double.isFinite(row.costs[mode]) ? 0 : row.quantities[mode];
        byMode[mode].add(row.quantities[mode], missingQuantity, excluded);
        groupModes[mode].add(row.quantities[mode], missingQuantity, excluded);
      }
      if (excluded) {
        skippedDetails.append(
            "# "
                + method
                + " calibration: skipping OD record: group="
                + row.group
                + ", org="
                + row.origin
                + ", dst="
                + row.destination
                + ", class="
                + row.odClass
                + "; no admissible route for mode(s) "
                + String.join(", ", missing)
                + "; excluded quantity across all modes="
                + row.total()
                + "\n");
        skipped.add(row);
        iterator.remove();
      }
    }
    String summary =
        method
            + " calibration: skipped "
            + skipped.size()
            + " of "
            + total
            + " OD records (group/origin/destination/class), excluded quantity="
            + overall.excludedQuantity
            + "; retained "
            + observations.size()
            + ".";
    StringBuilder diagnostics = new StringBuilder(summary).append('\n');
    diagnostics.append(
        "Coverage percentages use observed demand before exclusions within each "
            + "listed group/mode; mode record counts include positive modal demand only.\n");
    diagnostics.append(
        "Unroutable quantity has no admissible route. Other excluded quantity has "
            + "a route but is removed from estimation with the same OD record.\n");
    diagnostics.append("Exclusions apply only to estimation; assignment demand is unchanged.\n");
    appendCoverage(diagnostics, "all groups/modes", overall);
    for (Map.Entry<Integer, RouteStatistics> group : byGroup.entrySet()) {
      appendCoverage(diagnostics, "group=" + group.getKey(), group.getValue());
    }
    for (int mode = 0; mode < modes.length; mode++) {
      appendCoverage(diagnostics, "mode=" + modes[mode], byMode[mode]);
    }
    for (Map.Entry<Integer, RouteStatistics[]> group : byGroupAndMode.entrySet()) {
      for (int mode = 0; mode < modes.length; mode++) {
        appendCoverage(
            diagnostics,
            "group=" + group.getKey() + ", mode=" + modes[mode],
            group.getValue()[mode]);
      }
    }
    return diagnostics.toString();
  }

  /** Allocates independent counters in the fixed ascending mode-column order. */
  private RouteStatistics[] newRouteStatistics() {
    RouteStatistics[] result = new RouteStatistics[modes.length];
    Arrays.setAll(result, mode -> new RouteStatistics());
    return result;
  }

  /** Shares the worker pool between groups and likelihood batches within large groups. */
  private Map<Integer, GroupFit> fitGroups(
      Map<Integer, List<Observation>> groups, Properties fitted) throws Exception {
    int workers = Math.max(1,
        Math.min(parameters.getThreads(), Runtime.getRuntime().availableProcessors()));
    ForkJoinPool pool = new ForkJoinPool(workers);
    ExecutorCompletionService<Map<Integer, GroupFit>> completed =
        new ExecutorCompletionService<>(pool);
    AtomicBoolean active = new AtomicBoolean(true);
    BooleanSupplier proceed = () -> active.get() && !Thread.currentThread().isInterrupted();
    Map<Integer, GroupFit> results = new TreeMap<>();
    try {
      if (jointCommodityGroups) {
        completed.submit(() -> fitJointly(groups, fitted, proceed));
      } else {
        List<Map.Entry<Integer, List<Observation>>> scheduled = new ArrayList<>(groups.entrySet());
        scheduled.sort(Comparator.comparingInt(
            (Map.Entry<Integer, List<Observation>> entry) -> entry.getValue().size()).reversed());
        for (Map.Entry<Integer, List<Observation>> entry : scheduled) {
          final int group = entry.getKey();
          checkCancelled("Estimating " + method + " for group " + group);
          completed.submit(() -> Map.of(group, fitGroup(group, entry.getValue(), fitted, proceed)));
        }
      }
      for (int remaining = jointCommodityGroups ? 1 : groups.size(); remaining > 0; remaining--) {
        Future<Map<Integer, GroupFit>> future;
        do {
          checkCancelled(jointCommodityGroups
              ? "Estimating " + method + " jointly across " + groups.size() + " commodity groups"
              : "Estimating " + method + " for group parameters (" + results.size()
                  + "/" + groups.size() + " commodity groups complete)");
          future = completed.poll(200, TimeUnit.MILLISECONDS);
        } while (future == null);
        results.putAll(future.get());
      }
      return results;
    } catch (ExecutionException failed) {
      Throwable cause = failed.getCause();
      if (cause instanceof Error) {
        throw (Error) cause;
      }
      if (cause instanceof Exception) {
        throw (Exception) cause;
      }
      throw new IllegalStateException(cause);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new CancellationException(method + " calibration canceled");
    } finally {
      active.set(false);
      pool.shutdownNow();
      try {
        pool.awaitTermination(5, TimeUnit.SECONDS);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private Map<Integer, GroupFit> fitJointly(Map<Integer, List<Observation>> groups,
      Properties fitted, BooleanSupplier proceed) throws Exception {
    List<Observation> rows = new ArrayList<>();
    groups.values().forEach(rows::addAll);
    Map<Integer, LogCostChoiceEstimate> estimates;
    try {
      estimates = estimateRows(rows, true, proceed);
    } catch (CancellationException cancelled) {
      throw cancelled;
    } catch (IllegalArgumentException | IllegalStateException failure) {
      throw fittingFailure("joint fit", failure);
    }
    Map<Integer, GroupFit> results = new TreeMap<>();
    for (Map.Entry<Integer, LogCostChoiceEstimate> entry : estimates.entrySet()) {
      final int group = entry.getKey();
      results.put(group, prepareGroupFit(group, groups.get(group), entry.getValue(),
          fitted, proceed));
    }
    return results;
  }

  /** Each worker writes only its own group's keys and returns its report for ordered assembly. */
  private GroupFit fitGroup(
      int group, List<Observation> rows, Properties fitted, BooleanSupplier proceed)
      throws Exception {
    LogCostChoiceEstimate behavioral;
    try {
      behavioral = estimateRows(rows, false, proceed).get(0);
    } catch (CancellationException cancelled) {
      throw cancelled;
    } catch (IllegalArgumentException | IllegalStateException failure) {
      throw fittingFailure("group " + group, failure);
    }
    return prepareGroupFit(group, rows, behavioral, fitted, proceed);
  }

  private GroupFit prepareGroupFit(int group, List<Observation> rows,
      LogCostChoiceEstimate behavioral, Properties fitted, BooleanSupplier proceed)
      throws Exception {
    if (!proceed.getAsBoolean()) {
      throw new CancellationException(method + " calibration canceled");
    }
    StringBuilder groupReport = new StringBuilder();
    try {
      stageGroupParameters(group, behavioral, fitted, groupReport);
      int pivots = 0;
      String pivotHtml = "";
      final boolean withPivots = outputTable != null && estimatePivots;
      if (withPivots) {
        List<ModalPivotEstimator.Row> pivotRows = new ArrayList<>(rows.size());
        for (Observation row : rows) {
          pivotRows.add(diagnosticRow(row));
        }
        ModalPivotEstimator.Result pivotResult =
            ModalPivotEstimator.estimateWithDiagnostics(
                pivotRows,
                Map.of(group, behavioral),
                modes,
                Arrays.binarySearch(modes, settings.getReferenceMode()),
                method,
                pivotMaxAbs,
                fitted,
                proceed);
        pivots = pivotResult.saved;
        pivotHtml = reportRenderer.pivots(pivotResult.groups.get(group));
      }
      ModalElasticities.Result elasticities = computeElasticities
          ? calculateElasticities(rows, behavioral, withPivots ? fitted : null, proceed) : null;
      return new GroupFit(
          group,
          behavioral,
          groupReport.toString(),
          pivots,
          reportRenderer.group(
              group, method, modes, settings.getReferenceMode(), behavioral,
              transitTime, boxCoxLimit, jointCommodityGroups, exogenousVot),
          pivotHtml,
          elasticities,
          behavioral.hasNonNegativeCost() || behavioral.hasNonNegativeTime(),
          behavioral instanceof GeneralizedCostEstimate
              && ((GeneralizedCostEstimate) behavioral).hasNonPositiveTimeValue());
    } catch (CancellationException cancelled) {
      throw cancelled;
    } catch (IllegalArgumentException | IllegalStateException failure) {
      throw fittingFailure("group " + group, failure);
    }
  }

  private static ModalPivotEstimator.Row diagnosticRow(Observation row) {
    return new ModalPivotEstimator.Row(
        row.group, row.origin, row.destination, row.costs, row.times, row.quantities,
        row.fixedRates);
  }

  private ModalElasticities.Result calculateElasticities(List<Observation> rows,
      LogCostChoiceEstimate estimate, Properties pivots, BooleanSupplier proceed) {
    ModalElasticities calculator =
        new ModalElasticities(modes, estimate, "MNP".equals(method), pivots, pivotMaxAbs);
    int checked = 0;
    for (Observation row : rows) {
      if (checked++ % 256 == 0 && !proceed.getAsBoolean()) {
        throw new CancellationException("Computing modal elasticities canceled");
      }
      calculator.add(diagnosticRow(row), row.monetaryCosts, row.total());
    }
    return calculator.result;
  }

  private IllegalArgumentException fittingFailure(String scope, RuntimeException failure) {
    return new IllegalArgumentException(method + " " + scope + ": " + failure.getMessage()
        + "\nNo estimated coefficients have been saved.", failure);
  }

  private static final class GroupFit {
    final int group;
    final LogCostChoiceEstimate estimate;
    final String report;
    final int pivots;
    final String behavioralHtml;
    final String pivotHtml;
    final ModalElasticities.Result elasticities;
    final boolean nonNegativeCoefficients;
    final boolean nonPositiveTimeValues;

    GroupFit(int group, LogCostChoiceEstimate estimate, String report, int pivots,
        String behavioralHtml, String pivotHtml, ModalElasticities.Result elasticities,
        boolean nonNegativeCoefficients,
        boolean nonPositiveTimeValues) {
      this.group = group;
      this.estimate = estimate;
      this.report = report;
      this.pivots = pivots;
      this.behavioralHtml = behavioralHtml;
      this.pivotHtml = pivotHtml;
      this.elasticities = elasticities;
      this.nonNegativeCoefficients = nonNegativeCoefficients;
      this.nonPositiveTimeValues = nonPositiveTimeValues;
    }
  }

  /** Appends one scope's coverage line using the original-demand denominators. */
  private void appendCoverage(StringBuilder report, String scope, RouteStatistics statistics) {
    report
        .append(method)
        .append(" calibration coverage [")
        .append(scope)
        .append("]: ")
        .append(statistics.describe())
        .append('\n');
  }

  /** Resolves rates once for all transform trials and adds time to cost for composite models. */
  private void applyExogenousVot(Properties rates) {
    final boolean separate = usesSeparateVotTransforms();
    int checked = 0;
    for (Observation row : observations.values()) {
      if (checked++ % 256 == 0) {
        checkCancelled("Applying exogenous VOT");
      }
      if (separate || computeElasticities) {
        row.fixedRates = new double[modes.length];
      }
      if (!separate && computeElasticities) {
        row.monetaryCosts = row.costs.clone();
      }
      for (int column = 0; column < modes.length; column++) {
        if (Double.isFinite(row.costs[column])) {
          double rate = transitTime.rateFromHourly(CostParser.baseValueOfTime(
              rates, modes[column], row.means[column], row.group, row.odClass));
          if (row.fixedRates != null) {
            row.fixedRates[column] = rate;
          }
          if (separate) {
            double duration = row.times[column];
            if (!Double.isFinite(duration) || duration < 0
                || (timeTransform != ModalTransform.NONE && duration == 0)) {
              throw new IllegalArgumentException(
                  "Invalid duration for exogenous VOT at OD " + row.origin + " -> "
                      + row.destination + ", mode " + modes[column] + ", group " + row.group);
            }
          } else {
            row.costs[column] = GeneralizedCostEstimate.cost(
                row.costs[column], row.times[column], rate);
          }
        }
      }
    }
  }

  /** Geometric means of the positive values among available alternatives in this fit. */
  private static double referenceValue(List<Observation> rows, boolean useTimes,
      BooleanSupplier proceed) {
    double sum = 0;
    long count = 0;
    int checked = 0;
    for (Observation row : rows) {
      if (checked++ % 256 == 0 && !proceed.getAsBoolean()) {
        throw new CancellationException("Modal estimation canceled");
      }
      double[] values = useTimes ? row.times : row.costs;
      for (int mode = 0; mode < values.length; mode++) {
        if (Double.isFinite(row.costs[mode]) && values[mode] > 0) {
          sum += Math.log(values[mode]);
          count++;
        }
      }
    }
    return count == 0 ? 1 : Math.exp(sum / count);
  }

  /** Fits the retained rows using the same mode order as the observed matrices. */
  private Map<Integer, LogCostChoiceEstimate> estimateRows(
      List<Observation> rows, boolean joint, BooleanSupplier proceed) {
    double[][] costs = rows.stream().map(row -> row.costs).toArray(double[][]::new);
    double[][] times = usesTransitTime() && !exogenousVot
        ? rows.stream().map(row -> row.times).toArray(double[][]::new) : null;
    double[][] quantities = rows.stream().map(row -> row.quantities).toArray(double[][]::new);
    int[] groups = joint ? rows.stream().mapToInt(row -> row.group).toArray() : null;
    int reference = Arrays.binarySearch(modes, settings.getReferenceMode());
    boolean proportional = "Proportional".equals(method);
    boolean probit = "MNP".equals(method);
    final boolean separateVot = usesSeparateVotTransforms();
    ModalTransform activeCostTransform = generalizedCost ? generalizedCostTransform : costTransform;
    boolean logCost = activeCostTransform == ModalTransform.LOG;
    boolean logTime = timeTransform == ModalTransform.LOG;
    if (generalizedCost && !exogenousVot) {
      return GeneralizedCostEstimate.estimateGroups(
          costs, times, quantities, groups, reference, proceed, probit, conditionalTime,
          generalizedCostTransform, boxCoxLimit, true);
    }
    final double costReference = separateVot ? referenceValue(rows, false, proceed) : 1;
    final double timeReference = separateVot ? referenceValue(rows, true, proceed) : 1;
    final boolean positiveTimeRates = separateVot && rows.stream()
        .anyMatch(row -> Arrays.stream(row.fixedRates).anyMatch(rate -> rate > 0));
    final boolean profileTime =
        timeTransform == ModalTransform.BOX_COX && (times != null || positiveTimeRates);
    return BoxCoxProfile.estimate(
        activeCostTransform == ModalTransform.BOX_COX, profileTime,
        boxCoxLimit,
        (costLambda, timeLambda, start) -> {
          Double fixedTimeLambda = separateVot && timeTransform == ModalTransform.BOX_COX
              && !profileTime ? Double.valueOf(0) : timeLambda;
          ExogenousVot.Separate specification = separateVot
              ? new ExogenousVot.Separate(costReference, timeReference, logCost, costLambda,
                  timeTransform, fixedTimeLambda) : null;
          Map<Integer, LogCostChoiceEstimate> fits = LogCostChoiceEstimator.estimateGroups(
              costs, times, quantities, groups, reference, proceed, probit, proportional,
              generalizedCost || proportional || conditional, logCost, logTime, conditionalTime,
              costLambda, separateVot ? null : timeLambda, !proportional || joint, start,
              specification == null ? null : (row, mode) -> specification.feature(
                  costs[row][mode], rows.get(row).times[mode], rows.get(row).fixedRates[mode]));
          if (proportional) {
            fits.replaceAll((group, fit) -> new ProportionalEstimator.Result(fit));
          } else if (specification != null) {
            fits.replaceAll((group, fit) ->
                new ExogenousVot.SeparateEstimate(fit, specification, positiveTimeRates));
          }
          return fits;
        },
        LogCostChoiceEstimator::likelihoodPerQuantity);
  }

  /** Stages the assignment keys and diagnostics for one commodity group. */
  private void stageGroupParameters(int group, LogCostChoiceEstimate result, Properties fitted,
      StringBuilder report) throws IOException {
    boolean proportional = "Proportional".equals(method);
    boolean probit = "MNP".equals(method);
    final String referenceKey = proportional ? Proportional.REFERENCE_PREFIX
        : probit ? "probit.reference." : "mnl.reference.";
    Properties groupCoefficients = new Properties();
    groupCoefficients.load(new java.io.StringReader(result.toCostFileEntries(modes, group)));
    if (exogenousVot) {
      String prefix = ModalParameterTable.modelPrefix(method);
      groupCoefficients.setProperty(prefix + ExogenousVot.ENABLED + group, "true");
      if (result instanceof ExogenousVot.SeparateEstimate separate) {
        separate.specification.store(groupCoefficients, prefix, group);
      }
    }
    if (usesTransitTime() && transitTime != ModalTransitTime.COMPLETE_SECONDS) {
      groupCoefficients.setProperty(
          ModalParameterTable.modelPrefix(method) + ModalTransitTime.DEFINITION + group,
          transitTime.name());
    }
    groupCoefficients.setProperty(
        referenceKey + group, Integer.toString(settings.getReferenceMode()));
    fitted.putAll(groupCoefficients);
    report
        .append("# Group ")
        .append(group)
        .append(": OD rows=")
        .append(result.getObservations())
        .append(", quantity=")
        .append(result.getTotalQuantity())
        .append(", iterations=")
        .append(result.getIterations())
        .append('\n');
    report
        .append("# Log-likelihood=")
        .append(result.getLogLikelihood())
        .append(
            "Proportional".equals(method)
                ? ", unadjusted proportional log-likelihood="
                : ", zero-parameter log-likelihood=")
        .append(result.getNullLogLikelihood())
        .append('\n');
    if (result instanceof ProportionalEstimator.Result) {
      ProportionalEstimator.Result proportionalResult = (ProportionalEstimator.Result) result;
      report
          .append("# Cost factors (modes ")
          .append(Arrays.toString(modes))
          .append("): ")
          .append(Arrays.toString(proportionalResult.getCostFactors()))
          .append('\n');
      report
          .append("# Cost-factor SEs (delta method): ")
          .append(Arrays.toString(proportionalResult.getCostFactorStandardErrors()))
          .append('\n');
      return;
    }
    report
        .append("# Intercept SEs (modes ")
        .append(Arrays.toString(modes))
        .append("): ")
        .append(Arrays.toString(result.getInterceptStandardErrors()))
        .append('\n');
    String costLabel = result instanceof GeneralizedCostEstimate fit ? fit.coefficientLabel()
        : exogenousVot && !usesSeparateVotTransforms() ? "Generalized cost"
        : result.getCostLambda() != null ? "Box–Cox cost"
        : result.isLogCost() ? "Log-cost" : "Cost";
    if (result instanceof GeneralizedCostEstimate) {
      GeneralizedCostEstimate fit = (GeneralizedCostEstimate) result;
      report.append("# Value of time (").append(transitTime.timeValueUnits());
      if (!fit.isTimeValueShared()) {
        report.append(", modes ").append(Arrays.toString(modes));
      }
      report.append("): ").append(Arrays.toString(fit.getTimeValues())).append('\n');
    }
    if (result.hasTransitTime()) {
      report.append("# Transit-time coefficients");
      if (!result.isConditionalTime()) {
        report.append(" (modes ").append(Arrays.toString(modes)).append(')');
      }
      report.append(": ").append(Arrays.toString(result.getTimeCoefficients()))
          .append(", SEs: ").append(Arrays.toString(result.getTimeStandardErrors())).append('\n');
    }
    if (result.isConditional()) {
      report.append("# ").append(costLabel).append(" SE=")
          .append(result.getCostStandardError()).append('\n');
    } else {
      report
          .append("# ").append(costLabel).append(" coef. (modes ")
          .append(Arrays.toString(modes))
          .append("): ")
          .append(Arrays.toString(result.getCostCoefficients()))
          .append('\n');
      report
          .append("# ").append(costLabel).append(" SEs: ")
          .append(Arrays.toString(result.getCostStandardErrors()))
          .append('\n');
    }
    appendBoundReport(report, "Cost", result.getCostCoefficients(), result.isConditional());
    appendBoundReport(report, "Transit-time", result.getTimeCoefficients(),
        result.isConditionalTime());
  }

  private void appendBoundReport(
      StringBuilder report, String variable, double[] coefficients, boolean shared) {
    List<Integer> atBound = new ArrayList<>();
    for (int mode = 0; mode < coefficients.length; mode++) {
      if (coefficients[mode] >= 0) {
        atBound.add(modes[mode]);
      }
    }
    if (!atBound.isEmpty()) {
      report.append("# ").append(variable).append(" coefficient at zero upper bound");
      if (!shared) {
        report.append(" for modes ").append(atBound);
      }
      report.append("; curvature SEs at the boundary need caution.\n");
    }
  }

  static java.nio.file.Path reportPath(java.nio.file.Path outputCostFile) {
    java.nio.file.Path costFile = outputCostFile.toAbsolutePath();
    String name = costFile.getFileName().toString();
    String stem =
        name.endsWith(".costs") ? name.substring(0, name.length() - ".costs".length()) : name;
    return costFile.resolveSibling(stem + "_params.html");
  }

  private static void writeReport(java.nio.file.Path destination, byte[] contents)
      throws IOException {
    java.nio.file.Path directory = destination.getParent();
    java.nio.file.Path temporary = Files.createTempFile(directory, ".nodus-params-", ".tmp");
    try {
      Files.write(temporary, contents);
      copyPosixPermissions(destination, temporary);
      Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
      if (!sameFileContents(destination, contents)) {
        throw new java.io.IOException("Estimation report was not saved: " + destination);
      }
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  private List<String> estimationSettings(boolean exact, LogitCostFile.Target target) {
    List<String> description = new ArrayList<>();
    final boolean proportional = "Proportional".equals(method);
    String modelName = "MNL".equals(method) ? "Multinomial logit (MNL)"
        : "MNP".equals(method) ? "Multinomial probit (MNP)" : "Proportional";
    description.add("Modal-choice method: " + modelName);
    description.add("Commodity-group estimation: " + commodityEstimation());
    description.add("Source cost functions: " + target.source.getFileName());
    description.add("Routing: " + (exact ? "Exact multi-flow" : "Fast multi-flow"));
    description.add("Routing costs: Base definitions, one search per mode/means, no cost markup");
    description.add("Maximum detour ratio: "
        + (parameters.getMaxDetour() == 0 ? "0 (unlimited)" : parameters.getMaxDetour()));
    description.add("Worker threads: " + parameters.getThreads());
    description.add("Reference mode: " + settings.getReferenceMode());
    for (int mode : modes) {
      description.add("Observed OD table, mode " + mode + ": " + settings.getTables().get(mode));
    }
    description.add("Merged OD table: " + (mergedTable.isEmpty() ? "None" : mergedTable));
    if (generalizedCost) {
      description.add("Generalized cost: Monetary cost + value of time * route duration");
      description.add("Generalized-cost transformation: "
          + transformDescription(generalizedCostTransform));
      description.add("Generalized-cost coefficient: Shared across modes, upper bound 0");
      description.add("Transit-time definition: " + transitTime.scope());
      description.add("Transit-time unit: " + transitTime.units());
      description.add(generalizedVotDescription());
    } else {
      description.add("Cost coefficients: " + (proportional ? "Modal cost factors"
          : conditional ? "Conditional (shared across modes)" : "Mode-specific"));
      description.add("Cost transformation: " + transformDescription(costTransform));
      description.add("Include transit time: "
          + (usesTransitTime() ? "Yes (" + transitTime.units() + ")" : "No"));
      if (withTime && !exogenousVot) {
        description.add("Transit-time definition: " + transitTime.scope());
        description.add("Transit-time coefficients: "
            + (conditionalTime ? "Conditional (shared across modes)" : "Mode-specific"));
        description.add("Transit-time transformation: " + transformDescription(timeTransform));
      }
      if (exogenousVot) {
        description.add("Transit-time definition: " + transitTime.scope());
        description.add("Transit-time unit: " + transitTime.units());
        description.add(generalizedVotDescription());
        description.add(exogenousVotFeatureDescription());
      }
      if (!proportional) {
        description.add(withTime && !exogenousVot
            ? "Upper bound on cost and transit-time coefficients: 0"
            : "Upper bound on cost coefficients: 0");
      }
    }
    description.add("Estimate pivots: " + (estimatePivots ? "Yes" : "No"));
    if (estimatePivots) {
      description.add("Maximum absolute pivot: " + pivotMaxAbs);
    }
    if (computeElasticities) {
      description.add("Compute elasticities: Yes");
    }
    return description;
  }

  private String transformDescription(ModalTransform transform) {
    switch (transform) {
      case LOG:
        return "Natural log (ln)";
      case BOX_COX:
        return "Box-Cox (lambda shared across modes "
            + (jointCommodityGroups ? "and commodity groups" : "within each commodity group")
            + ", range -"
            + boxCoxLimit + " to +" + boxCoxLimit + ")";
      default:
        return "None";
    }
  }

  private String commodityEstimation() {
    if (!jointCommodityGroups) {
      return "Separate by group";
    }
    return "Joint across groups ("
        + ("Proportional".equals(method) ? "shared modal cost factors"
            : "shared sensitivities, group-specific modal constants") + ")";
  }

  /** Coordinates the database commit with recoverable report and cost-file replacements. */
  static Properties saveTableOutputs(
      Connection parameterConnection,
      String table,
      Properties values,
      LogitCostFile.Target target,
      java.nio.file.Path reportFile,
      StringBuilder report,
      BooleanSupplier proceed)
      throws Exception {
    return saveTableOutputs(
        parameterConnection, table, values, target, reportFile, report, proceed, () -> {});
  }

  static Properties saveTableOutputs(
      Connection parameterConnection,
      String table,
      Properties values,
      LogitCostFile.Target target,
      java.nio.file.Path reportFile,
      StringBuilder report,
      BooleanSupplier proceed,
      ModalParameterTable.SaveAction saveMergedMatrix)
      throws Exception {
    return saveTableOutputs(parameterConnection, table, values, target, reportFile, report,
        proceed, saveMergedMatrix, "", "", List.of());
  }

  static Properties saveTableOutputs(
      Connection parameterConnection, String table, Properties values, LogitCostFile.Target target,
      java.nio.file.Path reportFile, StringBuilder report, BooleanSupplier proceed,
      ModalParameterTable.SaveAction saveMergedMatrix, String htmlGroups, String elasticityTables,
      List<String> settings)
      throws Exception {
    target.checkUnchanged();
    ReportFiles reports = new ReportFiles(reportFile, elasticityTables);
    LogitCostFile.SavedParameterLink[] saved = {null};
    long saveStarted = System.nanoTime();
    ModalParameterTable.save(
        parameterConnection,
        table,
        values,
        proceed,
        () -> {
          saveMergedMatrix.run();
          target.checkUnchanged();
          report
              .append("# Saved ")
              .append(values.size())
              .append(" parameter rows in ")
              .append(String.format(Locale.ROOT, "%.3f", (System.nanoTime() - saveStarted) / 1e9))
              .append(" seconds.\n");
          reports.install(htmlGroups, report.toString());
          saved[0] = LogitCostFile.saveParameterTable(target, table, settings);
        },
        () -> {
          IOException recoveryFailure = null;
          try {
            if (saved[0] != null
                && saved[0].replacement != null
                && sameFileContents(target.file, saved[0].replacement)) {
              restoreFile(target.file, target.previous);
            }
          } catch (IOException failure) {
            recoveryFailure = failure;
          }
          try {
            reports.restore();
          } catch (IOException failure) {
            if (recoveryFailure == null) {
              recoveryFailure = failure;
            } else {
              recoveryFailure.addSuppressed(failure);
            }
          }
          if (recoveryFailure != null) {
            throw recoveryFailure;
          }
        });
    return saved[0].properties;
  }

  /** Publishes the linked HTML files together and supports recovery on a failed model save. */
  private static final class ReportFiles {
    private final java.nio.file.Path parameterFile;
    private final byte[] previousParameters;
    private final java.nio.file.Path elasticityFile;
    private final byte[] previousElasticities;
    private final byte[] newElasticities;
    private final boolean removeCompanion;
    private byte[] installedParameters;
    private boolean touchedCompanion;

    ReportFiles(java.nio.file.Path parameterFile, String tables) throws IOException {
      this.parameterFile = parameterFile;
      previousParameters = Files.exists(parameterFile) ? Files.readAllBytes(parameterFile) : null;
      String name = parameterFile.getFileName().toString();
      String suffix = "_params.html";
      String stem =
          name.endsWith(suffix) ? name.substring(0, name.length() - suffix.length()) : name;
      elasticityFile = parameterFile.resolveSibling(stem + "_elasticities.html");
      newElasticities = tables.isEmpty() ? null
          : ModalEstimationReport.elasticityDocument(tables, parameterFile)
              .getBytes(StandardCharsets.UTF_8);
      // Retire only a generated pair whose parameters are being replaced.
      boolean previouslyLinked = previousParameters != null
          && new String(previousParameters, StandardCharsets.UTF_8)
              .contains(ModalEstimationReport.elasticityLink(elasticityFile));
      boolean readCompanion = newElasticities != null ? Files.exists(elasticityFile)
          : previouslyLinked && Files.isRegularFile(elasticityFile);
      previousElasticities = readCompanion ? Files.readAllBytes(elasticityFile) : null;
      removeCompanion = newElasticities == null && previousElasticities != null
          && new String(previousElasticities, StandardCharsets.UTF_8)
              .contains(ModalEstimationReport.parameterLink(parameterFile));
    }

    void install(String groups, String diagnostics) throws IOException {
      try {
        if (newElasticities != null) {
          checkUnchanged(elasticityFile, previousElasticities);
          touchedCompanion = true;
          writeReport(elasticityFile, newElasticities);
          groups = ModalEstimationReport.elasticityLink(elasticityFile) + groups;
        }
        checkUnchanged(parameterFile, previousParameters);
        installedParameters = ModalEstimationReport.document(groups, diagnostics)
            .getBytes(StandardCharsets.UTF_8);
        writeReport(parameterFile, installedParameters);
        if (removeCompanion) {
          checkUnchanged(elasticityFile, previousElasticities);
          touchedCompanion = true;
          Files.delete(elasticityFile);
        }
      } catch (IOException failure) {
        try {
          restore();
        } catch (IOException recovery) {
          failure.addSuppressed(recovery);
        }
        throw failure;
      }
    }

    private static void checkUnchanged(java.nio.file.Path file, byte[] previous)
        throws IOException {
      if (!sameFileContents(file, previous)) {
        throw new IOException("HTML estimation report changed during saving: " + file);
      }
    }

    void restore() throws IOException {
      try {
        if (installedParameters != null && sameFileContents(parameterFile, installedParameters)) {
          restoreFile(parameterFile, previousParameters);
          installedParameters = null;
        }
      } catch (IOException failure) {
        try {
          restoreCompanion();
        } catch (IOException recovery) {
          failure.addSuppressed(recovery);
        }
        throw failure;
      }
      restoreCompanion();
    }

    private void restoreCompanion() throws IOException {
      if (touchedCompanion && sameFileContents(elasticityFile, newElasticities)) {
        restoreFile(elasticityFile, previousElasticities);
        touchedCompanion = false;
      }
    }
  }

  private static boolean sameFileContents(java.nio.file.Path file, byte[] expected)
      throws IOException {
    return expected == null
        ? Files.notExists(file)
        : Files.isRegularFile(file) && Arrays.equals(expected, Files.readAllBytes(file));
  }

  private static void restoreFile(java.nio.file.Path file, byte[] previous) throws IOException {
    if (previous == null) {
      Files.deleteIfExists(file);
      return;
    }
    java.nio.file.Path temporary =
        Files.createTempFile(file.getParent(), ".nodus-restore-", ".tmp");
    try {
      Files.write(temporary, previous);
      copyPosixPermissions(file, temporary);
      Files.move(
          temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  private static void copyPosixPermissions(java.nio.file.Path source, java.nio.file.Path target)
      throws IOException {
    if (!Files.isRegularFile(source)) {
      return;
    }
    try {
      Files.setPosixFilePermissions(target, Files.getPosixFilePermissions(source));
    } catch (UnsupportedOperationException ignored) {
      // Windows and other filesystems without POSIX permissions use their defaults.
    }
  }

  /**
   * Builds isolated cost-routing controls from the calibration inputs.
   *
   * <p>Scenario -1 means base definitions. The scratch demand table replaces only this private
   * routing pass's OD selection; assignment SQL filters, alternative-route iterations and markup
   * are not copied. The chosen detour and worker count still apply.
   */
  private AssignmentParameters preliminaryParameters(Properties sourceCosts) {
    AssignmentParameters copy = new AssignmentParameters(parameters.getNodusProject());
    // Route costs always come from the selected source snapshot.
    copy.setCostFunctions(sourceCosts);
    // -1 selects base definitions and generic node rules, independent of assignment scenarios.
    copy.setScenario(-1);
    copy.setODMatrix(temporaryTable);
    // Observed tables define the calibration population. Assignment-only filters do not apply.
    copy.setWhereStmt("");
    copy.setThreads(parameters.getThreads());
    copy.setNbIterations(1);
    copy.setCostMarkup(0);
    copy.setMaxDetourRatio(parameters.getMaxDetour());
    copy.setKeepOnlyCheapestIntermodalPath(parameters.isKeepOnlyCheapestIntermodalPath());
    copy.setModalSplitMethodName(method);
    return copy;
  }

  /**
   * Adds one mode's observed table into the shared union of OD/group/class records.
   *
   * <p>Field names are matched case-insensitively and quoted as database identifiers. Group,
   * origin, destination and quantity are required; an absent class column supplies zero. Missing
   * rows and SQL NULL quantities are zero, duplicate rows are summed, and identifiers must be exact
   * integers. Negative/nonfinite quantities, invalid group/class ranges and aggregate overflow are
   * rejected.
   */
  private void readTable(String name, int column) throws Exception {
    checkCancelled("Reading observed OD matrix " + name);
    String table = JDBCUtils.getQuotedTableIdentifier(connection, name);
    Map<String, String> fields = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    try (Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery("SELECT * FROM " + table + " WHERE 1=0")) {
      for (int field = 1; field <= result.getMetaData().getColumnCount(); field++) {
        String actual = result.getMetaData().getColumnName(field);
        fields.put(actual, JDBCUtils.quoteIdentifier(connection, actual));
      }
    }
    String[] names = {
      NodusC.DBF_GROUP, NodusC.DBF_ORIGIN, NodusC.DBF_DESTINATION, NodusC.DBF_QUANTITY
    };
    List<String> columns = new ArrayList<>();
    for (String required : names) {
      if (!fields.containsKey(required)) {
        throw new IllegalArgumentException(
            "Observed table " + name + " has no " + required + " column");
      }
      columns.add(fields.get(required));
    }
    columns.add(fields.getOrDefault(NodusC.DBF_CLASS, "0"));
    try (Statement statement = connection.createStatement();
        ResultSet rows =
            statement.executeQuery("SELECT " + String.join(",", columns) + " FROM " + table)) {
      int count = 0;
      while (rows.next()) {
        if (++count % 256 == 0) {
          checkCancelled("Reading observed OD matrix " + name);
        }
        int group = integer(rows, 1);
        int origin = integer(rows, 2);
        int destination = integer(rows, 3);
        double quantity = rows.getDouble(4); // SQL NULL quantities are zero, as in the demo.
        int odClass = integer(rows, 5);
        if (group < 0
            || group >= NodusC.MAXGROUPS
            || odClass < 0
            || odClass >= NodusC.MAXMM
            || !Double.isFinite(quantity)
            || quantity < 0) {
          throw new IllegalArgumentException("Invalid observation in " + name + ", row " + count);
        }
        String key = key(group, origin, destination, odClass);
        Observation row =
            observations.computeIfAbsent(
                key,
                value -> new Observation(
                    group, origin, destination, odClass, modes.length, usesTransitTime(),
                    exogenousVot));
        row.quantities[column] += quantity;
        if (!Double.isFinite(row.total())) {
          throw new IllegalArgumentException("Observed quantities overflow in " + name);
        }
      }
    }
  }

  /** Reads an exact integer identifier, rejecting SQL NULL, fractions and out-of-range values. */
  private static int integer(ResultSet rows, int index) throws Exception {
    BigDecimal value = rows.getBigDecimal(index);
    if (value == null) {
      throw new IllegalArgumentException(
          "Missing group, node identifier or OD class in observed data");
    }
    return value.intValueExact();
  }

  /**
   * Creates a uniquely named scratch OD table containing total observed demand per record.
   *
   * <p>This is an ordinary database table for portability, explicitly dropped by {@link #close()}.
   * It is not a scenario result table; its temporary role depends on the caller closing the
   * workflow.
   */
  private void createDemandTable() throws Exception {
    scratchConnection =
        ModalParameterTable.openIndependentConnection(parameters.getNodusProject(), connection);
    Connection writer = scratchConnection;
    temporaryTable = "nodus_mnl_" + UUID.randomUUID().toString().replace("-", "");
    String odClass = JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_CLASS);
    try (Statement statement = writer.createStatement()) {
      statement.executeUpdate(
          "CREATE TABLE "
              + temporaryTable
              + " (grp INTEGER, org INTEGER, dst INTEGER, qty DOUBLE PRECISION, "
              + odClass
              + " INTEGER)");
    }
    writer.setAutoCommit(false);
    try (PreparedStatement insert =
        writer.prepareStatement("INSERT INTO " + temporaryTable + " VALUES (?,?,?,?,?)")) {
      int batch = 0;
      for (Observation row : observations.values()) {
        insert.setInt(1, row.group);
        insert.setInt(2, row.origin);
        insert.setInt(3, row.destination);
        insert.setDouble(4, row.total());
        insert.setInt(5, row.odClass);
        insert.addBatch();
        if (++batch % 1000 == 0) {
          checkCancelled("Preparing calibration demand");
          insert.executeBatch();
        }
      }
      insert.executeBatch();
      writer.commit();
    } catch (Exception failure) {
      try {
        writer.rollback();
      } catch (Exception rollbackFailure) {
        failure.addSuppressed(rollbackFailure);
      }
      throw failure;
    } finally {
      writer.setAutoCommit(true);
    }
  }

  /**
   * Updates progress and converts confirmed cancellation or interruption into
   * CancellationException.
   */
  private void checkCancelled(String message) {
    if (Thread.currentThread().isInterrupted()
        || !parameters.getNodusProject().getNodusMapPanel().updateProgress(message)) {
      throw new CancellationException(method + " calibration canceled");
    }
  }

  /** Builds an unambiguous lookup key from the integer group, endpoints and OD class. */
  private static String key(int group, int origin, int destination, int odClass) {
    return group + ":" + origin + ":" + destination + ":" + odClass;
  }

  /**
   * Drops the owned scratch demand table, retaining the borrowed project connection.
   *
   * @throws Exception if database cleanup fails
   */
  @Override
  public void close() throws Exception {
    try {
      if (scratchConnection != null && temporaryTable != null) {
        try (Statement statement = scratchConnection.createStatement()) {
          statement.executeUpdate("DROP TABLE IF EXISTS " + temporaryTable);
        }
      }
    } finally {
      if (scratchConnection != null) {
        scratchConnection.close();
        scratchConnection = null;
      }
    }
  }

  /**
   * Coverage counters for all observations, one group, one mode, or a group/mode intersection.
   *
   * <p>A positive-demand record is counted once in its scope even when several modes have no route.
   * Excluded quantity covers the entire scoped demand of removed records; unroutable quantity
   * covers only the missing-route portion. Their difference measures feasible demand removed solely
   * to preserve complete observed modal shares.
   */
  private static final class RouteStatistics {
    private int records;
    private int excludedRecords;
    private int unroutableRecords;
    private double observedQuantity;
    private double excludedQuantity;
    private double unroutableQuantity;

    private void add(double quantity, double missingQuantity, boolean excluded) {
      if (quantity == 0) {
        return;
      }
      records++;
      observedQuantity += quantity;
      if (excluded) {
        excludedRecords++;
        excludedQuantity += quantity;
      }
      if (missingQuantity > 0) {
        unroutableRecords++;
        unroutableQuantity += missingQuantity;
      }
    }

    private String describe() {
      return "skipped records="
          + excludedRecords
          + "/"
          + records
          + " ("
          + percentage(excludedRecords, records)
          + "); missing-route records="
          + unroutableRecords
          + "; observed quantity="
          + observedQuantity
          + "; excluded quantity="
          + excludedQuantity
          + " ("
          + percentage(excludedQuantity, observedQuantity)
          + ")"
          + "; unroutable quantity="
          + unroutableQuantity
          + " ("
          + percentage(unroutableQuantity, observedQuantity)
          + ")"
          + "; other excluded quantity="
          + Math.max(0, excludedQuantity - unroutableQuantity);
    }

    private static String percentage(double part, double total) {
      return total == 0 ? "n/a" : String.format(Locale.ROOT, "%.3f%%", 100 * (part / total));
    }
  }

  /**
   * Merged observed quantities and discovered costs for one group/origin/destination/class key.
   *
   * <p>Arrays follow the enclosing workflow's ascending mode IDs. A NaN cost means no route was
   * collected; quantities remain in their original units. Costs are written only by the routing job
   * that owns this OD record, and read for fitting after all routing workers have joined.
   */
  private String generalizedVotDescription() {
    if (exogenousVot) {
      return "Value of time: Fixed from the source cost functions (monetary units per tonne-hour)";
    }
    return "Value of time: Estimated "
        + (jointCommodityGroups ? "jointly across commodity groups, " : "per commodity group, ")
        + (conditionalTime ? "shared across modes" : "mode-specific") + ", lower bound 0";
  }

  private String exogenousVotFeatureDescription() {
    return usesSeparateVotTransforms()
        ? "VOT anchored at the sample reference cost and duration. Transit-time transformation is "
            + transformDescription(timeTransform)
        : "Fixed monetary time charge added before the cost transformation";
  }

  private static final class Observation {
    private final int group;
    private final int origin;
    private final int destination;
    private final int odClass;
    private final double[] quantities;
    private final double[] costs;
    private final double[] times;
    private final int[] means;
    private double[] fixedRates;
    private double[] monetaryCosts;

    private Observation(
        int group, int origin, int destination, int odClass, int alternatives, boolean withTime,
        boolean exogenousVot) {
      this.group = group;
      this.origin = origin;
      this.destination = destination;
      this.odClass = odClass;
      quantities = new double[alternatives];
      costs = new double[alternatives];
      times = withTime ? new double[alternatives] : null;
      means = exogenousVot ? new int[alternatives] : null;
      Arrays.fill(costs, Double.NaN);
    }

    private double total() {
      return Arrays.stream(quantities).sum();
    }
  }

  /**
   * Routing adapter that records feasible modal costs before any calibrated split is applied.
   *
   * <p>Worker clones share the stable observation map; routing jobs own distinct OD records. Every
   * discovered mode must be mapped to an observed table, even if its observed quantity is zero.
   * Valid routes receive uniform modal and within-mode shares solely to keep discovery independent
   * of previous coefficients. These shares are not saved as assignment results.
   */
  private final class Collector extends ModalSplitMethod {
    private Collector() {
      super(parameters.getNodusProject());
    }

    @Override
    public String getName() {
      return method + " calibration";
    }

    @Override
    public String getPrettyName() {
      return getName();
    }

    @Override
    public boolean split(ODCell demand, List<PathsForMode> paths) {
      Observation row =
          observations.get(
              key(
                  demand.getGroup(),
                  demand.getOriginNodeId(),
                  demand.getDestinationNodeId(),
                  demand.getODClass()));
      if (row == null) {
        throw new IllegalStateException("Cannot match routed OD to its calibration observation");
      }
      for (PathsForMode alternative : paths) {
        int column = Arrays.binarySearch(modes, alternative.loadingMode);
        if (column < 0) {
          throw new IllegalArgumentException(
              "Select an observed OD table for available mode " + alternative.loadingMode);
        }
        double cost = alternative.cheapestPathWeights.getCost();
        if (!Double.isFinite(cost) || cost <= 0) {
          throw new IllegalArgumentException(
              method
                  + " calibration requires positive finite costs, group "
                  + row.group
                  + ", OD "
                  + row.origin
                  + " -> "
                  + row.destination);
        }
        row.costs[column] = cost;
        if (row.times != null) {
          row.times[column] = transitTime.duration(alternative.cheapestPathWeights);
        }
        if (row.means != null) {
          row.means[column] = alternative.cheapestPathMeans;
        }
        alternative.marketShare = 1.0 / paths.size();
        for (Path path : alternative.pathList) {
          if (path.intermodal) {
            throw new IllegalArgumentException(
                method + " calibration currently requires unimodal routes");
          }
          path.marketShare = alternative.marketShare / alternative.pathList.size();
        }
      }
      return true;
    }
  }
}
