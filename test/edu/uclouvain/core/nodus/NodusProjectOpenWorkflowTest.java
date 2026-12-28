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

package edu.uclouvain.core.nodus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.LayerHandler;
import com.bbn.openmap.MapBean;
import com.bbn.openmap.gui.NodusLayersPanel;
import com.bbn.openmap.gui.ToolPanel;
import com.bbn.openmap.layer.image.NodusMapTileLayer;
import com.bbn.openmap.layer.image.NodusWMSLayer;
import com.bbn.openmap.layer.image.ProjectTileFactories;
import com.bbn.openmap.layer.legend.LegendLayer;
import com.bbn.openmap.layer.shape.FastEsriLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.layer.shape.PoliticalBoundariesLayer;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.ProjectionStack;
import com.bbn.openmap.proj.coords.LatLonPoint;
import com.bbn.openmap.tools.drawing.NodusOMDrawingTool;
import com.bbn.openmap.tools.drawing.NodusOMDrawingToolLauncher;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.database.JdbcPasswordStore;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords;
import edu.uclouvain.core.nodus.database.dbf.DBFField;
import edu.uclouvain.core.nodus.extensions.ModalSplitMethodsLoader;
import edu.uclouvain.core.nodus.extensions.ScriptRunner;
import edu.uclouvain.core.nodus.mappanel.MapMenus;
import edu.uclouvain.core.nodus.mappanel.MapPluginManager;
import edu.uclouvain.core.nodus.project.ProjectFilesTools;
import edu.uclouvain.core.nodus.project.ProjectLayerIds;
import edu.uclouvain.core.nodus.project.ProjectLocker;
import edu.uclouvain.core.nodus.services.ServiceHandler;
import edu.uclouvain.core.nodus.testing.PluginTestJars;
import edu.uclouvain.core.nodus.testing.ProjectFilesFixture;
import edu.uclouvain.core.nodus.utils.NodusPreferences;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.stream.Stream;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/** Exercises persisted project opening; only window/menu presentation is substituted. */
@ResourceLock("ProjectLocker")
@ResourceLock("JDBCUtils")
@ResourceLock("ModalSplitMethodsLoader")
@Isolated("Project opening restores all mutable NodusC settings")
@Timeout(40)
public class NodusProjectOpenWorkflowTest {
  @TempDir Path directory;

  @Test
  void embeddedDatabaseNamesOverrideSavedAndGlobalPreferences() throws Exception {
    checkNamedEmbeddedDatabase(false, " h2 ");
    checkNamedEmbeddedDatabase(true, " HsQlDb ");
  }

  private void checkNamedEmbeddedDatabase(boolean hsql, String name) throws Exception {
    try (Fixture fixture = new Fixture(hsql)) {
      Path file = directory.resolve("project.nodus");
      Properties properties = new Properties();
      try (InputStream input = Files.newInputStream(file)) {
        properties.load(input);
      }
      final String expectedDriver = properties.getProperty(NodusC.PROP_JDBC_DRIVER);
      properties.remove(NodusC.PROP_JDBC_DRIVER);
      properties.setProperty(NodusC.PROP_EMBEDDED_DB, name);
      store(file, properties);

      String otherEngine = Integer.toString(hsql ? JDBCUtils.DB_H2 : JDBCUtils.DB_HSQLDB);
      fixture.panel.getNodusProperties().setProperty(NodusC.PROP_EMBEDDED_DB, otherEngine);
      Properties local = new Properties();
      local.setProperty(NodusC.PROP_EMBEDDED_DB, otherEngine);
      store(directory.resolve("project.nodus.local"), local);

      fixture.open();
      assertEquals(expectedDriver, fixture.project.getLocalProperty(NodusC.PROP_JDBC_DRIVER));
      assertEquals(
          hsql ? JDBCUtils.DB_HSQLDB : JDBCUtils.DB_H2,
          fixture.project.getLocalProperty(NodusC.PROP_EMBEDDED_DB, -1));
    }
  }

  @TestFactory
  Stream<DynamicTest> jdbcPasswordMigrationAndSessionFallbackOpenRealDatabases() {
    return Stream.of(false, true).map(hsql -> DynamicTest.dynamicTest(
        hsql ? "HSQLDB" : "H2", () -> checkJdbcPasswordMigration(hsql)));
  }

  private void checkJdbcPasswordMigration(boolean hsql) throws Exception {
    try (Fixture fixture = new Fixture(hsql)) {
      Path file = directory.resolve("project.nodus");
      Path sidecar = directory.resolve("project.nodus.local");
      final String password = "test-password-é";
      Files.writeString(file, "\n# Keep this comment\njdbc.password=test-password-\\u00e9\n",
          StandardOpenOption.APPEND);
      Files.writeString(sidecar, "jdbc.password=old-local-copy\n", StandardOpenOption.APPEND);

      Map<String, String> saved = new HashMap<>();
      List<ProjectJdbcPasswords.PromptReason> prompts = new ArrayList<>();
      boolean[] unavailable = {false};
      fixture.project.testPasswordStore = new JdbcPasswordStore() {
        @Override
        public String find(String key) throws IOException {
          if (unavailable[0]) {
            throw new IOException("Unavailable store");
          }
          return saved.get(key);
        }

        @Override
        public void save(String key, String value) {
          assertFalse(unavailable[0]);
          saved.put(key, value);
        }
      };
      fixture.project.testPasswordDialogs = new ProjectJdbcPasswords.Dialogs() {
        @Override
        public ProjectJdbcPasswords.Entry password(ProjectJdbcPasswords.PromptReason reason) {
          prompts.add(reason);
          return new ProjectJdbcPasswords.Entry(password, false);
        }

        @Override
        public ProjectJdbcPasswords.MigrationChoice migrate() {
          return ProjectJdbcPasswords.MigrationChoice.MIGRATE;
        }

        @Override
        public void warn(ProjectJdbcPasswords.Warning warning) {
          throw new AssertionError(warning);
        }
      };

      fixture.open();
      assertEquals(List.of(password), List.copyOf(saved.values()));
      assertEquals(password, fixture.project.getLocalProperty(NodusC.PROP_JDBC_PASSWORD));
      String migrated = Files.readString(file);
      assertTrue(migrated.contains("# Keep this comment"));
      assertTrue(migrated.contains("jdbc.password.store=system"));
      assertFalse(migrated.contains("jdbc.password="));
      assertFalse(Files.readString(sidecar).contains("jdbc.password="));
      fixture.closeProject();

      fixture.open();
      assertTrue(prompts.isEmpty());
      fixture.closeProject();

      unavailable[0] = true;
      fixture.open();
      assertEquals(List.of(ProjectJdbcPasswords.PromptReason.UNAVAILABLE), prompts);
      fixture.closeProject();
      assertFalse(Files.readString(sidecar).contains("jdbc.password="));
      assertEquals(migrated, Files.readString(file));
    }
  }

  @Test
  void rejectedJdbcOptionsReleaseTheProjectLockBeforeConnecting() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      Path file = directory.resolve("project.nodus");
      Properties settings = new Properties();
      try (InputStream input = Files.newInputStream(file)) {
        settings.load(input);
      }
      final String originalUrl = settings.getProperty(NodusC.PROP_JDBC_URL);
      settings.setProperty(NodusC.PROP_JDBC_URL,
          "jdbc:h2:" + directory.resolve("rejected") + ";INIT=unused");
      store(file, settings);
      fixture.startOpen();
      assertTrue(fixture.panel.finished.await(10, TimeUnit.SECONDS));
      assertFalse(fixture.project.isOpen());
      assertEquals(1, fixture.project.errors.size());
      assertEquals("Unsupported JDBC URL option INIT.", fixture.project.errors.get(0).getMessage());
      assertFalse(Files.exists(directory.resolve("rejected.mv.db")));
      assertLockReleased();

