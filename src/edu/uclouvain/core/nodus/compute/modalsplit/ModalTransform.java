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

/** Transformation of a quantitative modal-choice variable before multiplying by its slope. */
public enum ModalTransform {
  /** Use the variable on its original scale. */
  NONE,
  /** Take the natural logarithm of the variable. */
  LOG,
  /** Apply a Box–Cox transformation with an estimated exponent. */
  BOX_COX;

  /**
   * Converts a legacy logarithm preference into a transformation.
   *
   * @param log whether to take the natural logarithm
   * @return the logarithm or identity transformation
   */
  public static ModalTransform fromLog(boolean log) {
    return log ? LOG : NONE;
  }

  static double apply(double value, boolean log, Double lambda) {
    if (lambda == null) {
      return log ? Math.log(value) : value;
    }
    if (!(value > 0) || !Double.isFinite(value)) {
      throw new IllegalArgumentException("Box–Cox requires positive, finite values");
    }
    double logarithm = Math.log(value);
    double transformed = lambda == 0 ? logarithm : Math.expm1(lambda * logarithm) / lambda;
    if (!Double.isFinite(transformed)) {
      throw new IllegalStateException("Box–Cox value exceeds the numeric range");
    }
    return transformed;
  }

  static Double savedLambda(java.util.Properties properties, String key) {
    String value = properties.getProperty(key);
    if (value == null) {
      return null;
    }
    try {
      double lambda = Double.parseDouble(value);
      if (Double.isFinite(lambda)) {
        return lambda;
      }
    } catch (NumberFormatException ignored) {
      // Report the offending property below.
    }
    throw new IllegalArgumentException("Invalid Box–Cox lambda: " + key);
  }

  /** Derivative of the transformed value under a proportional change in its input. */
  static double logDerivative(double value, boolean log, Double lambda) {
    return lambda == null ? (log ? 1 : value) : Math.pow(value, lambda);
  }
}
