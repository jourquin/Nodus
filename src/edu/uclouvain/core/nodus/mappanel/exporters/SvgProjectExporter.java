/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.text;

import com.bbn.openmap.Layer;
import com.bbn.openmap.layer.GraticuleLayer;
import com.bbn.openmap.layer.OMGraphicHandlerLayer;
import com.bbn.openmap.layer.policy.BufferedImageRenderPolicy;
import com.bbn.openmap.layer.policy.PanningImageRenderPolicy;
import com.bbn.openmap.layer.policy.RenderPolicy;
import com.bbn.openmap.layer.shape.EsriLayer;
import com.bbn.openmap.layer.shape.ShapeLayer;
import com.bbn.openmap.proj.Proj;
import com.bbn.openmap.proj.Projection;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.ExportProgress;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import org.jfree.svg.SVGGraphics2D;
import org.jfree.svg.SVGHints;
import org.jfree.svg.SVGUnits;
import org.jfree.svg.StandardFontFunction;
import org.jfree.svg.ViewBox;

/**
 * Exports the current Nodus map as an editable, standalone SVG document.
 *
 * <p>Each visible map layer is rendered into its own SVG group using the current projected
 * coordinates, styles and feature visibility. The same Java2D drawing operations used by Nodus
 * produce vector paths, symbols and text. Raster imagery is embedded in the SVG. Layer groups
 * also carry Inkscape layer names so they can be independently selected and edited.
 */
public final class SvgProjectExporter {
  private SvgProjectExporter() {}

  /**
   * Prompts for a destination and exports the current map.
   *
   * @param panel the Nodus map panel
   */
  public static void showDialog(NodusMapPanel panel) {
    MapExportSupport.showDialog(panel, "svg", "SVG (*.svg)",
        text("Export_SVG", "Save as SVG"), text("Export_SVG_done", "SVG map saved:"),
        false, (target, name, layers, projection, background, threshold, decoration, progress) ->
            export(target, layers, projection, background, progress));
  }

  /**
   * Renders the visible layers in display order and saves the document atomically.
   *
   * @param target the destination SVG file
   * @param layers the map layers in foreground-to-background order
   * @param projection the current map projection and viewport
   * @param background the map background color
   * @param progress the export progress reporter
   * @return an empty list after successful rendering
   * @throws Exception if the viewport is invalid, rendering fails or the SVG cannot be saved
   */
  static List<String> export(Path target, Layer[] layers, Projection projection, Color background,
      ExportProgress progress) throws Exception {
    String document = render(layers, projection, background, progress, false);
    progress.finalizing();
    MapExportSupport.writeAtomically(target, temporary ->
        Files.writeString(temporary, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + document,
            StandardCharsets.UTF_8));
    return List.of();
  }

  /**
   * Captures the current map as a vector drawing for printing and preview.
   * Text is captured as glyph outlines to preserve its appearance on different graphics devices.
   *
   * @param layers map layers in foreground-to-background order
   * @param projection current viewport
   * @param background map background
   * @return the SVG drawing
   * @throws Exception if a layer cannot be rendered
   */
  public static String captureForPrinting(Layer[] layers, Projection projection, Color background)
      throws Exception {
    return captureForPrinting(layers, projection, background, ExportProgress.silent(layers.length));
  }

  static String captureForPrinting(Layer[] layers, Projection projection, Color background,
      ExportProgress progress) throws Exception {
    return render(layers, projection, background, progress, true);
  }

