/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU General Public License, version 3
 * or later. See http://www.gnu.org/licenses/.
 */

package edu.uclouvain.core.nodus.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HeapMemoryMonitorTest {
  @Test
  void pressureRequiresSustainedHighRetainedMemoryAndWarnsOnlyOnce() {
    HeapMemoryMonitor.Pressure pressure = new HeapMemoryMonitor.Pressure();
    assertFalse(pressure.record(95, 100, 0));
    assertFalse(pressure.record(96, 100, 1_000_000_000L));
    assertFalse(pressure.record(92, 100, 2_000_000_000L));
    assertFalse(pressure.record(40, 100, 3_000_000_000L));
    assertFalse(pressure.record(93, 100, 4_000_000_000L));
    assertFalse(pressure.record(95, 100, 8_000_000_000L));
    assertTrue(pressure.record(90, 100, 9_000_000_000L));
    assertFalse(pressure.record(98, 100, 15_000_000_000L));
  }

  @Test
  void recommendationsPreferAutomaticSizingAndLeaveRamForOtherProcesses() {
    assertEquals(29491, HeapMemoryMonitor.recommendedMaximum(6144, 65536, 29491));
    assertEquals(42598, HeapMemoryMonitor.recommendedMaximum(29491, 65536, 29491));
    assertEquals(0, HeapMemoryMonitor.recommendedMaximum(42000, 65536, 29491));
    assertEquals(0, HeapMemoryMonitor.recommendedMaximum(2048, 0, 0));
  }
}
