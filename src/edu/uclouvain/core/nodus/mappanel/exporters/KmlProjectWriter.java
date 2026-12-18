/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import com.bbn.openmap.proj.GreatCircle;
import com.bbn.openmap.proj.Length;
import com.bbn.openmap.proj.Projection;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.Symbol;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/** Streams KML and embeds the locally generated icons and map decorations in a KMZ archive. */
final class KmlProjectWriter {
  private static final String NAMESPACE = "http://www.opengis.net/kml/2.2";
  private static final int ICON_SIZE = 32;
  private static final int ICON_CONTENT_SIZE = ICON_SIZE - 2;
  private static final int NAVIGATION_MARGIN = 90;

  private final ZipOutputStream zip;
  private final XMLStreamWriter xml;
  private final Map<Symbol, String> icons = new LinkedHashMap<>();
  private final Map<String, byte[]> overlays = new LinkedHashMap<>();

  KmlProjectWriter(ZipOutputStream zip, String name, Projection projection) throws Exception {
    this.zip = zip;
    zip.putNextEntry(new ZipEntry("doc.kml"));
    xml = XMLOutputFactory.newFactory().createXMLStreamWriter(zip, "UTF-8");
    xml.writeStartDocument("UTF-8", "1.0");
    xml.writeStartElement("kml");
    xml.writeDefaultNamespace(NAMESPACE);
    start("Document");
    value("name", name);
    value("open", "1");
    lookAt(projection);
  }

  void folder(String name, boolean visible) throws XMLStreamException {
    start("Folder");
    value("name", name);
    value("visibility", visible ? "1" : "0");
    value("open", "0");
  }

  void endFolder() throws XMLStreamException {
    end();
  }

  /** Writes one feature with its own rendered symbol and the original attribute values. */
  void placemark(String name, boolean visible, MapExportGeometry.Type type, Symbol symbol,
      Map<String, Object> geometry, Map<String, Object> attributes, Color labelColor,
      double labelScale) throws XMLStreamException {
    start("Placemark");
    value("name", name);
    value("visibility", visible ? "1" : "0");
    style(type, symbol, labelColor, labelScale);
    if (!attributes.isEmpty()) {
      start("ExtendedData");
      for (Map.Entry<String, Object> attribute : attributes.entrySet()) {
        start("Data");
        xml.writeAttribute("name", xmlText(attribute.getKey()));
        value("value", attribute.getValue() == null ? "" : attribute.getValue().toString());
        end();
      }
      end();
    }
    geometry((String) geometry.get("type"), (List<?>) geometry.get("coordinates"));
    end();
  }

  private void style(MapExportGeometry.Type type, Symbol symbol, Color labelColor,
      double labelScale)
      throws XMLStreamException {
    start("Style");
    if (type == MapExportGeometry.Type.POINT) {
      String icon = icons.computeIfAbsent(symbol, key -> "icons/point-" + icons.size() + ".png");
      start("IconStyle");
      value("scale", number(iconDiameter(symbol) / ICON_CONTENT_SIZE));
      icon(icon);
      vector("hotSpot", 0.5, 0.5, "fraction", "fraction");
      end();
    }
    start("LabelStyle");
    if (labelColor != null) {
      value("color", color(labelColor));
    }
    value("scale", number(labelScale));
    end();
    if (type != MapExportGeometry.Type.POINT) {
      start("LineStyle");
      value("color", color(symbol.line()));
      float width = symbol.stroke().getLineWidth();
      value("width", number(width == 0 ? 1 : width));
      end();
    }
    if (type == MapExportGeometry.Type.POLYGON) {
      start("PolyStyle");
      value("color", color(symbol.fill()));
      value("fill", symbol.fill().getAlpha() == 0 ? "0" : "1");
      value("outline", symbol.line().getAlpha() == 0 ? "0" : "1");
      end();
    }
    end();
  }

