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

import com.bbn.openmap.Environment;
import com.bbn.openmap.Layer;
import com.bbn.openmap.LayerHandler;
import com.bbn.openmap.dataAccess.shape.ShapeConstants;
import com.bbn.openmap.event.SelectMouseMode;
import com.bbn.openmap.layer.DeclutterMatrix;
import com.bbn.openmap.layer.drawing.NodusDrawingToolLayer;
import com.bbn.openmap.layer.legend.LegendLayer;
import com.bbn.openmap.layer.location.NodusLocationHandler;
import com.bbn.openmap.layer.location.NodusLocationLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.NodusOMGraphic;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.proj.coords.LatLonPoint;
import com.bbn.openmap.util.I18n;
import com.bbn.openmap.util.PropUtils;
import edu.uclouvain.core.nodus.compute.rules.NodeRulesReader;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.database.JdbcPasswordStore;
import edu.uclouvain.core.nodus.database.LocalDatabaseServer;
import edu.uclouvain.core.nodus.database.MySqlStorageEngines;
import edu.uclouvain.core.nodus.database.ProjectJdbcConnection;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords;
import edu.uclouvain.core.nodus.database.dbf.ImportDBF;
import edu.uclouvain.core.nodus.database.dbf.LayerAttributeException;
import edu.uclouvain.core.nodus.database.gui.JdbcPasswordDialog;
import edu.uclouvain.core.nodus.extensions.ModalSplitMethodsLoader;
import edu.uclouvain.core.nodus.extensions.ProjectCode;
import edu.uclouvain.core.nodus.extensions.ScriptRunner;
import edu.uclouvain.core.nodus.project.InstalledDemo;
import edu.uclouvain.core.nodus.project.ProjectCleanupRegistry;
import edu.uclouvain.core.nodus.project.ProjectFilesTools;
import edu.uclouvain.core.nodus.project.ProjectLayerIds;
import edu.uclouvain.core.nodus.project.ProjectLayerOperations;
import edu.uclouvain.core.nodus.project.ProjectLocker;
import edu.uclouvain.core.nodus.project.ProjectScenarios;
import edu.uclouvain.core.nodus.project.ProjectStyles;
import edu.uclouvain.core.nodus.project.ShapeIntegrityTester;
import edu.uclouvain.core.nodus.services.ServiceHandler;
import edu.uclouvain.core.nodus.swing.GUIUtils;
import edu.uclouvain.core.nodus.utils.CommentedProperties;
import edu.uclouvain.core.nodus.utils.NodusFileFilter;
import edu.uclouvain.core.nodus.utils.NodusPreferences;
import edu.uclouvain.core.nodus.utils.PropertiesFileSave;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Container;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Window;
import java.awt.geom.Point2D;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.MessageFormat;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.StringTokenizer;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.FileHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import org.h2.engine.ConnectionInfo;
import org.h2.message.DbException;

/**
 * A Nodus project file is a properties file with a .nodus extension. <br>
 * <br>
 * <br>
 * #--------------------------------------------------------------------- <br>
 * # Example project file for Nodus 9.2 <br>
 * #--------------------------------------------------------------------- <br>
 * <br>
 * # By default, Nodus uses an embedded DBMS. For an external MariaDB or MySQL database,<br>
 * # uncomment and adapt the settings below. The optional JDBC drivers installer pack<br>
 * # installs the MariaDB and PostgreSQL drivers in jdbcDrivers/.<br>
 * # Enter the database password when prompted.<br>
 * # Select "Remember password in the system credential store" to save it.<br>
 * # InnoDB is recommended and is the default on standard MySQL/MariaDB servers.<br>
 * # Changing the default engine affects new tables only; existing tables are not converted.<br>
 * <br>
 * #jdbc.driver=org.mariadb.jdbc.Driver <br>
 * #jdbc.url=jdbc:mariadb://localhost/demo <br>
 * #jdbc.user=nodus <br>
 * #jdbc.password.store=system <br>
 * <br>
 * # These two properties are mandatory. They contain a list of node and link layers <br>
 * network.nodes= centroids road_points iww_points rail_points terminals <br>
 * network.links= road_polylines iww_polylines rail_polylines road_con iww_con rail_con <br>
 * <br>
 * # This property specifies a list of additional DBF tables to import in the DBMS, <br>
 * # such as origin-destination tables. This is optional. <br>
 * import.tables= od_road od_iww od_rail <br>
 * <br>
 * # Optional transport names for legends, statistics and modal setup. <br>
 * mode.1=Road <br>
 * mode.2=IWW <br>
 * mode.3=Rail <br>
 * means.2,4=CEMT IV <br>
 * <br>
 * # A pretty name can be given to each layer. Not mandatory. <br>
 * centroids.prettyName = Centroids <br>
 * terminals.prettyName = Terminals <br>
 * <br>
 * road_points.prettyName = Road (points) <br>
 * road_polylines.prettyName = Roads <br>
 * road_con.prettyName = Road connectors <br>
 * <br>
 * iww_points.prettyName = IWW (points) <br>
 * iww_polylines.prettyName = IWW <br>
 * iww_con.prettyName = IWW connectors <br>
 * <br>
 * rail_points.prettyName = Rail (points) <br>
 * rail_polylines.prettyName = Railways <br>
 * rail_con.prettyName = Rail connectors <br>
 * <br>
 * # Optional basename of the companion OpenMap layer configuration (demo.openmap). <br>
 * openmap.layers=demo <br>
 * <br>
 * <br>
 * #---------------------------------------------------------------------- <br>
 * # End of demo project file <br>
 * #---------------------------------------------------------------------- <br>
 */
public class NodusProject implements ShapeConstants {
  private final ProjectLayerOperations layerOperations = new ProjectLayerOperations(this);

  private final ProjectScenarios scenarios;
  private final ProjectStyles styles = new ProjectStyles();
  private final ProjectLayerIds layerIds = new ProjectLayerIds(this);
  private volatile ProjectCleanupRegistry projectCleanup = new ProjectCleanupRegistry();

  /** i18n mechanism. */
  private static I18n i18n = Environment.getI18n();

  /** Main state of a project: open or not. */
  private boolean isOpen = false;

  /** Logger handler. */
  Handler loggerHandler;

  /** JDBC connection to the database that holds the tables managed by Nodus. */
  private Connection jdbcConnection = null;

  /** Validated settings captured when the project opens, including for any later connection. */
  private volatile ProjectJdbcConnection jdbcSettings;

  /** A lost session cannot be replaced without losing transactions and cached connection users. */
  private volatile boolean jdbcConnectionLost;

  /** Remember the DB type because metadata lookup itself fails after a disconnect. */
  private boolean monitorMainConnection;

  /** Sends a JDBC ping while an external MySQL/MariaDB project is idle. */
  private Timer jdbcKeepAliveTimer;

  /**
   * The layer that will handle the different location handlers. See OpenMap documentation for more
   * details on LocationLayers.
   */
  private NodusLocationLayer labelsLayer = null;
  private LegendLayer legendLayer;

  /**
   * Array of ESRI layers that contain the links of the network. See OpenMap documentation for more
   * details on ESRILayer.
   */
  private NodusEsriLayer[] linkLayers = null;

  /**
   * Array of location handlers that will handle the labels for the links of the network. See
   * OpenMap documentation for more details on LocationHandlers
   */
  private NodusLocationHandler[] linksLocationHandler = null;

  /**
   * The local properties is the placeholder for a lot of parameters saved and restored when a
   * project is opened or closed (zoom, colors, fonts, ...).
   */
  private Properties localProperties = null;

  /**
   * Array of ESRI layers that contains the nodes of the network. See OpenMap documentation for more
   * details on ESRILayer.
   */
  private NodusEsriLayer[] nodeLayers = null;

  /**
   * Array of location handlers that will handle the labels for the nodes of the network. See
   * OpenMap documentation for more details on LocationHandlers
   */
  private NodusLocationHandler[] nodesLocationHandler = null;

  /** Map panel of the application. */
  private NodusMapPanel nodusMapPanel;

  /** Deferred integrity tester that runs while project layers are loading. */
  private ShapeIntegrityTester shapeIntegrityTester;

  /**
   * Project properties. Implemented as a PropertiesConfiguration so that it can be updated without
   * any change to its original structure
   */
  private CommentedProperties projectProperties = null;

  /** Full path to the projet's resource file. */
  private String projectResourceFileNameAndPath;

  /** Real path of the project file when it was opened. */
  private Path openedProjectFile;
  /** Installer verification for this opening, when all shipped files match. */
  private InstalledDemo installedDemo;

  private ProjectCode approvedProjectCode;
  private ProjectCode.StagedPlugins stagedProjectPlugins;

  enum ProjectTrustChoice {
    CANCEL,
    SKIP,
    REGISTER
  }

  /** Added to the "File open" dialog, to force the reimport of all layers in the database. */
  private JCheckBox reImportCheckBox = new JCheckBox();

  /** Lines and services editor. */
  private ServiceHandler serviceHandler;

  /** Scale of view at starting time. */
  private float initialScale;

  /** Lat/Lon of center point at starting time. */
  private LatLonPoint initialCenterPoint;

  /** Listener owned by this project; null for explicit JDBC configurations. */
  private LocalDatabaseServer databaseServer;

  private volatile boolean closeInProgress = false;
  private javax.swing.Timer computationCloseTimer;

  private boolean storageEnginesChecked;
  private long storageEngineCheckGeneration;

  private final List<Runnable> closeCompletionCallbacks = new LinkedList<>();

  /**
   * The constructor just needs to know the frame the project will be displayed on.
   *
   * @param nodusMapPanel The Nodus map panel.
   */
  public NodusProject(NodusMapPanel nodusMapPanel) {
    this.nodusMapPanel = nodusMapPanel;
    scenarios = new ProjectScenarios(this, nodusMapPanel);
  }

  /**
   * Registers a project-owned shutdown action, for example for a bridge started by a Groovy hook.
   * Actions run on a background thread in reverse registration order on close, failed opening, or
   * JDBC connection loss. They must not require the project database or update Swing directly. A
   * resource started after cleanup begins must be stopped by its caller if registration fails.
   *
   * @param name Unique name for the resource in this project
   * @param action Shutdown action that does not require a working project database connection
   */
  public void registerProjectCleanup(String name, Runnable action) {
    projectCleanup.register(name, action);
  }

  /**
   * Adds supported OpenMap layers from the companion configuration.
   *
   * @param props Properties that contains the description of the layers.
   */
  public void addOpenMapLayers(Properties props) {
    addOpenMapLayers(props, false);
  }

  /** Grants the bundled WMS exception only for properties read from the verified companion. */
  private void addOpenMapLayers(Properties props, boolean installedDemoMap) {
    layerOperations.addOpenMapLayers(
        props, localProperties, nodusMapPanel, preferencesHome(), openedProjectFile,
        installedDemoMap);
  }

  /**
   * Removes all the objects of a layer.
   *
   * @param layerName Tha name of the layer to clear.
   */
  public void clearLayer(String layerName) {
    layerOperations.clearLayer(layerName);
  }

  /**
   * Closes the project. If the network is modified, the user is asked to save or not the changes in
   * the shape files and their associated .dbf files.
   */
  public void close() {
    close(null);
  }

  /**
   * Closes the project and invokes {@code onClosed} on the EDT once the full close sequence is
   * complete, including optional DB compaction.
   *
   * @param onClosed callback to run after the project is fully closed, or {@code null} if no
   */
  public void close(Runnable onClosed) {
    if (!SwingUtilities.isEventDispatchThread()) {
      SwingUtilities.invokeLater(() -> close(onClosed));
      return;
    }

    if (onClosed != null) {
      closeCompletionCallbacks.add(onClosed);
    }

    if (!isOpen) {
      storageEngineCheckGeneration++;
      closeProjectResourcesThen(() -> finishCloseUi(false));
      return;
    }

    if (closeInProgress) {
      return;
    }

    // Assignment, estimation and KPI workers use the project connection and loaded layers.
    // Keep those resources alive until the current computation has released its UI gate.
    if (!nodusMapPanel.getAssignmentMenuItem().isEnabled()) {
      nodusMapPanel.setFileMenuBusy(true);
      if (computationCloseTimer == null) {
        computationCloseTimer =
            new javax.swing.Timer(
                100,
                event -> {
                  if (nodusMapPanel.getAssignmentMenuItem().isEnabled() || !isOpen) {
                    computationCloseTimer.stop();
                    computationCloseTimer = null;
                    close();
                  }
                });
        computationCloseTimer.start();
      }
      return;
    }

    closeInProgress = true;
    nodusMapPanel.setBusy(true);
    nodusMapPanel.setFileMenuBusy(true);
    boolean restartIntegrityTester = shapeIntegrityTester != null;
    stopShapeIntegrityTester();
    boolean readyToClose = false;
    try {
      readyToClose = saveModifiedLayersBeforeClose();
    } finally {
      if (!readyToClose) {
        if (restartIntegrityTester && isOpen) {
          shapeIntegrityTester = new ShapeIntegrityTester(this);
        }
        finishCloseUi(false);
      }
    }
    if (!readyToClose) {
      return;
    }
    try {
      if (jdbcConnectionLost) {
        closeProjectResourcesThen(this::continueProjectClose);
      } else {
        runProjectLifecycleScriptAsync(
            false, true, () -> closeProjectResourcesThen(this::continueProjectClose));
      }
    } catch (RuntimeException | Error failure) {
      if (restartIntegrityTester && isOpen) {
        shapeIntegrityTester = new ShapeIntegrityTester(this);
      }
      finishCloseUi(false);
      throw failure;
    }
  }

