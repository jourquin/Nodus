/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.printing;

import com.bbn.openmap.Layer;
import com.bbn.openmap.proj.Projection;
import com.github.weisj.jsvg.SVGDocument;
import com.github.weisj.jsvg.parser.DocumentLimits;
import com.github.weisj.jsvg.parser.LoaderContext;
import com.github.weisj.jsvg.parser.SVGLoader;
import com.github.weisj.jsvg.parser.resources.ResourcePolicy;
import com.github.weisj.jsvg.renderer.SVGRenderingHints;
import com.github.weisj.jsvg.view.ViewBox;
import edu.uclouvain.core.nodus.mappanel.exporters.PdfProjectExporter;
import edu.uclouvain.core.nodus.mappanel.exporters.SvgProjectExporter;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.awt.print.Book;
import java.awt.print.PageFormat;
import java.awt.print.Paper;
import java.awt.print.Printable;
import java.awt.print.PrinterException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** A captured vector map shared by preview, printing and file export. */
public final class MapPrintDocument {
  private final SVGDocument map;
  private final int width;
  private final int height;

  private MapPrintDocument(SVGDocument map, int width, int height) {
    this.map = map;
    this.width = width;
    this.height = height;
  }

  static MapPrintDocument capture(Layer[] layers, Projection projection, Color background)
      throws Exception {
    String svg = SvgProjectExporter.captureForPrinting(layers, projection, background);
    return fromSvg(svg, projection);
  }

  /**
   * Loads the map drawing produced by the SVG exporter for print output.
   *
   * @param svg the captured SVG drawing
   * @param projection the drawing's viewport
   * @return the captured map
   * @throws IOException if the drawing cannot be loaded
   */
  public static MapPrintDocument fromSvg(String svg, Projection projection) throws IOException {
    // The drawing is generated locally by Nodus. A network may contain many thousands of paths.
    LoaderContext context = LoaderContext.builder()
        .externalResourcePolicy(ResourcePolicy.DENY_EXTERNAL)
        .documentLimits(new DocumentLimits(
            DocumentLimits.DEFAULT_MAX_NESTING_DEPTH,
            DocumentLimits.DEFAULT_MAX_USE_NESTING_DEPTH, Integer.MAX_VALUE))
        .build();
    SVGDocument document;
    try (var input = new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8))) {
      document = new SVGLoader().load(input, null, context);
    }
    if (document == null) {
      throw new IOException("Unable to load the captured map");
    }
    return new MapPrintDocument(document, projection.getWidth(), projection.getHeight());
  }

  /**
   * Creates a single page containing the entire captured map, without added margins.
   * The page has the same physical size as the corresponding SVG at 96 pixels per inch.
   *
   * @return a one-page printable document
   */
  public Book mapPage() {
    double pointsPerPixel = 72.0 / 96.0;
    double pageWidth = width * pointsPerPixel;
    double pageHeight = height * pointsPerPixel;
    Paper paper = new Paper();
    paper.setSize(pageWidth, pageHeight);
    paper.setImageableArea(0, 0, pageWidth, pageHeight);
    PageFormat page = new PageFormat();
    page.setPaper(paper);
    MapPrintLayout layout = new MapPrintLayout(page, 100, true);
    Book book = new Book();
    book.append(printable(layout), page);
    return book;
  }

  synchronized void paintPage(Graphics2D graphics, MapPrintLayout layout) {
    Graphics2D g = (Graphics2D) graphics.create();
    try {
      Rectangle2D bounds = layout.mapBounds(width, height);
      g.clip(bounds);
      g.translate(bounds.getX(), bounds.getY());
      g.scale(bounds.getWidth() / width, bounds.getHeight() / height);
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
          RenderingHints.VALUE_INTERPOLATION_BILINEAR);
      // Emit embedded images through drawImage, which also works on vector PDF graphics.
      g.setRenderingHint(SVGRenderingHints.KEY_IMAGE_ANTIALIASING,
          SVGRenderingHints.VALUE_IMAGE_ANTIALIASING_OFF);
      map.render(null, g, new ViewBox(width, height));
    } finally {
      g.dispose();
    }
  }

  Printable printable(MapPrintLayout layout) {
    return (graphics, page, index) -> {
      if (index != 0) {
        return Printable.NO_SUCH_PAGE;
      }
      if (!(graphics instanceof Graphics2D g)) {
        throw new PrinterException("A Java2D print graphics context is required");
      }
      paintPage(g, layout.withPage(page));
      return Printable.PAGE_EXISTS;
    };
  }

  void savePdf(Path target, String title, MapPrintLayout layout) throws Exception {
    PageFormat page = layout.page();
    PdfProjectExporter.export(
        target, title, page.getWidth(), page.getHeight(), graphics -> paintPage(graphics, layout));
  }
}
