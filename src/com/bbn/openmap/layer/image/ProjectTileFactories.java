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

import com.bbn.openmap.dataAccess.mapTile.DebugMapTileFactory;
import com.bbn.openmap.dataAccess.mapTile.GoogleMapTileFactory;
import com.bbn.openmap.dataAccess.mapTile.ServerMapTileFactory;
import com.bbn.openmap.dataAccess.mapTile.StandardMapTileFactory;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.util.cacheHandler.CacheObject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

/** Tile factories that treat the root as a data location, without loading configuration or JARs. */
public final class ProjectTileFactories {
  static final String GOOGLE_TILE_SERVER = "https://maps.googleapis.com/maps/api/staticmap?";

  private ProjectTileFactories() {}

  /**
   * Connects a layer's server tile factory to the project policy before the layer is displayed.
   *
   * @param layer configured tile layer
   * @param access map server policy for the current project opening
   */
  public static void useServerAccess(MapTileLayer layer, MapServerAccess access) {
    Runnable retry = layer::doPrepare;
    if (layer.getTileFactory() instanceof Server server) {
      server.requests = new Requests(access, retry);
    } else if (layer.getTileFactory() instanceof Google google) {
      google.requests = new Requests(access, retry);
    }
  }

  private record Requests(MapServerAccess access, Runnable retry) {}

  @FunctionalInterface
  private interface TileGraphic {
    OMGraphic create(BufferedImage image) throws InterruptedException;
  }

  private static Path diskPath(String path) {
    if (path.startsWith("//") || path.startsWith("\\\\")) {
      throw new IllegalArgumentException("Only local tile paths are supported.");
    }
    return Path.of(path);
  }

  private static CacheObject serverTile(Object key, boolean cacheEnabled, String address,
      Requests requests, TileGraphic renderer, Supplier<CacheObject> missing) {
    if (!(key instanceof String filename)) {
      return null;
    }
    try {
      if (!requests.access().allows(address, requests.retry())) {
        return null;
      }
      Path cache = cacheEnabled ? diskPath(filename) : null;
      if (cache != null && Files.isRegularFile(cache)) {
        BufferedImage image = ImageIO.read(cache.toFile());
        if (image != null) {
          return new CacheObject(key, renderer.create(image));
        }
      }

      HttpURLConnection connection = requests.access().open(address, requests.retry());
      if (connection == null) {
        return null;
      }
      try {
        byte[] bytes;
        try (var input = connection.getInputStream()) {
          bytes = input.readAllBytes();
        }
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        if (image != null) {
          if (cache != null) {
            try {
              Files.createDirectories(cache.getParent());
              Files.write(cache, bytes);
            } catch (IOException e) {
              // An unwritable cache must not prevent the image from being displayed.
            }
          }
          return new CacheObject(key, renderer.create(image));
        }
      } finally {
        connection.disconnect();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } catch (IOException | IllegalArgumentException e) {
      // Use the configured empty tile when the server or image is unavailable.
    }
    return missing.get();
  }

  /** Loads standard map tiles using only the supplied layer configuration. */
  public static final class Standard extends StandardMapTileFactory {
    /** Creates a standard tile factory for a project layer. */
    public Standard() {}

    @Override
    public CacheObject load(Object key, int x, int y, int zoom, Projection projection) {
      if (key instanceof String filename) {
        try {
          BufferedImage image = ImageIO.read(diskPath(filename).toFile());
          if (image != null) {
            return new CacheObject(
                key, createOMGraphicFromBufferedImage(image, x, y, zoom, projection));
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        } catch (IOException | IllegalArgumentException e) {
          // A missing or unreadable local tile leaves this position empty.
        }
      }
      return null;
    }

    @Override
    public void setRootDir(String directory) {
      rootDir = directory;
      rootDirProperty = directory;
      setTilePathBuilder(null);
    }
  }

  /** Loads and caches server tiles using only the supplied layer configuration. */
  public static final class Server extends ServerMapTileFactory {
    private Requests requests;

    /** Creates a server tile factory for a project layer. */
    public Server() {}

    @Override
    public CacheObject load(Object key, int x, int y, int zoom, Projection projection) {
      if (requests == null) {
        return super.load(key, x, y, zoom, projection);
      }
      return serverTile(key, localCacheDir != null, buildFilePath(x, y, zoom, getFileExt()),
          requests, image -> createOMGraphicFromBufferedImage(image, x, y, zoom, projection),
          () -> getEmptyTile(key, x, y, zoom, projection));
    }

    @Override
    public void setRootDir(String directory) {
      rootDir = directory;
      rootDirProperty = directory;
      setTilePathBuilder(null);
    }
  }

  /** Loads Google tiles using only the supplied layer configuration. */
  public static final class Google extends GoogleMapTileFactory {
    private Requests requests;

    /** Creates a Google tile factory for a project layer. */
    public Google() {
      setRootDir(GOOGLE_TILE_SERVER);
    }

    @Override
    public CacheObject load(Object key, int x, int y, int zoom, Projection projection) {
      if (requests == null) {
        return super.load(key, x, y, zoom, projection);
      }
      return serverTile(key, localCacheDir != null, buildFilePath(x, y, zoom, getFileExt()),
          requests, image -> createOMGraphicFromBufferedImage(image, x, y, zoom, projection),
          () -> getEmptyTile(key, x, y, zoom, projection));
    }

    @Override
    public void setRootDir(String directory) {
      rootDir = directory;
      rootDirProperty = directory;
      setTilePathBuilder(null);
    }
  }

  /** Generates diagnostic tiles using only the supplied layer configuration. */
  public static final class Debug extends DebugMapTileFactory {
    /** Creates a diagnostic tile factory for a project layer. */
    public Debug() {}

    @Override
    public void setRootDir(String directory) {
      rootDir = directory;
      rootDirProperty = directory;
      setTilePathBuilder(null);
    }
  }
}
