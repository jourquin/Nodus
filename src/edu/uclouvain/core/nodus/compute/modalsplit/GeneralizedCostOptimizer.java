/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * Center for Operations Research and Econometrics (CORE)
 *
 * This file is part of Nodus and is distributed under the GNU General Public License,
 * version 3 or (at your option) any later version. See <https://www.gnu.org/licenses/>.
 */

package edu.uclouvain.core.nodus.compute.modalsplit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.RecursiveTask;
import java.util.function.BooleanSupplier;

/**
 * Joint Box–Cox generalized-cost likelihood. Intercepts, the common slope, values of time and
 * the exponent all enter the same bounded fit.
 */
final class GeneralizedCostOptimizer {
  private static final double MAX_LOG_TIME_VALUE = Math.log1p(1e8);
  private static final double TIME_VALUE_TOLERANCE = 1e-6;
  private final int modes;
  private final int reference;
  private final int slopeIndex;
  private final int lambdaIndex;
  private final int tasks;
  private final double costUnit;
  private final double[] scales;
  private final double[] lower;
  private final double[] upper;
  private final int[] timeSlots;
  private final boolean probit;
  private final BooleanSupplier proceed;
  private final Map<Integer, Integer> groupOffsets = new LinkedHashMap<>();
  private final List<Row> rows = new ArrayList<>();

  GeneralizedCostOptimizer(double[][] costs, double[][] durations, double[][] quantities,
      int[] commodityGroups, int reference, boolean probit, boolean shared, double[] scales,
      int[] active, int lambdaLimit, BooleanSupplier proceed, boolean parallel) {
    this.reference = reference;
    this.probit = probit;
    this.scales = scales;
    this.proceed = proceed;
    modes = costs[0].length;
    double logCostSum = 0;
    double quantity = 0;
    int observations = 0;
    for (int row = 0; row < costs.length; row++) {
      checkCancellation(row);
      double weight = Arrays.stream(quantities[row]).sum();
      if (weight == 0) {
        continue;
      }
      final int group = commodityGroups == null ? 0 : commodityGroups[row];
      groupOffsets.computeIfAbsent(group, ignored -> groupOffsets.size() * (modes - 1));
      quantity += weight;
      for (double cost : costs[row]) {
        if (cost > 0) {
          logCostSum += Math.log(cost);
          observations++;
        }
      }
    }
    // A common scaling of generalized cost rescales the Box–Cox slope and adds a common
    // utility offset. Neither operation changes modal probabilities.
    costUnit = Math.exp(logCostSum / observations);
    final double totalQuantity = quantity;
    slopeIndex = groupOffsets.size() * (modes - 1);
    lambdaIndex = slopeIndex + active.length + 1;
    lower = new double[lambdaIndex + 1];
    upper = new double[lambdaIndex + 1];
    Arrays.fill(lower, 0, slopeIndex + 1, Double.NEGATIVE_INFINITY);
    Arrays.fill(upper, 0, slopeIndex, Double.POSITIVE_INFINITY);
    Arrays.fill(upper, slopeIndex + 1, lambdaIndex, MAX_LOG_TIME_VALUE);
    lower[lambdaIndex] = -lambdaLimit;
    upper[lambdaIndex] = lambdaLimit;
    timeSlots = new int[scales.length];
    Arrays.fill(timeSlots, -1);
    for (int index = 0; index < active.length; index++) {
      timeSlots[active[index]] = slopeIndex + 1 + index;
    }
    for (int row = 0; row < costs.length; row++) {
      checkCancellation(row);
      double weight = Arrays.stream(quantities[row]).sum();
      if (weight == 0) {
        continue;
      }
      int available = 0;
      for (double cost : costs[row]) {
        if (cost > 0) {
          available++;
        }
      }
      if (available < 2) {
        continue;
      }
      Row datum = new Row(available, weight / totalQuantity);
      int group = commodityGroups == null ? 0 : commodityGroups[row];
      int offset = groupOffsets.get(group);
      int alternative = 0;
      for (int mode = 0; mode < modes; mode++) {
        if (costs[row][mode] > 0) {
          int time = shared ? 0 : mode;
          datum.costs[alternative] = costs[row][mode] / costUnit;
          datum.times[alternative] = durations[row][mode] / costUnit * scales[time];
          datum.quantities[alternative] = quantities[row][mode] / totalQuantity;
          datum.intercepts[alternative] = mode == reference ? -1
              : offset + (mode < reference ? mode : mode - 1);
          datum.timeParameters[alternative] = timeSlots[time];
          alternative++;
        }
      }
      rows.add(datum);
    }
    ForkJoinPool pool = parallel ? ForkJoinTask.getPool() : null;
    tasks = pool == null ? 1
        : Math.max(1, Math.min(pool.getParallelism(), rows.size() / (probit ? 512 : 8192)));
  }

