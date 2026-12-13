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

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Logit or probit utility with a common slope on transformed generalized cost. */
final class GeneralizedCostEstimate extends LogCostChoiceEstimate {
  static final String TIME_VALUE = "generalizedTimeValue.";
  private static final int GRID_INTERVALS = 16;
  private static final double PROFILE_TOLERANCE = 1e-13;
  private static final double WEIGHT_TOLERANCE = 1e-6;
  private static final double MIN_COST_WEIGHT = 1e-8;
  private static final int MAX_CACHED_TRIALS = 4096;

  private final String method;
  private final double[] timeValues;
  private final boolean[] informativeTimes;
  final double costsOnlyLikelihood;

  private GeneralizedCostEstimate(LogCostChoiceEstimate fit, boolean probit, double[] timeValues,
      boolean[] informativeTimes, double costsOnlyLikelihood) {
    super(fit);
    method = probit ? "MNP" : "MNL";
    this.timeValues = timeValues;
    this.informativeTimes = informativeTimes;
    this.costsOnlyLikelihood = costsOnlyLikelihood;
  }

  static GeneralizedCostEstimate estimate(
      double[][] costs, double[][] durations, double[][] quantities, int reference,
      BooleanSupplier proceed, boolean probit, boolean conditionalTime, ModalTransform transform,
      int boxCoxLimit) {
    return estimate(costs, durations, quantities, reference, proceed, probit, conditionalTime,
        transform, boxCoxLimit, false);
  }

  static GeneralizedCostEstimate estimate(
      double[][] costs, double[][] durations, double[][] quantities, int reference,
      BooleanSupplier proceed, boolean probit, boolean conditionalTime, ModalTransform transform,
      int boxCoxLimit, boolean parallel) {
    Profile profile = new Profile(costs, durations, quantities, reference, proceed, probit,
        conditionalTime, transform, boxCoxLimit, parallel);
    int[] timeIndices = IntStream.range(0, profile.scales.length)
        .filter(i -> profile.informativeTimes[i]).toArray();
    int[] active = transform == ModalTransform.BOX_COX
        ? IntStream.concat(Arrays.stream(timeIndices), IntStream.of(profile.scales.length))
            .toArray()
        : timeIndices;
    Point best = profile.alongDiagonal(timeIndices, 0, 0.5);
    // At each starting exponent, explore a common normalized time weight before joint refinement.
    double[] startingExponents = transform == ModalTransform.BOX_COX
        ? new double[] {0.5, 0.25, 0.75, 0, 1} : new double[] {0.5};
    Point[] startingPoints = new Point[startingExponents.length];
    int lastStep = timeIndices.length == 0 ? 0 : GRID_INTERVALS;
    for (int i = 0; i < startingExponents.length; i++) {
      double exponent = startingExponents[i];
      Point seed = i == 0 ? best : profile.alongDiagonal(timeIndices, 0, exponent);
      for (int step = 1; step <= lastStep; step++) {
        seed = better(seed,
            profile.alongDiagonal(timeIndices, (double) step / GRID_INTERVALS, exponent));
      }
      startingPoints[i] = seed;
      best = better(best, seed);
    }
    if (!Double.isFinite(best.score)) {
      throw new IllegalStateException(
          "Cannot identify a generalized-cost model for these observations");
    }
    if (active.length > 0) {
      best = active.length == 1
          ? refineOne(profile, best, active[0]) : refineMany(profile, best, active);
    }
    if (transform == ModalTransform.BOX_COX && timeIndices.length > 1
        && nearBound(best, timeIndices)) {
      // Try other exponents when clipping can trap the joint search at a zero or time-only weight.
      Point firstFit = best;
      for (Point seed : startingPoints) {
        if (Double.isFinite(seed.score)
            && Math.abs(seed.weights[profile.scales.length]
                - firstFit.weights[profile.scales.length])
                >= 0.125) {
          for (int i : timeIndices) {
            seed = better(better(seed, profile.withWeight(seed, i, 0)),
                profile.withWeight(seed, i, 0.875));
          }
          best = better(best, refineMany(profile, seed, active));
        }
      }
    }
    double[] zeros = new double[profile.scales.length];
    Double lambda = profile.lambda(best.weights);
    LogCostChoiceEstimate baseline = profile.fit(zeros, lambda, true, null);
    double costsOnlyLikelihood = baseline == null ? Double.NaN : baseline.getLogLikelihood();
    LogCostChoiceEstimate normalizedFit = profile.fit(best.weights, lambda, false, null);
    if (normalizedFit == null) {
      throw new IllegalStateException("Cannot refit the selected generalized-cost model");
    }
    if (normalizedFit.hasNonNegativeCost()) {
      return new GeneralizedCostEstimate(normalizedFit, probit, zeros, profile.informativeTimes,
          costsOnlyLikelihood);
    }
    double[] timeValues = new double[zeros.length];
    for (int i : timeIndices) {
      double weight = best.weights[i];
      if (weight == 1 || (!conditionalTime && transform != ModalTransform.LOG
          && 1 - weight <= MIN_COST_WEIGHT)) {
        throw new IllegalStateException(
            "The generalized-cost fit favors the time-only limit."
                + " No finite value of time was found");
      }
      timeValues[i] = weight / (1 - weight) * profile.scales[i];
      if (!Double.isFinite(timeValues[i])) {
        throw new IllegalStateException("The fitted value of time exceeds the numeric range");
      }
    }
    // Undo the profiling scale so the fitted coefficients and covariance use the original units.
    LogCostChoiceEstimate fit = Arrays.equals(timeValues, zeros) ? baseline
        : profile.fit(timeValues, lambda, true, null);
    if (fit == null) {
      throw new IllegalStateException(
          "Cannot fit the generalized-cost model in the selected units");
    }
    return new GeneralizedCostEstimate(fit, probit, timeValues, profile.informativeTimes,
        costsOnlyLikelihood);
  }

