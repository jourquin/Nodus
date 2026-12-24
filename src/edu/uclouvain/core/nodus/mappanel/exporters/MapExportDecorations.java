/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;

/** Extracts the individually positioned cards from the transparent Nodus decoration image. */
final class MapExportDecorations {
  record Card(Rectangle bounds, byte[] png) {
    String dataUri() {
      return "base64:" + Base64.getEncoder().encodeToString(png);
    }
  }

  private MapExportDecorations() {}

  static List<Card> cards(BufferedImage image) throws IOException {
    List<Rectangle> bounds = new ArrayList<>();
    split(image, new Rectangle(image.getWidth(), image.getHeight()), bounds);
    List<Card> cards = new ArrayList<>();
    for (Rectangle card : bounds) {
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      ImageIO.write(image.getSubimage(card.x, card.y, card.width, card.height), "png", output);
      cards.add(new Card(card, output.toByteArray()));
    }
    return cards;
  }

  /**
   * The decorations are drawn on a transparent surface with margins between the cards. Divide
   * the image along transparent rows and columns, preserving the original pixels and positions.
   * If decorations touch, keep them together as a single picture.
   */
  private static void split(BufferedImage image, Rectangle area, List<Rectangle> cards) {
    Rectangle bounds = visibleBounds(image, area);
    if (bounds.isEmpty()) {
      return;
    }
    for (int y = bounds.y + 1; y < bounds.y + bounds.height - 1; y++) {
      if (transparentRow(image, bounds, y)) {
        split(image, new Rectangle(bounds.x, bounds.y, bounds.width, y - bounds.y), cards);
        split(image, new Rectangle(bounds.x, y + 1, bounds.width,
            bounds.y + bounds.height - y - 1), cards);
        return;
      }
    }
    for (int x = bounds.x + 1; x < bounds.x + bounds.width - 1; x++) {
      if (transparentColumn(image, bounds, x)) {
        split(image, new Rectangle(bounds.x, bounds.y, x - bounds.x, bounds.height), cards);
        split(image, new Rectangle(x + 1, bounds.y,
            bounds.x + bounds.width - x - 1, bounds.height), cards);
        return;
      }
    }
    cards.add(bounds);
  }

  private static Rectangle visibleBounds(BufferedImage image, Rectangle area) {
    int left = area.x + area.width;
    int right = area.x;
    int top = area.y + area.height;
    int bottom = area.y;
    for (int y = area.y; y < area.y + area.height; y++) {
      for (int x = area.x; x < area.x + area.width; x++) {
        if (visible(image, x, y)) {
          left = Math.min(left, x);
          right = Math.max(right, x + 1);
          top = Math.min(top, y);
          bottom = Math.max(bottom, y + 1);
        }
      }
    }
    return new Rectangle(left, top, right - left, bottom - top);
  }

  private static boolean transparentRow(BufferedImage image, Rectangle area, int y) {
    for (int x = area.x; x < area.x + area.width; x++) {
      if (visible(image, x, y)) {
        return false;
      }
    }
    return true;
  }

  private static boolean transparentColumn(BufferedImage image, Rectangle area, int x) {
    for (int y = area.y; y < area.y + area.height; y++) {
      if (visible(image, x, y)) {
        return false;
      }
    }
    return true;
  }

  private static boolean visible(BufferedImage image, int x, int y) {
    return (image.getRGB(x, y) >>> 24) != 0;
  }
}
