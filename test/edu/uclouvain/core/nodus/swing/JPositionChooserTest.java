/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.uclouvain.swing.JPositionChooser;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class JPositionChooserTest {
  @Test
  void compactModeKeepsAllPositionsSelectableAndUsesLessSpace() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          JPositionChooser chooser =
              new JPositionChooser(
                  JPositionChooser.SIX_POSITIONS, JPositionChooser.Position.TOP_RIGHT);
          List<Object> modeChanges = new ArrayList<>();
          chooser.addPropertyChangeListener(
              JPositionChooser.COMPACT_PROPERTY, event -> modeChanges.add(event.getNewValue()));
          assertFalse(chooser.isCompact());
          Dimension normalSize = chooser.getPreferredSize();
          chooser.setCompact(true);

          assertEquals(JPositionChooser.Position.TOP_RIGHT, chooser.getPosition());
          assertTrue(chooser.getPreferredSize().width < normalSize.width);
          assertTrue(chooser.getPreferredSize().height < normalSize.height);
          assertEquals(6, chooser.getComponentCount());
          ((JToggleButton) chooser.getComponent(4)).doClick(0);
          assertEquals(JPositionChooser.Position.BOTTOM_CENTER, chooser.getPosition());

          chooser.setNumberOfPositions(JPositionChooser.NINE_POSITIONS);
          assertEquals(9, chooser.getComponentCount());
          ((JToggleButton) chooser.getComponent(4)).doClick(0);
          assertEquals(JPositionChooser.Position.CENTER, chooser.getPosition());
          chooser.setCompact(false);
          assertEquals(JPositionChooser.Position.CENTER, chooser.getPosition());
          assertEquals(List.of(true, false), modeChanges);
        });
  }
}
