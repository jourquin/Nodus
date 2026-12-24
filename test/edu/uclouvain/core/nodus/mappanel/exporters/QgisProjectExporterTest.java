/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.Layer;
import com.bbn.openmap.dataAccess.mapTile.OSMMapTileCoordinateTransform;
import com.bbn.openmap.dataAccess.mapTile.StandardMapTileFactory;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.dataAccess.shape.EsriPolyline;
import com.bbn.openmap.dataAccess.shape.EsriPolylineList;
import com.bbn.openmap.layer.image.MapTileLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import edu.uclouvain.core.nodus.compute.real.RealLink;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipFile;
import javax.xml.parsers.DocumentBuilderFactory;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

class QgisProjectExporterTest {
  @TempDir Path directory;

  @Test
  void exportsOriginalCoordinatesAttributesResultsFiltersAndDecorations() throws Exception {
    final EsriPolylineList graphics = new EsriPolylineList();
    DbfTableModel model = new DbfTableModel(3);
    model.setColumnName(0, "NUM");
    model.setType(0, DbfTableModel.TYPE_NUMERIC);
    model.setColumnName(1, "STYLE");
    model.setType(1, DbfTableModel.TYPE_NUMERIC);
    model.setColumnName(2, "NAME");
    model.setType(2, DbfTableModel.TYPE_CHARACTER);
    graphics.add(link(-125.75, -4.5f, true));
    graphics.add(link(0, 0, false));
    model.addRecord(List.of(12, 1, "Route d'été"));
    model.addRecord(List.of(13, 1, "Other road"));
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

      @Override
      public boolean getStyleRendering() {
        return true;
      }
    };
    layer.setName("Roads & links");
    layer.setVisible(true);
    StandardMapTileFactory tileFactory = new StandardMapTileFactory();
    tileFactory.setRootDir("https://tile.openstreetmap.be/osmbe/{z}/{x}/{y}.png");
    tileFactory.setMtcTransform(new OSMMapTileCoordinateTransform());
    MapTileLayer tiles = new MapTileLayer(tileFactory);
    tiles.setName("OpenStreetMap Tiles");
    tiles.setVisible(true);
    final Path file = directory.resolve("view.qgz");
    final Mercator projection = new Mercator(new LatLonPoint.Double(50, 5), 1000000, 800, 600);
    BufferedImage decoration = new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB);
    var paint = decoration.createGraphics();
    paint.setColor(Color.WHITE);
    paint.fillRect(12, 12, 100, 50);
    paint.fillRect(360, 12, 80, 40);
    paint.fillRect(650, 12, 138, 150);
    paint.dispose();
    assertTrue(QgisProjectExporter.export(file, "Example", new Layer[] {layer, tiles}, projection,
        Color.WHITE, -1, decoration).isEmpty());

    try (ZipFile zip = new ZipFile(file.toFile())) {
      try (InputStream input = zip.getInputStream(zip.getEntry("project.qgs"))) {
        Element project = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(input).getDocumentElement();
        assertEquals("EPSG:3857", project.getElementsByTagName("authid").item(0).getTextContent());
        String source = project.getElementsByTagName("datasource").item(0).getTextContent();
        assertTrue(source.startsWith("attachment:"));
        assertTrue(source.endsWith("|subset=\"_nodus_visible\" = 1"));
        assertEquals("type=xyz&url=https://tile.openstreetmap.be/osmbe/%7Bz%7D/%7Bx%7D/%7By%7D.png",
            project.getElementsByTagName("datasource").item(1).getTextContent());
        assertEquals("Qt::Checked", ((Element) project.getElementsByTagName("layer-tree-layer")
            .item(0)).getAttribute("checked"));
        Element annotations = (Element) project.getElementsByTagName("main-annotation-layer")
            .item(0);
        assertEquals("annotation", annotations.getAttribute("type"));
        Element treeLayer = (Element) project.getElementsByTagName("layer-tree-layer").item(0);
        assertEquals("Roads & links", treeLayer.getAttribute("name"));
        assertEquals(3, project.getElementsByTagName("item").getLength());
        Element firstCard = (Element) project.getElementsByTagName("item").item(0);
        assertEquals("RelativeToMapFrame", firstCard.getAttribute("sizeMode"));
        assertTrue(firstCard.getAttribute("path").startsWith("base64:"));
        assertEquals(62.0 / 800, Double.parseDouble(firstCard.getAttribute("xMin")), 0.00001);
        assertEquals(37.0 / 600, Double.parseDouble(firstCard.getAttribute("yMin")), 0.00001);
        // QGIS automatically renders its main annotation layer on the layout map.
        assertEquals(2, project.getElementsByTagName("Layer").getLength());
        assertEquals(2, project.getElementsByTagName("LayoutItem").getLength());
        assertEquals(1, project.getElementsByTagName("Layout").getLength());
        String dataFile = source.substring("attachment:".length(), source.indexOf('|'));
        try (InputStreamReader reader = new InputStreamReader(
            zip.getInputStream(zip.getEntry(dataFile)), StandardCharsets.UTF_8)) {
          JSONObject data = (JSONObject) new JSONParser().parse(reader);
          JSONArray features = (JSONArray) data.get("features");
          assertEquals(2, features.size());
          JSONObject first = (JSONObject) features.get(0);
          JSONObject properties = (JSONObject) first.get("properties");
          assertEquals(12L, properties.get("NUM"));
          assertEquals("Route d'été", properties.get("NAME"));
          assertEquals(-125.75, ((Number) properties.get("result")).doubleValue());
          assertEquals(4.5, ((Number) properties.get("_nodus_size_px")).doubleValue());
          JSONObject geometry = (JSONObject) first.get("geometry");
          JSONArray coordinates = (JSONArray) geometry.get("coordinates");
          JSONArray start = (JSONArray) coordinates.get(0);
          assertEquals(4, ((Number) start.get(0)).doubleValue(), 1e-8);
          assertEquals(50, ((Number) start.get(1)).doubleValue(), 1e-8);
          JSONObject hidden = (JSONObject) ((JSONObject) features.get(1)).get("properties");
          assertEquals(0L, hidden.get("_nodus_visible"));
        }
      }
    }
    assertFalse(graphics.get(1).isVisible());
    assertEquals(-125.75, ((RealLink) graphics.get(0).getAttribute(0)).getResult());
  }

  @Test
  void preservesQgisProviderUrlSyntaxAndResolvesLogicalFonts() {
    assertEquals("https://tile.openstreetmap.be/osmbe/%7Bz%7D/%7Bx%7D/%7By%7D.png",
        QgisProjectExporter.encode("https://tile.openstreetmap.be/osmbe/{z}/{x}/{y}.png"));
    assertEquals("https://example.com/wms?service%3DWMS%26request%3DGetCapabilities",
        QgisProjectExporter.encode("https://example.com/wms?service=WMS&request=GetCapabilities"));
    Font dialog = new Font(Font.DIALOG, Font.PLAIN, 12);
    String family = QgisProjectWriter.qgisFontFamily(dialog);
    assertFalse(family.equals(Font.DIALOG));
    assertTrue(Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment()
        .getAvailableFontFamilyNames(Locale.ROOT)).contains(family));
  }

  @Test
  void splitsTransparentDecorationsAtTheirActualBounds() throws Exception {
    BufferedImage image = new BufferedImage(300, 180, BufferedImage.TYPE_INT_ARGB);
    var graphics = image.createGraphics();
    graphics.setColor(Color.WHITE);
    graphics.fillRect(12, 12, 70, 50);
    graphics.fillRect(200, 12, 88, 100);
    graphics.fillRect(12, 74, 80, 40);
    graphics.dispose();
    List<MapExportDecorations.Card> cards = MapExportDecorations.cards(image);
    assertEquals(
        List.of(new Rectangle(12, 12, 70, 50), new Rectangle(12, 74, 80, 40),
            new Rectangle(200, 12, 88, 100)),
        cards.stream().map(MapExportDecorations.Card::bounds).toList());
  }

  private static EsriPolyline link(double result, float size, boolean visible) {
    EsriPolyline link = new EsriPolyline(new double[] {50, 4, 51, 5},
        OMGraphic.DECIMAL_DEGREES, OMGraphic.LINETYPE_STRAIGHT);
    link.setVisible(visible);
    link.setLinePaint(Color.RED);
    link.setMatted(true);
    link.setMattingPaint(Color.BLUE);
    link.setStroke(new BasicStroke(visible ? Math.abs(size) : 1));
    RealLink data = new RealLink();
    data.setResult(result);
    data.setSize(size);
    link.putAttribute(0, data);
    return link;
  }
}