  Fit fit(Map<Integer, LogCostChoiceEstimate> seed, double[] seedTimeValues, double lambda) {
    final double[] parameters = new double[lower.length];
    for (Map.Entry<Integer, Integer> group : groupOffsets.entrySet()) {
      final double[] constants = seed.get(group.getKey()).getIntercepts();
      final int offset = group.getValue();
      for (int mode = 0; mode < modes; mode++) {
        if (mode != reference) {
          parameters[offset + (mode < reference ? mode : mode - 1)] = constants[mode];
        }
      }
    }
    double slope = seed.values().iterator().next().getCostCoefficient();
    parameters[slopeIndex] = slope == 0 ? -0.5 : slope * Math.pow(costUnit, lambda);
    for (int time = 0; time < scales.length; time++) {
      if (timeSlots[time] >= 0) {
        parameters[timeSlots[time]] = Math.log1p(seedTimeValues[time] / scales[time]);
      }
    }
    parameters[lambdaIndex] = lambda;
    BoundedBfgs.Solution solution = BoundedBfgs.minimize(parameters, lower, upper, this::evaluate);
    if (solution == null || solution.parameters[slopeIndex] >= -1e-8) {
      return null;
    }
    double[] timeValues = new double[scales.length];
    for (int time = 0; time < timeValues.length; time++) {
      int column = timeSlots[time];
      if (column < 0 || solution.parameters[column] <= TIME_VALUE_TOLERANCE) {
        continue;
      }
      if (solution.parameters[column] >= MAX_LOG_TIME_VALUE - TIME_VALUE_TOLERANCE) {
        return null;
      }
      timeValues[time] = Math.expm1(solution.parameters[column]) * scales[time];
    }
    return new Fit(solution.parameters[lambdaIndex], timeValues, -solution.value.loss);
  }

  private BoundedBfgs.Value evaluate(double[] parameters) {
    if (tasks == 1) {
      return evaluateRange(parameters, 0, rows.size());
    }
    List<RecursiveTask<BoundedBfgs.Value>> batches = new ArrayList<>(tasks);
    for (int task = 0; task < tasks; task++) {
      final int from = (int) ((long) task * rows.size() / tasks);
      final int to = (int) ((long) (task + 1) * rows.size() / tasks);
      batches.add(new RecursiveTask<BoundedBfgs.Value>() {
        @Override
        protected BoundedBfgs.Value compute() {
          return evaluateRange(parameters, from, to);
        }
      });
    }
    ForkJoinTask.invokeAll(batches);
    BoundedBfgs.Value result = new BoundedBfgs.Value(parameters.length);
    for (RecursiveTask<BoundedBfgs.Value> batch : batches) {
      BoundedBfgs.Value value = batch.join();
      if (value == null) {
        return null;
      }
      result.add(value);
    }
    return result.isFinite() ? result : null;
  }

