/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.RecursiveTask;
import java.util.function.BooleanSupplier;

/**
 * Shared numerical engine for quantity-weighted logit, independent-error probit and proportional
 * fits.
 *
 * <p>Each call fits one or more commodity groups using equally shaped {@code [OD row][mode column]}
 * arrays. Positive finite costs identify available modes; NaN and nonpositive finite costs identify
 * unavailable modes, which must have zero observed quantity. Infinite costs, negative/nonfinite
 * quantities and inconsistent dimensions are rejected. Zero-total rows are ignored. The reference
 * is a column index, not a Nodus mode ID. Inputs are read without modification.
 *
 * <p>The free parameter vector contains the nonreference intercepts in column order, followed by a
 * common cost coefficient or M mode-specific cost coefficients for logit/probit, followed by
 * optional common or mode-specific transit-time coefficients. A joint fit gives each group its
 * own intercepts for logit and probit and shares the slopes across groups. Joint proportional
 * shares its intercepts, which represent the modal factors. Within each OD,
 * features are centered on the first available alternative; common utility shifts leave
 * probabilities unchanged. Cost and time features are scaled for optimization and
 * coefficients/uncertainty are transformed back before returning. Proportional choice instead fixes
 * the cost coefficient at -1 and puts the centered log cost in a utility offset, so its optimizer
 * has only the intercept parameters. Mode-specific features are centered per mode. Intercepts
 * and their covariance are returned on the selected transformation scale. Both likelihood models
 * impose a zero upper bound on cost and time slopes.
 *
 * <p>The objective is negative log-likelihood divided by total quantity. Damped Newton steps use
 * analytic softmax derivatives or {@link ProbitProbabilities} derivatives. The information matrix's
 * lower triangle is accumulated and solved by a diagonally scaled Cholesky factorization. A line
 * search controls the step; convergence requires a small relative Newton step, not merely a small
 * change in likelihood. Uncertainty comes from the inverse information rescaled to original
 * frequency weights, without regularization or robust/clustered corrections.
 *
 * <p>A fit requires finite, identified parameters: unused modes, disconnected choice sets, singular
 * information, numerical failure and nonconvergence produce exceptions. These checks are not a
 * complete statistical separation test. Callbacks and interruption provide cooperative cancellation
 * between iterations and blocks of observations. Every invocation owns its working data; input
 * arrays must remain stable while that call is running.
 */
final class LogCostChoiceEstimator {
  private static final int MAX_ITERATIONS = 200;
  private static final double TOLERANCE = 1e-8;

  /** Reuses the solver's scaled coefficients between nearby fits of the same specification. */
  static final class WarmStart {
    private double[] parameters;

    boolean hasParameters() {
      return parameters != null;
    }
  }

  private LogCostChoiceEstimator() {}

  static double likelihoodPerQuantity(Map<Integer, LogCostChoiceEstimate> groups) {
    double likelihood = 0;
    double quantity = 0;
    for (LogCostChoiceEstimate estimate : groups.values()) {
      likelihood += estimate.getLogLikelihood();
      quantity += estimate.getTotalQuantity();
    }
    return likelihood / quantity;
  }

  /**
   * Fits nonreference intercepts with fixed inverse-cost utility offsets.
   *
   * @param costs OD costs in input column order
   * @param quantities observed quantities with identical dimensions
   * @param referenceMode zero-based reference column
   * @param proceed synchronous cancellation callback
   * @param logCost transform costs before calculating inverse weights
   * @return a result with coefficient -1 and zero cost-coefficient uncertainty
   */
  static LogCostChoiceEstimate estimateProportional(
      double[][] costs,
      double[][] quantities,
      int referenceMode,
      java.util.function.BooleanSupplier proceed,
      boolean logCost) {
    return estimateProportional(costs, quantities, referenceMode, proceed, logCost, null);
  }

  static LogCostChoiceEstimate estimateProportional(
      double[][] costs, double[][] quantities, int referenceMode,
      java.util.function.BooleanSupplier proceed, boolean logCost, Double costLambda) {
    return estimateGroups(costs, null, quantities, null, referenceMode, proceed, false, true, true,
        logCost, false, false, costLambda, null, false, null).get(0);
  }

  /**
   * Fits modal intercepts and a common cost coefficient using the selected error distribution.
   *
   * @param costs OD costs in input column order
   * @param quantities observed quantities with identical dimensions
   * @param referenceMode zero-based reference column
   * @param continueEstimation synchronous cancellation callback
   * @param probit true for independent normal errors, false for logit
   * @return coefficients, original-weight likelihoods and uncertainty
   */
  static LogCostChoiceEstimate estimate(
      double[][] costs,
      double[][] quantities,
      int referenceMode,
      java.util.function.BooleanSupplier continueEstimation,
      boolean probit) {
    return estimate(costs, quantities, referenceMode, continueEstimation, probit, true);
  }