  /** Waits for project resources to stop before discarding their project state. */
  private void closeProjectResourcesThen(Runnable onDone) {
    CompletableFuture<Void> cleanup = projectCleanup.closeAsync();
    if (cleanup.isDone() && SwingUtilities.isEventDispatchThread()) {
      cleanup.whenComplete((unused, failure) -> logProjectCleanupFailure(failure));
      onDone.run();
    } else {
      cleanup.whenComplete(
          (unused, failure) -> {
            logProjectCleanupFailure(failure);
            SwingUtilities.invokeLater(onDone);
          });
    }
  }

  /** Reports failures that prevented the cleanup worker itself from completing. */
  private void logProjectCleanupFailure(Throwable failure) {
    if (failure != null) {
      Logger.getLogger(NodusProject.class.getName())
          .log(Level.WARNING, "Project resource cleanup failed", failure);
    }
  }

  /** Continues the close workflow after saving and the optional project Groovy hook. */
  private void continueProjectClose() {
    boolean projectClosed = false;
    boolean closeDeferred = false;
    try {
      Layer[] layer = nodusMapPanel.getLayerHandler().getLayers();

      String layerOrder = "";
      for (Layer element : layer) {
        Container c = element.getPalette();
        layerOrder += element.getName() + ",";
        if (c != null) {
          c.setVisible(false);
        }
      }

      // Save the current settings in the property file
      float scale = nodusMapPanel.getMapBean().getScale();
      LatLonPoint.Double llp = (LatLonPoint.Double) nodusMapPanel.getMapBean().getCenter();
      this.setLocalProperty(NodusC.PROP_MAP_SCALE, scale);
      this.setLocalProperty(NodusC.PROP_MAP_LATITUDE, llp.getLatitude());
      this.setLocalProperty(NodusC.PROP_MAP_LONGITUDE, llp.getLongitude());

      Color color = (Color) nodusMapPanel.getMapBean().getBckgrnd();
      this.setLocalProperty(NodusC.PROP_MAP_BACKGROUNDCOLOR, Integer.toString(color.getRGB()));
      this.setLocalProperty(
          NodusC.PROP_PROJECTION, nodusMapPanel.getMapBean().getProjection().getClass().getName());

      this.setLocalProperty(NodusC.PROP_ACTIVE_MOUSE_MODE, nodusMapPanel.getActiveMouseMode());
      this.setLocalProperty(NodusC.PROP_MAP_ORDER, layerOrder);

      if (nodeLayers != null && linkLayers != null) {
        // Only release the editor and other windows once network saving has succeeded.
        closeServiceHandler();
      }
      // Close all the open child windows, including dialogs.
      for (Window window : Window.getWindows()) {
        if (window != null && window != nodusMapPanel.getMainFrame() && window.isDisplayable()) {
          window.setVisible(false);
          window.dispose();
        }
      }
      if (nodeLayers != null && linkLayers != null) {
        boolean compactDatabase =
            willAskForCompactOnClose() && confirmDatabaseCompaction() == JOptionPane.YES_OPTION;

        Connection connection = jdbcConnection;

        try {
          if (!jdbcConnectionLost && connection != null && !connection.getAutoCommit()) {
            connection.commit();
          }
        } catch (Exception e) {
          e.printStackTrace();
        }

        if (compactDatabase) {
          closeDeferred = true;
          nodusMapPanel.setText(
              i18n.get(NodusProject.class, "Compacting", "Compacting database..."));

          runProjectCloseTask(
              "Nodus-Database-Compactor",
              () -> compactDatabase(connection),
              () -> {
                boolean asyncProjectClosed = false;
                try {
                  closeJdbcResourcesAfterClose(connection);
                  saveLayerDbfTimestamps();
                  saveProjectLocalProperties();
                  asyncProjectClosed = finalizeProjectClose(layer);
                } finally {
                  finishCloseUi(asyncProjectClosed);
                }
              });
          return;
        }

        closeJdbcResourcesAfterClose(connection);
        saveLayerDbfTimestamps();
        saveProjectLocalProperties();
      }

      projectClosed = finalizeProjectClose(layer);
    } finally {
      if (!closeDeferred) {
        finishCloseUi(projectClosed);
      }
    }
  }

  /** Preserves the open project when saving fails or the close prompt is dismissed. */
  private boolean saveModifiedLayersBeforeClose() {
    // The DB transaction has been lost. Keep the DBF files as they were and require re-import.
    if (jdbcConnectionLost || !isMainConnectionHealthy()) {
      return true;
    }
    if (!isDirty()) {
      return true;
    }
    int answer = confirmLayerSaveOnClose();
    if (answer == JOptionPane.YES_OPTION) {
      return saveEsriLayersSafely();
    }
    if (answer == JOptionPane.NO_OPTION) {
      rollBack();
      return true;
    }
    return false;
  }

  /**
   * Presents the close-time layer confirmation; separate from persistence for headless tests.
   *
   * @return the selected {@link JOptionPane} option
   */
  protected int confirmLayerSaveOnClose() {
    return JOptionPane.showConfirmDialog(
        null,
        i18n.get(NodusProject.class, "Commit_changes_to_layers", "Commit changes to layers?"),
        i18n.get(NodusProject.class, "Network_was_modified", "Network was modified"),
        JOptionPane.YES_NO_OPTION);
  }

  /** Stops the deferred integrity tester, if one is still running. */
  private void stopShapeIntegrityTester() {
    if (shapeIntegrityTester != null) {
      shapeIntegrityTester.stop();
      shapeIntegrityTester = null;
    }
  }

  /** Runs a project-closing task off the EDT and resumes the close sequence on the EDT. */
  private void runProjectCloseTask(String threadName, Runnable task, Runnable onDone) {
    SwingWorker<Void, Void> worker =
        new SwingWorker<Void, Void>() {
          @Override
          protected Void doInBackground() {
            String originalName = Thread.currentThread().getName();
            try {
              Thread.currentThread().setName(threadName);
              task.run();
              return null;
            } finally {
              Thread.currentThread().setName(originalName);
            }
          }

          @Override
          protected void done() {
            try {
              get();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            } catch (ExecutionException e) {
              Throwable cause = e.getCause() == null ? e : e.getCause();
              cause.printStackTrace();
              JOptionPane.showMessageDialog(
                  nodusMapPanel,
                  cause.getMessage() == null ? cause.toString() : cause.getMessage(),
                  NodusC.APPNAME,
                  JOptionPane.ERROR_MESSAGE);
            } finally {
              onDone.run();
            }
          }
        };

    worker.execute();
  }

  /**
   * Returns true if closing the project will ask whether to compact the embedded DB.
   *
   * @return true if the compact database prompt will be displayed on close
   */
  public boolean willAskForCompactOnClose() {
    return supportsDatabaseCompaction() && getLocalProperty(NodusC.PROP_SHUTDOWN_COMPACT, true);
  }

  /** Presents the database compaction confirmation on the EDT. */
  int confirmDatabaseCompaction() {
    return JOptionPane.showConfirmDialog(
        nodusMapPanel.getMainFrame(),
        i18n.get(NodusProject.class, "AskForCompact", "Compact database?"),
        NodusC.APPNAME,
        JOptionPane.YES_NO_OPTION);
  }

  /**
   * Determines whether this project can run a compacting shutdown on its database.
   *
   * @return true for a writable H2 or HSQLDB file opened directly or through a Nodus-owned server
   */
  public boolean supportsDatabaseCompaction() {
    Connection connection = jdbcConnection;
    if (!isOpen() || connection == null || jdbcConnectionLost) {
      return false;
    }

    try {
      String url =
          jdbcSettings == null ? getLocalProperty(NodusC.PROP_JDBC_URL) : jdbcSettings.url();
      if (databaseServer == null && !isDirectDatabaseFile(url)) {
        return false;
      }
      return !connection.isClosed() && !connection.isReadOnly();
    } catch (SQLException | DbException e) {
      return false;
    }
  }

  /** Matches direct file connections that this process can shut down. */
  private static boolean isDirectDatabaseFile(String url) {
    if (url == null) {
      return false;
    }
    if (url.startsWith("jdbc:h2:")) {
      ConnectionInfo info = new ConnectionInfo(url, null, null, null);
      return info.isPersistent() && !info.isRemote() && !info.getProperty("AUTO_SERVER", false);
    }
    return url.startsWith("jdbc:hsqldb:file:");
  }

  /** Runs the confirmed shutdown on the project's connection. */
  private static void compactDatabase(Connection connection) {
    try (Statement statement = connection.createStatement()) {
      statement.execute("SHUTDOWN COMPACT");
    } catch (SQLException e) {
      throw new IllegalStateException(e.getMessage(), e);
    }
  }

  /** Saves the last-modified timestamps of node and link DBF files in the project properties. */
  private void saveLayerDbfTimestamps() {
    for (NodusEsriLayer nodeLayer : nodeLayers) {
      String key = nodeLayer.getTableName() + NodusC.PROP_DOTLASTMODIFIED;
      File f =
          new File(
              getLocalProperty(NodusC.PROP_PROJECT_DOTPATH)
                  + nodeLayer.getTableName()
                  + NodusC.TYPE_DBF);
      setLocalProperty(key, f.lastModified());
    }

    for (NodusEsriLayer linkLayer : linkLayers) {
      String key = linkLayer.getTableName() + NodusC.PROP_DOTLASTMODIFIED;
      File f =
          new File(
              getLocalProperty(NodusC.PROP_PROJECT_DOTPATH)
                  + linkLayer.getTableName()
                  + NodusC.TYPE_DBF);
      setLocalProperty(key, f.lastModified());
    }
  }

  /** Persists project-local UI and layer visibility settings to the .local file. */
  private void saveProjectLocalProperties() {
    if (localProperties == null) {
      return;
    }

    try {
      for (NodusEsriLayer element : nodeLayers) {
        localProperties.setProperty(
            element.getTableName() + NodusC.PROP_VISIBLE, Boolean.toString(element.isVisible()));
      }

      for (NodusEsriLayer element : linkLayers) {
        localProperties.setProperty(
            element.getTableName() + NodusC.PROP_VISIBLE, Boolean.toString(element.isVisible()));
      }

      if (getNodusMapPanel().isHighlightedAreaLayerAdded()) {
        localProperties.setProperty(NodusC.PROP_ADD_HIGHLIGHTED_AREA, Boolean.toString(true));
        localProperties.setProperty(
            NodusC.PROP_DISPLAY_HIGHLIGHTED_AREA,
            Boolean.toString(getNodusMapPanel().isHighlightedAreaLayerVisible()));
      } else {
        localProperties.setProperty(NodusC.PROP_ADD_HIGHLIGHTED_AREA, Boolean.toString(false));
      }

      localProperties.setProperty(
          labelsLayer.getName() + NodusC.PROP_VISIBLE, Boolean.toString(labelsLayer.isVisible()));
      setLocalProperty(NodusC.PROP_LABELS_DECLUTTER, labelsLayer.getUseDeclutterMatrix());
      if (legendLayer != null) {
        legendLayer.saveSettings(localProperties);
      }
      layerOperations.saveOpenMapDisplaySettings(localProperties);
      localProperties.setProperty(
          NodusC.PROP_DISPLAY_POLITICAL_BOUNDARIES,
          Boolean.toString(nodusMapPanel.isPoliticalBoundariesVisible()));
      localProperties.setProperty(
          NodusC.PROP_ADD_POLITICAL_BOUNDARIES,
          Boolean.toString(nodusMapPanel.isPoliticalBoundariesAdded()));

      // The runtime copy is for JDBC callers only. Never copy a password to the sidecar.
      localProperties.remove(NodusC.PROP_JDBC_PASSWORD);
      new PropertiesFileSave()
          .save(Path.of(projectResourceFileNameAndPath + NodusC.TYPE_LOCAL), localProperties);

      localProperties.clear();
      localProperties = null;
    } catch (IOException ex) {
      System.err.println("Caught IOException saving resources: " + projectResourceFileNameAndPath);
      ex.printStackTrace();
    }
  }

  /** Closes JDBC resources and always releases the owned listener, including after compaction. */
  private void closeJdbcResourcesAfterClose(Connection connection) {
    stopJdbcKeepAlive();
    try {
      closeJdbcConnectionAfterClose(connection);
    } finally {
      shutdownLocalDatabaseServer();
    }
  }

