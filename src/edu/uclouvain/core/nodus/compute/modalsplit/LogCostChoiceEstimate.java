/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * Center for Operations Research and Econometrics (CORE)
 * http://www.uclouvain.be
 *
 * This file is part of Nodus.
 * Nodus is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with this program.
 * If not, see http://www.gnu.org/licenses/.
 */

package edu.uclouvain.core.nodus.compute.modalsplit;

/**
 * Immutable reporting snapshot for one successfully fitted commodity group's modal model.
 *
 * <p>Intercepts and their standard errors follow the estimator's input column order, including an
 * explicit zero at the reference column. Cost coefficients are common or mode-specific. For
 * proportional estimation, intercepts are the internal values {@code -ln(k)}, the coefficient is
 * fixed at -1 and its standard error is zero; {@link ProportionalEstimator.Result} exposes the
 * positive factors and their transformed uncertainty.
 *
 * <p>Likelihoods and standard errors use the original observed quantities as frequency weights.
 * They are not robust or clustered survey errors. Changing the quantity unit changes likelihoods
 * and standard errors even though the fitted modal shares remain the same. Array getters return
 * copies, so a result may be retained or shared independently of subsequent assignments.
 * For logit coefficients at the zero upper bound, the curvature standard error is descriptive;
 * symmetric normal confidence intervals are not appropriate at that boundary.
 *
 * <p>Export methods produce property text only. They do not update a file, select an assignment
 * method or persist the reference mode; {@link LogitCalibration} performs those bookkeeping steps.
 *
 * @see LogCostLogitEstimator
 * @see LogCostProbitEstimator
 * @see ProportionalEstimator
 */
public class LogCostChoiceEstimate {
  private final double[] intercepts;
  private final double[] interceptStandardErrors;
  private final double[] costCoefficients;
  private final double[] costStandardErrors;
  private final boolean conditional;
  private final boolean logCost;
  private final boolean logTime;
  private final Double costLambda;
  private final Double timeLambda;
  private final double[] timeCoefficients;
  private final double[] timeStandardErrors;
  private final double[][] coefficientCovariance;
  private final double logLikelihood;
  private final double nullLogLikelihood;
  private final double totalQuantity;
  private final int observations;
  private final int iterations;
  private final boolean probit;

  /**
   * Expands the optimizer's packed parameters into one entry per input mode.
   *
   * <p>For M modes, the first M-1 slots contain nonreference intercepts, ordered by input column
   * with the reference omitted. The final slot is the common cost coefficient, including the fixed
   * -1 for proportional choice. Errors use the same layout; fixed parameters have zero error.
   *
   * @param parameters fitted values already transformed back from optimizer scaling
   * @param errors standard errors on the same coefficient scale
   * @param referenceMode zero-based reference column
   * @param logLikelihood likelihood with original quantity weights
   * @param nullLogLikelihood baseline likelihood on the same quantity scale
   * @param totalQuantity sum of original observed quantities
   * @param observations number of positive-total rows retained by the estimator
   * @param iterations accepted Newton updates before convergence
   * @param probit whether default property export uses the probit namespace
   */
  LogCostChoiceEstimate(
      double[] parameters,
      double[] errors,
      int referenceMode,
      double logLikelihood,
      double nullLogLikelihood,
      double totalQuantity,
      int observations,
      int iterations,
      boolean probit) {
    this(parameters, errors, referenceMode, logLikelihood, nullLogLikelihood, totalQuantity,
        observations, iterations, probit, null);
  }

  LogCostChoiceEstimate(
      double[] parameters,
      double[] errors,
      int referenceMode,
      double logLikelihood,
      double nullLogLikelihood,
      double totalQuantity,
      int observations,
      int iterations,
      boolean probit,
      double[][] covariance) {
    this(
        expandIntercepts(parameters, referenceMode),
        expandIntercepts(errors, referenceMode),
        repeatLast(parameters),
        repeatLast(errors),
        true, true, false, new double[0], new double[0], null, null,
        logLikelihood, nullLogLikelihood, totalQuantity, observations, iterations, probit,
        covariance);
  }

  private static double[] expandIntercepts(double[] packed, int reference) {
    double[] expanded = new double[packed.length];
    System.arraycopy(packed, 0, expanded, 0, reference);
    System.arraycopy(packed, reference, expanded, reference + 1, packed.length - reference - 1);
    return expanded;
  }

  private static double[] repeatLast(double[] packed) {
    double[] values = new double[packed.length];
    java.util.Arrays.fill(values, packed[packed.length - 1]);
    return values;
  }

