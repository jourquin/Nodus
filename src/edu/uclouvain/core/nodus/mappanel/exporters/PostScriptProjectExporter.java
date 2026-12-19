/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import static edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.text;

import com.bbn.openmap.Layer;
import com.bbn.openmap.proj.Projection;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.ExportProgress;
import edu.uclouvain.core.nodus.mappanel.printing.MapPrintDocument;
import java.awt.Color;
import java.awt.print.Book;
import java.awt.print.PageFormat;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.xmlgraphics.java2d.GraphicContext;
import org.apache.xmlgraphics.java2d.ps.AbstractPSDocumentGraphics2D;
import org.apache.xmlgraphics.java2d.ps.EPSDocumentGraphics2D;
import org.apache.xmlgraphics.java2d.ps.PSDocumentGraphics2D;

/** Exports a single map as vector PostScript or Encapsulated PostScript. */
public final class PostScriptProjectExporter {
  private PostScriptProjectExporter() {}

  /**
   * Prompts for a PostScript destination and saves the current map.
   *
   * @param panel the Nodus map panel
   */
  public static void showDialog(NodusMapPanel panel) {
    MapExportSupport.showDialog(panel, "ps", "PostScript (*.ps)",
        text("Export_PostScript", "Save as PostScript"),
        text("Export_PostScript_done", "PostScript map saved:"), false,
        (target, name, layers, projection, background, threshold, decoration, progress) ->
            export(target, layers, projection, background, progress));
  }

  /**
   * Prompts for an Encapsulated PostScript destination and saves the current map.
   *
   * @param panel the Nodus map panel
   */
  public static void showEpsDialog(NodusMapPanel panel) {
    MapExportSupport.showDialog(panel, "eps", "Encapsulated PostScript (*.eps)",
        text("Export_EPS", "Save as EPS"), text("Export_EPS_done", "EPS map saved:"), false,
        (target, name, layers, projection, background, threshold, decoration, progress) ->
            exportEps(target, layers, projection, background, progress));
  }

  static List<String> export(Path target, Layer[] layers, Projection projection,
      Color background, ExportProgress progress) throws Exception {
    return exportDocument(target, layers, projection, background, progress, false);
  }

  static List<String> exportEps(Path target, Layer[] layers, Projection projection,
      Color background, ExportProgress progress) throws Exception {
    return exportDocument(target, layers, projection, background, progress, true);
  }

  private static List<String> exportDocument(Path target, Layer[] layers, Projection projection,
      Color background, ExportProgress progress, boolean eps) throws Exception {
    String svg = SvgProjectExporter.captureForPrinting(layers, projection, background, progress);
    Book pages = MapPrintDocument.fromSvg(svg, projection).mapPage();
    PageFormat page = pages.getPageFormat(0);
    // Apache's document API accepts whole PostScript points. Round up to contain the map.
    int width = (int) Math.ceil(page.getWidth());
    int height = (int) Math.ceil(page.getHeight());
    progress.finalizing();
    MapExportSupport.writeAtomically(target, temporary -> {
      try (OutputStream output = Files.newOutputStream(temporary)) {
        AbstractPSDocumentGraphics2D root = eps ? new EPSDocumentGraphics2D(true)
            : new PSDocumentGraphics2D(true);
        root.setGraphicContext(new GraphicContext());
        root.setupDocument(output, width, height);
        root.preparePainting();
        PostScriptTransparencyGraphics graphics =
            new PostScriptTransparencyGraphics(root, width, height);
        try {
          pages.getPrintable(0).print(graphics, page, 0);
          graphics.flatten(pages.getPrintable(0), page);
          root.finish();
        } finally {
          graphics.dispose();
          root.dispose();
        }
      }
    });
    return List.of();
  }
}
