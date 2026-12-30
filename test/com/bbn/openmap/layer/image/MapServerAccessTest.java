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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import edu.uclouvain.core.nodus.utils.NodusPreferences;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(10)
class MapServerAccessTest {
  @TempDir Path home;

  @Test
  void enablingTheTileLayerRequestsApprovalBeforeItHasAProjection() throws Exception {
    try (TestServer server = new TestServer()) {
      List<URI> prompts = new ArrayList<>();
      MapServerAccess access = new MapServerAccess(origin -> {
        prompts.add(origin);
        return false;
      });
      final NodusMapTileLayer layer = projectTiles(server, access);
      SwingUtilities.invokeAndWait(() -> {
        layer.setVisible(false);
        layer.setVisible(true);
      });
      flushApproval();
      assertEquals(List.of(URI.create(server.url(""))), prompts);
      assertEquals(0, server.requests.get());
      access.close();
    }
  }

  @Test
  void renderingAfterApprovalDoesNotReuseEmptyTilesFromThePendingRequest() throws Exception {
    try (TestServer server = new TestServer()) {
      AtomicReference<String> userAgent = new AtomicReference<>();
      server.http.createContext("/osmfr/", exchange -> {
        userAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
        server.image(exchange);
      });
      MapServerAccess access = new MapServerAccess(origin -> true);
      NodusMapTileLayer layer = projectTiles(server, access);
      layer.setProjection(new Mercator(new LatLonPoint.Double(50, 4), 100000, 256, 256));

      SwingUtilities.invokeAndWait(() -> {
        layer.setVisible(true);
        assertTrue(layer.prepare().isEmpty());
        assertEquals(0, server.requests.get());
      });
      flushApproval();
      assertFalse(layer.prepare().isEmpty());
      assertTrue(server.requests.get() > 0);
      assertTrue(userAgent.get().startsWith("Nodus/"));
      access.close();
    }
  }

  /** Configures loopback tiles with an isolated disk cache and caller-controlled renders. */
  private NodusMapTileLayer projectTiles(TestServer server, MapServerAccess access) {
    NodusMapTileLayer layer = new NodusMapTileLayer() {
      @Override
      public void doPrepare() {}
    };
    layer.useProjectMapServerAccess();
    Properties properties = new Properties();
    properties.setProperty("osm.rootDir", server.url("/osmfr/{z}/{x}/{y}.png"));
    properties.setProperty("osm.tileFactory", ProjectTileFactories.Server.class.getName());
    properties.setProperty("osm.cacheDirName", home.getFileName() + "/osm-cache");
    properties.setProperty("osm.emptyTileHandler",
        "com.bbn.openmap.dataAccess.mapTile.ShpFileEmptyTileHandler");
    layer.setProperties("osm", properties);
    ProjectTileFactories.useServerAccess(layer, access);
    return layer;
  }

  @Test
  void remembersOnlyTheApprovedOriginForTheSameProjectAfterReopening() throws Exception {
    try (TestServer server = new TestServer(); TestServer otherServer = new TestServer()) {
      server.http.createContext("/map", server::image);
      Path project = Files.createFile(home.resolve("Example.nodus")).toRealPath();
      final Properties stale = NodusPreferences.load(home);
      MapServerAccess first = new MapServerAccess(null, home, project,
          origin -> MapServerAccess.Choice.REMEMBER);
      Runnable retry = () -> {};
      assertNull(first.open(server.url("/map"), retry));
      flushApproval();
      first.close();
      NodusPreferences.save(home, stale);

      List<URI> prompts = new ArrayList<>();
      MapServerAccess reopened = new MapServerAccess(null, home, project, origin -> {
        prompts.add(origin);
        return MapServerAccess.Choice.SKIP;
      });
      assertNull(reopened.open(server.url("/map"), retry));
      flushApproval();
      HttpURLConnection connection = reopened.open(server.url("/map"), retry);
      assertNotNull(connection);
      connection.disconnect();
      assertEquals(List.of(), prompts);
      assertNull(reopened.open(otherServer.url("/map"), retry));
      flushApproval();
      assertEquals(List.of(URI.create(otherServer.url(""))), prompts);
      reopened.close();

      Path otherProject = Files.createFile(home.resolve("Other.nodus")).toRealPath();
      MapServerAccess unrelated = new MapServerAccess(null, home, otherProject, origin -> {
        prompts.add(origin);
        return MapServerAccess.Choice.SKIP;
      });
      assertNull(unrelated.open(server.url("/map"), retry));
      flushApproval();
      assertEquals(List.of(URI.create(otherServer.url("")), URI.create(server.url(""))), prompts);
      assertEquals(1, server.requests.get());
      unrelated.close();
    }
  }