  private static String render(Layer[] layers, Projection projection, Color background,
      ExportProgress progress, boolean outlineText) throws Exception {
    int width = projection.getWidth();
    int height = projection.getHeight();
    if (width <= 0 || height <= 0) {
      throw new IOException(text("Export_empty", "There are no geographic layers to export."));
    }

    // Use broadly available, metrically compatible fonts for Java's logical font families.
    // Generic SVG font substitutions can be wider than the original legend's clipping area.
    StandardFontFunction fonts = new StandardFontFunction();
    fonts.put("Dialog", "Arial, Liberation Sans, sans-serif");
    fonts.put("SansSerif", "Arial, Liberation Sans, sans-serif");
    fonts.put("Serif", "Times New Roman, Liberation Serif, serif");
    fonts.put("DialogInput", "Courier New, Liberation Mono, monospace");
    fonts.put("Monospaced", "Courier New, Liberation Mono, monospace");
    SVGGraphics2D svg = new SVGGraphics2D(width, height, SVGUnits.PX);
    svg.setFontFunction(fonts);
    svg.setRenderingHint(SVGHints.KEY_IMAGE_HANDLING, SVGHints.VALUE_IMAGE_HANDLING_EMBED);
    svg.setRenderingHint(
        SVGHints.KEY_DRAW_STRING_TYPE,
        outlineText ? SVGHints.VALUE_DRAW_STRING_TYPE_VECTOR
            : SVGHints.VALUE_DRAW_STRING_TYPE_STANDARD);
    svg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    svg.setClip(0, 0, width, height);

    beginLayer(svg, "background", text("Export_SVG_background", "Background"));
    if (projection instanceof Proj proj) {
      proj.drawBackground(svg, background);
    } else {
      svg.setColor(background);
      svg.fillRect(0, 0, width, height);
    }
    endLayer(svg);

    int exported = 0;
    // OpenMap paints the lowest layer first. Preserve this order in the SVG document.
    for (int i = layers.length - 1; i >= 0; i--) {
      Layer layer = layers[i];
      progress.layer(layer.getName());
      if (!layer.isVisible()) {
        continue;
      }
      String layerName = layer.getName() == null
          ? layer.getClass().getSimpleName() : layer.getName();
      beginLayer(svg, "layer-" + i, layerName);
      Graphics2D graphics = (Graphics2D) svg.create();
      try {
        // Paint the live layer on Swing's event thread, without touching its projection or data.
        if (SwingUtilities.isEventDispatchThread()) {
          paintLayer(layer, graphics);
        } else {
          SwingUtilities.invokeAndWait(() -> paintLayer(layer, graphics));
        }
      } finally {
        graphics.dispose();
        endLayer(svg);
      }
      exported++;
    }
    if (exported == 0) {
      throw new IOException(text("Export_empty", "There are no geographic layers to export."));
    }
    return svg.getSVGElement(null, true, new ViewBox(0, 0, width, height), null, null)
        .replaceFirst("<svg ", "<svg xmlns:inkscape=\"http://www.inkscape.org/namespaces/inkscape\" ");
  }

  /**
   * Paints a layer into the vector graphics context, bypassing OpenMap's raster caches for
   * geographic vector layers.
   *
   * @param layer the visible layer
   * @param graphics the SVG-backed graphics context
   */
  private static void paintLayer(Layer layer, Graphics2D graphics) {
    if ((layer instanceof ShapeLayer || layer instanceof EsriLayer
        || layer instanceof GraticuleLayer) && layer instanceof OMGraphicHandlerLayer vectors) {
      RenderPolicy policy = vectors.getRenderPolicy();
      if (policy instanceof PanningImageRenderPolicy
          || policy instanceof BufferedImageRenderPolicy) {
        if (vectors.getList() != null && vectors.isProjectionOK(vectors.getProjection())) {
          Composite composite = policy.getComposite();
          if (composite != null) {
            graphics.setComposite(composite);
          }
          vectors.getList().render(graphics);
          return;
        }
      }
    }
    layer.paint(graphics);
  }

  /**
   * Opens a named SVG group recognized as an editable layer by Inkscape.
   *
   * @param svg the SVG graphics context
   * @param id a unique XML identifier
   * @param name the human-readable layer label
   */
  private static void beginLayer(SVGGraphics2D svg, String id, String name) {
    svg.setRenderingHint(SVGHints.KEY_BEGIN_GROUP,
        Map.of("id", id, "inkscape:groupmode", "layer", "inkscape:label", name));
  }

  /**
   * Closes the current SVG group.
   *
   * @param svg the SVG graphics context
   */
  private static void endLayer(SVGGraphics2D svg) {
    svg.setRenderingHint(SVGHints.KEY_END_GROUP, true);
  }
}
