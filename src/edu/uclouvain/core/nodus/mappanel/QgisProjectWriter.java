/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel;

import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.omGraphics.OMPoint;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Paint;
import java.awt.Rectangle;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** Writes the editable layers, styling, initial extent and print layout of a QGIS project. */
final class QgisProjectWriter {
  private static final double PIXEL_MM = 25.4 / 96;

  record Extent(double xmin, double ymin, double xmax, double ymax, int epsg) {}

  record Symbol(
      Color line, Color fill, Color casing, BasicStroke stroke, boolean oval, int diameter) {
    static Symbol fromGraphic(OMGraphic graphic, boolean variableSize) {
      // Multipart shapefile objects keep their drawing attributes on the constituent graphics.
      while (graphic instanceof OMGraphicList list && !list.isEmpty()) {
        graphic = list.get(0);
      }
      BasicStroke stroke = graphic.getStroke() instanceof BasicStroke basic
          ? basic : new BasicStroke(1);
      if (variableSize && !(graphic instanceof OMPoint)) {
        stroke = new BasicStroke(3, stroke.getEndCap(), stroke.getLineJoin(),
            stroke.getMiterLimit(), stroke.getDashArray(), stroke.getDashPhase());
      }
      return new Symbol(
          color(graphic.getLinePaint()), color(graphic.getFillPaint()),
          graphic.isMatted() ? color(graphic.getMattingPaint()) : null,
          stroke, graphic instanceof OMPoint point && point.isOval(),
          graphic instanceof OMPoint point ? (variableSize ? 8 : 2 * point.getRadius()) : 0);
    }
  }

  record Category(String label, Symbol symbol, boolean variableSize) {}

  record Labels(String field, Font font, Color color) {}

  private record LayerRef(
      String id, String name, String source, String provider, boolean visible) {}

  private final Document document;
  private final Element root;
  private final Element tree;
  private final Element projectLayers;
  private final List<LayerRef> layers = new ArrayList<>();
  private final Extent extent;
  private final Color background;

  QgisProjectWriter(String title, Extent extent, Color background)
      throws ParserConfigurationException {
    this.extent = extent;
    this.background = background;
    document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
    root = document.createElement("qgis");
    document.appendChild(root);
    attributes(root, "version", "3.40.0", "projectname", title);
    value(root, "title", title);
    crs(element(root, "projectCrs"), extent.epsg());
    tree = element(root, "layer-tree-group");
    projectLayers = element(root, "projectlayers");
  }

  void addVector(String name, String file, boolean visible, QgisGeometry.Type type,
      String categoryField, String sizeField, String subset, List<Category> categories,
      Labels labels) {
    String source = "attachment:" + file;
    if (!subset.isEmpty()) {
      source += "|subset=" + subset;
    }
    Element layer = addLayer(name, source, "ogr", visible);
    attributes(layer, "type", "vector", "geometry", type.qgisName,
        "labelsEnabled", labels == null ? "0" : "1");
    value(layer, "provider", "ogr").setAttribute("encoding", "UTF-8");
    crs(element(layer, "srs"), 4326);
    Element renderer = element(layer, "renderer-v2");
    attributes(renderer, "type", "categorizedSymbol", "attr", categoryField, "symbollevels", "0");
    Element entries = element(renderer, "categories");
    Element symbols = element(renderer, "symbols");
    for (int i = 0; i < categories.size(); i++) {
      String index = Integer.toString(i);
      Category category = categories.get(i);
      attributes(element(entries, "category"), "value", index, "type", "string",
          "symbol", index, "label", category.label(), "render", "true");
      Element symbol = element(symbols, "symbol");
      attributes(symbol, "type", type.symbolType, "name", index, "alpha", "1",
          "clip_to_extent", "1");
      symbol(symbol, type, category.symbol(), category.variableSize() ? sizeField : null);
    }
    if (labels != null) {
      labeling(layer, labels);
    }
  }

  void addRaster(String name, String source, boolean visible, int epsg) {
    Element layer = addLayer(name, source, "wms", visible);
    attributes(layer, "type", "raster");
    value(layer, "provider", "wms");
    crs(element(layer, "srs"), epsg);
    Element renderer = element(element(layer, "pipe"), "rasterrenderer");
    attributes(renderer, "type", "singlebandcolordata", "band", "1", "opacity", "1",
        "alphaBand", "-1");
  }

