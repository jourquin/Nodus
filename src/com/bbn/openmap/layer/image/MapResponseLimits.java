/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 *
 * <p>Center for Operations Research and Econometrics (CORE)
 *
 * <p>http://www.uclouvain.be
 *
 * <p>This file is part of Nodus.
 *
 * <p>Nodus is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * <p>This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * <p>You should have received a copy of the GNU General Public License along with this program. If
 * not, see http://www.gnu.org/licenses/.
 */

package com.bbn.openmap.layer.image;

import com.bbn.openmap.Environment;
import com.bbn.openmap.Layer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.text.MessageFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.swing.SwingUtilities;

/**
 * Bounds response bytes and decoded raster dimensions for remote background layers.
 *
 * <p>The per-response limits are 4 MiB for a tile, 32 MiB for a WMS image, and 8 MiB for WMS
 * capabilities. The stream check applies even when the server omits Content-Length.
 * Tile images may be at most 2,048 pixels per side. WMS images may be at most 8,192 pixels per side
 * and 16,777,216 pixels overall. The image reader checks dimensions before decoding the raster.
 */
final class MapResponseLimits {
  /** Bytes per mebibyte. */
  private static final int MIB = 1024 * 1024;
  /** Maximum encoded size of a WMS capabilities document. */
  static final int CAPABILITIES_BYTES = 8 * MIB;

  /** Keeps each raster's transfer limit and decoded size limits together. */
  enum Raster {
    /** Bounds remote tile downloads and cached copies. */
    TILE(4 * MIB, 2048, 4_194_304L),
    /** Bounds WMS map responses, including large map views. */
    WMS(32 * MIB, 8192, 16_777_216L);

    /** Maximum number of encoded bytes accepted for this raster. */
    final int maxBytes;
    /** Maximum width or height, in pixels. */
    private final int maxSide;
    /** Maximum total pixel count, independent of the side limits. */
    private final long maxPixels;

    /** Defines the encoded byte limit and the two decoded dimension limits. */
    Raster(int maxBytes, int maxSide, long maxPixels) {
      this.maxBytes = maxBytes;
      this.maxSide = maxSide;
      this.maxPixels = maxPixels;
    }

    /** Reads bounded encoded bytes for callers that may cache the response. */
    byte[] read(HttpURLConnection connection) throws IOException {
      return MapResponseLimits.read(connection, maxBytes);
    }

    /** Reads and decodes a bounded HTTP image response. */
    BufferedImage readImage(HttpURLConnection connection) throws IOException {
      return decode(read(connection));
    }

    /** Reads and decodes cached image bytes from a caller-owned stream. */
    BufferedImage readImage(InputStream input) throws IOException {
      return decode(MapResponseLimits.read(input, maxBytes));
    }

    /** Validates the image dimensions and decodes one image. */
    BufferedImage decode(byte[] bytes) throws IOException {
      return decodeImage(bytes, maxSide, maxPixels);
    }
  }

  /** Identifies which limit was exceeded for the layer error message. */
  private enum Limit {
    RESPONSE_BYTES, IMAGE_DIMENSIONS
  }

  /** Keeps this utility class non-instantiable. */
  private MapResponseLimits() {}

  /** Reads the whole document within budget before the capabilities parser can build its tree. */
  static byte[] readCapabilities(HttpURLConnection connection) throws IOException {
    return read(connection, CAPABILITIES_BYTES);
  }

  /** Checks the declared body size and closes the stream after the bounded read. */
  private static byte[] read(HttpURLConnection connection, int maxBytes) throws IOException {
    if (connection.getContentLengthLong() > maxBytes) {
      throw new LimitExceeded(Limit.RESPONSE_BYTES);
    }
    try (InputStream input = connection.getInputStream()) {
      return read(input, maxBytes);
    }
  }

  /** Checks the actual byte count while leaving stream ownership with the caller. */
  private static byte[] read(InputStream input, int maxBytes) throws IOException {
    // Read one extra byte to distinguish an exact-limit body from a truncated oversized body.
    byte[] bytes = input.readNBytes(maxBytes + 1);
    if (bytes.length > maxBytes) {
      throw new LimitExceeded(Limit.RESPONSE_BYTES);
    }
    return bytes;
  }

  /**
   * Checks dimensions with the selected image reader before decoding the first frame.
   *
   * @param bytes encoded image bytes
   * @param maxSide maximum width or height
   * @param maxPixels maximum combined pixel count
   * @return the decoded image, or null if no image reader recognizes the format
   * @throws IOException if a dimension limit is exceeded or the image cannot be read
   */
  private static BufferedImage decodeImage(byte[] bytes, int maxSide, long maxPixels)
      throws IOException {
    try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
      var readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) {
        return null;
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput(input, true, true);
        // Check the header before ImageReader.read allocates pixel storage.
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        if (width <= 0 || height <= 0 || width > maxSide || height > maxSide
            || (long) width * height > maxPixels) {
          throw new LimitExceeded(Limit.IMAGE_DIMENSIONS);
        }
        return reader.read(0);
      } finally {
        reader.dispose();
      }
    }
  }

  /**
   * Schedules a single layer error on the Swing event thread.
   *
   * @param layer layer whose response was rejected
   * @param reported shared flag that suppresses repeat alerts for the same layer and request type
   * @param failure limit failure used to select the localized message
   */
  static void report(Layer layer, AtomicBoolean reported, LimitExceeded failure) {
    if (reported.compareAndSet(false, true)) {
      var i18n = Environment.getI18n();
      String format = failure.limit == Limit.IMAGE_DIMENSIONS
          ? i18n.get(MapResponseLimits.class, "Image_too_large",
              "Layer {0} could not be displayed because the map image exceeds the dimension limit.")
          : i18n.get(MapResponseLimits.class, "Response_too_large",
              "Layer {0} could not be loaded because the server response exceeds the size limit.");
      String message = MessageFormat.format(format, layer.getName());
      SwingUtilities.invokeLater(() -> layer.fireRequestMessage(message));
    }
  }

  /** Signals a response rejected by a transfer or image dimension limit. */
  static final class LimitExceeded extends IOException {
    /** Serialization version for the exception. */
    private static final long serialVersionUID = 1L;
    /** Limit that caused the response to be rejected. */
    private final Limit limit;

    /** Records the limit that was exceeded. */
    private LimitExceeded(Limit limit) {
      this.limit = limit;
    }
  }
}
