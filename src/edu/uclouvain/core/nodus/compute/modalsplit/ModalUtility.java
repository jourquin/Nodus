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

/** Evaluates fitted utilities over the same choice set used for calibration. */
final class ModalUtility {
  private final LogCostChoiceEstimate estimate;
  private final double[] intercepts;
  private final double[] costCoefficients;
  private final double[] timeCoefficients;

  ModalUtility(LogCostChoiceEstimate estimate) {
    this.estimate = estimate;
    intercepts = estimate.getIntercepts();
    costCoefficients = estimate.getCostCoefficients();
    timeCoefficients = estimate.getTimeCoefficients();
  }

  double costCoefficient(int mode) {
    return costCoefficients[mode];
  }

  double timeCoefficient(int mode) {
    return timeCoefficients[timeCoefficients.length == 1 ? 0 : mode];
  }

  void evaluate(double[] costs, double[] times, double[] fixedRates, double[] utilities) {
    double baseCost = 0;
    double baseTime = 0;
    boolean first = true;
    for (int mode = 0; mode < intercepts.length; mode++) {
      if (!Double.isFinite(costs[mode]) || costs[mode] <= 0) {
        utilities[mode] = Double.NEGATIVE_INFINITY;
        continue;
      }
      double duration = times == null ? 0 : times[mode];
      double cost = estimate.costFeature(costs[mode], duration, mode,
          fixedRates == null ? 0 : fixedRates[mode]);
      double time = estimate.hasTransitTime() ? LogCostChoiceEstimate.timeFeature(
          duration, estimate.isLogTransitTime(), estimate.getTimeLambda()) : 0;
      if (first) {
        baseCost = estimate.isConditional() ? cost : 0;
        baseTime = estimate.isConditionalTime() ? time : 0;
        first = false;
      }
      utilities[mode] = intercepts[mode] + costCoefficient(mode) * (cost - baseCost);
      if (estimate.hasTransitTime()) {
        utilities[mode] += timeCoefficient(mode) * (time - baseTime);
      }
    }
  }
}