  @Test
  void redirectsBetweenPortsRequireSeparateApprovalAndRememberDenials() throws Exception {
    try (TestServer initial = new TestServer(); TestServer target = new TestServer()) {
      initial.http.createContext("/start", exchange -> initial.redirect(exchange, "/next"));
      initial.http.createContext(
          "/next", exchange -> initial.redirect(exchange, target.url("/map")));
      target.http.createContext("/map", target::image);
      List<URI> prompts = new ArrayList<>();
      MapServerAccess access = new MapServerAccess(origin -> {
        prompts.add(origin);
        return origin.getPort() == initial.http.getAddress().getPort();
      });

      assertNull(access.open(initial.url("/start"), () -> {}));
      assertEquals(0, initial.requests.get());
      flushApproval();
      assertNull(access.open(initial.url("/start"), () -> {}));
      flushApproval();
      assertNull(access.open(initial.url("/start"), () -> {}));
      assertEquals(4, initial.requests.get());
      assertEquals(0, target.requests.get());
      assertEquals(List.of(URI.create(initial.url("")), URI.create(target.url(""))), prompts);
      access.close();
      assertNull(access.open(initial.url("/start"), () -> {}));
    }
  }

  @Test
  void installerWmsApprovalDoesNotApproveTilesOrRedirectsToAnotherOrigin() throws Exception {
    try (TestServer initial = new TestServer(); TestServer target = new TestServer()) {
      initial.http.createContext("/wms", initial::image);
      initial.http.createContext("/redirect", e -> initial.redirect(e, target.url("/map")));
      target.http.createContext("/map", target::image);
      List<URI> prompts = new ArrayList<>();
      MapServerAccess access = new MapServerAccess(origin -> {
        prompts.add(origin);
        return false;
      });
      URI installedOrigin = URI.create(initial.url(""));
      Runnable retry = () -> {};
      HttpURLConnection connection = access.open(initial.url("/wms"), retry, installedOrigin);
      assertNotNull(connection);
      connection.disconnect();
      assertTrue(prompts.isEmpty());

      assertNull(access.open(initial.url("/redirect"), retry, installedOrigin));
      flushApproval();
      assertEquals(0, target.requests.get());
      assertFalse(access.allows(initial.url("/tile"), retry));
      flushApproval();
      assertEquals(List.of(URI.create(target.url("")), installedOrigin), prompts);
      access.close();
      assertNull(access.open(initial.url("/wms"), retry, installedOrigin));
    }
  }

  @Test
  void wmsAndTileRequestsShareApprovalAndCanUseAnApprovedInternalRedirect() throws Exception {
    try (TestServer initial = new TestServer(); TestServer target = new TestServer()) {
      initial.http.createContext("/", exchange -> initial.redirect(exchange, target.url("/image")));
      target.http.createContext("/image", target::image);
      List<URI> prompts = new ArrayList<>();
      MapServerAccess access = new MapServerAccess(origin -> {
        prompts.add(origin);
        return true;
      });

      final Mercator projection = new Mercator(new LatLonPoint.Double(50, 4), 100000, 256, 256);
      NodusWMSLayer wms = new NodusWMSLayer() {
        @Override
        public void doPrepare() {}
      };
      wms.setProjectMapServerAccess(access, false);
      Properties settings = new Properties();
      settings.setProperty("wms.wmsserver", initial.url("/wms"));
      settings.setProperty("wms.layers", "roads");
      wms.setProperties("wms", settings);
      wms.setProjection(projection);
      assertEquals(0, initial.requests.get());
      assertEquals(0, wms.prepare().size());
      flushApproval();

      MapTileLayer layer = new MapTileLayer() {
        @Override
        public void doPrepare() {}
      };
      ProjectTileFactories.Server factory = new ProjectTileFactories.Server();
      factory.setRootDir(initial.url("/tiles/{z}/{x}/{y}.png"));
      layer.setTileFactory(factory);
      ProjectTileFactories.useServerAccess(layer, access);
      assertNull(factory.load("tile", 0, 0, 0, projection));
      assertEquals(0, target.requests.get());
      flushApproval();
      assertNotNull(factory.load("tile", 0, 0, 0, projection));
      assertEquals(1, wms.prepare().size());
      assertEquals(List.of(URI.create(initial.url("")), URI.create(target.url(""))), prompts);
      assertEquals(2, target.requests.get());
      access.close();
    }
  }