  private void geometry(String type, List<?> coordinates) throws XMLStreamException {
    switch (type) {
      case "Point" -> {
        start("Point");
        value("coordinates", coordinate(coordinates));
        end();
      }
      case "LineString" -> line(coordinates);
      case "Polygon" -> polygon(coordinates);
      case "MultiPoint", "MultiLineString", "MultiPolygon" -> {
        String partType = type.substring("Multi".length());
        start("MultiGeometry");
        for (Object part : coordinates) {
          geometry(partType, (List<?>) part);
        }
        end();
      }
      default -> throw new XMLStreamException("Unsupported geometry type: " + type);
    }
  }

  private void line(List<?> coordinates) throws XMLStreamException {
    start("LineString");
    value("tessellate", "1");
    value("altitudeMode", "clampToGround");
    value("coordinates", coordinateSequence(coordinates));
    end();
  }

  private void polygon(List<?> rings) throws XMLStreamException {
    start("Polygon");
    value("tessellate", "1");
    value("altitudeMode", "clampToGround");
    for (int i = 0; i < rings.size(); i++) {
      start(i == 0 ? "outerBoundaryIs" : "innerBoundaryIs");
      start("LinearRing");
      value("coordinates", coordinateSequence((List<?>) rings.get(i)));
      end();
      end();
    }
    end();
  }

  private static String coordinate(List<?> point) {
    return point.get(0) + "," + point.get(1) + ",0";
  }

  private static String coordinateSequence(List<?> points) {
    StringBuilder coordinates = new StringBuilder();
    for (Object point : points) {
      if (!coordinates.isEmpty()) {
        coordinates.append(' ');
      }
      coordinates.append(coordinate((List<?>) point));
    }
    return coordinates.toString();
  }

  /** Anchor each legend card to the same edge of the Earth window, in screen pixels. */
  void decorations(String title, BufferedImage image) throws IOException, XMLStreamException {
    List<MapExportDecorations.Card> cards = MapExportDecorations.cards(image);
    if (cards.isEmpty()) {
      return;
    }
    folder(title, true);
    for (MapExportDecorations.Card card : cards) {
      final Rectangle bounds = card.bounds();
      String file = "decorations/card-" + overlays.size() + ".png";
      overlays.put(file, card.png());
      start("ScreenOverlay");
      value("name", title + " " + overlays.size());
      value("visibility", "1");
      value("drawOrder", "1");
      icon(file);

      double center = bounds.getCenterX() / image.getWidth();
      double anchorX;
      double screenX;
      String horizontalUnits;
      if (center < 1.0 / 3) {
        anchorX = 0;
        screenX = bounds.x;
        horizontalUnits = "pixels";
      } else if (center > 2.0 / 3) {
        anchorX = 1;
        // Keep the card clear of Google Earth's navigation controls.
        screenX = Math.max(NAVIGATION_MARGIN, image.getWidth() - bounds.x - bounds.width);
        horizontalUnits = "insetPixels";
      } else {
        anchorX = 0.5;
        screenX = center;
        horizontalUnits = "fraction";
      }
      boolean top = bounds.getCenterY() < image.getHeight() / 2.0;
      double screenY = top ? bounds.y : image.getHeight() - bounds.y - bounds.height;
      vector("overlayXY", anchorX, top ? 1 : 0, "fraction", "fraction");
      vector("screenXY", screenX, screenY, horizontalUnits, top ? "insetPixels" : "pixels");
      vector("size", bounds.width, bounds.height, "pixels", "pixels");
      end();
    }
    endFolder();
  }

