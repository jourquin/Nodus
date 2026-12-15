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

package edu.uclouvain.core.nodus.compute.modalsplit;

import com.bbn.openmap.Environment;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.assign.AssignmentParameters;
import edu.uclouvain.core.nodus.compute.assign.workers.PathWeights;
import edu.uclouvain.core.nodus.compute.costs.CostParser;
import edu.uclouvain.core.nodus.compute.od.ODCell;
import java.lang.reflect.InvocationTargetException;
import java.text.MessageFormat;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/**
 * Assignment-time logit using modal constants and common or mode-specific cost coefficients.
 *
 * <p>Utilities use the cost and optional transit time of the cheapest admissible route in each
 * mode. Either variable can enter in natural logs. Modal probabilities are the softmax of these
 * utilities. A common utility shift avoids exponential overflow. Unavailable modes are omitted
 * from the denominator, and a single available mode receives all demand. Within a mode, its flow
 * is split in proportion to inverse route cost; this second-stage rule is not estimated from modal
 * OD matrices.
 *
 * <p>When {@code @paramTable} names a database table, coefficients and optional pivots are read
 * from its {@code param_key,param_value} rows. Otherwise legacy cost-file coefficients are read per
 * commodity group from {@code (intercept).mode.group}, {@code log(cost).mode.group} and {@code
 * mnl.reference.group}. Coefficients may differ by mode. Legacy saved coefficients of either sign
 * remain readable; new logit estimates constrain cost slopes to be nonpositive. The reference
 * intercept must be zero. For older R demo files, the smallest mode with a slope is the default
 * reference and its missing intercept defaults to zero. Incomplete or invalid saved coefficients
 * are errors.
 *
 * <p>If this model has no parameters at all for a group, assignment warns once and uses {@code V =
 * -C}: cost factor one and zero modal constants. This preserves the former built-in MNL, including
 * exponential allocation among a mode's routes. Defaults are local to the assignment; they are
 * never written to the cost file. Parameters for other models or groups do not disable this
 * fallback.
 *
 * <p>Assignment calls {@link #initialize} and then {@link #initializeGroup} for each group. Workers
 * clone the modal method and load their own group arrays; split calls mutate only their supplied
 * {@link PathsForMode} and {@link Path} shares/utilities, never physical costs or coefficients. All
 * calibrated alternatives need initialized parameters and positive finite route costs. Calibrated
 * intermodal routes are rejected because the embedded estimation model uses unimodal alternatives.
 * The default model accepts intermodal routes and any finite cost, as no logarithm is needed.
 *
 * <p>{@link MultinomialProbit} reuses this lifecycle and route allocation, overriding probability
 * calculation and coefficient namespaces. These classes apply saved parameters; they never trigger
 * estimation or write cost files during assignment.
 *
 * @see LogCostLogitEstimator
 * @see LogitCalibration
 */
public class MultinomialLogit extends ModalSplitMethod {
  private double[] intercepts;
  private double[] coefficients;
  private boolean conditional;
  private boolean logCost;
  private boolean logTime;
  private ModalTransitTime transitTime;
  private Double costLambda;
  private Double timeLambda;
  private double[] generalizedTimeValues;
  private ExogenousVot exogenousVot;
  private double[] timeCoefficients;
  private boolean calibrated;
  private Properties choiceParameters;
  private boolean usePivots;
  private double pivotMaxAbs;
  // Shallow worker clones share this flag, but initialize starts a new assignment's warning state.
  private AtomicBoolean defaultsWarningShown = new AtomicBoolean();

  /**
   * Associates this modal split with a project.
   *
   * @param project the Nodus project
   */
  public MultinomialLogit(NodusProject project) {
    super(project);
  }

  @Override
  public String getName() {
    return "MNL";
  }

  @Override
  public String getPrettyName() {
    return Environment.getI18n().get(ModalSplitMethod.class, "MNL", "Multinomial logit");
  }

