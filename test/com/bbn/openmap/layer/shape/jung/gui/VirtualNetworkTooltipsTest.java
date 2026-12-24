/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer.shape.jung.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.bbn.openmap.layer.shape.jung.JungVirtualLink;
import com.bbn.openmap.layer.shape.jung.JungVirtualNode;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VirtualNetworkTooltipsTest {
  private final VirtualNetworkTooltips tooltips =
      new VirtualNetworkTooltips(
          Map.of(
                  "mode.1", "Road & rail",
                  "mode.2", "IWW",
                  "mode.3", " ",
                  "mode.0", "Ignored",
                  "means.1,4", "Truck <large>",
                  "means.2,4", "CEMT IV",
                  "means.0,0", "Ignored")
              ::get);

  @Test
  void vertexShowsNamesWithIdsAndFallsBackForUnnamedOrSpecialValues() {
    assertEquals(
        "<html>Node 7<br>Link 42<br>Mode 1 (Road &amp; rail)<br>Means 4 (Truck &lt;large&gt;)"
            + "<br>Transport service 5</html>",
        tooltips.vertex("7:42:1:4:5"));
    assertEquals(
        "<html>Node 7<br>Link 42<br>Mode 3<br>Means 4</html>",
        tooltips.vertex("7:42:3:4:0"));
    assertEquals(
        "<html>Node -7<br>Link 0<br>Mode 0<br>Means 0</html>",
        tooltips.vertex("-7:0:0:0:0"));
  }

  @Test
  void edgeUsesEachEndpointsModeForItsMeansNameAndKeepsTrafficDetails() {
    JungVirtualNode from = new JungVirtualNode(7, 42, (byte) 1, (byte) 4, 5);
    JungVirtualNode to = new JungVirtualNode(8, 43, (byte) 2, (byte) 4, 0);
    JungVirtualLink edge = new JungVirtualLink(from, to, 12.6, Double.NaN, 2.4, 0);

    assertEquals(
        "<html>From: Node 7, Link 42, Mode 1 (Road &amp; rail), Means 4 (Truck &lt;large&gt;), "
            + "Transport service 5<br>To: Node 8, Link 43, Mode 2 (IWW), Means 4 (CEMT IV)"
            + "<br>Quantity: 13<br>Vehicles: 2<br>Unit cost: —</html>",
        tooltips.edge(edge));
  }
}
