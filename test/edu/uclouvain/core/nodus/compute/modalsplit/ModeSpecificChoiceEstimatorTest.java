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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class ModeSpecificChoiceEstimatorTest {
  private static final double[][] COSTS = {
    {10, 20, 30},
    {30, 15, 25},
    {20, 35, 12},
    {8, 12, 18},
    {50, 25, 15},
    {18, 14, 22},
    {1, Double.NaN, 2},
    {0, 1, 3},
    {2, 3, -1}
  };

  @Test
  void recoversIndependentBinaryLogitAndProbitExamples() {
    double[][] costs = {{1, 1}, {2, 1}, {1, 2}, {4, 2}};
    LogCostChoiceEstimate logit =
        fit(false, costs, new double[][] {{2, 3}, {1, 3}, {8, 3}, {2, 3}}, 0, false);
    assertArrayEquals(new double[] {0, Math.log(1.5)}, logit.getIntercepts(), 1e-8);
    assertArrayEquals(new double[] {-1, -2}, logit.getCostCoefficients(), 1e-8);
    // Independent Phi(-1), Phi(0), Phi(2) values, with utility error difference variance 2.
    LogCostChoiceEstimate probit =
        fit(
            true,
            costs,
            new double[][] {
              {50, 50},
              {15.86552539314571, 84.13447460685429},
              {97.72498680518208, 2.27501319481792},
              {50, 50}
            },
            0,
            false);
    assertArrayEquals(new double[] {0, 0}, probit.getIntercepts(), 1e-8);
    double beta = -Math.sqrt(2) / Math.log(2);
    assertArrayEquals(new double[] {beta, 2 * beta}, probit.getCostCoefficients(), 1e-8);
  }

  @Test
  void modeSpecificCostsSupportEitherTransitTimeSpecification() {
    double[] intercepts = {0, 0.4, -0.2};
    double[] coefficients = {-0.03, -0.02, -0.04};
    double[][] times = {
      {10, 5, 15}, {20, 45, 15}, {25, 30, 20},
      {15, 35, 40}, {50, 25, 30}, {5, 50, 10},
      {10, Double.NaN, 15}, {Double.NaN, 20, 10}, {12, 8, Double.NaN}
    };
    for (boolean probit : new boolean[] {false, true}) {
      for (boolean conditionalTime : new boolean[] {false, true}) {
        double[] timeCoefficients =
            conditionalTime ? new double[] {-0.25} : new double[] {-0.25, -0.15, -0.10};
        double[][] observed = new double[COSTS.length][3];
        for (int row = 0; row < COSTS.length; row++) {
          int[] available = new int[3];
          int count = 0;
          double[] utilities = new double[3];
          for (int mode = 0; mode < 3; mode++) {
            if (COSTS[row][mode] > 0) {
              available[count] = mode;
              utilities[count++] = intercepts[mode] + coefficients[mode] * COSTS[row][mode]
                  + timeCoefficients[conditionalTime ? 0 : mode] * Math.log(times[row][mode]);
            }
          }
          utilities = Arrays.copyOf(utilities, count);
          double[] probabilities = probit
              ? ProbitProbabilities.probabilities(utilities)
              : new MultinomialLogit(null).probabilities(utilities);
          for (int index = 0; index < count; index++) {
            observed[row][available[index]] = 100 * probabilities[index];
          }
        }
        LogCostChoiceEstimate result =
            LogCostChoiceEstimator.estimate(
                COSTS, times, observed, 0, () -> true, probit, false, false, true, conditionalTime);
        assertArrayEquals(intercepts, result.getIntercepts(), 1e-7);
        assertArrayEquals(coefficients, result.getCostCoefficients(), 1e-7);
        assertArrayEquals(timeCoefficients, result.getTimeCoefficients(), 1e-7);
        double[][] covariance = result.getCoefficientCovariance();
        assertEquals(6 + timeCoefficients.length, covariance.length);
        double[] errors = result.getTimeStandardErrors();
        for (int index = 0; index < errors.length; index++) {
          assertTrue(errors[index] > 0);
          assertEquals(errors[index] * errors[index], covariance[6 + index][6 + index], 1e-10);
        }
      }
    }
  }

  @Test
  void positiveTimeTrendsPutBothLikelihoodModelsAtTheZeroBound() {
    double[][] costs = {{1, 4}, {6, 2}, {8, 2}, {2, 4}, {3, 5}, {2, 6}};
    double[][] times = {{3, 4}, {7, 2}, {1, 4}, {1, 8}, {6, 4}, {3, 7}};
    for (boolean probit : new boolean[] {false, true}) {
      double[][] observed = new double[costs.length][2];
      for (int row = 0; row < costs.length; row++) {
        double railUtility = 0.15 - 0.2 * (costs[row][1] - costs[row][0])
            + 0.4 * (times[row][1] - times[row][0]);
        double rail = probit
            ? ProbitProbabilities.probabilities(new double[] {0, railUtility})[1]
            : 1 / (1 + Math.exp(-railUtility));
        observed[row][0] = 100 * (1 - rail);
        observed[row][1] = 100 * rail;
      }
      LogCostChoiceEstimate fit = LogCostChoiceEstimator.estimate(
          costs, times, observed, 0, () -> true, probit, true, false, false, true);
      // Reversing the time difference produces a negative fitted time coefficient.
      double[][] reversed = Arrays.stream(times)
          .map(row -> new double[] {10 - row[0], 10 - row[1]}).toArray(double[][]::new);
      LogCostChoiceEstimate bounded = LogCostChoiceEstimator.estimate(
          costs, reversed, observed, 0, () -> true, probit, true, false, false, true);
      assertTrue(fit.hasNonNegativeTime());
      assertEquals(0, fit.getTimeCoefficient());
      assertTrue(bounded.getTimeCoefficient() < 0);
    }
  }

  @Test
  void largeGroupLikelihoodBatchesAgreeWithSerialLogitAndProbitFits() throws Exception {
    java.util.concurrent.ForkJoinPool pool = new java.util.concurrent.ForkJoinPool(2);
    try {
      for (boolean probit : new boolean[] {false, true}) {
        int rows = probit ? 1100 : 17_000;
        double[][] costs = new double[rows][2];
        double[][] observed = new double[rows][2];
        for (int row = 0; row < rows; row++) {
          costs[row][0] = 2 + row % 13;
          costs[row][1] = 3 + row % 37;
          double utility = 0.3 - 1.4 * Math.log(costs[row][1] / costs[row][0]);
          double share = probit ? ProbitProbabilities.probabilities(new double[] {0, utility})[1]
              : 1 / (1 + Math.exp(-utility));
          observed[row][0] = (1 - share) * (1 + row % 19);
          observed[row][1] = share * (1 + row % 19);
        }
        var serial = LogCostChoiceEstimator.estimate(costs, observed, 0, () -> true, probit);
        var parallel = pool.submit(() -> LogCostChoiceEstimator.estimate(
            costs, null, observed, 0, () -> true, probit, true, true, false, false,
            null, null, true, null)).get();
        assertArrayEquals(serial.getIntercepts(), parallel.getIntercepts(), 1e-9);
        assertEquals(serial.getCostCoefficient(), parallel.getCostCoefficient(), 1e-9);
        assertEquals(serial.getLogLikelihood(), parallel.getLogLikelihood(), 1e-8);
        assertEquals(serial.getCostStandardError(), parallel.getCostStandardError(), 1e-10);
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void generalizedCostKeepsAnIdentifiedZeroValueOfTimeAtItsLowerBound() {
    double[][] costs = {{3, 5}, {5, 4}, {8, 2}, {7, 9}, {4, 2}};
    double[][] durations = {{2, 1}, {2, 4}, {8, 9}, {3, 2}, {2, 8}};
    double[][] quantities = new double[costs.length][2];
    for (int row = 0; row < costs.length; row++) {
      double share = 1 / (1 + Math.exp(-0.2 + 1.5 * Math.log(costs[row][1] / costs[row][0])));
      quantities[row][0] = 100 * (1 - share);
      quantities[row][1] = 100 * share;
    }
    var fit = GeneralizedCostEstimate.estimate(costs, durations, quantities, 0, () -> true,
        false, true, ModalTransform.LOG, BoxCoxProfile.DEFAULT_LIMIT);
    assertEquals(0, fit.getTimeValues()[0]);
    assertEquals(-1.5, fit.getCostCoefficient(), 1e-6);
    assertEquals(fit.costsOnlyLikelihood, fit.getLogLikelihood(), 1e-10);
    String report = ModalEstimationReport.group(0, "MNL", new int[] {1, 2}, 1, fit);
    assertTrue(report.contains("At zero lower bound"));
    assertTrue(report.contains("cost units per second"));
  }

  @Test
  void generalizedCostRecoversModeSpecificValuesAndTheirZeroBoundInLogitAndProbit() {
    java.util.Random random = new java.util.Random(23);
    double[][] costs = new double[16][3];
    double[][] times = new double[16][3];
    double[] intercepts = {0.4, 0, -0.2};
    double[] timeValues = {0.7, 0, 1.4};
    for (int row = 0; row < costs.length; row++) {
      for (int mode = 0; mode < intercepts.length; mode++) {
        costs[row][mode] = 2 + 20 * random.nextDouble();
        times[row][mode] = 1 + 12 * random.nextDouble();
      }
    }
    for (boolean probit : new boolean[] {false, true}) {
      double[][] observed = new double[costs.length][3];
      for (int row = 0; row < costs.length; row++) {
        double[] utilities = new double[3];
        for (int mode = 0; mode < utilities.length; mode++) {
          utilities[mode] = intercepts[mode]
              - 1.2 * Math.log(costs[row][mode] + timeValues[mode] * times[row][mode]);
        }
        double denominator = Arrays.stream(utilities).map(Math::exp).sum();
        double[] shares = probit ? ProbitProbabilities.probabilities(utilities)
            : Arrays.stream(utilities).map(u -> Math.exp(u) / denominator).toArray();
        for (int mode = 0; mode < shares.length; mode++) {
          observed[row][mode] = 100 * shares[mode];
        }
      }
      var fit = GeneralizedCostEstimate.estimate(
          costs, times, observed, 1, () -> true, probit, false,
          ModalTransform.LOG, BoxCoxProfile.DEFAULT_LIMIT);
      assertArrayEquals(timeValues, fit.getTimeValues(), 2e-5);
      assertEquals(0, fit.getTimeValues()[1]);
      assertArrayEquals(intercepts, fit.getIntercepts(), 2e-5);
      assertEquals(-1.2, fit.getCostCoefficient(), 2e-5);
      assertTrue(fit.getLogLikelihood() > fit.costsOnlyLikelihood);
    }
  }

  @Test
  void generalizedProbitFitsABoxCoxExponentWithSeparateValuesOfTime() {
    java.util.Random random = new java.util.Random(17);
    double[][] costs = new double[24][2];
    double[][] times = new double[24][2];
    double[][] observed = new double[24][2];
    double[] timeValues = {3.2, 0.18};
    double lambda = -0.65;
    for (int row = 0; row < costs.length; row++) {
      double[] utility = {0, 0.25};
      for (int mode = 0; mode < utility.length; mode++) {
        costs[row][mode] = 2 + 20 * random.nextDouble();
        times[row][mode] = costs[row][mode] + 1 + 12 * random.nextDouble();
        double generalized = costs[row][mode] + timeValues[mode] * times[row][mode];
        utility[mode] -= 1.7 * (Math.pow(generalized, lambda) - 1) / lambda;
      }
      observed[row] = ProbitProbabilities.probabilities(utility);
    }
    var fit = GeneralizedCostEstimate.estimate(costs, times, observed, 0, () -> true, true, false,
        ModalTransform.BOX_COX, 2);
    assertTrue(fit.usedJointBoxCoxFit());
    assertEquals(lambda, fit.getCostLambda(), 1e-4);
    assertArrayEquals(timeValues, fit.getTimeValues(), 2e-4);
    assertEquals(-1.7, fit.getCostCoefficient(), 2e-4);
  }

  @Test
  void generalizedBoxCoxUsesTheProfileWhenTransitTimeCannotIdentifyAValue() {
    final double[][] costs = {{3, 5}, {5, 4}, {8, 2}, {7, 9}, {4, 2}, {10, 4}};
    final double[][] times = new double[costs.length][2];
    final double[][] quantities = new double[costs.length][2];
    final double lambda = 0.4;
    for (int row = 0; row < costs.length; row++) {
      double difference = ModalTransform.apply(costs[row][1], false, lambda)
          - ModalTransform.apply(costs[row][0], false, lambda);
      double rail = 1 / (1 + Math.exp(-0.2 + 0.5 * difference));
      quantities[row][0] = 100 * (1 - rail);
      quantities[row][1] = 100 * rail;
    }
    GeneralizedCostEstimate fit = GeneralizedCostEstimate.estimate(costs, times, quantities, 0,
        () -> true, false, true, ModalTransform.BOX_COX, 2);
    assertFalse(fit.usedJointBoxCoxFit());
    assertEquals(0, fit.getTimeValues()[0]);
    assertEquals(lambda, fit.getCostLambda(), 1e-4);
    assertEquals(-0.5, fit.getCostCoefficient(), 1e-4);
  }

  @Test
  void jointlyProfilesCostAndTimeExponentsWithModeSpecificSlopesAndGroupIntercepts() {
    final java.util.Random random = new java.util.Random(23);
    final double[][] costs = new double[36][2];
    final double[][] times = new double[36][2];
    final double[][] observed = new double[36][2];
    final int[] groups = new int[costs.length];
    final double[] costSlopes = {-0.12, -0.07};
    final double[] timeSlopes = {-0.6, -0.8};
    final double costLambda = 0.7;
    final double timeLambda = -0.5;
    for (int row = 0; row < costs.length; row++) {
      groups[row] = row % 2 == 0 ? 8 : 3;
      double[] utility = {groups[row] == 8 ? 0.3 : -0.25, 0};
      for (int mode = 0; mode < utility.length; mode++) {
        costs[row][mode] = 1 + 29 * random.nextDouble();
        times[row][mode] = 1 + 29 * random.nextDouble();
        utility[mode] +=
            costSlopes[mode] * ModalTransform.apply(costs[row][mode], false, costLambda)
            + timeSlopes[mode] * ModalTransform.apply(times[row][mode], false, timeLambda);
      }
      double rail = 1 / (1 + Math.exp(utility[0] - utility[1]));
      observed[row][0] = 100 * (1 - rail);
      observed[row][1] = 100 * rail;
    }

    Map<Integer, LogCostChoiceEstimate> fits = BoxCoxProfile.estimate(true, true, 2,
        (cost, time) -> LogCostChoiceEstimator.estimateGroups(costs, times, observed, groups, 1,
            () -> true, false, false, false, false, false, false, cost, time, false, null),
        LogCostChoiceEstimator::likelihoodPerQuantity);
    assertEquals(2, fits.size());
    for (Map.Entry<Integer, LogCostChoiceEstimate> entry : fits.entrySet()) {
      LogCostChoiceEstimate fit = entry.getValue();
      assertEquals(18, fit.getObservations());
      assertEquals(1800, fit.getTotalQuantity(), 1e-8);
      assertArrayEquals(new double[] {entry.getKey() == 8 ? 0.3 : -0.25, 0},
          fit.getIntercepts(), 3e-4);
      assertArrayEquals(costSlopes, fit.getCostCoefficients(), 3e-4);
      assertArrayEquals(timeSlopes, fit.getTimeCoefficients(), 3e-4);
      assertEquals(costLambda, fit.getCostLambda(), 2e-4);
      assertEquals(timeLambda, fit.getTimeLambda(), 2e-4);
    }
    assertArrayEquals(fits.get(8).getCostStandardErrors(), fits.get(3).getCostStandardErrors());
    assertArrayEquals(fits.get(8).getTimeStandardErrors(), fits.get(3).getTimeStandardErrors());
  }

  @Test
  void jointlyProfilesModeSpecificValuesOfTimeInGeneralizedProbit() {
    final java.util.Random random = new java.util.Random(17);
    final double[][] costs = new double[24][2];
    final double[][] times = new double[24][2];
    final double[][] observed = new double[24][2];
    final int[] groups = new int[costs.length];
    final double[] timeValues = {3.2, 0.18};
    final double lambda = -0.65;
    for (int row = 0; row < costs.length; row++) {
      groups[row] = row % 2;
      double[] utility = {0, groups[row] == 0 ? 0.25 : -0.4};
      for (int mode = 0; mode < utility.length; mode++) {
        costs[row][mode] = 2 + 20 * random.nextDouble();
        times[row][mode] = costs[row][mode] + 1 + 12 * random.nextDouble();
        double generalized = costs[row][mode] + timeValues[mode] * times[row][mode];
        utility[mode] -= 1.7 * ModalTransform.apply(generalized, false, lambda);
      }
      observed[row] = ProbitProbabilities.probabilities(utility);
    }
    Map<Integer, LogCostChoiceEstimate> fits = GeneralizedCostEstimate.estimateGroups(
        costs, times, observed, groups, 0, () -> true, true, false,
        ModalTransform.BOX_COX, 2, false);
    assertEquals(2, fits.size());
    for (int group = 0; group < 2; group++) {
      GeneralizedCostEstimate fit = (GeneralizedCostEstimate) fits.get(group);
      assertTrue(fit.usedJointBoxCoxFit());
      assertEquals(group == 0 ? 0.25 : -0.4, fit.getIntercepts()[1], 3e-4);
      assertEquals(lambda, fit.getCostLambda(), 2e-4);
      assertArrayEquals(timeValues, fit.getTimeValues(), 3e-4);
      assertEquals(-1.7, fit.getCostCoefficient(), 3e-4);
      assertTrue(fit.getLogLikelihood() > fit.costsOnlyLikelihood);
    }
  }

  @Test
  void profilesSeparateCostAndTimeExponentsAcrossModes() throws Exception {
    java.util.Random random = new java.util.Random(23);
    double[][] costs = new double[36][2];
    double[][] times = new double[36][2];
    double[][] observed = new double[36][2];
    double costLambda = 0.7;
    double timeLambda = -0.5;
    for (int row = 0; row < costs.length; row++) {
      double[] utility = {0, 0.3};
      for (int mode = 0; mode < 2; mode++) {
        costs[row][mode] = 1 + 29 * random.nextDouble();
        times[row][mode] = 1 + 29 * random.nextDouble();
        utility[mode] -= 0.09 * (Math.pow(costs[row][mode], costLambda) - 1) / costLambda;
        utility[mode] -= (0.6 + 0.2 * mode) * (Math.pow(times[row][mode], timeLambda) - 1)
            / timeLambda;
      }
      double rail = 1 / (1 + Math.exp(utility[0] - utility[1]));
      observed[row][0] = 100 * (1 - rail);
      observed[row][1] = 100 * rail;
    }
    LogCostChoiceEstimate result = BoxCoxProfile.estimate(true, true, 2, (cost, time) -> {
      assertTrue(Math.abs(cost) <= 2);
      assertTrue(Math.abs(time) <= 2);
      return LogCostChoiceEstimator.estimate(
          costs, times, observed, 0, () -> true, false, true, false, false, false, cost, time);
    });
    assertEquals(costLambda, result.getCostLambda(), 0.003);
    assertEquals(timeLambda, result.getTimeLambda(), 0.003);
    assertEquals(-0.09, result.getCostCoefficient(), 0.001);
    assertArrayEquals(new double[] {-0.6, -0.8}, result.getTimeCoefficients(), 0.004);
    String report = ModalEstimationReport.group(3, "MNL", new int[] {1, 2}, 1, result);
    String parameterTable = report.substring(report.indexOf("<th>Parameter</th>"));
    assertTrue(parameterTable.contains(String.format(java.util.Locale.ROOT,
        "Cost Box–Cox lambda (λ)</td><td>%.8g</td>", result.getCostLambda())));
    assertTrue(parameterTable.contains(String.format(java.util.Locale.ROOT,
        "Transit-time Box–Cox lambda (λ)</td><td>%.8g</td>", result.getTimeLambda())));
    Properties saved = new Properties();
    saved.load(new StringReader(result.toCostFileEntries(new int[] {1, 2}, 3)));
    saved.setProperty("mnl.reference.3", "1");
    saved.setProperty("mv@1,1", "1");
    var parameters = new edu.uclouvain.core.nodus.compute.assign.AssignmentParameters(null);
    parameters.setCostFunctions(saved);
    var model = new MultinomialLogit(null);
    model.initialize(parameters);
    model.initializeGroup(3);
    for (int row = 0; row < costs.length; row++) {
      var road = modeWithTime(1, costs[row][0], times[row][0]);
      var rail = modeWithTime(2, costs[row][1], times[row][1]);
      assertTrue(model.split(null, List.of(road, rail)));
      assertEquals(observed[row][1] / 100, rail.marketShare, 1e-4);
    }

  }

  private static PathsForMode modeWithTime(int mode, double cost, double time) {
    var path = new Path();
    path.loadingMode = (byte) mode;
    path.weights = new edu.uclouvain.core.nodus.compute.assign.workers.PathWeights();
    path.weights.mvCost = cost;
    path.weights.mvDuration = (float) time;
    return new PathsForMode(path);
  }

  @Test
  void proportionalLogTransformUsesInverseLogCostAndRequiresPositiveWeights() {
    double[][] costs = {{2, 4}, {8, 2}, {4, 8}};
    double[][] observations = {{80, 20}, {40, 60}, {75, 25}};
    var fit = ProportionalEstimator.estimate(costs, observations, 0, () -> true, true);
    assertArrayEquals(new double[] {1, 2}, fit.getCostFactors(), 1e-8);
    assertTrue(fit.toCostFileEntries(new int[] {1, 2}, 3)
        .contains("@nodus.proportional.logCost.3 = true"));
    assertThrows(IllegalArgumentException.class,
        () -> ProportionalEstimator.estimate(new double[][] {{1, 2}},
            new double[][] {{1, 1}}, 0, () -> true, true));
  }

  @Test
  void covarianceMatchesIndependentInformationAndChangesWithCostUnits() {
    double[][] costs = {{1, 1}, {2, 1}, {1, 2}, {4, 2}};
    double[][] observed = {{2, 3}, {1, 3}, {8, 3}, {2, 3}};
    LogCostChoiceEstimate result = fit(false, costs, observed, 0, false);
    double[][] covariance = result.getCoefficientCovariance();
    // Independent inverse binomial information for features [1, -ln(C0), ln(C1)].
    double[][] expected = {
      {0, 0, 0, 0},
      {0, .55439330543933041, .15593984054239135, -.68915348884863292},
      {0, .15593984054239135, .58493145003156199, .19013900733035899},
      {0, -.68915348884863292, .19013900733035899, 1.7446342504663461}
    };
    for (int row = 0; row < expected.length; row++) {
      assertArrayEquals(expected[row], covariance[row], 1e-8);
    }
    double[][] changedCosts = Arrays.stream(costs)
        .map(row -> new double[] {row[0] * 10, row[1] * 20}).toArray(double[][]::new);
    LogCostChoiceEstimate changed = fit(false, changedCosts, observed, 0, false);
    // New intercept = old intercept + beta0*ln(10) - beta1*ln(20).
    double[] transform = {0, 1, Math.log(10), -Math.log(20)};
    double[][] changedCovariance = changed.getCoefficientCovariance();
    double variance = 0;
    for (int row = 0; row < 4; row++) {
      for (int column = 0; column < 4; column++) {
        variance += transform[row] * covariance[row][column] * transform[column];
      }
    }
    assertEquals(variance, changedCovariance[1][1], 1e-7);
    for (int slope = 2; slope < 4; slope++) {
      double cross = 0;
      for (int row = 0; row < 4; row++) {
        cross += transform[row] * covariance[row][slope];
      }
      assertEquals(cross, changedCovariance[1][slope], 1e-8);
    }
    assertEquals(Math.pow(changed.getInterceptStandardErrors()[1], 2),
        changedCovariance[1][1], 1e-10);
    double[][] doubled = Arrays.stream(observed)
        .map(row -> Arrays.stream(row).map(q -> 2 * q).toArray()).toArray(double[][]::new);
    double[][] doubledCovariance = fit(false, costs, doubled, 0, false).getCoefficientCovariance();
    for (int row = 0; row < 4; row++) {
      for (int column = 0; column < 4; column++) {
        assertEquals(covariance[row][column] / 2, doubledCovariance[row][column], 1e-9);
      }
    }
  }

  @Test
  void recoversModeSpecificCoefficientsAndReferenceChangesWithUnavailableModes() throws Exception {
    double[] alpha = {0, 0.4, -0.2};
    double[] beta = {-0.7, -1.3, -2};
    for (boolean probit : new boolean[] {false, true}) {
      double[][] quantities = quantities(probit, alpha, beta);
      LogCostChoiceEstimate result = fit(probit, COSTS, quantities, 0, false);
      assertFalse(result.isConditional());
      assertArrayEquals(alpha, result.getIntercepts(), 2e-7);
      assertArrayEquals(beta, result.getCostCoefficients(), 2e-7);
      assertThrows(IllegalStateException.class, result::getCostCoefficient);
      assertThrows(IllegalStateException.class, result::getCostStandardError);
      assertTrue(Arrays.stream(result.getCostStandardErrors()).allMatch(e -> e > 0));
      LogCostChoiceEstimate other = fit(probit, COSTS, quantities, 2, false);
      assertArrayEquals(new double[] {0.2, 0.6, 0}, other.getIntercepts(), 2e-7);
      assertArrayEquals(beta, other.getCostCoefficients(), 2e-7);
      assertEquals(result.getLogLikelihood(), other.getLogLikelihood(), 1e-8);
      result.getCostCoefficients()[0] = 10;
      result.getCostStandardErrors()[0] = -10;
      assertEquals(beta[0], result.getCostCoefficients()[0], 2e-7);
      assertTrue(result.getCostStandardErrors()[0] > 0);
      Properties entries = new Properties();
      entries.load(new StringReader(result.toCostFileEntries(new int[] {1, 4, 9}, 7)));
      for (int mode = 0; mode < 3; mode++) {
        assertEquals(
            beta[mode],
            Double.parseDouble(
                entries.getProperty(
                    (probit ? "probit." : "") + "log(cost)." + new int[] {1, 4, 9}[mode] + ".7")),
            2e-7);
      }
      double[][] scaled =
          Arrays.stream(COSTS)
              .map(row -> Arrays.stream(row).map(cost -> cost > 0 ? cost * 1e100 : cost).toArray())
              .toArray(double[][]::new);
      LogCostChoiceEstimate changedUnits = fit(probit, scaled, quantities, 0, false);
      assertArrayEquals(beta, changedUnits.getCostCoefficients(), 2e-7);
      assertArrayEquals(result.getCostStandardErrors(), changedUnits.getCostStandardErrors(), 2e-7);
      assertEquals(result.getLogLikelihood(), changedUnits.getLogLikelihood(), 1e-8);
      for (int mode = 0; mode < 3; mode++) {
        assertEquals(
            alpha[mode] + (beta[0] - beta[mode]) * Math.log(1e100),
            changedUnits.getIntercepts()[mode],
            1e-5);
      }
    }
  }

  @Test
  void logitFitsModeSpecificCostAtTheZeroBound() {
    for (double generatingSlope : new double[] {0, 0.5}) {
      LogCostChoiceEstimate result =
          fit(
              false,
              COSTS,
              quantities(
                  false,
                  new double[] {0, 0.4, -0.2},
                  new double[] {-0.7, generatingSlope, -2}),
              0,
              false);
      assertEquals(0, result.getCostCoefficients()[1], 1e-8);
      assertTrue(result.getCostCoefficients()[0] < 0);
      assertTrue(result.getCostCoefficients()[2] < 0);
      if (generatingSlope == 0) {
        assertArrayEquals(new double[] {0, 0.4, -0.2}, result.getIntercepts(), 2e-7);
        assertArrayEquals(new double[] {-0.7, 0, -2}, result.getCostCoefficients(), 2e-7);
      }
    }
  }

  @Test
  void probitFitsAtTheSameZeroUpperBoundAsLogit() {
    for (double generatingSlope : new double[] {0, 0.5}) {
      LogCostChoiceEstimate result =
          fit(true, COSTS,
              quantities(true, new double[] {0, 0.4, -0.2},
                  new double[] {-0.7, generatingSlope, -2}), 0, false);
      assertEquals(0, result.getCostCoefficients()[1]);
      assertTrue(result.getCostCoefficients()[0] < 0);
      assertTrue(result.getCostCoefficients()[2] < 0);
      assertTrue(result.hasNonNegativeCost());
    }
    for (double coefficient : new double[] {0, 1}) {
      double[][] observed =
          quantities(true, new double[] {0, 0.4, -0.2},
              new double[] {coefficient, coefficient, coefficient});
      assertEquals(0, fit(true, COSTS, observed, 0, true).getCostCoefficient());
    }
  }

  @Test
  void rejectsUnidentifiedModeSpecificSlopesAndSupportsCancellation() {
    for (boolean probit : new boolean[] {false, true}) {
      assertThrows(
          IllegalStateException.class,
          () ->
              fit(
                  probit,
                  new double[][] {{1, 2}, {2, 4}, {3, 6}},
                  new double[][] {{1, 1}, {1, 1}, {1, 1}},
                  0,
                  false));
      assertThrows(
          java.util.concurrent.CancellationException.class,
          () -> {
            double[][] quantities =
                quantities(probit, new double[] {0, 0.4, -0.2}, new double[] {-0.7, -1.3, -2});
            if (probit) {
              LogCostProbitEstimator.estimate(COSTS, quantities, 0, false, () -> false);
            } else {
              LogCostLogitEstimator.estimate(COSTS, quantities, 0, false, () -> false);
            }
          });
    }
  }

  @Test
  void pivotsUseTheModeSpecificBehavioralCoefficients() {
    for (boolean probit : new boolean[] {false, true}) {
      double[][] quantities =
          quantities(probit, new double[] {0, 0.4, -0.2}, new double[] {-0.7, -1.3, -2});
      LogCostChoiceEstimate result = fit(probit, COSTS, quantities, 0, false);
      Properties entries = new Properties();
      ModalPivotEstimator.estimate(
          List.of(new ModalPivotEstimator.Row(7, 1, 2, COSTS[0], quantities[0])),
          Map.of(7, result),
          new int[] {1, 4, 9},
          0,
          probit ? "MNP" : "MNL",
          8,
          entries,
          () -> true);
      for (String key : entries.stringPropertyNames()) {
        assertEquals(0, Double.parseDouble(entries.getProperty(key)), 1e-6);
      }
    }
  }

  @Test
  void formulaDisplaysTheSelectedCostSpecification() throws Exception {
    javax.swing.SwingUtilities.invokeAndWait(
        () -> {
          ModalChoiceFormula formula = new ModalChoiceFormula();
          for (String method : new String[] {"MNL", "MNP"}) {
            formula.setMethod(method, true, 4, false);
            assertTrue(formula.getText().contains("&#946;<sub>i</sub>"));
            assertTrue(formula.getText().contains("&#948;<sub>4,o,d,g</sub> = 0"));
            formula.setMethod(method, false, 4, true);
            assertFalse(formula.getText().contains("&#946;<sub>i</sub>"));
            formula.setMethod(method, false, 4, false, false, true, true, true);
            assertTrue(formula.getText().contains("&#946;<sub>i</sub> C<sub>i</sub>"));
            assertTrue(formula.getText().contains("&#947; ln(T<sub>i</sub>)"));
            formula.setMethod(method, false, 4, true, false, true, true, false);
            assertFalse(formula.getText().contains("&#946;<sub>i</sub>"));
            assertTrue(formula.getText().contains("&#947;<sub>i</sub> ln(T<sub>i</sub>)"));
            formula.setMethod(method, false, 4, true, ModalTransform.BOX_COX, false,
                ModalTransform.NONE, false, true, false);
            assertTrue(formula.getText().contains(
                "BC(C<sub>i</sub> + &#952;<sub>i</sub> T<sub>i</sub>, &#955;<sub>G</sub>)"));
            formula.setMethod(method, false, 4, true, ModalTransform.NONE, false,
                ModalTransform.NONE, true, true, false);
            assertTrue(formula.getText().contains("&#946; (C<sub>i</sub> + &#952; T<sub>i</sub>)"));
          }
          formula.setMethod("Proportional", false, 4, false);
          assertFalse(formula.getText().contains("&#946;"));
        });
  }

  private static LogCostChoiceEstimate fit(
      boolean probit, double[][] costs, double[][] quantities, int reference, boolean conditional) {
    return probit
        ? LogCostProbitEstimator.estimate(costs, quantities, reference, conditional, () -> true)
        : LogCostLogitEstimator.estimate(costs, quantities, reference, conditional, () -> true);
  }

  private static double[][] quantities(boolean probit, double[] alpha, double[] beta) {
    double[][] result = new double[COSTS.length][3];
    for (int row = 0; row < COSTS.length; row++) {
      double[] utility = new double[(int) Arrays.stream(COSTS[row]).filter(c -> c > 0).count()];
      int column = 0;
      for (int mode = 0; mode < 3; mode++) {
        if (COSTS[row][mode] > 0) {
          utility[column++] = alpha[mode] + beta[mode] * Math.log(COSTS[row][mode]);
        }
      }
      double[] probabilities;
      if (probit) {
        probabilities = ProbitProbabilities.probabilities(utility);
      } else {
        double denominator = Arrays.stream(utility).map(Math::exp).sum();
        probabilities = Arrays.stream(utility).map(u -> Math.exp(u) / denominator).toArray();
      }
      column = 0;
      for (int mode = 0; mode < 3; mode++) {
        if (COSTS[row][mode] > 0) {
          result[row][mode] = 100 * probabilities[column++];
        }
      }
    }
    return result;
  }
}
