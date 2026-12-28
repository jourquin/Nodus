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
import com.bbn.openmap.layer.image.MapResponseLimits.Raster;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.util.cacheHandler.CacheObject;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

/**
 * Tile factories that treat the root as a data location, without loading configuration or JARs.
 *
 * <p>Project server tiles require approval before cache lookup and network access. Cached and
 * downloaded responses share the same size and dimension limits. An unusable disk entry can be
 * replaced by a valid download, and only successfully decoded responses are written to disk.
 * Pending or denied approval leaves the tile position empty. An approval retry can then fill it.
 */
public final class ProjectTileFactories {
  static final String GOOGLE_TILE_SERVER = "https://maps.googleapis.com/maps/api/staticmap?";

  /** Keeps the factory namespace non-instantiable. */
  private ProjectTileFactories() {}

  /**
   * Connects a layer's server tile factory to the project policy before the layer is displayed.
   *
   * @param layer configured tile layer
   * @param access map server policy for the current project opening
   */
  public static void useServerAccess(MapTileLayer layer, MapServerAccess access) {
    Requests requests = new Requests(access, layer::doPrepare, layer, new AtomicBoolean());
    if (layer.getTileFactory() instanceof Server server) {
      server.requests = requests;
    } else if (layer.getTileFactory() instanceof Google google) {
      google.requests = requests;
    }
  }

  /** Queues approval for a visible project server layer before the first tile render. */
  static void requestServerApproval(NodusMapTileLayer layer) {
    if (layer.getTileFactory() instanceof Server server && server.requests != null) {
      server.requests.requestApproval(server);
    } else if (layer.getTileFactory() instanceof Google google && google.requests != null) {
      google.requests.requestApproval(google);
    }
  }

  /**
   * Carries the approval session, render retry, and limit alert for one tile layer.
   *
   * @param access shared project server approval session
   * @param retry callback that prepares the layer after approval
   * @param layer layer used to identify an oversized response
   * @param limitReported flag shared by downloads for this layer
   */
  private record Requests(MapServerAccess access, Runnable retry, MapTileLayer layer,
      AtomicBoolean limitReported) {
    /** Uses an expanded tile URL to ask about its origin without downloading a tile. */
    void requestApproval(StandardMapTileFactory factory) {
      if (factory.getRootDir() != null) {
        try {
          // Expand the tile template to pass a valid URL to the same origin check as downloads.
          access.allows(factory.buildFilePath(0, 0, 1, factory.getFileExt()), retry);
        } catch (IOException e) {
          // Invalid URLs cannot be approved. The tile loader handles missing or invalid sources.
        }
      }
    }
  }

  /** Converts an accepted tile image into an OpenMap graphic for the current projection. */
  @FunctionalInterface
  private interface TileGraphic {
    /** Creates the projected graphic and allows the layer worker to report interruption. */
    OMGraphic create(BufferedImage image) throws InterruptedException;
  }

  /** Resolves a tile path while rejecting network-share prefixes. */
  private static Path diskPath(String path) {
    if (path.startsWith("//") || path.startsWith("\\\\")) {
      throw new IllegalArgumentException("Only local tile paths are supported.");
    }
    return Path.of(path);
  }

  /**
   * Loads an approved tile from disk or over HTTP, using the configured fallback on failure.
   *
   * @param key tile cache key
   * @param cacheFilename optional disk cache destination
   * @param address expanded HTTP tile address
   * @param requests approval and alert state for the layer
   * @param renderer converts a decoded tile into a graphic
   * @param missing configured fallback for an unavailable image
   * @return a tile or fallback, or null while approval is absent or the render is interrupted
   */
  private static CacheObject serverTile(Object key, String cacheFilename, String address,
      Requests requests, TileGraphic renderer, Supplier<CacheObject> missing) {
    if (!(key instanceof String)) {
      return null;
    }
    try {
      if (!requests.access().allows(address, requests.retry())) {
        return null;
      }
      Path cache = cacheFilename == null ? null : diskPath(cacheFilename);
      BufferedImage cachedImage = readCachedTile(cache);
      if (cachedImage != null) {
        return new CacheObject(key, renderer.create(cachedImage));
      }

      HttpURLConnection connection = requests.access().open(address, requests.retry());
      if (connection == null) {
        return null;
      }
      try {
        byte[] bytes = Raster.TILE.read(connection);
        BufferedImage image = Raster.TILE.decode(bytes);
        if (image != null) {
          cacheTile(cache, bytes);
          return new CacheObject(key, renderer.create(image));
        }
      } finally {
        connection.disconnect();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } catch (MapResponseLimits.LimitExceeded e) {
      MapResponseLimits.report(requests.layer(), requests.limitReported(), e);
    } catch (IOException | IllegalArgumentException e) {
      // Use the configured empty tile when the server or image is unavailable.
    }
    return missing.get();
  }

  /** Reads cached server data under the same limits as new downloads. */
  private static BufferedImage readCachedTile(Path cache) {
    if (cache != null && Files.isRegularFile(cache)) {
      try (var input = Files.newInputStream(cache)) {
        return Raster.TILE.readImage(input);
      } catch (IOException e) {
        // A fresh download can replace an unusable entry.
      }
    }
    return null;
  }

  /** Persists the encoded bytes after the caller has validated and decoded the image. */
  private static void cacheTile(Path cache, byte[] bytes) {
    if (cache != null) {
      try {
        Files.createDirectories(cache.getParent());
        Files.write(cache, bytes);
      } catch (IOException e) {
        // The image can still be displayed if the cache cannot be written.
      }
    }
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
    /** Project approval and alert state attached before the layer is shown. */
    private Requests requests;

    /** Creates a server tile factory for a project layer. */
    public Server() {}

    @Override
    public CacheObject load(Object key, int x, int y, int zoom, Projection projection) {
      if (requests == null) {
        return super.load(key, x, y, zoom, projection);
      }
      String cache = localCacheDir == null ? null : buildLocalFilePath(x, y, zoom, getFileExt());
      return serverTile(key, cache, buildFilePath(x, y, zoom, getFileExt()),
          requests, image -> createOMGraphicFromBufferedImage(image, x, y, zoom, projection),
          () -> super.getEmptyTile(key, x, y, zoom, projection));
    }

    @Override
    public CacheObject getEmptyTile(Object key, int x, int y, int zoom, Projection projection) {
      // The OpenMap render loop retries with an empty tile after a null load. Cache placeholders
      // only for actual fetch failures, as handled by load(), so approval can retry a blocked tile.
      return requests == null ? super.getEmptyTile(key, x, y, zoom, projection) : null;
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
    /** Project approval and alert state attached before the layer is shown. */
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
      String cache = localCacheDir == null ? null : buildLocalFilePath(x, y, zoom, getFileExt());
      return serverTile(key, cache, buildFilePath(x, y, zoom, getFileExt()),
          requests, image -> createOMGraphicFromBufferedImage(image, x, y, zoom, projection),
          () -> super.getEmptyTile(key, x, y, zoom, projection));
    }

    @Override
    public CacheObject getEmptyTile(Object key, int x, int y, int zoom, Projection projection) {
      return requests == null ? super.getEmptyTile(key, x, y, zoom, projection) : null;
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