  private BoundedBfgs.Value evaluateRange(double[] parameters, int from, int to) {
    final double lambda = parameters[lambdaIndex];
    final double slope = parameters[slopeIndex];
    final BoundedBfgs.Value result = new BoundedBfgs.Value(parameters.length);
    final double[] scaledTimeValues = new double[parameters.length];
    final double[] timeDerivatives = new double[parameters.length];
    for (int column = slopeIndex + 1; column < lambdaIndex; column++) {
      // log(1 + time value / scale) keeps the optimizer well scaled while allowing an exact zero.
      scaledTimeValues[column] = Math.expm1(parameters[column]);
      timeDerivatives[column] = Math.exp(parameters[column]);
    }
    final double[][] utilitiesByCount = new double[modes + 1][];
    final double[] features = new double[modes];
    final double[] exponentGradient = new double[modes];
    final double[] timeGradient = new double[modes];
    final double[] utilityGradient = new double[modes];
    for (int index = from; index < to; index++) {
      checkCancellation(index - from);
      Row row = rows.get(index);
      int available = row.costs.length;
      double[] utility = utilitiesByCount[available];
      if (utility == null) {
        utility = new double[available];
        utilitiesByCount[available] = utility;
      }
      for (int i = 0; i < available; i++) {
        int time = row.timeParameters[i];
        double generalized = row.costs[i]
            + (time < 0 ? 0 : row.times[i] * scaledTimeValues[time]);
        double logCost = Math.log(generalized);
        double power = lambda * logCost;
        double difference = Math.expm1(power);
        features[i] = lambda == 0 ? logCost : difference / lambda;
        utility[i] = slope * features[i]
            + (row.intercepts[i] < 0 ? 0 : parameters[row.intercepts[i]]);
        if (!Double.isFinite(utility[i])) {
          return null;
        }
        double exponential = Math.exp(power);
        exponentGradient[i] = slope * logCost * logCost
            * exponentDerivative(power, exponential, difference);
        timeGradient[i] = time < 0 ? 0
            : slope * exponential / generalized * row.times[i] * timeDerivatives[time];
      }
      final double loss;
      if (probit) {
        try {
          loss = probitLoss(row, utility, utilityGradient);
        } catch (IllegalArgumentException | IllegalStateException numericalFailure) {
          return null;
        }
      } else {
        loss = logitLoss(row, utility, utilityGradient);
      }
      result.loss += loss;
      for (int i = 0; i < available; i++) {
        final double gradient = utilityGradient[i];
        if (row.intercepts[i] >= 0) {
          result.gradient[row.intercepts[i]] += gradient;
        }
        if (row.timeParameters[i] >= 0) {
          result.gradient[row.timeParameters[i]] += gradient * timeGradient[i];
        }
        result.gradient[slopeIndex] += gradient * features[i];
        result.gradient[lambdaIndex] += gradient * exponentGradient[i];
      }
    }
    return result.isFinite() ? result : null;
  }

  /** Derivative of Box–Cox with respect to lambda, divided by log(x) squared. */
  private static double exponentDerivative(double power, double exponential, double difference) {
    if (Math.abs(power) < 1e-3) {
      return 0.5 + power * (1.0 / 3 + power * (1.0 / 8 + power / 30));
    }
    return (power * exponential - difference) / (power * power);
  }

  private static double logitLoss(Row row, double[] utilities, double[] gradient) {
    double largest = Double.NEGATIVE_INFINITY;
    for (double utility : utilities) {
      largest = Math.max(largest, utility);
    }
    double denominator = 0;
    for (int i = 0; i < utilities.length; i++) {
      gradient[i] = Math.exp(utilities[i] - largest);
      denominator += gradient[i];
    }
    double logDenominator = Math.log(denominator);
    double loss = 0;
    for (int i = 0; i < utilities.length; i++) {
      gradient[i] = row.weight * (gradient[i] / denominator) - row.quantities[i];
      if (row.quantities[i] > 0) {
        loss += row.quantities[i] * ((largest - utilities[i]) + logDenominator);
      }
    }
    return loss;
  }

  private static double probitLoss(Row row, double[] utilities, double[] gradient) {
    Arrays.fill(gradient, 0, utilities.length, 0);
    double loss = 0;
    for (int choice = 0; choice < utilities.length; choice++) {
      final double quantity = row.quantities[choice];
      if (quantity > 0) {
        ProbitProbabilities.Evaluation probability =
            ProbitProbabilities.evaluate(utilities, choice);
        loss -= quantity * probability.logProbability;
        for (int i = 0; i < utilities.length; i++) {
          gradient[i] -= quantity * probability.score[i];
        }
      }
    }
    return loss;
  }

  private void checkCancellation(int row) {
    if (row % 256 == 0
        && (Thread.currentThread().isInterrupted() || !proceed.getAsBoolean())) {
      throw new CancellationException("Modal estimation canceled");
    }
  }

  static final class Fit {
    final double lambda;
    final double[] timeValues;
    final double score;

    Fit(double lambda, double[] timeValues, double score) {
      this.lambda = lambda;
      this.timeValues = timeValues;
      this.score = score;
    }
  }

  private static final class Row {
    final double[] costs;
    final double[] times;
    final double[] quantities;
    final int[] intercepts;
    final int[] timeParameters;
    final double weight;

    Row(int modes, double weight) {
      costs = new double[modes];
      times = new double[modes];
      quantities = new double[modes];
      intercepts = new int[modes];
      timeParameters = new int[modes];
      this.weight = weight;
    }
  }
}
