/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel;

import com.bbn.openmap.Environment;
import com.bbn.openmap.Layer;
import com.bbn.openmap.dataAccess.mapTile.OSMMapTileCoordinateTransform;
import com.bbn.openmap.dataAccess.mapTile.StandardMapTileFactory;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.layer.OMGraphicHandlerLayer;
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
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.mappanel.QgisGeometry.Type;
import edu.uclouvain.core.nodus.mappanel.QgisProjectWriter.Category;
import edu.uclouvain.core.nodus.mappanel.QgisProjectWriter.Extent;
import edu.uclouvain.core.nodus.mappanel.QgisProjectWriter.Labels;
import edu.uclouvain.core.nodus.mappanel.QgisProjectWriter.Symbol;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dialog;
import java.awt.Graphics2D;
import java.awt.Window;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;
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
    NodusProject project = panel.getNodusProject();
    if (project == null || !project.isOpen() || panel.isBusy()) {
      return;
    }
    String title = text("Export_QGIS", "Export to QGIS");
    String name = project.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME);
    JFileChooser chooser = new JFileChooser(project.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH));
    chooser.setDialogTitle(title);
    chooser.setFileFilter(new FileNameExtensionFilter("QGIS project (*.qgz)", "qgz"));
    chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), name + ".qgz"));
    if (chooser.showSaveDialog(panel) != JFileChooser.APPROVE_OPTION) {
      return;
    }
    Path target = chooser.getSelectedFile().toPath().toAbsolutePath();
    if (!target.toString().toLowerCase(Locale.ROOT).endsWith(".qgz")) {
      target = Path.of(target + ".qgz");
    }
    if (Files.exists(target)
        && JOptionPane.showConfirmDialog(panel,
            text("Export_replace", "Replace the existing QGIS project?") + "\n" + target,
            title, JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
      return;
    }

    Layer[] layers = panel.getLayerHandler().getLayers();
    Projection projection = panel.getMapBean().getProjection().makeClone();
    final Color background = panel.getMapBean().getBackground();
    final float threshold = panel.getRenderingScaleThreshold();
    final BufferedImage decoration = captureDecoration(layers, projection);
    final Path destination = target;

    // A modal progress window prevents edits or project closure during the export, while Swing
    // remains responsive and the potentially large vector files are written in the background.
    Window owner = SwingUtilities.getWindowAncestor(panel);
    JDialog progress = new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
    JProgressBar bar = new JProgressBar();
    bar.setIndeterminate(true);
    bar.setBorder(BorderFactory.createEmptyBorder(15, 25, 15, 25));
    progress.add(bar);
    progress.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
    progress.pack();
    progress.setLocationRelativeTo(panel);

    SwingWorker<List<String>, Void> worker = new SwingWorker<>() {
      @Override
      protected List<String> doInBackground() throws Exception {
        return export(destination, name, layers, projection, background, threshold, decoration);
      }

      @Override
      protected void done() {
        progress.dispose();
      }
    };
    worker.execute();
    progress.setVisible(true);
    try {
      List<String> omitted = worker.get();
      String message = text("Export_QGIS_done", "QGIS project exported:") + "\n" + destination;
      if (!omitted.isEmpty()) {
        message += "\n\n" + text("Export_QGIS_omitted",
            "The following layers or settings could not be transferred:") + "\n"
            + String.join("\n", omitted);
      }
      JOptionPane.showMessageDialog(panel, message, title,
          omitted.isEmpty() ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.WARNING_MESSAGE);
    } catch (Exception failure) {
      Throwable cause = failure.getCause() == null ? failure : failure.getCause();
      JOptionPane.showMessageDialog(panel, cause.toString(), title, JOptionPane.ERROR_MESSAGE);
    }
  }

  static BufferedImage captureDecoration(Layer[] layers, Projection projection) {
    if (projection.getWidth() <= 0 || projection.getHeight() <= 0) {
      return null;
    }
    for (Layer layer : layers) {
      if (layer instanceof LegendLayer legend && legend.isVisible()) {
        BufferedImage image = new BufferedImage(projection.getWidth(), projection.getHeight(),
            BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
          legend.renderDataForProjection(projection, graphics);
        } finally {
          graphics.dispose();
        }
        return image;
      }
    }
    return null;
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
    Path temporary =
        Files.createTempFile(target.toAbsolutePath().getParent(), ".nodus-qgis-", ".tmp");
    try {
      try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary))) {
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
              text("Export_QGIS_empty", "There are no geographic layers to export."));
        }
        if (decoration != null) {
          project.addDecorations(
              text("Export_QGIS_decorations", "Nodus decorations"),
              QgisDecorations.cards(decoration), decoration.getWidth(), decoration.getHeight());
        }
        zip.putNextEntry(new ZipEntry("project.qgs"));
        project.write(zip, decoration != null, projection.getWidth(), projection.getHeight());
        zip.closeEntry();
      }
      try {
        Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException unsupported) {
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temporary);
    }
    return omitted;
  }

  private static boolean hasContent(Layer layer) {
    // Network label and drawing layers may be visible by default with an empty list.
    return !(layer instanceof OMGraphicHandlerLayer graphics)
        || (graphics.getList() != null && !graphics.getList().isEmpty());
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
    DbfTableModel model = DbfTableModel.getDbfTableModel(
        PoliticalBoundariesLayer.class.getResource("cntry02.dbf"));
    EsriGraphicList graphics = EsriGraphicList.getEsriGraphicList(
        PoliticalBoundariesLayer.class.getResource("cntry02.shp"), null,
        layer.getDrawingAttributes(), model);
    if (graphics == null || graphics.isEmpty() || model == null) {
      throw new IOException("Unable to read political boundaries");
    }
    // Use the same COLOR_MAP rules as the built-in OpenMap layer.
    Properties rules = new Properties();
    try (var input = PoliticalBoundariesLayer.class.getResourceAsStream(
        "politicalBoundaries.properties")) {
      if (input == null) {
        throw new IOException("Unable to read political boundary styles");
      }
      rules.load(input);
    }
    Map<Integer, Color> colors = new LinkedHashMap<>();
    for (String id : rules.getProperty("shapePolitical.rules").split(" ")) {
      String prefix = "shapePolitical." + id + ".";
      int value = Integer.parseInt(rules.getProperty(prefix + "val"));
      colors.put(value, Color.decode("#" + rules.getProperty(prefix + "fillColor")));
    }
    writeShape(zip, project, layer.getName(), true, graphics, model, false, false, colors);
    return true;
  }

  private static void writeShape(ZipOutputStream zip, QgisProjectWriter project, String name,
      boolean visible, EsriGraphicList graphics, DbfTableModel model, boolean results,
      boolean styledResults, Map<Integer, Color> boundaryColors) throws IOException {
    if (model != null && graphics.size() != model.getRowCount()) {
      throw new IOException(name + ": geometry and attribute counts differ");
    }
    Type type = Type.fromShape(graphics.getType());
    List<String> fields = new ArrayList<>();
    if (model != null) {
      for (int col = 0; col < model.getColumnCount(); col++) {
        fields.add(model.getColumnName(col));
      }
    }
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
      writeFeature(writer, row != 0, QgisGeometry.convert(graphic, type), properties);
    }
    finishFeatures(zip, writer);
    String subset = filtered ? QgisProjectWriter.quote(visibleField) + " = 1" : "";
    project.addVector(name, filename, visible, type, categoryField, sizeField, subset,
        new ArrayList<>(categories.keySet()), null);
  }

  private static Map<String, Object> attributes(DbfTableModel model, int row) {
    Map<String, Object> properties = new LinkedHashMap<>();
    if (model != null) {
      for (int col = 0; col < model.getColumnCount(); col++) {
        Object value = model.getValueAt(row, col);
        if (value != null && DbfTableModel.isNumericalType(model.getType(col))) {
          try {
            value = new BigDecimal(value.toString().strip());
          } catch (NumberFormatException ignored) {
            value = null;
          }
        } else if (value != null && !(value instanceof Number) && !(value instanceof Boolean)) {
          value = value.toString();
        }
        properties.put(model.getColumnName(col), value);
      }
    }
    return properties;
  }

  private static Object finite(double value) {
    return Double.isFinite(value) ? value : null;
  }

  private static String newField(List<String> fields, String name) {
    String candidate = name;
    int suffix = 2;
    while (fields.stream().anyMatch(candidate::equalsIgnoreCase)) {
      candidate = name + "_" + suffix++;
    }
    fields.add(candidate);
    return candidate;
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
          writeFeature(writer, count++ != 0, QgisGeometry.point(location.lon, location.lat),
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

  private static String text(String key, String fallback) {
    return Environment.getI18n().get(NodusMapPanel.class, key, fallback);
  }
}
