/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * Center for Operations Research and Econometrics (CORE)
 *
 * This file is part of Nodus and is distributed under the GNU General Public License,
 * version 3 or (at your option) any later version. See <https://www.gnu.org/licenses/>.
 */

package edu.uclouvain.core.nodus.compute.modalsplit;

import java.util.function.Function;

/** Projected quasi-Newton steps with a bounded line search and an analytical gradient. */
final class BoundedBfgs {
  private static final double GRADIENT_TOLERANCE = 2e-10;
  private static final int MAX_ITERATIONS = 160;
  private static final int MAX_LINE_SEARCH = 35;

  private BoundedBfgs() {}

  static Solution minimize(double[] initial, double[] lower, double[] upper,
      Function<double[], Value> objective) {
    final int size = initial.length;
    double[][] inverse = identity(size);
    Value initialValue = objective.apply(initial);
    if (initialValue == null) {
      return null;
    }
    Solution current = new Solution(initial, initialValue);
    for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
      final double[] point = current.parameters;
      final double[] gradient = current.value.gradient;
      double[] projected = new double[size];
      double gradientNorm = 0;
      for (int i = 0; i < size; i++) {
        projected[i] = point[i] == lower[i] && gradient[i] > 0
            || point[i] == upper[i] && gradient[i] < 0 ? 0 : gradient[i];
        gradientNorm = Math.max(gradientNorm, Math.abs(projected[i]));
      }
      if (gradientNorm <= GRADIENT_TOLERANCE) {
        return current;
      }
      double[] direction = product(inverse, projected);
      for (int i = 0; i < size; i++) {
        direction[i] = point[i] == lower[i] && direction[i] > 0
            || point[i] == upper[i] && direction[i] < 0 ? 0 : direction[i];
      }
      Solution next = search(current, direction, lower, upper, objective);
      if (next == null) {
        inverse = identity(size);
        next = search(current, projected, lower, upper, objective);
      }
      if (next == null) {
        return null;
      }
      update(inverse, current, next);
      current = next;
    }
    return null;
  }

  private static Solution search(Solution current, double[] direction, double[] lower,
      double[] upper, Function<double[], Value> objective) {
    final double[] base = current.parameters;
    final double[] candidate = new double[base.length];
    double fraction = 1;
    for (int attempt = 0; attempt < MAX_LINE_SEARCH; attempt++, fraction *= 0.5) {
      double expectedChange = 0;
      for (int i = 0; i < base.length; i++) {
        candidate[i] = Math.max(lower[i], Math.min(upper[i], base[i] - fraction * direction[i]));
        expectedChange += current.value.gradient[i] * (candidate[i] - base[i]);
      }
      if (!(expectedChange < 0)) {
        continue;
      }
      Value value = objective.apply(candidate);
      if (value != null && value.loss <= current.value.loss + 1e-4 * expectedChange + 1e-15) {
        return new Solution(candidate, value);
      }
    }
    return null;
  }

  private static void update(double[][] inverse, Solution current, Solution next) {
    final int size = inverse.length;
    double[] step = new double[size];
    double[] change = new double[size];
    double curvature = 0;
    double stepNorm = 0;
    double changeNorm = 0;
    for (int i = 0; i < size; i++) {
      step[i] = next.parameters[i] - current.parameters[i];
      change[i] = next.value.gradient[i] - current.value.gradient[i];
      curvature += step[i] * change[i];
      stepNorm = Math.hypot(stepNorm, step[i]);
      changeNorm = Math.hypot(changeNorm, change[i]);
    }
    if (!Double.isFinite(curvature) || !(curvature > 1e-8 * stepNorm * changeNorm)) {
      return;
    }
    double[] transformed = product(inverse, change);
    double quadratic = 0;
    for (int i = 0; i < size; i++) {
      quadratic += change[i] * transformed[i];
    }
    double multiplier = 1 + quadratic / curvature;
    if (!Double.isFinite(multiplier)) {
      return;
    }
    for (int i = 0; i < size; i++) {
      double scale = step[i] / curvature;
      for (int j = 0; j <= i; j++) {
        double correction = scale * (multiplier * step[j] - transformed[j])
            - transformed[i] * step[j] / curvature;
        inverse[i][j] += correction;
        inverse[j][i] = inverse[i][j];
      }
    }
  }

  private static double[] product(double[][] matrix, double[] vector) {
    double[] product = new double[vector.length];
    for (int i = 0; i < vector.length; i++) {
      for (int j = 0; j < vector.length; j++) {
        product[i] += matrix[i][j] * vector[j];
      }
    }
    return product;
  }

  private static double[][] identity(int size) {
    double[][] matrix = new double[size][size];
    for (int i = 0; i < size; i++) {
      matrix[i][i] = 1;
    }
    return matrix;
  }

  static final class Value {
    double loss;
    final double[] gradient;

    Value(int size) {
      gradient = new double[size];
    }

    void add(Value other) {
      loss += other.loss;
      for (int i = 0; i < gradient.length; i++) {
        gradient[i] += other.gradient[i];
      }
    }

    boolean isFinite() {
      if (!Double.isFinite(loss)) {
        return false;
      }
      for (double value : gradient) {
        if (!Double.isFinite(value)) {
          return false;
        }
      }
      return true;
    }
  }

  static final class Solution {
    final double[] parameters;
    final Value value;

    Solution(double[] parameters, Value value) {
      this.parameters = parameters;
      this.value = value;
    }
  }
}