  /** Creates a mode-specific result with parameters already on the original coefficient scale. */
  LogCostChoiceEstimate(
      double[] intercepts,
      double[] interceptStandardErrors,
      double[] costCoefficients,
      double[] costStandardErrors,
      double logLikelihood,
      double nullLogLikelihood,
      double totalQuantity,
      int observations,
      int iterations,
      boolean probit) {
    this(intercepts, interceptStandardErrors, costCoefficients, costStandardErrors, logLikelihood,
        nullLogLikelihood, totalQuantity, observations, iterations, probit, null);
  }

  LogCostChoiceEstimate(
      double[] intercepts,
      double[] interceptStandardErrors,
      double[] costCoefficients,
      double[] costStandardErrors,
      double logLikelihood,
      double nullLogLikelihood,
      double totalQuantity,
      int observations,
      int iterations,
      boolean probit,
      double[][] covariance) {
    this(intercepts, interceptStandardErrors, costCoefficients, costStandardErrors, false,
        true, false, new double[0], new double[0], null, null, logLikelihood,
        nullLogLikelihood, totalQuantity, observations,
        iterations, probit, covariance);
  }

  LogCostChoiceEstimate(
      double[] intercepts,
      double[] interceptStandardErrors,
      double[] costCoefficients,
      double[] costStandardErrors,
      boolean conditional,
      boolean logCost,
      boolean logTime,
      double[] timeCoefficients,
      double[] timeStandardErrors,
      Double costLambda,
      Double timeLambda,
      double logLikelihood,
      double nullLogLikelihood,
      double totalQuantity,
      int observations,
      int iterations,
      boolean probit,
      double[][] covariance) {
    this.intercepts = intercepts.clone();
    this.interceptStandardErrors = interceptStandardErrors.clone();
    this.costCoefficients = costCoefficients.clone();
    this.costStandardErrors = costStandardErrors.clone();
    this.conditional = conditional;
    this.logCost = logCost;
    this.logTime = logTime;
    this.costLambda = costLambda;
    this.timeLambda = timeLambda;
    this.timeCoefficients = timeCoefficients.clone();
    this.timeStandardErrors = timeStandardErrors.clone();
    coefficientCovariance = copyMatrix(covariance);
    this.logLikelihood = logLikelihood;
    this.nullLogLikelihood = nullLogLikelihood;
    this.totalQuantity = totalQuantity;
    this.observations = observations;
    this.iterations = iterations;
    this.probit = probit;
  }

  /**
   * Copies the reporting data into a model-specific result, retaining defensive array ownership.
   *
   * @param source successful estimate from the shared numerical engine
   */
  protected LogCostChoiceEstimate(LogCostChoiceEstimate source) {
    this(source.intercepts, source.interceptStandardErrors, source.costCoefficients,
        source.costStandardErrors, source.conditional, source.logCost,
        source.logTime, source.timeCoefficients, source.timeStandardErrors,
        source.costLambda, source.timeLambda,
        source.logLikelihood,
        source.nullLogLikelihood, source.totalQuantity, source.observations, source.iterations,
        source.probit, source.coefficientCovariance);
  }

  /**
   * Returns conventional inverse-information covariance on the original coefficient scale.
   *
   * <p>Rows and columns contain all mode intercepts (including the fixed reference), followed
   * by the cost coefficients and then the transit-time coefficients when included. Shared
   * coefficients appear once. Mode-specific coefficients follow input mode order. Fixed parameters
   * have zero rows and columns. Proportional estimates use internal -ln(k) intercepts and a fixed
   * cost coefficient; use their factor covariance for reporting k. Returns null for snapshots
   * constructed with marginal errors only. This matrix is not robust or clustered.
   *
   * @return a defensive matrix copy, or null when full covariance was not supplied
   */
  public double[][] getCoefficientCovariance() {
    return copyMatrix(coefficientCovariance);
  }

  private static double[][] copyMatrix(double[][] matrix) {
    if (matrix == null) {
      return null;
    }
    double[][] copy = new double[matrix.length][];
    for (int row = 0; row < matrix.length; row++) {
      copy[row] = matrix[row].clone();
    }
    return copy;
  }

  /**
   * Returns a copy of the estimated intercepts.
   *
   * @return intercepts in input column order, including the fixed reference intercept
   */
  public double[] getIntercepts() {
    return intercepts.clone();
  }

  /**
   * Returns a copy of the intercept standard errors.
   *
   * @return standard errors for the intercepts in input column order
   */
  public double[] getInterceptStandardErrors() {
    return interceptStandardErrors.clone();
  }

  /**
   * Returns the common cost coefficient, estimated for logit/probit and fixed for proportional.
   *
   * @return common coefficient of the selected cost variable, or -1 for proportional choice
   * @throws IllegalStateException for a mode-specific result; use {@link #getCostCoefficients()}
   */
  public double getCostCoefficient() {
    requireConditional();
    return costCoefficients[0];
  }

