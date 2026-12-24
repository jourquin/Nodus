/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.Layer;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.dataAccess.shape.EsriPoint;
import com.bbn.openmap.dataAccess.shape.EsriPointList;
import com.bbn.openmap.dataAccess.shape.EsriPolyline;
import com.bbn.openmap.dataAccess.shape.EsriPolylineList;
import com.bbn.openmap.layer.image.MapTileLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import edu.uclouvain.core.nodus.compute.real.RealLink;
import edu.uclouvain.core.nodus.compute.real.RealNode;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

class GoogleEarthProjectExporterTest {
  @TempDir Path directory;

  @Test
  void exportsStyledResultsVisibilityAttributesAndScreenOverlays() throws Exception {
    EsriPolylineList lines = new EsriPolylineList();
    lines.add(link(-125.75, -4.5f, true));
    lines.add(link(0, 0, false));
    DbfTableModel lineModel = model();
    lineModel.addRecord(List.of(12, "Route d'été & <link>"));
    lineModel.addRecord(List.of(13, "Filtered"));
    final NodusEsriLayer roads = layer("Roads", lines, lineModel, true);

    final EsriPointList points = new EsriPointList();
    EsriPoint point = new EsriPoint(50.5, 4.5);
    point.setOval(true);
    point.setRadius(4);
    point.setLinePaint(Color.BLACK);
    point.setFillPaint(Color.YELLOW);
    point.setStroke(new BasicStroke(1));
    RealNode node = new RealNode();
    node.setResult(30.5);
    node.setSize(4);
    point.putAttribute(0, node);
    points.add(point);
    DbfTableModel pointModel = model();
    pointModel.addRecord(List.of(21, "Centre"));
    final NodusEsriLayer nodes = layer("Centroids", points, pointModel, false);

    MapTileLayer tiles = new MapTileLayer();
    tiles.setName("OpenStreetMap");
    tiles.setVisible(true);

    BufferedImage image = new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB);
    var paint = image.createGraphics();
    paint.setColor(Color.WHITE);
    paint.fillRect(12, 12, 120, 80);
    paint.fillRect(688, 12, 100, 40);
    paint.dispose();
    Mercator projection = new Mercator(new LatLonPoint.Double(50, 5), 1000000, 800, 600);
    Path file = directory.resolve("view.kmz");
    List<String> omitted = GoogleEarthProjectExporter.export(file, "Network",
        new Layer[] {roads, nodes, tiles}, projection, image);
    assertTrue(omitted.stream().anyMatch(message -> message.startsWith("Roads")));
    assertTrue(omitted.stream().anyMatch(message -> message.startsWith("OpenStreetMap")));

