/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.attributes;
import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.fields;
import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.finite;
import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.hasContent;
import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.newField;
import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.text;

import com.bbn.openmap.Layer;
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
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.mappanel.exporters.GrassProjectWriter.Style;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportGeometry.Type;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.ExportProgress;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.Extent;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.Symbol;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.swing.JFileChooser;
import org.apache.commons.compress.archivers.zip.UnixStat;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;

/** Exports a zipped native GRASS GIS project and a matching graphical workspace. */
public final class GrassProjectExporter {
  private GrassProjectExporter() {}

  /**
   * Prompts for the GRASS project archive to create from the current map.
   *
   * @param panel the map panel whose current project and view will be exported
   */
  public static void showDialog(NodusMapPanel panel) {
    Path grass = GrassCommand.findExecutable();
    if (grass == null) {
      JFileChooser chooser = new JFileChooser();
      chooser.setDialogTitle(text("Export_GRASS_executable", "Select the GRASS GIS launcher"));
      if (chooser.showOpenDialog(panel) != JFileChooser.APPROVE_OPTION) {
        return;
      }
      grass = chooser.getSelectedFile().toPath();
    }
    Path executable = grass;
    MapExportSupport.showDialog(panel, "zip", "GRASS GIS project (*.zip)",
        text("Export_GRASS", "Export to GRASS GIS"),
        text("Export_GRASS_done", "GRASS GIS project exported:"),
        (target, name, layers, projection, background, threshold, decoration, progress) ->
            export(target, name, layers, projection, background, decoration, executable, progress));
  }

  static List<String> export(Path target, String name, Layer[] layers, Projection projection,
      Color background, BufferedImage decoration, Path executable) throws Exception {
    return export(target, name, layers, projection, background, decoration, executable,
        ExportProgress.silent(layers.length));
  }