  /**
   * Returns the standard error of the shared cost coefficient.
   *
   * @return conventional standard error, or zero when the cost coefficient is fixed
   * @throws IllegalStateException for a mode-specific result; use {@link #getCostStandardErrors()}
   */
  public double getCostStandardError() {
    requireConditional();
    return costStandardErrors[0];
  }

  /**
   * Whether the result has a single common cost coefficient.
   *
   * @return true for a common coefficient, false for mode-specific coefficients
   */
  public boolean isConditional() {
    return conditional;
  }

  /**
   * Returns cost coefficients in input mode order, repeating a common coefficient.
   *
   * @return a defensive copy of the coefficients
   */
  public double[] getCostCoefficients() {
    return costCoefficients.clone();
  }

  /**
   * Returns cost coefficient standard errors in input mode order.
   *
   * @return a defensive copy of the conventional standard errors
   */
  public double[] getCostStandardErrors() {
    return costStandardErrors.clone();
  }

  /**
   * Indicates whether the model takes the natural logarithm of cost.
   *
   * @return true if the cost uses the natural-log transformation
   */
  public boolean isLogCost() {
    return logCost;
  }

  /**
   * Indicates whether the utility includes transit time as a separate variable.
   *
   * @return true if the utility includes a transit-time coefficient
   */
  public boolean hasTransitTime() {
    return timeCoefficients.length > 0;
  }

  /**
   * Indicates whether the model shares the transit-time coefficient across modes.
   *
   * @return true if transit time has one common coefficient across modes
   */
  public boolean isConditionalTime() {
    return timeCoefficients.length == 1;
  }

  int timeParameterCount() {
    return timeCoefficients.length;
  }

  /**
   * Indicates whether the model takes the natural logarithm of transit time.
   *
   * @return true if transit time uses the natural-log transformation
   */
  public boolean isLogTransitTime() {
    return logTime;
  }

  /**
   * Returns the common transit-time coefficient.
   *
   * @return the common coefficient, or zero when transit time is excluded
   * @throws IllegalStateException for a mode-specific result; use {@link #getTimeCoefficients()}
   */
  public double getTimeCoefficient() {
    if (timeCoefficients.length > 1) {
      throw new IllegalStateException("This estimate has mode-specific transit-time coefficients");
    }
    return hasTransitTime() ? timeCoefficients[0] : 0;
  }

  /**
   * Returns the standard error of the common transit-time coefficient.
   *
   * @return the standard error, or zero when transit time is excluded
   * @throws IllegalStateException for a mode-specific result; use {@link #getTimeStandardErrors()}
   */
  public double getTimeStandardError() {
    if (timeCoefficients.length > 1) {
      throw new IllegalStateException("This estimate has mode-specific transit-time coefficients");
    }
    return hasTransitTime() ? timeStandardErrors[0] : 0;
  }

  /**
   * Returns the fitted transit-time coefficients.
   *
   * @return a copy of the coefficients, empty if transit time is excluded, with one entry for a
   *     shared coefficient or one entry per mode in input order
   */
  public double[] getTimeCoefficients() {
    return timeCoefficients.clone();
  }

  /**
   * Returns the standard errors of the fitted transit-time coefficients.
   *
   * @return a copy of the standard errors in {@link #getTimeCoefficients()} order
   */
  public double[] getTimeStandardErrors() {
    return timeStandardErrors.clone();
  }

  /**
   * Returns the exponent of the fitted Box–Cox cost transformation.
   *
   * @return the fitted Box–Cox cost exponent, or null if Box–Cox was not used for cost
   */
  public Double getCostLambda() {
    return costLambda;
  }

  /**
   * Returns the exponent of the fitted Box–Cox transit-time transformation.
   *
   * @return the fitted Box–Cox transit-time exponent, or null if Box–Cox was not used for time
   */
  public Double getTimeLambda() {
    return timeLambda;
  }

  boolean hasNonNegativeCost() {
    return java.util.Arrays.stream(costCoefficients).anyMatch(value -> value >= 0);
  }

  boolean hasNonNegativeTime() {
    return java.util.Arrays.stream(timeCoefficients).anyMatch(value -> value >= 0);
  }

  boolean isCostLambdaIdentified() {
    return costLambda != null
        && java.util.Arrays.stream(costCoefficients).anyMatch(value -> value < 0);
  }

  boolean isTimeLambdaIdentified() {
    return timeLambda != null
        && java.util.Arrays.stream(timeCoefficients).anyMatch(value -> value < 0);
  }

