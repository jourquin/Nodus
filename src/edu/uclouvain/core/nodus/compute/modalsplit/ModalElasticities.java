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

import java.util.Arrays;
import java.util.Properties;

/** Point elasticities of predicted modal quantities on the routed calibration sample. */
final class ModalElasticities {
  /** Rows identify responding modes, columns identify modes whose attribute changes. */
  static final class Result {
    private final double[] quantities;
    private final boolean[] available;
    private final double[][] costs;
    private final double[][] times;

    Result(int modes) {
      quantities = new double[modes];
      available = new boolean[modes];
      costs = new double[modes][modes];
      times = new double[modes][modes];
    }

    void add(Result group) {
      for (int i = 0; i < quantities.length; i++) {
        quantities[i] += group.quantities[i];
        available[i] |= group.available[i];
        for (int j = 0; j < quantities.length; j++) {
          costs[i][j] += group.costs[i][j];
          times[i][j] += group.times[i][j];
        }
      }
    }

    double elasticity(int response, int changed, boolean time) {
      if (!available[changed] || !(quantities[response] > 0)) {
        return Double.NaN;
      }
      return (time ? times : costs)[response][changed] / quantities[response];
    }
  }

  private final int[] modes;
  private final LogCostChoiceEstimate estimate;
  private final ModalUtility utility;
  private final boolean proportional;
  private final double[] estimatedVot;
  private final ExogenousVot.Separate separateVot;
  private final Properties pivots;
  private final double pivotMaxAbs;
  private final double[] utilities;
  private final int[] activeModes;
  private final double[] costEffects;
  private final double[] timeEffects;
  private final double[][] probitLogScores;
  final Result result;

  ModalElasticities(int[] modes, LogCostChoiceEstimate estimate, boolean probit, Properties pivots,
      double pivotMaxAbs) {
    this.modes = modes;
    this.estimate = estimate;
    this.pivots = pivots;
    this.pivotMaxAbs = pivotMaxAbs;
    utility = new ModalUtility(estimate);
    proportional = estimate instanceof ProportionalEstimator.Result;
    estimatedVot = estimate instanceof GeneralizedCostEstimate generalized
        ? generalized.getTimeValues() : new double[0];
    separateVot = estimate instanceof ExogenousVot.SeparateEstimate separate
        ? separate.specification : null;
    utilities = new double[modes.length];
    activeModes = new int[modes.length];
    costEffects = new double[modes.length];
    timeEffects = new double[modes.length];
    probitLogScores = probit ? new double[modes.length][modes.length] : null;
    result = new Result(modes.length);
  }

  /**
   * Accumulates quantity derivatives for one OD/class. Original monetary costs are needed only
   * when fixed VOT has already been added to the costs used by the fitter.
   */
  void add(ModalPivotEstimator.Row row, double[] monetaryCosts, double quantity) {
    utility.evaluate(row.costs, row.times, row.fixedRates, utilities);
    int count = 0;
    for (int mode = 0; mode < modes.length; mode++) {
      if (row.costs[mode] > 0 && Double.isFinite(row.costs[mode])) {
        activeModes[count++] = mode;
        result.available[mode] = true;
      }
    }
    if (count < 2) {
      if (count == 1) {
        result.quantities[activeModes[0]] += quantity;
      }
      return;
    }
    for (int active = 0; active < count; active++) {
      int mode = activeModes[active];
      double pivot = pivots == null ? 0 : ModalParameterTable.pivot(pivots, modes[mode],
          row.origin, row.destination, row.group, pivotMaxAbs);
      utilities[active] = utilities[mode] + pivot;
      attributeEffects(row, monetaryCosts, mode, active);
    }
    double[] activeUtilities = count == modes.length ? utilities : Arrays.copyOf(utilities, count);
    double[] probability = probitLogScores == null ? MultinomialLogit.softmax(activeUtilities)
        : ProbitProbabilities.probabilities(activeUtilities, probitLogScores);
    for (int i = 0; i < count; i++) {
      int response = activeModes[i];
      double predicted = quantity * probability[i];
      result.quantities[response] += predicted;
      if (predicted == 0) {
        continue;
      }
      for (int j = 0; j < count; j++) {
        int changed = activeModes[j];
        double score = probitLogScores == null ? ((i == j ? 1 : 0) - probability[j])
            : probitLogScores[i][j];
        if (score != 0) {
          double flowDerivative = predicted * score;
          result.costs[response][changed] += flowDerivative * costEffects[j];
          result.times[response][changed] += flowDerivative * timeEffects[j];
        }
      }
    }
  }

  /** Derivatives of one alternative's utility with respect to the log of each input. */
  private void attributeEffects(ModalPivotEstimator.Row row, double[] monetaryCosts, int mode,
      int active) {
    double duration = row.times == null ? 0 : row.times[mode];
    double fixedRate = row.fixedRates == null ? 0 : row.fixedRates[mode];
    double costInput = row.costs[mode];
    double monetaryCost = monetaryCosts == null ? costInput : monetaryCosts[mode];
    double timeCharge = 0;
    if (estimatedVot.length != 0) {
      timeCharge = estimatedVot[estimatedVot.length == 1 ? 0 : mode] * duration;
      costInput += timeCharge;
    } else if (monetaryCosts != null) {
      timeCharge = fixedRate * duration;
    }

    boolean logCost = estimate.isLogCost();
    Double costLambda = estimate.getCostLambda();
    double coefficient = utility.costCoefficient(mode);
    if (proportional) {
      coefficient /= ModalTransform.apply(costInput, logCost, costLambda);
    }
    double scale = coefficient == 0 ? 0
        : coefficient * ModalTransform.logDerivative(costInput, logCost, costLambda);
    costEffects[active] = scale * (monetaryCost / costInput);
    if (timeCharge != 0) {
      timeEffects[active] = scale * (timeCharge / costInput);
    } else if (separateVot != null && fixedRate != 0 && coefficient != 0) {
      timeEffects[active] = coefficient * separateVot.timeLogDerivative(duration, fixedRate);
    } else if (estimate.hasTransitTime() && utility.timeCoefficient(mode) != 0) {
      timeEffects[active] = utility.timeCoefficient(mode) * ModalTransform.logDerivative(
          duration, estimate.isLogTransitTime(), estimate.getTimeLambda());
    } else {
      timeEffects[active] = 0;
    }
  }
}