  /**
   * Starts an assignment and resets the warning shared by its worker clones.
   *
   * @param assignmentParameters costs and routing controls for this assignment
   */
  @Override
  public void initialize(AssignmentParameters assignmentParameters) {
    super.initialize(assignmentParameters);
    intercepts = null;
    calibrated = false;
    choiceParameters = ModalParameterTable.load(assignmentParameters, getName());
    usePivots =
        Boolean.parseBoolean(choiceParameters.getProperty(ModalParameterTable.PIVOTS, "false"));
    pivotMaxAbs =
        usePivots
            ? ModalParameterTable.pivotMaxAbs(choiceParameters)
            : ModalParameterTable.DEFAULT_PIVOT_MAX_ABS;
    defaultsWarningShown = new AtomicBoolean();
  }

  /**
   * Loads and validates this group's saved coefficients before its OD records are split.
   *
   * <p>Allocates a fresh intercept array, marking unconfigured modes as NaN. Validates all
   * configured slopes and checks the reference normalization. The probit subclass supplies
   * different property prefixes through the protected namespace hooks.
   *
   * <p>A group without any entries in this model's namespace uses the legacy {@code -C} utility. A
   * reference or intercept entry without slopes is an incomplete calibration, not a default.
   *
   * @param group commodity group whose coefficients must be loaded
   * @throws IllegalArgumentException for incomplete, malformed or inconsistent saved coefficients
   */
  @Override
  public void initializeGroup(int group) {
    super.initializeGroup(group);
    Properties costs = choiceParameters;
    intercepts = null;
    final TreeSet<Integer> modes = new TreeSet<>();
    final String suffix = "." + group;
    String metadata = ModalParameterTable.modelPrefix(getName());
    costLambda = ModalTransform.savedLambda(costs, metadata + "boxCoxCost." + group);
    timeLambda = ModalTransform.savedLambda(costs, metadata + "boxCoxTime." + group);
    String timeValuePrefix = metadata + GeneralizedCostEstimate.TIME_VALUE;
    Double sharedTimeValue = GeneralizedCostEstimate.savedTimeValue(costs, timeValuePrefix + group);
    final TreeSet<Integer> timeValueModes = new TreeSet<>();
    String timeDefinitionKey = metadata + ModalTransitTime.DEFINITION + group;
    transitTime = ModalTransitTime.load(costs, timeDefinitionKey);
    final String logCostPrefix = coefficientPrefix() + "log(cost).";
    final String rawCostPrefix = metadata + "cost.";
    String logTimePrefix = metadata + "logTime.";
    String rawTimePrefix = metadata + "time.";
    boolean sharedLogTime = costs.containsKey(logTimePrefix + group);
    final boolean sharedRawTime = costs.containsKey(rawTimePrefix + group);
    logTime = sharedLogTime;
    TreeSet<Integer> timeModes = new TreeSet<>();
    calibrated = costLambda != null || sharedTimeValue != null
        || costs.containsKey(referenceKey() + group);
    boolean hasRawCost = false;
    logCost = false;
    boolean hasRawTime = sharedRawTime;
    for (String key : costs.stringPropertyNames()) {
      if (!key.endsWith(suffix)) {
        continue;
      }
      if (key.startsWith(coefficientPrefix() + "(intercept).")) {
        calibrated = true;
      }
      boolean raw = key.startsWith(rawCostPrefix);
      if (raw || key.startsWith(logCostPrefix)) {
        calibrated = true;
        hasRawCost |= raw;
        logCost |= !raw;
        modes.add(parameterMode(key, raw ? rawCostPrefix : logCostPrefix, suffix));
      }
      if (key.startsWith(rawTimePrefix) && !key.equals(rawTimePrefix + group)) {
        hasRawTime = true;
        timeModes.add(parameterMode(key, rawTimePrefix, suffix));
      }
      if (key.startsWith(logTimePrefix) && !key.equals(logTimePrefix + group)) {
        logTime = true;
        timeModes.add(parameterMode(key, logTimePrefix, suffix));
      }
      if (key.startsWith(timeValuePrefix) && !key.equals(timeValuePrefix + group)) {
        timeValueModes.add(parameterMode(key, timeValuePrefix, suffix));
      }
    }
    exogenousVot = ExogenousVot.load(costs, getAssignmentParameters().getCostFunctions(),
        getName(), group, logCost, costLambda);
    calibrated |= exogenousVot != null;
    final boolean estimatedVot = sharedTimeValue != null || !timeValueModes.isEmpty();
    final boolean generalized = estimatedVot || exogenousVot != null;
    if (exogenousVot != null && estimatedVot) {
      throw new IllegalArgumentException("Invalid exogenous VOT settings in group " + group);
    }
    if (logCost && (hasRawCost || costLambda != null)) {
      throw new IllegalArgumentException("Conflicting cost parameters for group " + group);
    }
    boolean sharedTime = sharedRawTime || sharedLogTime;
    if ((logTime && (hasRawTime || timeLambda != null)) || (sharedTime && !timeModes.isEmpty())) {
      throw new IllegalArgumentException("Conflicting transit-time parameters for group " + group);
    }
    if (timeLambda != null && !hasRawTime) {
      throw new IllegalArgumentException(
          "Box–Cox transit time requires a time coefficient in group " + group);
    }
    if (costs.containsKey(timeDefinitionKey) && !generalized && !hasRawTime && !logTime) {
      throw new IllegalArgumentException(
          "A transit-time definition requires a time coefficient in group " + group);
    }
    if (generalized
        && (hasRawTime || logTime || timeLambda != null
            || !CostParser.hasDurationFunctions(getAssignmentParameters().getCostFunctions()))) {
      throw new IllegalArgumentException(
          "Invalid generalized-cost specification in group " + group);
    }
    generalizedTimeValues = new double[0];
    if (!timeValueModes.isEmpty()) {
      if (sharedTimeValue != null || !timeValueModes.equals(modes)) {
        throw new IllegalArgumentException(
            "Generalized cost requires either one shared value of time or one"
                + " for each mode in group "
                + group);
      }
      generalizedTimeValues = new double[NodusC.MAXMM];
      for (int mode : modes) {
        generalizedTimeValues[mode] =
            GeneralizedCostEstimate.savedTimeValue(costs, timeValuePrefix + mode + suffix);
      }
    } else if (sharedTimeValue != null) {
      generalizedTimeValues = new double[] {sharedTimeValue};
    }
    timeCoefficients = new double[0];
    if (hasRawTime || logTime) {
      calibrated = true;
      if (!CostParser.hasDurationFunctions(getAssignmentParameters().getCostFunctions())) {
        throw new IllegalArgumentException(
            getName() + " transit-time parameters require transit-time functions in the cost file");
      }
      String timePrefix = logTime ? logTimePrefix : rawTimePrefix;
      if (sharedTime) {
        timeCoefficients = new double[] {parameter(costs, timePrefix + group, null)};
      } else {
        if (!timeModes.equals(modes)) {
          throw new IllegalArgumentException(
              getName() + " requires a transit-time coefficient for each calibrated mode in group "
                  + group);
        }
        timeCoefficients = new double[NodusC.MAXMM];
        for (int mode : modes) {
          timeCoefficients[mode] = parameter(costs, timePrefix + mode + suffix, null);
        }
      }
    }
    if (!calibrated) {
      intercepts = new double[NodusC.MAXMM];
      coefficients = new double[NodusC.MAXMM];
      warnAboutDefaults();
      return;
    }
    if (modes.isEmpty()) {
      throw new IllegalArgumentException(
          "Incomplete "
              + getName()
              + " coefficients for group "
              + group
              + ": cost coefficients are missing. Use Project > Modal choice estimation"
              + " or supply cost coefficients.");
    }
    // Existing R demo files omit the intercept of their first (reference) mode.
    int reference =
        Integer.parseInt(
            costs.getProperty(referenceKey() + group, Integer.toString(modes.first())));
    if (!modes.contains(reference)) {
      throw new IllegalArgumentException(
          getName() + " reference mode has no coefficient for group " + group);
    }
    intercepts = new double[NodusC.MAXMM];
    java.util.Arrays.fill(intercepts, Double.NaN);
    coefficients = new double[NodusC.MAXMM];
    java.util.Arrays.fill(coefficients, Double.NaN);
    String costPrefix = logCost ? logCostPrefix : rawCostPrefix;
    double beta = parameter(costs, costPrefix + modes.first() + suffix, null);
    conditional = true;
    for (int mode : modes) {
      double slope = parameter(costs, costPrefix + mode + suffix, null);
      conditional &= slope == beta;
      coefficients[mode] = slope;
      intercepts[mode] =
          parameter(
              costs,
              coefficientPrefix() + "(intercept)." + mode + suffix,
              mode == reference ? "0" : null);
    }
    if (estimatedVot && !conditional) {
      throw new IllegalArgumentException(
          "Generalized cost requires a common coefficient in group " + group);
    }
    if (intercepts[reference] != 0) {
      throw new IllegalArgumentException(
          getName() + " reference intercept must be zero for group " + group);
    }
  }