  /** Set a north-up initial viewpoint using the approximate ground size of the Nodus viewport. */
  private void lookAt(Projection projection) throws XMLStreamException {
    Point2D center = projection.getCenter();
    double latitude = center.getY();
    double longitude = center.getX();
    double maximum = 0;
    for (double[] edge : new double[][] {
        {0, projection.getHeight() / 2.0}, {projection.getWidth(), projection.getHeight() / 2.0},
        {projection.getWidth() / 2.0, 0}, {projection.getWidth() / 2.0, projection.getHeight()}}) {
      Point2D point = projection.inverse(edge[0], edge[1]);
      double distance = Length.METER.fromRadians(GreatCircle.sphericalDistance(
          Math.toRadians(latitude), Math.toRadians(longitude),
          Math.toRadians(point.getY()), Math.toRadians(point.getX())));
      if (Double.isFinite(distance)) {
        maximum = Math.max(maximum, distance);
      }
    }
    final double range = maximum > 0 ? maximum / Math.tan(Math.toRadians(30)) : 1000;
    start("LookAt");
    value("longitude", number(longitude));
    value("latitude", number(latitude));
    value("heading", "0");
    value("tilt", "0");
    value("range", number(Math.max(10, range)));
    value("altitudeMode", "clampToGround");
    end();
  }

  /** Close the KML entry before adding its icon and overlay resources. */
  void finish() throws IOException, XMLStreamException {
    end();
    end();
    xml.writeEndDocument();
    xml.flush();
    xml.close();
    zip.closeEntry();
    for (Map.Entry<Symbol, String> entry : icons.entrySet()) {
      zip.putNextEntry(new ZipEntry(entry.getValue()));
      ImageIO.write(pointIcon(entry.getKey()), "png", zip);
      zip.closeEntry();
    }
    for (Map.Entry<String, byte[]> entry : overlays.entrySet()) {
      zip.putNextEntry(new ZipEntry(entry.getKey()));
      zip.write(entry.getValue());
      zip.closeEntry();
    }
  }

  private static double iconDiameter(Symbol symbol) {
    return Math.max(1, symbol.diameter() + symbol.stroke().getLineWidth());
  }

  private static BufferedImage pointIcon(Symbol symbol) {
    BufferedImage image = new BufferedImage(ICON_SIZE, ICON_SIZE, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g = image.createGraphics();
    try {
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      double factor = ICON_CONTENT_SIZE / iconDiameter(symbol);
      double diameter = Math.max(1, symbol.diameter()) * factor;
      double inset = (ICON_SIZE - diameter) / 2;
      Shape shape = symbol.oval()
          ? new Ellipse2D.Double(inset, inset, diameter, diameter)
          : new Rectangle2D.Double(inset, inset, diameter, diameter);
      g.setColor(symbol.fill());
      g.fill(shape);
      if (symbol.line().getAlpha() != 0) {
        g.setColor(symbol.line());
        g.setStroke(new BasicStroke((float) (symbol.stroke().getLineWidth() * factor)));
        g.draw(shape);
      }
    } finally {
      g.dispose();
    }
    return image;
  }

  private void icon(String file) throws XMLStreamException {
    start("Icon");
    value("href", file);
    end();
  }

  private void vector(String name, double x, double y, String horizontalUnits, String verticalUnits)
      throws XMLStreamException {
    xml.writeEmptyElement(name);
    xml.writeAttribute("x", number(x));
    xml.writeAttribute("y", number(y));
    xml.writeAttribute("xunits", horizontalUnits);
    xml.writeAttribute("yunits", verticalUnits);
  }

  private void start(String name) throws XMLStreamException {
    xml.writeStartElement(name);
  }

  private void end() throws XMLStreamException {
    xml.writeEndElement();
  }

  private void value(String name, String value) throws XMLStreamException {
    start(name);
    xml.writeCharacters(xmlText(value));
    end();
  }

  private static String color(Color color) {
    return String.format(Locale.ROOT, "%02x%02x%02x%02x", color.getAlpha(),
        color.getBlue(), color.getGreen(), color.getRed());
  }

  private static String number(double value) {
    return Double.toString(value);
  }

  /** Preserve text while excluding characters forbidden by XML 1.0. */
  private static String xmlText(String text) {
    StringBuilder clean = new StringBuilder(text.length());
    text.codePoints().filter(c -> c == 9 || c == 10 || c == 13
        || c >= 0x20 && c <= 0xD7FF || c >= 0xE000 && c <= 0xFFFD
        || c >= 0x10000 && c <= 0x10FFFF).forEach(clean::appendCodePoint);
    return clean.toString();
  }
}