  /** Stops this project's listener without affecting an independently configured JDBC server. */
  private void shutdownLocalDatabaseServer() {
    if (databaseServer != null) {
      try {
        databaseServer.close();
      } catch (Exception error) {
        error.printStackTrace();
      } finally {
        databaseServer = null;
      }
    }
  }

  /** Closes the project JDBC connection after a successful or partially successful close(). */
  private void closeJdbcConnectionAfterClose(Connection connection) {
    try {
      if (connection != null) {
        connection.close();
      }
    } catch (SQLException e) {
      e.printStackTrace();
    } finally {
      JDBCUtils.setConnection(null);
      jdbcConnection = null;
    }
  }

  /**
   * Finishes the non-database part of project closing and returns true once the project is closed.
   */
  private boolean finalizeProjectClose(Layer[] layer) {
    labelsLayer.setRemovable(true);
    if (legendLayer != null) {
      legendLayer.setRemovable(true);
    }

    if (nodeLayers != null) {
      for (NodusEsriLayer nodeLayer : nodeLayers) {
        nodeLayer.setRemovable(true);
      }
    }

    if (linkLayers != null) {
      for (NodusEsriLayer linkLayer : linkLayers) {
        linkLayer.setRemovable(true);
      }
    }

    /*
     * Additional OpenMap layers and the invisible drawing layer are removed from the LayerHandler
     * below, but they are not part of the project's core layers. Dispose them explicitly
     * before losing the LayerHandler references.
     */
    disposeAdditionalProjectLayers(layer);

    nodusMapPanel.getLayerHandler().removeAll();
    nodusMapPanel.getLayerHandler().setLayers(new Layer[0]);

    // Enable some menu items and dispose/remove project plugins menus and instances
    nodusMapPanel.removeProjectPlugins();
    nodusMapPanel.clearStoredObjects();
    nodusMapPanel.enableMenus(false);

    layerIds.clear();

    ProjectLocker.releaseLock();
    stopJdbcKeepAlive();
    isOpen = false;

    // Close the log file for this project
    closeLoggerHandler();

    nodusMapPanel.restoreClosedProjectMap(initialScale, initialCenterPoint);

    projectProperties.clear();
    projectProperties = null;

    disposeProjectObjectGraph();
    return true;
  }

  /** Restores the UI state after close() and runs any queued close-completion callbacks. */
  private void finishCloseUi(boolean projectClosed) {
    closeInProgress = false;
    nodusMapPanel.enableMenus(!projectClosed);
    nodusMapPanel.setFileMenuBusy(false);
    nodusMapPanel.setBusy(false);
    nodusMapPanel.restoreMainFrameFocus();
    if (projectClosed || !isOpen) {
      // This NodusProject instance is reused when another project is opened.
      // The previous registry cannot accept actions after closeAsync() has run.
      projectCleanup = new ProjectCleanupRegistry();
      runCloseCompletionCallbacks();
    } else {
      // Do not open another project or exit after an unsuccessful save/close.
      closeCompletionCallbacks.clear();
    }
  }

  /** Runs callbacks that were waiting for the project close sequence to finish. */
  private void runCloseCompletionCallbacks() {
    if (closeCompletionCallbacks.isEmpty()) {
      return;
    }

    List<Runnable> callbacks = new LinkedList<>(closeCompletionCallbacks);
    closeCompletionCallbacks.clear();

    for (Runnable callback : callbacks) {
      try {
        callback.run();
      } catch (RuntimeException e) {
        e.printStackTrace();
      }
    }
  }

  /** Saves and releases the lines and services handler. */
  private void closeServiceHandler() {
    if (serviceHandler != null) {
      if (jdbcConnectionLost) {
        serviceHandler.dispose();
      } else {
        serviceHandler.close();
      }
      serviceHandler = null;
    }
  }

  /** Closes and deregisters the project logger handler, if any. */
  private void closeLoggerHandler() {
    if (loggerHandler == null) {
      return;
    }

    try {
      loggerHandler.flush();
    } finally {
      loggerHandler.close();
      Nodus.nodusLogger.removeHandler(loggerHandler);
      loggerHandler = null;
    }
  }

  /** Closes the project JDBC connection during failed project opening. */
  private void closeJdbcConnectionAfterFailedOpen() {
    stopJdbcKeepAlive();
    if (jdbcConnection == null) {
      JDBCUtils.setConnection(null);
      return;
    }

    try {
      jdbcConnection.close();
    } catch (SQLException e) {
      e.printStackTrace();
    } finally {
      JDBCUtils.setConnection(null);
      jdbcConnection = null;
    }
  }

  /**
   * Releases project-scoped resources allocated before a project has fully opened.
   *
   * <p>This is deliberately separate from {@link #close()} because {@code close()} only runs when
   * {@link #isOpen} is already {@code true}. If project opening fails after project plugins have
   * been loaded, their class loaders must still be closed.
   */
  private void cleanupFailedProjectOpen() {
    CompletableFuture<Void> cleanup = projectCleanup.closeAsync();
    if (cleanup.isDone()) {
      if (cleanup.isCompletedExceptionally()) {
        cleanup.whenComplete((unused, failure) -> logProjectCleanupFailure(failure));
      }
      finishFailedProjectOpenCleanup();
    } else {
      cleanup.whenComplete(
          (unused, failure) -> {
            logProjectCleanupFailure(failure);
            SwingUtilities.invokeLater(this::finishFailedProjectOpenCleanup);
          });
    }
  }

  /** Releases project state after registered resources have stopped. */
  private void finishFailedProjectOpenCleanup() {
    stopJdbcKeepAlive();
    stopShapeIntegrityTester();
    closeServiceHandler();

    /*
     * Project plugins are loaded before the database and layers are ready. If opening fails,
     * NodusMapPanel.removeProjectPlugins() disposes their instances, removes their menu items,
     * and closes their project-scoped plugin class loaders.
     */
    nodusMapPanel.removeProjectPlugins();

    /* Modal split methods are project-scoped too. This is safe even if none were loaded yet. */
    ModalSplitMethodsLoader.disposeAvailableModalSplitMethods();

    closeLoggerHandler();
    closeJdbcConnectionAfterFailedOpen();
    shutdownLocalDatabaseServer();

    LayerHandler handler = nodusMapPanel.getLayerHandler();
    if (handler != null) {
      Layer[] layers = handler.getLayers();
      disposeAdditionalProjectLayers(layers);
      for (Layer layer : layers) {
        if (!isApplicationManagedLayer(layer)) {
          layer.setRemovable(true);
        }
      }
      handler.removeAll();
      handler.setLayers(new Layer[0]);
    }
    disposeProjectObjectGraph();
    if (nodusMapPanel.getNodusDrawingTool() != null) {
      nodusMapPanel.getNodusDrawingTool().setNodusLayers(null, null);
    }
    layerIds.clear();
    isOpen = false;

    ProjectLocker.releaseLock();
    projectCleanup = new ProjectCleanupRegistry();
    nodusMapPanel.restoreClosedProjectMap(initialScale, initialCenterPoint);
    nodusMapPanel.setFileMenuBusy(false);
    nodusMapPanel.setBusy(false);
  }

  /**
   * Disposes project-owned layers that are removed from the {@link LayerHandler} but are not
   * disposed through {@link #disposeProjectObjectGraph()}.
   *
   * <p>The node, link, labels, and legend layers are intentionally skipped here because they
   * still hold state used while the project close sequence saves settings, and they are disposed in
   * a controlled order by {@code disposeProjectObjectGraph()}. The application-level political
   * boundaries layer is also skipped because it is managed by {@link NodusMapPanel}.
   *
   * @param layers the layer snapshot to inspect before it is removed from the {@code LayerHandler}
   */
  private void disposeAdditionalProjectLayers(Layer[] layers) {
    if (layers == null) {
      return;
    }

    for (Layer layer : layers) {
      if (layer == null || isDisposedElsewhere(layer) || isApplicationManagedLayer(layer)) {
        continue;
      }

      try {
        Container palette = layer.getPalette();
        if (palette != null) {
          palette.setVisible(false);
        }

        layer.dispose();
      } catch (Exception ex) {
        ex.printStackTrace();
      }
    }
  }

  /** Returns true when the layer is disposed later by {@link #disposeProjectObjectGraph()}. */
  private boolean isDisposedElsewhere(Layer layer) {
    return layer == labelsLayer
        || layer == legendLayer
        || containsLayer(nodeLayers, layer)
        || containsLayer(linkLayers, layer);
  }

  /** Returns true when the layer is owned by the application rather than by the open project. */
  private boolean isApplicationManagedLayer(Layer layer) {
    return "com.bbn.openmap.layer.shape.PoliticalBoundariesLayer"
        .equals(layer.getClass().getName());
  }

  /** Returns true when {@code layer} is present in the given Nodus ESRI layer array. */
  private boolean containsLayer(NodusEsriLayer[] layers, Layer layer) {
    if (layers == null) {
      return false;
    }

    for (NodusEsriLayer candidate : layers) {
      if (candidate == layer) {
        return true;
      }
    }

    return false;
  }

  /** Releases project-specific object graphs after all project state has been saved. */
  private void disposeProjectObjectGraph() {
    ModalSplitMethodsLoader.disposeAvailableModalSplitMethods();
    approvedProjectCode = null;
    if (stagedProjectPlugins != null) {
      try {
        stagedProjectPlugins.close();
      } catch (IOException e) {
        System.err.println("Unable to remove temporary project plugins: " + e.getMessage());
      } finally {
        stagedProjectPlugins = null;
      }
    }
    jdbcSettings = null;
    layerOperations.clearOpenMapLayers();
    disposeLocationHandlers(nodesLocationHandler);
    nodesLocationHandler = null;

    disposeLocationHandlers(linksLocationHandler);
    linksLocationHandler = null;

    disposeEsriLayers(nodeLayers);
    nodeLayers = null;

    disposeEsriLayers(linkLayers);
    linkLayers = null;

    if (labelsLayer != null) {
      labelsLayer.dispose();
      labelsLayer = null;
    }
    if (legendLayer != null) {
      legendLayer.dispose();
      legendLayer = null;
    }

    styles.clear();
    loggerHandler = null;
    databaseServer = null;
    projectResourceFileNameAndPath = null;
    openedProjectFile = null;
    installedDemo = null;
  }

  /** Calls dispose() on each location handler before the handler array is nulled. */
  private void disposeLocationHandlers(NodusLocationHandler[] handlers) {
    if (handlers == null) {
      return;
    }

    for (NodusLocationHandler handler : handlers) {
      if (handler != null) {
        handler.dispose();
      }
    }
  }

  /** Calls dispose() on each ESRI layer before the layer array is nulled. */
  private void disposeEsriLayers(NodusEsriLayer[] layers) {
    if (layers == null) {
      return;
    }

    for (NodusEsriLayer layer : layers) {
      if (layer != null) {
        layer.dispose();
      }
    }
  }

  /**
   * Returns the full path to the cost functions for the current scenario.
   *
   * @return Full path and file name
   */
  public String getCurrentCostFunctionsFileName() {

    int scenario = getCurrentScenario();
    String costFunctionsFileName = getLocalProperty(NodusC.PROP_COST_FUNCTIONS + scenario, null);

    if (costFunctionsFileName == null) {
      costFunctionsFileName = getLocalProperty(NodusC.PROP_COST_FUNCTIONS, null);
    }

    if (costFunctionsFileName == null) {
      costFunctionsFileName = getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.TYPE_COSTS;
    }

    return getLocalProperty(NodusC.PROP_PROJECT_DOTPATH) + costFunctionsFileName;
  }

  /**
   * Returns the ID of the current scenario.
   *
   * @return The ID of the current scenario.
   */
  public int getCurrentScenario() {
    return getLocalProperty(NodusC.PROP_SCENARIO, 0);
  }

  /**
   * Returns the node or link layer which pretty name or table name corresponds to the given name.
   *
   * @param name Pretty name or table name of the layer.
   * @return The corresponding layer or null if not found.
   */
  public NodusEsriLayer getLayer(String name) {
    return layerOperations.getLayer(name, nodeLayers, linkLayers);
  }

  /**
   * Returns the array of link layers of the project.
   *
   * @return NodusEsriLayer[]
   */
  public NodusEsriLayer[] getLinkLayers() {
    return linkLayers;
  }

  /**
   * Returns the SQL batch size for database writers. A positive project override takes precedence
   * over the global preference; missing or invalid values fall back to the next level, then 1000.
   *
   * @return A positive number of statements per SQL batch.
   */
  public int getSqlBatchSize() {
    int batchSize = getLocalProperty(NodusC.PROP_MAX_SQL_BATCH_SIZE, 0);
    if (batchSize > 0) {
      return batchSize;
    }
    NodusMapPanel panel = getNodusMapPanel();
    return panel == null ? NodusC.MAXBATCHSIZE : panel.getSqlBatchSize();
  }