      settings.setProperty(NodusC.PROP_JDBC_URL, originalUrl);
      store(file, settings);
      fixture.project.errors.clear();
      fixture.open();
    }
  }

  @Test
  void reconnectUsesTheSettingsValidatedAtOpen() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      fixture.open();
      Connection first = fixture.project.getMainJDBCConnection();
      final String expectedUrl = first.getMetaData().getURL();
      fixture.project.setLocalProperty(NodusC.PROP_JDBC_URL, "jdbc:h2:mem:other");
      try (Connection secondary = fixture.project.openSecondaryJdbcConnection()) {
        assertNotSame(first, secondary);
        assertEquals(expectedUrl, secondary.getMetaData().getURL());
        assertTrue(secondary.getAutoCommit());
        assertFalse(first.getAutoCommit());
      }
      first.close();
      Connection reopened = fixture.project.getMainJDBCConnection();
      assertSame(reopened, JDBCUtils.getConnection());
      assertNotSame(first, reopened);
      assertEquals(expectedUrl, reopened.getMetaData().getURL());
      assertFalse(reopened.getAutoCommit());
    }
  }

  @Test
  void openingProjectWithHiddenRemoteLayersDoesNotProbeTheirServer() throws Exception {
    try (Fixture fixture = new Fixture(false); ServerSocket server = new ServerSocket()) {
      server.bind(new InetSocketAddress("127.0.0.1", 0));
      String endpoint = "http://127.0.0.1:" + server.getLocalPort();
      Files.writeString(directory.resolve("project.nodus"), "\nopenmap.layers=servers\n",
          StandardOpenOption.APPEND);
      Files.writeString(directory.resolve("servers.openmap"), """
          openmap.layers=wms tiles
          wms.class=com.bbn.openmap.layer.image.NodusWMSLayer
          wms.wmsserver=%s/wms
          tiles.class=com.bbn.openmap.layer.image.NodusMapTileLayer
          tiles.rootDir=%s/tiles/{z}/{x}/{y}.png\s
          """.formatted(endpoint, endpoint));

      fixture.open();
      assertTrue(fixture.project.getNodeLayers()[0].isReady());
      assertTrue(fixture.project.getLinkLayers()[0].isReady());
      NodusMapTileLayer tiles = Stream.of(fixture.panel.layers.getLayers())
          .filter(NodusMapTileLayer.class::isInstance).map(NodusMapTileLayer.class::cast)
          .findFirst().orElseThrow();
      ProjectTileFactories.Server factory =
          assertInstanceOf(ProjectTileFactories.Server.class, tiles.getTileFactory());
      assertEquals(endpoint + "/tiles/{z}/{x}/{y}.png", factory.getRootDir());
      server.setSoTimeout(200);
      assertThrows(SocketTimeoutException.class, () -> {
        try (var connection = server.accept()) {
          assertNotNull(connection);
        }
      });
    }
  }

  @Test
  void openWithoutProjectCodeStillLoadsSupportedMapLayersAndSavesTheirView() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      Files.writeString(directory.resolve("project.nodus"), "\nopenmap.layers=background\n",
          StandardOpenOption.APPEND);
      Files.writeString(directory.resolve("project.groovy"), "return\n");
      fixture.project.trustChoice = NodusProject.ProjectTrustChoice.SKIP;
      Properties companion = new Properties();
      try (InputStream input = Files.newInputStream(Path.of("demo/demo.openmap"))) {
        companion.load(input);
      }
      for (String extension : List.of(".shp", ".shx", ".dbf")) {
        String file = "bel_nuts2" + extension;
        Files.copy(Path.of("demo", file), directory.resolve(file));
      }
      // Exercise the demo's layer types and tile components without contacting public servers.
      Path tileDirectory = Files.createDirectory(directory.resolve("tiles"));
      Files.writeString(tileDirectory.resolve("tiles.omp"), "fileExt=.jpg\n");
      companion.setProperty("OsmTiles.rootDir", "./tiles");
      companion.remove("WMS.wmsserver");
      companion.setProperty(NodusC.PROP_OPENMAP_LAYERS,
          companion.getProperty(NodusC.PROP_OPENMAP_LAYERS) + " Unavailable");
      companion.setProperty("Unavailable.class", "example.UnavailableLayer");
      companion.setProperty("OsmTiles.tileImagePreparer", "example.UnavailablePreparer");
      companion.setProperty("precedence", "map value");
      store(directory.resolve("background.openmap"), companion);

      fixture.open();
      assertEquals(1, fixture.project.trustPrompts);
      assertEquals("project value", fixture.project.getLocalProperty("precedence"));
      assertNull(fixture.project.getLocalProperty("Belgium.shp"));
      assertEquals("background", fixture.project.getLocalProperty(NodusC.PROP_OPENMAP_LAYERS));
      assertTrue(Stream.of(fixture.panel.layers.getLayers())
          .anyMatch(layer -> layer.getClass() == FastEsriLayer.class && layer.isVisible()));
      NodusMapTileLayer tiles = Stream.of(fixture.panel.layers.getLayers())
          .filter(NodusMapTileLayer.class::isInstance).map(NodusMapTileLayer.class::cast)
          .findFirst().orElseThrow();
      ProjectTileFactories.Standard tileFactory =
          assertInstanceOf(ProjectTileFactories.Standard.class, tiles.getTileFactory());
      assertEquals(tileDirectory.toString(), tileFactory.getRootDir());
      assertEquals(".png", tileFactory.getFileExt());
      NodusWMSLayer wms = Stream.of(fixture.panel.layers.getLayers())
          .filter(NodusWMSLayer.class::isInstance).map(NodusWMSLayer.class::cast)
          .findFirst().orElseThrow();
      SwingUtilities.invokeAndWait(() -> {
        wms.setVisible(true);
        wms.getProperties().setProperty("WMS.layers", "sample");
      });
      fixture.closeProject();
      fixture.open();
      NodusWMSLayer reopened = Stream.of(fixture.panel.layers.getLayers())
          .filter(NodusWMSLayer.class::isInstance).map(NodusWMSLayer.class::cast)
          .findFirst().orElseThrow();
      assertTrue(reopened.isVisible());
      assertEquals("sample", reopened.getProperties().getProperty("WMS.layers"));
      assertNull(fixture.project.getLocalProperty("WMS.layers"));
    }
  }

  @Test
  void labelDeclutteringIsSavedAndRestoredWithTheProject() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      fixture.open();
      assertFalse(fixture.project.getLocationLayer().getUseDeclutterMatrix());
      SwingUtilities.invokeAndWait(
          () -> fixture.project.getLocationLayer().setUseDeclutterMatrix(true));
      fixture.closeProject();

      Properties saved = new Properties();
      try (InputStream input = Files.newInputStream(directory.resolve("project.nodus.local"))) {
        saved.load(input);
      }
      assertEquals("true", saved.getProperty(NodusC.PROP_LABELS_DECLUTTER));

      fixture.open();
      assertTrue(fixture.project.getLocationLayer().getUseDeclutterMatrix());
      SwingUtilities.invokeAndWait(
          () -> fixture.project.getLocationLayer().setUseDeclutterMatrix(false));
      fixture.closeProject();

      fixture.open();
      assertFalse(fixture.project.getLocationLayer().getUseDeclutterMatrix());
    }
  }

  @Test
  void legendLayerBelongsToTheProjectAndRestoresItsSettingsOnReopen() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      fixture.open();
      LegendLayer first = fixture.project.getLegendLayer();
      assertSame(first, fixture.panel.layers.getLayers()[0]);
      assertFalse(first.isRemovable());

      Properties settings = new Properties();
      settings.setProperty("legend.visible", "false");
      settings.setProperty("legend.show", "false");
      settings.setProperty("legend.position", "CENTER_TOP");
      settings.setProperty("legend.title.visible", "false");
      settings.setProperty("legend.title.position", "UPPER_LEFT");
      settings.setProperty("legend.map.title", "Freight network");
      settings.setProperty("legend.results.visible", "false");
      settings.setProperty("legend.results.position", "BOTTOM_RIGHT");
      settings.setProperty("legend.scale.visible", "true");
      settings.setProperty("legend.scale.position", "BOTTOM_LEFT");
      settings.setProperty("legend.scale.unit", "nm");
      settings.setProperty("legend.compass.visible", "true");
      settings.setProperty("legend.compass.position", "CENTER_BOTTOM");
      SwingUtilities.invokeAndWait(() -> first.restoreSettings(settings));
      fixture.closeProject();
      assertNull(fixture.project.getLegendLayer());
      assertDefaultMap(fixture.panel);

      fixture.open();
      LegendLayer reopened = fixture.project.getLegendLayer();
      assertNotSame(first, reopened);
      assertSame(reopened, fixture.panel.layers.getLayers()[0]);
      assertFalse(reopened.isRemovable());
      Properties restored = new Properties();
      reopened.saveSettings(restored);
      assertEquals(settings, restored);
    }
  }

  @Test
  void legacyOpenMapScaleAndCompassSettingsMoveToTheLegendLayer() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      Files.writeString(
          directory.resolve("project.nodus"),
          "\nopenmap.layers=decorations\n",
          StandardOpenOption.APPEND);
      Files.writeString(
          directory.resolve("decorations.openmap"),
          """
          openmap.layers=hiddenScale oldScale
          openmap.startUpLayers=oldScale
          hiddenScale.class=com.bbn.openmap.layer.ScaleAndCompassLayer
          hiddenScale.displayWindRose=false
          oldScale.class=com.bbn.openmap.layer.ScaleAndCompassLayer
          oldScale.prettyName=Old scale and compass
          oldScale.unitOfMeasure=nm
          """);

      fixture.open();
      LegendLayer legend = fixture.project.getLegendLayer();
      Properties settings = new Properties();
      legend.saveSettings(settings);
      assertEquals("true", settings.getProperty("legend.scale.visible"));
      assertEquals("nm", settings.getProperty("legend.scale.unit"));
      assertEquals("false", settings.getProperty("legend.compass.visible"));
      assertEquals("UPPER_LEFT", settings.getProperty("legend.compass.position"));
      assertFalse(
          Stream.of(fixture.panel.layers.getLayers())
              .anyMatch(layer -> "Old scale and compass".equals(layer.getName())));

      settings.setProperty("legend.scale.visible", "false");
      settings.setProperty("legend.compass.visible", "true");
      SwingUtilities.invokeAndWait(() -> legend.restoreSettings(settings));
      fixture.closeProject();
      fixture.open();
      Properties reopened = new Properties();
      fixture.project.getLegendLayer().saveSettings(reopened);
      assertEquals(settings, reopened);
    }
  }

  @TestFactory
  Stream<DynamicTest> projectSettingsDoNotLeakAndApplicationScriptDefaultsArePreserved() {
    return Stream.of(false, true)
        .flatMap(
            hsql ->
                Stream.of(false, true)
                    .map(
                        startupOverrides ->
                            DynamicTest.dynamicTest(
                                "HSQLDB=" + hsql + "/startup overrides=" + startupOverrides,
                                () -> checkRuntimeSettings(hsql, startupOverrides))));
  }

  private void checkRuntimeSettings(boolean hsql, boolean startupOverrides) throws Exception {
    try (Fixture fixture = new Fixture(hsql)) {
      NodusC.restoreApplicationSettings();
      if (startupOverrides) {
        final Path startup =
            Files.writeString(
                directory.resolve("nodus.groovy"),
                "import edu.uclouvain.core.nodus.NodusC\n"
                    + "NodusC.displayComputingTimes = true\n"
                    + "NodusC.displayMapComputingTimes = true\n"
                    + "NodusC.displayAssignmentInformationDialogs = false\n"
                    + "NodusC.includeEstimationWorkflowDiagnostics = true\n"
                    + "NodusC.useCompactShortestPaths = false\n"
                    + "NodusC.useMapDisplaySimplification = false\n"
                    + "NodusC.exactMFAlgorithm = NodusC.ExactMFAlgorithm.IMPROVED_ASTAR\n");
        assertTrue(new ScriptRunner(startup.toString()).run(false));
        NodusC.captureApplicationSettings();
      }
      final Path second = directory.resolve("second.nodus");
      Files.copy(directory.resolve("project.nodus"), second, StandardCopyOption.REPLACE_EXISTING);
      assertFalse(Files.exists(directory.resolve("second.groovy")));
      Files.writeString(
          directory.resolve("project.groovy"),
          "import edu.uclouvain.core.nodus.NodusC\n"
              + "if (openProject) {\n"
              + "NodusC.displayComputingTimes = !NodusC.displayComputingTimes\n"
              + "NodusC.displayMapComputingTimes = !NodusC.displayMapComputingTimes\n"
              + "NodusC.displayAssignmentInformationDialogs = "
              + "!NodusC.displayAssignmentInformationDialogs\n"
              + "NodusC.includeEstimationWorkflowDiagnostics = "
              + "!NodusC.includeEstimationWorkflowDiagnostics\n"
              + "NodusC.useCompactShortestPaths = !NodusC.useCompactShortestPaths\n"
              + "NodusC.useMapDisplaySimplification = !NodusC.useMapDisplaySimplification\n"
              + "NodusC.exactMFAlgorithm = NodusC.exactMFAlgorithm == "
              + "NodusC.ExactMFAlgorithm.DESTINATION_ASTAR ? "
              + "NodusC.ExactMFAlgorithm.IMPROVED_ASTAR : "
              + "NodusC.ExactMFAlgorithm.DESTINATION_ASTAR\n"
              + "}\n"
              + "if (closeProject) {\n"
              + "nodusMapPanel.rememberCloseTimingFlag(NodusC.displayComputingTimes)\n"
              + "NodusC.displayComputingTimes = true\n"
              + "}\n");
      fixture.open();
      assertEquals(!startupOverrides, NodusC.displayComputingTimes);
      assertEquals(!startupOverrides, NodusC.displayMapComputingTimes);
      assertEquals(startupOverrides, NodusC.displayAssignmentInformationDialogs);
      assertEquals(!startupOverrides, NodusC.includeEstimationWorkflowDiagnostics);
      assertEquals(startupOverrides, NodusC.useCompactShortestPaths);
      assertEquals(startupOverrides, NodusC.useMapDisplaySimplification);
      fixture.panel.setPanelField("nodusProject", fixture.project);
      fixture.panel.expectedOpenProject = "second";
      fixture.panel.finished = new CountDownLatch(1);
      SwingUtilities.invokeAndWait(() -> fixture.panel.openProject(second.toString()));
      fixture.awaitOpen();
      fixture.panel.expectedOpenProject = null;
      assertEquals(!startupOverrides, fixture.panel.closeTimingFlag);
      assertEquals(startupOverrides, NodusC.displayComputingTimes);
      assertEquals(startupOverrides, NodusC.displayMapComputingTimes);
      assertEquals(!startupOverrides, NodusC.displayAssignmentInformationDialogs);
      assertEquals(startupOverrides, NodusC.includeEstimationWorkflowDiagnostics);
      assertEquals(!startupOverrides, NodusC.useCompactShortestPaths);
      assertEquals(!startupOverrides, NodusC.useMapDisplaySimplification);
      assertEquals(
          startupOverrides
              ? NodusC.ExactMFAlgorithm.IMPROVED_ASTAR
              : NodusC.ExactMFAlgorithm.DESTINATION_ASTAR,
          NodusC.exactMFAlgorithm);
      assertEquals("second", fixture.project.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME));
    }
  }

  @TestFactory
  @ResourceLock(Resources.SYSTEM_ERR)
  Stream<DynamicTest> faultyPluginsDoNotPreventOpeningAndReopeningWithUpdatedResources() {
    return Stream.of(false, true)
        .map(hsql -> DynamicTest.dynamicTest("HSQLDB=" + hsql, () -> checkPluginReopen(hsql)));
  }

  private void checkPluginReopen(boolean hsql) throws Exception {
    final PluginTestJars jars = new PluginTestJars(directory.resolve("compiled-plugins-" + hsql));
    final Path pluginJar = directory.resolve("plugins.jar");
    jars.write(pluginJar, "version-one", "HealthyLazy", "PropertiesFailure");
    final ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
    final PrintStream previousError = System.err;
    try (PrintStream errors = new PrintStream(diagnostics, true, StandardCharsets.UTF_8)) {
      System.setErr(errors);
      try (Fixture fixture = new Fixture(hsql)) {
        fixture.panel.useRealPlugins();
        fixture.open();
        assertEquals(1, fixture.project.trustPrompts);
        final NodusPlugin first =
            (NodusPlugin) fixture.panel.retrieveObject("instance.HealthyLazy");
        assertNotNull(first);
        assertNull(fixture.panel.retrieveObject("resource"));
        SwingUtilities.invokeAndWait(() -> fixture.panel.pluginItem().doClick(0));
        assertEquals("helper:version-one", fixture.panel.retrieveObject("resource"));
        final JMenuItem oldItem = fixture.panel.pluginItem();
        fixture.closeProject();
        assertNull(first.getNodusMapPanel());
        assertEquals(1, first.getClass().getField("disposals").getInt(first));
        assertEquals(0, oldItem.getActionListeners().length);
        assertEquals(0, fixture.panel.pluginMenus.getMenuCount());
        // Closing must release the JAR before an updated project plugin can replace it.
        Files.move(pluginJar, directory.resolve("previous-plugin-" + hsql + ".bak"));
        jars.write(pluginJar, "version-two", "HealthyLazy", "PropertiesFailure");
        fixture.panel.removeStoredObject("resource");
        fixture.open();
        assertEquals(2, fixture.project.trustPrompts);
        assertTrue(fixture.project.changedCode.contains("plugins.jar"));
        final NodusPlugin second =
            (NodusPlugin) fixture.panel.retrieveObject("instance.HealthyLazy");
        assertNotSame(first.getClass().getClassLoader(), second.getClass().getClassLoader());
        assertSame(fixture.panel, second.getNodusMapPanel());
        assertNull(fixture.panel.retrieveObject("resource"));
        SwingUtilities.invokeAndWait(() -> fixture.panel.pluginItem().doClick(0));
        assertEquals("helper:version-two", fixture.panel.retrieveObject("resource"));
        final NodusPlugin rejected =
            (NodusPlugin) fixture.panel.retrieveObject("instance.PropertiesFailure");
        assertNull(rejected.getNodusMapPanel());
        assertEquals(1, rejected.getClass().getField("disposals").getInt(rejected));
        fixture.closeProject();
        assertNull(second.getNodusMapPanel());
        assertEquals(1, second.getClass().getField("disposals").getInt(second));
        assertTrue(fixture.project.errors.isEmpty());
      } finally {
        System.setErr(previousError);
      }
    }
    assertTrue(diagnostics.toString(StandardCharsets.UTF_8).contains("PropertiesFailure"));
  }

  @Test
  void registrationSurvivesReopeningAndScriptChangesPromptAgain() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      fixture.panel.useRealPlugins();
      new PluginTestJars(directory.resolve("compiled-plugins"))
          .write(directory.resolve("plugins.jar"), "version-one", "HealthyLazy");
      Path script = directory.resolve("project.groovy");
      String openMarker = "if (openProject) { nodusMapPanel.storeObject('hook.open', true) }\n";
      Files.writeString(script, openMarker
          + "if (closeProject) { nodusMapPanel.rememberCloseTimingFlag(true) }\n");
      Files.writeString(directory.resolve("assignment.groovy"),
          "nodusMapPanel.storeObject('hook.assignment', true)\n");
      Files.writeString(directory.resolve("project.nodus"),
          "\nrunpostassignmentscript=1\npostassignmentscript=assignment.groovy\n",
          StandardOpenOption.APPEND);

      fixture.open();
      assertEquals(1, fixture.project.trustPrompts);
      assertEquals(Boolean.TRUE, fixture.panel.retrieveObject("hook.open"));
      assertNotNull(fixture.panel.retrieveObject("instance.HealthyLazy"));
      assertTrue(fixture.project.runApprovedAssignmentScript("assignment"));
      assertEquals(Boolean.TRUE, fixture.panel.retrieveObject("hook.assignment"));
      String registered = NodusPreferences.registeredProjectCode(
          fixture.project.preferencesHome(), directory.resolve("project.nodus").toRealPath());
      assertNotNull(registered);
      fixture.closeProject();
      assertEquals(Boolean.TRUE, fixture.panel.closeTimingFlag);
      assertTrue(fixture.project.codeWarnings.isEmpty());

      // Reopening uses the saved registration even when the dialog response would cancel.
      fixture.project.trustChoice = NodusProject.ProjectTrustChoice.CANCEL;
      fixture.open();
      assertEquals(1, fixture.project.trustPrompts);
      assertEquals(Boolean.TRUE, fixture.panel.retrieveObject("hook.open"));
      fixture.panel.closeTimingFlag = null;
      Files.writeString(script, openMarker
          + "if (closeProject) { nodusMapPanel.rememberCloseTimingFlag(false) }\n");
      fixture.closeProject();
      assertNull(fixture.panel.closeTimingFlag);
      assertEquals(
          List.of("Project scripts changed. Reopen the project to review them."),
          fixture.project.codeWarnings);

      fixture.project.trustChoice = NodusProject.ProjectTrustChoice.SKIP;
      fixture.open();
      assertEquals(2, fixture.project.trustPrompts);
      assertEquals(List.of("project.groovy"), fixture.project.changedCode);
      assertTrue(fixture.project.getNodeLayers()[0].isReady());
      assertTrue(fixture.project.getLinkLayers()[0].isReady());
      assertEquals(3, ModalSplitMethodsLoader.getAvailableModalSplitMethods().size());
      assertNull(fixture.panel.retrieveObject("hook.open"));
      assertNull(fixture.panel.retrieveObject("instance.HealthyLazy"));
      assertTrue(fixture.project.runApprovedAssignmentScript("assignment"));
      assertNull(fixture.panel.retrieveObject("hook.assignment"));
      assertEquals(registered, NodusPreferences.registeredProjectCode(
          fixture.project.preferencesHome(), directory.resolve("project.nodus").toRealPath()));
    }
  }

  @Test
  void f9RunsOnlyTheLocalMappingForTheOpenProject() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      Path file = directory.resolve("project.nodus").toRealPath();
      String hook = DeveloperHook.class.getName();
      final Path preferencesFile =
          fixture.project.preferencesHome().resolve(".nodus9.properties");
      Properties preferences = new Properties();
      preferences.setProperty("F9", hook);
      fixture.panel.getNodusProperties().setProperty("F9", hook);
      preferences.setProperty("F9." + file.resolveSibling("other.nodus"), hook);
      store(preferencesFile, preferences);
      Files.writeString(file, "\nF9=" + hook + "\n", StandardOpenOption.APPEND);
      Files.writeString(directory.resolve("project.groovy"), "// open without project code\n");
      fixture.project.trustChoice = NodusProject.ProjectTrustChoice.SKIP;

      fixture.open();
      assertEquals(1, fixture.project.trustPrompts);
      SwingUtilities.invokeAndWait(fixture.panel::callF9);
      assertNull(fixture.panel.retrieveObject("developerHook"));

      preferences.setProperty("F9." + file, hook);
      store(preferencesFile, preferences);
      SwingUtilities.invokeAndWait(fixture.panel::callF9);
      assertEquals(Boolean.TRUE, fixture.panel.retrieveObject("developerHook"));

      fixture.closeProject();
      fixture.panel.storeObject("developerHook", false);
      SwingUtilities.invokeAndWait(fixture.panel::callF9);
      assertEquals(Boolean.FALSE, fixture.panel.retrieveObject("developerHook"));
    }
  }

  /** Records that F9 constructed the configured class with the current map panel. */
  public static final class DeveloperHook {
    /**
     * Records the call on the supplied panel.
     *
     * @param panel current map panel
     */
    public DeveloperHook(NodusMapPanel panel) {
      panel.storeObject("developerHook", true);
    }
  }

  @Test
  void unregisteringPromptsAgainEvenWhenProjectCodeIsUnchanged() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      Files.writeString(directory.resolve("project.groovy"),
          "if (openProject) { nodusMapPanel.storeObject('hook.open', true) }\n");
      fixture.open();
      assertEquals(1, fixture.project.trustPrompts);
      assertEquals(Boolean.TRUE, fixture.panel.retrieveObject("hook.open"));
      fixture.closeProject();

      Path home = fixture.project.preferencesHome();
      String projectPath = directory.resolve("project.nodus").toRealPath().toString();
      assertEquals(List.of(projectPath), NodusPreferences.getRegisteredProjects(home));
      NodusPreferences.unregisterProject(home, projectPath);

      fixture.project.trustChoice = NodusProject.ProjectTrustChoice.SKIP;
      fixture.open();
      assertEquals(2, fixture.project.trustPrompts);
      assertNull(fixture.panel.retrieveObject("hook.open"));
      assertTrue(NodusPreferences.getRegisteredProjects(home).isEmpty());
    }
  }

  @Test
  void cancelingRegistrationLeavesTheProjectUnlockedAndUnregistered() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      Files.writeString(directory.resolve("project.groovy"), "// project hook\n");
      fixture.project.trustChoice = NodusProject.ProjectTrustChoice.CANCEL;
      fixture.startOpen();
      assertTrue(fixture.panel.finished.await(10, TimeUnit.SECONDS));
      assertFalse(fixture.project.isOpen());
      assertEquals(1, fixture.project.trustPrompts);
      assertNull(fixture.project.getNodeLayers());
      assertNull(NodusPreferences.registeredProjectCode(
          fixture.project.preferencesHome(), directory.resolve("project.nodus").toRealPath()));
      assertFalse(fixture.panel.fileMenuBusy);
      assertLockReleased();
    }
  }

  @TestFactory
  Stream<DynamicTest> realProjectOpensClosesAndReimportsOnlyModifiedDbfs() {
    return Stream.of(false, true)
        .map(hsql -> DynamicTest.dynamicTest(hsql ? "HSQLDB" : "H2", () -> checkReopen(hsql)));
  }

  @TestFactory
  Stream<DynamicTest> additionalDbfsAreImportedOnlyWhenTheirTablesAreMissing() {
    return Stream.of(false, true)
        .map(
            hsql ->
                DynamicTest.dynamicTest(
                    hsql ? "HSQLDB / import.tables" : "H2 / importTables",
                    () -> checkAdditionalTableReopen(hsql)));
  }

  private void checkAdditionalTableReopen(boolean hsql) throws Exception {
    try (Fixture fixture = new Fixture(hsql)) {
      Files.writeString(
          directory.resolve("project.nodus"),
          (hsql ? NodusC.PROP_IMPORT_TABLES : "importTables") + "=keep_od restore_od\n",
          StandardOpenOption.APPEND);
      DBFField[] fields = {new DBFField("DEMAND", 'N', 8, 0)};
      for (String table : List.of("keep_od", "restore_od")) {
        ProjectFilesFixture.writeDbf(
            directory, table, fields, StandardCharsets.UTF_8, List.<Object[]>of(new Object[] {10}));
      }

      fixture.open();
      Connection connection = fixture.project.getMainJDBCConnection();
      try (Statement statement = connection.createStatement()) {
        assertDemand(statement, "keep_od", 10);
        assertDemand(statement, "restore_od", 10);
        statement.executeUpdate("UPDATE keep_od SET demand=20");
        statement.executeUpdate("DROP TABLE restore_od");
      }
      connection.commit();
      fixture.closeProject();

      for (String table : List.of("keep_od", "restore_od")) {
        ProjectFilesFixture.writeDbf(
            directory, table, fields, StandardCharsets.UTF_8, List.<Object[]>of(new Object[] {30}));
      }

      fixture.open();
      try (Statement statement = fixture.project.getMainJDBCConnection().createStatement()) {
        assertDemand(statement, "keep_od", 20);
        assertDemand(statement, "restore_od", 30);
      }
    }
  }

  private static void assertDemand(Statement statement, String table, int expected)
      throws Exception {
    try (ResultSet rows = statement.executeQuery("SELECT demand FROM " + table)) {
      assertTrue(rows.next());
      assertEquals(expected, rows.getInt(1));
      assertFalse(rows.next());
    }
  }

  private void checkReopen(boolean hsql) throws Exception {
    try (Fixture fixture = new Fixture(hsql)) {
      fixture.open();
      assertTrue(fixture.project.isOpen());
      assertFalse(fixture.panel.busy);
      assertFalse(fixture.panel.fileMenuBusy);
      assertEquals("project value", fixture.project.getLocalProperty("precedence"));
      assertEquals("local value", fixture.project.getLocalProperty("onlyLocal"));
      assertEquals(fixture.url, fixture.project.getLocalProperty(NodusC.PROP_JDBC_URL));
      assertEquals("Nodes", fixture.project.getNodeLayers()[0].getName());
      assertEquals(2, fixture.project.getNodeLayers()[0].getModel().getRowCount());
      assertEquals(1, fixture.project.getLinkLayers()[0].getModel().getRowCount());
      assertEquals(
          "Route d'été 1", fixture.project.getLinkLayers()[0].getModel().getRecord(0).get(9));
      assertTrue(fixture.project.getNodeLayers()[0].numExists(1));
      assertTrue(fixture.project.getNodeLayers()[0].numExists(2));
      assertTrue(fixture.project.getLinkLayers()[0].numExists(1));
      assertTrue(fixture.project.isOtherObjectsLoaded());
      assertEquals(5, fixture.project.getNewNodeId());
      assertEquals(3, fixture.project.getNewLinkId());
      assertEquals(2, fixture.project.getOtherNodeNumbers().size());
      assertEquals(1, fixture.project.getOtherLinkNumbers().size());
      // An unchanged DBF must retain database-only edits when the project is reopened.
      try (Statement statement = fixture.project.getMainJDBCConnection().createStatement()) {
        statement.executeUpdate("UPDATE nodes SET label='database edit' WHERE num=1");
        statement.executeUpdate("UPDATE links SET speed=12 WHERE num=1");
      }
      fixture.project.getMainJDBCConnection().commit();
      final Connection firstConnection = fixture.project.getMainJDBCConnection();
      final NodusEsriLayer firstLayer = fixture.project.getNodeLayers()[0];
      fixture.closeProject();
      assertTrue(firstConnection.isClosed());
      assertFalse(firstLayer.isReady());
      assertFalse(fixture.project.isOpen());
      assertFalse(fixture.project.isOtherObjectsLoaded());
      assertDefaultMap(fixture.panel);
      assertLockReleased();
      final Path linksDbf = directory.resolve("links.dbf");
      final long previousTimestamp = Files.getLastModifiedTime(linksDbf).toMillis();
      Object[] changed = ProjectFilesFixture.row(false, false, 1, "Modified Liège 東京");
      changed[8] = 87.5;
      ProjectFilesFixture.writeDbf(
          directory,
          "links",
          ProjectFilesFixture.fields(false, false),
          java.nio.charset.StandardCharsets.UTF_8,
          List.<Object[]>of(changed));
      Files.setLastModifiedTime(linksDbf, FileTime.fromMillis(previousTimestamp + 10000));
      fixture.open();
      assertNotSame(firstLayer, fixture.project.getNodeLayers()[0]);
      assertNotSame(firstConnection, fixture.project.getMainJDBCConnection());
      try (Statement statement = fixture.project.getMainJDBCConnection().createStatement();
          ResultSet rows = statement.executeQuery("SELECT label FROM nodes WHERE num=1")) {
        assertTrue(rows.next());
        assertEquals("database edit", rows.getString(1));
      }
      try (Statement statement = fixture.project.getMainJDBCConnection().createStatement();
          ResultSet rows = statement.executeQuery("SELECT speed,label FROM links WHERE num=1")) {
        assertTrue(rows.next());
        assertEquals(87.5, rows.getDouble(1));
        assertEquals("Modified Liège 東京", rows.getString(2));
      }
      assertEquals(
          "Modified Liège 東京", fixture.project.getLinkLayers()[0].getModel().getRecord(0).get(9));
      assertEquals(5, fixture.project.getNewNodeId());
      assertEquals(3, fixture.project.getNewLinkId());
    }
  }

  @Test
  void projectIsReadyOnlyAfterItsRealOpenHookCompletes() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      Files.writeString(
          directory.resolve("project.groovy"),
          "if (openProject) { nodusMapPanel.awaitOpenHook() }\n");
      fixture.startOpen();
      assertTrue(fixture.panel.hookEntered.await(10, TimeUnit.SECONDS));
      assertFalse(fixture.project.isOpen());
      assertTrue(fixture.panel.busy);
      assertTrue(fixture.panel.fileMenuBusy);
      assertEquals(1, fixture.project.getNodeLayers().length);
      assertTrue(NodusPreferences.getRecentProjects(fixture.panel.getNodusProperties()).isEmpty());
      fixture.panel.hookRelease.countDown();
      fixture.awaitOpen();
      assertTrue(fixture.project.isOpen());
      assertEquals(
          List.of(directory.resolve("project.nodus").toRealPath().toString()),
          NodusPreferences.getRecentProjects(fixture.panel.getNodusProperties()));
      assertFalse(fixture.panel.busy);
      assertTrue(fixture.panel.completionOnEdt);
    }
  }

  @Test
  void lateOpenFailureDisposesLoadedLayersClosesJdbcReleasesLockAndAllowsRetry() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      new PluginTestJars(directory.resolve("compiled-plugins"))
          .write(directory.resolve("plugins.jar"), "version-one", "HealthyLazy");
      fixture.panel.failPluginLoad = true;
      fixture.startOpen();
      assertTrue(fixture.panel.finished.await(10, TimeUnit.SECONDS));
      assertEquals(1, fixture.project.errors.size());
      assertEquals("Injected late opening failure", fixture.project.errors.get(0).getMessage());
      assertFalse(fixture.project.isOpen());
      assertTrue(NodusPreferences.getRecentProjects(fixture.panel.getNodusProperties()).isEmpty());
      assertFalse(fixture.panel.busy);
      assertFalse(fixture.panel.fileMenuBusy);
      assertDefaultMap(fixture.panel);
      assertTrue(fixture.panel.failedConnection.isClosed());
      for (NodusEsriLayer layer : fixture.panel.failedLayers) {
        assertFalse(layer.isReady());
        assertNull(layer.getTableName());
        assertFalse(layer.numExists(1));
      }
      assertNull(fixture.project.getNodeLayers());
      assertNull(fixture.project.getLinkLayers());
      assertFalse(fixture.project.isOtherObjectsLoaded());
      assertLockReleased();
      fixture.panel.failPluginLoad = false;
      fixture.project.errors.clear();
      fixture.open();
      assertTrue(fixture.project.isOpen());
      assertEquals(5, fixture.project.getNewNodeId());
    }
  }

  @Test
  void missingOptionalNumericAttributeReportsItsLocationAndReleasesTheProjectForRetry()
      throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      DBFField[] fields = java.util.Arrays.copyOf(ProjectFilesFixture.fields(true, false), 5);
      fields[4] = new DBFField("MODE", 'N', 2, 0);
      Object[] first = java.util.Arrays.copyOf(ProjectFilesFixture.row(true, false, 1, "valid"), 5);
      Object[] second =
          java.util.Arrays.copyOf(ProjectFilesFixture.row(true, false, 2, "missing mode"), 5);
      first[4] = 2;
      second[4] = null;
      ProjectFilesFixture.writeDbf(
          directory, "nodes", fields, StandardCharsets.UTF_8, List.of(first, second));
      final byte[] original = Files.readAllBytes(directory.resolve("nodes.dbf"));
      fixture.startOpen();
      assertTrue(fixture.panel.finished.await(10, TimeUnit.SECONDS));
      assertEquals(1, fixture.project.errors.size());
      Throwable error = fixture.project.errors.get(0);
      assertTrue(error instanceof edu.uclouvain.core.nodus.database.dbf.LayerAttributeException);
      assertTrue(error.getMessage().contains("nodes.dbf"), error.getMessage());
      assertTrue(error.getMessage().contains("MODE"), error.getMessage());
      assertTrue(
          error.getMessage().contains("Record: 2")
              || error.getMessage().contains("Enregistrement : 2"),
          error.getMessage());
      assertTrue(fixture.project.failedConnection.isClosed());
      assertFalse(fixture.project.isOpen());
      assertFalse(fixture.panel.busy);
      assertNull(fixture.project.getNodeLayers());
      assertDefaultMap(fixture.panel);
      assertLockReleased();
      org.junit.jupiter.api.Assertions.assertArrayEquals(
          original, Files.readAllBytes(directory.resolve("nodes.dbf")));
      ProjectFilesFixture.writeLayer(directory, "nodes", true, 1, 2);
      fixture.project.errors.clear();
      fixture.open();
      assertTrue(fixture.project.isOpen());
    }
  }

  @Test
  void failedBackgroundLayerLoadAlsoClosesThePartiallyOpenedProject() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      ProjectFilesFixture.writeDbf(
          directory,
          "nodes",
          ProjectFilesFixture.fields(true, false),
          java.nio.charset.StandardCharsets.UTF_8,
          List.<Object[]>of(ProjectFilesFixture.row(true, false, 1, "only one attribute row")));
      fixture.startOpen();
      assertTrue(fixture.panel.finished.await(10, TimeUnit.SECONDS));
      assertEquals(1, fixture.project.errors.size());
      assertTrue(fixture.project.errors.get(0).getMessage().contains("Cannot read DBF attributes"));
      assertTrue(fixture.project.failedConnection.isClosed());
      assertFalse(fixture.project.isOpen());
      assertFalse(fixture.panel.busy);
      assertNull(fixture.project.getNodeLayers());
      assertDefaultMap(fixture.panel);
      assertLockReleased();
    }
  }

  @Test
  void rescanningUnloadedLayersDropsStaleIdsAndIgnoresNonNodusLayers() throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      fixture.open();
      final ProjectLayerIds ids = new ProjectLayerIds(fixture.project);
      ids.loadOtherLayersObjectNumbers(
          fixture.project.getNodeLayers(), fixture.project.getLinkLayers());
      assertEquals(java.util.Set.of(3, 4), ids.getOtherNodeNumbers().keySet());
      assertEquals(java.util.Set.of(2), ids.getOtherLinkNumbers().keySet());
      ProjectFilesFixture.writeLayer(directory, "outsideNodes", true, 6);
      for (String extension : List.of(".shp", ".shx", ".dbf", ".cpg")) {
        Files.delete(directory.resolve("outsideLinks" + extension));
      }
      ProjectFilesFixture.writeLayer(directory, "malformed", true, 3);
      Files.delete(directory.resolve("malformed.shx"));
      ids.loadOtherLayersObjectNumbers(
          fixture.project.getNodeLayers(), fixture.project.getLinkLayers());
      assertEquals(java.util.Set.of(6), ids.getOtherNodeNumbers().keySet());
      assertTrue(ids.getOtherLinkNumbers().isEmpty());
      // Point/link IDs have independent namespaces; loaded-layer IDs must not be cached here.
      assertFalse(ids.getOtherNodeNumbers().containsKey(1));
      assertTrue(ids.isOtherObjectsLoaded());
      ids.clear();
      assertFalse(ids.isOtherObjectsLoaded());
      assertTrue(ids.getOtherNodeNumbers().isEmpty());
      String projectPath = fixture.project.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH);
      try {
        fixture.project.setLocalProperty(
            NodusC.PROP_PROJECT_DOTPATH, directory.resolve("missing").toString());
        assertThrows(
            IllegalStateException.class,
            () ->
                ids.loadOtherLayersObjectNumbers(
                    fixture.project.getNodeLayers(), fixture.project.getLinkLayers()));
        assertFalse(ids.isOtherObjectsLoaded());
      } finally {
        fixture.project.setLocalProperty(NodusC.PROP_PROJECT_DOTPATH, projectPath);
      }
    }
  }

  @TestFactory
  Stream<DynamicTest> invalidNetworkLayerListsReportTheProblemAndLeaveNoProjectOpen() {
    return Stream.of(
        DynamicTest.dynamicTest(
            "missing node property despite a local copy",
            () -> checkInvalidLayerList(NodusC.PROP_NETWORK_NODES, null, null)),
        DynamicTest.dynamicTest(
            "blank link property",
            () -> checkInvalidLayerList(NodusC.PROP_NETWORK_LINKS, " \t", null)),
        DynamicTest.dynamicTest(
            "missing layer files",
            () ->
                checkInvalidLayerList(NodusC.PROP_NETWORK_LINKS, "missing_links", "missing_links")),
        DynamicTest.dynamicTest(
            "node property names a polyline",
            () -> checkInvalidLayerList(NodusC.PROP_NETWORK_NODES, "links", "links.shp")));
  }

  private void checkInvalidLayerList(String key, String value, String expectedLayer)
      throws Exception {
    try (Fixture fixture = new Fixture(false)) {
      Path file = directory.resolve("project.nodus");
      Properties valid = new Properties();
      try (InputStream input = Files.newInputStream(file)) {
        valid.load(input);
      }

      Properties invalid = new Properties();
      invalid.putAll(valid);
      invalid.setProperty(NodusC.PROP_JDBC_URL, "jdbc:h2:" + directory.resolve("rejected"));
      if (value == null) {
        invalid.remove(key);
        Properties local = new Properties();
        local.setProperty(key, valid.getProperty(key));
        store(directory.resolve("project.nodus.local"), local);
      } else {
        invalid.setProperty(key, value);
      }
      store(file, invalid);

      fixture.panel.setPanelField("nodusProject", fixture.project);
      fixture.panel.finished = new CountDownLatch(1);
      SwingUtilities.invokeAndWait(() -> fixture.panel.openProject(file.toString()));
      assertTrue(fixture.panel.finished.await(10, TimeUnit.SECONDS));

      assertEquals(1, fixture.project.validationDialogs.size());
      String message = fixture.project.validationDialogs.get(0);
      assertTrue(message.contains(key), message);
      if (expectedLayer == null) {
        assertTrue(message.contains("specify at least one layer"), message);
      } else {
        assertTrue(message.contains(expectedLayer), message);
      }
      assertFalse(fixture.project.isOpen());
      assertNull(fixture.project.getNodeLayers());
      assertNull(fixture.project.getLinkLayers());
      assertFalse(Files.exists(directory.resolve("rejected.mv.db")));
      assertFalse(fixture.panel.busy);
      assertFalse(fixture.panel.fileMenuBusy);
      assertDefaultMap(fixture.panel);
      assertLockReleased();

      store(file, valid);
      fixture.open();
    }
  }

  @TestFactory
  Stream<DynamicTest> rejectedLayerFormatsRestoreTheDefaultMapAndAllowRetry() {
    return Stream.of(false, true)
        .map(
            repairable ->
                DynamicTest.dynamicTest(
                    repairable ? "declined format repair" : "incompatible field data",
                    () -> {
                      try (Fixture fixture = new Fixture(false)) {
                        final DBFField[] fields = ProjectFilesFixture.fields(false, false);
                        fields[8] = new DBFField("speed", repairable ? 'N' : 'C', 4, 0);
                        final Object[] row = ProjectFilesFixture.row(false, false, 1, "bad format");
                        row[8] = repairable ? Integer.valueOf(65) : "fast";
                        ProjectFilesFixture.writeDbf(
                            directory,
                            "links",
                            fields,
                            java.nio.charset.StandardCharsets.UTF_8,
                            List.<Object[]>of(row));
                        assertFalse(
                            ProjectFilesTools.isValidLayer(
                                directory.toString(),
                                "links",
                                com.bbn
                                    .openmap
                                    .dataAccess
                                    .shape
                                    .ShapeConstants
                                    .SHAPE_TYPE_POLYLINE));
                        fixture.project.headlessFileValidation = true;
                        fixture.panel.scenarios.setVisible(true);
                        fixture.panel.scenarioCaption.setVisible(true);
                        final byte[] original = Files.readAllBytes(directory.resolve("links.dbf"));
                        fixture.startOpen();
                        assertTrue(fixture.panel.finished.await(10, TimeUnit.SECONDS));
                        assertFalse(fixture.project.isOpen());
                        assertNull(fixture.project.getNodeLayers());
                        assertNull(fixture.project.getLinkLayers());
                        assertFalse(fixture.panel.busy);
                        assertFalse(fixture.panel.fileMenuBusy);
                        assertDefaultMap(fixture.panel);
                        assertLockReleased();
                        org.junit.jupiter.api.Assertions.assertArrayEquals(
                            original, Files.readAllBytes(directory.resolve("links.dbf")));
                        ProjectFilesFixture.writeLayer(directory, "links", false, 1);
                        fixture.open();
                        assertTrue(fixture.project.isOpen());
                        fixture.closeProject();
                        assertDefaultMap(fixture.panel);
                      }
                    }));
  }

  private static void assertDefaultMap(Panel panel) {
    final com.bbn.openmap.Layer[] layers = panel.layers.getLayers();
    assertEquals(1, layers.length);
    assertTrue(layers[0] instanceof PoliticalBoundariesLayer);
    assertTrue(layers[0].isVisible());
    assertTrue(panel.map.getProjection() instanceof Mercator);
    assertEquals(1000000, panel.map.getScale());
    assertEquals(50, panel.map.getCenter().getY(), 1e-6);
    assertEquals(4, panel.map.getCenter().getX(), 1e-6);
    assertFalse(panel.scenarios.isVisible());
    assertFalse(panel.scenarioCaption.isVisible());
    assertTrue(panel.completionOnEdt);
  }

  private void assertLockReleased() throws Exception {
    try (FileChannel channel =
            FileChannel.open(
                directory.resolve("project" + NodusC.TYPE_LOCK), StandardOpenOption.WRITE);
        FileLock lock = channel.tryLock()) {
      assertNotNull(lock);
    }
  }

  private final class Fixture implements AutoCloseable {
    final RuntimeSettingsFixture runtimeSettings = new RuntimeSettingsFixture();
    final Logger previousLogger = Nodus.nodusLogger;
    final Panel panel = new Panel();
    final OpeningProject project = new OpeningProject(panel);
    final String url;

    Fixture(boolean hsql) throws Exception {
      Files.createDirectories(project.preferencesHome());
      Nodus.nodusLogger = Logger.getAnonymousLogger();
      panel.project = project;
      panel.displayPoliticalBoundaries(true, true);
      final Path db = directory.resolve(hsql ? "hsqldb" : "h2db");
      url = hsql ? "jdbc:hsqldb:file:" + db + ";shutdown=true" : "jdbc:h2:" + db;
      ProjectFilesFixture.writeLayer(directory, "nodes", true, 1, 2);
      ProjectFilesFixture.writeLayer(directory, "links", false, 1);
      ProjectFilesFixture.writeLayer(directory, "outsideNodes", true, 3, 4);
      ProjectFilesFixture.writeLayer(directory, "outsideLinks", false, 2);
      Properties properties = new Properties();
      properties.setProperty(NodusC.PROP_NETWORK_NODES, "nodes");
      properties.setProperty(NodusC.PROP_NETWORK_LINKS, "links");
      properties.setProperty(NodusC.PROP_JDBC_URL, url);
      properties.setProperty(
          NodusC.PROP_JDBC_DRIVER, hsql ? "org.hsqldb.jdbcDriver" : "org.h2.Driver");
      properties.setProperty(NodusC.PROP_JDBC_USERNAME, "sa");
      properties.setProperty(NodusC.PROP_JDBC_PASSWORD, "");
      properties.setProperty(
          NodusC.PROP_EMBEDDED_DB, "" + (hsql ? JDBCUtils.DB_HSQLDB : JDBCUtils.DB_H2));
      properties.setProperty("nodes.prettyName", "Nodes");
      properties.setProperty("precedence", "project value");
      store(directory.resolve("project.nodus"), properties);
      Properties local = new Properties();
      local.setProperty("precedence", "old local value");
      local.setProperty("onlyLocal", "local value");
      local.setProperty(NodusC.PROP_JDBC_URL, "jdbc:invalid:must-not-be-used");
      store(directory.resolve("project.nodus.local"), local);
    }

    void startOpen() throws Exception {
      panel.finished = new CountDownLatch(1);
      SwingUtilities.invokeAndWait(
          () -> project.openProject(directory.resolve("project.nodus").toString()));
    }

    void awaitOpen() throws Exception {
      assertTrue(panel.finished.await(10, TimeUnit.SECONDS), "Opening must finish");
      if (!project.errors.isEmpty()) {
        throw new AssertionError("Project opening failed", project.errors.get(0));
      }
      assertTrue(project.isOpen());
    }

    void open() throws Exception {
      startOpen();
      awaitOpen();
    }

    void closeProject() throws Exception {
      CountDownLatch closed = new CountDownLatch(1);
      SwingUtilities.invokeAndWait(() -> project.close(closed::countDown));
      assertTrue(closed.await(10, TimeUnit.SECONDS), "Closing must finish");
    }

    @Override
    public void close() throws Exception {
      panel.hookRelease.countDown();
      try {
        if (project.isOpen()) {
          closeProject();
        } else if (panel.busy) {
          assertTrue(panel.finished.await(10, TimeUnit.SECONDS));
          if (project.isOpen()) {
            closeProject();
          }
        }
      } finally {
        ProjectLocker.releaseLock();
        JDBCUtils.setConnection(null);
        Nodus.nodusLogger = previousLogger;
        try {
          SwingUtilities.invokeAndWait(panel.map::dispose);
        } finally {
          runtimeSettings.close();
        }
      }
    }
  }

  private static void store(Path file, Properties properties) throws Exception {
    try (OutputStream output = Files.newOutputStream(file)) {
      properties.store(output, null);
    }
  }

  private final class OpeningProject extends NodusProject {
    final List<Throwable> errors = new ArrayList<>();
    final List<String> validationDialogs = new ArrayList<>();
    final List<String> codeWarnings = new ArrayList<>();
    Connection failedConnection;
    boolean headlessFileValidation;
    ProjectTrustChoice trustChoice = ProjectTrustChoice.REGISTER;
    List<String> changedCode = List.of();
    int trustPrompts;
    JdbcPasswordStore testPasswordStore;
    ProjectJdbcPasswords.Dialogs testPasswordDialogs;

    OpeningProject(Panel panel) {
      super(panel);
    }

    @Override
    Path preferencesHome() {
      return directory.resolve("preferences");
    }

    @Override
    JdbcPasswordStore jdbcPasswordStore() {
      return testPasswordStore == null ? super.jdbcPasswordStore() : testPasswordStore;
    }

    @Override
    ProjectJdbcPasswords.Dialogs jdbcPasswordDialogs(String user) {
      return testPasswordDialogs == null ? super.jdbcPasswordDialogs(user) : testPasswordDialogs;
    }

    @Override
    ProjectTrustChoice chooseProjectTrust(Path path, boolean registered, List<String> changes) {
      assertTrue(SwingUtilities.isEventDispatchThread());
      trustPrompts++;
      changedCode = changes;
      return trustChoice;
    }

    @Override
    int confirmDatabaseCompaction() {
      return JOptionPane.NO_OPTION;
    }

    @Override
    boolean validateProjectFiles(Properties properties) {
      if (!headlessFileValidation) {
        return super.validateProjectFiles(properties);
      }
      // Exercise actual DBF validation while simulating rejection without a modal dialog.
      final String path = properties.getProperty(NodusC.PROP_PROJECT_DOTPATH);
      return ProjectFilesTools.isValidLayer(
              path, "nodes", com.bbn.openmap.dataAccess.shape.ShapeConstants.SHAPE_TYPE_POINT)
          && ProjectFilesTools.isValidLayer(
              path, "links", com.bbn.openmap.dataAccess.shape.ShapeConstants.SHAPE_TYPE_POLYLINE);
    }

    @Override
    ServiceHandler createServiceHandler() {
      return new ServiceHandler(this, false);
    }

    @Override
    void showProjectOpenErrorDialog(String message) {
      assertTrue(SwingUtilities.isEventDispatchThread());
      validationDialogs.add(message);
    }

    @Override
    void showProjectCodeWarning(Exception failure) {
      codeWarnings.add(failure.getMessage());
    }

    @Override
    void reportProjectOpenError(Throwable error) {
      errors.add(error);
      failedConnection = getMainJDBCConnection();
    }
  }

  /** Headless presentation with real map, layer handler, drawing tool and projection stack. */
  public static final class Panel extends NodusMapPanel {
    private static final long serialVersionUID = 1L;
    final MapBean map = new MapBean(false);
    final LayerHandler layers = new LayerHandler();
    final NodusLayersPanel controls = new NodusLayersPanel(this);
    final NodusOMDrawingToolLauncher launcher = new NodusOMDrawingToolLauncher(this);
    final NodusOMDrawingTool drawing = new NodusOMDrawingTool(this, launcher);
    final ProjectionStack stack = new ProjectionStack();
    final ToolPanel tools = new ToolPanel();
    final javax.swing.JComboBox<String> scenarios = new javax.swing.JComboBox<>();
    final javax.swing.JLabel scenarioCaption = new javax.swing.JLabel("Scenario");
    final CountDownLatch hookEntered = new CountDownLatch(1);
    final CountDownLatch hookRelease = new CountDownLatch(1);
    volatile CountDownLatch finished = new CountDownLatch(1);
    volatile boolean busy;
    volatile boolean fileMenuBusy;
    volatile boolean completionOnEdt;
    volatile Boolean closeTimingFlag;
    String expectedOpenProject;
    boolean failPluginLoad;
    OpeningProject project;
    Connection failedConnection;
    NodusEsriLayer[] failedLayers;
    MapPluginManager realPlugins;
    JMenuBar pluginMenus;

    Panel() throws Exception {
      map.setProjection(new Mercator(new LatLonPoint.Double(50, 4), 1000000, 800, 600));
      setPanelField("mapBean", map);
      setPanelField("layerHandler", layers);
      setPanelField("nodusLayersPanel", controls);
      setPanelField("scenarioComboBox", scenarios);
      setPanelField("scenarioLabel", scenarioCaption);
    }

    private void setPanelField(String name, Object value) throws Exception {
      Field field = NodusMapPanel.class.getDeclaredField(name);
      field.setAccessible(true);
      field.set(this, value);
    }

    void useRealPlugins() throws Exception {
      Field manager = NodusMapPanel.class.getDeclaredField("pluginManager");
      manager.setAccessible(true);
      realPlugins = (MapPluginManager) manager.get(this);
      Field menus = NodusMapPanel.class.getDeclaredField("menus");
      menus.setAccessible(true);
      pluginMenus = ((MapMenus) menus.get(this)).nodusMenuBar;
    }

    JMenuItem pluginItem() {
      assertEquals(1, pluginMenus.getMenuCount());
      assertEquals(1, pluginMenus.getMenu(0).getItemCount());
      return pluginMenus.getMenu(0).getItem(0);
    }

    /** Called from the real Groovy open hook. */
    public void awaitOpenHook() throws InterruptedException {
      hookEntered.countDown();
      if (!hookRelease.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Hook was not released");
      }
    }

    /** Called from a close hook before the next project resets the settings. */
    public void rememberCloseTimingFlag(boolean value) {
      closeTimingFlag = value;
    }

    @Override
    public NodusProject getNodusProject() {
      return project;
    }

    @Override
    public MapBean getMapBean() {
      return map;
    }

    @Override
    public LayerHandler getLayerHandler() {
      return layers;
    }

    @Override
    public NodusLayersPanel getNodusLayersPanel() {
      return controls;
    }

    @Override
    public NodusOMDrawingTool getNodusDrawingTool() {
      return drawing;
    }

    @Override
    public NodusOMDrawingToolLauncher getNodusDrawingToolLauncher() {
      return launcher;
    }

    @Override
    public ProjectionStack getProjectionStack() {
      return stack;
    }

    @Override
    public ToolPanel getToolPanel() {
      return tools;
    }

    @Override
    public java.awt.Frame getMainFrame() {
      return null;
    }

    @Override
    public String getActiveMouseMode() {
      return "Gestures";
    }

    @Override
    public void displayHighlightedAreaLayer(boolean added, boolean visible) {}

    @Override
    public void resetMap() {}

    @Override
    public void resetTitle() {}

    @Override
    public void resetText() {}

    @Override
    public void setText(String text) {}

    @Override
    public void removeProjectPlugins() {
      if (realPlugins != null) {
        super.removeProjectPlugins();
      }
    }

    @Override
    public void enableMenus(boolean enabled) {
      if (realPlugins != null) {
        realPlugins.enableMenus(enabled);
      }
    }

    @Override
    public void restoreMainFrameFocus() {}

    @Override
    public void setActiveMouseMode(String mode) {}

    @Override
    public void updateScenarioComboBox(boolean reset) {}

    @Override
    public void setRenderingScaleThreshold(float scale) {}

    @Override
    public void setFileMenuBusy(boolean value) {
      fileMenuBusy = value;
    }

    @Override
    public void setBusy(boolean value) {
      busy = value;
      if (!value
          && (expectedOpenProject == null
              || (project.isOpen()
                  && expectedOpenProject.equals(
                      project.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME))))) {
        completionOnEdt = SwingUtilities.isEventDispatchThread();
        finished.countDown();
      }
    }

    @Override
    public void loadPlugins(String path, boolean projectScoped, Collection<File> excludedJars) {
      if (failPluginLoad) {
        failedConnection = project.getMainJDBCConnection();
        failedLayers =
            new NodusEsriLayer[] {project.getNodeLayers()[0], project.getLinkLayers()[0]};
        throw new IllegalStateException("Injected late opening failure");
      }
      if (realPlugins != null) {
        super.loadPlugins(path, projectScoped, excludedJars);
      }
    }
  }
}
