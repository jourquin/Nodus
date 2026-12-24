/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.printing;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.print.PageFormat;
import javax.swing.JPanel;
import javax.swing.SwingWorker;

/** Displays the physical page and its current printable area. */
final class MapPrintPreview extends JPanel {
  private static final long serialVersionUID = 1L;
  static final String READY_PROPERTY = "previewReady";
  private static final int PADDING = 24;
  private MapPrintDocument document;
  private MapPrintLayout layout;

  private record Request(MapPrintDocument document, MapPrintLayout layout, int width, int height) {}

  private Request requested;
  private SwingWorker<BufferedImage, Void> worker;
  private BufferedImage image;
  private String error;

  MapPrintPreview() {
    setPreferredSize(new Dimension(560, 460));
    setBackground(new Color(225, 228, 232));
  }

  void setPreview(MapPrintDocument document, MapPrintLayout layout) {
    this.document = document;
    this.layout = layout;
    requested = null;
    setImage(null);
    error = null;
    setToolTipText(null);
    repaint();
  }

  boolean isReady() {
    return image != null;
  }

  private void setImage(BufferedImage image) {
    boolean wasReady = isReady();
    this.image = image;
    firePropertyChange(READY_PROPERTY, wasReady, isReady());
  }

  @Override
  protected void paintComponent(Graphics graphics) {
    super.paintComponent(graphics);
    if (layout == null || !(graphics instanceof Graphics2D source)
        || getWidth() <= 2 * PADDING || getHeight() <= 2 * PADDING) {
      return;
    }
    PageFormat page = layout.page();
    double fit = Math.min(
        (getWidth() - 2.0 * PADDING) / page.getWidth(),
        (getHeight() - 2.0 * PADDING) / page.getHeight());
    int width = Math.max(1, (int) Math.round(page.getWidth() * fit));
    int height = Math.max(1, (int) Math.round(page.getHeight() * fit));
    int x = (getWidth() - width) / 2;
    int y = (getHeight() - height) / 2;
    Graphics2D g = (Graphics2D) source.create();
    try {
      g.setColor(new Color(150, 155, 162));
      g.fillRect(x + 3, y + 3, width, height);
      g.setColor(Color.WHITE);
      g.fillRect(x, y, width, height);
      if (document != null) {
        double pixelScale = getGraphicsConfiguration() == null ? 1
            : Math.max(1, getGraphicsConfiguration().getDefaultTransform().getScaleX());
        int pixelsWide = (int) Math.ceil(width * pixelScale);
        int pixelsHigh = (int) Math.ceil(height * pixelScale);
        Request next = new Request(document, layout, pixelsWide, pixelsHigh);
        if (!next.equals(requested)) {
          requested = next;
          setImage(null);
          error = null;
          setToolTipText(null);
          startRender();
        }
        if (image != null) {
          g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
              RenderingHints.VALUE_INTERPOLATION_BILINEAR);
          g.drawImage(image, x, y, width, height, null);
        } else {
          String message = error == null
              ? MapPrintDlg.text("Preparing_preview", "Preparing preview…")
              : MapPrintDlg.text("Preview_unavailable", "Preview unavailable");
          FontMetrics metrics = g.getFontMetrics();
          g.setColor(Color.DARK_GRAY);
          g.drawString(message, x + (width - metrics.stringWidth(message)) / 2, y + height / 2);
        }
      }

      // Margin guides are preview-only, outside the shared page renderer.
      g.setColor(new Color(150, 155, 162));
      g.drawRect(x, y, width, height);
      g.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
          10, new float[] {3, 3}, 0));
      g.draw(new Rectangle2D.Double(
          x + page.getImageableX() * fit, y + page.getImageableY() * fit,
          page.getImageableWidth() * fit, page.getImageableHeight() * fit));
    } finally {
      g.dispose();
    }
  }

  private void startRender() {
    if (worker != null || requested == null) {
      return;
    }
    Request request = requested;
    worker = new SwingWorker<>() {
      @Override
      protected BufferedImage doInBackground() {
        return render(request);
      }

      @Override
      protected void done() {
        worker = null;
        if (request.equals(requested)) {
          try {
            setImage(get());
          } catch (Exception failure) {
            error = failure.toString();
            setToolTipText(error);
          }
          repaint();
        } else {
          startRender();
        }
      }
    };
    worker.execute();
  }

  private static BufferedImage render(Request request) {
    int width = request.width();
    int height = request.height();
    PageFormat page = request.layout().page();
    BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = result.createGraphics();
    try {
      graphics.setColor(Color.WHITE);
      graphics.fillRect(0, 0, width, height);
      graphics.scale(width / page.getWidth(), height / page.getHeight());
      request.document().paintPage(graphics, request.layout());
    } finally {
      graphics.dispose();
    }
    return result;
  }
}