    try (ZipFile zip = new ZipFile(file.toFile());
        InputStream input = zip.getInputStream(zip.getEntry("doc.kml"))) {
      Element kml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
          .parse(input).getDocumentElement();
      assertEquals("http://www.opengis.net/kml/2.2", kml.getAttribute("xmlns"));
      Element view = first(kml, "LookAt");
      assertEquals(5, Double.parseDouble(text(view, "longitude")), 1e-8);
      assertEquals(50, Double.parseDouble(text(view, "latitude")), 1e-8);
      assertTrue(Double.parseDouble(text(view, "range")) > 0);
      NodeList folders = kml.getElementsByTagName("Folder");
      assertEquals(3, folders.getLength());
      assertEquals("0", text((Element) folders.item(1), "visibility"));

      NodeList marks = kml.getElementsByTagName("Placemark");
      assertEquals(3, marks.getLength());
      Element road = (Element) marks.item(0);
      assertEquals("Route d'été & <link>", text(road, "name"));
      assertEquals("1", text(road, "visibility"));
      assertEquals("ff0000ff", text(first(road, "LineStyle"), "color"));
      assertEquals(4.5, Double.parseDouble(text(first(road, "LineStyle"), "width")));
      assertEquals("-125.75", data(road, "result"));
      assertEquals("4.5", data(road, "_nodus_size_px"));
      String[] coordinate = text(first(road, "LineString"), "coordinates").split(" ")[0].split(",");
      assertEquals(4, Double.parseDouble(coordinate[0]), 1e-8);
      assertEquals(50, Double.parseDouble(coordinate[1]), 1e-8);
      assertEquals("0", text((Element) marks.item(1), "visibility"));

      Element centroid = (Element) marks.item(2);
      assertEquals("0", text(centroid, "visibility"));
      assertEquals("30.5", data(centroid, "result"));
      assertEquals("8.0", data(centroid, "_nodus_size_px"));
      String icon = text(first(centroid, "Icon"), "href");
      assertNotNull(zip.getEntry(icon));
      try (InputStream iconInput = zip.getInputStream(zip.getEntry(icon))) {
        BufferedImage decoded = ImageIO.read(iconInput);
        assertEquals(Color.YELLOW.getRGB(), decoded.getRGB(16, 16));
      }

      NodeList overlays = kml.getElementsByTagName("ScreenOverlay");
      assertEquals(2, overlays.getLength());
      Element left = (Element) overlays.item(0);
      Element right = (Element) overlays.item(1);
      assertEquals("pixels", first(left, "screenXY").getAttribute("xunits"));
      assertEquals("12.0", first(left, "screenXY").getAttribute("x"));
      assertEquals("insetPixels", first(right, "screenXY").getAttribute("xunits"));
      assertEquals("90.0", first(right, "screenXY").getAttribute("x"));
      assertNotNull(zip.getEntry(text(first(left, "Icon"), "href")));
      assertNotNull(zip.getEntry(text(first(right, "Icon"), "href")));
    }
    assertFalse(lines.get(1).isVisible());
    assertEquals(-125.75, ((RealLink) lines.get(0).getAttribute(0)).getResult());
  }

  @Test
  void preservesMultipartPolygonsAndHoles() throws Exception {
    Path file = directory.resolve("polygons.kmz");
    Mercator projection = new Mercator(new LatLonPoint.Double(50, 5), 1000000, 800, 600);
    List<List<Double>> shell = List.of(
        List.of(4.0, 50.0), List.of(5.0, 50.0), List.of(5.0, 51.0),
        List.of(4.0, 51.0), List.of(4.0, 50.0));
    List<List<Double>> hole = List.of(
        List.of(4.2, 50.2), List.of(4.2, 50.5), List.of(4.5, 50.5),
        List.of(4.5, 50.2), List.of(4.2, 50.2));
    List<List<Double>> island = List.of(
        List.of(6.0, 50.0), List.of(7.0, 50.0), List.of(7.0, 51.0),
        List.of(6.0, 51.0), List.of(6.0, 50.0));
    Map<String, Object> geometry = Map.of("type", "MultiPolygon",
        "coordinates", List.of(List.of(shell, hole), List.of(island)));
    MapExportSupport.Symbol symbol = new MapExportSupport.Symbol(
        Color.BLACK, Color.GREEN, null, new BasicStroke(1), false, 0);
    MapExportSupport.writeArchive(file, zip -> {
      KmlProjectWriter project = new KmlProjectWriter(zip, "Regions", projection);
      project.placemark("Region", true, MapExportGeometry.Type.POLYGON, symbol,
          geometry, Map.of(), null, 0);
      project.finish();
    });
    try (ZipFile zip = new ZipFile(file.toFile());
        InputStream input = zip.getInputStream(zip.getEntry("doc.kml"))) {
      Element kml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
          .parse(input).getDocumentElement();
      Element multi = first(kml, "MultiGeometry");
      assertEquals(2, multi.getElementsByTagName("Polygon").getLength());
      assertEquals(2, multi.getElementsByTagName("outerBoundaryIs").getLength());
      assertEquals(1, multi.getElementsByTagName("innerBoundaryIs").getLength());
      assertEquals("ff00ff00", text(first(kml, "PolyStyle"), "color"));
    }
  }

  private static Element first(Element element, String name) {
    return (Element) element.getElementsByTagName(name).item(0);
  }

  private static String text(Element element, String name) {
    return first(element, name).getTextContent();
  }

  private static String data(Element mark, String name) {
    NodeList entries = mark.getElementsByTagName("Data");
    for (int i = 0; i < entries.getLength(); i++) {
      Element entry = (Element) entries.item(i);
      if (entry.getAttribute("name").equals(name)) {
        return text(entry, "value");
      }
    }
    throw new AssertionError("Missing data field: " + name);
  }

  private static DbfTableModel model() {
    DbfTableModel model = new DbfTableModel(2);
    model.setColumnName(0, "NUM");
    model.setType(0, DbfTableModel.TYPE_NUMERIC);
    model.setColumnName(1, "NAME");
    model.setType(1, DbfTableModel.TYPE_CHARACTER);
    return model;
  }

  private static NodusEsriLayer layer(String name, EsriGraphicList graphics, DbfTableModel model,
      boolean visible) {
    NodusEsriLayer layer = new NodusEsriLayer() {
      @Override
      public synchronized EsriGraphicList getEsriGraphicList() {
        return graphics;
      }

      @Override
      public DbfTableModel getModel() {
        return model;
      }

      @Override
      public boolean isDisplayResults() {
        return true;
      }
    };
    layer.setName(name);
    layer.setVisible(visible);
    return layer;
  }

  private static EsriPolyline link(double result, float size, boolean visible) {
    EsriPolyline link = new EsriPolyline(new double[] {50, 4, 51, 5},
        OMGraphic.DECIMAL_DEGREES, OMGraphic.LINETYPE_STRAIGHT);
    link.setVisible(visible);
    link.setLinePaint(Color.RED);
    link.setStroke(new BasicStroke(visible ? Math.abs(size) : 1,
        BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] {3, 2}, 0));
    RealLink data = new RealLink();
    data.setResult(result);
    data.setSize(size);
    link.putAttribute(0, data);
    return link;
  }
}
