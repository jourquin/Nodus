/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer;

import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.proj.coords.LatLonPoint;
import edu.uclouvain.core.nodus.compute.results.ResultMapDecoration.Position;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;

/** Draws a north arrow at a map edge. */
final class MapCompass {
  private static final int MARGIN = 12;
  private static final int SIZE = 54;
  private static final Color PAPER = new Color(255, 255, 255, 244);
  private static final Color BORDER = new Color(147, 156, 166);
  private static final Color NORTH = new Color(35, 44, 54);

  private MapCompass() {}

  /** Draws the compass and reserves space for it from its anchor to its inner edge. */
  static Rectangle paint(
      Graphics2D graphics, Projection projection, Position position, Rectangle scaleBounds) {
    int availableWidth = projection.getWidth() - 2 * MARGIN;
    int availableHeight = projection.getHeight() - 2 * MARGIN;
    if (availableWidth < SIZE || availableHeight < SIZE) {
      return null;
    }

    boolean bottom = position.chooserPosition().getRow() == 2;
    int x = MARGIN + (availableWidth - SIZE) * position.chooserPosition().getColumn() / 2;
    int anchorY = bottom ? MARGIN + availableHeight - SIZE : MARGIN;
    Rectangle bounds = new Rectangle(x, anchorY, SIZE, SIZE);
    if (scaleBounds != null && bounds.intersects(scaleBounds)) {
      bounds.y =
          bottom ? scaleBounds.y - MARGIN - SIZE : scaleBounds.y + scaleBounds.height + MARGIN;
      if (bounds.y < MARGIN || bounds.y + SIZE > MARGIN + availableHeight) {
        return null;
      }
    }

    int centerX = x + SIZE / 2;
    int centerY = bounds.y + SIZE / 2;
    double north = northAngle(projection, centerX, centerY);
    Graphics2D g = (Graphics2D) graphics.create();
    try {
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setColor(PAPER);
      g.fillOval(x, bounds.y, SIZE, SIZE);
      g.setColor(BORDER);
      g.drawOval(x, bounds.y, SIZE, SIZE);

      g.translate(centerX, centerY);
      g.rotate(north);
      g.fillPolygon(new int[] {-6, 6, 0}, new int[] {0, 0, 15}, 3);
      g.setColor(NORTH);
      g.fillPolygon(new int[] {-6, 0, 6}, new int[] {0, -13, 0}, 3);
      g.rotate(-north);

      g.setFont(g.getFont().deriveFont(Font.BOLD, 10f));
      FontMetrics metrics = g.getFontMetrics();
      float labelX = (float) (20 * Math.sin(north)) - metrics.charWidth('N') / 2f;
      float labelY =
          (float) (-20 * Math.cos(north)) + (metrics.getAscent() - metrics.getDescent()) / 2f;
      g.drawString("N", labelX, labelY);
    } finally {
      g.dispose();
    }

    return bounds.union(new Rectangle(x, anchorY, SIZE, SIZE));
  }

  private static double northAngle(Projection projection, int x, int y) {
    LatLonPoint.Double center = projection.inverse(x, y, new LatLonPoint.Double());
    LatLonPoint.Double nearby = projection.inverse(x, y - 10, new LatLonPoint.Double());
    double step = Math.max(0.000001, Math.abs(nearby.getLatitude() - center.getLatitude()));
    double lat = center.getLatitude();
    double lon = center.getLongitude();
    Point2D north = projection.forward(Math.min(90, lat + step), lon, new Point2D.Double());
    Point2D south = projection.forward(Math.max(-90, lat - step), lon, new Point2D.Double());
    double dx = north.getX() - south.getX();
    double dy = south.getY() - north.getY();
    return Double.isFinite(dx) && Double.isFinite(dy) ? Math.atan2(dx, dy) : 0;
  }
}