  private static Point refineOne(Profile profile, Point best, int index) {
    double gridStep = index < profile.scales.length ? 1.0 / GRID_INTERVALS : 0.25;
    double lower = Math.max(0, best.weights[index] - gridStep);
    double upper = Math.min(1, best.weights[index] + gridStep);
    double ratio = (Math.sqrt(5) - 1) / 2;
    Point left = profile.withWeight(best, index, upper - ratio * (upper - lower));
    Point right = profile.withWeight(best, index, lower + ratio * (upper - lower));
    for (int step = 0; step < 32; step++) {
      best = better(better(best, left), right);
      if (left.score < right.score) {
        lower = left.weights[index];
        left = right;
        right = profile.withWeight(best, index, lower + ratio * (upper - lower));
      } else {
        upper = right.weights[index];
        right = left;
        left = profile.withWeight(best, index, upper - ratio * (upper - lower));
      }
    }
    return best;
  }

  /** Refines all identifiable weights jointly with a box-constrained Nelder–Mead simplex. */
  private static Point refineMany(Profile profile, Point best, int[] active) {
    best = checkBounds(profile, simplexSearch(profile, best, active, 0.25), active);
    // A clipped simplex can collapse onto a face before the optimum on that face is reached.
    // Rebuild it inward from the best point to let every bound parameter move again.
    if (nearBound(best, active)) {
      best = checkBounds(profile, simplexSearch(profile, best, active, 0.0625), active);
      double[] weights = best.weights;
      int[] interior = Arrays.stream(active)
          .filter(i -> weights[i] > WEIGHT_TOLERANCE && weights[i] < 1 - WEIGHT_TOLERANCE)
          .toArray();
      if (interior.length > 0 && interior.length < active.length) {
        best = simplexSearch(profile, best, interior, 0.0625);
      }
    }
    return checkBounds(profile, best, active);
  }

  private static boolean nearBound(Point point, int[] active) {
    for (int i : active) {
      if (point.weights[i] < WEIGHT_TOLERANCE || point.weights[i] > 1 - WEIGHT_TOLERANCE) {
        return true;
      }
    }
    return false;
  }

  private static Point checkBounds(Profile profile, Point best, int[] active) {
    // Preserve exact bound estimates when a nearby numerical solution is equivalent.
    for (int index : active) {
      Point lower = profile.withWeight(best, index, 0);
      if (index < profile.scales.length && lower.score >= best.score - PROFILE_TOLERANCE) {
        best = lower;
      } else {
        best = better(best, lower);
      }
      best = better(best, profile.withWeight(best, index, 1));
    }
    return best;
  }

