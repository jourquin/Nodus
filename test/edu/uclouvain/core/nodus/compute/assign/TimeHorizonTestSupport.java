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

  /**
   * Asserts that the assignment output contains the expected localized time horizon summary.
   *
   * @param output the captured assignment output
   * @param group the commodity group
   * @param odClass the origin-destination class
   * @param startMinutes the inclusive start of the assignment window in minutes
   * @param endMinutes the exclusive end of the assignment window in minutes
   * @param outsideDepartures the number of demands departing outside the window
   * @param outsideQuantity the total quantity of demands departing outside the window
   * @param unfinishedRoutes the number of demands with unfinished routes
   * @param unfinishedQuantity the total quantity of demands with unfinished routes
   */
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