  private int parameterMode(String key, String prefix, String suffix) {
    try {
      int end = key.length() - suffix.length();
      if (end > prefix.length()) {
        int mode = Integer.parseInt(key.substring(prefix.length(), end));
        if (mode > 0 && mode < NodusC.MAXMM) {
          return mode;
        }
      }
    } catch (NumberFormatException ignored) {
      // The message below includes the full property name.
    }
    throw new IllegalArgumentException("Invalid " + getName() + " parameter: " + key);
  }

  /** Shows one localized warning per assignment, including when several workers need defaults. */
  private void warnAboutDefaults() {
    NodusProject project = getAssignmentParameters().getNodusProject();
    if (project == null
        || project.getNodusMapPanel() == null
        || !defaultsWarningShown.compareAndSet(false, true)) {
      return;
    }
    String message =
        MessageFormat.format(
            Environment.getI18n()
                .get(
                    MultinomialLogit.class,
                    "DefaultParameters",
                    "Some commodity groups have no {0} modal-choice parameters.\n"
                        + "For these groups, assignment will use a cost factor of 1 and modal"
                        + " constants of 0 (V = -C).\n"
                        + "The cost functions file will not be modified."),
            getPrettyName());
    Runnable warning =
        () ->
            project.getNodusMapPanel().showAssignmentMessage(message, JOptionPane.WARNING_MESSAGE);
    if (SwingUtilities.isEventDispatchThread()) {
      warning.run();
    } else {
      try {
        SwingUtilities.invokeAndWait(warning);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        throw new CancellationException("Assignment cancelled");
      } catch (InvocationTargetException exception) {
        throw new IllegalStateException("Unable to display the modal-choice warning", exception);
      }
    }
  }

