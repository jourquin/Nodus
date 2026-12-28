/*
 * Copyright (c) 2026-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer.legend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.layer.legend.NetworkLegend.Grouping;
import com.bbn.openmap.layer.legend.ResultMapDecoration.NetworkEntry;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer.LegendSymbol;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class NetworkLegendTest {
  @Test
  void mixedModesShareSwatchesAndNodeLabelsComeFromLayerAndStyleNames() {
    LegendSymbol blue = line(Color.BLUE);
    LegendSymbol red = line(Color.RED);
    LegendSymbol point =
        new LegendSymbol(true, true, 3, Color.BLACK, Color.GREEN, null, new BasicStroke(1));
    final LegendSymbol square =
        new LegendSymbol(true, false, 3, Color.BLACK, null, null, new BasicStroke(1));
    Map<LegendSymbol, List<Integer>> links = new LinkedHashMap<>();
    links.put(blue, List.of(1, 2));
    links.put(red, List.of(3));
    Map<LegendSymbol, List<Integer>> points = new LinkedHashMap<>();
    points.put(point, List.of(4));
    points.put(square, List.of(8, 9));
    NodusEsriLayer connectors = layer("Connectors", links);
    NodusEsriLayer networkNodes = layer("Network nodes", points);
    Properties properties = new Properties();
    properties.setProperty("mode.1", "Road");
    properties.setProperty("mode.3", "Rail");
    NetworkLegend legend =
        new NetworkLegend(
            new NodusEsriLayer[] {connectors},
            new NodusEsriLayer[] {networkNodes},
            properties,
            id -> id == 4 ? "Station" : null);
    assertEquals(
        List.of(
            new NetworkEntry("Connectors (Road, 2)", blue),
            new NetworkEntry("Connectors (Rail)", red),
            new NetworkEntry("Network nodes (Station)", point),
            new NetworkEntry("Network nodes", square)),
        legend.entries(true, layer -> true, Grouping.BY_LAYER));
    assertEquals(
        List.of(new NetworkEntry("Connectors (Road, 2)", blue),
            new NetworkEntry("Connectors (Rail)", red)),
        legend.entries(true, layer -> layer == connectors, Grouping.BY_LAYER));
    connectors.setVisible(false);
    assertEquals(
        List.of(
            new NetworkEntry("Network nodes", point), new NetworkEntry("Network nodes", square)),
        legend.entries(false, layer -> true, Grouping.BY_LAYER));
  }

  @Test
  void groupingAcrossLayersDeduplicatesRoadStylesAndNamesTheLayersSharingNodeSymbols() {
    LegendSymbol blue = line(Color.BLUE);
    LegendSymbol red = line(Color.RED);
    final NodusEsriLayer roads = layer("Roads", Map.of(blue, List.of(1)));
    Map<LegendSymbol, List<Integer>> connectorSymbols = new LinkedHashMap<>();
    connectorSymbols.put(blue, List.of(1));
    connectorSymbols.put(red, List.of(1, 2));
    NodusEsriLayer connectors = layer("Road connectors", connectorSymbols);
    NodusEsriLayer hiddenLinks = layer("Hidden", Map.of(line(Color.ORANGE), List.of(1, 3)));
    hiddenLinks.setVisible(false);
    LegendSymbol point =
        new LegendSymbol(true, true, 3, Color.BLACK, Color.GREEN, null, new BasicStroke(1));
    NodusEsriLayer centroids = layer("Centroids", Map.of(point, List.of(4)));
    NodusEsriLayer terminals = layer("Terminals", Map.of(point, List.of(9)));
    Properties properties = new Properties();
    properties.setProperty("mode.1", "Road");
    NetworkLegend legend =
        new NetworkLegend(
            new NodusEsriLayer[] {roads, connectors, hiddenLinks},
            new NodusEsriLayer[] {centroids, terminals},
            properties,
            id -> null);
    Grouping grouped = new Grouping(true, true);
    assertEquals(
        List.of(
            new NetworkEntry("Road", List.of(blue, red)),
            new NetworkEntry("2", red),
            new NetworkEntry("Centroids, Terminals", point)),
        legend.entries(true, layer -> true, grouped));
    assertEquals(
        List.of(new NetworkEntry("Road", blue), new NetworkEntry("Centroids", point)),
        legend.entries(true, layer -> layer == roads || layer == centroids, grouped));
    assertEquals(
        List.of(
            new NetworkEntry("Road", List.of(blue, red)),
            new NetworkEntry("2", red),
            new NetworkEntry("Centroids", point),
            new NetworkEntry("Terminals", point)),
        legend.entries(true, layer -> true, new Grouping(true, false)));
  }

  @Test
  void savedModeGroupingDrawsDifferentStylesBesideTheSameLabel() {
    NodusEsriLayer roads = layer("Roads", Map.of(line(Color.BLUE), List.of(1)));
    NodusEsriLayer connectors = layer("Road connectors", Map.of(line(Color.RED), List.of(1)));
    LegendLayer legend = new LegendLayer();
    legend.setNetwork(
        new NodusEsriLayer[] {roads, connectors},
        new NodusEsriLayer[0],
        new Properties(),
        id -> null);
    Mercator projection = new Mercator(new LatLonPoint.Double(), 100000, 320, 160);
    legend.setProjection(projection);
    BufferedImage byLayer = render(legend, projection);
    List<Integer> blueRowsByLayer = swatchRows(byLayer, Color.BLUE);
    List<Integer> redRowsByLayer = swatchRows(byLayer, Color.RED);
    assertFalse(blueRowsByLayer.isEmpty(), "The Roads swatch is visible");
    assertFalse(redRowsByLayer.isEmpty(), "The Road connectors swatch is visible");
    assertTrue(
        blueRowsByLayer.get(blueRowsByLayer.size() - 1) < redRowsByLayer.get(0),
        "The layer swatches occupy separate rows in layer order");

    Properties settings = new Properties();
    settings.setProperty("legend.links.byMode", "true");
    settings.setProperty("legend.nodes.bySymbol", "true");
    legend.restoreSettings(settings);
    BufferedImage byMode = render(legend, projection);
    List<Integer> blueRowsByMode = swatchRows(byMode, Color.BLUE);
    assertFalse(blueRowsByMode.isEmpty(), "The grouped swatches are visible");
    assertEquals(blueRowsByMode, swatchRows(byMode, Color.RED),
        "The blue and red swatches share one row in the grouped legend");
    Properties saved = new Properties();
    legend.saveSettings(saved);
    assertEquals("true", saved.getProperty("legend.links.byMode"));
    assertEquals("true", saved.getProperty("legend.nodes.bySymbol"));

    legend.restoreSettings(new Properties());
    legend.saveSettings(saved);
    assertFalse(saved.containsKey("legend.links.byMode"));
    assertFalse(saved.containsKey("legend.nodes.bySymbol"));
  }

  @Test
  void layerPaintsBaseSymbolsAndHidingTheNetworkRemovesThem() {
    NodusEsriLayer roads = layer("Roads", Map.of(line(Color.BLUE), List.of(1)));
    LegendLayer legend = new LegendLayer();
    legend.setNetwork(
        new NodusEsriLayer[] {roads}, new NodusEsriLayer[0], new Properties(), id -> null);
    Mercator projection = new Mercator(new LatLonPoint.Double(), 100000, 320, 160);
    legend.setProjection(projection);
    BufferedImage image = render(legend, projection);
    assertFalse(swatchRows(image, Color.BLUE).isEmpty(), "The card shows the network's line color");
    roads.setVisible(false);
    BufferedImage hidden = render(legend, projection);
    int[] pixels = hidden.getRGB(0, 0, hidden.getWidth(), hidden.getHeight(), null, 0,
        hidden.getWidth());
    assertTrue(IntStream.of(pixels).noneMatch(pixel -> (pixel >>> 24) != 0),
        "The legend card disappears when its only layer is hidden");
  }

  /** Locates swatches without assuming that every platform has the same font metrics. */
  private static List<Integer> swatchRows(BufferedImage image, Color color) {
    int rgb = color.getRGB();
    return IntStream.range(0, image.getHeight())
        .filter(y -> IntStream.range(0, image.getWidth()).anyMatch(x -> image.getRGB(x, y) == rgb))
        .boxed()
        .toList();
  }

  private static BufferedImage render(LegendLayer legend, Mercator projection) {
    BufferedImage image = new BufferedImage(320, 160, BufferedImage.TYPE_INT_ARGB);
    Graphics2D graphics = image.createGraphics();
    try {
      legend.renderDataForProjection(projection, graphics);
    } finally {
      graphics.dispose();
    }
    return image;
  }

  private static LegendSymbol line(Color color) {
    return new LegendSymbol(false, false, 0, color, null, null, new BasicStroke(3));
  }

  private static NodusEsriLayer layer(String name, Map<LegendSymbol, List<Integer>> symbols) {
    NodusEsriLayer layer = new NodusEsriLayer() {
      private static final long serialVersionUID = 1L;

      @Override
      public Map<LegendSymbol, List<Integer>> getLegendSymbols() {
        return symbols;
      }

      @Override
      public boolean getStyleRendering() {
        return true;
      }
    };
    layer.setName(name);
    layer.setVisible(true);
    return layer;
  }
}