  /**
   * Returns the value associated to a given key in the project's local properties.
   *
   * @param key The key of the property.
   * @return The value of the property associated to the given key.
   */
  public String getLocalProperty(String key) {
    return localProperties.getProperty(key);
  }

  /**
   * Returns the value associated to a given key in the projects local properties. A default value
   * is also passed as a parameter
   *
   * @param key The key of the property.
   * @param defValue The value returned if the property is not found.
   * @return The value of the property.
   */
  public boolean getLocalProperty(String key, boolean defValue) {
    return PropUtils.booleanFromProperties(localProperties, key, defValue);
  }

  /**
   * Returns the value associated to a given key in the project's local properties. A default value
   * is also passed as a parameter
   *
   * @param key The key of the property.
   * @param defValue The value returned if the property is not found.
   * @return The value of the property.
   */
  public double getLocalProperty(String key, double defValue) {
    return PropUtils.doubleFromProperties(localProperties, key, defValue);
  }

  /**
   * Returns the value associated to a given key in the project's local properties. A default value
   * is also passed as a parameter
   *
   * @param key The key of the property.
   * @param defValue The value returned if the property is not found.
   * @return The value of the property.
   */
  public float getLocalProperty(String key, float defValue) {
    return PropUtils.floatFromProperties(localProperties, key, defValue);
  }

  /**
   * Returns the value associated to a given key in the project's local properties. A default value
   * is also passed as a parameter
   *
   * @param key The key of the property.
   * @param defValue The value returned if the property is not found.
   * @return The value of the property.
   */
  public int getLocalProperty(String key, int defValue) {
    return PropUtils.intFromProperties(localProperties, key, defValue);
  }

  /**
   * Returns the value associated to a given key in the project's local properties. A default value
   * is also passed as a parameter
   *
   * @param key The key of the property.
   * @param defValue The value returned if the property is not found.
   * @return The value of the property.
   */
  public byte getLocalProperty(String key, byte defValue) {
    return (byte) PropUtils.intFromProperties(localProperties, key, defValue);
  }

  /**
   * Returns the value associated to a given key in the project's local properties. A default value
   * is also passed as a parameter
   *
   * @param key The key of the property.
   * @param defValue The value returned if the property is not found.
   * @return The value of the property.
   */
  public String getLocalProperty(String key, String defValue) {
    return localProperties.getProperty(key, defValue);
  }

  /**
   * Returns the location layer.
   *
   * @return The location layer.
   */
  public NodusLocationLayer getLocationLayer() {
    return labelsLayer;
  }

  /**
   * Returns the open project's legend and scale layer.
   *
   * @return the legend layer, or {@code null} if a project has yet to load it
   */
  public LegendLayer getLegendLayer() {
    return legendLayer;
  }

  /**
   * Returns the main frame of the application.
   *
   * @return The application main frame.
   */
  public Frame getMainFrame() {
    return nodusMapPanel.getMainFrame();
  }

  /**
   * Returns the JDBC connection to the database associated to this project.
   *
   * @return The JDBC connection used by the project.
   */
  public Connection getMainJDBCConnection() {
    try {
      if (isOpen && !isMainConnectionHealthy()) {
        // Returning the original connection preserves existing JDBC references. The caller's
        // operation will fail, but it cannot silently run in a fresh, empty transaction.
        return jdbcConnection;
      }
      if (jdbcConnection == null || jdbcConnection.isClosed()) {
        ProjectJdbcConnection settings = jdbcSettings;
        if (settings == null || closeInProgress) {
          return null;
        }
        jdbcConnection = settings.connect();
        JDBCUtils.setConnection(jdbcConnection);
      }
    } catch (SQLException ex) {
      showProjectOpenErrorDialog(ex.getMessage() == null ? ex.toString() : ex.getMessage());

      return null;
    }

    return jdbcConnection;
  }

  /**
   * Opens a caller-owned connection using the JDBC settings validated during project opening.
   *
   * <p>The connection uses the selected driver, URL, account and resolved password for this project
   * opening. Set any catalog or schema required by the operation, and close the connection when
   * finished.
   *
   * @return the independent connection, with the driver's transaction defaults
   * @throws SQLException if the project has no validated connection settings or connection fails
   */
  public Connection openSecondaryJdbcConnection() throws SQLException {
    ProjectJdbcConnection settings = jdbcSettings;
    if (settings == null) {
      throw new SQLException("No validated project database connection settings.");
    }
    return settings.connectWithDriverDefaults();
  }

  /** Checks the actual server session, not just the local JDBC closed flag. */
  private boolean isMainConnectionHealthy() {
    if (!isOpen || !monitorMainConnection) {
      return true;
    }
    if (jdbcConnectionLost) {
      return false;
    }
    try {
      Connection connection = jdbcConnection;
      if (connection != null) {
        // A MariaDB ping can interfere with a streamed result set on the same connection.
        synchronized (connection) {
          if (!isOpen || !monitorMainConnection || connection != jdbcConnection) {
            return true;
          }
          if (jdbcConnectionLost) {
            return false;
          }
          if (connection.isValid(2)) {
            return true;
          }
        }
      }
    } catch (SQLException failure) {
      Logger.getLogger(NodusProject.class.getName())
          .log(Level.WARNING, "Project JDBC connection is lost", failure);
    }
    markJdbcConnectionLost();
    return false;
  }

  /**
   * Checks whether layer files can safely be saved. A failed connection check marks the project
   * connection as lost and starts its cleanup.
   *
   * @return true when there is no lost active project database session
   */
  public boolean canSaveNetworkEdits() {
    return isMainConnectionHealthy();
  }

  private synchronized void markJdbcConnectionLost() {
    if (jdbcConnectionLost) {
      return;
    }
    jdbcConnectionLost = true;
    stopJdbcKeepAlive();
    projectCleanup.closeAsync();
    if (SwingUtilities.isEventDispatchThread()) {
      showJdbcConnectionLostWarning();
    } else {
      SwingUtilities.invokeLater(
          () -> {
            if (jdbcConnectionLost) {
              showJdbcConnectionLostWarning();
            }
          });
    }
  }

  /** Shown once per lost project session; may be overridden by headless tests. */
  void showJdbcConnectionLostWarning() {
    JOptionPane.showMessageDialog(
        nodusMapPanel,
        i18n.get(
            NodusProject.class,
            "Connection_lost",
            "Database connection lost. Unsaved network and service edits will be discarded.\n"
                + "Close this project, then reopen it with Re-import checked to synchronize "
                + "the DBF files and database."),
        NodusC.APPNAME,
        JOptionPane.ERROR_MESSAGE);
  }

  private synchronized void startJdbcKeepAlive() {
    if (!monitorMainConnection) {
      return;
    }
    stopJdbcKeepAlive();
    jdbcKeepAliveTimer = new Timer("Nodus-JdbcKeepAlive", true);
    jdbcKeepAliveTimer.schedule(
        new TimerTask() {
          @Override
          public void run() {
            if (!closeInProgress) {
              isMainConnectionHealthy();
            }
          }
        },
        60_000,
        60_000);
  }

  private synchronized void stopJdbcKeepAlive() {
    if (jdbcKeepAliveTimer != null) {
      jdbcKeepAliveTimer.cancel();
      jdbcKeepAliveTimer = null;
    }
  }

  /**
   * Returns the number of styles of a given OMGraphic type (node or link).
   *
   * @param omg An OMGraphic.
   * @return The ID of its style.
   */
  public int getNbStyles(OMGraphic omg) {
    return styles.getNbStyles(omg);
  }

  /**
   * Get a new unique ID for a new link.
   *
   * @return new link ID
   */
  public int getNewLinkId() {
    return layerIds.getNewId(nodusMapPanel, linkLayers);
  }

  /**
   * Get a new unique ID for a new node.
   *
   * @return new node ID
   */
  public int getNewNodeId() {
    return layerIds.getNewId(nodusMapPanel, nodeLayers);
  }

  /**
   * Returns the array of node layers.
   *
   * @return NodusEsriLayer[]
   */
  public NodusEsriLayer[] getNodeLayers() {
    return nodeLayers;
  }

  /**
   * Returns the Nodus map panel.
   *
   * @return The MapPanel of the main frame.
   */
  public NodusMapPanel getNodusMapPanel() {
    return nodusMapPanel;
  }

  /**
   * Returns an hashmap that contains the ID's of the links that are found in the Nodus compatible
   * layers, not loaded in the project.
   *
   * @return The hashmap of "other" links.
   */
  public HashMap<Integer, Integer> getOtherLinkNumbers() {
    return layerIds.getOtherLinkNumbers();
  }

  /**
   * Returns an hashmap that contains the ID's of the nodes that are found in the Nodus compatible
   * layers, not loaded in the project.
   *
   * @return The hashmap of "other" nodes.
   */
  public HashMap<Integer, Integer> getOtherNodeNumbers() {
    return layerIds.getOtherNodeNumbers();
  }

  /**
   * Returns the file name of the project.
   *
   * @return The file name of the project, or null if no project is loaded
   */
  public String getName() {
    if (isOpen()) {
      return getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.TYPE_NODUS;
    } else {
      return null;
    }
  }

  /**
   * Returns the value associated to a given key in the project's properties.
   *
   * @param key Key of the property.
   * @return the property value, or null if the property or project is unavailable
   */
  public String getProperty(String key) {
    return projectProperties == null ? null : projectProperties.getProperty(key);
  }

  /**
   * Returns the lines and services handler.
   *
   * @return The ServiceHandler.
   */
  public ServiceHandler getServiceHandler() {
    return serviceHandler;
  }

  /**
   * Returns the drawing attributed (embedded in a NodusOMGraphic) associated to a given index. The
   * OMGraphic that is passed as parameter is used to determine if the index is related to nodes or
   * links.
   *
   * @param omg A real node or link.
   * @param index The index of the style.
   * @return A NodusOMGraphic representing a style.
   */
  public NodusOMGraphic getStyle(OMGraphic omg, int index) {
    return styles.getStyle(omg, index);
  }

  /**
   * Loads the styles used to render real nodes and links.
   *
   * @return The loaded properties or null on error
   */
  public Properties getStyleProperties() {
    return styles.getStyleProperties(localProperties);
  }

  /** Returns the tokenized values of a whitespace-separated project property, or an empty list. */
  private List<String> getTokenizedProjectProperty(String propertyName, String legacyPropertyName) {
    String tablesToImport = projectProperties.getProperty(propertyName, null);

    if (tablesToImport == null) {
      tablesToImport = projectProperties.getProperty(legacyPropertyName, null);
    }

    List<String> values = new LinkedList<>();
    if (tablesToImport == null) {
      return values;
    }

    StringTokenizer st = new StringTokenizer(tablesToImport);
    while (st.hasMoreTokens()) {
      values.add(st.nextToken());
    }

    return values;
  }

  /** Runs a project-opening task off the EDT and resumes the open sequence on the EDT. */
  private void runProjectOpenTask(String threadName, Runnable task, Runnable onSuccess) {
    SwingWorker<Void, Void> worker =
        new SwingWorker<Void, Void>() {
          @Override
          protected Void doInBackground() {
            String originalName = Thread.currentThread().getName();
            try {
              Thread.currentThread().setName(threadName);
              task.run();
              return null;
            } finally {
              Thread.currentThread().setName(originalName);
            }
          }

          @Override
          protected void done() {
            try {
              get();
              onSuccess.run();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              cleanupFailedProjectOpen();
            } catch (ExecutionException | RuntimeException e) {
              Throwable cause =
                  e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
              try {
                reportProjectOpenError(cause);
              } finally {
                cleanupFailedProjectOpen();
              }
            }
          }
        };

    worker.execute();
  }

  /** Displays a loading failure; package visibility permits headless workflow tests. */
  void reportProjectOpenError(Throwable cause) {
    if (!(cause instanceof LayerAttributeException)) {
      cause.printStackTrace();
    }
    showProjectOpenErrorDialog(cause.getMessage() == null ? cause.toString() : cause.getMessage());
  }

  /** Presents the error on the opening worker's EDT completion path. */
  void showProjectOpenErrorDialog(String message) {
    JOptionPane.showMessageDialog(
        nodusMapPanel, message, NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);
  }

  /** Imports additional DBF tables one by one without blocking the EDT. */
  private void importDBFTablesAsync(List<String> tableNames, int index, Runnable onDone) {
    if (index >= tableNames.size()) {
      onDone.run();
      return;
    }

    String currentTable = tableNames.get(index);
    if (JDBCUtils.tableExists(currentTable)) {
      importDBFTablesAsync(tableNames, index + 1, onDone);
      return;
    }

    nodusMapPanel.setText(
        MessageFormat.format(
            i18n.get(NodusProject.class, "Importing", "Importing \"{0}\" in database"),
            currentTable));

    runProjectOpenTask(
        "Nodus-Project-ImportDBF",
        () -> ImportDBF.importTable(this, currentTable),
        () -> importDBFTablesAsync(tableNames, index + 1, onDone));
  }

