/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.attributes;
import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.finite;
import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.text;

import com.bbn.openmap.Layer;
import com.bbn.openmap.dataAccess.mapTile.OSMMapTileCoordinateTransform;
import com.bbn.openmap.dataAccess.mapTile.StandardMapTileFactory;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.layer.image.MapTileLayer;
import com.bbn.openmap.layer.image.WMSLayer;
import com.bbn.openmap.layer.legend.LegendLayer;
import com.bbn.openmap.layer.location.Location;
import com.bbn.openmap.layer.location.LocationHandler;
import com.bbn.openmap.layer.location.NodusLocationHandler;
import com.bbn.openmap.layer.location.NodusLocationLayer;
import com.bbn.openmap.layer.shape.EsriLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.layer.shape.PoliticalBoundariesLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.proj.Projection;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportGeometry.Type;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.ExportProgress;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.Symbol;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import javax.imageio.ImageIO;
import org.json.simple.JSONValue;

/**
 * Exports the current Nodus view as a standalone interactive Leaflet map.
 *
 * <p>The HTML file contains the geographic layers as GeoJSON, their DBF attributes, displayed
 * network results, feature styles, layer visibility and the initial map extent. Legends and
 * annotations are included as an embedded PNG image when available.
 *
 * <p>Leaflet, its stylesheet and the Nodus map initialization script are bundled as classpath
 * resources. The exported map can be opened locally in a web browser on another computer without
 * installing Nodus or Leaflet. Online XYZ tile and WMS layers retain their server URLs and require
 * access to those servers.
 *
 * <p>Geometry and styling are read from the live OpenMap layers. Features hidden by the current
 * rendering or filtering settings are excluded from the exported vector data.
 */
public final class LeafletProjectExporter {
  private LeafletProjectExporter() {}

  /**
   * Prompts for an HTML destination and starts the export using the shared export dialog.
   *
   * @param panel the map panel whose current project and view will be exported
   */
  public static void showDialog(NodusMapPanel panel) {
    MapExportSupport.showDialog(panel, "html", "Leaflet HTML (*.html)",
        text("Export_Leaflet", "Export to Leaflet"),
        text("Export_Leaflet_done", "Interactive HTML map exported:"),
        (target, name, layers, projection, background, threshold, decoration, progress) ->
            export(target, name, layers, projection, background, decoration, progress));
  }

