/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel;

import static edu.uclouvain.core.nodus.mappanel.MapExportSupport.attributes;
import static edu.uclouvain.core.nodus.mappanel.MapExportSupport.fields;
import static edu.uclouvain.core.nodus.mappanel.MapExportSupport.finite;
import static edu.uclouvain.core.nodus.mappanel.MapExportSupport.hasContent;
import static edu.uclouvain.core.nodus.mappanel.MapExportSupport.newField;
import static edu.uclouvain.core.nodus.mappanel.MapExportSupport.text;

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
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.proj.LLXY;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.Projection;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.mappanel.MapExportGeometry.Type;
import edu.uclouvain.core.nodus.mappanel.MapExportSupport.Symbol;
import edu.uclouvain.core.nodus.mappanel.QgisProjectWriter.Category;
import edu.uclouvain.core.nodus.mappanel.QgisProjectWriter.Extent;
import edu.uclouvain.core.nodus.mappanel.QgisProjectWriter.Labels;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.simple.JSONValue;

/** Exports a portable QGIS project from the map's live geometry and rendering state. */
public final class QgisProjectExporter {
  private QgisProjectExporter() {}

  /**
   * Prompts for a QGIS file and exports the open map without changing the Nodus project.
   *
   * @param panel the map panel whose current project and view will be exported
   */
  public static void showDialog(NodusMapPanel panel) {
    MapExportSupport.showDialog(panel, "qgz", "QGIS project (*.qgz)",
        text("Export_QGIS", "Export to QGIS"),
        text("Export_QGIS_done", "QGIS project exported:"), QgisProjectExporter::export);
  }

  /**
   * Writes QGIS's compressed project format, with GeoJSON attachments and annotations embedded
   * in the archive. The destination is replaced only after completing the archive.
   */
  static List<String> export(Path target, String name, Layer[] layers, Projection projection,
      Color background, float threshold, BufferedImage decoration) throws Exception {
    List<String> omitted = new ArrayList<>();
    Extent extent = extent(projection);
    if (!(projection instanceof Mercator) && !(projection instanceof LLXY)) {
      omitted.add(text("Export_QGIS_projection", "Map projection (exported in WGS 84 instead)"));
    }
    QgisProjectWriter project = new QgisProjectWriter(name, extent, background);
    MapExportSupport.writeArchive(target, zip -> {
      int exported = 0;
      for (Layer layer : layers) {
        if (layer instanceof EsriLayer shape) {
          if (exportShape(zip, project, shape, threshold, projection.getScale())) {
            exported++;
          }
        } else if (layer instanceof PoliticalBoundariesLayer boundaries) {
          if (exportBoundaries(zip, project, boundaries)) {
            exported++;
          }
        } else if (layer instanceof NodusLocationLayer locations) {
          exported += exportLocations(zip, project, locations);
        } else if (layer instanceof WMSLayer wms && addWms(project, wms)) {
          exported++;
        } else if (layer instanceof MapTileLayer tiles && addTiles(project, tiles)) {
          exported++;
        } else if (!(layer instanceof LegendLayer) && layer.isVisible()
            && hasContent(layer)) {
          omitted.add(layer.getName());
        }
      }
      if (exported == 0) {
        throw new IOException(
            text("Export_empty", "There are no geographic layers to export."));
      }
      if (decoration != null) {
        project.addDecorations(
            text("Export_decorations", "Nodus decorations"),
            MapExportDecorations.cards(decoration), decoration.getWidth(), decoration.getHeight());
      }
      zip.putNextEntry(new ZipEntry("project.qgs"));
      project.write(zip, decoration != null, projection.getWidth(), projection.getHeight());
      zip.closeEntry();
    });
    return omitted;
  }

  private static boolean exportShape(ZipOutputStream zip, QgisProjectWriter project,
      EsriLayer layer, float threshold, float scale) throws IOException {
    synchronized (layer) {
      EsriGraphicList graphics = layer.getEsriGraphicList();
      if (graphics == null || graphics.isEmpty()) {
        return false;
      }
      boolean results = layer instanceof NodusEsriLayer network && network.isDisplayResults();
      boolean styledResults = results && ((NodusEsriLayer) layer).getStyleRendering()
          && (threshold == -1 || scale <= threshold);
      writeShape(zip, project, layer.getName(), layer.isVisible(), graphics, layer.getModel(),
          results, styledResults, Map.of());
      return true;
    }
  }

