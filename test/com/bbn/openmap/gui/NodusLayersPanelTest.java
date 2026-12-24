/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.Layer;
import com.bbn.openmap.LayerHandler;
import com.bbn.openmap.MapBean;
import com.bbn.openmap.layer.legend.LegendLayer;
import javax.swing.ButtonGroup;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class NodusLayersPanelTest {
  @Test
  void legendBulbTogglesMapVisibilityWithoutRemovingTheProjectLayer() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          assertLegendBulbWorks(false);
          assertLegendBulbWorks(true);
        });
  }

  private static void assertLegendBulbWorks(boolean showStatus) {
    LegendLayer legend = new LegendLayer();
    LayerHandler handler = new LayerHandler();
    MapBean map = new MapBean(false);
    handler.setSynchronousThreading(true);
    handler.setLayers(new Layer[] {legend});
    handler.addLayerListener(map);

    NodusLayersPanel panel = new NodusLayersPanel(null);
    panel.showStatus = showStatus;
    LayerPane pane = panel.createLayerPaneForLayer(legend, handler, new ButtonGroup());
    try {
      assertFalse(legend.isRemovable());
      assertTrue(pane.onoffButton.isEnabled());
      assertSame(LayerStatusPane.layerDone, pane.onoffButton.getSelectedIcon());
      assertTrue(pane.isLayerOn());
      assertSame(legend, map.getComponent(0));

      pane.onoffButton.doClick(0);
      assertFalse(pane.isLayerOn());
      assertFalse(legend.isVisible());
      assertEquals(0, map.getComponentCount());
      assertTrue(handler.hasLayer(legend));

      pane.onoffButton.doClick(0);
      assertTrue(pane.isLayerOn());
      assertTrue(legend.isVisible());
      assertSame(legend, map.getComponent(0));
    } finally {
      pane.cleanup();
      handler.removeLayerListener(map);
      map.dispose();
      legend.dispose();
    }
  }
}