  /**
   * Writes the standalone HTML document and reports visible layers that could not be transferred.
   *
   * <p>The destination is replaced only after the document has been written successfully. Vector
   * features are serialized individually to limit the intermediate memory required by large maps.
   * Layer definitions retain the Nodus stacking order for the browser to reproduce.
   *
   * @param target the destination HTML file
   * @param name the project name used as the browser title
   * @param layers the current layers, in Nodus display order
   * @param projection the current map projection used to establish the initial geographic view
   * @param background the map background color
   * @param decoration the rendered legends and annotations, or null if none are present
   * @param progress the export progress reporter
   * @return the names of visible layers that could not be exported
   * @throws Exception if the export cannot be completed, including when no supported layers exist
   */
  static List<String> export(Path target, String name, Layer[] layers, Projection projection,
      Color background, BufferedImage decoration, ExportProgress progress) throws Exception {
    List<String> omitted = new ArrayList<>();
    MapExportSupport.writeAtomically(target, temporary -> {
      try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
        writer.write("<!doctype html><html><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
            + "<title>Nodus map</title><style>");
        writer.write(resource("leaflet.css"));
        writer.write(resource("map.css"));
        writer.write("</style></head><body><div id=\"map\"></div>"
            + "<img id=\"decoration\" alt=\"Nodus map legends and annotations\" hidden>"
            + "<script>\n");
        writer.write("/*\n" + resource("LICENSE") + "\n*/\n");
        writer.write(resource("leaflet-global.js"));
        writer.write("\n</script><script>\nconst project = ");
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("name", name);
        metadata.put("background", color(background));
        metadata.put("layersLabel", text("Export_Leaflet_layers", "Layers"));
        metadata.put("decorationLabel",
            text("Export_Leaflet_decorations", "Legends and annotations"));
        // Leaflet expects latitude/longitude bounds within the Web Mercator latitude limits.
        var upper = projection.getUpperLeft();
        var lower = projection.getLowerRight();
        metadata.put("bounds", List.of(
            List.of(Math.max(-85.05112878, lower.getY()), upper.getX()),
            List.of(Math.min(85.05112878, upper.getY()), lower.getX())));
        metadata.put("center", List.of(projection.getCenter().getY(),
            projection.getCenter().getX()));
        // Embed the decorations as a data URI so the HTML needs no companion image file.
        if (decoration != null) {
          ByteArrayOutputStream image = new ByteArrayOutputStream();
          ImageIO.write(decoration, "png", image);
          metadata.put("decoration", "data:image/png;base64,"
              + Base64.getEncoder().encodeToString(image.toByteArray()));
        }
        json(writer, metadata);
        writer.write(";\nconst layers = [\n");
        int exported = 0;
        for (Layer layer : layers) {
          progress.layer(layer.getName());
          if (layer instanceof EsriLayer shape) {
            // Keep the graphic list and its corresponding attribute table consistent.
            synchronized (shape) {
              EsriGraphicList graphics = shape.getEsriGraphicList();
              if (graphics != null && !graphics.isEmpty()) {
                writeShape(writer, layer.getName(), layer.isVisible(), graphics, shape.getModel(),
                    shape instanceof NodusEsriLayer network && network.isDisplayResults(),
                    Map.of());
                exported++;
              }
            }
          } else if (layer instanceof PoliticalBoundariesLayer boundaries && layer.isVisible()) {
            var data = MapExportSupport.readBoundaries(boundaries);
            writeShape(writer, layer.getName(), true, data.graphics(), data.model(), false,
                data.colors());
            exported++;
          } else if (layer instanceof NodusLocationLayer locations) {
            exported += writeLocations(writer, locations);
          } else if (layer instanceof MapTileLayer tiles) {
            if (writeTiles(writer, tiles)) {
              exported++;
            } else if (layer.isVisible()) {
              omitted.add(layer.getName());
            }
          } else if (layer instanceof WMSLayer wms) {
            if (writeWms(writer, wms)) {
              exported++;
            } else if (layer.isVisible()) {
              omitted.add(layer.getName());
            }
          } else if (!(layer instanceof LegendLayer) && layer.isVisible()
              && MapExportSupport.hasContent(layer)) {
            omitted.add(layer.getName());
          }
        }
        if (exported == 0) {
          throw new IOException(text("Export_empty", "There are no geographic layers to export."));
        }
        progress.finalizing();
        writer.write("];\n");
        writer.write(resource("map.js"));
        writer.write("\n</script></body></html>\n");
      }
    });
    return omitted;
  }

  /**
   * Writes a vector layer using its geographic coordinates, attributes and current drawing styles.
   *
   * <p>Each graphic is associated with its corresponding DBF record. Invisible features are
   * omitted, and displayed network results are attached using field names that do not collide
   * with existing DBF columns. The layer's own visibility is retained as its initial checkbox
   * state independently of individual feature visibility.
   *
   * @param writer the HTML document writer
   * @param name the layer name
   * @param visible whether the layer is initially displayed
   * @param graphics the geographic features
   * @param model the corresponding DBF table, or null if unavailable
   * @param results whether to include the current network result values and symbol sizes
   * @param boundaryColors fill colors indexed by COLOR_MAP for political boundaries, or an empty map
   * @throws IOException if geometry conversion or writing fails, or the graphic and record
   *     counts differ
   */
  private static void writeShape(Writer writer, String name, boolean visible,
      EsriGraphicList graphics, DbfTableModel model, boolean results,
      Map<Integer, Color> boundaryColors) throws IOException {
    if (model != null && graphics.size() != model.getRowCount()) {
      throw new IOException(name + ": geometry and attribute counts differ");
    }
    Type type = Type.fromShape(graphics.getType());
    List<String> fields = MapExportSupport.fields(model);
    String resultField = MapExportSupport.newField(fields, "result");
    String sizeField = MapExportSupport.newField(fields, "_nodus_size_px");
    startLayer(writer, name, visible);
    boolean comma = false;
    for (int row = 0; row < graphics.size(); row++) {
      OMGraphic graphic = graphics.get(row);
      if (!graphic.isVisible()) {
        continue;
      }
      Map<String, Object> values = attributes(model, row);
      Symbol symbol = Symbol.fromGraphic(graphic, false);
      if (!boundaryColors.isEmpty()) {
        int col = model.getColumnIndexForName("COLOR_MAP");
        int index = col < 0 ? 1 : JDBCUtils.getInt(model.getValueAt(row, col));
        Color fill = boundaryColors.getOrDefault(index, symbol.fill());
        symbol = new Symbol(symbol.line(), fill, null, symbol.stroke(), false, 0);
      }
      if (results) {
        RealNetworkObject result = graphic.getAttribute(0) instanceof RealNetworkObject object
            ? object : null;
        values.put(resultField, finite(result == null ? 0 : result.getResult()));
        // Network point results store a radius; the exported size field contains a diameter.
        double size = result == null ? 0 : Math.abs(result.getSize());
        values.put(sizeField, finite(type == Type.POINT ? 2 * (int) size : size));
      }
      if (comma) {
        writer.write(',');
      }
      json(writer, feature(MapExportGeometry.convert(graphic, type), values, style(symbol)));
      comma = true;
    }
    finishLayer(writer);
  }

  /**
   * Exports the visible location handlers as point layers with optional persistent text labels.
   *
   * @param writer the HTML document writer
   * @param layer the Nodus location layer
   * @return the number of location layers written
   * @throws IOException if a location cannot be converted or written
   */
  private static int writeLocations(Writer writer, NodusLocationLayer layer) throws IOException {
    if (!layer.isVisible()) {
      return 0;
    }
    int exported = 0;
    for (LocationHandler handler : layer.getLocationHandlers()) {
      if (!(handler instanceof NodusLocationHandler nodus)
          || (!handler.isShowNames() && !handler.isShowLocations())) {
        continue;
      }
      // A transparent marker anchors labels when locations themselves are hidden.
      Color marker = handler.isShowLocations() ? nodus.getLocationColor() : new Color(0, 0, 0, 0);
      Symbol symbol = new Symbol(marker, marker, null, new BasicStroke(1), true, 4);
      startLayer(writer, nodus.getEsriLayer().getName() + " – " + layer.getName(), true);
      boolean comma = false;
      for (OMGraphic graphic : handler.get(90, -180, -90, 180, null)) {
        if (graphic instanceof Location location) {
          if (comma) {
            writer.write(',');
          }
          String label = location.getName() == null ? "" : location.getName();
          Map<String, Object> feature = feature(
              MapExportGeometry.point(location.lon, location.lat), Map.of("label", label),
              style(symbol));
          if (handler.isShowNames()) {
            feature.put("label", label);
            feature.put("labelColor", color(nodus.getNameColor()));
            feature.put("labelSize", nodus.getFontName().getSize2D());
          }
          json(writer, feature);
          comma = true;
        }
      }
      finishLayer(writer);
      exported++;
    }
    return exported;
  }

  /**
   * Opens a vector layer definition and its embedded GeoJSON feature collection.
   *
   * @param writer the HTML document writer
   * @param name the layer name
   * @param visible whether the layer is initially displayed
   * @throws IOException if writing fails
   */
  private static void startLayer(Writer writer, String name, boolean visible) throws IOException {
    writer.write("{\"name\":");
    json(writer, name);
    writer.write(",\"visible\":" + visible + ",\"data\":{\"type\":\"FeatureCollection\","
        + "\"features\":[");
  }

  /**
   * Closes the feature collection and layer definition in the JavaScript layer array.
   *
   * @param writer the HTML document writer
   * @throws IOException if writing fails
   */
  private static void finishLayer(Writer writer) throws IOException {
    writer.write("]}},\n");
  }

  /**
   * Creates a GeoJSON feature with an additional style member for the embedded Leaflet renderer.
   *
   * @param geometry the GeoJSON geometry in longitude/latitude coordinates
   * @param values the attributes made available to feature popups
   * @param style the feature rendering properties
   * @return the feature definition, which may be augmented with label properties
   */
  private static Map<String, Object> feature(Map<String, Object> geometry,
      Map<String, Object> values, Map<String, Object> style) {
    Map<String, Object> feature = new LinkedHashMap<>();
    feature.put("type", "Feature");
    feature.put("geometry", geometry);
    feature.put("properties", values);
    feature.put("style", style);
    return feature;
  }

  /**
   * Converts an OpenMap drawing symbol into the options used by the Leaflet renderer.
   *
   * <p>Stroke and fill opacity are stored separately from RGB colors. Line widths, marker radii,
   * line casings and dash patterns are expressed in screen pixels.
   *
   * @param symbol the current feature symbol
   * @return the Leaflet style properties, including Nodus-specific casing and marker shape options
   */
  private static Map<String, Object> style(Symbol symbol) {
    Map<String, Object> style = new LinkedHashMap<>();
    style.put("color", color(symbol.line()));
    style.put("opacity", opacity(symbol.line()));
    style.put("fillColor", color(symbol.fill()));
    style.put("fillOpacity", opacity(symbol.fill()));
    style.put("weight", symbol.stroke().getLineWidth());
    style.put("radius", symbol.diameter() / 2.0);
    style.put("oval", symbol.oval());
    if (symbol.casing() != null && symbol.casing().getAlpha() != 0) {
      style.put("casing", color(symbol.casing()));
      style.put("casingOpacity", opacity(symbol.casing()));
    }
    float[] dash = symbol.stroke().getDashArray();
    if (dash != null) {
      StringJoiner pattern = new StringJoiner(" ");
      for (float length : dash) {
        pattern.add(Float.toString(length));
      }
      style.put("dashArray", pattern.toString());
      style.put("dashOffset", Float.toString(symbol.stroke().getDashPhase()));
    }
    return style;
  }

  /**
   * Writes an online XYZ tile layer using its existing OpenStreetMap-compatible tile coordinates.
   *
   * @param writer the HTML document writer
   * @param layer the OpenMap tile layer
   * @return true if the tile factory and URL template are supported
   * @throws IOException if writing fails
   */
  private static boolean writeTiles(Writer writer, MapTileLayer layer) throws IOException {
    if (!(layer.getTileFactory() instanceof StandardMapTileFactory factory)
        || !(factory.getMtcTransform() instanceof OSMMapTileCoordinateTransform)) {
      return false;
    }
    String url = factory.getRootDir();
    if (!webUrl(url) || !url.contains("{z}") || !url.contains("{x}") || !url.contains("{y}")) {
      return false;
    }
    json(writer, Map.of("name", layer.getName(), "visible", layer.isVisible(), "tiles", url));
    writer.write(",\n");
    return true;
  }

  /**
   * Writes an online WMS layer definition, including its server, layer names, styles and image
   * format.
   *
   * @param writer the HTML document writer
   * @param layer the OpenMap WMS layer
   * @return true if an HTTP(S) server URL and layer names are available
   * @throws IOException if writing fails
   */
  private static boolean writeWms(Writer writer, WMSLayer layer) throws IOException {
    String url = layer.getWmsServer();
    String names = layer.getLayers();
    if (!webUrl(url) || names == null || names.isBlank()) {
      return false;
    }
    String format = layer.getImageFormat();
    if (format == null || format.isBlank()) {
      format = "image/png";
    } else if (!format.contains("/")) {
      format = "image/" + format;
    }
    json(writer, Map.of("name", layer.getName(), "visible", layer.isVisible(), "wms", url,
        "layers", names, "styles", layer.getStyles() == null ? "" : layer.getStyles(),
        "format", format));
    writer.write(",\n");
    return true;
  }

  /**
   * Checks whether a layer source uses an HTTP or HTTPS URL.
   *
   * @param url the source URL, possibly null
   * @return true if the URL starts with an HTTP(S) scheme
   */
  private static boolean webUrl(String url) {
    return url != null && (url.startsWith("https://") || url.startsWith("http://"));
  }

  /**
   * Converts a Java color to a hexadecimal CSS RGB color.
   *
   * @param value the Java color
   * @return the CSS color string in #RRGGBB form
   */
  private static String color(Color value) {
    return String.format(Locale.ROOT, "#%06x", value.getRGB() & 0xFFFFFF);
  }

  /**
   * Converts the alpha channel of a Java color to Leaflet's opacity range.
   *
   * @param value the Java color
   * @return the opacity between zero (transparent) and one (opaque)
   */
  private static double opacity(Color value) {
    return value.getAlpha() / 255.0;
  }

  /**
   * Serializes a value for inclusion within an inline HTML script.
   *
   * <p>Escapes less-than characters to prevent attribute or layer text from closing the script
   * element. Unicode line and paragraph separators are escaped for JavaScript compatibility.
   *
   * @param writer the HTML document writer
   * @param value the JSON-compatible value to serialize
   * @throws IOException if writing fails
   */
  private static void json(Writer writer, Object value) throws IOException {
    writer.write(JSONValue.toJSONString(value).replace("<", "\\u003c")
        .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029"));
  }

  /**
   * Reads a bundled Leaflet or Nodus map resource as UTF-8 text.
   *
   * @param name the resource name relative to the exporter's leaflet directory
   * @return the resource contents to embed in the HTML document
   * @throws IOException if the resource is missing or cannot be read
   */
  private static String resource(String name) throws IOException {
    try (var input = LeafletProjectExporter.class.getResourceAsStream("leaflet/" + name)) {
      if (input == null) {
        throw new IOException("Missing Leaflet resource: " + name);
      }
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