  /**
   * Places the original decoration cards in the main QGIS annotation layer, anchored
   * relative to the canvas. Pictures are embedded directly in the project as base64 PNGs.
   * QGIS draws this layer above the map and in print layouts, without including its relative
   * coordinates in the geographic extent of the project.
   */
  void addDecorations(String name, List<QgisDecorations.Card> cards, int width, int height) {
    if (cards.isEmpty()) {
      return;
    }
    String id = "nodus_decorations_" + UUID.randomUUID().toString().replace('-', '_');
    Element layer = element(root, "main-annotation-layer");
    layer.setAttribute("type", "annotation");
    value(layer, "id", id);
    value(layer, "datasource", "");
    value(layer, "layername", name);
    crs(element(layer, "srs"), extent.epsg());
    Element items = element(layer, "items");
    for (QgisDecorations.Card card : cards) {
      Rectangle bounds = card.bounds();
      String x = number(bounds.getCenterX() / width);
      String y = number(bounds.getCenterY() / height);
      attributes(element(items, "item"),
          "id", "{" + UUID.randomUUID() + "}", "type", "picture",
          "format", "Raster", "path", card.png(), "sizeMode", "RelativeToMapFrame",
          "xMin", x, "xMax", x, "yMin", y, "yMax", y,
          "fixedWidth", mm(bounds.width), "fixedHeight", mm(bounds.height), "fixedSizeUnit", "MM",
          "enabled", "1", "lockAspect", "1", "backgroundEnabled", "0", "frameEnabled", "0");
    }
  }

  private Element addLayer(String name, String source, String provider, boolean visible) {
    String id = "nodus_" + UUID.randomUUID().toString().replace('-', '_');
    layers.add(new LayerRef(id, name, source, provider, visible));
    attributes(element(tree, "layer-tree-layer"), "id", id, "name", name,
        "source", source, "providerKey", provider, "expanded", "1",
        "checked", visible ? "Qt::Checked" : "Qt::Unchecked");
    Element layer = element(projectLayers, "maplayer");
    value(layer, "id", id);
    value(layer, "datasource", source);
    value(layer, "layername", name);
    return layer;
  }

  private void symbol(Element symbol, QgisGeometry.Type type, Symbol style, String sizeField) {
    if (type == QgisGeometry.Type.LINE) {
      if (style.casing() != null && style.casing().getAlpha() != 0) {
        line(symbol, style, style.casing(), style.stroke().getLineWidth() + 2, false, null,
            sizeField == null ? null : quote(sizeField) + " + 2");
      }
      line(symbol, style, style.line(), style.stroke().getLineWidth(), true, sizeField, null);
    } else if (type == QgisGeometry.Type.POINT) {
      Element layer = symbolLayer(symbol, "SimpleMarker", Map.of(
          "name", style.oval() ? "circle" : "square",
          "color", rgba(style.fill()), "outline_color", rgba(style.line()),
          "outline_style", style.line().getAlpha() == 0 ? "no" : "solid",
          "outline_width", mm(style.stroke().getLineWidth()), "outline_width_unit", "MM",
          "size", mm(style.diameter()), "size_unit", "MM"));
      if (sizeField != null) {
        dataDefined(layer, "size", mmExpression(quote(sizeField)));
      }
    } else {
      symbolLayer(symbol, "SimpleFill", Map.of(
          "color", rgba(style.fill()), "style", style.fill().getAlpha() == 0 ? "no" : "solid",
          "outline_color", rgba(style.line()),
          "outline_style", style.line().getAlpha() == 0 ? "no" : "solid",
          "outline_width", mm(style.stroke().getLineWidth()), "outline_width_unit", "MM"));
    }
  }

  private void line(Element symbol, Symbol style, Color color, double width, boolean dashed,
      String sizeField, String expression) {
    BasicStroke stroke = style.stroke();
    String cap = switch (stroke.getEndCap()) {
      case BasicStroke.CAP_BUTT -> "flat";
      case BasicStroke.CAP_ROUND -> "round";
      default -> "square";
    };
    String join = switch (stroke.getLineJoin()) {
      case BasicStroke.JOIN_MITER -> "miter";
      case BasicStroke.JOIN_ROUND -> "round";
      default -> "bevel";
    };
    Element layer = symbolLayer(symbol, "SimpleLine", Map.of(
        "line_color", rgba(color), "line_width", mm(width), "line_width_unit", "MM",
        "capstyle", cap, "joinstyle", join, "line_style", "solid"));
    // The casing is a solid stroke, even when the inner line is dashed.
    if (dashed && stroke.getDashArray() != null) {
      Element properties = (Element) layer.getFirstChild();
      List<String> dashes = new ArrayList<>();
      for (float dash : stroke.getDashArray()) {
        dashes.add(mm(dash));
      }
      option(properties, "use_custom_dash", "QString", "1");
      option(properties, "customdash", "QString", String.join(";", dashes));
      option(properties, "customdash_unit", "QString", "MM");
      option(properties, "dash_pattern_offset", "QString", mm(stroke.getDashPhase()));
      option(properties, "dash_pattern_offset_unit", "QString", "MM");
    }
    if (sizeField != null || expression != null) {
      dataDefined(layer, "outlineWidth",
          mmExpression(expression != null ? expression : quote(sizeField)));
    }
  }