  /** Validates layer files before allocating the project database and layer objects. */
  boolean validateProjectFiles(Properties properties) {
    return ProjectFilesTools.isValidProject(
        properties, nodusMapPanel, this::showProjectOpenErrorDialog);
  }

  /** Loads node layers one by one without relying on a nested event loop. */
  private void loadNodeLayersAsync(
      List<String> nodeLayerNames, List<String> linkLayerNames, int index, int layerPosition) {
    if (index >= nodeLayerNames.size()) {
      loadLinkLayersAsync(linkLayerNames, 0, layerPosition);
      return;
    }

    String currentName = nodeLayerNames.get(index);
    String key = currentName + NodusC.PROP_NAME;
    localProperties.setProperty(key, currentName);

    if (reImportCheckBox.isSelected()) {
      JDBCUtils.dropTable(currentName);
    }

    if (isDbfModified(currentName)) {
      JDBCUtils.dropTable(currentName);
    }

    String prettyName =
        projectProperties.getProperty(currentName + NodusC.PROP_PRETTY_NAME, currentName);
    projectProperties.setProperty(currentName + NodusC.PROP_PRETTY_NAME, prettyName);

    nodeLayers[index] = new NodusEsriLayer();
    nodeLayers[index].setName(prettyName);

    NodusEsriLayer layer = nodeLayers[index];
    runProjectOpenTask(
        "Nodus-Project-LoadNodeLayer",
        () -> layer.setProject(this, currentName),
        () -> {
          nodesLocationHandler[index] = new NodusLocationHandler(layer);
          nodesLocationHandler[index].setProperties(currentName, localProperties);
          nodesLocationHandler[index].setLayer(labelsLayer);
          layer.setLocationHandler(nodesLocationHandler[index]);
          layer.doPrepare();

          nodusMapPanel.getLayerHandler().addLayer(layer, layerPosition);

          boolean visible = getLocalProperty(layer.getTableName() + NodusC.PROP_VISIBLE, true);
          nodesLocationHandler[index].setVisible(visible);
          layer.setVisible(visible);

          loadNodeLayersAsync(nodeLayerNames, linkLayerNames, index + 1, layerPosition + 1);
        });
  }

  /** Loads link layers one by one without relying on a nested event loop. */
  private void loadLinkLayersAsync(List<String> linkLayerNames, int index, int layerPosition) {
    if (index >= linkLayerNames.size()) {
      List<String> tablesToImport =
          getTokenizedProjectProperty(NodusC.PROP_IMPORT_TABLES, "importTables");
      importDBFTablesAsync(
          tablesToImport,
          0,
          () ->
              runProjectOpenTask(
                  "Nodus-Project-LoadOtherLayers",
                  () -> layerIds.loadOtherLayersObjectNumbers(nodeLayers, linkLayers),
                  () -> finishProjectOpen(layerPosition)));
      return;
    }

    String currentLayerName = linkLayerNames.get(index);
    String key = currentLayerName + NodusC.PROP_NAME;
    localProperties.setProperty(key, currentLayerName);

    if (reImportCheckBox.isSelected()) {
      JDBCUtils.dropTable(currentLayerName);
    }

    if (isDbfModified(currentLayerName)) {
      JDBCUtils.dropTable(currentLayerName);
    }

    String prettyName =
        projectProperties.getProperty(currentLayerName + NodusC.PROP_PRETTY_NAME, currentLayerName);
    projectProperties.setProperty(currentLayerName + NodusC.PROP_PRETTY_NAME, prettyName);

    linkLayers[index] = new NodusEsriLayer();
    linkLayers[index].setName(prettyName);

    NodusEsriLayer layer = linkLayers[index];
    runProjectOpenTask(
        "Nodus-Project-LoadLinkLayer",
        () -> layer.setProject(this, currentLayerName),
        () -> {
          linksLocationHandler[index] = new NodusLocationHandler(layer);
          linksLocationHandler[index].setProperties(currentLayerName, localProperties);
          linksLocationHandler[index].setLayer(labelsLayer);
          layer.setLocationHandler(linksLocationHandler[index]);
          layer.doPrepare();

          nodusMapPanel.getLayerHandler().addLayer(layer, layerPosition);

          boolean visible = getLocalProperty(layer.getTableName() + NodusC.PROP_VISIBLE, true);
          linksLocationHandler[index].setVisible(visible);
          layer.setVisible(visible);

          loadLinkLayersAsync(linkLayerNames, index + 1, layerPosition + 1);
        });
  }

  /** Completes project opening on the EDT after the asynchronous loading steps finish. */
  private void finishProjectOpen(int layerPosition) {
    nodusMapPanel.getNodusDrawingTool().setNodusLayers(nodeLayers, linkLayers);

    if (nodeLayers.length > 0) {
      labelsLayer.addLocationHandler(nodesLocationHandler, linksLocationHandler);
      labelsLayer.setDeclutterMatrix(new DeclutterMatrix());
      boolean visible = this.getLocalProperty(labelsLayer.getName() + NodusC.PROP_VISIBLE, true);
      labelsLayer.setVisible(visible);
      nodusMapPanel.getLayerHandler().addLayer(labelsLayer, layerPosition++);
      labelsLayer.reloadData();
      labelsLayer.doPrepare();
    }

    NodusDrawingToolLayer drawingToolLayer = new NodusDrawingToolLayer();
    Properties drawingLayerProperties = new Properties();
    drawingLayerProperties.setProperty("DrawingLayer.prettyName", "Drawing layer");
    drawingToolLayer.setProperties("DrawingLayer", drawingLayerProperties);
    drawingToolLayer.setDrawingTool(nodusMapPanel.getNodusDrawingTool());
    nodusMapPanel.getLayerHandler().addLayer(drawingToolLayer);

    nodusMapPanel.getNodusDrawingToolLauncher().findAndInit(drawingToolLayer);
    nodusMapPanel.getNodusDrawingToolLauncher().setCurrentRequestor(drawingToolLayer.getName());

    stopShapeIntegrityTester();
    shapeIntegrityTester = new ShapeIntegrityTester(this);

    String name = projectProperties.getProperty(NodusC.PROP_OPENMAP_LAYERS, null);
    if (name != null) {
      Properties props = new Properties();
      try {
        Path companion = Path.of(localProperties.getProperty(NodusC.PROP_PROJECT_DOTPATH),
            name + NodusC.TYPE_OPENMAP);
        InputStream verified = installedDemo == null ? null : installedDemo.openMap(companion);
        try (InputStream inputStream = verified == null ? Files.newInputStream(companion)
            : verified) {
          props.load(inputStream);
        }
        addOpenMapLayers(props, verified != null);
      } catch (IOException | IllegalArgumentException ex) {
        Logger.getLogger(NodusProject.class.getName())
            .log(Level.WARNING, "Could not read the project's OpenMap layer settings", ex);
      }
    }

    legendLayer = new LegendLayer(nodusMapPanel::getRenderingScaleThreshold);
    legendLayer.setNetwork(linkLayers, nodeLayers, projectProperties, styles::getNodeStyleName);
    legendLayer.restoreSettings(localProperties);
    nodusMapPanel.getLayerHandler().addLayer(legendLayer, 0);

    Layer[] layer = nodusMapPanel.getLayerHandler().getLayers();
    String layerOrder = localProperties.getProperty(NodusC.PROP_MAP_ORDER, "");

    StringTokenizer st = new StringTokenizer(layerOrder, ",");
    int position = List.of(layerOrder.split(",")).contains(legendLayer.getName()) ? 0 : 1;
    while (st.hasMoreTokens()) {
      String currentLayer = st.nextToken();

      for (Layer element : layer) {
        if (element.getName().equals(currentLayer)) {
          try {
            nodusMapPanel.getLayerHandler().moveLayer(element, position);
            position++;
          } catch (Exception e) {
            // Layer list could be corrupted
          }
        }
      }
    }

    setDefaultPreferences();
    nodusMapPanel.setRenderingScaleThreshold(
        getLocalProperty(NodusC.PROP_RENDERING_SCALE_THRESHOLD, (float) -1));
    NodeRulesReader.fixExclusionTableIfNeeded(this);
    serviceHandler = createServiceHandler();
    ModalSplitMethodsLoader modalMethods =
        ModalSplitMethodsLoader.forProjectOpen(this, stagedProjectPlugins);
    if (stagedProjectPlugins != null) {
      // Modal JAR migration must finish before a general plugin loader can cache the old classes.
      nodusMapPanel.loadPlugins(
          stagedProjectPlugins.directory().getPath(), true, modalMethods.getSkippedPluginJars());
    }
    runProjectLifecycleScriptAsync(
        true, false, () -> checkStorageEnginesBeforeOpening(this::completeProjectOpenUi));
  }

  /** Checks once per opening, off the EDT, after imports and the project hook have finished. */
  void checkStorageEnginesBeforeOpening(Runnable onDone) {
    if (jdbcConnection == null || closeInProgress) {
      return;
    }
    if (!monitorMainConnection || storageEnginesChecked) {
      onDone.run();
      return;
    }
    storageEnginesChecked = true;
    final Connection connection = jdbcConnection;
    final long generation = storageEngineCheckGeneration;
    AtomicReference<String> warning = new AtomicReference<>();
    runProjectOpenTask(
        "Nodus-Storage-Engine-Check",
        () -> {
          try {
            MySqlStorageEngines.Inspection inspection = MySqlStorageEngines.inspect(connection);
            if (inspection.requiresWarning()) {
              warning.set(storageEngineWarningMessage(inspection));
            }
          } catch (SQLException failure) {
            Logger.getLogger(NodusProject.class.getName())
                .log(Level.WARNING, "Could not inspect database storage engines", failure);
            warning.set(
                i18n.get(
                    NodusProject.class,
                    "Storage_engine_check_failed",
                    "Nodus could not verify transaction support for this project's database "
                        + "tables. Recovery after failed writes could not be checked."));
          }
        },
        () -> {
          if (generation != storageEngineCheckGeneration || connection != jdbcConnection) {
            return;
          }
          if (warning.get() != null
              && getLocalProperty(NodusC.PROP_SHOW_STORAGE_ENGINE_WARNING, true)) {
            showStorageEngineWarning(warning.get());
          }
          if (generation == storageEngineCheckGeneration && connection == jdbcConnection) {
            onDone.run();
          }
        });
  }

  /** Describes per-table limitations without claiming that all database operations are atomic. */
  private String storageEngineWarningMessage(MySqlStorageEngines.Inspection inspection) {
    List<String> paragraphs = new LinkedList<>();
    if (!inspection.getNonTransactionalTables().isEmpty()) {
      paragraphs.add(
          MessageFormat.format(
              i18n.get(
                  NodusProject.class,
                  "Non_transactional_tables",
                  "The project database contains {0} table(s) without transaction support "
                      + "({1})."),
              inspection.getNonTransactionalTables().size(),
              String.join(", ", inspection.getNonTransactionalEngines())));
    }
    if (inspection.isDefaultNonTransactional()) {
      paragraphs.add(
          MessageFormat.format(
              i18n.get(
                  NodusProject.class,
                  "Non_transactional_default",
                  "New tables use {0}, which does not support transactions."),
              inspection.getDefaultEngine()));
    }
    if (inspection.hasUnverifiedEngines()) {
      paragraphs.add(
          i18n.get(
              NodusProject.class,
              "Unverified_storage_engines",
              "Transaction support could not be verified for some tables or the default engine."));
    }
    paragraphs.add(
        i18n.get(
            NodusProject.class,
            "Non_transactional_recovery",
            "Changes to nontransactional tables cannot be rolled back.\n"
                + "Failed or canceled operations may leave partial database changes.\n\n"
                + "InnoDB is recommended. Existing tables have not been converted."));
    return String.join("\n\n", paragraphs);
  }

  /** Offers per-project suppression saved with the other project-local settings. */
  void showStorageEngineWarning(String message) {
    final Properties settings = localProperties;
    final Connection connection = jdbcConnection;
    final long generation = storageEngineCheckGeneration;
    JCheckBox doNotShowAgain =
        new JCheckBox(
            i18n.get(
                NodusProject.class,
                "Do_not_show_storage_engine_warning_again",
                "Do not show this warning again"));
    presentStorageEngineWarning(message, doNotShowAgain);
    if (doNotShowAgain.isSelected()
        && settings != null
        && settings == localProperties
        && connection == jdbcConnection
        && generation == storageEngineCheckGeneration) {
      setLocalProperty(NodusC.PROP_SHOW_STORAGE_ENGINE_WARNING, false);
    }
  }

