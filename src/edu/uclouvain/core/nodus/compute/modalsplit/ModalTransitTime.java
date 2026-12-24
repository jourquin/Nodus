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

import edu.uclouvain.core.nodus.compute.assign.workers.PathWeights;
import java.util.Properties;

/** Path duration and units used by a fitted modal-choice model before transformation. */
enum ModalTransitTime {
  COMPLETE_SECONDS(false, false),
  COMPLETE_HOURS(false, true),
  MOVING_SECONDS(true, false),
  MOVING_HOURS(true, true);

  static final String DEFINITION = "timeDefinition.";

  private final boolean movingOnly;
  private final boolean hours;

  ModalTransitTime(boolean movingOnly, boolean hours) {
    this.movingOnly = movingOnly;
    this.hours = hours;
  }

  static ModalTransitTime of(boolean movingOnly, boolean hours) {
    return movingOnly ? (hours ? MOVING_HOURS : MOVING_SECONDS)
        : (hours ? COMPLETE_HOURS : COMPLETE_SECONDS);
  }

  static ModalTransitTime load(Properties parameters, String key) {
    try {
      return valueOf(parameters.getProperty(key, COMPLETE_SECONDS.name()));
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("Invalid transit-time definition: " + key, invalid);
    }
  }

  double duration(PathWeights weights) {
    double seconds = movingOnly ? weights.mvDuration : weights.getTransitTime();
    return hours ? seconds / 3600.0 : seconds;
  }

  double rateFromHourly(double hourlyRate) {
    return hours ? hourlyRate : hourlyRate / 3600.0;
  }

  String scope() {
    return movingOnly ? "Moving time only" : "Complete route duration";
  }

  String timeValueUnits() {
    return hours ? "cost units per hour" : "cost units per second";
  }

  String units() {
    return hours ? "hours" : "seconds";
  }
}