  /**
   * Reads a finite coefficient, using a fallback only for explicitly permitted reference defaults.
   */
  private double parameter(Properties costs, String key, String fallback) {
    String value = costs.getProperty(key, fallback);
    try {
      double number = Double.parseDouble(value);
      if (Double.isFinite(number)) {
        return number;
      }
    } catch (NumberFormatException | NullPointerException exception) {
      // Report the offending cost-file entry rather than silently substituting a coefficient.
    }
    throw new IllegalArgumentException("Missing or invalid " + getName() + " parameter: " + key);
  }

  /**
   * Returns the coefficient namespace used in the cost file.
   *
   * @return empty for the R-compatible logit coefficients
   */
  protected String coefficientPrefix() {
    return "";
  }

  /**
   * Returns the reference-mode property prefix.
   *
   * @return model-specific reference key, without the group ID
   */
  protected String referenceKey() {
    return "mnl.reference.";
  }

  /**
   * Computes probabilities on the available set, in its current order.
   *
   * @param utilities finite systematic utilities
   * @return probabilities summing to one
   */
  protected double[] probabilities(double[] utilities) {
    return softmax(utilities);
  }

  static double[] softmax(double[] utilities) {
    double maximum = Double.NEGATIVE_INFINITY;
    for (double utility : utilities) {
      maximum = Math.max(maximum, utility);
    }
    double[] shares = new double[utilities.length];
    double sum = 0;
    for (int i = 0; i < shares.length; i++) {
      shares[i] = Math.exp(utilities[i] - maximum);
      sum += shares[i];
    }
    for (int i = 0; i < shares.length; i++) {
      shares[i] /= sum;
    }
    return shares;
  }