  /** Displays the warning and opt-out control; tests replace only the native dialog. */
  void presentStorageEngineWarning(String message, JCheckBox doNotShowAgain) {
    final JButton ok = new JButton(UIManager.getString("OptionPane.okButtonText"));
    doNotShowAgain.setBorder(BorderFactory.createEmptyBorder());
    doNotShowAgain.setMargin(new Insets(0, 0, 0, 0));
    JPanel actions = new JPanel(new BorderLayout(24, 0));
    actions.setOpaque(false);
    actions.setBorder(BorderFactory.createEmptyBorder(16, 0, 0, 0));
    actions.add(doNotShowAgain, BorderLayout.LINE_START);
    actions.add(ok, BorderLayout.LINE_END);
    // Keeping the action row in the message column aligns it with the warning text.
    JOptionPane pane =
        new JOptionPane(
            new Object[] {message, actions},
            JOptionPane.WARNING_MESSAGE,
            JOptionPane.DEFAULT_OPTION,
            null,
            new Object[0]);
    ok.addActionListener(event -> pane.setValue(JOptionPane.OK_OPTION));
    JDialog dialog = pane.createDialog(nodusMapPanel, NodusC.APPNAME);
    try {
      dialog.getRootPane().setDefaultButton(ok);
      SwingUtilities.invokeLater(ok::requestFocusInWindow);
      dialog.setVisible(true);
    } finally {
      dialog.dispose();
    }
  }

  /** Creates the service data handler and its desktop editor. */
  ServiceHandler createServiceHandler() {
    return new ServiceHandler(this);
  }

  /** Finalizes the project-open UI state once the optional Groovy hook has completed. */
  private void completeProjectOpenUi() {

    isOpen = true;
    startJdbcKeepAlive();
    nodusMapPanel.getNodusLayersPanel().enableButtons(true);

    String mouseModeId = getLocalProperty(NodusC.PROP_ACTIVE_MOUSE_MODE, SelectMouseMode.modeID);
    getNodusMapPanel().setActiveMouseMode(mouseModeId);
    getNodusMapPanel().resetText();
    getNodusMapPanel().updateScenarioComboBox(true);
    nodusMapPanel.rememberRecentProject(projectResourceFileNameAndPath);
    getNodusMapPanel().enableMenus(true);
    getNodusMapPanel().setFileMenuBusy(false);
    getNodusMapPanel().restoreMainFrameFocus();

    nodusMapPanel.setBusy(false);
  }

  /** Runs the project Groovy hook asynchronously and resumes the workflow on the EDT. */
  private void runProjectLifecycleScriptAsync(
      boolean openProjectFlag, boolean closeProjectFlag, Runnable onDone) {
    if (approvedProjectCode == null || !approvedProjectCode.hasHook()) {
      onDone.run();
      return;
    }

    final ScriptRunner scriptRunner;
    try {
      scriptRunner = approvedProjectCode.hookRunner();
    } catch (IOException e) {
      showProjectCodeWarning(e);
      onDone.run();
      return;
    }
    scriptRunner.setVariable("nodusMapPanel", nodusMapPanel);
    scriptRunner.setVariable("openProject", openProjectFlag);
    scriptRunner.setVariable("closeProject", closeProjectFlag);
    scriptRunner.runAsync(true, success -> onDone.run());
  }

  /**
   * Runs the verified post-assignment script for this opening when approved.
   *
   * @param name script selected in the assignment settings
   * @return whether the script succeeded or was skipped
   */
  public boolean runApprovedAssignmentScript(String name) {
    ProjectCode approved = approvedProjectCode;
    if (approved == null) {
      return true;
    }
    try {
      ScriptRunner runner = approved.assignmentRunner(name);
      if (runner == null) {
        showProjectCodeWarning(new IOException("Reopen the project to approve this script."));
        return true;
      }
      runner.setVariable("nodusMapPanel", getNodusMapPanel());
      return runner.run(false);
    } catch (IOException e) {
      showProjectCodeWarning(e);
      return true;
    }
  }

  /**
   * Tests if the .dbf file associated to a layer was modified since its last import in the
   * database.
   *
   * @param layerName The name of shapefile containing the layer.
   * @return False if not changed or never loaded before.
   */
  private boolean isDbfModified(String layerName) {

    String key = layerName + NodusC.PROP_DOTLASTMODIFIED;
    String value = getLocalProperty(key, null);

    if (value == null) {
      return false;
    }

    File f = new File(getLocalProperty(NodusC.PROP_PROJECT_DOTPATH) + layerName + NodusC.TYPE_DBF);

    long storedLastModified;

    try {
      storedLastModified = Long.parseLong(value);
    } catch (NumberFormatException e) {
      // The value stored in the .local file is invalid.
      // Consider the DBF as modified so it can be refreshed/reprocessed.
      return true;
    }

    return f.lastModified() != storedLastModified;
  }

  /**
   * Returns true if any node or link layer is dirty (modified).
   *
   * @return True if at least one layer was modified.
   */
  public boolean isDirty() {
    return layerOperations.isDirty(nodeLayers, linkLayers);
  }

  /**
   * Returns the state of the project : open or not.
   *
   * @return True if the project is loaded.
   */
  public boolean isOpen() {
    return isOpen;
  }

  /** Returns the real file path of a fully loaded project when it could be resolved. */
  Path openedProjectFile() {
    return isOpen() ? openedProjectFile : null;
  }

  /**
   * Returns true if the ID's of the nodes or links of the "non project" layers found in the
   * project's directory are loaded.
   *
   * @return True if the ID's are loaded.
   */
  public boolean isOtherObjectsLoaded() {
    return layerIds.isOtherObjectsLoaded();
  }

  /**
   * Verifies that existing virtual-network result tables use a compatible persisted format.
   *
   * @return True if the tables are compatible.
   */
  private boolean isValidVirtualNetworkVersion() {

    /*
     * The test was perhaps already performed
     */
    int version = getLocalProperty(NodusC.PROP_VIRTUAL_NETWORK_VERSION, 0);
    if (version == NodusC.VIRTUAL_NETWORK_TABLE_FORMAT_VERSION) {
      return true;
    }

    for (int scenario = 0; scenario < NodusC.MAXSCENARIOS; scenario++) {

      // Get table name for scenario
      String tableName = getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_VNET;
      tableName = getLocalProperty(NodusC.PROP_VNET_TABLE, tableName) + scenario;
      tableName = JDBCUtils.getCompliantIdentifier(tableName);
      if (!JDBCUtils.tableExists(tableName)) {
        continue;
      }

      if (!JDBCUtils.hasField(tableName, NodusC.DBF_SERVICE1)) {
        // This is a version 2 virtual-network table.
        JOptionPane.showMessageDialog(
            null,
            "This project has virtual network version 2 tables.\nPlease upgrade to version "
                + NodusC.VIRTUAL_NETWORK_TABLE_FORMAT_VERSION
                + ".",
            NodusC.APPNAME,
            JOptionPane.ERROR_MESSAGE);
        return false;
      }

      if (!JDBCUtils.hasField(tableName, NodusC.DBF_TIME)) {
        // This is a version 3 virtual-network table.
        JOptionPane.showMessageDialog(
            null,
            "This project has virtual network version 3 tables.\nPlease upgrade to version "
                + NodusC.VIRTUAL_NETWORK_TABLE_FORMAT_VERSION
                + ".",
            NodusC.APPNAME,
            JOptionPane.ERROR_MESSAGE);
        return false;
      }

      /*
       * The table is OK
       */
      setLocalProperty(
          NodusC.PROP_VIRTUAL_NETWORK_VERSION, NodusC.VIRTUAL_NETWORK_TABLE_FORMAT_VERSION);
      return true;
    }

    /*
     * No virtual network table exist.
     */
    setLocalProperty(
        NodusC.PROP_VIRTUAL_NETWORK_VERSION, NodusC.VIRTUAL_NETWORK_TABLE_FORMAT_VERSION);
    return true;
  }

  /**
   * Loads the styles for a given type of objects. Prefix can be "node" or "link". The drawing
   * attributes are stored in "shape.properties". This file can be modified to add or remove styles
   * for nodes or links. If no such file is found in the project's directory, the default file,
   * provided in the Nodus 'data' dir will be used
   *
   * @param prefix "node" or "link".
   * @return An array of NodusOMGraphics containing the styles.
   */
  public NodusOMGraphic[] loadStyles(String prefix) {
    return styles.loadStyles(prefix);
  }

  /**
   * Opens a file chooser to select a project to open. Returns null if no project is selected. Else
   * the canonical path of the project's property file is returned.
   *
   * @return The path to the project or null if canceled or on error.
   */
  public String getProject() {
    // Find a project file (is a properties file with a .nodus extension)
    JFileChooser fileChooser =
        new JFileChooser(
            nodusMapPanel.getNodusProperties().getProperty(NodusC.PROP_LAST_PATH, "."));

    fileChooser.setFileFilter(
        new NodusFileFilter(
            NodusC.TYPE_NODUS, i18n.get(NodusProject.class, "Nodus_projects", "Nodus projects")));

    // Add checkbox to file chooser
    reImportCheckBox.setText(i18n.get(NodusProject.class, "Reimport", "Re-import"));
    reImportCheckBox.setOpaque(false);
    reImportCheckBox.setSelected(false);
    reImportCheckBox.setVerticalAlignment(SwingConstants.BOTTOM);

    fileChooser.setAccessory(reImportCheckBox);
    GUIUtils.installToolTips(this, fileChooser);

    int returnVal = fileChooser.showOpenDialog(null);

    if (returnVal == JFileChooser.APPROVE_OPTION) {
      try {
        return fileChooser.getSelectedFile().getCanonicalPath();
      } catch (IOException ex1) {
        ex1.printStackTrace();
      }
    }

    return null;
  }

