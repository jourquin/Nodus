/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.Layer;
import com.bbn.openmap.layer.OMGraphicHandlerLayer;
import com.bbn.openmap.layer.legend.LegendLayer;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PostScriptProjectExporterTest {
  @TempDir Path directory;

  @Test
  void savesOneMapPageUsingApacheGraphics() throws Exception {
    Mercator projection = new Mercator(new LatLonPoint.Double(50, 5), 1000000, 321, 241);
    LegendLayer legend = new LegendLayer();
    Properties settings = new Properties();
    settings.setProperty("legend.map.title", "Freight network");
    legend.restoreSettings(settings);
    legend.setProjection(projection);
    legend.setVisible(true);

    Layer roads = new OMGraphicHandlerLayer() {
      @Override
      public void paint(Graphics graphics) {
        graphics.setColor(Color.RED);
        graphics.drawLine(20, 50, 280, 190);
      }
    };
    roads.setName("Roads");
    roads.setVisible(true);
    AtomicBoolean hiddenPainted = new AtomicBoolean();
    Layer hidden = new OMGraphicHandlerLayer() {
      @Override
      public void paint(Graphics graphics) {
        hiddenPainted.set(true);
      }
    };
    hidden.setVisible(false);

    Path file = directory.resolve("map.ps");
    assertTrue(PostScriptProjectExporter.export(file,
        new Layer[] {legend, roads, hidden}, projection, Color.WHITE,
        MapExportSupport.ExportProgress.silent(3)).isEmpty());

    String ps = Files.readString(file, StandardCharsets.ISO_8859_1);
    assertTrue(ps.startsWith("%!PS-Adobe-"));
    assertTrue(ps.contains("%%BoundingBox: 0 0 241 181"));
    assertTrue(ps.contains("%%Pages: 1"));
    assertTrue(ps.indexOf("%%EndComments") < ps.indexOf("%%BeginProlog"));
    assertTrue(ps.matches("(?s).*?/PageSize\\s*\\[241\\s+181\\].*"));
    assertTrue(ps.contains("%%Page: 1 1"));
    assertFalse(ps.contains("%%Page: 2 2"));
    assertTrue(ps.contains("showpage"));
    assertTrue(ps.stripTrailing().endsWith("%%EOF"));
    assertFalse(hiddenPainted.get());
  }

  @Test
  void retainsOpaqueVectorsAndFlattensOnlyAffectedRegionsInBothFormats() throws Exception {
    final Mercator projection = new Mercator(new LatLonPoint.Double(50, 5), 1000000, 800, 600);
    BufferedImage image = new BufferedImage(12, 12, BufferedImage.TYPE_INT_ARGB);
    image.setRGB(6, 6, new Color(0, 0, 255, 128).getRGB());
    AtomicBoolean alpha = new AtomicBoolean(false);
    Layer layer = new OMGraphicHandlerLayer() {
      @Override
      public void paint(Graphics graphics) {
        graphics.setColor(Color.RED);
        graphics.drawLine(20, 20, 780, 580);
        if (alpha.get()) {
          graphics.setColor(new Color(255, 255, 255, 128));
          graphics.fillRect(20, 20, 30, 30);
          graphics.drawImage(image, 200, 200, null);
        }
      }
    };
    layer.setName("Roads");
    layer.setVisible(true);
    Layer[] layers = {layer};
    Path opaque = directory.resolve("opaque.ps");
    PostScriptProjectExporter.export(opaque, layers, projection, Color.WHITE,
        MapExportSupport.ExportProgress.silent(1));
    String vector = Files.readString(opaque, StandardCharsets.ISO_8859_1);
    assertFalse(vector.contains("/ImageType 1"));
    alpha.set(true);
    Path transparent = directory.resolve("transparent.ps");
    PostScriptProjectExporter.export(transparent, layers, projection, Color.WHITE,
        MapExportSupport.ExportProgress.silent(1));
    String ps = Files.readString(transparent, StandardCharsets.ISO_8859_1);
    // The alpha shape and image are in different 64-point tiles. The page remains vector
    // outside those tiles, rather than becoming a single full-size bitmap.
    assertEquals(2, ps.split("/ImageType 1", -1).length - 1);
    assertTrue(ps.contains("/Width 256"));
    assertFalse(ps.contains("/Width 2400"));
    assertTrue(ps.contains("/Height 256"));
    Path eps = directory.resolve("transparent.eps");
    PostScriptProjectExporter.exportEps(eps, layers, projection, Color.WHITE,
        MapExportSupport.ExportProgress.silent(1));
    String encapsulated = Files.readString(eps, StandardCharsets.ISO_8859_1);
    assertTrue(encapsulated.startsWith("%!PS-Adobe-3.0 EPSF-3.0"));
    assertTrue(encapsulated.contains("%%BoundingBox: 0 0 600 450"));
    assertTrue(encapsulated.contains("/ImageType 1"));
    assertTrue(encapsulated.stripTrailing().endsWith("%%EOF"));
  }

}