  private static Point simplexSearch(Profile profile, Point best, int[] active, double step) {
    Point[] simplex = new Point[active.length + 1];
    simplex[0] = best;
    for (int i = 0; i < active.length; i++) {
      int index = active[i];
      double current = best.weights[index];
      simplex[i + 1] = profile.withWeight(best, index,
          current + (current > 1 - step ? -step : step));
    }
    Comparator<Point> higherScoreFirst = Comparator.comparingDouble((Point point) -> point.score)
        .reversed();
    int last = simplex.length - 1;
    for (int iteration = 0; iteration < 120 * active.length; iteration++) {
      Arrays.sort(simplex, higherScoreFirst);
      best = better(best, simplex[0]);
      Point worst = simplex[last];
      double[] center = simplex[0].weights.clone();
      double spread = 0;
      for (int index : active) {
        center[index] = 0;
        for (int vertex = 0; vertex < last; vertex++) {
          center[index] += simplex[vertex].weights[index] / last;
        }
        for (Point point : simplex) {
          spread = Math.max(spread, Math.abs(point.weights[index] - simplex[0].weights[index]));
        }
      }
      if (spread < WEIGHT_TOLERANCE || simplex[0].score - worst.score <= PROFILE_TOLERANCE / 10) {
        break;
      }
      Point reflected = profile.move(center, worst.weights, -1);
      if (reflected.score > simplex[0].score) {
        simplex[last] = better(reflected, profile.move(center, worst.weights, -2));
      } else if (reflected.score > simplex[last - 1].score) {
        simplex[last] = reflected;
      } else {
        Point anchor = reflected.score > worst.score ? reflected : worst;
        Point contracted = profile.move(center, anchor.weights, 0.5);
        if (contracted.score > anchor.score) {
          simplex[last] = contracted;
        } else {
          for (int vertex = 1; vertex <= last; vertex++) {
            simplex[vertex] = profile.move(simplex[0].weights, simplex[vertex].weights, 0.5);
          }
        }
      }
    }
    for (Point point : simplex) {
      best = better(best, point);
    }
    return best;
  }

  private static Point better(Point best, Point candidate) {
    return candidate.score > best.score + PROFILE_TOLERANCE ? candidate : best;
  }

  private static double score(LogCostChoiceEstimate fit) {
    return fit == null ? Double.NEGATIVE_INFINITY : fit.getLogLikelihood() / fit.getTotalQuantity();
  }

  static Double savedTimeValue(Properties properties, String key) {
    String value = properties.getProperty(key);
    if (value == null) {
      return null;
    }
    try {
      double timeValue = Double.parseDouble(value);
      if (Double.isFinite(timeValue) && timeValue >= 0) {
        return timeValue;
      }
    } catch (NumberFormatException ignored) {
      // Report the offending property below.
    }
    throw new IllegalArgumentException("Invalid generalized-cost value of time: " + key);
  }

  static double cost(double monetaryCost, double duration, double valueOfTime) {
    double generalized = monetaryCost + valueOfTime * duration;
    if (!Double.isFinite(generalized) || generalized <= 0
        || !Double.isFinite(duration) || duration < 0) {
      throw new IllegalArgumentException(
          "Generalized cost requires positive finite costs and nonnegative finite travel times");
    }
    return generalized;
  }

  boolean isTimeValueShared() {
    return timeValues.length == 1;
  }

  double[] getTimeValues() {
    return timeValues.clone();
  }

  boolean isTimeValueIdentified(int index) {
    return !hasNonNegativeCost() && informativeTimes[index];
  }

  boolean hasNonPositiveTimeValue() {
    return Arrays.stream(timeValues).anyMatch(value -> value <= 0);
  }

  String coefficientLabel() {
    return getCostLambda() != null ? "Box–Cox generalized cost"
        : isLogCost() ? "Log-generalized-cost" : "Generalized cost";
  }

  @Override
  double costFeature(double monetaryCost, double duration, int mode) {
    return ModalTransform.apply(
        cost(monetaryCost, duration, timeValues[isTimeValueShared() ? 0 : mode]),
        isLogCost(), getCostLambda());
  }