  /**
   * Loads a project, which canonical file name is passed as parameter.
   *
   * @param projectName The canonical path to the Nodus project file.
   */
  public void openProject(String projectName) throws OutOfMemoryError {

    openedProjectFile = null;
    installedDemo = null;
    approvedProjectCode = null;
    jdbcSettings = null;
    NodusC.restoreApplicationSettings();
    storageEngineCheckGeneration++;
    storageEnginesChecked = false;
    jdbcConnectionLost = false;
    monitorMainConnection = false;
    projectResourceFileNameAndPath = projectName;

    // Save current view
    initialScale = getNodusMapPanel().getMapBean().getScale();
    initialCenterPoint = (LatLonPoint) getNodusMapPanel().getMapBean().getCenter();

    projectProperties = new CommentedProperties();

    try {
      installedDemo = InstalledDemo.verify(Path.of(projectName));
      try (InputStream inputStream = installedDemo == null
          ? new FileInputStream(projectResourceFileNameAndPath) : installedDemo.openProject()) {
        projectProperties.load(inputStream);
      }
    } catch (FileNotFoundException e) {
      // Nodus may not have access to some folders on Mac...
      if (System.getProperty("os.name").toLowerCase().startsWith("mac")) {
        String msg = e.getMessage().toLowerCase();
        if (msg.contains("operation not permitted")) {
          JOptionPane.showMessageDialog(
              null,
              MessageFormat.format(
                  i18n.get(
                      NodusProject.class,
                      "Operation_not_permitted",
                      "Cannot open {0}: operation not permitted"),
                  projectResourceFileNameAndPath),
              NodusC.APPNAME,
              JOptionPane.ERROR_MESSAGE);
          return;
        }
      }
      if (!Files.notExists(Path.of(projectResourceFileNameAndPath))) {
        projectProperties = null;
        reportProjectOpenError(e);
        return;
      }
      projectProperties = null;
    } catch (IOException | IllegalArgumentException e) {
      projectProperties = null;
      reportProjectOpenError(e);
      return;
    }

    if (projectProperties == null) { // File doesn't exist
      // Offer a template that can be completed with the required layers.
      int answer =
          JOptionPane.showConfirmDialog(
              nodusMapPanel,
              i18n.get(
                  NodusProject.class, "Create_new_empty_project?", "Create a project template?"),
              i18n.get(NodusProject.class, "Project_doesnt_exist", "Project doesn't exist"),
              JOptionPane.YES_NO_OPTION);

      if (answer == JOptionPane.YES_OPTION) {
        try {
          if (projectResourceFileNameAndPath.lastIndexOf(NodusC.TYPE_NODUS) == -1) {
            projectResourceFileNameAndPath += NodusC.TYPE_NODUS;
          }

          projectProperties = new CommentedProperties();
          projectProperties.setProperty(NodusC.PROP_NETWORK_NODES, "");
          projectProperties.setProperty(NodusC.PROP_NETWORK_LINKS, "");

          new PropertiesFileSave().save(Path.of(projectResourceFileNameAndPath), projectProperties);
        } catch (IOException e) {
          projectProperties = null;
          reportProjectOpenError(e);
          return;
        }
      } else {
        return;
      }
    }

    nodusMapPanel.setBusy(true);

    // Find out path and filename

    // Try to add the ".local" properties that contain previous saved values
    localProperties = new Properties();

    try (FileInputStream inputStream =
        new FileInputStream(projectResourceFileNameAndPath + NodusC.TYPE_LOCAL)) {
      localProperties.load(inputStream);
    } catch (IOException ex) {
      // Nothing to do. The .nodus.local is not mandatory.
    }

    // The .nodus file defines the network. A stale .local file must not supply layer lists.
    localProperties.remove(NodusC.PROP_NETWORK_NODES);
    localProperties.remove(NodusC.PROP_NETWORK_LINKS);

    // Merge the properties
    Enumeration<Object> keys = projectProperties.keys();
    while (keys.hasMoreElements()) {
      String key = (String) keys.nextElement();
      String value = projectProperties.getProperty(key);
      localProperties.setProperty(key, value);
    }

    File f = new File(projectResourceFileNameAndPath);
    File parent = f.getAbsoluteFile().getParentFile();
    String name = f.getName();
    String projectPath =
        (parent == null ? new File(".").getAbsoluteFile() : parent).getPath() + File.separator;

    localProperties.setProperty(NodusC.PROP_PROJECT_CANONICAL_NAME, projectResourceFileNameAndPath);
    localProperties.setProperty(NodusC.PROP_PROJECT_DOTPATH, projectPath);
    String projectDotName =
        name.endsWith(NodusC.TYPE_NODUS)
            ? name.substring(0, name.length() - NodusC.TYPE_NODUS.length())
            : name;
    localProperties.setProperty(NodusC.PROP_PROJECT_DOTNAME, projectDotName);
    // Try to lock this project
    if (!ProjectLocker.createLock(this)) {
      JOptionPane.showMessageDialog(
          null,
          i18n.get(NodusProject.class, "Project_already_open", "This project is already open"),
          NodusC.APPNAME,
          JOptionPane.ERROR_MESSAGE);
      nodusMapPanel.setBusy(false);
      return;
    }

    nodusMapPanel.setFileMenuBusy(true);
    try {
      openedProjectFile = f.toPath().toRealPath();
    } catch (IOException | SecurityException ex) {
      // The local F9 mapping requires a resolved path. The project can still be opened.
    }
    if (!prepareProjectCode(Path.of(projectResourceFileNameAndPath))) {
      cleanupFailedProjectOpen();
      return;
    }
    nodusMapPanel.getNodusProperties().setProperty(NodusC.PROP_LAST_PATH, projectPath);
    nodusMapPanel.getNodusProperties().setProperty(NodusC.PROP_LAST_PROJECT, name);

    // Test the validity of the dbf files in the project
    if (!validateProjectFiles(localProperties)) {
      cleanupFailedProjectOpen();
      return;
    }

    // Load styles from property file
    styles.initialize(this);

    // Open a connection to a JDBC compliant db manager

    // Trick used to avoid info log messages on stdout from HSQLDB
    System.setProperty("hsqldb.reconfig_logging", "false");
    Logger databaseLogger = Logger.getLogger("hsqldb.db");
    databaseLogger.setLevel(Level.WARNING);
    databaseLogger.setUseParentHandlers(false);

    // The project can select an embedded database by name or by its legacy numeric ID.
    String embeddedDbSetting = getLocalProperty(NodusC.PROP_EMBEDDED_DB, "").trim();
    int defaultEmbeddedDbms;
    if (embeddedDbSetting.equalsIgnoreCase("H2")) {
      defaultEmbeddedDbms = JDBCUtils.DB_H2;
    } else if (embeddedDbSetting.equalsIgnoreCase("HSQLDB")) {
      defaultEmbeddedDbms = JDBCUtils.DB_HSQLDB;
    } else {
      defaultEmbeddedDbms = getLocalProperty(NodusC.PROP_EMBEDDED_DB, -1);
    }
    if (defaultEmbeddedDbms == -1) {
      // Take system wide default embedded db
      String s =
          nodusMapPanel
              .getNodusProperties()
              .getProperty(NodusC.PROP_EMBEDDED_DB, "" + JDBCUtils.DB_HSQLDB);
      try {
        defaultEmbeddedDbms = Integer.parseInt(s);
      } catch (NumberFormatException e) {
        defaultEmbeddedDbms = JDBCUtils.DB_HSQLDB;
      }
      if (defaultEmbeddedDbms != JDBCUtils.DB_HSQLDB && defaultEmbeddedDbms != JDBCUtils.DB_H2) {
        defaultEmbeddedDbms = JDBCUtils.DB_HSQLDB;
      }
    }

    String defaultURL = "";
    String defaultUser = "";
    int tcpPort = 0;

    String dbName = localProperties.getProperty(NodusC.PROP_PROJECT_DOTNAME);
    switch (defaultEmbeddedDbms) {
      case JDBCUtils.DB_HSQLDB:
        defaultUser = "SA";

        /* A specific port could have been set in the project file, using the "hsqldbserverport"
        property. */
        tcpPort = getLocalProperty(NodusC.PROP_HSQLDB_SERVER_PORT, 9001);

        defaultURL =
            "jdbc:hsqldb:hsql://" + LocalDatabaseServer.HOST + ":" + tcpPort + "/" + dbName;

        break;
      case JDBCUtils.DB_H2:
        /* A specific port could have been set in the project file, using the "h2serverport"
        property. */
        tcpPort = getLocalProperty(NodusC.PROP_H2_SERVER_PORT, 9092);

        defaultURL =
            "jdbc:h2:tcp://"
                + LocalDatabaseServer.HOST
                + ":"
                + tcpPort
                + "/"
                + projectPath
                + dbName;
        break;
      default:
        break;
    }

    // Store default DB in project
    setLocalProperty(NodusC.PROP_EMBEDDED_DB, defaultEmbeddedDbms);

    /*
     * Another DB engine can be specified in the project file
     */
    String jdbcURL = projectProperties.getProperty(NodusC.PROP_JDBC_URL, defaultURL);

    String jdbcDriver =
        projectProperties.getProperty(
            NodusC.PROP_JDBC_DRIVER, ProjectJdbcConnection.defaultDriver(jdbcURL));
    String userName = projectProperties.getProperty(NodusC.PROP_JDBC_USERNAME, defaultUser);
    localProperties.setProperty(NodusC.PROP_JDBC_USERNAME, userName);
    localProperties.setProperty(NodusC.PROP_JDBC_DRIVER, jdbcDriver);
    try {
      ProjectJdbcPasswords passwords = new ProjectJdbcPasswords(
          Path.of(projectResourceFileNameAndPath), projectProperties, jdbcPasswordStore(),
          jdbcDriver, userName);
      ProjectJdbcConnection settings = ProjectJdbcConnection.prepare(
          jdbcDriver, passwords.connectionUrl(defaultURL), userName, "");
      localProperties.setProperty(NodusC.PROP_JDBC_URL, settings.url());
      int engine = defaultEmbeddedDbms;
      int port = tcpPort;
      if (!passwords.connect(password -> connectProjectDatabase(settings.withPassword(password),
          engine, Path.of(projectPath), dbName, port, userName, password),
          jdbcPasswordDialogs(userName))) {
        cleanupFailedProjectOpen();
        return;
      }
    } catch (Exception ex) {
      try {
        reportProjectOpenError(ex);
      } finally {
        cleanupFailedProjectOpen();
      }
      return;
    }

    // Initialize JDBCUtils
    JDBCUtils.setConnection(jdbcConnection);
    monitorMainConnection = JDBCUtils.getDbEngine() == JDBCUtils.DB_MYSQL;

    // Set some defaults for HSQLDB
    if (JDBCUtils.getDbEngine() == JDBCUtils.DB_HSQLDB) {
      try (Statement stmt = jdbcConnection.createStatement()) {
        stmt.execute("SET DEFAULT TABLE TYPE CACHED");
        stmt.execute("SET PROPERTY \"sql.enforce_size\" true");
      } catch (SQLException ex) {
        System.err.println(ex.toString());
        cleanupFailedProjectOpen();
        return;
      }
    }

    // Open the log file for this project
    try {
      loggerHandler = new FileHandler(projectPath + "nodus.log", true);
      loggerHandler.setFormatter(new SimpleFormatter());
      Nodus.nodusLogger.addHandler(loggerHandler);
    } catch (SecurityException e1) {
      e1.printStackTrace();
    } catch (IOException e1) {
      e1.printStackTrace();
    }
    // Add the project's directory to classpath

    // Test if this project has valid virtual network tables
    if (!isValidVirtualNetworkVersion()) {
      cleanupFailedProjectOpen();
      return;
    }

    String projectionName =
        this.getLocalProperty(NodusC.PROP_PROJECTION, "com.bbn.openmap.proj.Mercator");
    Projection projection = nodusMapPanel.getMapBean().getProjection();
    Point2D ctr = projection.getCenter();
    Projection newProj =
        nodusMapPanel
            .getMapBean()
            .getProjectionFactory()
            .makeProjection(
                projectionName,
                ctr,
                projection.getScale(),
                projection.getWidth(),
                projection.getHeight());
    nodusMapPanel.getMapBean().setProjection(newProj);

    // Restore the saved view
    int rgb = this.getLocalProperty(NodusC.PROP_MAP_BACKGROUNDCOLOR, Integer.MAX_VALUE);

    if (rgb != Integer.MAX_VALUE) {
      nodusMapPanel.getMapBean().setBckgrnd(new Color(rgb));
    }

    float scale = this.getLocalProperty(NodusC.PROP_MAP_SCALE, Float.MAX_VALUE);
    double latitude = this.getLocalProperty(NodusC.PROP_MAP_LATITUDE, Double.MAX_VALUE);
    double longitude = this.getLocalProperty(NodusC.PROP_MAP_LONGITUDE, Double.MAX_VALUE);

    // All the values must have been found in properties to restore view
    if (scale != Float.MAX_VALUE
        && latitude != Double.MAX_VALUE
        && longitude != Double.MAX_VALUE
        && Float.isFinite(scale)
        && scale > 0
        && Double.isFinite(latitude)
        && Double.isFinite(longitude)
        && latitude >= -90
        && latitude <= 90
        && longitude >= -180
        && longitude <= 180) {
      // Prepare map
      nodusMapPanel.getMapBean().setScale(scale);
      nodusMapPanel.getMapBean().setCenter(new LatLonPoint.Double(latitude, longitude));
      nodusMapPanel.getMapBean().validate();
    }

    // Reset the projection stack
    nodusMapPanel.getProjectionStack().clearStacks(true, true);
    nodusMapPanel.getToolPanel().setVisible(true);

    // Display the build-in political boundaries
    nodusMapPanel.displayPoliticalBoundaries(
        getLocalProperty(NodusC.PROP_ADD_POLITICAL_BOUNDARIES, true),
        getLocalProperty(NodusC.PROP_DISPLAY_POLITICAL_BOUNDARIES, true));

    // Layer that represents the highlighted area to use during assignments
    boolean displayHighlightedArea = getLocalProperty(NodusC.PROP_ADD_HIGHLIGHTED_AREA, false);
    boolean enableHighlightedArea = getLocalProperty(NodusC.PROP_DISPLAY_HIGHLIGHTED_AREA, false);
    getNodusMapPanel().displayHighlightedAreaLayer(displayHighlightedArea, enableHighlightedArea);

    labelsLayer = new NodusLocationLayer();
    labelsLayer.setName(i18n.get(NodusProject.class, "Labels", "Labels"));
    labelsLayer.setUseDeclutterMatrix(getLocalProperty(NodusC.PROP_LABELS_DECLUTTER, false));

    List<String> nodeLayerNames =
        getTokenizedProjectProperty(NodusC.PROP_NETWORK_NODES, NodusC.PROP_NETWORK_NODES);
    nodeLayers = new NodusEsriLayer[nodeLayerNames.size()];
    nodesLocationHandler = new NodusLocationHandler[nodeLayerNames.size()];

    List<String> linkLayerNames =
        getTokenizedProjectProperty(NodusC.PROP_NETWORK_LINKS, NodusC.PROP_NETWORK_LINKS);
    linkLayers = new NodusEsriLayer[linkLayerNames.size()];
    linksLocationHandler = new NodusLocationHandler[linkLayerNames.size()];

    loadNodeLayersAsync(nodeLayerNames, linkLayerNames, 0, 0);
  }

  private boolean prepareProjectCode(Path project) {
    try {
      ProjectCode code = ProjectCode.inspect(project, configuredAssignmentScripts());
      Path home = preferencesHome();
      boolean bundled = installedDemo != null && code.matchesInstalledDemo(installedDemo);
      if (!bundled) {
        installedDemo = null;
      }
      String registered = bundled ? null
          : NodusPreferences.registeredProjectCode(home, code.project());
      if (registered == null && !code.hasCode()) {
        return true;
      }

      String fingerprints = code.fingerprints();
      boolean register = !bundled && !fingerprints.equals(registered);
      if (register) {
        ProjectTrustChoice choice = chooseProjectTrust(
            code.project(), registered != null,
            registered == null ? List.of() : code.changesFrom(registered));
        if (choice != ProjectTrustChoice.REGISTER) {
          return choice == ProjectTrustChoice.SKIP;
        }
      }
      var plugins = code.stagePlugins();
      try {
        if (register) {
          NodusPreferences.registerProjectCode(home, code.project(), fingerprints);
        }
      } catch (IOException e) {
        if (plugins != null) {
          try {
            plugins.close();
          } catch (IOException cleanup) {
            e.addSuppressed(cleanup);
          }
        }
        throw e;
      }
      stagedProjectPlugins = plugins;
      approvedProjectCode = code;
    } catch (IOException | SecurityException e) {
      installedDemo = null;
      showProjectCodeWarning(e);
    }
    return true;
  }

