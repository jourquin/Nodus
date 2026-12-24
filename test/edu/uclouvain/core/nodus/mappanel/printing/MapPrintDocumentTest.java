/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.printing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.Layer;
import com.bbn.openmap.layer.OMGraphicHandlerLayer;
import com.bbn.openmap.layer.legend.LegendLayer;
import com.bbn.openmap.layer.policy.PanningImageRenderPolicy;
import com.bbn.openmap.layer.shape.EsriLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.omGraphics.OMLine;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.print.PageFormat;
import java.awt.print.Printable;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import javax.print.attribute.standard.MediaSizeName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapPrintDocumentTest {
  @TempDir Path directory;

  @Test
  void landscapeMarginsAndCenteredFitUsePhysicalPageCoordinates() {
    PageFormat page = MapPrintLayout.pageFormat(MediaSizeName.ISO_A4, true,
        new MapPrintLayout.Margins(12, 23, 34, 45));
    double pointsPerMm = 72.0 / 25.4;
    assertEquals(297 * pointsPerMm, page.getWidth(), 0.02);
    assertEquals(210 * pointsPerMm, page.getHeight(), 0.02);
    assertEquals(12 * pointsPerMm, page.getImageableX(), 0.02);
    assertEquals(23 * pointsPerMm, page.getImageableY(), 0.02);
    assertEquals((297 - 12 - 34) * pointsPerMm, page.getImageableWidth(), 0.02);
    assertEquals((210 - 23 - 45) * pointsPerMm, page.getImageableHeight(), 0.02);

    MapPrintLayout fit = new MapPrintLayout(page, 100, true);
    Rectangle2D bounds = fit.mapBounds(800, 600);
    assertEquals(800.0 / 600, bounds.getWidth() / bounds.getHeight(), 0.0001);
    assertEquals(page.getImageableHeight(), bounds.getHeight(), 0.001);
    assertEquals(page.getImageableX() + page.getImageableWidth() / 2,
        bounds.getCenterX(), 0.001);
    Rectangle2D reduced = new MapPrintLayout(page, 75, false).mapBounds(800, 600);
    assertEquals(bounds.getWidth() * 0.75, reduced.getWidth(), 0.001);
    assertEquals(page.getImageableX(), reduced.getX(), 0.001);
    assertEquals(page.getImageableY(), reduced.getY(), 0.001);
  }

  @Test
  void capturedMapPrintsFromTheSamePageLayoutAndSavesAPdf() throws Exception {
    final Mercator projection = new Mercator(new LatLonPoint.Double(50, 5), 1000000, 800, 600);
    OMLine line = new OMLine(50, 4.9, 50.1, 5.1, OMGraphic.LINETYPE_STRAIGHT);
    line.setLinePaint(Color.RED);
    line.setStroke(new BasicStroke(5));
    OMGraphicList lines = new OMGraphicList();
    lines.add(line);
    lines.generate(projection);
    EsriLayer roads = new EsriLayer();
    roads.setName("Roads");
    roads.setProjection(projection);
    roads.setList(lines);
    roads.setRenderPolicy(new PanningImageRenderPolicy(roads));
    roads.setVisible(true);

    final LegendLayer legend = new LegendLayer();
    Properties settings = new Properties();
    settings.setProperty("legend.map.title", "Freight network");
    settings.setProperty("legend.compass.visible", "true");
    settings.setProperty("legend.scale.visible", "true");
    legend.restoreSettings(settings);
    legend.setProjection(projection);
    legend.setVisible(true);

    Layer tiles = new OMGraphicHandlerLayer() {
      @Override
      public void paint(Graphics graphics) {
        BufferedImage tile = new BufferedImage(30, 30, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = tile.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 30, 30);
        g.dispose();
        graphics.drawImage(tile, 30, 30, null);
      }
    };
    tiles.setName("Tiles");
    tiles.setVisible(true);
    Layer hidden = new OMGraphicHandlerLayer() {
      @Override
      public void paint(Graphics graphics) {
        graphics.setColor(Color.MAGENTA);
        graphics.fillRect(0, 0, 800, 600);
      }
    };
    hidden.setVisible(false);

    final MapPrintDocument document = MapPrintDocument.capture(
        new Layer[] {legend, roads, hidden, tiles}, projection, Color.WHITE);
    roads.setVisible(false);
    tiles.setVisible(false);
    legend.setVisible(false);
    PageFormat page = MapPrintLayout.pageFormat(MediaSizeName.ISO_A4, true,
        new MapPrintLayout.Margins(10, 10, 10, 10));
    MapPrintLayout layout = new MapPrintLayout(page, 100, true);
    BufferedImage image = new BufferedImage(
        (int) Math.ceil(page.getWidth()), (int) Math.ceil(page.getHeight()),
        BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = image.createGraphics();
    try {
      graphics.setColor(Color.WHITE);
      graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
      Printable printable = document.printable(layout);
      assertEquals(Printable.NO_SUCH_PAGE, printable.print(graphics, page, 1));
      assertEquals(Printable.PAGE_EXISTS, printable.print(graphics, page, 0));
    } finally {
      graphics.dispose();
    }

    assertTrue(containsColor(image, Color.RED), "Cached roads remain vector-painted");
    assertTrue(containsColor(image, Color.BLUE), "Embedded raster tile is visible");
    assertFalse(containsColor(image, Color.MAGENTA), "Hidden layers are omitted");
    assertEquals(Color.WHITE.getRGB(), image.getRGB(5, 5));

    Path output = directory.resolve("map.pdf");
    document.savePdf(output, "Freight network", layout);
    String pdf = Files.readString(output, StandardCharsets.ISO_8859_1);
    assertTrue(pdf.startsWith("%PDF-"));
    assertTrue(pdf.contains("/MediaBox"));
    assertTrue(pdf.contains("/Subtype /Image"));
    assertTrue(pdf.contains("/Count 1"));
    assertTrue(pdf.contains("%%EOF"));
  }

  private static boolean containsColor(BufferedImage image, Color color) {
    for (int y = 0; y < image.getHeight(); y++) {
      for (int x = 0; x < image.getWidth(); x++) {
        if (image.getRGB(x, y) == color.getRGB()) {
          return true;
        }
      }
    }
    return false;
  }
}