  /**
   * Computes shares for the feasible alternatives of one OD record using the initialized group.
   *
   * @param demand routed OD record; availability and costs are supplied by the alternatives
   * @param modes mutable available alternatives, each containing its admissible routes
   * @return false for an empty choice set, true after assigning normalized modal and route shares
   * @throws IllegalStateException if no group coefficients have been initialized
   * @throws IllegalArgumentException for missing modal coefficients, invalid costs or intermodal
   *     paths
   */
  @Override
  public boolean split(ODCell demand, List<PathsForMode> modes) {
    if (modes.isEmpty()) {
      return false;
    }
    if (intercepts == null) {
      throw new IllegalStateException(
          getName() + " parameters must be initialized before assignment");
    }
    double[] utilities = new double[modes.size()];
    int index = 0;
    PathsForMode first = modes.get(0);
    int odClass = demand == null ? -1 : demand.getODClass();
    double baseCost =
        calibrated && conditional ? modalCostFeature(first, odClass) : 0;
    boolean sharedTime = timeCoefficients.length == 1;
    double baseTime = sharedTime
        ? LogCostChoiceEstimate.timeFeature(
            transitTime.duration(first.cheapestPathWeights), logTime, timeLambda)
        : 0;
    for (PathsForMode mode : modes) {
      int id = mode.loadingMode;
      if (id <= 0 || id >= intercepts.length || !Double.isFinite(intercepts[id])) {
        throw new IllegalArgumentException(
            "No " + getName() + " parameters for mode " + id + ", group " + getCurrentGroup());
      }
      for (Path path : mode.pathList) {
        if (calibrated && path.intermodal) {
          throw new IllegalArgumentException(
              getName() + " currently requires unimodal alternatives");
        }
        if (!Double.isFinite(path.weights.getCost())
            || (calibrated && path.weights.getCost() <= 0)) {
          throw new IllegalArgumentException(
              getName()
                  + (calibrated
                      ? " requires finite, positive route costs"
                      : " requires finite route costs"));
        }
      }
      mode.utility = -mode.cheapestPathWeights.getCost();
      if (calibrated) {
        double feature = mode == first && conditional ? baseCost : modalCostFeature(mode, odClass);
        mode.utility = intercepts[id] + coefficients[id] * (feature - baseCost);
      }
      if (timeCoefficients.length > 0) {
        double time = LogCostChoiceEstimate.timeFeature(
            transitTime.duration(mode.cheapestPathWeights), logTime, timeLambda);
        mode.utility += timeCoefficients[sharedTime ? 0 : id] * (time - baseTime);
      }
      if (calibrated && usePivots && demand != null) {
        mode.utility +=
            ModalParameterTable.pivot(
                choiceParameters,
                id,
                demand.getOriginNodeId(),
                demand.getDestinationNodeId(),
                demand.getGroup(),
                pivotMaxAbs);
      }
      if (!Double.isFinite(mode.utility)) {
        throw new IllegalArgumentException(getName() + " utility exceeds the numeric range");
      }
      utilities[index++] = mode.utility;
    }
    double[] shares = probabilities(utilities);
    index = 0;
    for (PathsForMode mode : modes) {
      mode.marketShare = shares[index++];
      double minimum = mode.cheapestPathWeights.getCost();
      double routeDenominator = 0;
      for (Path path : mode.pathList) {
        routeDenominator += routeWeight(minimum, path.weights.getCost());
      }
      for (Path path : mode.pathList) {
        path.marketShare =
            mode.marketShare * routeWeight(minimum, path.weights.getCost()) / routeDenominator;
      }
    }
    return true;
  }

  private double modalCostFeature(PathsForMode alternative, int odClass) {
    PathWeights weights = alternative.cheapestPathWeights;
    int mode = alternative.loadingMode;
    double cost = weights.getCost();
    if (exogenousVot != null) {
      return exogenousVot.feature(alternative, getCurrentGroup(), odClass, logCost, costLambda);
    }
    if (generalizedTimeValues.length > 0) {
      double timeValue = generalizedTimeValues[generalizedTimeValues.length == 1 ? 0 : mode];
      cost = GeneralizedCostEstimate.cost(cost, transitTime.duration(weights), timeValue);
    }
    return ModalTransform.apply(cost, logCost, costLambda);
  }

  /** Uses the legacy exponential route split for defaults and inverse costs for fitted models. */
  private double routeWeight(double minimum, double cost) {
    return calibrated ? minimum / cost : Math.exp(minimum - cost);
  }
}