  private void connectProjectDatabase(ProjectJdbcConnection settings, int engine, Path directory,
      String databaseName, int port, String user, String password) throws Exception {
    databaseServer = LocalDatabaseServer.start(
        projectProperties, engine, directory, databaseName, port, user, password);
    try {
      jdbcConnection = settings.connect();
    } catch (SQLException | RuntimeException e) {
      shutdownLocalDatabaseServer();
      throw e;
    }
    jdbcSettings = settings;
    localProperties.setProperty(NodusC.PROP_JDBC_PASSWORD, password);
  }

  JdbcPasswordStore jdbcPasswordStore() {
    return JdbcPasswordDialog.systemStore();
  }

  ProjectJdbcPasswords.Dialogs jdbcPasswordDialogs(String user) {
    return new JdbcPasswordDialog(nodusMapPanel, user);
  }

  private List<String> configuredAssignmentScripts() {
    String scriptKey = NodusC.PROP_ASSIGNMENT_POST_ASSIGNMENT_SCRIPT;
    String runKey = NodusC.PROP_ASSIGNMENT_RUN_POST_ASSIGNMENT_SCRIPT;
    String defaultScript = localProperties.getProperty(scriptKey, "");
    return localProperties.stringPropertyNames().stream()
        .filter(key -> key.startsWith(runKey) && "1".equals(localProperties.getProperty(key)))
        .map(key -> localProperties.getProperty(scriptKey + key.substring(runKey.length()),
            defaultScript))
        .filter(name -> !name.isBlank())
        .distinct().toList();
  }

  /** Returns the private preferences directory. */
  Path preferencesHome() {
    return Path.of(System.getProperty("user.home"));
  }

  /** Asks whether to register the current project's code fingerprints. */
  ProjectTrustChoice chooseProjectTrust(Path project, boolean registered, List<String> changes) {
    if (GraphicsEnvironment.isHeadless()) {
      return ProjectTrustChoice.SKIP;
    }
    String message = registered
        ? i18n.get(NodusProject.class, "Project_code_changed",
            "The registered project's scripts or plugins have changed.")
        : i18n.get(NodusProject.class, "Project_code_unregistered",
            "This project is not registered. Do you trust its scripts and plugins?");
    StringBuilder details = new StringBuilder(message).append('\n').append(project);
    changes.stream().limit(8).forEach(name -> details.append('\n').append(name));
    details.append("\n\n").append(i18n.get(NodusProject.class, "Project_code_permissions",
        "Project code can access files and run programs with your permissions."));

    Object[] options = {
      i18n.get(NodusProject.class, "Cancel_project_open", "Cancel"),
      i18n.get(
          NodusProject.class, "Open_without_scripts_or_plugins",
          "Open without scripts and plugins"),
      i18n.get(NodusProject.class, "Trust_and_register", "Trust and register")
    };
    int choice = JOptionPane.showOptionDialog(
        nodusMapPanel, details.toString(),
        i18n.get(NodusProject.class, "Project_code_title", "Trust project code?"),
        JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]);
    return switch (choice) {
      case 1 -> ProjectTrustChoice.SKIP;
      case 2 -> ProjectTrustChoice.REGISTER;
      default -> ProjectTrustChoice.CANCEL;
    };
  }

  /**
   * Presents a project code verification warning. Tests can capture it without opening a dialog.
   *
   * @param failure reason the project code could not be verified
   */
  void showProjectCodeWarning(Exception failure) {
    String message = i18n.get(NodusProject.class, "Project_code_skipped",
        "Nodus skipped project code because it could not verify the current files "
            + "or save approval.")
        + "\n" + failure.getMessage();
    if (GraphicsEnvironment.isHeadless()) {
      System.err.println(message);
    } else if (SwingUtilities.isEventDispatchThread()) {
      nodusMapPanel.showAssignmentMessage(message, JOptionPane.WARNING_MESSAGE);
    } else {
      SwingUtilities.invokeLater(
          () -> nodusMapPanel.showAssignmentMessage(message, JOptionPane.WARNING_MESSAGE));
    }
  }

  /** Reload the project. Can be used when new node/link layers are added/removed to the project. */
  public void reload() {

    String fileNameAndPath =
        localProperties.getProperty(NodusC.PROP_PROJECT_DOTPATH)
            + localProperties.getProperty(NodusC.PROP_PROJECT_DOTNAME)
            + NodusC.TYPE_NODUS;

    close(() -> openProject(fileNameAndPath));
  }

  /**
   * Removes the specified property from the project's properties.
   *
   * @param key The key string of the property.
   */
  public void removeLocalProperty(String key) {
    localProperties.remove(key);
  }

  /**
   * Removes the output tables, node rules and saved settings for a given scenario.
   *
   * @param scenario ID of the scenario to delete from database.
   */
  public void removeScenario(int scenario) {
    scenarios.removeScenario(scenario);
  }

  /**
   * Renames a property in the project's properties.
   *
   * <p>An absent property or identical old/new keys leave the properties unchanged.
   *
   * @param oldKey The key string to rename.
   * @param newKey The new name of the key.
   */
  public void renameLocalProperty(String oldKey, String newKey) {
    if (oldKey.equals(newKey)) {
      return;
    }
    final String value = localProperties.getProperty(oldKey);
    if (value != null) {
      localProperties.setProperty(newKey, value);
      removeLocalProperty(oldKey);
    }
  }

  /**
   * Renames the output tables, node rules and saved settings for a given scenario.
   *
   * @param oldNum ID of the scenario to rename.
   * @param newNum New ID of the scenario.
   * @throws IllegalStateException if the destination is occupied or a database operation fails
   */
  public void renameScenario(int oldNum, int newNum) {
    scenarios.renameScenario(oldNum, newNum);
  }

  /**
   * Called when the user decides not to save the changes performed on nodes and links. The rollback
   * procedure is simple: as the database tables are not synchronized with the .dbf files, the
   * relevant database tables will be deleted. In this ways, the .dbf tables will be automatically
   * imported in the database the next time the project will be opened.
   */
  public void rollBack() {
    layerOperations.rollBack(isOpen, nodeLayers, linkLayers, nodusMapPanel);
  }

  /**
   * Saves any changes brought to the nodes or links layers. Nor rollback will be possible after
   * this, as the .dbf files associated to the shape files will be updated.
   */
  public void saveEsriLayers() {
    if (!saveEsriLayersSafely()) {
      throw new IllegalStateException("Project contains unsaved layer changes");
    }
  }

  /**
   * Saves the project's changed layers while keeping the project available for retry on failure.
   *
   * @return false if a layer could not be saved
   */
  public boolean saveEsriLayersSafely() {
    if (!canSaveNetworkEdits()) {
      return false;
    }
    return layerOperations.saveEsriLayersSafely();
  }

  /**
   * Saves the project's properties without truncating the previous file on failure. Saving errors
   * propagate as UncheckedIOException so callers cannot treat a failed save as success.
   */
  public void saveProperties() {

    try {
      new PropertiesFileSave().save(Path.of(projectResourceFileNameAndPath), projectProperties);
    } catch (IOException e) {
      throw new UncheckedIOException("Could not save " + projectResourceFileNameAndPath, e);
    }
  }

  /**
   * Persists renamed database tables in the project file before updating the running project.
   *
   * @param names map from project property keys to their new table names or prefixes
   */
  public void saveTableNamePreferences(Map<String, String> names) {
    Map<String, String> previous = new HashMap<>();
    names.forEach(
        (key, value) -> {
          previous.put(key, projectProperties.getProperty(key));
          projectProperties.setProperty(key, value);
        });
    try {
      saveProperties();
    } catch (RuntimeException failure) {
      previous.forEach(
          (key, value) -> {
            if (value == null) {
              projectProperties.remove(key);
            } else {
              projectProperties.setProperty(key, value);
            }
          });
      throw failure;
    }
    names.forEach(this::setLocalProperty);
    if (serviceHandler != null && names.containsKey(NodusC.PROP_SERVICES_TABLE_PREFIX)) {
      serviceHandler.refreshTableNames();
    }
  }

  /** Fills the local properties with some default values if not yet set. */
  private void setDefaultPreferences() {

    // Default scenario
    if (localProperties.getProperty(NodusC.PROP_SCENARIO) == null) {
      localProperties.setProperty(NodusC.PROP_SCENARIO, "0");
    }

    // Default max width of links
    if (localProperties.getProperty(NodusC.PROP_MAX_WIDTH) == null) {
      localProperties.setProperty(NodusC.PROP_MAX_WIDTH, String.valueOf(NodusC.MAX_WIDTH));
    }

    // Default max radius of nodes
    if (localProperties.getProperty(NodusC.PROP_MAX_RADIUS) == null) {
      localProperties.setProperty(NodusC.PROP_MAX_RADIUS, String.valueOf(NodusC.MAX_RADIUS));
    }

    // Default OD table name
    if (localProperties.getProperty(NodusC.PROP_OD_TABLE) == null) {
      String stringDefValue = getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_OD;
      localProperties.setProperty(NodusC.PROP_OD_TABLE, stringDefValue);
    }

    // Default cost functions file name
    if (localProperties.getProperty(NodusC.PROP_COST_FUNCTIONS) == null) {
      String stringDefValue = getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.TYPE_COSTS;
      localProperties.setProperty(NodusC.PROP_COST_FUNCTIONS, stringDefValue);
    }

    // Default exclusions table
    if (localProperties.getProperty(NodusC.PROP_EXC_TABLE) == null) {
      String stringDefValue = getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_EXC;
      localProperties.setProperty(NodusC.PROP_EXC_TABLE, stringDefValue);
    }

    // Default virtual network table name prefix
    if (localProperties.getProperty(NodusC.PROP_VNET_TABLE) == null) {
      String stringDefValue = getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_VNET;
      localProperties.setProperty(NodusC.PROP_VNET_TABLE, stringDefValue);
    }

    // Default path tables prefix
    if (localProperties.getProperty(NodusC.PROP_PATH_TABLE_PREFIX) == null) {
      String stringDefValue = getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_PATH;
      localProperties.setProperty(NodusC.PROP_PATH_TABLE_PREFIX, stringDefValue);
    }

    // The basic boundaries are displayed by default
    if (localProperties.getProperty(NodusC.PROP_ADD_POLITICAL_BOUNDARIES) == null) {
      localProperties.setProperty(NodusC.PROP_ADD_POLITICAL_BOUNDARIES, Boolean.toString(true));
      localProperties.setProperty(NodusC.PROP_DISPLAY_POLITICAL_BOUNDARIES, Boolean.toString(true));
    }
  }

  /**
   * Stores a value in the project's local properties.
   *
   * @param key The key string of the property.
   * @param value The value to store.
   */
  public void setLocalProperty(String key, boolean value) {
    localProperties.setProperty(key, Boolean.toString(value));
  }

  /**
   * Stores a value in the project's local properties.
   *
   * @param key The key string of the property.
   * @param value The value to store.
   */
  public void setLocalProperty(String key, double value) {
    localProperties.setProperty(key, String.valueOf(value));
  }

  /**
   * Stores a value in the project's local properties.
   *
   * @param key The key string of the property.
   * @param value The value to store.
   */
  public void setLocalProperty(String key, float value) {
    localProperties.setProperty(key, String.valueOf(value));
  }

  /**
   * Stores a value in the project's local properties.
   *
   * @param key The key string of the property.
   * @param value The value to store.
   */
  public void setLocalProperty(String key, int value) {
    localProperties.setProperty(key, String.valueOf(value));
  }

  /**
   * Stores a value in the project's local properties.
   *
   * @param key The key string of the property.
   * @param value The value to store.
   */
  public void setLocalProperty(String key, long value) {
    localProperties.setProperty(key, String.valueOf(value));
  }

  /**
   * Stores a value in the project's local properties.
   *
   * @param key The key string of the property.
   * @param value The value to store.
   */
  public void setLocalProperty(String key, String value) {
    localProperties.setProperty(key, value);
  }

  /**
   * Insert or update an entry in the project's properties.
   *
   * @param key The key string of the property.
   * @param value The value to store.
   */
  public void setProperty(String key, String value) {
    projectProperties.setProperty(key, value);
  }

  /**
   * Set the current scenario to a given number.
   *
   * @param num Scenario number.
   */
  public void setScenario(int num) {
    setScenario(num, "");
  }

  /**
   * Set the current scenario to a given number and give it a description.
   *
   * @param num Scenario number.
   * @param description String that describes the scenario.
   */
  public void setScenario(int num, String description) {
    setLocalProperty(NodusC.PROP_SCENARIO, num);
    setLocalProperty(NodusC.PROP_ASSIGNMENT_DESCRIPTION + num, description);
    nodusMapPanel.updateScenarioComboBox(false);
  }
}