  @Test
  void overLimitResponsesReportTheLayerAndLeaveOtherMapsUsable() throws Exception {
    try (TestServer server = new TestServer()) {
      server.http.createContext("/capabilities", exchange -> {
        try (exchange) {
          exchange.getResponseHeaders().set("Content-Type", "text/xml");
          exchange.sendResponseHeaders(200, 0);
          byte[] block = new byte[8192];
          for (int sent = 0; sent <= MapResponseLimits.CAPABILITIES_BYTES; sent += block.length) {
            exchange.getResponseBody().write(block);
          }
        }
      });
      server.http.createContext("/wide-map", exchange -> {
        try (exchange) {
          ByteArrayOutputStream bytes = new ByteArrayOutputStream();
          ImageIO.write(new BufferedImage(8193, 1, BufferedImage.TYPE_INT_RGB), "png", bytes);
          exchange.getResponseHeaders().set("Content-Type", "image/png");
          exchange.sendResponseHeaders(200, bytes.size());
          bytes.writeTo(exchange.getResponseBody());
        }
      });
      server.http.createContext("/oversized-tiles", exchange -> {
        try (exchange) {
          byte[] body = new byte[MapResponseLimits.Raster.TILE.maxBytes + 1];
          exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
        }
      });
      server.http.createContext("/good-map", server::image);

      MapServerAccess access = new MapServerAccess(origin -> true);
      assertFalse(access.allows(server.url("/"), () -> {}));
      flushApproval();
      final var projection = new Mercator(new LatLonPoint.Double(50, 4), 100000, 256, 256);
      List<String> messages = new ArrayList<>();
      NodusWMSLayer wms = new NodusWMSLayer() {
        @Override
        public void doPrepare() {}

        @Override
        public void fireRequestMessage(String message) {
          messages.add(message);
        }
      };
      wms.setProjectMapServerAccess(access, false);
      Properties settings = new Properties();
      settings.setProperty("wms.wmsserver", server.url("/capabilities"));
      wms.setProperties("wms", settings);
      wms.setName("Test capabilities");
      assertFalse(wms.getCapabilities());
      flushApproval();

      settings.setProperty("wms.wmsserver", server.url("/wide-map"));
      wms.setProperties("wms", settings);
      wms.setName("Test WMS image");
      wms.setProjection(projection);
      assertTrue(wms.prepare().isEmpty());
      flushApproval();

      MapTileLayer layer = new MapTileLayer() {
        @Override
        public void doPrepare() {}

        @Override
        public void fireRequestMessage(String message) {
          messages.add(message);
        }
      };
      layer.setName("Test tiles");
      ProjectTileFactories.Server factory = new ProjectTileFactories.Server();
      factory.setRootDir(server.url("/oversized-tiles/{z}/{x}/{y}.png"));
      layer.setTileFactory(factory);
      ProjectTileFactories.useServerAccess(layer, access);
      factory.load("first", 0, 0, 1, projection);
      factory.load("second", 0, 1, 1, projection);
      flushApproval();
      assertEquals(3, messages.size(), messages::toString);
      assertTrue(messages.get(0).contains("Test capabilities"));
      assertTrue(messages.get(1).contains("Test WMS image"));
      assertTrue(messages.get(2).contains("Test tiles"));

      settings.setProperty("wms.wmsserver", server.url("/good-map"));
      wms.setProperties("wms", settings);
      assertEquals(1, wms.prepare().size());
      access.close();
    }
  }

  /** Waits for queued approval callbacks and the follow-up Swing tasks they schedule. */
  private static void flushApproval() throws Exception {
    SwingUtilities.invokeAndWait(() -> {});
    SwingUtilities.invokeAndWait(() -> {});
  }

  /** Provides loopback image and redirect responses while counting HTTP requests. */
  private static final class TestServer implements AutoCloseable {
    final HttpServer http;
    final AtomicInteger requests = new AtomicInteger();

    TestServer() throws IOException {
      http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      http.start();
    }

    String url(String path) {
      return "http://127.0.0.1:" + http.getAddress().getPort() + path;
    }

    void redirect(HttpExchange exchange, String location) throws IOException {
      requests.incrementAndGet();
      try (exchange) {
        exchange.getResponseHeaders().set("Location", location);
        exchange.sendResponseHeaders(HttpURLConnection.HTTP_MOVED_TEMP, -1);
      }
    }

    void image(HttpExchange exchange) throws IOException {
      requests.incrementAndGet();
      try (exchange) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        exchange.getResponseHeaders().set("Content-Type", "image/png");
        exchange.sendResponseHeaders(200, bytes.size());
        bytes.writeTo(exchange.getResponseBody());
      }
    }

    @Override
    public void close() {
      http.stop(0);
    }
  }
}
