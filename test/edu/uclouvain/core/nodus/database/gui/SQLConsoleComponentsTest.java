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

package edu.uclouvain.core.nodus.database.gui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.layer.shape.NodusEsriLayer;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.database.DatabaseFixture;
import edu.uclouvain.core.nodus.database.ImportProgress;
import edu.uclouvain.core.nodus.database.gui.SQLConsoleMetadata.TableNode;
import edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.TableAction;
import edu.uclouvain.core.nodus.swing.GridSwing;
import edu.uclouvain.core.nodus.swing.TableSorter;
import java.awt.BorderLayout;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.JTextPane;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.text.StyleConstants;
import javax.swing.tree.DefaultMutableTreeNode;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

/** Checks the extracted result, metadata and history responsibilities with real JDBC/Swing data. */
@ResourceLock("JDBCUtils")
class SQLConsoleComponentsTest {
  @TempDir Path directory;

  @Test
  void fileAndViewMenusAreEmbeddedAboveTheConsoleToolbar() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory)) {
      NodusProject project = consoleProject(database, new Properties());
      SwingUtilities.invokeAndWait(
          () -> {
            SQLConsole console = new SQLConsole(project, false);
            try {
              final int shortcutMask = InputEvent.META_DOWN_MASK;
              JPanel header =
                  (JPanel)
                      invoke(
                          console,
                          "createWindowHeader",
                          new Class<?>[] {int.class, int.class},
                          shortcutMask,
                          KeyEvent.VK_W);
              BorderLayout layout = (BorderLayout) header.getLayout();
              JMenuBar menu =
                  assertInstanceOf(JMenuBar.class, layout.getLayoutComponent(BorderLayout.NORTH));
              assertInstanceOf(JToolBar.class, layout.getLayoutComponent(BorderLayout.CENTER));
              assertEquals(2, menu.getMenuCount());
              assertEquals(
                  KeyStroke.getKeyStroke(KeyEvent.VK_O, shortcutMask),
                  menu.getMenu(0).getItem(0).getAccelerator());
              assertEquals(
                  KeyStroke.getKeyStroke(KeyEvent.VK_W, shortcutMask),
                  menu.getMenu(0).getItem(5).getAccelerator());

              menu.getMenu(1).getItem(2).doClick(0);
              assertEquals(1, console.typeOfResultFormat);
            } catch (Exception failure) {
              throw new AssertionError(failure);
            } finally {
              console.windowClosing(null);
            }
          });
    }
  }

  @Test
  void resultFormattingKeepsLabelsNullValuesHeadersAndClosesTheResultSet() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory);
        Statement statement = database.connection.createStatement()) {
      statement.execute("SELECT 42 AS ID, CAST(NULL AS VARCHAR) AS NOTE");
      ResultSet jdbcResult = statement.getResultSet();
      SQLConsoleResults.FormattedResult result = SQLConsoleResults.read(statement, 1);
      assertTrue(jdbcResult.isClosed());
      assertArrayEquals(new String[] {"ID", "NOTE"}, result.header);
      assertEquals(1, result.rows.size());
      assertArrayEquals(new String[] {"42", "(null)"}, result.rows.get(0));
      assertTrue(result.maxRowsReached);
      GridSwing grid = new GridSwing();
      grid.setHead(result.header);
      result.rows.forEach(grid::addRow);
      String nl = System.lineSeparator();
      assertEquals(
          "ID NOTE " + nl + "-- ---- " + nl + "42 (null)", SQLConsoleResults.asText(grid, true));
      assertEquals("42 (null)", SQLConsoleResults.asText(grid, false));
      statement.execute("SELECT 1 AS ID WHERE FALSE");
      result = SQLConsoleResults.read(statement, 1);
      assertTrue(result.rows.isEmpty());
      assertFalse(result.maxRowsReached);
    }
  }

  @Test
  void numericDisplayUsesPlainDecimalsAndRoundsOnlyNumericColumnsWithoutLosingPrecision()
      throws Exception {
    for (boolean hsql : new boolean[] {false, true}) {
      try (DatabaseFixture database = new DatabaseFixture(directory, hsql);
          Statement statement = database.connection.createStatement()) {
        statement.execute(
            "VALUES (CAST(1.4938579321019191E7 AS DOUBLE),"
                + " CAST(1.2345E-8 AS DOUBLE), CAST(9007199254740993 AS BIGINT),"
                + " CAST(12345678901234567890.123456789 AS DECIMAL(29,9)),"
                + " CAST(-2.3455 AS DECIMAL(5,4)), CAST(9.9995 AS DECIMAL(5,4)),"
                + " '1.234567E7', '001.23450', CAST(NULL AS DOUBLE))");
        SQLConsoleResults.FormattedResult result = SQLConsoleResults.read(statement, 1000);
        String[] original = {
          "14938579.321019191", "0.000000012345", "9007199254740993",
          "12345678901234567890.123456789", "-2.3455", "9.9995",
          "1.234567E7", "001.23450", "(null)"
        };
        assertArrayEquals(original, result.rows.get(0));
        assertArrayEquals(
            new String[] {
              "14938579.321",
              "0.000",
              "9007199254740993",
              "12345678901234567890.123",
              "-2.346",
              "10.000",
              "1.234567E7",
              "001.23450",
              "(null)"
            },
            result.rows(3).get(0));
        assertArrayEquals(
            new String[] {
              "14938579",
              "0",
              "9007199254740993",
              "12345678901234567890",
              "-2",
              "10",
              "1.234567E7",
              "001.23450",
              "(null)"
            },
            result.rows(0).get(0));
        assertTrue(SQLConsoleResults.asText(result, 3, false).contains("14938579.321 "));
        assertArrayEquals(original, result.rows(-1).get(0));
        assertArrayEquals(original, result.rows.get(0));
      }
    }
  }

  @Test
  void numericDisplayPreservesNonFiniteValues() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory);
        Statement statement = database.connection.createStatement()) {
      statement.execute(
          "SELECT CAST('NaN' AS DOUBLE), CAST('Infinity' AS DOUBLE), CAST('-Infinity' AS DOUBLE)");
      SQLConsoleResults.FormattedResult result = SQLConsoleResults.read(statement, 1000);
      assertArrayEquals(new String[] {"NaN", "Infinity", "-Infinity"}, result.rows(3).get(0));
    }
  }

  @Test
  void precisionControlRefreshesGridAndTextTranscriptAndImportControlFollowsItsLifecycle()
      throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory);
        Statement statement = database.connection.createStatement()) {
      NodusProject project = consoleProject(database, new Properties());
      SwingUtilities.invokeAndWait(
          () -> {
            SQLConsole console = new SQLConsole(project, false);
            try {
              // Use the real toolbar, models and document without a top-level desktop window.
              JToolBar toolbar = (JToolBar) invoke(console, "createToolBar", new Class<?>[0]);
              final JComboBox<?> precision =
                  (JComboBox<?>) toolbar.getComponent(toolbar.getComponentCount() - 1);
              final JButton cancel = (JButton) field(console, "jbuttonCancelImport", null, false);
              GridSwing grid = (GridSwing) field(console, "gridResultArea", null, false);
              TableSorter sorter = new TableSorter(grid);
              JTextPane text = new JTextPane();
              field(console, "sorter", sorter, true);
              field(console, "resultTable", new JTable(sorter), true);
              field(console, "txtResultArea", text, true);
              field(console, "doc", text.getStyledDocument(), true);
              field(console, "style", text.addStyle("result", null), true);
              field(console, "withGUI", true, true);
              console.typeOfResultFormat = 1;
              assertEquals("3", precision.getSelectedItem());
              assertFalse(cancel.isVisible());
              precision.setSelectedIndex(0);

              for (String value : new String[] {"14938579.321019191", "-2.3455"}) {
                String sql = "SELECT CAST(" + value + " AS DECIMAL(23,9)) AS QTY";
                invoke(
                    console,
                    "addToTxtResultArea",
                    new Class<?>[] {String.class, boolean.class},
                    sql + "\n",
                    true);
                statement.execute(sql);
                invoke(
                    console,
                    "formatResultSet",
                    new Class<?>[] {Statement.class, int.class},
                    statement,
                    1000);
                invoke(console, "updateTextResult", new Class<?>[0]);
              }
              final String full = text.getText();
              precision.setSelectedItem("3");
              assertEquals("-2.346", grid.getValueAt(0, 0));
              final String rounded = text.getText();
              assertTrue(rounded.lines().anyMatch("14938579.321"::equals), rounded);
              assertTrue(rounded.lines().anyMatch("-2.346"::equals), rounded);
              assertTrue(rounded.contains("CAST(-2.3455 AS"));
              assertTrue(
                  StyleConstants.isBold(
                      text.getStyledDocument().getCharacterElement(0).getAttributes()));
              precision.setSelectedItem("0");
              assertEquals("-2", grid.getValueAt(0, 0));
              precision.setSelectedIndex(0);
              assertEquals(full, text.getText());
              assertEquals("-2.345500000", grid.getValueAt(0, 0));

              final ImportProgress progress = console.beginImport("IMPORTCSV", "testdata");
              assertTrue(cancel.isVisible());
              assertTrue(cancel.isEnabled());
              assertTrue(console.cancelImport());
              assertTrue(cancel.isVisible());
              assertFalse(cancel.isEnabled());
              console.endImport(progress);
              assertFalse(cancel.isVisible());
              ImportProgress nextProgress = console.beginImport("IMPORTCSV", "testdata");
              assertTrue(cancel.isVisible());
              console.endImport(nextProgress);
              assertFalse(cancel.isVisible());

              invoke(console, "clearGuiResults", new Class<?>[0]);
              precision.setSelectedItem("3");
              assertEquals("", text.getText());
              assertEquals(0, grid.getRowCount());
            } catch (Exception e) {
              throw new AssertionError(e);
            } finally {
              try {
                field(console, "withGUI", false, true);
              } catch (Exception e) {
                throw new AssertionError(e);
              }
              console.windowClosing(null);
            }
          });
    }
  }

  @Test
  void precisionDefaultsToThreeAndRestoresEachProjectsSavedSelection() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory)) {
      Properties local = new Properties();
      NodusProject project = consoleProject(database, local);
      SQLConsole first = new SQLConsole(project, false);
      try {
        JToolBar toolbar = (JToolBar) invoke(first, "createToolBar", new Class<?>[0]);
        JComboBox<?> precision =
            (JComboBox<?>) toolbar.getComponent(toolbar.getComponentCount() - 1);
        assertEquals("3", precision.getSelectedItem());
        assertEquals("3", local.getProperty("sql.decimalPlaces"));
        for (int places : new int[] {0, 6, 20, -1, 3}) {
          precision.setSelectedIndex(places + 1);
          assertEquals(places, project.getLocalProperty("sql.decimalPlaces", -2));
          // Recreate the project with the saved local properties, as after a project reopen.
          Properties saved = new Properties();
          saved.putAll(local);
          SQLConsole reopened = new SQLConsole(consoleProject(database, saved), false);
          try {
            JToolBar restored = (JToolBar) invoke(reopened, "createToolBar", new Class<?>[0]);
            JComboBox<?> selection =
                (JComboBox<?>) restored.getComponent(restored.getComponentCount() - 1);
            assertEquals(places + 1, selection.getSelectedIndex());
          } finally {
            reopened.windowClosing(null);
          }
        }
        for (String invalid : new String[] {"-2", "21", "invalid"}) {
          Properties saved = new Properties();
          saved.setProperty("sql.decimalPlaces", invalid);
          SQLConsole reopened = new SQLConsole(consoleProject(database, saved), false);
          try {
            JToolBar restored = (JToolBar) invoke(reopened, "createToolBar", new Class<?>[0]);
            JComboBox<?> selection =
                (JComboBox<?>) restored.getComponent(restored.getComponentCount() - 1);
            assertEquals("3", selection.getSelectedItem());
            assertEquals("3", saved.getProperty("sql.decimalPlaces"));
          } finally {
            reopened.windowClosing(null);
          }
        }
      } finally {
        first.windowClosing(null);
      }
    }
  }

  private static NodusProject consoleProject(DatabaseFixture database, Properties local)
      throws Exception {
    NodusProject project =
        new NodusProject(null) {
          @Override
          public Connection getMainJDBCConnection() {
            return database.connection;
          }
        };
    Field field = NodusProject.class.getDeclaredField("localProperties");
    field.setAccessible(true);
    field.set(project, local);
    return project;
  }

  private static Object field(SQLConsole console, String name, Object value, boolean write)
      throws Exception {
    Field field = SQLConsole.class.getDeclaredField(name);
    field.setAccessible(true);
    if (write) {
      field.set(console, value);
    }
    return field.get(console);
  }

  private static Object invoke(SQLConsole console, String name, Class<?>[] types, Object... args)
      throws Exception {
    Method method = SQLConsole.class.getDeclaredMethod(name, types);
    method.setAccessible(true);
    return method.invoke(console, args);
  }

  @Test
  void metadataTreeIncludesTablesColumnsAndIndexes() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory)) {
      database.execute("CREATE TABLE INSPECTED (ID INTEGER NOT NULL, LABEL VARCHAR(30))");
      database.execute("CREATE UNIQUE INDEX INSPECTED_ID ON INSPECTED(ID)");
      database.execute("CREATE INDEX COMPOSITE_INDEX ON INSPECTED(ID, LABEL)");
      DefaultMutableTreeNode root =
          SQLConsoleMetadata.build(database.connection, database.connection.getMetaData());
      assertEquals(database.connection.getMetaData().getURL(), root.getUserObject());
      DefaultMutableTreeNode table =
          Collections.list(root.children())
              .stream()
              .map(DefaultMutableTreeNode.class::cast)
              .filter(node -> "INSPECTED".equals(node.getUserObject()))
              .findFirst()
              .orElseThrow();
      List<Object> values = new ArrayList<>();
      Collections.list(table.depthFirstEnumeration())
          .stream()
          .map(DefaultMutableTreeNode.class::cast)
          .forEach(node -> values.add(node.getUserObject()));
      assertTrue(values.contains("ID"));
      assertTrue(values.contains("LABEL"));
      assertTrue(values.contains("INSPECTED_ID"));
      DefaultMutableTreeNode composite =
          Collections.list(table.depthFirstEnumeration())
              .stream()
              .map(DefaultMutableTreeNode.class::cast)
              .filter(node -> "COMPOSITE_INDEX".equals(node.getUserObject()))
              .findFirst()
              .orElseThrow();
      List<Object> indexColumns = new ArrayList<>();
      Collections.list(composite.children())
          .stream()
          .map(DefaultMutableTreeNode.class::cast)
          .forEach(node -> indexColumns.add(node.getUserObject()));
      assertTrue(indexColumns.contains("ID"));
      assertTrue(indexColumns.contains("LABEL"));
    }
  }

  @Test
  void tableMenuCanCopyLayerTablesAndOnlyRenamesOrDropsNonLayerTables() throws Exception {
    for (boolean hsql : new boolean[] {false, true}) {
      try (DatabaseFixture database = new DatabaseFixture(directory, hsql)) {
        database.execute("CREATE TABLE network_layer (ID INT)");
        database.execute("INSERT INTO network_layer VALUES (81)");
        database.execute("CREATE TABLE \"Ordinary-Matrix\" (ID INT PRIMARY KEY)");
        database.execute("INSERT INTO \"Ordinary-Matrix\" VALUES (42)");
        database.execute("CREATE VIEW matrix_view AS SELECT ID FROM \"Ordinary-Matrix\"");
        DefaultMutableTreeNode root =
            SQLConsoleMetadata.build(database.connection, database.connection.getMetaData());
        assertTrue(
            Collections.list(root.children()).stream()
                .filter(TableNode.class::isInstance)
                .noneMatch(node -> "MATRIX_VIEW".equals(node.toString())));
        database.execute("DROP VIEW matrix_view");

        NodusEsriLayer layer =
            new NodusEsriLayer() {
              private static final long serialVersionUID = 1L;

              @Override
              public String getTableName() {
                return "network_layer";
              }
            };
        layer.setName("Ordinary-Matrix");
        NodusProject project =
            new NodusProject(null) {
              @Override
              public NodusEsriLayer[] getLinkLayers() {
                return new NodusEsriLayer[] {layer};
              }

              @Override
              public Connection getMainJDBCConnection() {
                return database.connection;
              }

              @Override
              public String getLocalProperty(String key) {
                return database.project.getLocalProperty(key);
              }
            };
        SQLConsole console = new SQLConsole(project, false);
        field(console, "rootNode", root, true);
        TableNode matrix = tableNode(root, "Ordinary-Matrix", "PUBLIC");
        JPopupMenu menu =
            assertInstanceOf(
                JPopupMenu.class,
                invoke(console, "createTableMenu", new Class<?>[] {TableNode.class}, matrix));
        assertEquals(4, menu.getComponentCount());
        assertEquals(7, assertInstanceOf(JMenu.class, menu.getComponent(0)).getItemCount());
        TableNode layerTable = tableNode(root, "NETWORK_LAYER", "PUBLIC");
        JPopupMenu layerMenu =
            assertInstanceOf(
                JPopupMenu.class,
                invoke(console, "createTableMenu", new Class<?>[] {TableNode.class}, layerTable));
        assertEquals(2, layerMenu.getComponentCount());
        assertEquals(7, assertInstanceOf(JMenu.class, layerMenu.getComponent(0)).getItemCount());
        assertEquals(
            ((JMenuItem) menu.getComponent(1)).getText(),
            ((JMenuItem) layerMenu.getComponent(1)).getText());

        SQLConsoleOperations operations = new SQLConsoleOperations(console, project, false);
        assertThrows(
            SQLException.class,
            () ->
                operations.tableActionSql(database.connection, layerTable, TableAction.DROP, null));
        assertThrows(
            SQLException.class,
            () ->
                operations.tableActionSql(
                    database.connection, matrix, TableAction.RENAME, "NETWORK_layer"));

        var editor = (RSyntaxTextArea) field(console, "sqlCommandsArea", null, false);
        editor.setText("SELECT ID FROM network_layer");
        String copy =
            operations.tableActionSql(
                database.connection, layerTable, TableAction.COPY, "layer_copy");
        String rename =
            operations.tableActionSql(
                database.connection, matrix, TableAction.RENAME, "renamed_matrix");
        assertEquals(
            Boolean.TRUE,
            invoke(console, "execute", new Class<?>[] {boolean.class, String.class}, false, copy));
        assertEquals(
            Boolean.TRUE,
            invoke(
                console, "execute", new Class<?>[] {boolean.class, String.class}, false, rename));
        assertEquals("SELECT ID FROM network_layer", editor.getText());
        assertThrows(SQLException.class, () -> database.execute(copy));
        try (Statement query = database.connection.createStatement();
            ResultSet copyRows = query.executeQuery("SELECT ID FROM layer_copy")) {
          assertTrue(copyRows.next());
          assertEquals(81, copyRows.getInt(1));
        }
        try (Statement query = database.connection.createStatement();
            ResultSet rows = query.executeQuery("SELECT ID FROM renamed_matrix")) {
          assertTrue(rows.next());
          assertEquals(42, rows.getInt(1));
        }
        DefaultMutableTreeNode refreshed =
            SQLConsoleMetadata.build(database.connection, database.connection.getMetaData());
        TableNode renamed = tableNode(refreshed, "RENAMED_MATRIX", "PUBLIC");
        assertTrue(
            console.runBatch(new String[] {
              operations.tableActionSql(database.connection, renamed, TableAction.DROP, null)
            }));
        assertThrows(SQLException.class, () -> database.execute("SELECT ID FROM renamed_matrix"));
        database.execute("SELECT ID FROM network_layer");
        matrix.removeFromParent();
        assertNull(invoke(console, "createTableMenu", new Class<?>[] {TableNode.class}, matrix));
        console.windowClosing(null);
      }
    }
  }

  @Test
  void exportMenuUsesTheSelectedTableAndConfirmsReplacementEvenWithAScriptOpen() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory)) {
      database.execute("CREATE TABLE \"flow; details\" (ID INT)");
      database.execute("INSERT INTO \"flow; details\" VALUES (42)");
      Path output = directory.resolve("flow; details.csv");
      Files.writeString(output, "Existing export");
      DefaultMutableTreeNode root =
          SQLConsoleMetadata.build(database.connection, database.connection.getMetaData());
      CountDownLatch finished = new CountDownLatch(1);
      AtomicInteger prompts = new AtomicInteger();
      SQLConsole console =
          new SQLConsole(database.project, false) {
            @Override
            protected int showOverwriteDialog(String message) {
              prompts.incrementAndGet();
              return JOptionPane.YES_OPTION;
            }

            @Override
            void displayMessageInResult(String head, String message) {
              super.displayMessageInResult(head, message);
              finished.countDown();
            }
          };
      try {
        field(console, "rootNode", root, true);
        field(console, "scriptFileName", "queries.sql", true);
        console.getSqlCommandArea().setText("SELECT 99");
        TableNode source = tableNode(root, "flow; details", "PUBLIC");
        JPopupMenu menu =
            assertInstanceOf(
                JPopupMenu.class,
                invoke(console, "createTableMenu", new Class<?>[] {TableNode.class}, source));
        JMenuItem csvWithHeaders = assertInstanceOf(JMenu.class, menu.getComponent(0)).getItem(2);
        SwingUtilities.invokeAndWait(() -> csvWithHeaders.doClick(0));
        assertTrue(finished.await(5, TimeUnit.SECONDS), "Export did not finish");
        assertEquals(1, prompts.get());
        assertEquals(List.of("ID", "42"), Files.readAllLines(output));
        assertEquals("SELECT 99", console.getSqlCommandArea().getText());
      } finally {
        console.windowClosing(null);
      }
    }
  }

  @Test
  void tableMenuUsesTheSelectedSchemaWhenNamesRepeat() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory, true)) {
      database.execute("CREATE SCHEMA other");
      database.execute("CREATE TABLE matrix (ID INT)");
      database.execute("CREATE TABLE other.matrix (ID INT)");
      DefaultMutableTreeNode root =
          SQLConsoleMetadata.build(database.connection, database.connection.getMetaData());
      TableNode matrix = tableNode(root, "MATRIX", "OTHER");
      assertEquals("OTHER.MATRIX", matrix.qualifiedLabel());
      SQLConsole console = new SQLConsole(database.project, false);
      SQLConsoleOperations operations = new SQLConsoleOperations(console, database.project, false);
      assertThrows(
          SQLException.class,
          () -> operations.tableExportCommand(database.connection, matrix, "EXPORTCSV"));
      assertTrue(
          console.runBatch(new String[] {
            operations.tableActionSql(database.connection, matrix, TableAction.COPY, "copied"),
            operations.tableActionSql(database.connection, matrix, TableAction.RENAME, "renamed")
          }));
      database.execute("SELECT ID FROM matrix");
      database.execute("SELECT ID FROM other.renamed");
      database.execute("SELECT ID FROM other.copied");
      assertThrows(SQLException.class, () -> database.execute("SELECT ID FROM other.matrix"));
      console.windowClosing(null);
    }
  }

  private static TableNode tableNode(DefaultMutableTreeNode root, String name, String schema) {
    return Collections.list(root.children()).stream()
        .filter(TableNode.class::isInstance)
        .map(TableNode.class::cast)
        .filter(table -> name.equals(table.name()) && schema.equals(table.schema))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void catalogueSkipsExactIndexStatisticsAndKeepsTablesOnIndexMetadataFailure() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory)) {
      database.execute("CREATE TABLE FIRST_TABLE (ID INTEGER)");
      database.execute("CREATE TABLE LAST_TABLE (ID INTEGER)");
      database.execute("CREATE INDEX LAST_TABLE_ID ON LAST_TABLE(ID)");
      DatabaseMetaData actual = database.connection.getMetaData();
      DatabaseMetaData observed =
          (DatabaseMetaData)
              Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {DatabaseMetaData.class},
                  (proxy, method, args) -> {
                    if ("getIndexInfo".equals(method.getName())) {
                      assertEquals(
                          Boolean.TRUE, args[4], "The console only needs index definitions");
                      if ("FIRST_TABLE".equals(args[2])) {
                        throw new SQLException("Index metadata is unavailable", "HY000");
                      }
                    }
                    try {
                      return method.invoke(actual, args);
                    } catch (InvocationTargetException e) {
                      throw e.getCause();
                    }
                  });
      DefaultMutableTreeNode root = SQLConsoleMetadata.build(database.connection, observed);
      List<Object> values = new ArrayList<>();
      Collections.list(root.depthFirstEnumeration())
          .stream()
          .map(DefaultMutableTreeNode.class::cast)
          .forEach(node -> values.add(node.getUserObject()));
      assertTrue(values.contains("FIRST_TABLE"));
      assertTrue(values.contains("Index metadata is unavailable"));
      assertTrue(values.contains("LAST_TABLE"));
      assertTrue(values.contains("LAST_TABLE_ID"));
    }
  }

  @Test
  void historyShowsNewestFirstAndPreservesTheOrderWhenReopened() throws Exception {
    Properties properties = new Properties();
    properties.setProperty("sql.history0", "SELECT 'older'");
    properties.setProperty("sql.history2", "SELECT 'newer'");
    NodusProject project =
        new NodusProject(null) {
          @Override
          public boolean isOpen() {
            return true;
          }

          @Override
          public String getLocalProperty(String key, String fallback) {
            return properties.getProperty(key, fallback);
          }

          @Override
          public void setLocalProperty(String key, String value) {
            properties.setProperty(key, value);
          }

          @Override
          public void removeLocalProperty(String key) {
            properties.remove(key);
          }
        };
    SwingUtilities.invokeAndWait(
        () -> {
          final List<String> events = new ArrayList<>();
          SQLConsoleHistory history = new SQLConsoleHistory(project);
          history.loadHistory();
          assertEquals("SELECT 'newer'", history.get(0));
          assertEquals("SELECT 'older'", history.get(1));
          history.saveHistory();
          assertFalse(properties.containsKey("sql.history2"));

          for (int i = 0; i < 25; i++) {
            history.addToRecent("SELECT " + i);
          }
          assertEquals("SELECT 24", history.get(0));
          assertEquals("SELECT 23", history.get(1));
          assertEquals("SELECT 1", history.get(23));
          history.addToRecent("SELECT 1");
          assertEquals("SELECT 1", history.get(0));
          assertEquals("SELECT 24", history.get(1));
          JPopupMenu popup = history.createPopup(events::add);
          assertEquals(24, popup.getComponentCount());
          ((JMenuItem) popup.getComponent(0)).doClick();
          assertEquals(List.of("SELECT 1"), events);
          history.saveHistory();
          SQLConsoleHistory restored = new SQLConsoleHistory(project);
          restored.loadHistory();
          JPopupMenu restoredPopup = restored.createPopup(events::add);
          assertEquals(24, restoredPopup.getComponentCount());
          for (int i = 0; i < 24; i++) {
            assertEquals(history.get(i), restored.get(i));
            assertEquals(history.get(i), ((JMenuItem) restoredPopup.getComponent(i)).getText());
          }
        });
  }

  @Test
  void historyPopupRecallsAnUnterminatedCommandAndUndoRestoresTheDraft() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory)) {
      SwingUtilities.invokeAndWait(
          () -> {
            SQLConsole console = new SQLConsole(database.project, false);
            try {
              RSyntaxTextArea editor = (RSyntaxTextArea) console.getSqlCommandArea();
              String draft = "SELECT draft";
              editor.setText(draft);

              SQLConsoleHistory history = new SQLConsoleHistory(database.project);
              String command = "SELECT ID, DESCRIPTION FROM A_TABLE_WITH_A_LONG_NAME";
              history.addToRecent(command);
              history.addToRecent("SELECT 42");
              JPopupMenu popup = history.createPopup(console::recallRecentCommand);
              assertEquals(draft, editor.getText());
              assertEquals(2, popup.getComponentCount());
              assertEquals("SELECT 42", ((JMenuItem) popup.getComponent(0)).getText());
              JMenuItem older = (JMenuItem) popup.getComponent(1);
              assertEquals(command.substring(0, 40) + "...", older.getText());
              assertTrue(older.getToolTipText().contains(command));

              older.doClick();
              assertEquals(command, editor.getText());
              assertEquals(command.length(), editor.getCaretPosition());
              editor.undoLastAction();
              assertEquals(draft, editor.getText());

              String script = "SELECT 1;\nSELECT 2;";
              editor.setText(script);
              editor.setCaretPosition(3);
              ((JMenuItem) popup.getComponent(0)).doClick();
              assertEquals("SELECT 1;\nSELECT 42;\nSELECT 2;", editor.getText());
              editor.undoLastAction();
              assertEquals(script, editor.getText());
            } finally {
              console.windowClosing(null);
            }
          });
    }
  }

  @Test
  void historyTooltipEscapesSqlAndShowsEveryLineWhileRecallKeepsTheOriginal() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          String command = "SELECT '<table>&value'\nFROM a_table_with_a_long_name WHERE qty > 1";
          SQLConsoleHistory history = new SQLConsoleHistory(null);
          history.addToRecent(command);
          List<String> recalled = new ArrayList<>();
          JMenuItem item = (JMenuItem) history.createPopup(recalled::add).getComponent(0);
          assertFalse(item.getText().contains("\n"));
          assertTrue(item.getToolTipText().contains("'&lt;table&gt;&amp;value'<br>FROM"));
          assertTrue(item.getToolTipText().contains("WHERE qty &gt; 1"));
          item.doClick();
          assertEquals(List.of(command), recalled);
        });
  }
}