  private Element symbolLayer(Element parent, String type, Map<String, String> properties) {
    Element layer = element(parent, "layer");
    attributes(layer, "class", type, "enabled", "1", "locked", "0", "pass", "0");
    Element options = element(layer, "Option");
    options.setAttribute("type", "Map");
    properties.forEach((name, value) -> option(options, name, "QString", value));
    return layer;
  }

  private void dataDefined(Element layer, String property, String expression) {
    Element collection = element(element(layer, "data_defined_properties"), "Option");
    collection.setAttribute("type", "Map");
    option(collection, "name", "QString", "");
    option(collection, "type", "QString", "collection");
    Element properties = option(collection, "properties", "Map", null);
    Element entry = option(properties, property, "Map", null);
    option(entry, "active", "bool", "true");
    option(entry, "type", "int", "3");
    option(entry, "expression", "QString", expression);
  }

  private void labeling(Element layer, Labels labels) {
    Element labeling = element(layer, "labeling");
    labeling.setAttribute("type", "simple");
    Element settings = element(labeling, "settings");
    attributes(element(settings, "text-style"), "fieldName", labels.field(), "isExpression", "0",
        "fontFamily", qgisFontFamily(labels.font()), "fontSize", mm(labels.font().getSize2D()),
        "fontSizeUnit", "MM", "textColor", rgba(labels.color()), "textOpacity", "1",
        "forcedBold", labels.font().isBold() ? "1" : "0",
        "forcedItalic", labels.font().isItalic() ? "1" : "0");
    attributes(element(settings, "placement"), "placement", "0", "dist", "1", "distUnits", "MM");
    attributes(element(settings, "rendering"), "drawLabels", "1");
  }

  /** Resolves Java logical font aliases to physical fonts also available to native apps. */
  static String qgisFontFamily(Font font) {
    String family = font.getFamily(Locale.ROOT);
    String[] preferred = switch (family.toLowerCase(Locale.ROOT)) {
      case "dialog", "sansserif" ->
          new String[] {"Arial", "Liberation Sans", "DejaVu Sans", "Helvetica", "Noto Sans"};
      case "dialoginput", "monospaced" ->
          new String[] {"Courier New", "Liberation Mono", "DejaVu Sans Mono", "Menlo", "Monaco"};
      case "serif" ->
          new String[] {
            "Times New Roman", "Liberation Serif", "DejaVu Serif", "Times", "Noto Serif"
          };
      default -> null;
    };
    if (preferred == null) {
      return family;
    }
    List<String> installed = Arrays.asList(
        GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames(Locale.ROOT));
    for (String candidate : preferred) {
      if (installed.contains(candidate)) {
        return candidate;
      }
    }
    return installed.stream().filter(name -> !List.of(
        "Dialog", "DialogInput", "SansSerif", "Serif", "Monospaced").contains(name))
        .findFirst().orElse(preferred[0]);
  }

  void write(OutputStream output, boolean createLayout, int width, int height) throws Exception {
    Element view = element(root, "ProjectViewSettings");
    view.setAttribute("rotation", "0");
    Element defaultExtent = element(view, "DefaultViewExtent");
    extentAttributes(defaultExtent);
    crs(defaultExtent, extent.epsg());
    // Map canvas extent is also used by older QGIS releases.
    Element canvas = element(root, "mapcanvas");
    attributes(canvas, "name", "theMapCanvas", "annotationsVisible", "1");
    Element bounds = element(canvas, "extent");
    value(bounds, "xmin", number(extent.xmin()));
    value(bounds, "ymin", number(extent.ymin()));
    value(bounds, "xmax", number(extent.xmax()));
    value(bounds, "ymax", number(extent.ymax()));
    crs(element(canvas, "destinationsrs"), extent.epsg());
    Element properties = element(root, "properties");
    Element spatialRefSys = element(properties, "SpatialRefSys");
    value(spatialRefSys, "ProjectionsEnabled", "1").setAttribute("type", "int");
    value(spatialRefSys, "ProjectCrs", "EPSG:" + extent.epsg()).setAttribute("type", "QString");
    Element gui = element(properties, "Gui");
    value(gui, "CanvasColorRedPart", Integer.toString(background.getRed()))
        .setAttribute("type", "int");
    value(gui, "CanvasColorGreenPart", Integer.toString(background.getGreen()))
        .setAttribute("type", "int");
    value(gui, "CanvasColorBluePart", Integer.toString(background.getBlue()))
        .setAttribute("type", "int");
    if (createLayout) {
      layout(width, height);
    }
    TransformerFactory.newInstance().newTransformer().transform(new DOMSource(document),
        new StreamResult(output));
  }