  double costFeature(double cost) {
    return ModalTransform.apply(cost, logCost, costLambda);
  }

  double costFeature(double cost, double duration, int mode) {
    return costFeature(cost);
  }

  double costFeature(double cost, double duration, int mode, double rate) {
    return costFeature(cost, duration, mode);
  }

  static double timeFeature(double time, boolean logTime, Double lambda) {
    if (!Double.isFinite(time) || time < 0 || ((logTime || lambda != null) && time == 0)) {
      throw new IllegalArgumentException(logTime || lambda != null
          ? "Transformed transit time requires a finite, positive route duration"
          : "Transit time requires a finite, nonnegative route duration");
    }
    return ModalTransform.apply(time, logTime, lambda);
  }

  private void requireConditional() {
    if (!conditional) {
      throw new IllegalStateException("This estimate has mode-specific cost coefficients");
    }
  }

  /**
   * Returns the fitted model's weighted log-likelihood.
   *
   * @return log-likelihood using the original quantity weights
   */
  public double getLogLikelihood() {
    return logLikelihood;
  }

  /**
   * Returns the weighted log-likelihood before fitting the free parameters.
   *
   * <p>Logit/probit start with all coefficients zero, giving equal shares among available modes.
   * Proportional starts with all factors one and a fixed cost coefficient of -1, giving ordinary
   * inverse-cost shares. This baseline is not a separately estimated intercept-only model.
   *
   * @return baseline likelihood using the original quantity weights
   */
  public double getNullLogLikelihood() {
    return nullLogLikelihood;
  }

  /**
   * Returns the total observed quantity used in estimation.
   *
   * @return sum of the input quantities
   */
  public double getTotalQuantity() {
    return totalQuantity;
  }

  /**
   * Returns the number of observations used in estimation.
   *
   * @return number of OD rows with positive total quantity
   */
  public int getObservations() {
    return observations;
  }

  /**
   * Returns the number of iterations needed to fit the model.
   *
   * @return number of Newton updates before convergence
   */
  public int getIterations() {
    return iterations;
  }

  /**
   * Formats coefficients for the fitted model; probit entries use a separate probit. prefix.
   *
   * <p>Every mode receives an intercept and slope entry, including a zero reference intercept. The
   * reference-mode property is not included: standalone callers must persist the chosen reference
   * ID separately, especially when it is not the smallest mode ID. The calibration workflow
   * supplies that property and performs the actual file update.
   *
   * @param modeIds Nodus mode IDs corresponding to the input columns (distinct positive integers)
   * @param group commodity group ID
   * @return cost-file entries, including an explicit zero for the reference intercept
   */
  public String toCostFileEntries(int[] modeIds, int group) {
    validateModeIds(modeIds);
    StringBuilder text = new StringBuilder();
    String prefix = probit ? "probit." : "";
    String metadata = ModalParameterTable.modelPrefix(probit ? "MNP" : "MNL");
    for (int mode = 0; mode < modeIds.length; mode++) {
      String suffix = "." + modeIds[mode] + "." + group + " = ";
      text.append(prefix).append("(intercept)")
          .append(suffix)
          .append(intercepts[mode])
          .append('\n');
      text.append(logCost ? prefix + "log(cost)" : metadata + "cost")
          .append(suffix)
          .append(costCoefficients[mode])
          .append('\n');
    }
    for (int index = 0; index < timeCoefficients.length; index++) {
      text.append(metadata).append(logTime ? "logTime." : "time.");
      if (!isConditionalTime()) {
        text.append(modeIds[index]).append('.');
      }
      text.append(group).append(" = ").append(timeCoefficients[index]).append('\n');
    }
    if (costLambda != null) {
      text.append(metadata).append("boxCoxCost.").append(group)
          .append(" = ").append(costLambda).append('\n');
    }
    if (timeLambda != null) {
      text.append(metadata).append("boxCoxTime.").append(group)
          .append(" = ").append(timeLambda).append('\n');
    }
    return text.toString();
  }

  /**
   * Checks the mapping used to export fitted coefficients into a Nodus cost file.
   *
   * @param modeIds distinct positive mode IDs in input column order
   */
  protected final void validateModeIds(int[] modeIds) {
    if (modeIds == null || modeIds.length != intercepts.length) {
      throw new IllegalArgumentException("One mode ID is required per input column");
    }
    for (int mode = 0; mode < modeIds.length; mode++) {
      if (modeIds[mode] <= 0) {
        throw new IllegalArgumentException("Mode IDs must be positive");
      }
      for (int previous = 0; previous < mode; previous++) {
        if (modeIds[previous] == modeIds[mode]) {
          throw new IllegalArgumentException("Mode IDs must be distinct");
        }
      }
    }
  }
}
