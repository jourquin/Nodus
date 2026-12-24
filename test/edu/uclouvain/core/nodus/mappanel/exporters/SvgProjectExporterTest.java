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
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

class SvgProjectExporterTest {
  @TempDir Path directory;

  @Test
  void exportsEditableLayersAndLegendOverEmbeddedRaster() throws Exception {
    OMLine line = new OMLine(50, 4.9, 50.1, 5.1, OMGraphic.LINETYPE_STRAIGHT);
    line.setLinePaint(Color.RED);
    line.setStroke(new BasicStroke(4.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10,
        new float[] {3, 2}, 0));
    OMLine filtered = new OMLine(50, 4.8, 50.1, 5.2, OMGraphic.LINETYPE_STRAIGHT);
    filtered.setLinePaint(Color.MAGENTA);
    filtered.setVisible(false);
    OMGraphicList lines = new OMGraphicList();
    lines.add(line);
    lines.add(filtered);
    Mercator projection = new Mercator(new LatLonPoint.Double(50, 5), 1000000, 800, 600);
    lines.generate(projection);

    EsriLayer roads = new EsriLayer();
    roads.setName("Roads & rail");
    roads.setProjection(projection);
    roads.setList(lines);
    roads.setVisible(true);
    // Cached vector layers must still export editable geometry.
    roads.setRenderPolicy(new PanningImageRenderPolicy(roads));

    LegendLayer legend = new LegendLayer();
    Properties settings = new Properties();
    settings.setProperty("legend.map.title", "Freight & transport");
    legend.restoreSettings(settings);
    legend.setProjection(projection);
    legend.setVisible(true);

    Layer background = new OMGraphicHandlerLayer() {
      @Override
      public void paint(Graphics graphics) {
        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, Color.BLUE.getRGB());
        graphics.drawImage(image, 0, 0, null);
      }
    };
    background.setName("Tiles");
    background.setVisible(true);
    Layer hidden = new OMGraphicHandlerLayer();
    hidden.setName("Hidden layer");
    hidden.setVisible(false);

    Path file = directory.resolve("map.svg");
    assertTrue(SvgProjectExporter.export(file, new Layer[] {legend, roads, hidden, background},
        projection, Color.WHITE, MapExportSupport.ExportProgress.silent(4)).isEmpty());

    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    Element svg = factory.newDocumentBuilder().parse(file.toFile()).getDocumentElement();
    assertEquals("http://www.w3.org/2000/svg", svg.getNamespaceURI());
    assertEquals("0 0 800 600", svg.getAttribute("viewBox").replace(".0", ""));
    NodeList groups = svg.getElementsByTagNameNS(svg.getNamespaceURI(), "g");
    String namespace = "http://www.inkscape.org/namespaces/inkscape";
    List<String> layerNames = new ArrayList<>();
    for (int i = 0; i < groups.getLength(); i++) {
      Element group = (Element) groups.item(i);
      if ("layer".equals(group.getAttributeNS(namespace, "groupmode"))) {
        layerNames.add(group.getAttributeNS(namespace, "label"));
      }
    }
    assertEquals(List.of("Background", "Tiles", "Roads & rail", legend.getName()), layerNames);
    assertTrue(svg.getTextContent().contains("Freight & transport"));
    assertTrue(svg.getElementsByTagNameNS(svg.getNamespaceURI(), "text").getLength() > 0);
    assertEquals(1, svg.getElementsByTagNameNS(svg.getNamespaceURI(), "image").getLength());

    String contents = Files.readString(file);
    assertTrue(contents.contains("data:image/png;base64,"));
    assertTrue(contents.contains("stroke-dasharray"));
    assertTrue(contents.contains("font-family: Arial, Liberation Sans, sans-serif"));
    assertTrue(contents.contains("stroke-width:4.5"));
    assertFalse(contents.contains("Hidden layer"));
    assertFalse(contents.contains("rgb(255,0,255)"));
    assertFalse(filtered.isVisible());
  }
}
