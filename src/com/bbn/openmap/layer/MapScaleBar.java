/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer;

import com.bbn.openmap.proj.GreatCircle;
import com.bbn.openmap.proj.Length;
import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.proj.coords.LatLonPoint;
import edu.uclouvain.core.nodus.compute.results.ResultMapDecoration.Position;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Line2D;
import java.math.BigDecimal;
import java.math.MathContext;
import java.text.NumberFormat;

/** Draws a scale measured at its actual position in the target projection. */
final class MapScaleBar {
  private static final int MARGIN = 12;
  private static final int PADDING = 8;
  private static final int BAR_WIDTH = 150;
  private static final int TICK_HEIGHT = 5;

  private MapScaleBar() {}

  /** Draws the bar and returns its bounds, or null if no scale can be displayed. */
  static Rectangle paint(
      Graphics2D graphics, Projection projection, Position position, Length unit) {
    int available = projection.getWidth() - 2 * MARGIN;
    int width = Math.min(BAR_WIDTH + 2 * PADDING, available);
    if (width <= 2 * PADDING) {
      return null;
    }

    Graphics2D g = (Graphics2D) graphics.create();
    try {
      g.setFont(g.getFont().deriveFont(Font.PLAIN, 12f));
      FontMetrics metrics = g.getFontMetrics();
      int height = 2 * PADDING + metrics.getHeight() + TICK_HEIGHT;
      if (projection.getHeight() < height + 2 * MARGIN) {
        return null;
      }

      int x = MARGIN + (available - width) * position.chooserPosition().getColumn() / 2;
      int y =
          position.chooserPosition().getRow() == 2
              ? projection.getHeight() - MARGIN - height
              : MARGIN;
      double center = x + width / 2.0;
      int lineY = y + height - PADDING;
      double fullSpan = width - 2.0 * PADDING;
      double maximum =
          distance(projection, center - fullSpan / 2, center + fullSpan / 2, lineY, unit);
      if (!Double.isFinite(maximum) || maximum <= 0) {
        return null;
      }
      double distance = roundedDistance(maximum);
      double span = pixelSpan(projection, center, lineY, unit, distance, fullSpan);
      String number =
          distance < 0.001
              ? BigDecimal.valueOf(distance)
                  .round(new MathContext(2))
                  .stripTrailingZeros()
                  .toString()
              : NumberFormat.getNumberInstance().format(distance);
      String label = number + " " + unit.getAbbr();

      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setColor(new Color(255, 255, 255, 244));
      g.fillRoundRect(x, y, width, height, 12, 12);
      g.setColor(new Color(147, 156, 166));
      g.drawRoundRect(x, y, width, height, 12, 12);
      g.setColor(new Color(35, 44, 54));
      g.clipRect(x + PADDING, y, width - 2 * PADDING + 1, height);
      g.drawString(
          label,
          (float) (center - metrics.stringWidth(label) / 2.0),
          y + PADDING + metrics.getAscent());
      g.setStroke(new BasicStroke(2));
      double left = center - span / 2;
      double right = center + span / 2;
      g.draw(new Line2D.Double(left, lineY, right, lineY));
      g.draw(new Line2D.Double(left, lineY, left, lineY - TICK_HEIGHT));
      g.draw(new Line2D.Double(right, lineY, right, lineY - TICK_HEIGHT));
      return new Rectangle(x, y, width, height);
    } finally {
      g.dispose();
    }
  }

  private static double roundedDistance(double maximum) {
    double order = Math.pow(10, Math.floor(Math.log10(maximum)));
    if (order == 0) {
      return maximum;
    }
    double fraction = maximum / order;
    return order * (fraction >= 5 ? 5 : fraction >= 2 ? 2 : 1);
  }

  private static double pixelSpan(
      Projection projection, double center, int y, Length unit, double target, double maximum) {
    double low = 0;
    double high = maximum;
    while (high - low > 0.25) {
      double mid = (low + high) / 2;
      if (distance(projection, center - mid / 2, center + mid / 2, y, unit) < target) {
        low = mid;
      } else {
        high = mid;
      }
    }
    return (low + high) / 2;
  }

  static double distance(Projection projection, double left, double right, double y, Length unit) {
    LatLonPoint.Double start = projection.inverse(left, y);
    LatLonPoint.Double end = projection.inverse(right, y);
    return unit.fromRadians(
        GreatCircle.sphericalDistance(
            start.getRadLat(), start.getRadLon(), end.getRadLat(), end.getRadLon()));
  }
}
