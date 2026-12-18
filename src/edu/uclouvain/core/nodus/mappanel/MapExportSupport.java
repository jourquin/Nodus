/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel;

import com.bbn.openmap.Environment;
import com.bbn.openmap.Layer;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.layer.OMGraphicHandlerLayer;
import com.bbn.openmap.layer.legend.LegendLayer;
import com.bbn.openmap.layer.shape.PoliticalBoundariesLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.omGraphics.OMPoint;
import com.bbn.openmap.proj.Projection;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dialog;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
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
import java.util.zip.ZipOutputStream;
import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;

/** Shared map export operations used by the GIS and globe formats. */
final class MapExportSupport {
  private MapExportSupport() {}

  @FunctionalInterface
  interface ExportOperation {
    List<String> export(Path target, String name, Layer[] layers, Projection projection,
        Color background, float threshold, BufferedImage decoration) throws Exception;
  }

  @FunctionalInterface
  interface ArchiveOperation {
    void write(ZipOutputStream zip) throws Exception;
  }

  record BoundaryData(EsriGraphicList graphics, DbfTableModel model, Map<Integer, Color> colors) {}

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

  static void showDialog(NodusMapPanel panel, String extension, String description,
      String title, String doneMessage, ExportOperation operation) {
    NodusProject project = panel.getNodusProject();
    if (project == null || !project.isOpen() || panel.isBusy()) {
      return;
    }
    String name = project.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME);
    JFileChooser chooser = new JFileChooser(project.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH));
    chooser.setDialogTitle(title);
    chooser.setFileFilter(new FileNameExtensionFilter(description, extension));
    chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), name + "." + extension));
    if (chooser.showSaveDialog(panel) != JFileChooser.APPROVE_OPTION) {
      return;
    }
    Path target = chooser.getSelectedFile().toPath().toAbsolutePath();
    if (!target.toString().toLowerCase(Locale.ROOT).endsWith("." + extension)) {
      target = Path.of(target + "." + extension);
    }
    if (Files.exists(target)
        && JOptionPane.showConfirmDialog(panel,
            text("Export_replace", "Replace the existing export file?") + "\n" + target,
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
        return operation.export(
            destination, name, layers, projection, background, threshold, decoration);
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
      String message = doneMessage + "\n" + destination;
      if (!omitted.isEmpty()) {
        message += "\n\n" + text("Export_omitted",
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

  private static BufferedImage captureDecoration(Layer[] layers, Projection projection) {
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

  /** Only replace the requested file after the entire archive has been written successfully. */
  static void writeArchive(Path target, ArchiveOperation operation) throws Exception {
    Path temporary =
        Files.createTempFile(target.toAbsolutePath().getParent(), ".nodus-export-", ".tmp");
    try {
      try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary))) {
        operation.write(zip);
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
  }

  static boolean hasContent(Layer layer) {
    // Network label and drawing layers may be visible by default with an empty list.
    return !(layer instanceof OMGraphicHandlerLayer graphics)
        || (graphics.getList() != null && !graphics.getList().isEmpty());
  }

  static BoundaryData readBoundaries(PoliticalBoundariesLayer layer) throws IOException {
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
    return new BoundaryData(graphics, model, colors);
  }

  static List<String> fields(DbfTableModel model) {
    List<String> fields = new ArrayList<>();
    if (model != null) {
      for (int col = 0; col < model.getColumnCount(); col++) {
        fields.add(model.getColumnName(col));
      }
    }
    return fields;
  }

  static Map<String, Object> attributes(DbfTableModel model, int row) {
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

  static Object finite(double value) {
    return Double.isFinite(value) ? value : null;
  }

  static String newField(List<String> fields, String name) {
    String candidate = name;
    int suffix = 2;
    while (fields.stream().anyMatch(candidate::equalsIgnoreCase)) {
      candidate = name + "_" + suffix++;
    }
    fields.add(candidate);
    return candidate;
  }

  private static Color color(Paint paint) {
    return paint instanceof Color color ? color : new Color(0, 0, 0, 0);
  }

  static String text(String key, String fallback) {
    return Environment.getI18n().get(NodusMapPanel.class, key, fallback);
  }
}
