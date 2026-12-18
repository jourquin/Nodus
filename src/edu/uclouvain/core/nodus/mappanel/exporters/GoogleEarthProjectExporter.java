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
import com.bbn.openmap.proj.Projection;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportGeometry.Type;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.ExportProgress;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.Symbol;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLStreamException;

/** Exports the current Nodus map as a self-contained Google Earth KMZ file. */
public final class GoogleEarthProjectExporter {
  private GoogleEarthProjectExporter() {}

  /**
   * Prompts for the destination and exports the open map to Google Earth.
   *
   * @param panel the map panel whose current project and view will be exported
   */
  public static void showDialog(NodusMapPanel panel) {
    MapExportSupport.showDialog(panel, "kmz", "Google Earth (*.kmz)",
        text("Export_KMZ", "Export to Google Earth"),
        text("Export_KMZ_done", "Google Earth project exported:"),
        (target, name, layers, projection, background, threshold, decoration, progress) ->
            export(target, name, layers, projection, decoration, progress));
  }

  static List<String> export(Path target, String name, Layer[] layers, Projection projection,
      BufferedImage decoration) throws Exception {
    return export(target, name, layers, projection, decoration,
        ExportProgress.silent(layers.length));
  }

  static List<String> export(Path target, String name, Layer[] layers, Projection projection,
      BufferedImage decoration, ExportProgress progress) throws Exception {
    List<String> omitted = new ArrayList<>();
    MapExportSupport.writeArchive(target, zip -> {
      KmlProjectWriter project = new KmlProjectWriter(zip, name, projection);
      int exported = 0;
      for (Layer layer : layers) {
        progress.layer(layer.getName());
        if (layer instanceof EsriLayer shape) {
          if (exportShape(project, shape, omitted)) {
            exported++;
          }
        } else if (layer instanceof PoliticalBoundariesLayer boundaries) {
          if (boundaries.isVisible()) {
            MapExportSupport.BoundaryData data = MapExportSupport.readBoundaries(boundaries);
            writeShape(project, boundaries.getName(), true, data.graphics(), data.model(),
                false, data.colors(), omitted);
            exported++;
          }
        } else if (layer instanceof NodusLocationLayer locations) {
          exported += exportLocations(project, locations);
        } else if (layer.isVisible()
            && (layer instanceof WMSLayer || layer instanceof MapTileLayer)) {
          omitted.add(layer.getName() + " (" + text("Export_KMZ_background",
              "Google Earth uses its own base map") + ")");
        } else if (!(layer instanceof LegendLayer) && layer.isVisible() && hasContent(layer)) {
          omitted.add(layer.getName());
        }
      }
      if (exported == 0) {
        throw new IOException(
            text("Export_empty", "There are no geographic layers to export."));
      }
      progress.finalizing();
      if (decoration != null) {
        project.decorations(text("Export_decorations", "Nodus decorations"), decoration);
      }
      progress.packing();
      project.finish();
    });
    return omitted;
  }

  private static boolean exportShape(KmlProjectWriter project, EsriLayer layer,
      List<String> omitted) throws IOException, XMLStreamException {
    synchronized (layer) {
      EsriGraphicList graphics = layer.getEsriGraphicList();
      if (graphics == null || graphics.isEmpty()) {
        return false;
      }
      boolean results = layer instanceof NodusEsriLayer network && network.isDisplayResults();
      writeShape(project, layer.getName(), layer.isVisible(), graphics, layer.getModel(),
          results, Map.of(), omitted);
      return true;
    }
  }

  private static void writeShape(KmlProjectWriter project, String name, boolean visible,
      EsriGraphicList graphics, DbfTableModel model, boolean results,
      Map<Integer, Color> boundaryColors, List<String> omitted)
      throws IOException, XMLStreamException {
    if (model != null && graphics.size() != model.getRowCount()) {
      throw new IOException(name + ": geometry and attribute counts differ");
    }
    Type type = Type.fromShape(graphics.getType());
    List<String> fields = fields(model);
    String resultField = newField(fields, "result");
    String sizeField = newField(fields, "_nodus_size_px");
    boolean simplifiedStroke = false;
    project.folder(name, visible);
    for (int row = 0; row < graphics.size(); row++) {
      OMGraphic graphic = graphics.get(row);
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
        double size = result == null ? 0 : Math.abs(result.getSize());
        if (type == Type.POINT) {
          size = 2 * (int) size;
        }
        values.put(sizeField, finite(size));
      }
      // Earth can derive a folder's checkbox state from its children when opening a KMZ.
      boolean featureVisible = visible && graphic.isVisible();
      if (featureVisible && type != Type.POINT
          && (symbol.stroke().getDashArray() != null
              || (symbol.casing() != null && symbol.casing().getAlpha() != 0))) {
        simplifiedStroke = true;
      }
      project.placemark(featureName(name, row, values), featureVisible, type, symbol,
          MapExportGeometry.convert(graphic, type), values, null, 0);
    }
    project.endFolder();
    if (simplifiedStroke) {
      omitted.add(name + " ("
          + text("Export_KMZ_stroke", "dash patterns and line casings") + ")");
    }
  }

  private static String featureName(String layer, int row, Map<String, Object> values) {
    for (String field : List.of("name", "cntry_name", "zone1_name", NodusC.DBF_NUM)) {
      for (Map.Entry<String, Object> entry : values.entrySet()) {
        if (field.equalsIgnoreCase(entry.getKey()) && entry.getValue() != null
            && !entry.getValue().toString().isBlank()) {
          return entry.getValue().toString();
        }
      }
    }
    return layer + " " + (row + 1);
  }

  private static int exportLocations(KmlProjectWriter project, NodusLocationLayer layer)
      throws IOException, XMLStreamException {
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
      project.folder(nodus.getEsriLayer().getName() + " – " + layer.getName(), true);
      Color color = handler.isShowLocations() ? nodus.getLocationColor() : new Color(0, 0, 0, 0);
      Symbol marker = new Symbol(color, color, null, new BasicStroke(1), true, 4);
      double labelScale = handler.isShowNames() ? nodus.getFontName().getSize2D() / 12 : 0;
      int count = 0;
      for (OMGraphic graphic : locations) {
        if (graphic instanceof Location location) {
          String name = location.getName();
          if (name == null) {
            name = "";
          }
          project.placemark(name, true, Type.POINT, marker,
              MapExportGeometry.point(location.lon, location.lat), Map.of("label", name),
              nodus.getNameColor(), labelScale);
          count++;
        }
      }
      project.endFolder();
      if (count > 0) {
        exported++;
      }
    }
    return exported;
  }
}
