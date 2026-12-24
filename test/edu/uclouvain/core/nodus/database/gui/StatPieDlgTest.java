/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.database.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.bbn.openmap.Environment;
import java.text.MessageFormat;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class StatPieDlgTest {
  @Test
  void statisticsUseModeSpecificMeansNamesAndNumericFallbacks() {
    Map<String, String> properties = Map.of(
        "mode.2", " IWW ", "means.2,4", " CEMT IV ", "means.3,4", " Other vessel ");
    Set<String> used = new HashSet<>();
    assertEquals("IWW", StatPieDlg.chartLabel(properties::get, 2, -1, used));
    assertEquals("IWW, CEMT IV", StatPieDlg.chartLabel(properties::get, 2, 4, used));
    String fallback = Environment.getI18n().get(StatPieDlg.class, "Means", "Means {0}");
    assertEquals("IWW, " + MessageFormat.format(fallback, 5),
        StatPieDlg.chartLabel(properties::get, 2, 5, used));
    assertEquals("Mode 3, Other vessel", StatPieDlg.chartLabel(properties::get, 3, 4, used));
  }

  @Test
  void equalConfiguredNamesStillIdentifyDistinctSlices() {
    Map<String, String> properties = Map.of(
        "mode.2", "IWW", "means.2,4", "Barge", "means.2,5", "Barge");
    Set<String> used = new HashSet<>();
    String first = StatPieDlg.chartLabel(properties::get, 2, 4, used);
    String second = StatPieDlg.chartLabel(properties::get, 2, 5, used);
    assertNotEquals(first, second);
    assertEquals("IWW, Barge (2,5)", second);
  }
}
