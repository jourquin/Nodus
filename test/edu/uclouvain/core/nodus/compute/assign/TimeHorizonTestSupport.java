/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 *
 * This file is part of Nodus, distributed under the GNU General Public License,
 * version 3 or later. See http://www.gnu.org/licenses/.
 */

package edu.uclouvain.core.nodus.compute.assign;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.Environment;
import java.text.MessageFormat;

/** Checks localized horizon totals from both the coordinator and the workers. */
public final class TimeHorizonTestSupport {
  private TimeHorizonTestSupport() {}

  public static void assertHorizonSummary(
      String output,
      int group,
      int odClass,
      int startMinutes,
      int endMinutes,
      int outsideDepartures,
      double outsideQuantity,
      int unfinishedRoutes,
      double unfinishedQuantity) {
    String pattern =
        Environment.getI18n().get(
            Assignment.class,
            "Time_horizon_summary",
            "Time-dependent assignment (group {0}, class {1}, window [{2}, {3}) minutes): "
                + "{4} OD demands depart outside the window (quantity {5}); "
                + "{6} OD demands have unfinished routes (quantity {7}). "
                + "Only the accepted route prefixes are assigned. Examples (at most 3):");
    String summary =
        MessageFormat.format(
            pattern,
            group,
            odClass,
            Integer.toString(startMinutes),
            Integer.toString(endMinutes),
            outsideDepartures,
            outsideQuantity,
            unfinishedRoutes,
            unfinishedQuantity);
    assertTrue(output.lines().anyMatch(summary::equals), output);
  }
}
