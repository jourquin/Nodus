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

import edu.uclouvain.core.nodus.compute.costs.CostParser;
import java.util.Properties;

/** Fixed rates and the cost feature used with them in estimation and assignment. */
final class ExogenousVot {
  // Keep the marker and rate keys of the original fixed generalized-cost model.
  static final String ENABLED = "generalizedExogenousVot.";
  static final String RATE = "exogenousVotRate.";
  static final String COST_REFERENCE = "exogenousVotCostReference.";
  static final String TIME_REFERENCE = "exogenousVotTimeReference.";
  static final String TIME_TRANSFORM = "exogenousVotTimeTransform.";
  static final String TIME_LAMBDA = "exogenousVotTimeLambda.";

  private final Properties rates;
  private final ModalTransitTime time;
  private final Separate separate;

  private ExogenousVot(Properties rates, ModalTransitTime time, Separate separate) {
    this.rates = rates;
    this.time = time;
    this.separate = separate;
  }

  static ExogenousVot load(Properties parameters, Properties costFunctions, String method,
      int group, boolean logCost, Double costLambda) {
    String prefix = ModalParameterTable.modelPrefix(method);
    if (!Boolean.parseBoolean(parameters.getProperty(prefix + ENABLED + group))) {
      return null;
    }
    String ratePrefix = prefix + RATE;
    String suffix = "." + group;
    Properties rates = new Properties();
    for (String key : parameters.stringPropertyNames()) {
      if (key.startsWith(ratePrefix) && key.endsWith(suffix)) {
        rates.setProperty(key.substring(ratePrefix.length(), key.length() - suffix.length()),
            parameters.getProperty(key));
      }
    }
    if (rates.isEmpty() || !CostParser.hasDurationFunctions(costFunctions)) {
      throw new IllegalArgumentException("Exogenous VOT requires saved values and transit-time"
          + " functions for group " + group);
    }
    Separate separate = Separate.load(parameters, prefix, group, logCost, costLambda);
    if (separate != null && "Proportional".equals(method)) {
      throw new IllegalArgumentException("Proportional requires a single modal cost variable");
    }
    return new ExogenousVot(rates,
        ModalTransitTime.load(parameters, prefix + ModalTransitTime.DEFINITION + group), separate);
  }

  double combinedCost(PathsForMode alternative, int group, int odClass) {
    return GeneralizedCostEstimate.cost(alternative.cheapestPathWeights.getCost(),
        time.duration(alternative.cheapestPathWeights), rate(alternative, group, odClass));
  }

  double feature(PathsForMode alternative, int group, int odClass, boolean logCost,
      Double costLambda) {
    if (separate == null) {
      return ModalTransform.apply(combinedCost(alternative, group, odClass), logCost, costLambda);
    }
    return separate.feature(alternative.cheapestPathWeights.getCost(),
        time.duration(alternative.cheapestPathWeights), rate(alternative, group, odClass));
  }

  private double rate(PathsForMode alternative, int group, int odClass) {
    return time.rateFromHourly(CostParser.baseValueOfTime(
        rates, alternative.loadingMode, alternative.cheapestPathMeans, group, odClass));
  }

  /** Separate transforms with the prescribed marginal trade-off at the reference pair. */
  record Separate(double costReference, double timeReference, boolean logCost, Double costLambda,
      ModalTransform timeTransform, Double timeLambda, double costDerivative) {
    Separate(double costReference, double timeReference, boolean logCost, Double costLambda,
        ModalTransform timeTransform, Double timeLambda) {
      this(costReference, timeReference, logCost, costLambda, timeTransform, timeLambda,
          costLambda == null ? (logCost ? 1 / costReference : 1)
              : Math.pow(costReference, costLambda - 1));
      if (!(costReference > 0) || !(timeReference > 0) || !Double.isFinite(costReference)
          || !Double.isFinite(timeReference)
          || (timeTransform == ModalTransform.BOX_COX) != (timeLambda != null)) {
        throw new IllegalArgumentException("Invalid exogenous VOT reference or transformation");
      }
      if (!(costDerivative > 0) || !Double.isFinite(costDerivative)) {
        throw new IllegalStateException("Cost derivative exceeds the numeric range");
      }
    }

    double feature(double cost, double duration, double rate) {
      double timeEffect = duration;
      if (timeTransform != ModalTransform.NONE) {
        if (!(duration > 0) || !Double.isFinite(duration)) {
          throw new IllegalArgumentException("Transformed transit time requires a finite,"
              + " positive route duration");
        }
        double logRatio = Math.log(duration) - Math.log(timeReference);
        timeEffect = timeReference * (timeLambda == null || timeLambda == 0 ? logRatio
            : Math.expm1(timeLambda * logRatio) / timeLambda);
      }
      double feature = ModalTransform.apply(cost, logCost, costLambda)
          + rate * costDerivative * timeEffect;
      if (!Double.isFinite(feature)) {
        throw new IllegalStateException("Transit time and cost exceed the numeric range");
      }
      return feature;
    }

    double timeLogDerivative(double duration, double rate) {
      double scaledDuration = switch (timeTransform) {
        case NONE -> duration;
        case LOG -> timeReference;
        case BOX_COX -> timeReference
            * Math.exp(timeLambda * (Math.log(duration) - Math.log(timeReference)));
      };
      return rate * costDerivative * scaledDuration;
    }

    void store(Properties parameters, String prefix, int group) {
      parameters.setProperty(prefix + COST_REFERENCE + group, Double.toString(costReference));
      parameters.setProperty(prefix + TIME_REFERENCE + group, Double.toString(timeReference));
      parameters.setProperty(prefix + TIME_TRANSFORM + group, timeTransform.name());
      if (timeLambda != null) {
        parameters.setProperty(prefix + TIME_LAMBDA + group, timeLambda.toString());
      }
    }

    private static Separate load(Properties parameters, String prefix, int group, boolean logCost,
        Double costLambda) {
      String transform = parameters.getProperty(prefix + TIME_TRANSFORM + group);
      if (transform == null) {
        return null;
      }
      return new Separate(
          Double.parseDouble(parameters.getProperty(prefix + COST_REFERENCE + group, "NaN")),
          Double.parseDouble(parameters.getProperty(prefix + TIME_REFERENCE + group, "NaN")),
          logCost, costLambda, ModalTransform.valueOf(transform),
          ModalTransform.savedLambda(parameters, prefix + TIME_LAMBDA + group));
    }
  }

  /** Carries the reference settings through profiling, reporting and pivot estimation. */
  static final class SeparateEstimate extends LogCostChoiceEstimate {
    final Separate specification;
    private final boolean positiveTimeRates;

    SeparateEstimate(LogCostChoiceEstimate fit, Separate specification, boolean positiveTimeRates) {
      super(fit);
      this.specification = specification;
      this.positiveTimeRates = positiveTimeRates;
    }

    @Override
    public Double getTimeLambda() {
      return specification.timeLambda();
    }

    @Override
    boolean isTimeLambdaIdentified() {
      return positiveTimeRates && getTimeLambda() != null
          && java.util.Arrays.stream(getCostCoefficients()).anyMatch(value -> value < 0);
    }

    @Override
    double costFeature(double cost, double duration, int mode, double rate) {
      return specification.feature(cost, duration, rate);
    }
  }
}