  /** The map and its relative annotations retain the exported view in a print layout. */
  private void layout(int width, int height) {
    Element layout = element(element(root, "Layouts"), "Layout");
    attributes(layout, "name", "Nodus map view", "units", "mm", "printResolution", "300");
    String size = mm(width) + "," + mm(height) + ",mm";
    Element pages = element(layout, "PageCollection");
    layoutItem(pages, "65638", "", size, "0", Color.WHITE);
    Element map = layoutItem(layout, "65639", "Map", size, "1", background);
    attributes(map, "keepLayerSet", "true", "followPreset", "false", "mapRotation", "0");
    extentAttributes(element(map, "Extent"));
    crs(element(map, "crs"), extent.epsg());
    Element set = element(map, "LayerSet");
    for (LayerRef layer : layers) {
      if (layer.visible()) {
        attributes(value(set, "Layer", layer.id()), "provider", layer.provider(),
            "name", layer.name(), "source", layer.source());
      }
    }
  }

  private Element layoutItem(Element parent, String type, String id, String size, String z,
      Color color) {
    Element item = element(parent, "LayoutItem");
    String uuid = "{" + UUID.randomUUID() + "}";
    attributes(item, "type", type, "id", id, "uuid", uuid, "templateUuid", uuid,
        "position", "0,0,mm", "positionOnPage", "0,0,mm", "size", size, "referencePoint", "0",
        "zValue", z, "visibility", "1", "opacity", "1", "frame", "false",
        "background", "true", "positionLock", "false");
    attributes(element(item, "BackgroundColor"), "red", Integer.toString(color.getRed()),
        "green", Integer.toString(color.getGreen()), "blue", Integer.toString(color.getBlue()),
        "alpha", "255");
    return item;
  }

  private void extentAttributes(Element bounds) {
    attributes(bounds, "xmin", number(extent.xmin()), "ymin", number(extent.ymin()),
        "xmax", number(extent.xmax()), "ymax", number(extent.ymax()));
  }

  private void crs(Element parent, int epsg) {
    Element srs = element(parent, "spatialrefsys");
    value(srs, "srsid", epsg == 4326 ? "3452" : "3857");
    value(srs, "authid", "EPSG:" + epsg);
    value(srs, "srid", Integer.toString(epsg));
    value(srs, "proj4", epsg == 4326
        ? "+proj=longlat +datum=WGS84 +no_defs"
        : "+proj=merc +a=6378137 +b=6378137 +lat_ts=0 +lon_0=0 +x_0=0 +y_0=0 "
            + "+k=1 +units=m +nadgrids=@null +wktext +no_defs");
    value(srs, "geographicflag", epsg == 4326 ? "true" : "false");
  }

  private Element element(Element parent, String name) {
    Element element = document.createElement(name);
    parent.appendChild(element);
    return element;
  }

  private Element value(Element parent, String name, String text) {
    Element element = element(parent, name);
    element.setTextContent(text);
    return element;
  }

  private Element option(Element parent, String name, String type, String value) {
    Element option = element(parent, "Option");
    attributes(option, "name", name, "type", type);
    if (value != null) {
      option.setAttribute("value", value);
    }
    return option;
  }

  private static void attributes(Element element, String... pairs) {
    for (int i = 0; i < pairs.length; i += 2) {
      element.setAttribute(pairs[i], pairs[i + 1]);
    }
  }

  private static Color color(Paint paint) {
    return paint instanceof Color color ? color : new Color(0, 0, 0, 0);
  }

  private static String rgba(Color color) {
    return color.getRed() + "," + color.getGreen() + "," + color.getBlue() + "," + color.getAlpha();
  }

  private static String number(double value) {
    return Double.toString(value);
  }

  private static String mm(double pixels) {
    return number(pixels * PIXEL_MM);
  }

  private static String mmExpression(String pixels) {
    return "(" + pixels + ") * " + PIXEL_MM;
  }

  static String quote(String field) {
    return "\"" + field.replace("\"", "\"\"") + "\"";
  }
}
