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

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.ToDoubleFunction;

/** Maximizes the profiled likelihood over the selected Box–Cox exponents. */
final class BoxCoxProfile<T> {
  static final int MIN_LIMIT = 2;
  static final int DEFAULT_LIMIT = 4;
  static final int MAX_LIMIT = 6;
  private static final double RESOLUTION = 1e-4;
  private static final int MAX_REFINEMENTS = 256;
  private static final double LIKELIHOOD_TOLERANCE = 1e-14;
  private static final double WARM_START_DISTANCE = 0.25;

  /** Fits coefficients at fixed exponents, optionally starting from a nearby solution. */
  @FunctionalInterface
  interface TrialFit<T> {
    T apply(Double cost, Double time, LogCostChoiceEstimator.WarmStart start);
  }

  private final TrialFit<T> fit;
  private final ToDoubleFunction<T> likelihood;
  private final boolean costs;
  private final boolean times;
  private final int limit;
  private final Map<Double, Set<Double>> sampled = new HashMap<>();
  private Candidate<T> best;
  private LogCostChoiceEstimator.WarmStart previousFit;
  private double previousCost;
  private double previousTime;
  private IllegalStateException failure;

  private BoxCoxProfile(boolean costs, boolean times, int limit,
      TrialFit<T> fit, ToDoubleFunction<T> likelihood) {
    this.costs = costs;
    this.times = times;
    this.limit = validateLimit(limit);
    this.fit = fit;
    this.likelihood = likelihood;
  }

  static LogCostChoiceEstimate estimate(boolean costs, boolean times,
      BiFunction<Double, Double, LogCostChoiceEstimate> fit) {
    return estimate(costs, times, DEFAULT_LIMIT, fit);
  }

  static LogCostChoiceEstimate estimate(boolean costs, boolean times, int limit,
      BiFunction<Double, Double, LogCostChoiceEstimate> fit) {
    return estimate(costs, times, limit, fit,
        result -> result.getLogLikelihood() / result.getTotalQuantity());
  }

  static <T> T estimate(boolean costs, boolean times, int limit,
      BiFunction<Double, Double, T> fit, ToDoubleFunction<T> likelihood) {
    return estimate(costs, times, limit, (cost, time, start) -> fit.apply(cost, time), likelihood);
  }

  static <T> T estimate(boolean costs, boolean times, int limit,
      TrialFit<T> fit, ToDoubleFunction<T> likelihood) {
    return costs || times
        ? new BoxCoxProfile<>(costs, times, limit, fit, likelihood).search()
        : fit.apply(null, null, null);
  }

  static int validateLimit(int limit) {
    if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
      throw new IllegalArgumentException("The Box–Cox search limit must be between "
          + MIN_LIMIT + " and " + MAX_LIMIT);
    }
    return limit;
  }

  private T search() {
    double[] grid = {0, -limit / 2.0, limit / 2.0, -limit, limit};
    double[] fixed = {0};
    for (double cost : costs ? grid : fixed) {
      for (double time : times ? grid : fixed) {
        evaluate(cost, time);
      }
    }
    if (best == null) {
      throw failure;
    }

    // Explore the neighboring points jointly, then halve the step around the best point.
    double step = limit / 4.0;
    for (int iteration = 0; step >= RESOLUTION && iteration < MAX_REFINEMENTS; iteration++) {
      Candidate<T> center = best;
      for (int cost = costs ? -1 : 0; cost <= (costs ? 1 : 0); cost++) {
        for (int time = times ? -1 : 0; time <= (times ? 1 : 0); time++) {
          evaluate(clip(center.cost + cost * step), clip(center.time + time * step));
        }
      }
      if (center == best) {
        step /= 2;
      }
    }
    if (step >= RESOLUTION) {
      throw new IllegalStateException(
          "Box–Cox profile did not converge; check model identification");
    }
    return best.estimate;
  }

  private double clip(double value) {
    return Math.max(-limit, Math.min(limit, value));
  }

  private void evaluate(double cost, double time) {
    if (!sampled.computeIfAbsent(cost, key -> new HashSet<>()).add(time)) {
      return;
    }
    T result;
    try {
      result = fitCandidate(cost, time);
    } catch (java.util.concurrent.CancellationException cancelled) {
      throw cancelled;
    } catch (IllegalStateException numericalFailure) {
      // Other exponents can identify a model even if this one gives collinear features.
      failure = numericalFailure;
      return;
    }
    double score = likelihood.applyAsDouble(result);
    if (best == null || score > best.score + LIKELIHOOD_TOLERANCE) {
      best = new Candidate<>(cost, time, score, result);
    }
  }

  private T fitCandidate(double cost, double time) {
    final Double costExponent = costs ? cost : null;
    final Double timeExponent = times ? time : null;
    if (previousFit != null && Math.abs(cost - previousCost) <= WARM_START_DISTANCE
        && Math.abs(time - previousTime) <= WARM_START_DISTANCE) {
      try {
        return rememberFit(cost, time, previousFit, fit.apply(costExponent, timeExponent,
            previousFit));
      } catch (java.util.concurrent.CancellationException cancelled) {
        throw cancelled;
      } catch (IllegalArgumentException | IllegalStateException numericalFailure) {
        // A poor seed must not exclude a candidate that can be fitted from scratch.
        previousFit = null;
      }
    }
    LogCostChoiceEstimator.WarmStart fresh = new LogCostChoiceEstimator.WarmStart();
    return rememberFit(cost, time, fresh, fit.apply(costExponent, timeExponent, fresh));
  }

  private T rememberFit(double cost, double time, LogCostChoiceEstimator.WarmStart start, T fit) {
    previousCost = cost;
    previousTime = time;
    previousFit = start.hasParameters() ? start : null;
    return fit;
  }

  private static final class Candidate<T> {
    final double cost;
    final double time;
    final double score;
    final T estimate;

    Candidate(double cost, double time, double score, T estimate) {
      this.cost = cost;
      this.time = time;
      this.score = score;
      this.estimate = estimate;
    }
  }
}
