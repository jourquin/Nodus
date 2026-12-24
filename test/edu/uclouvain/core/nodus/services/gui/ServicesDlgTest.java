/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.services.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.Map;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class ServicesDlgTest {
  @Test
  void dropdownsDisplayNamesWithoutChangingModeAndMeansIds() throws Exception {
    SwingUtilities.invokeAndWait(() -> {
      var modes = new JComboBox<>(new String[] {"", "2", "3"});
      var means = new JComboBox<>(new String[] {"-1", "4", "5"});
      Map<String, String> properties = Map.of(
          "mode.2", "IWW", "mode.3", "  ", "means.2,4", "CEMT IV", "means.3,4", "Wagon");
      ServicesDlg.installModeMeansRenderers(modes, means, properties::get);
      assertEquals("", label(modes, "", 0));
      assertEquals("IWW", label(modes, "2", 1));
      assertEquals("3", label(modes, "3", 2));
      modes.setSelectedItem("2");
      means.setSelectedItem("4");
      assertEquals("CEMT IV", label(means, "4", -1));
      assertEquals("4", means.getSelectedItem());
      assertEquals("2", modes.getSelectedItem());
      assertEquals("-1", label(means, "-1", 0));
      assertEquals("5", label(means, "5", 2));
      modes.setSelectedItem("3");
      assertEquals("Wagon", label(means, "4", 1));
    });
  }

  private static String label(JComboBox<String> choices, String value, int index) {
    return assertInstanceOf(JLabel.class, choices.getRenderer().getListCellRendererComponent(
        new JList<>(), value, index, false, false)).getText();
  }
}
