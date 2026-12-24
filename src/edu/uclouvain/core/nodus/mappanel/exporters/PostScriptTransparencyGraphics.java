/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ImageObserver;
import java.awt.image.RenderedImage;
import java.awt.image.renderable.RenderableImage;
import java.awt.print.PageFormat;
import java.awt.print.Printable;
import java.awt.print.PrinterException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.BitSet;
import org.apache.xmlgraphics.java2d.ps.PSGraphics2D;

/**
 * Retains opaque Java2D shapes as PostScript vectors and records the regions that need
 * compositing. Those regions are replayed from the original map on an opaque raster, including
 * all foreground and background graphics in their original drawing order.
 */
final class PostScriptTransparencyGraphics extends PSGraphics2D {
  // Tiles are measured in PostScript points. Render their contents at 288 dpi.
  private static final int TILE = 64;
  private static final int PIXELS_PER_POINT = 4;
  private final int width;
  private final int height;
  private final int columns;
  private final BitSet tiles;

  PostScriptTransparencyGraphics(PSGraphics2D root, int width, int height) {
    super(root);
    this.width = width;
    this.height = height;
    columns = (width + TILE - 1) / TILE;
    tiles = new BitSet();
  }

  private PostScriptTransparencyGraphics(PostScriptTransparencyGraphics parent) {
    super(parent);
    width = parent.width;
    height = parent.height;
    columns = parent.columns;
    tiles = parent.tiles;
  }

  @Override
  public Graphics create() {
    return new PostScriptTransparencyGraphics(this);
  }

  @Override
  public void handleIOException(IOException exception) {
    throw new UncheckedIOException(exception);
  }

  private boolean requiresFlattening() {
    // Apache supports solid opaque colors. Java2D gradients and alpha compositing require
    // rendering against the actual map background.
    return !(getPaint() instanceof Color color) || color.getAlpha() != 255
        || !AlphaComposite.SrcOver.equals(getComposite());
  }

  @Override
  public void fill(Shape shape) {
    if (requiresFlattening()) {
      record(shape);
    } else {
      super.fill(shape);
    }
  }

  @Override
  public void draw(Shape shape) {
    if (requiresFlattening()) {
      record(getStroke().createStrokedShape(shape));
    } else {
      super.draw(shape);
    }
  }

  // Image rendering can involve alpha channels, interpolation and compositing. The image
  // already consists of pixels, so replay its footprint with the original map as well.
  @Override
  public boolean drawImage(Image image, AffineTransform transform, ImageObserver observer) {
    record(transform.createTransformedShape(new Rectangle(0, 0,
        image.getWidth(observer), image.getHeight(observer))));
    return true;
  }

  @Override
  public boolean drawImage(Image image, int x, int y, ImageObserver observer, Color background,
      RenderedImage rendered) {
    record(new Rectangle(x, y, image.getWidth(observer), image.getHeight(observer)));
    return true;
  }

  @Override
  public boolean drawImage(Image image, int x, int y, int w, int h, ImageObserver observer) {
    record(new Rectangle2D.Double(Math.min(x, x + w), Math.min(y, y + h),
        Math.abs(w), Math.abs(h)));
    return true;
  }

  @Override
  public void drawRenderedImage(RenderedImage image, AffineTransform transform) {
    record(transform.createTransformedShape(new Rectangle(image.getMinX(), image.getMinY(),
        image.getWidth(), image.getHeight())));
  }

  @Override
  public void drawRenderableImage(RenderableImage image, AffineTransform transform) {
    record(transform.createTransformedShape(new Rectangle2D.Double(image.getMinX(), image.getMinY(),
        image.getWidth(), image.getHeight())));
  }

  private void record(Shape shape) {
    AffineTransform transform = getTransform();
    Rectangle bounds = transform.createTransformedShape(shape).getBounds();
    // Include antialiased edge pixels and constrain the affected area to the current clip.
    bounds.grow(2, 2);
    if (getClip() != null) {
      bounds = bounds.intersection(transform.createTransformedShape(getClip()).getBounds());
    }
    bounds = bounds.intersection(new Rectangle(0, 0, width, height));
    if (bounds.isEmpty()) {
      return;
    }
    int firstColumn = bounds.x / TILE;
    int lastColumn = (bounds.x + bounds.width - 1) / TILE;
    int firstRow = bounds.y / TILE;
    int lastRow = (bounds.y + bounds.height - 1) / TILE;
    for (int row = firstRow; row <= lastRow; row++) {
      tiles.set(row * columns + firstColumn, row * columns + lastColumn + 1);
    }
  }

  /** Replays only the affected tiles and overlays them on the vector page. */
  void flatten(Printable printable, PageFormat page) throws PrinterException {
    for (int index = tiles.nextSetBit(0); index >= 0; index = tiles.nextSetBit(index + 1)) {
      int row = index / columns;
      int column = index % columns;
      int end = Math.min(tiles.nextClearBit(index), (row + 1) * columns);
      int x = column * TILE;
      int y = row * TILE;
      int w = Math.min((end - row * columns) * TILE, width) - x;
      int h = Math.min(TILE, height - y);
      BufferedImage image = new BufferedImage(w * PIXELS_PER_POINT, h * PIXELS_PER_POINT,
          BufferedImage.TYPE_INT_RGB);
      Graphics2D raster = image.createGraphics();
      try {
        raster.setColor(Color.WHITE);
        raster.fillRect(0, 0, image.getWidth(), image.getHeight());
        raster.scale(PIXELS_PER_POINT, PIXELS_PER_POINT);
        raster.translate(-x, -y);
        printable.print(raster, page, 0);
      } finally {
        raster.dispose();
      }
      AffineTransform placement = AffineTransform.getTranslateInstance(x, y);
      placement.scale(1.0 / PIXELS_PER_POINT, 1.0 / PIXELS_PER_POINT);
      super.drawRenderedImage(image, placement);
      index = end - 1;
    }
  }
}