  /** Fits either a common coefficient or one coefficient for each input mode. */
  static LogCostChoiceEstimate estimate(
      double[][] costs,
      double[][] quantities,
      int referenceMode,
      java.util.function.BooleanSupplier continueEstimation,
      boolean probit,
      boolean conditional) {
    return estimate(
        costs, null, quantities, referenceMode, continueEstimation, probit, conditional,
        true, false, false);
  }

  static LogCostChoiceEstimate estimate(
      double[][] costs,
      double[][] times,
      double[][] quantities,
      int referenceMode,
      java.util.function.BooleanSupplier proceed,
      boolean probit,
      boolean conditional,
      boolean logCost,
      boolean logTime,
      boolean conditionalTime) {
    return estimate(costs, times, quantities, referenceMode, proceed, probit, conditional,
        logCost, logTime, conditionalTime, null, null);
  }

  static LogCostChoiceEstimate estimate(
      double[][] costs, double[][] times, double[][] quantities, int referenceMode,
      java.util.function.BooleanSupplier proceed, boolean probit, boolean conditional,
      boolean logCost, boolean logTime, boolean conditionalTime, Double costLambda,
      Double timeLambda) {
    return estimate(costs, times, quantities, referenceMode, proceed, probit, conditional,
        logCost, logTime, conditionalTime, costLambda, timeLambda, false, null);
  }

  static LogCostChoiceEstimate estimate(
      double[][] costs, double[][] times, double[][] quantities, int referenceMode,
      BooleanSupplier proceed, boolean probit, boolean conditional, boolean logCost,
      boolean logTime, boolean conditionalTime, Double costLambda, Double timeLambda,
      boolean parallel, WarmStart warmStart) {
    return estimateGroups(costs, times, quantities, null, referenceMode, proceed, probit, false,
        conditional, logCost, logTime, conditionalTime, costLambda, timeLambda, parallel,
        warmStart).get(0);
  }

  @FunctionalInterface
  interface CostFeature {
    double at(int row, int mode);
  }

  /**
   * Validates observations, constructs centered features and runs a damped Newton fit.
   *
   * <p>All transformations use internal copies. Quantities are normalized for numerical stability,
   * then likelihoods and uncertainty are returned on the caller's original quantity scale. A fixed
   * proportional offset is excluded from the information matrix because its coefficient is not
   * fitted.
   */
  static Map<Integer, LogCostChoiceEstimate> estimateGroups(
      double[][] costs,
      double[][] times,
      double[][] quantities,
      int[] commodityGroups,
      int referenceMode,
      java.util.function.BooleanSupplier continueEstimation,
      boolean probit,
      boolean proportional,
      boolean conditional,
      boolean logCost,
      boolean logTime,
      boolean conditionalTime,
      Double costLambda,
      Double timeLambda,
      boolean parallel,
      WarmStart warmStart) {
    return estimateGroups(costs, times, quantities, commodityGroups, referenceMode,
        continueEstimation, probit, proportional, conditional, logCost, logTime, conditionalTime,
        costLambda, timeLambda, parallel, warmStart, null);
  }