  static List<String> export(Path target, String name, Layer[] layers, Projection projection,
      Color background, BufferedImage decoration, Path executable, ExportProgress progress)
      throws Exception {
    Path staging = Files.createTempDirectory("nodus-grass-");
    List<String> omitted = new ArrayList<>();
    try {
      final Extent extent = MapExportSupport.extent(projection);
      if (!(projection instanceof Mercator) && !(projection instanceof LLXY)) {
        omitted.add(text("Export_QGIS_projection", "Map projection (exported in WGS 84 instead)"));
      }
      GrassCommand grass = new GrassCommand(executable, staging);
      // Avoid pointing a new workspace at an older extracted project beside the archive.
      Path destinationDirectory = target.toAbsolutePath().getParent();
      String base = "nodus_" + identifier(name);
      String folder = base;
      for (int suffix = 2; Files.exists(destinationDirectory.resolve(folder)); suffix++) {
        folder = base + "_" + suffix;
      }
      Path project = staging.resolve(folder);
      progress.preparing(text("Export_GRASS_progress_create", "Creating the GRASS project…"));
      grass.run("-c", "EPSG:" + extent.epsg(), "-e", project.toString());
      Path mapset = project.resolve("PERMANENT");
      GrassProjectWriter workspace = new GrassProjectWriter(name, extent);
      LegendLayer.ExportSettings decorationSettings = null;
      int count = 0;
      for (Layer layer : layers) {
        progress.layer(layer.getName());
        if (layer instanceof EsriLayer shape) {
          synchronized (shape) {
            EsriGraphicList graphics = shape.getEsriGraphicList();
            if (graphics != null && !graphics.isEmpty()) {
              boolean results = shape instanceof NodusEsriLayer network
                  && network.isDisplayResults();
              writeShape(grass, workspace, staging, mapset, mapName(++count, layer.getName()),
                  layer.getName(), layer.isVisible(), graphics, shape.getModel(), results,
                  Map.of(), omitted, progress);
            }
          }
        } else if (layer instanceof PoliticalBoundariesLayer boundaries && layer.isVisible()) {
          MapExportSupport.BoundaryData data = MapExportSupport.readBoundaries(boundaries);
          writeShape(grass, workspace, staging, mapset, mapName(++count, layer.getName()),
              layer.getName(), true, data.graphics(), data.model(), false, data.colors(), omitted,
              progress);
        } else if (layer instanceof NodusLocationLayer locations && layer.isVisible()) {
          count = writeLocations(grass, workspace, staging, mapset, count, locations, progress);
        } else if (layer instanceof LegendLayer legend && layer.isVisible()) {
          decorationSettings = legend.exportSettings();
        } else if (layer.isVisible()
            && (layer instanceof MapTileLayer || layer instanceof WMSLayer)) {
          omitted.add(layer.getName() + " ("
              + text("Export_GRASS_background", "online base map") + ")");
        } else if (!(layer instanceof LegendLayer) && layer.isVisible() && hasContent(layer)) {
          omitted.add(layer.getName());
        }
      }
      if (count == 0) {
        throw new IOException(text("Export_empty", "There are no geographic layers to export."));
      }
      progress.finalizing();
      grass.run(mapset.toString(), "--exec", "g.region", "-s", "n=" + extent.ymax(),
          "s=" + extent.ymin(), "e=" + extent.xmax(), "w=" + extent.xmin(),
          "rows=" + Math.max(1, projection.getHeight()),
          "cols=" + Math.max(1, projection.getWidth()));
      workspace.addBackground(background);
      if (decoration != null && !MapExportDecorations.cards(decoration).isEmpty()) {
        ImageIO.write(decoration, "png", project.resolve("nodus-decorations.png").toFile());
        workspace.addDecorations(decorationSettings);
        omitted.add(text("Export_GRASS_decorations",
            "Original Nodus decorations (saved as nodus-decorations.png)"));
      }
      workspace.writeLocal(project.resolve("workspace.gxw"), destinationDirectory.resolve(folder));
      workspace.write(project.resolve("workspace-portable.gxw"));
      List<Path> unixLaunchers = GrassProjectLauncher.write(project);
      Files.writeString(project.resolve("README.txt"), """
          Nodus map exported to GRASS GIS

          Unzip the archive and open the launcher for your operating system:
            macOS: double-click Open in GRASS.command.
            Windows: double-click Open in GRASS.bat.
            Linux: run Open in GRASS.sh (for example: bash "Open in GRASS.sh" in a terminal).
          The launchers select the correct project and workspace, even if the folder has moved.
          GRASS GIS must be installed. For a custom installation, set GRASS_EXECUTABLE to its
          command-line launcher. The macOS GRASS app may ignore .gxw files opened from Finder.

          Unzip the archive beside the original ZIP, keeping the extracted project folder intact.
          Open workspace.gxw in GRASS (File > Workspace > Open). GRASS will select the
          exported project and its PERMANENT mapset automatically.

          If the project was moved or extracted to a different directory or computer:
          1. In the GRASS Data panel, click Add existing project (globe with a green plus).
             Select the extracted project folder containing this README and PERMANENT.
          2. Expand that project, right-click PERMANENT and choose Switch mapset.
          3. In GRASS, choose File > Workspace > Open and select workspace-portable.gxw.

          Alternatively, import the original ZIP using g.download.project with a file:/// URL.
          All vector maps and attribute tables are included in the archive.
          If present, nodus-decorations.png contains the original Nodus map decorations.
          """);
      progress.packing();
      // Preserve executable permissions when macOS or Linux extracts the archive.
      MapExportSupport.writeAtomically(target, temporary -> {
        try (var files = Files.walk(project);
            var zip = new ZipArchiveOutputStream(temporary.toFile())) {
          for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
            String nameInZip = staging.relativize(file).toString().replace('\\', '/');
            ZipArchiveEntry entry = new ZipArchiveEntry(nameInZip);
            entry.setUnixMode(UnixStat.FILE_FLAG | (unixLaunchers.contains(file) ? 0755 : 0644));
            zip.putArchiveEntry(entry);
            Files.copy(file, zip);
            zip.closeArchiveEntry();
          }
        }
      });
    } finally {
      try (var files = Files.walk(staging)) {
        for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
          Files.deleteIfExists(file);
        }
      }
    }
    return omitted;
  }

  private static void writeShape(GrassCommand grass, GrassProjectWriter workspace, Path staging,
      Path mapset, String map, String name, boolean visible, EsriGraphicList graphics,
      DbfTableModel model, boolean results, Map<Integer, Color> boundaryColors,
      List<String> omitted, ExportProgress progress) throws Exception {
    if (model != null && graphics.size() != model.getRowCount()) {
      throw new IOException(name + ": geometry and attribute counts differ");
    }
    Type type = Type.fromShape(graphics.getType());
    List<String> fields = fields(model);
    // GRASS owns the cat field, which identifies features in its topology and attribute tables.
    String sourceCat = fields.stream().filter("cat"::equalsIgnoreCase).findFirst().orElse(null);
    String renamedCat = sourceCat == null ? null : newField(fields, "source_cat");
    String visibleField = newField(fields, "nodus_visible");
    String categoryField = newField(fields, "nodus_style");
    String widthField = newField(fields, "nodus_width_px");
    String diameterField = newField(fields, "nodus_diameter_px");
    String resultField = newField(fields, "result");
    String sizeField = newField(fields, "nodus_size_px");
    Map<Style, Integer> styles = new LinkedHashMap<>();
    boolean simplifiedStroke = false;
    boolean simplifiedOpacity = false;
    Path input = staging.resolve(map + ".geojson");
    try (Writer writer = Files.newBufferedWriter(input)) {
      MapExportSupport.startFeatures(writer);
      for (int row = 0; row < graphics.size(); row++) {
        OMGraphic graphic = graphics.get(row);
        Map<String, Object> values = attributes(model, row);
        if (sourceCat != null) {
          values.put(renamedCat, values.remove(sourceCat));
        }
        Symbol symbol = Symbol.fromGraphic(graphic, false);
        Color fill = symbol.fill();
        if (!boundaryColors.isEmpty()) {
          int col = model.getColumnIndexForName("COLOR_MAP");
          int index = col < 0 ? 1 : JDBCUtils.getInt(model.getValueAt(row, col));
          fill = boundaryColors.getOrDefault(index, fill);
        }
        if (type == Type.LINE) {
          fill = new Color(0, 0, 0, 0);
        }
        Style style = new Style(symbol.line(), fill, symbol.oval());
        int category = styles.computeIfAbsent(style, key -> styles.size());
        values.put(categoryField, category);
        values.put(visibleField, graphic.isVisible() ? 1 : 0);
        values.put(widthField, Math.max(1, symbol.stroke().getLineWidth()));
        values.put(diameterField, Math.max(1, symbol.diameter()));
        if (results) {
          RealNetworkObject result = graphic.getAttribute(0) instanceof RealNetworkObject object
              ? object : null;
          values.put(resultField, finite(result == null ? 0 : result.getResult()));
          double size = result == null ? 0 : Math.abs(result.getSize());
          values.put(sizeField, finite(type == Type.POINT ? 2 * (int) size : size));
        }
        if (visible && graphic.isVisible()) {
          simplifiedStroke |= symbol.stroke().getDashArray() != null || symbol.casing() != null;
          simplifiedOpacity |= type != Type.LINE && symbol.line().getAlpha() != 0
              && fill.getAlpha() != 0 && symbol.line().getAlpha() != fill.getAlpha();
        }
        MapExportSupport.writeFeature(writer, row != 0, MapExportGeometry.convert(graphic, type),
            values);
      }
      MapExportSupport.finishFeatures(writer);
    }
    progress.activity(text("Export_GRASS_progress_import", "Importing into GRASS"), name);
    importVector(grass, mapset, input, map);
    workspace.addVector(name, map, visible, type, categoryField, visibleField, widthField,
        diameterField, styles);
    if (simplifiedStroke) {
      omitted.add(name + " (" + text("Export_KMZ_stroke", "dash patterns and line casings") + ")");
    }
    if (simplifiedOpacity) {
      omitted.add(name + " ("
          + text("Export_GRASS_opacity", "separate outline and fill opacity") + ")");
    }
    if (sourceCat != null) {
      omitted.add(name + " (" + sourceCat + " → " + renamedCat + ")");
    }
  }

  private static int writeLocations(GrassCommand grass, GrassProjectWriter workspace,
      Path staging, Path mapset, int count, NodusLocationLayer layer, ExportProgress progress)
      throws Exception {
    for (LocationHandler handler : layer.getLocationHandlers()) {
      if (!(handler instanceof NodusLocationHandler nodus)
          || (!handler.isShowNames() && !handler.isShowLocations())) {
        continue;
      }
      OMGraphicList locations = handler.get(90, -180, -90, 180, null);
      String name = nodus.getEsriLayer().getName() + " – " + layer.getName();
      progress.activity(text("Export_progress_exporting", "Exporting"), name);
      String map = mapName(count + 1, name);
      Path input = staging.resolve(map + ".geojson");
      int points = 0;
      try (Writer writer = Files.newBufferedWriter(input)) {
        MapExportSupport.startFeatures(writer);
        for (OMGraphic graphic : locations) {
          if (graphic instanceof Location location) {
            String label = location.getName() == null ? "" : location.getName();
            MapExportSupport.writeFeature(writer, points++ != 0,
                MapExportGeometry.point(location.lon, location.lat), Map.of("label", label));
          }
        }
        MapExportSupport.finishFeatures(writer);
      }
      if (points == 0) {
        continue;
      }
      count++;
      progress.activity(text("Export_GRASS_progress_import", "Importing into GRASS"), name);
      importVector(grass, mapset, input, map);
      if (handler.isShowNames()) {
        progress.activity(text("Export_GRASS_progress_labels", "Creating labels for"), name);
        grass.run(mapset.toString(), "--exec", "v.label", "map=" + map, "column=label",
            "labels=" + map, "type=point", "reference=right", "bgcolor=none", "border=none",
            "fontsize=" + nodus.getFontName().getSize(),
            "color=" + GrassProjectWriter.color(nodus.getNameColor()), "--quiet");
        workspace.addLabels(name, map);
      }
      if (handler.isShowLocations()) {
        workspace.addLocationMarker(name, map, nodus.getLocationColor());
      }
    }
    return count;
  }

  private static void importVector(GrassCommand grass, Path mapset, Path input, String map)
      throws IOException, InterruptedException {
    grass.run(mapset.toString(), "--exec", "v.import", "input=" + input, "output=" + map,
        "--quiet");
  }

  private static String mapName(int count, String name) {
    return "layer" + count + "_" + identifier(name);
  }

  private static String identifier(String name) {
    String value = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_");
    return value.substring(0, Math.min(40, value.length()));
  }
}