  private static boolean exportBoundaries(ZipOutputStream zip, QgisProjectWriter project,
      PoliticalBoundariesLayer layer) throws IOException {
    if (!layer.isVisible()) {
      return false;
    }
    MapExportSupport.BoundaryData data = MapExportSupport.readBoundaries(layer);
    writeShape(zip, project, layer.getName(), true, data.graphics(), data.model(),
        false, false, data.colors());
    return true;
  }

  private static void writeShape(ZipOutputStream zip, QgisProjectWriter project, String name,
      boolean visible, EsriGraphicList graphics, DbfTableModel model, boolean results,
      boolean styledResults, Map<Integer, Color> boundaryColors) throws IOException {
    if (model != null && graphics.size() != model.getRowCount()) {
      throw new IOException(name + ": geometry and attribute counts differ");
    }
    Type type = Type.fromShape(graphics.getType());
    List<String> fields = fields(model);
    String categoryField = newField(fields, "_nodus_symbol");
    String visibleField = newField(fields, "_nodus_visible");
    String resultField = newField(fields, "result");
    String sizeField = newField(fields, "_nodus_size_px");
    Map<Category, Integer> categories = new LinkedHashMap<>();
    boolean filtered = false;
    String filename = dataFile();
    Writer writer = startFeatures(zip, filename);
    for (int row = 0; row < graphics.size(); row++) {
      OMGraphic graphic = graphics.get(row);
      Map<String, Object> properties = attributes(model, row);
      RealNetworkObject result = graphic.getAttribute(0) instanceof RealNetworkObject object
          ? object : null;
      double resultValue = result == null ? 0 : result.getResult();
      int styleColumn = model == null ? -1 : model.getColumnIndexForName(NodusC.DBF_STYLE);
      String label = styleColumn >= 0
          ? text("Export_QGIS_style", "Style") + " "
              + JDBCUtils.getInt(model.getValueAt(row, styleColumn)) : name;
      Symbol symbol = Symbol.fromGraphic(graphic, styledResults);
      if (!boundaryColors.isEmpty()) {
        int col = model.getColumnIndexForName("COLOR_MAP");
        int index = col < 0 ? 1 : JDBCUtils.getInt(model.getValueAt(row, col));
        Color fill = boundaryColors.getOrDefault(index, symbol.fill());
        symbol = new Symbol(symbol.line(), fill, null, symbol.stroke(), false, 0);
        label = text("Export_QGIS_color", "Map color") + " " + index;
      }
      if (styledResults) {
        if (resultValue < 0) {
          label += " (-)";
        } else if (resultValue > 0) {
          label += " (+)";
        }
      }
      Category category = new Category(label, symbol, styledResults);
      int index = categories.computeIfAbsent(category, key -> categories.size());
      properties.put(categoryField, Integer.toString(index));
      properties.put(visibleField, graphic.isVisible() ? 1 : 0);
      filtered |= !graphic.isVisible();
      if (results) {
        properties.put(resultField, finite(resultValue));
        double size = result == null ? 0 : Math.abs(result.getSize());
        if (type == Type.POINT) {
          size = 2 * (int) size;
        }
        properties.put(sizeField, finite(size));
      }
      writeFeature(writer, row != 0, MapExportGeometry.convert(graphic, type), properties);
    }
    finishFeatures(zip, writer);
    String subset = filtered ? QgisProjectWriter.quote(visibleField) + " = 1" : "";
    project.addVector(name, filename, visible, type, categoryField, sizeField, subset,
        new ArrayList<>(categories.keySet()), null);
  }

  private static int exportLocations(ZipOutputStream zip, QgisProjectWriter project,
      NodusLocationLayer layer) throws IOException {
    if (!layer.isVisible()) {
      return 0;
    }
    int exported = 0;
    for (LocationHandler handler : layer.getLocationHandlers()) {
      if (!(handler instanceof NodusLocationHandler nodus)
          || (!handler.isShowNames() && !handler.isShowLocations())) {
        continue;
      }
      OMGraphicList locations = handler.get(90, -180, -90, 180, null);
      if (locations.isEmpty()) {
        continue;
      }
      String filename = dataFile();
      Writer writer = startFeatures(zip, filename);
      int count = 0;
      for (OMGraphic graphic : locations) {
        if (graphic instanceof Location location) {
          writeFeature(writer, count++ != 0, MapExportGeometry.point(location.lon, location.lat),
              Map.of("label", location.getName(), "symbol", "0"));
        }
      }
      finishFeatures(zip, writer);
      if (count > 0) {
        Color color = handler.isShowLocations() ? nodus.getLocationColor() : new Color(0, 0, 0, 0);
        Symbol marker = new Symbol(color, color, null, new BasicStroke(1), true, 4);
        Labels labels = handler.isShowNames() ? new Labels("label", nodus.getFontName(),
            nodus.getNameColor()) : null;
        project.addVector(
            nodus.getEsriLayer().getName() + " – " + layer.getName(), filename, true,
            Type.POINT, "symbol", "", "",
            List.of(new Category(layer.getName(), marker, false)), labels);
        exported++;
      }
    }
    return exported;
  }