  static Map<Integer, LogCostChoiceEstimate> estimateGroups(
      double[][] costs, double[][] times, double[][] quantities, int[] commodityGroups,
      int referenceMode, java.util.function.BooleanSupplier continueEstimation,
      boolean probit, boolean proportional, boolean conditional, boolean logCost, boolean logTime,
      boolean conditionalTime, Double costLambda, Double timeLambda, boolean parallel,
      WarmStart warmStart, CostFeature costFeature) {
    if (costs == null
        || quantities == null
        || costs.length == 0
        || costs.length != quantities.length
        || (times != null && times.length != costs.length)
        || (commodityGroups != null && commodityGroups.length != costs.length)
        || costs[0] == null
        || costs[0].length < 2) {
      throw new IllegalArgumentException(
          "Expected equally sized cost/quantity matrices with >=2 modes");
    }
    checkCancelled(continueEstimation);
    int modes = costs[0].length;
    boolean withTime = times != null;
    int costSlopes = proportional ? 0 : conditional ? 1 : modes;
    int timeSlopes = !withTime ? 0 : conditionalTime ? 1 : modes;
    int slopes = costSlopes + timeSlopes;
    int interceptsPerGroup = modes - 1;
    final int featureCount = interceptsPerGroup + slopes;
    final boolean bounded = !proportional;
    if (referenceMode < 0 || referenceMode >= modes) {
      throw new IllegalArgumentException("Reference mode must be a zero-based column index");
    }
    final List<Observation> observations = new ArrayList<>();
    final double[] scales = new double[slopes];
    double[] costCenters = new double[modes];
    double[] timeCenters = new double[modes];
    java.util.Arrays.fill(costCenters, Double.NaN);
    java.util.Arrays.fill(timeCenters, Double.NaN);
    Map<Integer, Group> groups = new LinkedHashMap<>();
    boolean[] usedModes = new boolean[modes];
    double[] logChoiceCounts = new double[modes + 1];
    for (int count = 2; count <= modes; count++) {
      logChoiceCounts[count] = Math.log(count);
    }
    double totalQuantity = 0;
    for (int row = 0; row < costs.length; row++) {
      if (row % 256 == 0) {
        checkCancelled(continueEstimation);
      }
      if (costs[row] == null
          || quantities[row] == null
          || costs[row].length != modes
          || quantities[row].length != modes
          || (withTime && (times[row] == null || times[row].length != modes))) {
        throw new IllegalArgumentException("Inconsistent number of modes at row " + row);
      }
      double rowQuantity = 0;
      int available = 0;
      for (int mode = 0; mode < modes; mode++) {
        double cost = costs[row][mode];
        double quantity = quantities[row][mode];
        if (Double.isInfinite(cost)
            || !Double.isFinite(quantity)
            || quantity < 0
            || (quantity > 0 && !(cost > 0))) {
          throw new IllegalArgumentException(
              "Invalid cost/quantity at row " + row + ", mode " + mode);
        }
        if (cost > 0) {
          available++;
        }
        rowQuantity += quantity;
      }
      totalQuantity += rowQuantity;
      if (!Double.isFinite(totalQuantity)) {
        throw new IllegalArgumentException("Total quantity exceeds the numeric range");
      }
      if (rowQuantity == 0) {
        continue;
      }
      int commodity = commodityGroups == null ? 0 : commodityGroups[row];
      Group group = groups.computeIfAbsent(commodity,
          key -> new Group(groups.size(), modes, proportional ? 0 : groups.size()));
      group.quantity += rowQuantity;
      group.rows++;
      double[][] features = new double[available][featureCount];
      double[] offsets = new double[available];
      double[] observed = new double[available];
      int alternative = 0;
      double baseCost = 0;
      double baseTime = 0;
      for (int mode = 0; mode < modes; mode++) {
        if (!(costs[row][mode] > 0)) {
          continue;
        }
        boolean used = quantities[row][mode] > 0;
        group.usedModes[mode] |= used;
        usedModes[mode] |= used;
        double cost = costFeature != null ? costFeature.at(row, mode) : proportional
            ? Proportional.costFeature(costs[row][mode], logCost, costLambda)
            : ModalTransform.apply(costs[row][mode], logCost, costLambda);
        double time = withTime
            ? LogCostChoiceEstimate.timeFeature(times[row][mode], logTime, timeLambda) : 0;
        if (alternative == 0) {
          baseCost = cost;
          baseTime = time;
        }
        if (withTime) {
          if (conditionalTime) {
            double difference = time - baseTime;
            features[alternative][interceptsPerGroup + costSlopes] = difference;
            scales[costSlopes] = Math.max(scales[costSlopes], Math.abs(difference));
          } else {
            double centered = center(timeCenters, mode, time);
            int slope = costSlopes + mode;
            features[alternative][interceptsPerGroup + slope] = centered;
            scales[slope] = Math.max(scales[slope], Math.abs(centered));
          }
        }
        if (mode != referenceMode) {
          features[alternative][mode < referenceMode ? mode : mode - 1] = 1;
        }
        // A common utility shift has no effect on probabilities; avoid subtracting huge utilities.
        double difference = cost - baseCost;
        if (proportional) {
          offsets[alternative] = -difference;
        } else if (conditional) {
          features[alternative][interceptsPerGroup] = difference;
          scales[0] = Math.max(scales[0], Math.abs(difference));
        } else {
          double centered = center(costCenters, mode, cost);
          features[alternative][interceptsPerGroup + mode] = centered;
          scales[mode] = Math.max(scales[mode], Math.abs(centered));
        }
        observed[alternative++] = quantities[row][mode];
      }
      if ((!proportional && !conditional) || timeSlopes > 1) {
        // Subtract the first alternative's slope features. Shared features are already centered.
        double[] base = features[0].clone();
        for (double[] feature : features) {
          for (int p = interceptsPerGroup; p < featureCount; p++) {
            feature[p] -= base[p];
          }
        }
      }
      observations.add(new Observation(group, features, offsets, observed, rowQuantity));
      group.nullLogLikelihood -= proportional
          ? proportionalNullLoss(offsets, observed, rowQuantity)
          : rowQuantity * logChoiceCounts[available];
    }
    if (totalQuantity == 0) {
      throw new IllegalArgumentException("No positive observed quantities");
    }
    if (proportional) {
      requireUsedModes(usedModes, "");
    } else {
      groups.forEach((commodity, group) -> requireUsedModes(group.usedModes,
          commodityGroups == null ? "" : " in commodity group " + commodity));
    }
    for (int slope = 0; slope < slopes; slope++) {
      if (scales[slope] == 0) {
        if (slope >= costSlopes) {
          String location = conditionalTime ? " across modes" : " for mode " + (slope - costSlopes);
          throw new IllegalStateException(
              "Transit-time coefficient is unidentified: no time variation" + location);
        }
        throw new IllegalStateException("Cost coefficient is unidentified: no cost variation");
      }
    }
    for (Observation observation : observations) {
      if (!proportional) {
        for (double[] feature : observation.features) {
          for (int slope = 0; slope < slopes; slope++) {
            feature[interceptsPerGroup + slope] /= scales[slope];
          }
        }
      }
      for (int mode = 0; mode < observation.quantities.length; mode++) {
        observation.quantities[mode] /= totalQuantity;
      }
      observation.weight /= totalQuantity;
    }

    int costIndex = (proportional ? 1 : groups.size()) * interceptsPerGroup;
    int size = costIndex + slopes;
    for (Group group : groups.values()) {
      group.columns = new int[featureCount];
      for (int column = 0; column < featureCount; column++) {
        group.columns[column] = column < interceptsPerGroup
            ? group.interceptBlock * interceptsPerGroup + column
            : costIndex + column - interceptsPerGroup;
      }
    }
    ForkJoinPool pool = parallel ? ForkJoinTask.getPool() : null;
    int rowsPerTask = probit ? 512 : 8192;
    int tasks = pool == null ? 1
        : Math.max(1, Math.min(pool.getParallelism(), observations.size() / rowsPerTask));
    double[] parameters;
    if (warmStart != null && warmStart.hasParameters()) {
      parameters = warmStart.parameters.clone();
    } else {
      parameters = new double[size];
      // Begin with negative slopes for both variables. At zero slopes the shares are uniform.
      java.util.Arrays.fill(parameters, costIndex, size, -1);
    }
    Evaluation current = evaluate(
        observations, parameters, continueEstimation, probit, modes, tasks, groups.size());
    for (Group group : groups.values()) {
      if (!Double.isFinite(group.nullLogLikelihood)) {
        throw new IllegalArgumentException(
            "Quantity weights make the log-likelihood exceed the numeric range");
      }
    }
    for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
      if (!continueEstimation.getAsBoolean() || Thread.currentThread().isInterrupted()) {
        throw new java.util.concurrent.CancellationException("Modal estimation canceled");
      }
      Cholesky information = new Cholesky(current.information);
      double[] step =
          bounded
              ? boundedNewtonStep(current, parameters, costIndex)
              : information.solve(current.gradient);
      double relativeStep = 0;
      double improvement = 0;
      for (int p = 0; p < size; p++) {
        relativeStep = Math.max(relativeStep, Math.abs(step[p]) / (1 + Math.abs(parameters[p])));
        improvement += current.gradient[p] * step[p];
      }
      if (relativeStep < TOLERANCE) {
        boolean snapped = false;
        for (int p = costIndex; p < size; p++) {
          if (parameters[p] < 0 && parameters[p] >= -TOLERANCE) {
            parameters[p] = 0;
            snapped = true;
          }
        }
        if (snapped) {
          current = evaluate(
              observations, parameters, continueEstimation, probit, modes, tasks, groups.size());
          information = new Cholesky(current.information);
        }
        if (warmStart != null) {
          warmStart.parameters = parameters.clone();
        }
        Map<Integer, LogCostChoiceEstimate> estimates = new LinkedHashMap<>();
        for (Map.Entry<Integer, Group> entry : groups.entrySet()) {
          checkCancelled(continueEstimation);
          Group group = entry.getValue();
          estimates.put(entry.getKey(),
              result(parameters, information, costCenters, timeCenters, scales, referenceMode,
                  costIndex, group, -current.groupLosses[group.index] * totalQuantity,
                  totalQuantity, iteration, probit, proportional, conditional, logCost, timeSlopes,
                  logTime, costLambda, timeLambda));
        }
        return estimates;
      }
      if (!Double.isFinite(improvement) || improvement <= 0) {
        throw new IllegalStateException(
            "Cannot find a finite Newton step; check model identification");
      }
      boolean accepted = false;
      double fraction = 1;
      for (int search = 0; search < 50; search++) {
        double[] candidate = new double[size];
        double predictedImprovement = 0;
        for (int p = 0; p < size; p++) {
          candidate[p] = parameters[p] - fraction * step[p];
          if (bounded && p >= costIndex) {
            candidate[p] = Math.min(0, candidate[p]);
          }
          predictedImprovement += current.gradient[p] * (parameters[p] - candidate[p]);
        }
        if (!Double.isFinite(predictedImprovement) || predictedImprovement <= 0) {
          fraction *= 0.5;
          continue;
        }
        Evaluation next = evaluate(
            observations, candidate, continueEstimation, probit, modes, tasks, groups.size());
        double roundoff = 1e-14 * Math.max(1, current.loss);
        if (Double.isFinite(next.loss)
            && next.loss <= current.loss - 1e-4 * predictedImprovement + roundoff) {
          parameters = candidate;
          current = next;
          accepted = true;
          break;
        }
        fraction *= 0.5;
      }
      if (!accepted) {
        throw new IllegalStateException("Modal line search failed; check scaling and separation");
      }
    }
    throw new IllegalStateException(
        "Modal estimation did not converge in "
            + MAX_ITERATIONS
            + " iterations; check separation or weak identification");
  }

  private static double proportionalNullLoss(double[] offsets, double[] observed, double total) {
    double largest = Double.NEGATIVE_INFINITY;
    for (double offset : offsets) {
      largest = Math.max(largest, offset);
    }
    double denominator = 0;
    double loss = 0;
    for (int mode = 0; mode < offsets.length; mode++) {
      denominator += Math.exp(offsets[mode] - largest);
      if (observed[mode] > 0) {
        loss += observed[mode] * (largest - offsets[mode]);
      }
    }
    return loss + total * Math.log(denominator);
  }

  private static void requireUsedModes(boolean[] usedModes, String scope) {
    for (int mode = 0; mode < usedModes.length; mode++) {
      if (!usedModes[mode]) {
        throw new IllegalStateException(
            "Mode " + mode + " has no observed quantity" + scope + "; no finite intercept");
      }
    }
  }

  /** Solves the free Newton system while holding slopes active at their zero upper bound. */
  private static double[] boundedNewtonStep(
      Evaluation current, double[] parameters, int firstSlope) {
    int size = parameters.length;
    int[] free = new int[size];
    int count = 0;
    for (int p = 0; p < size; p++) {
      // At the upper bound, a nonpositive loss gradient satisfies the KKT condition.
      if (p < firstSlope || parameters[p] < 0 || current.gradient[p] > 0) {
        free[count++] = p;
      }
    }
    double[] step = new double[size];
    while (count > 0) {
      double[][] reducedInformation = new double[count][count];
      double[] reducedGradient = new double[count];
      for (int p = 0; p < count; p++) {
        reducedGradient[p] = current.gradient[free[p]];
        for (int q = 0; q <= p; q++) {
          reducedInformation[p][q] = current.information[free[p]][free[q]];
        }
      }
      double[] freeStep = new Cholesky(reducedInformation).solve(reducedGradient);
      int feasible = 0;
      for (int p = 0; p < count; p++) {
        int index = free[p];
        if (index < firstSlope || parameters[index] < 0 || freeStep[p] >= 0) {
          free[feasible++] = index;
          step[index] = freeStep[p];
        } else {
          step[index] = 0;
        }
      }
      if (feasible == count) {
        break;
      }
      count = feasible;
    }
    return step;
  }

  private static double center(double[] centers, int mode, double value) {
    if (Double.isNaN(centers[mode])) {
      centers[mode] = value;
    }
    return value - centers[mode];
  }

  /** Converts the fitted coefficients and covariance back to the reporting scale. */
  private static LogCostChoiceEstimate result(
      double[] parameters, Cholesky information, double[] costCenters, double[] timeCenters,
      double[] scales, int reference, int costIndex, Group group, double logLikelihood,
      double totalQuantity,
      int iterations, boolean probit, boolean proportional, boolean conditional, boolean logCost,
      int timeSlopes, boolean logTime, Double costLambda, Double timeLambda) {
    int modes = costCenters.length;
    int costSlopes = conditional ? 1 : modes;
    int timeRow = modes + costSlopes;
    int timeIndex = costIndex + costSlopes;
    double[][] transforms = new double[timeRow + timeSlopes][parameters.length];
    double[] intercepts = new double[modes];
    double[] interceptErrors = new double[modes];
    double[] coefficients = new double[modes];
    double[] coefficientErrors = new double[modes];
    for (int mode = 0; mode < modes; mode++) {
      if (mode != reference) {
        double[] transform = transforms[mode];
        transform[group.columns[mode < reference ? mode : mode - 1]] = 1;
        if (!conditional) {
          transform[costIndex + mode] = -costCenters[mode] / scales[mode];
          transform[costIndex + reference] = costCenters[reference] / scales[reference];
        }
        if (timeSlopes > 1) {
          transform[timeIndex + mode] = -timeCenters[mode] / scales[costSlopes + mode];
          transform[timeIndex + reference] =
              timeCenters[reference] / scales[costSlopes + reference];
        }
        intercepts[mode] = dot(transform, parameters);
      }
      int slope = conditional ? 0 : mode;
      if (proportional) {
        coefficients[mode] = -1;
      } else {
        transforms[modes + slope][costIndex + slope] = 1 / scales[slope];
        coefficients[mode] = parameters[costIndex + slope] / scales[slope];
      }
    }
    double[] timeCoefficients = new double[timeSlopes];
    for (int slope = 0; slope < timeSlopes; slope++) {
      double scale = scales[costSlopes + slope];
      transforms[timeRow + slope][timeIndex + slope] = 1 / scale;
      timeCoefficients[slope] = parameters[timeIndex + slope] / scale;
    }
    double[][] covariance = transformedCovariance(transforms, information, totalQuantity);
    for (int mode = 0; mode < modes; mode++) {
      interceptErrors[mode] = standardError(covariance[mode][mode]);
      int index = modes + (conditional ? 0 : mode);
      coefficientErrors[mode] = standardError(covariance[index][index]);
    }
    double[] timeErrors = new double[timeSlopes];
    for (int slope = 0; slope < timeSlopes; slope++) {
      int index = timeRow + slope;
      timeErrors[slope] = standardError(covariance[index][index]);
    }
    return new LogCostChoiceEstimate(
        intercepts, interceptErrors, coefficients, coefficientErrors, conditional, logCost,
        logTime, timeCoefficients, timeErrors, costLambda, timeLambda,
        logLikelihood, group.nullLogLikelihood, group.quantity, group.rows, iterations, probit,
        covariance);
  }

  private static double dot(double[] left, double[] right) {
    double sum = 0;
    for (int p = 0; p < left.length; p++) {
      sum += left[p] * right[p];
    }
    return sum;
  }

  /** Applies reporting-scale Jacobians to the inverse normalized information matrix. */
  private static double[][] transformedCovariance(
      double[][] transforms, Cholesky information, double quantity) {
    double[][] result = new double[transforms.length][transforms.length];
    for (int column = 0; column < transforms.length; column++) {
      double[] solved = information.solve(transforms[column]);
      for (int row = 0; row <= column; row++) {
        result[row][column] = dot(transforms[row], solved) / quantity;
        result[column][row] = result[row][column];
      }
    }
    return result;
  }

  private static double standardError(double variance) {
    double error = Math.sqrt(variance);
    if (!Double.isFinite(error)) {
      throw new IllegalStateException("Coefficient uncertainty exceeds the numeric range");
    }
    return error;
  }

  /**
   * Accumulates normalized negative log-likelihood, gradient and lower-triangular information.
   *
   * <p>Fixed offsets contribute to probabilities but not to utility derivatives. Pairwise feature
   * differences reduce cancellation in logit gradients and retain evidence of separation near
   * probabilities zero and one. Probit contributions differentiate each observed log probability.
   */
  private static Evaluation evaluate(
      List<Observation> observations,
      double[] parameters,
      BooleanSupplier continueEstimation,
      boolean probit,
      int modes,
      int tasks,
      int groups) {
    if (tasks == 1) {
      return evaluateRange(observations, parameters, continueEstimation, probit, modes, groups);
    }
    List<RecursiveTask<Evaluation>> batches = new ArrayList<>(tasks);
    int rows = observations.size();
    for (int batch = 0; batch < tasks; batch++) {
      int from = (int) ((long) batch * rows / tasks);
      int to = (int) ((long) (batch + 1) * rows / tasks);
      List<Observation> range = observations.subList(from, to);
      batches.add(new RecursiveTask<Evaluation>() {
        @Override
        protected Evaluation compute() {
          return evaluateRange(range, parameters, continueEstimation, probit, modes, groups);
        }
      });
    }
    ForkJoinTask.invokeAll(batches);
    // Merge in OD order so results do not depend on which worker finished first.
    Evaluation result = batches.get(0).join();
    for (int batch = 1; batch < tasks; batch++) {
      result.add(batches.get(batch).join());
    }
    return result;
  }

  private static Evaluation evaluateRange(
      List<Observation> observations, double[] parameters, BooleanSupplier continueEstimation,
      boolean probit, int modes, int groups) {
    Evaluation evaluation = new Evaluation(parameters.length, groups);
    double[][] utilitiesByCount = new double[modes + 1][];
    double[] probabilities = probit ? null : new double[modes];
    double[] differences = probit ? null : new double[observations.get(0).group.columns.length];
    int row = 0;
    for (Observation observation : observations) {
      if (row++ % 256 == 0) {
        checkCancelled(continueEstimation);
      }
      double[][] features = observation.features;
      int[] columns = observation.group.columns;
      int size = columns.length;
      int available = features.length;
      if (available == 1) {
        continue; // Choice probability is one and its derivatives are zero.
      }
      double[] utilities = utilitiesByCount[available];
      if (utilities == null) {
        utilities = new double[available];
        utilitiesByCount[available] = utilities;
      }
      double largest = Double.NEGATIVE_INFINITY;
      for (int mode = 0; mode < features.length; mode++) {
        double utility = observation.offsets[mode];
        for (int p = 0; p < size; p++) {
          utility += features[mode][p] * parameters[columns[p]];
        }
        utilities[mode] = utility;
        largest = Math.max(largest, utilities[mode]);
      }
      if (probit) {
        evaluation.addLoss(observation.group.index,
            accumulateProbit(evaluation, columns, features, utilities, observation.quantities));
        continue;
      }
      double denominator = 0;
      for (int mode = 0; mode < features.length; mode++) {
        probabilities[mode] = Math.exp(utilities[mode] - largest);
        denominator += probabilities[mode];
      }
      double logDenominator = Math.log(denominator);
      double loss = 0;
      for (int mode = 0; mode < features.length; mode++) {
        probabilities[mode] /= denominator;
        if (observation.quantities[mode] > 0) {
          loss += observation.quantities[mode] * ((largest - utilities[mode]) + logDenominator);
        }
      }
      evaluation.addLoss(observation.group.index, loss);
      // Pairwise differences avoid subtracting nearly equal observed and predicted totals.
      // This matters for separation, where rounding a probability to 1 must not imply convergence.
      for (int mode = 0; mode < features.length; mode++) {
        for (int other = 0; other < mode; other++) {
          double residual =
              observation.quantities[other] * probabilities[mode]
                  - observation.quantities[mode] * probabilities[other];
          double weight = observation.weight * probabilities[mode] * probabilities[other];
          for (int p = 0; p < size; p++) {
            differences[p] = features[mode][p] - features[other][p];
            evaluation.gradient[columns[p]] += residual * differences[p];
            double weightedDifference = weight * differences[p];
            for (int q = 0; q <= p; q++) {
              evaluation.information[columns[p]][columns[q]] += weightedDifference * differences[q];
            }
          }
        }
      }
    }
    return evaluation;
  }

  /** Checks interruption and the caller's continuation callback without wrapping cancellation. */
  private static void checkCancelled(java.util.function.BooleanSupplier supplier) {
    if (Thread.currentThread().isInterrupted() || !supplier.getAsBoolean()) {
      throw new java.util.concurrent.CancellationException("Modal estimation canceled");
    }
  }

  /**
   * Applies the chain rule from log-probability utility derivatives to coefficient derivatives.
   *
   * <p>Each observed quantity weights a contribution to the negative log-likelihood information;
   * only its lower triangle is stored. Alternatives with zero observed quantity contribute nothing
   * to the chosen-alternative sum but still enter the probabilities of other alternatives.
   */
  private static double accumulateProbit(Evaluation result, int[] columns, double[][] features,
      double[] utilities, double[] quantities) {
    double loss = 0;
    for (int i = 0; i < utilities.length; i++) {
      if (quantities[i] == 0) {
        continue;
      }
      ProbitProbabilities.Evaluation probability = ProbitProbabilities.evaluate(utilities, i);
      loss -= quantities[i] * probability.logProbability;
      for (int p = 0; p < columns.length; p++) {
        for (int j = 0; j < utilities.length; j++) {
          result.gradient[columns[p]] -= quantities[i] * probability.score[j] * features[j][p];
          for (int q = 0; q <= p; q++) {
            for (int k = 0; k < utilities.length; k++) {
              result.information[columns[p]][columns[q]] -=
                  quantities[i] * probability.hessian[j][k] * features[j][p] * features[k][q];
            }
          }
        }
      }
    }
    return loss;
  }

  /** One commodity group's intercept block and its contribution to the joint fit. */
  private static final class Group {
    private final int index;
    private final int interceptBlock;
    private final boolean[] usedModes;
    private int[] columns;
    private int rows;
    private double quantity;
    private double nullLogLikelihood;

    private Group(int index, int modes, int interceptBlock) {
      this.index = index;
      this.interceptBlock = interceptBlock;
      usedModes = new boolean[modes];
    }
  }

  /**
   * One retained OD row after removing unavailable alternatives.
   *
   * <p>Features hold only the columns used by this group. Offsets hold fixed proportional log-cost
   * terms (zero for logit/probit). Quantities and their total weight are normalized in place once,
   * before optimization; they never alias the caller's quantity arrays.
   */
  private static final class Observation {
    private final Group group;
    private final double[][] features;
    private final double[] offsets;
    private final double[] quantities;
    private double weight;

    private Observation(Group group, double[][] features, double[] offsets, double[] quantities,
        double weight) {
      this.group = group;
      this.features = features;
      this.offsets = offsets;
      this.quantities = quantities;
      this.weight = weight;
    }
  }

  /**
   * Objective and derivative accumulator for one candidate parameter vector.
   *
   * <p>Loss and derivatives use total-quantity normalization. Only the lower information triangle
   * is populated; the Cholesky solver intentionally does not read the upper triangle.
   */
  private static final class Evaluation {
    private double loss;
    private final double[] groupLosses;
    private final double[] gradient;
    private final double[][] information;

    private Evaluation(int size, int groups) {
      groupLosses = new double[groups];
      gradient = new double[size];
      information = new double[size][size];
    }

    private void addLoss(int group, double value) {
      loss += value;
      groupLosses[group] += value;
    }

    private void add(Evaluation other) {
      loss += other.loss;
      for (int group = 0; group < groupLosses.length; group++) {
        groupLosses[group] += other.groupLosses[group];
      }
      for (int p = 0; p < gradient.length; p++) {
        gradient[p] += other.gradient[p];
        for (int q = 0; q <= p; q++) {
          information[p][q] += other.information[p][q];
        }
      }
    }
  }

  /**
   * Small dense positive-definite solve, scaled to detect relative rather than absolute rank loss.
   *
   * <p>The diagonal square roots scale the information matrix to correlation units before
   * factorization. Nonfinite/zero diagonals and pivots no larger than 1e-12 fail instead of adding
   * a ridge penalty. Solving rescales both sides, yielding steps or inverse-information columns in
   * the original parameter coordinates. The supplied matrix is read without modification.
   */
  private static final class Cholesky {
    private final double[][] lower;
    private final double[] scale;

    private Cholesky(double[][] matrix) {
      int size = matrix.length;
      lower = new double[size][size];
      scale = new double[size];
      for (int p = 0; p < size; p++) {
        scale[p] = Math.sqrt(matrix[p][p]);
        if (!Double.isFinite(scale[p]) || scale[p] == 0) {
          throw singularInformation();
        }
        for (int q = 0; q <= p; q++) {
          double value = matrix[p][q] / scale[p] / scale[q];
          for (int k = 0; k < q; k++) {
            value -= lower[p][k] * lower[q][k];
          }
          if (p == q) {
            if (!Double.isFinite(value) || value <= 1e-12) {
              throw singularInformation();
            }
            lower[p][q] = Math.sqrt(value);
          } else {
            lower[p][q] = value / lower[q][q];
          }
        }
      }
    }

    /**
     * Solves the information system for a gradient or unit vector without mutating the right side.
     */
    private double[] solve(double[] right) {
      double[] result = right.clone();
      for (int p = 0; p < result.length; p++) {
        result[p] /= scale[p];
        for (int q = 0; q < p; q++) {
          result[p] -= lower[p][q] * result[q];
        }
        result[p] /= lower[p][p];
      }
      for (int p = result.length - 1; p >= 0; p--) {
        for (int q = p + 1; q < result.length; q++) {
          result[p] -= lower[q][p] * result[q];
        }
        result[p] /= lower[p][p];
      }
      for (int p = 0; p < result.length; p++) {
        result[p] /= scale[p];
      }
      return result;
    }

    private static IllegalStateException singularInformation() {
      return new IllegalStateException(
          "Singular choice-model information: check collinear costs, disconnected"
              + " choice sets, unused modes or separation");
    }
  }
}
