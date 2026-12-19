/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.printing;

import java.awt.geom.Rectangle2D;
import java.awt.print.PageFormat;
import java.awt.print.Paper;
import javax.print.attribute.standard.MediaSize;
import javax.print.attribute.standard.MediaSizeName;

/** Physical page geometry shared by preview, printing and PDF export. */
record MapPrintLayout(PageFormat page, int sizePercent, boolean centered) {
  private static final double POINTS_PER_MM = 72.0 / 25.4;

  record Margins(double left, double top, double right, double bottom) {}

  MapPrintLayout {
    page = (PageFormat) page.clone();
    if (page.getImageableWidth() <= 0 || page.getImageableHeight() <= 0
        || sizePercent <= 0 || sizePercent > 100) {
      throw new IllegalArgumentException("Invalid printable area or map size");
    }
  }

  @Override
  public PageFormat page() {
    return (PageFormat) page.clone();
  }

  static PageFormat pageFormat(MediaSizeName name, boolean landscape, Margins margins) {
    MediaSize media = MediaSize.getMediaSizeForName(name);
    double width = media.getX(MediaSize.MM) * POINTS_PER_MM;
    double height = media.getY(MediaSize.MM) * POINTS_PER_MM;
    double left = margins.left() * POINTS_PER_MM;
    double top = margins.top() * POINTS_PER_MM;
    double right = margins.right() * POINTS_PER_MM;
    double bottom = margins.bottom() * POINTS_PER_MM;

    Paper paper = new Paper();
    paper.setSize(width, height);
    // Paper coordinates are portrait coordinates even for a landscape PageFormat.
    if (landscape) {
      paper.setImageableArea(top, right, width - top - bottom, height - left - right);
    } else {
      paper.setImageableArea(left, top, width - left - right, height - top - bottom);
    }
    PageFormat format = new PageFormat();
    format.setOrientation(landscape ? PageFormat.LANDSCAPE : PageFormat.PORTRAIT);
    format.setPaper(paper);
    return format;
  }

  Rectangle2D mapBounds(double width, double height) {
    double scale = Math.min(page.getImageableWidth() / width, page.getImageableHeight() / height)
        * sizePercent / 100.0;
    double mapWidth = width * scale;
    double mapHeight = height * scale;
    double x = page.getImageableX();
    double y = page.getImageableY();
    if (centered) {
      x += (page.getImageableWidth() - mapWidth) / 2;
      y += (page.getImageableHeight() - mapHeight) / 2;
    }
    return new Rectangle2D.Double(x, y, mapWidth, mapHeight);
  }

  MapPrintLayout withPage(PageFormat format) {
    return new MapPrintLayout(format, sizePercent, centered);
  }
}