  private static String dataFile() {
    return "nodus-" + UUID.randomUUID() + ".geojson";
  }

  private static Writer startFeatures(ZipOutputStream zip, String filename) throws IOException {
    zip.putNextEntry(new ZipEntry(filename));
    Writer writer = new BufferedWriter(new OutputStreamWriter(zip, StandardCharsets.UTF_8));
    writer.write("{\"type\":\"FeatureCollection\",\"features\":[");
    return writer;
  }

  private static void writeFeature(Writer writer, boolean comma, Map<String, Object> geometry,
      Map<String, Object> properties) throws IOException {
    if (comma) {
      writer.write(',');
    }
    JSONValue.writeJSONString(Map.of("type", "Feature", "geometry", geometry,
        "properties", properties), writer);
  }

  private static void finishFeatures(ZipOutputStream zip, Writer writer) throws IOException {
    writer.write("]}");
    writer.flush();
    zip.closeEntry();
  }

  private static boolean addWms(QgisProjectWriter project, WMSLayer layer) {
    String server = layer.getWmsServer();
    String layers = layer.getLayers();
    if (server == null || server.isBlank() || layers == null || layers.isBlank()) {
      return false;
    }
    String format = layer.getImageFormat();
    if (format == null || format.isBlank()) {
      format = "image/png";
    } else if (!format.contains("/")) {
      format = "image/" + format;
    }
    StringBuilder uri = new StringBuilder("crs=EPSG:4326&format=").append(encode(format))
        .append("&url=").append(encode(server));
    String[] styles = layer.getStyles() == null ? new String[0] : layer.getStyles().split(",", -1);
    String[] names = layers.split(",");
    for (int i = 0; i < names.length; i++) {
      uri.append("&layers=").append(encode(names[i]));
      uri.append("&styles=").append(i < styles.length ? encode(styles[i]) : "");
    }
    project.addRaster(layer.getName(), uri.toString(), layer.isVisible(), 4326);
    return true;
  }

  private static boolean addTiles(QgisProjectWriter project, MapTileLayer layer) {
    if (!(layer.getTileFactory() instanceof StandardMapTileFactory factory)
        || !(factory.getMtcTransform() instanceof OSMMapTileCoordinateTransform)) {
      return false;
    }
    String url = factory.getRootDir();
    if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))
        || !url.contains("{z}") || !url.contains("{x}") || !url.contains("{y}")) {
      return false;
    }
    project.addRaster(layer.getName(), "type=xyz&url=" + encode(url), layer.isVisible(), 3857);
    return true;
  }

  /**
   * QGIS's WMS/XYZ provider uses a QUrlQuery. Its values escape query delimiters and
   * tile placeholders, while retaining URL scheme and path separators.
   */
  static String encode(String value) {
    return value.replace("&", "%26").replace("=", "%3D")
        .replace("{", "%7B").replace("}", "%7D");
  }

  static Extent extent(Projection projection) {
    Point2D upper = projection.getUpperLeft();
    Point2D lower = projection.getLowerRight();
    double west = upper.getX();
    double east = lower.getX();
    double south = Math.min(upper.getY(), lower.getY());
    double north = Math.max(upper.getY(), lower.getY());
    if (!Double.isFinite(west) || !Double.isFinite(east) || east <= west) {
      west = -180;
      east = 180;
    }
    if (!Double.isFinite(south) || !Double.isFinite(north) || north <= south) {
      south = -90;
      north = 90;
    }
    if (projection instanceof Mercator) {
      return new Extent(mercatorX(west), mercatorY(south), mercatorX(east), mercatorY(north), 3857);
    }
    return new Extent(west, south, east, north, 4326);
  }

  private static double mercatorX(double longitude) {
    return 6378137 * Math.toRadians(longitude);
  }

  private static double mercatorY(double latitude) {
    double clamped = Math.max(-85.05112878, Math.min(85.05112878, latitude));
    return 6378137 * Math.log(Math.tan(Math.PI / 4 + Math.toRadians(clamped) / 2));
  }

}
