/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import org.jfree.pdf.PDFDocument;
import org.jfree.pdf.PDFHints;

/** Saves a Java2D page as a vector PDF. */
public final class PdfProjectExporter {
  private PdfProjectExporter() {}

  /**
   * Writes a single page using the supplied painter, preserving the existing file on failure.
   *
   * @param target destination PDF
   * @param title document title
   * @param width page width in points
   * @param height page height in points
   * @param painter page drawing operation
   * @throws Exception if the page cannot be rendered or saved
   */
  public static void export(
      Path target, String title, double width, double height, Consumer<Graphics2D> painter)
      throws Exception {
    PDFDocument document = new PDFDocument();
    document.setTitle(title);
    Graphics2D graphics =
        document.createPage(new Rectangle2D.Double(0, 0, width, height)).getGraphics2D();
    try {
      graphics.setRenderingHint(
          PDFHints.KEY_DRAW_STRING_TYPE, PDFHints.VALUE_DRAW_STRING_TYPE_VECTOR);
      painter.accept(graphics);
    } finally {
      graphics.dispose();
    }
    MapExportSupport.writeAtomically(
        target, temporary -> Files.write(temporary, document.getPDFBytes()));
  }
}