  @Override
  public String toCostFileEntries(int[] modeIds, int group) {
    StringBuilder entries = new StringBuilder(super.toCostFileEntries(modeIds, group));
    String prefix = ModalParameterTable.modelPrefix(method) + TIME_VALUE;
    for (int i = 0; i < timeValues.length; i++) {
      entries.append(prefix);
      if (!isTimeValueShared()) {
        entries.append(modeIds[i]).append('.');
      }
      entries.append(group).append(" = ").append(timeValues[i]).append('\n');
    }
    return entries.toString();
  }

  private static final class Point {
    final double[] weights;
    final double score;

    Point(double[] weights, LogCostChoiceEstimate fit) {
      this.weights = weights;
      this.score = score(fit);
    }
  }

  private static final class Profile {
    final double[][] costs;
    final double[][] durations;
    final double[][] quantities;
    final int reference;
    final BooleanSupplier proceed;
    final boolean probit;
    final boolean shared;
    final ModalTransform transform;
    final int lambdaLimit;
    final boolean parallel;
    final double[] scales;
    final boolean[] informativeTimes;
    final double[][] weightedCosts;
    final Map<List<Double>, Point> sampled = new HashMap<>();
    private double[] previousWeights;
    private LogCostChoiceEstimator.WarmStart previousFit;

    Profile(double[][] costs, double[][] durations, double[][] quantities, int reference,
        BooleanSupplier proceed, boolean probit, boolean shared, ModalTransform transform,
        int lambdaLimit, boolean parallel) {
      this.costs = costs;
      this.durations = durations;
      this.quantities = quantities;
      this.reference = reference;
      this.proceed = proceed;
      this.probit = probit;
      this.shared = shared;
      this.transform = transform;
      this.lambdaLimit = lambdaLimit;
      this.parallel = parallel;
      int modes = costs[0].length;
      scales = new double[shared ? 1 : modes];
      informativeTimes = new boolean[scales.length];
      double[] logRatios = new double[scales.length];
      int[] observations = new int[scales.length];
      double[] firstLogRatio = new double[modes];
      Arrays.fill(firstLogRatio, Double.NaN);
      double[] firstCost = new double[modes];
      double[] firstDuration = new double[modes];
      boolean[] positiveTime = new boolean[modes];
      boolean[] varyingCost = new boolean[modes];
      boolean[] varyingTime = new boolean[modes];
      boolean[] varyingRatio = new boolean[modes];
      weightedCosts = new double[costs.length][modes];
      for (int row = 0; row < costs.length; row++) {
        checkCancellation(row);
        int available = 0;
        double total = 0;
        for (int mode = 0; mode < modes; mode++) {
          available += costs[row][mode] > 0 ? 1 : 0;
          total += quantities[row][mode];
        }
        for (int mode = 0; mode < modes; mode++) {
          if (!(costs[row][mode] > 0)) {
            continue;
          }
          double time = durations[row][mode];
          if (!Double.isFinite(time) || time < 0) {
            throw new IllegalArgumentException("Invalid route duration at OD row " + row);
          }
          if (available < 2 || total == 0) {
            continue;
          }
          int index = shared ? 0 : mode;
          double logRatio = Math.log(costs[row][mode]) - Math.log(time);
          if (Double.isNaN(firstLogRatio[mode])) {
            firstLogRatio[mode] = logRatio;
            firstCost[mode] = costs[row][mode];
            firstDuration[mode] = time;
          } else {
            varyingRatio[mode] |= Math.abs(logRatio - firstLogRatio[mode]) > 1e-12;
            varyingCost[mode] |= costs[row][mode] != firstCost[mode];
            varyingTime[mode] |= time != firstDuration[mode];
          }
          if (time > 0) {
            positiveTime[mode] = true;
            logRatios[index] += logRatio;
            observations[index]++;
          }
        }
      }
      for (int mode = 0; mode < modes; mode++) {
        informativeTimes[shared ? 0 : mode] |= transform == ModalTransform.LOG ? varyingRatio[mode]
            : transform == ModalTransform.NONE ? varyingTime[mode]
            : positiveTime[mode] && (varyingTime[mode] || varyingCost[mode]);
      }
      for (int i = 0; i < scales.length; i++) {
        scales[i] = observations[i] == 0 ? 1 : Math.exp(logRatios[i] / observations[i]);
        if (!Double.isFinite(scales[i]) || scales[i] <= 0) {
          throw new IllegalArgumentException("Cost and time cannot be put on comparable scales");
        }
      }
    }

