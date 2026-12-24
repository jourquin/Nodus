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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Properties;
import org.junit.jupiter.api.Test;

class ModalElasticitiesTest {
  @Test
  void aggregatesLogitDerivativesBeforeDividingByPredictedQuantity() {
    int[] modes = {1, 2};
    ModalElasticities first = new ModalElasticities(modes, logCostModel(2, -2), false, null, 8);
    first.add(new ModalPivotEstimator.Row(0, 1, 2, new double[] {10, 10}, new double[] {90, 10}),
        null, 100);
    assertEquals(-1, first.result.elasticity(0, 0, false), 1e-12);
    assertEquals(1, first.result.elasticity(0, 1, false), 1e-12);
    assertEquals(0, first.result.elasticity(0, 0, true), 1e-12);

    ModalElasticities second = new ModalElasticities(modes, logCostModel(2, -2), false, null, 8);
    second.add(new ModalPivotEstimator.Row(
        1, 2, 3, new double[] {10, Double.NaN}, new double[] {100, 0}), null, 100);
    assertTrue(Double.isNaN(second.result.elasticity(1, 0, false)));
    assertTrue(Double.isNaN(second.result.elasticity(0, 1, false)));

    ModalElasticities.Result overall = new ModalElasticities.Result(2);
    overall.add(first.result);
    overall.add(second.result);
    assertEquals(-1.0 / 3, overall.elasticity(0, 0, false), 1e-12);
    assertEquals(1.0 / 3, overall.elasticity(0, 1, false), 1e-12);
    assertEquals(1, overall.elasticity(1, 0, false), 1e-12);
  }

  @Test
  void logitUsesSeparateTimeSlopesAndKeepsPivotsFixed() {
    LogCostChoiceEstimate bivariate = new LogCostChoiceEstimate(
        new double[2], new double[2], new double[] {-2, -1}, new double[2],
        false, true, false, new double[] {-0.5, -0.5}, new double[2], null, null,
        0, 0, 0, 0, 0, false, null);
    Properties pivots = new Properties();
    pivots.setProperty(ModalParameterTable.pivotKey(2, 1, 2, 0), Double.toString(Math.log(3)));
    ModalElasticities model = new ModalElasticities(new int[] {1, 2}, bivariate, false, pivots, 8);
    model.add(new ModalPivotEstimator.Row(0, 1, 2, new double[] {4, 16}, new double[] {4, 4},
        new double[] {40, 60}), null, 100);
    assertEquals(-1.5, model.result.elasticity(0, 0, false), 1e-12);
    assertEquals(0.75, model.result.elasticity(0, 1, false), 1e-12);
    assertEquals(-0.5, model.result.elasticity(1, 1, true), 1e-12);
    assertEquals(0.5, model.result.elasticity(1, 0, true), 1e-12);
  }

  @Test
  void differentiatesTheJointProbitProbabilityWithAnUnavailableMode() {
    ModalElasticities model =
        new ModalElasticities(new int[] {1, 2, 3, 4}, logCostModel(4, -2), true, null, 8);
    model.add(new ModalPivotEstimator.Row(
        0, 1, 2, new double[] {10, Double.NaN, 10, 10}, new double[] {40, 0, 40, 20}),
        null, 100);
    // At equal three-mode utilities, each cross probability derivative is -1/(4 sqrt(pi)).
    assertEquals(-3 / Math.sqrt(Math.PI), model.result.elasticity(0, 0, false), 1e-9);
    assertEquals(1.5 / Math.sqrt(Math.PI), model.result.elasticity(0, 2, false), 1e-9);
    assertTrue(Double.isNaN(model.result.elasticity(0, 1, false)));
  }

  @Test
  void proportionalSeparatesMonetaryCostAndTimeInsideTheTransformedCost() {
    LogCostChoiceEstimate estimate = new ProportionalEstimator.Result(logCostModel(2, -1));
    ModalElasticities model = new ModalElasticities(new int[] {1, 2}, estimate, false, null, 8);
    model.add(new ModalPivotEstimator.Row(0, 1, 2, new double[] {5, 5}, new double[] {2, 2},
        new double[] {50, 50}, new double[] {1, 0.5}), new double[] {3, 4}, 100);
    assertEquals(-0.3 / Math.log(5), model.result.elasticity(0, 0, false), 1e-12);
    assertEquals(-0.2 / Math.log(5), model.result.elasticity(0, 0, true), 1e-12);
    assertEquals(0.4 / Math.log(5), model.result.elasticity(0, 1, false), 1e-12);
    assertEquals(0.1 / Math.log(5), model.result.elasticity(0, 1, true), 1e-12);
  }

  @Test
  void differentiatesAnchoredBoxCoxTimeWithReferencesHeldFixed() {
    ExogenousVot.Separate specification =
        new ExogenousVot.Separate(5, 2, true, null, ModalTransform.BOX_COX, 0.5);
    LogCostChoiceEstimate estimate =
        new ExogenousVot.SeparateEstimate(logCostModel(2, -2), specification, true);
    ModalElasticities model = new ModalElasticities(new int[] {1, 2}, estimate, false, null, 8);
    double[] rates = {1.5, 0.5};
    model.add(new ModalPivotEstimator.Row(0, 1, 2, new double[] {5, 5}, new double[] {8, 8},
        new double[] {40, 60}, rates), null, 100);
    double railShare = MultinomialLogit.softmax(new double[] {-2 * rates[0] * 4 / 5,
        -2 * rates[1] * 4 / 5})[1];
    assertEquals(-railShare * 2 * rates[0] * 4 / 5, model.result.elasticity(0, 0, true), 1e-12);
    assertEquals(railShare * 2 * rates[1] * 4 / 5, model.result.elasticity(0, 1, true), 1e-12);
  }

  private static LogCostChoiceEstimate logCostModel(int modes, double slope) {
    double[] parameters = new double[modes];
    parameters[modes - 1] = slope;
    return new LogCostChoiceEstimate(parameters, new double[modes], 0, 0, 0, 0, 0, 0, false);
  }
}
