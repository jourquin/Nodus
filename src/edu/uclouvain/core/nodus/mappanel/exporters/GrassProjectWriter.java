/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import com.bbn.openmap.layer.legend.LegendLayer.ExportSettings;
import com.bbn.openmap.layer.legend.ResultMapDecoration.Position;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportGeometry.Type;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.Extent;
import java.awt.Color;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** Writes a portable GRASS wxGUI workspace for the imported native vector maps. */
final class GrassProjectWriter {
  record Style(Color line, Color fill, boolean oval) {
    double opacity() {
      return Math.max(line.getAlpha(), fill.getAlpha()) / 255.0;
    }
  }

  private final Document document;
  private final Element display;

  GrassProjectWriter(String name, Extent extent) throws Exception {
    document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
    Element root = document.createElement("gxw");
    document.appendChild(root);
    // The mapset is selected before opening the workspace. No machine-specific GISDBASE is saved.
    display = element(root, "display", "name", name, "render", "1", "mode", "0",
        "showCompExtent", "0", "alignExtent", "1", "constrainRes", "0",
        "showStatusbar", "1", "showToolbars", "1", "isDocked", "1", "viewMode", "2d",
        "extent", extent.xmin() + "," + extent.ymin() + "," + extent.xmax() + ","
            + extent.ymax() + ",0,1", "tbres", "1");
  }

  void addVector(String name, String map, boolean visible, Type type, String categoryField,
      String visibleField, String widthField, String diameterField, Map<Style, Integer> styles) {
    Element parent = styles.size() > 1
        ? element(display, "group", "name", name, "checked", checked(visible)) : display;
    for (Map.Entry<Style, Integer> entry : styles.entrySet()) {
      Style style = entry.getKey();
      String label = styles.size() > 1 ? name + " (" + (entry.getValue() + 1) + ")" : name;
      Element task = layer(parent, label, visible, style.opacity(), "vector", "d.vect");
      parameter(task, "map", map + "@PERMANENT");
      parameter(task, "type", switch (type) {
        case POINT -> "point";
        case LINE -> "line";
        case POLYGON -> "area";
      });
      parameter(task, "where", visibleField + " = 1 AND " + categoryField + " = "
          + entry.getValue());
      parameter(task, "color", color(style.line()));
      if (type != Type.LINE) {
        parameter(task, "fill_color", color(style.fill()));
      }
      parameter(task, "width_column", widthField);
      if (type == Type.POINT) {
        parameter(task, "icon", style.oval() ? "basic/circle" : "basic/box");
        parameter(task, "size", "1");
        parameter(task, "size_column", diameterField);
      }
      parameter(task, "legend_label", label);
    }
  }

  void addLocationMarker(String name, String map, Color color) {
    Element task = layer(display, name, true, color.getAlpha() / 255.0, "vector", "d.vect");
    element(task, "flag", "name", "s");
    parameter(task, "map", map + "@PERMANENT");
    parameter(task, "type", "point");
    parameter(task, "icon", "basic/circle");
    parameter(task, "size", "4");
    parameter(task, "color", color(color));
    parameter(task, "fill_color", color(color));
  }

  void addLabels(String name, String map) {
    Element task = layer(display, name, true, 1, "labels", "d.labels");
    parameter(task, "labels", map + "@PERMANENT");
  }

  void addDecorations(ExportSettings settings) {
    if (settings == null || settings.networkLegend()) {
      Position position = settings == null ? Position.UPPER_LEFT : settings.networkPosition();
      boolean sharesTitle = settings != null && !settings.title().isBlank()
          && position == settings.titlePosition();
      addLegend(position, sharesTitle);
    }
    if (settings != null && !settings.title().isBlank()) {
      Element overlay = element(display, "overlay", "name", "d.text");
      element(overlay, "flag", "name", "b");
      element(overlay, "flag", "name", "s");
      Position position = settings.titlePosition();
      int column = position.chooserPosition().getColumn();
      boolean bottom = position.chooserPosition().getRow() == 2;
      String[] horizontal = {"l", "c", "r"};
      int[] x = {2, 50, 98};
      parameter(overlay, "text", settings.title());
      parameter(overlay, "at", x[column] + "," + (bottom ? 3 : 97));
      parameter(overlay, "align", (bottom ? "l" : "u") + horizontal[column]);
      parameter(overlay, "size", "16");
      parameter(overlay, "color", "black");
      parameter(overlay, "bgcolor", "white");
    }
  }

  private void addLegend(Position position, boolean sharesTitle) {
    Element overlay = element(display, "overlay", "name", "d.legend.vect");
    element(overlay, "flag", "name", "b");
    int[] x = {2, 38, 72};
    boolean bottom = position.chooserPosition().getRow() == 2;
    int y = bottom ? 25 : 95;
    if (sharesTitle) {
      y += bottom ? 8 : -8;
    }
    parameter(overlay, "at", x[position.chooserPosition().getColumn()] + "," + y);
    parameter(overlay, "fontsize", "12");
  }

  void addBackground(Color background) {
    if (background != null && background.getAlpha() > 0 && !Color.WHITE.equals(background)) {
      element(display, "layer", "type", "command", "name",
          "d.background color=" + color(background), "checked", "1");
    }
  }

  void write(Path file) throws Exception {
    try (var output = Files.newOutputStream(file)) {
      TransformerFactory.newInstance().newTransformer().transform(
          new DOMSource(document), new StreamResult(output));
    }
  }

  /** Writes a workspace that selects the expected extracted project when opened by GRASS. */
  void writeLocal(Path file, Path projectDirectory) throws Exception {
    Element root = document.getDocumentElement();
    Element session = document.createElement("session");
    root.insertBefore(session, display);
    try {
      Path project = projectDirectory.toAbsolutePath().normalize();
      element(session, "database").setTextContent(project.getParent().toString());
      element(session, "location").setTextContent(project.getFileName().toString());
      element(session, "mapset").setTextContent("PERMANENT");
      write(file);
    } finally {
      root.removeChild(session);
    }
  }

  static String color(Color color) {
    return color.getAlpha() == 0 ? "none"
        : color.getRed() + ":" + color.getGreen() + ":" + color.getBlue();
  }

  private Element layer(Element parent, String name, boolean visible, double opacity,
      String type, String command) {
    Element layer = element(parent, "layer", "type", type, "name", name,
        "checked", checked(visible), "opacity", Double.toString(opacity));
    return element(layer, "task", "name", command);
  }

  private void parameter(Element task, String name, String value) {
    element(element(task, "parameter", "name", name), "value").setTextContent(value);
  }

  private Element element(Element parent, String name, String... attributes) {
    Element child = document.createElement(name);
    for (int i = 0; i < attributes.length; i += 2) {
      child.setAttribute(attributes[i], attributes[i + 1]);
    }
    parent.appendChild(child);
    return child;
  }

  private static String checked(boolean value) {
    return value ? "1" : "0";
  }
}