    Point alongDiagonal(int[] active, double weight, double exponent) {
      double[] weights = new double[scales.length + (transform == ModalTransform.BOX_COX ? 1 : 0)];
      if (transform == ModalTransform.BOX_COX) {
        weights[scales.length] = exponent;
      }
      for (int i : active) {
        weights[i] = weight;
      }
      return evaluate(weights);
    }

    Point withWeight(Point point, int index, double weight) {
      double[] weights = point.weights.clone();
      weights[index] = weight;
      return evaluate(weights);
    }

    Point move(double[] origin, double[] target, double factor) {
      double[] weights = new double[origin.length];
      for (int i = 0; i < weights.length; i++) {
        weights[i] = Math.max(0, Math.min(1, origin[i] + factor * (target[i] - origin[i])));
      }
      return evaluate(weights);
    }

    private Point evaluate(double[] weights) {
      checkCancellation(0);
      List<Double> key = Arrays.stream(weights).boxed().collect(Collectors.toList());
      if (sampled.size() >= MAX_CACHED_TRIALS) {
        sampled.clear();
      }
      return sampled.computeIfAbsent(key, unused -> evaluateNewPoint(weights));
    }

    private Point evaluateNewPoint(double[] weights) {
      boolean nearby = previousWeights != null;
      if (nearby) {
        for (int i = 0; i < weights.length; i++) {
          nearby &= Math.abs(weights[i] - previousWeights[i]) <= 0.125;
        }
      }
      Double lambda = lambda(weights);
      LogCostChoiceEstimator.WarmStart start =
          nearby ? previousFit : new LogCostChoiceEstimator.WarmStart();
      LogCostChoiceEstimate fit = fit(weights, lambda, false, start);
      if (fit == null && nearby) {
        // A poor starting point must not discard a trial that fits from the default parameters.
        start = new LogCostChoiceEstimator.WarmStart();
        fit = fit(weights, lambda, false, start);
      }
      if (fit != null) {
        previousWeights = weights;
        previousFit = start;
      }
      return new Point(weights, fit);
    }

    Double lambda(double[] weights) {
      return transform == ModalTransform.BOX_COX
          ? (2 * weights[scales.length] - 1) * lambdaLimit : null;
    }

    LogCostChoiceEstimate fit(double[] weights, Double lambda, boolean inOriginalUnits,
        LogCostChoiceEstimator.WarmStart start) {
      boolean log = transform == ModalTransform.LOG;
      // Only a common rescaling preserves a common slope for the power (including raw) model.
      // Logarithms can also absorb a separate scale in each modal intercept.
      boolean normalize = !inOriginalUnits && (shared || log);
      double[] coefficients = new double[scales.length];
      for (int i = 0; i < scales.length; i++) {
        double weight = weights[i];
        coefficients[i] = inOriginalUnits ? weight : normalize ? weight * scales[i]
            : weight * scales[i] / Math.max(1 - weight, MIN_COST_WEIGHT);
      }
      for (int row = 0; row < costs.length; row++) {
        checkCancellation(row);
        for (int mode = 0; mode < costs[row].length; mode++) {
          double cost = costs[row][mode];
          if (!(cost > 0)) {
            weightedCosts[row][mode] = cost;
            continue;
          }
          int index = shared ? 0 : mode;
          double duration = durations[row][mode];
          double value = (normalize ? (1 - weights[index]) * cost : cost)
              + coefficients[index] * duration;
          if (!Double.isFinite(value) || value <= 0) {
            return null;
          }
          weightedCosts[row][mode] = value;
        }
      }
      try {
        return LogCostChoiceEstimator.estimate(weightedCosts, null, quantities, reference, proceed,
            probit, true, log, false, false, lambda, null, parallel, start);
      } catch (CancellationException cancelled) {
        throw cancelled;
      } catch (IllegalStateException unavailableFit) {
        return null;
      }
    }

    private void checkCancellation(int row) {
      if (row % 256 == 0
          && (Thread.currentThread().isInterrupted() || !proceed.getAsBoolean())) {
        throw new CancellationException("Modal estimation canceled");
      }
    }
  }
}
