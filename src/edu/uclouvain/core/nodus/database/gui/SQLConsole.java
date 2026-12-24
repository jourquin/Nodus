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

import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.CLEARSCENARIO;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.EXPORTCSV;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.EXPORTCSVH;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.EXPORTDBF;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.EXPORTODS;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.EXPORTPARQUET;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.EXPORTXLS;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.EXPORTXLSX;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.EXTRACTSHP;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTCSV;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTCSVH;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTDBF;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTODS;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTODSH;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTPARQUET;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTXLS;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTXLSH;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTXLSX;
import static edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.IMPORTXLSXH;

import com.bbn.openmap.Environment;
import com.bbn.openmap.layer.location.NodusLocationLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.database.ImportProgress;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.database.gui.SQLConsoleMetadata.TableNode;
import edu.uclouvain.core.nodus.database.gui.SQLConsoleOperations.TableAction;
import edu.uclouvain.core.nodus.swing.GUIUtils;
import edu.uclouvain.core.nodus.swing.GridSwing;
import edu.uclouvain.core.nodus.swing.TableSorter;
import edu.uclouvain.core.nodus.utils.NodusFileFilter;
import edu.uclouvain.core.nodus.utils.SoundPlayer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowEvent;
import java.awt.event.WindowListener;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Vector;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextPane;
import javax.swing.JToolBar;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;
import javax.swing.RootPaneContainer;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.text.BadLocationException;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.MutableTreeNode;
import javax.swing.tree.TreePath;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Theme;
import org.fife.ui.rtextarea.RTextScrollPane;

/**
 * SQL console for Nodus. - With support for Nodus specific commands,<br>
 * - Allows the execution of SQL batch files; <br>
 * - Generates SQL statements to gather statistics from Nodus assignments (quantities per mode,
 * ...). <br>
 *
 * <p>List specific (case insensitive) commands understood by Nodus:<br>
 * - CLEARSCENARIO num: Deletes all the tables related to the given scenario id.<br>
 * - CLRSCR : Clears the output console.<br>
 * - DISABLEECHO : If used, the SQL commands will not be echoed in the result area.<br>
 * - DISABLEHEADERS : If used, the headers of SQL outputs will not be displayed.<br>
 * - DISPLAYGRID : Forces the next SQL output to be displayed in grid format.<br>
 * - DISPLAYTEXT : Forces the next SQL output to be displayed in text format.<br>
 * - ENABLEECHO : If used, the SQL commands will be echoed in the result area (default).<br>
 * - ENABLEHEADERS : If used, the headers of SQL outputs will be displayed (default).<br>
 * - EXPORTCSV tableName : Exports a table in CSV format.<br>
 * - EXPORTCSVH tableName : Exports a table in CSV format, the first line containing the field names
 * (header line).<br>
 * - EXPORTDBF tableName : Exports a table in DBF format.<br>
 * - IMPORTPARQUET tableName : Creates/replaces a table from a Parquet file.<br>
 * - EXPORTPARQUET tableName : Exports a table in Parquet format.<br>
 * - EXPORTODS tableName : Exports a table in ODS format.<br>
 * - IMPORTODS tableName : Imports a single-sheet ODS table using the Excel schema convention.<br>
 * - EXPORTXLS tableName : Exports a table in XLS format.<br>
 * - EXPORTXLSX tableName : Exports a table in XLSX format.<br>
 * - EXTRACTSHP FROM shapefile1 TO shapefile2 WHERE sqlCondition : Creates a new shapefile from the
 * output of the SQL where statement performed on a shapefile.<br>
 * - IMPORTCSV tableName : Imports a CSV file. The related empty table must exist in the database.
 * <br>
 * - IMPORTCSVH tableName : Uses first-record column names to map an existing table or infer a new
 * table from all records. Empty fields become SQL NULL.<br>
 * - IMPORTDBF tableName : Imports a DBF file.<br>
 * - IMPORTXLS / IMPORTXLSX tableName : Imports a sheet using DBF column descriptions, an existing
 * table, or an inferred schema with COL1, COL2, etc. column names.<br>
 * - IMPORTXLSH / IMPORTXLSXH / IMPORTODSH tableName : Uses first-row column names and infers a new
 * table, or matches those names to the existing table's columns.<br>
 * - STOP : Convenient command that stops a script. Useful for debugging. <br>
 *
 * <p>Script separators and comments are recognized outside quoted strings and identifiers.
 * The scanner uses the session's string rules and preserves MySQL/MariaDB executable comments.
 * The final command may omit its semicolon. Unclosed quotes or block comments reject the complete
 * batch before execution. Textual @@ substitutions remain
 * supported.
 *
 * <p>Each import accepts one table. Spreadsheet files must contain exactly one sheet and a
 * contiguous rectangular table without merged cells. Rows are checked in source order; incompatible
 * widths or inferred types stop the import and preserve existing data. Existing tables are checked
 * during loading; new inferred tables need one schema pass before loading. Imports detect
 * source-file changes, refuse schema replacements that would discard protected table metadata, and
 * require rollback support before replacing rows in place. Import progress is reported in this
 * console; Cancel import requests rollback until publication starts. Successful imports report
 * their data-record count and elapsed time.
 *
 * <p>Import/export basenames containing spaces can be enclosed in double quotes or backticks, for
 * example {@code IMPORTCSVH "traffic flows"}. The quotes delimit the command argument; the
 * corresponding file is {@code traffic flows.csv} in the project directory. SQL identifiers are
 * quoted for the connected database automatically. CSV commands also accept {@code ENCODING
 * charset} and {@code DELIMITER 'character'} in either order. {@code DELIMITER TAB} selects tabs;
 * {@code DELIMITER AUTO} detects comma, semicolon, tab or pipe on imports only, using at most 64 Ki
 * characters and 20 records. Ambiguous samples require an explicit delimiter. Omitting options
 * retains the Java default charset and comma delimiter. Invalid character sequences or
 * unrepresentable output characters fail without silent replacement.
 *
 * <p>Direct import commands ask before replacing existing tables; direct export commands and
 * EXTRACTSHP ask before overwriting files. Loaded scripts, multi-command batches, and runBatch
 * calls overwrite without prompting.
 *
 * @author Bart Jourquin
 */
public class SQLConsole implements ActionListener, WindowListener, KeyListener {

  private static final String CLEARSCREEN = "CLRSCR";

  private static final String DECIMAL_PLACES_KEY = "sql.decimalPlaces";

  private static String defDirectory;

  private static final String DISABLEECHO = "DISABLEECHO";

  private static final String DISABLEHEADERS = "DISABLEHEADERS";

  private static final String DISPLAYGRID = "DISPLAYGRID";

  private static boolean displayHeaders = true;

  private static final String DISPLAYTEXT = "DISPLAYTEXT";

  private static final String ENABLEECHO = "ENABLEECHO";

  private static final String ENABLEHEADERS = "ENABLEHEADERS";

  private static I18n i18n = Environment.getI18n();

  private static final String STOP = "STOP";

  private static int maxRows = 1000;

  private static final String NL = System.getProperty("line.separator");

  private DatabaseMetaData metaData;

  private JSplitPane ewSplitPane;

  private Window window;

  private GridSwing gridResultArea;

  private int decimalPlaces = 3;

  private SQLConsoleResults.FormattedResult lastQueryResult;

  private final List<TextResult> textResults = new ArrayList<>();

  /** Location of one query result in the text transcript, excluding commands and messages. */
  private static final class TextResult {
    final SQLConsoleResults.FormattedResult result;
    final boolean headers;
    int start;
    int length;

    TextResult(SQLConsoleResults.FormattedResult result, boolean headers, int start, int length) {
      this.result = result;
      this.headers = headers;
      this.start = start;
      this.length = length;
    }
  }

  private JScrollPane resultScrollPane;

  private SQLConsoleHistory history;

  int typeOfResultFormat; // 0: grid; 1: text

  private Color colorButton;

  private JButton jbuttonExecute;

  private JButton jbuttonCancelImport;

  private volatile ImportProgress activeImport;

  private boolean executingCommands;

  private Connection jdbcConnection;

  private JMenuItem menuResultInGrid;

  private JMenuItem menuResultInText;

  private NodusMapPanel nodusMapPanel;

  private NodusProject nodusProject;

  private NodusLocationLayer locationLayer;

  private boolean labelsNeedRefresh;
  private volatile SQLConsoleScript.Syntax scriptSyntax = SQLConsoleScript.Syntax.STANDARD;

  private SQLConsoleOperations operations;

  private JSplitPane nsSplitPane;

  private Cursor oldCursor;

  private JPanel resultPanel = new JPanel();

  private DefaultMutableTreeNode rootNode;

  private String scriptFileName = null;

  private TableSorter sorter;

  private JTable resultTable;

  private RSyntaxTextArea sqlCommandsArea;

  private Statement statement;

  private StatDlg statDlg = null;

  private Style style;

  private StyledDocument doc;

  private DefaultTreeModel treeModel;

  private boolean treeMustBeRefreshed = true;

  private JScrollPane treeScrollPane;

  private JTree tree;

  private RTextScrollPane txtCommandScroll;

  private JTextPane txtResultArea;

  private JScrollPane txtResultScroll;

  private boolean withEcho = true;

  private boolean withGUI = true;

  /**
   * Displays the SQL console and connects it to the project database.
   *
   * @param nodusProject The Nodus project.
   */
  public SQLConsole(NodusProject nodusProject) {
    this(nodusProject, true);
  }

  /**
   * Creates the SQL console and connects it to the project database.
   *
   * @param nodusProject The Nodus project.
   * @param withGUI If false, the GUI will not be displayed, and the user can call runBatch to
   *     execute an SQL batch.
   */
  public SQLConsole(NodusProject nodusProject, boolean withGUI) {
    this(nodusProject, withGUI, null);
  }

  /**
   * Opens the console from Nodus, optionally using the main frame as its owner.
   *
   * @param nodusProject The Nodus project.
   * @param owner The main frame, or null to open a standalone frame.
   */
  public static void open(NodusProject nodusProject, Frame owner) {
    new SQLConsole(nodusProject, true, owner);
  }

  private SQLConsole(NodusProject nodusProject, boolean withGUI, Frame owner) {

    this.withGUI = withGUI;

    if (withGUI) {
      // Only create a console if none exists
      String windowName = getClass().getName();
      for (Window existing : Window.getWindows()) {
        if (windowName.equals(existing.getName()) && existing.isVisible()) {
          existing.requestFocus();
          return;
        }
      }
    }

    this.nodusProject = nodusProject;
    locationLayer = nodusProject.getLocationLayer();
    nodusMapPanel = nodusProject.getNodusMapPanel();
    operations = new SQLConsoleOperations(this, nodusProject, withGUI);

    defDirectory = nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH);

    try {
      int savedDecimalPlaces = Integer.parseInt(nodusProject.getLocalProperty(DECIMAL_PLACES_KEY));
      if (savedDecimalPlaces >= -1 && savedDecimalPlaces <= 20) {
        decimalPlaces = savedDecimalPlaces;
      }
    } catch (NumberFormatException e) {
      // Keep the default if the local setting is absent or malformed.
    }

    // Get the max rows for SQL query results
    maxRows =
        nodusMapPanel == null
            ? 1000
            : Integer.parseInt(
                nodusMapPanel.getNodusProperties().getProperty(NodusC.PROP_MAX_SQL_ROWS, "1000"));

    if (withGUI) {
      initialize(owner);
    } else {
      // Batch execution needs an editor and a result model, but no desktop window.
      sqlCommandsArea = new RSyntaxTextArea();
      gridResultArea = new GridSwing();
    }

    jdbcConnection = nodusProject.getMainJDBCConnection();
    try {
      metaData = jdbcConnection.getMetaData();
      openStatement();
    } catch (SQLException e) {
      e.printStackTrace();
    }

    if (withGUI) {
      refreshTree();
    }
  }

  /** Closes the shared statement used by this console. */
  private void closeStatement() {
    if (statement == null) {
      return;
    }

    try {
      statement.close();
    } catch (SQLException e) {
      e.printStackTrace();
    } finally {
      statement = null;
    }
  }

  /**
   * Opens the shared statement if it is not already available.
   *
   * @return True if the statement is ready to execute SQL.
   */
  private boolean openStatement() {
    if (statement != null) {
      return true;
    }

    try {
      statement = jdbcConnection.createStatement();
      return true;
    } catch (SQLException e) {
      e.printStackTrace();
      return false;
    }
  }

  /**
   * Handles indexed history actions from older integrations.
   *
   * @param ev ActionEvent
   * @hidden
   */
  @Override
  public void actionPerformed(ActionEvent ev) {
    String s = ev.getActionCommand();

    if (s == null) {
      if (ev.getSource() instanceof JMenuItem) {
        s = ((JMenuItem) ev.getSource()).getText();
      }
    }

    if (s != null && s.startsWith("#")) {
      int i = Integer.parseInt(s.substring(1));
      recallRecentCommand(history.get(i));
    }
  }

  /** Recalls a history entry in one undoable editor change. */
  void recallRecentCommand(String command) {
    if (executingCommands) {
      return;
    }
    SQLConsoleScript.HistoryInsertion insertion;
    try {
      insertion =
          SQLConsoleScript.historyInsertion(
              sqlCommandsArea.getText(),
              sqlCommandsArea.getCaretPosition(),
              scriptFileName != null,
              command,
              scriptSyntax);
    } catch (IllegalArgumentException ex) {
      JOptionPane.showMessageDialog(
          window,
          i18n.get(
              SQLConsole.class,
              "Cannot_insert_history",
              "Cannot insert the command. "
                  + "Close any unfinished SQL quotes or block comments first."),
          getWindowTitle(),
          JOptionPane.WARNING_MESSAGE);
      return;
    }

    if (insertion == null) {
      sqlCommandsArea.replaceRange(command, 0, sqlCommandsArea.getDocument().getLength());
      sqlCommandsArea.setCaretPosition(sqlCommandsArea.getDocument().getLength());
      resetScript();
    } else {
      sqlCommandsArea.replaceRange(insertion.text, insertion.offset, insertion.offset);
      sqlCommandsArea.setCaretPosition(insertion.offset + insertion.text.length());
    }
    sqlCommandsArea.requestFocusInWindow();
  }

  private void showRecentCommands() {
    if (executingCommands) {
      return;
    }
    JPopupMenu popup = history.createPopup(this::recallRecentCommand);
    MenuElement[] commands = popup.getSubElements();
    if (commands.length == 0) {
      JMenuItem empty =
          new JMenuItem(i18n.get(SQLConsole.class, "No_recent_commands", "No recent commands"));
      empty.setEnabled(false);
      popup.add(empty);
    }

    popup.show(txtCommandScroll, 0, 0);
    if (commands.length > 0) {
      MenuSelectionManager.defaultManager().setSelectedPath(new MenuElement[] {popup, commands[0]});
    }
  }

  /** Records successful commands in the GUI history. */
  void addToRecent(String command) {
    if (withGUI) {
      runOnEdtAndWait(() -> history.addToRecent(command));
    }
  }

  /** Clears the command text area. */
  private void clearCommands() {
    sqlCommandsArea.setText("");
    resetScript();
  }

  /**
   * Creates the tool bar.
   *
   * @return JToolBar
   */
  private JToolBar createToolBar() {

    JButton jbuttonClear =
        new JButton(i18n.get(SQLConsole.class, "Clear_SQL_Statement", "Clear SQL Statement"));
    GUIUtils.setToolTip(
        jbuttonClear,
        SQLConsole.class,
        "jbuttonClear",
        "Clear the SQL editor and reset the current script.");

    jbuttonClear.addActionListener(
        new ActionListener() {
          @Override
          public void actionPerformed(ActionEvent actionevent) {
            clearCommands();
          }
        });

    jbuttonExecute =
        new JButton(i18n.get(SQLConsole.class, "Execute_SQL_Statement", "Execute SQL Statement"));
    colorButton = jbuttonExecute.getForeground();
    jbuttonExecute.addActionListener(
        new ActionListener() {
          @Override
          public void actionPerformed(ActionEvent actionevent) {
            executeSQLStatements();
          }
        });

    jbuttonCancelImport = new JButton(i18n.get(SQLConsole.class, "Cancel_import", "Cancel import"));
    jbuttonCancelImport.setEnabled(false);
    jbuttonCancelImport.setVisible(false);
    jbuttonCancelImport.addActionListener(event -> cancelImport());

    JButton jbuttonStatistics = new JButton(i18n.get(SQLConsole.class, "Statistics", "Statistics"));
    GUIUtils.setToolTip(
        jbuttonStatistics,
        SQLConsole.class,
        "jbuttonStatistics",
        "Choose assignment statistics and generate their SQL queries.");

    final SQLConsole _this = this;
    jbuttonStatistics.addActionListener(
        new ActionListener() {
          @Override
          public void actionPerformed(ActionEvent actionevent) {
            statDlg = new StatDlg(nodusProject, _this);
            statDlg.setVisible(true);
          }
        });

    JToolBar toolbar = new JToolBar();
    toolbar.addSeparator();
    toolbar.add(jbuttonClear);
    toolbar.addSeparator();
    toolbar.add(jbuttonExecute);
    toolbar.add(jbuttonCancelImport);
    toolbar.addSeparator();
    toolbar.add(jbuttonStatistics);
    toolbar.addSeparator();
    JComboBox<String> precision = new JComboBox<>();
    precision.addItem(i18n.get(SQLConsole.class, "All_decimal_places", "All"));
    for (int i = 0; i <= 20; i++) {
      precision.addItem(Integer.toString(i));
    }
    precision.setSelectedIndex(decimalPlaces + 1);
    nodusProject.setLocalProperty(DECIMAL_PLACES_KEY, decimalPlaces);
    precision.setMaximumSize(precision.getPreferredSize());
    JLabel precisionLabel =
        new JLabel(i18n.get(SQLConsole.class, "Decimal_places", "Decimal places:"));
    precisionLabel.setLabelFor(precision);
    GUIUtils.setToolTip(
        precision,
        SQLConsole.class,
        "decimalPlaces",
        "Maximum displayed decimal places. All keeps full precision; stored values are unchanged.");
    precision.addActionListener(event -> setDecimalPlaces(precision.getSelectedIndex() - 1));
    toolbar.add(precisionLabel);
    toolbar.add(precision);
    jbuttonClear.setAlignmentY(0.5F);
    jbuttonClear.setAlignmentX(0.5F);
    jbuttonExecute.setAlignmentY(0.5F);
    jbuttonExecute.setAlignmentX(0.5F);
    jbuttonCancelImport.setAlignmentY(0.5F);
    jbuttonCancelImport.setAlignmentX(0.5F);
    jbuttonStatistics.setAlignmentY(0.5F);
    jbuttonStatistics.setAlignmentX(0.5F);

    return toolbar;
  }

  /**
   * Displays a message in the result panel.
   *
   * @param head String that will be displayed as header
   * @param msg Message to display
   */
  void displayMessageInResult(String head, String msg) {
    runOnEdtAndWait(
        () -> {
          // For grid result
          lastQueryResult = null;
          gridResultArea.clear();

          String[] g = new String[1];
          g[0] = head;
          gridResultArea.setHead(g);

          g[0] = msg;
          gridResultArea.addRow(g);
          if (typeOfResultFormat == 1) {
            updateTextResult();
          }
        });
  }

  /**
   * Main routine that executes a single SQL statement or batch file. It is also the place where the
   * Nodus specific commands are intercepted and handled.
   *
   * @param batch True when called explicitly through runBatch
   * @return True on success
   */
  boolean execute(boolean batch) {
    return execute(!batch && scriptFileName == null, getSqlCommandsText());
  }

  /** Executes editor text or a menu command with the caller's overwrite policy. */
  private boolean execute(boolean promptForOverwrite, String sqlCommandsText) {
    labelsNeedRefresh = false;
    try {
      return executeCommands(promptForOverwrite, sqlCommandsText);
    } finally {
      if (labelsNeedRefresh && locationLayer != null) {
        SwingUtilities.invokeLater(
            () -> {
              if (locationLayer == nodusProject.getLocationLayer()) {
                locationLayer.reloadLabelsFromDatabase();
              }
            });
      }
    }
  }

  private boolean executeCommands(boolean promptForOverwrite, String sqlCommandsText) {
    setBusy(true);

    // Validate the complete batch before executing even its first command.
    final SQLConsoleScript.ParsedSQLCommands parsed;
    final SQLConsoleScript.Syntax syntax;
    try {
      syntax = readScriptSyntax();
      scriptSyntax = syntax;
      parsed = SQLConsoleScript.parseSQLCommands(sqlCommandsText, syntax);
    } catch (IllegalArgumentException | SQLException failure) {
      if (withGUI) {
        showSingleValueResult("SQL Error", failure.getMessage());
      } else {
        System.err.println(failure.getMessage());
      }
      closeStatement();
      setBusy(false);
      return false;
    }
    if (!openStatement()) {
      setBusy(false);
      return false;
    }

    if (parsed.batchFile) {
      menuResultInText_actionPerformed(null);
    }
    final boolean confirmOverwrite = promptForOverwrite && !parsed.multipleCommands;
    Vector<String> sqlCommands = parsed.commands;

    // Limit the output length of a single line query
    try {
      if (sqlCommands.size() > 1) {
        statement.setMaxRows(0);
      } else {
        statement.setMaxRows(maxRows);
      }
    } catch (SQLException e1) {
      e1.printStackTrace();
      setBusy(false);
      return false;
    }

    // Clear the output zone
    if (withGUI) {
      treeMustBeRefreshed = false;
      clearGuiResults();
    }

    boolean error = false;
    for (String sqlCommand : sqlCommands) {

      if (error) {
        break;
      }

      String sync = sqlCommand.trim().toUpperCase(Locale.ROOT);
      final String nativeSql = SQLConsoleScript.sqlForLayerChecks(sqlCommand, syntax);

      if (SQLConsoleScript.isCommand(sync, ENABLEECHO)) {
        withEcho = true;
        continue;
      }

      if (SQLConsoleScript.isCommand(sync, DISABLEECHO)) {
        withEcho = false;
        continue;
      }

      // Display the command if text display
      if (withGUI) {
        if (withEcho) {
          addToTxtResultArea(sqlCommand + NL, true);
        }
      } else {
        System.out.println(sqlCommand);
      }

      // Intercept Nodus specific commands commands

      if (SQLConsoleScript.isCommand(sync, STOP)) {
        break;
      }

      // Create, Drop, Alter and Rename table commands need to refresh table list
      if ((SQLConsoleScript.startsWithCommand(nativeSql, "CREATE TABLE")
              || SQLConsoleScript.startsWithCommand(nativeSql, "ALTER TABLE")
              || SQLConsoleScript.startsWithCommand(nativeSql, "DROP TABLE")
              || SQLConsoleScript.startsWithCommand(nativeSql, "RENAME TABLE"))
          && withGUI) {
        treeMustBeRefreshed = true;
      }

      // "shutdown compact" is not allowed from the console
      if (SQLConsoleScript.startsWithCommand(sync, "SHUTDOWN COMPACT")) {
        showMessageDialogOnEdt(
            i18n.get(
                SQLConsole.class,
                "Shutdown_not_allowed",
                "'SHUTDOWN COMPACT' not allowed from within the SQL console"),
            NodusC.APPNAME,
            JOptionPane.WARNING_MESSAGE);
        continue;
      }

      if (SQLConsoleScript.isCommand(sync, ENABLEHEADERS)) {
        displayHeaders = true;
        continue;
      }

      if (SQLConsoleScript.isCommand(sync, DISABLEHEADERS)) {
        displayHeaders = false;
        continue;
      }

      if (SQLConsoleScript.isCommand(sync, CLEARSCREEN) && withGUI) {
        clearTextResultArea();
        continue;
      }

      if (SQLConsoleScript.isCommand(sync, DISPLAYGRID) && withGUI) {
        runOnEdtAndWait(menuResultInGrid::doClick);

        continue;
      }

      if (SQLConsoleScript.isCommand(sync, DISPLAYTEXT) && withGUI) {
        runOnEdtAndWait(menuResultInText::doClick);
        continue;
      }

      if (SQLConsoleScript.startsWithCommand(sync, CLEARSCENARIO)) {
        operations.clearScenario(sqlCommand);
        treeMustBeRefreshed = true;
        continue;
      }

      if (SQLConsoleScript.startsWithCommand(sync, EXPORTDBF)) {
        boolean b = operations.importExport(sqlCommand, EXPORTDBF, confirmOverwrite);

        if (b) {
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTDBF)) {
        boolean b = operations.importExport(sqlCommand, IMPORTDBF, confirmOverwrite);

        if (b) {
          treeMustBeRefreshed = true;
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTCSVH)) {
        boolean b = operations.importExport(sqlCommand, IMPORTCSVH, confirmOverwrite);

        if (b) {
          treeMustBeRefreshed = true;
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTCSV)) {
        boolean b = operations.importExport(sqlCommand, IMPORTCSV, confirmOverwrite);

        if (b) {
          treeMustBeRefreshed = true;
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, EXPORTCSVH)) {
        boolean b = operations.importExport(sqlCommand, EXPORTCSVH, confirmOverwrite);

        if (b) {
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, EXPORTCSV)) {
        boolean b = operations.importExport(sqlCommand, EXPORTCSV, confirmOverwrite);

        if (b) {
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTPARQUET)) {
        if (!operations.importExport(sqlCommand, IMPORTPARQUET, confirmOverwrite)) {
          setBusy(false);
          return false;
        }
        treeMustBeRefreshed = true;
        continue;
      }

      if (SQLConsoleScript.startsWithCommand(sync, EXPORTPARQUET)) {
        if (!operations.importExport(sqlCommand, EXPORTPARQUET, confirmOverwrite)) {
          setBusy(false);
          return false;
        }

        continue;
      }

      if (SQLConsoleScript.startsWithCommand(sync, EXPORTODS)) {
        if (!operations.importExport(sqlCommand, EXPORTODS, confirmOverwrite)) {
          setBusy(false);
          return false;
        }

        continue;
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTODSH)) {
        if (!operations.importExport(sqlCommand, IMPORTODSH, confirmOverwrite)) {
          setBusy(false);
          return false;
        }
        treeMustBeRefreshed = true;
        continue;
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTODS)) {
        if (!operations.importExport(sqlCommand, IMPORTODS, confirmOverwrite)) {
          setBusy(false);
          return false;
        }
        treeMustBeRefreshed = true;
        continue;
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTXLSXH)) {
        if (!operations.importExport(sqlCommand, IMPORTXLSXH, confirmOverwrite)) {
          setBusy(false);
          return false;
        }
        treeMustBeRefreshed = true;
        continue;
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTXLSX)) {
        boolean b = operations.importExport(sqlCommand, IMPORTXLSX, confirmOverwrite);

        if (b) {
          treeMustBeRefreshed = true;
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, EXPORTXLSX)) {
        boolean b = operations.importExport(sqlCommand, EXPORTXLSX, confirmOverwrite);

        if (b) {
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTXLSH)) {
        if (!operations.importExport(sqlCommand, IMPORTXLSH, confirmOverwrite)) {
          setBusy(false);
          return false;
        }
        treeMustBeRefreshed = true;
        continue;
      }

      if (SQLConsoleScript.startsWithCommand(sync, IMPORTXLS)) {
        boolean b = operations.importExport(sqlCommand, IMPORTXLS, confirmOverwrite);

        if (b) {
          treeMustBeRefreshed = true;
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, EXPORTXLS)) {
        boolean b = operations.importExport(sqlCommand, EXPORTXLS, confirmOverwrite);

        if (b) {
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(sync, EXTRACTSHP)) {
        boolean b = operations.extractShp(sqlCommand, confirmOverwrite);

        if (b) {
          continue;
        } else {
          setBusy(false);
          return false;
        }
      }

      // Intercept delete/insert commands for nodus layers
      if (SQLConsoleScript.startsWithCommand(nativeSql, "DELETE")) {
        boolean b = operations.isDeleteAllowed(nativeSql);

        if (!b) {
          setBusy(false);
          return false;
        }
      }

      if (SQLConsoleScript.startsWithCommand(nativeSql, "INSERT")) {
        boolean b = operations.isInsertAllowed(nativeSql);

        if (!b) {
          setBusy(false);
          return false;
        }
      }

      clearGridResultArea();

      String[] g = new String[1];

      Savepoint savepoint = null;
      try {
        if (syntax.postgres && !jdbcConnection.getAutoCommit()) {
          savepoint = jdbcConnection.setSavepoint();
        }
        statement.execute(sqlCommand);

        int r = statement.getUpdateCount();

        if (r == -1) {
          // Is a ResultSet
          formatResultSet(statement, maxRows);
        } else {
          // Is an update
          g[0] = "update count";
          if (!withGUI) {
            System.out.print(g[0] + ": ");
          }

          g[0] = "" + r;
          if (withGUI) {
            showSingleValueResult("update count", g[0]);
          } else {
            System.out.println(g[0]);
          }
        }

        if (sqlCommands.size() <= 1) {
          addToRecent(sqlCommandsText);
        }

        if (!jdbcConnection.getAutoCommit()) {
          jdbcConnection.commit();
        }
        labelsNeedRefresh |= mayChangeLabels(nativeSql, r);

      } catch (SQLException e) {

        if (savepoint != null) {
          try {
            jdbcConnection.rollback(savepoint);
            jdbcConnection.releaseSavepoint(savepoint);
          } catch (SQLException recovery) {
            e.addSuppressed(recovery);
          }
        }
        error = true;
        String s = e.getMessage() + "\n";
        s += sqlCommand + "\n";
        s += " / Error Code: " + e.getErrorCode();
        s += " / State: " + e.getSQLState();
        String dropSuggestion =
            SQLConsoleOperations.quotedDropSuggestion(jdbcConnection, sqlCommand);
        if (dropSuggestion != null) {
          s += NL
              + i18n.get(
                  SQLConsole.class,
                  "Quote_hyphenated_table_name",
                  "Quote the hyphenated table name in SQL.")
              + NL
              + dropSuggestion
              + ";";
        }

        if (withGUI) {
          showSingleValueResult("SQL Error", s);
        } else {
          System.err.println(s);
        }
      }

      updateTextResult();
    } // end of list iteration

    setBusy(false);
    if (error) {
      return false;
    }
    return true;
  }

  /** Reads the string modes that affect parsing before any script statement executes. */
  private SQLConsoleScript.Syntax readScriptSyntax() throws SQLException {
    if (metaData == null) {
      return SQLConsoleScript.Syntax.STANDARD;
    }
    String product = metaData.getDatabaseProductName().toLowerCase(Locale.ROOT);
    if (product.contains("mysql") || product.contains("mariadb")) {
      try (Statement query = jdbcConnection.createStatement();
          ResultSet result = query.executeQuery("SELECT @@SESSION.sql_mode")) {
        if (!result.next()) {
          throw new SQLException("Could not read the SQL session mode");
        }
        List<String> modes = List.of(result.getString(1).split(","));
        boolean backslashes = !modes.contains("NO_BACKSLASH_ESCAPES");
        return new SQLConsoleScript.Syntax(
            true, false, backslashes, backslashes && !modes.contains("ANSI_QUOTES"));
      }
    }
    if (product.contains("postgresql")) {
      boolean escaped = jdbcConnection.isWrapperFor(org.postgresql.PGConnection.class)
          && "off".equals(jdbcConnection.unwrap(org.postgresql.PGConnection.class)
              .getParameterStatus("standard_conforming_strings"));
      return new SQLConsoleScript.Syntax(false, true, escaped, false);
    }
    return SQLConsoleScript.Syntax.STANDARD;
  }

  private static boolean mayChangeLabels(String command, int updateCount) {
    if (updateCount > 0
        || SQLConsoleScript.startsWithCommand(command, "TRUNCATE")
        || SQLConsoleScript.startsWithCommand(command, "CALL")) {
      return true;
    }
    // Some writes return rows instead of an update count, e.g. UPDATE ... RETURNING.
    return updateCount == -1
        && List.of("UPDATE", "INSERT", "DELETE", "MERGE", "REPLACE", "WITH")
            .stream()
            .anyMatch(keyword -> SQLConsoleScript.startsWithCommand(command, keyword));
  }

  /** Starts background execution of the current selection or script in the SQL editor. */
  private void executeSQLStatements() {
    executeInBackground(() -> execute(false), true);
  }

  /** Runs a command off the EDT and refreshes the table tree after schema changes. */
  private void executeInBackground(Callable<Boolean> command, boolean fromEditor) {
    if (executingCommands) {
      return;
    }
    executingCommands = true;

    final long start = System.currentTimeMillis();
    final int pos = sqlCommandsArea.getCaretPosition();

    SwingWorker<Boolean, Void> worker =
        new SwingWorker<Boolean, Void>() {
          @Override
          protected Boolean doInBackground() {
            try {
              return command.call();
            } catch (Exception failure) {
              setBusy(false);
              displayMessageInResult(
                  i18n.get(SQLConsole.class, "Error", "Error"), failure.getMessage());
              return false;
            }
          }

          @Override
          protected void done() {
            executingCommands = false;
            gridResultArea.fireTableChanged(null);

            if (fromEditor) {
              // Deselect commands executed from the editor.
              int end = sqlCommandsArea.getSelectionEnd();
              sqlCommandsArea.setSelectionStart(end);
              sqlCommandsArea.setSelectionEnd(end);
              sqlCommandsArea.setCaretPosition(pos);
              sqlCommandsArea.moveCaretPosition(pos);
            }

            // Play a sound if query was long
            long stop = System.currentTimeMillis();
            long duration = (stop - start) / 1000;
            if (duration >= 5 && nodusMapPanel != null) {
              nodusMapPanel.getSoundPlayer().play(SoundPlayer.SOUND_DING);
            }

            if (treeMustBeRefreshed && window != null && window.isDisplayable()) {
              refreshTree();
            }
          }
        };

    worker.execute();
  }

  /** Starts progress reporting for one import, without creating another window. */
  ImportProgress beginImport(String operation, String table) {
    ImportProgress progress =
        new ImportProgress(value -> importProgressUpdated(operation, table, value));
    activeImport = progress;
    if (withGUI) {
      runOnEdtAndWait(
          () -> {
            jbuttonCancelImport.setText(
                i18n.get(SQLConsole.class, "Cancel_import", "Cancel import"));
            jbuttonCancelImport.setEnabled(true);
            jbuttonCancelImport.setVisible(true);
          });
    }
    return progress;
  }

  /** Releases the import's cancellation control after success, rollback or failure. */
  void endImport(ImportProgress progress) {
    if (activeImport == progress) {
      activeImport = null;
      if (withGUI) {
        runOnEdtAndWait(
            () -> {
              jbuttonCancelImport.setEnabled(false);
              jbuttonCancelImport.setVisible(false);
            });
      }
    }
  }

  /**
   * Requests cancellation of the active file import; cleanup completes on its worker thread.
   *
   * @return false if no import is running or publication has already started
   */
  public boolean cancelImport() {
    ImportProgress progress = activeImport;
    if (progress == null || !progress.cancel()) {
      return false;
    }
    if (withGUI) {
      runOnEdtAndWait(
          () -> {
            jbuttonCancelImport.setEnabled(false);
            jbuttonCancelImport.setText(
                i18n.get(SQLConsole.class, "Cancelling_import", "Cancelling…"));
          });
    }
    return true;
  }

  /**
   * Receives throttled import progress on the importing thread; Swing changes run on the EDT.
   *
   * @param operation import command being executed
   * @param table destination table name
   * @param progress current phase, counts and cancellation control
   */
  protected void importProgressUpdated(String operation, String table, ImportProgress progress) {
    if (withGUI) {
      String phase =
          i18n.get(SQLConsole.class, "Import_" + progress.getPhase(), progress.getPhase());
      String message =
          MessageFormat.format(
              i18n.get(SQLConsole.class, "Import_progress", "{0} \"{1}\": {2} records ({3} s)."),
              phase,
              table,
              progress.getPhase().equals("Inferring")
                  ? progress.getScanned()
                  : progress.getRecords(),
              String.format(java.util.Locale.ROOT, "%.1f", progress.getElapsedSeconds()));
      runOnEdtAndWait(
          () -> {
            displayMessageInResult(operation, message);
            gridResultArea.fireTableChanged(null);
            if (progress.getPhase().equals("Finishing")) {
              jbuttonCancelImport.setEnabled(false);
            }
          });
    }
  }

  /**
   * Formats a ResultSet to display.
   *
   * @param stmt Statement
   * @param maxRows int
   */
  private void formatResultSet(Statement stmt, int maxRows) {
    try {
      SQLConsoleResults.FormattedResult result = SQLConsoleResults.read(stmt, maxRows);
      if (result == null) {
        showSingleValueResult(
            i18n.get(SQLConsole.class, "Result", "Result"),
            i18n.get(SQLConsole.class, "empty", "(empty)"));
      } else {
        applyFormattedResultSet(result);
      }
    } catch (SQLException e) {
      e.printStackTrace();
    }
  }

  /**
   * Returns the standalone frame of this SQL console.
   *
   * @return The frame, or null if the console was created without a standalone frame.
   */
  public JFrame getFrame() {
    return window instanceof JFrame ? (JFrame) window : null;
  }

  /**
   * Returns the command area component of this SQL console.
   *
   * @return JTextArea.
   */
  public JTextArea getSqlCommandArea() {
    return sqlCommandsArea;
  }

  /** Runs file and table overwrite confirmations on the EDT before any destructive work. */
  boolean confirmOverwrite(String message) {
    FutureTask<Integer> prompt = new FutureTask<>(() -> showOverwriteDialog(message));
    try {
      // Commands run on a worker; a console without its own window can also run desktop batches.
      if (SwingUtilities.isEventDispatchThread()) {
        prompt.run();
      } else {
        SwingUtilities.invokeAndWait(prompt);
      }
      return prompt.get() == JOptionPane.YES_OPTION;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      return false;
    } catch (Exception ex) {
      ex.printStackTrace();
      return false;
    }
  }

  /**
   * Displays the overwrite prompt on the EDT, with Cancel selected by default.
   *
   * @param message The localized message identifying the table or files to replace.
   * @return The selected option, or CLOSED_OPTION when confirmation is unavailable.
   */
  protected int showOverwriteDialog(String message) {
    if (GraphicsEnvironment.isHeadless()) {
      return JOptionPane.CLOSED_OPTION;
    }
    Object[] options = {
      i18n.get(SQLConsole.class, "Replace", "Replace"),
      i18n.get(SQLConsole.class, "Cancel", "Cancel")
    };
    return JOptionPane.showOptionDialog(
        window,
        message,
        i18n.get(SQLConsole.class, "Confirm_overwrite", "Confirm overwrite"),
        JOptionPane.YES_NO_OPTION,
        JOptionPane.WARNING_MESSAGE,
        null,
        options,
        options[1]);
  }

  /** Initializes main GUI. */
  private void initGUI(Container contentPane) {
    JPanel commandPanel = new JPanel();

    nsSplitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, commandPanel, resultPanel);
    nsSplitPane.setContinuousLayout(true);

    commandPanel.setLayout(new BorderLayout());
    resultPanel.setLayout(new BorderLayout());

    sqlCommandsArea = new RSyntaxTextArea();
    sqlCommandsArea.setSyntaxEditingStyle("text/NodusSQL");
    sqlCommandsArea.setHighlightCurrentLine(true);
    sqlCommandsArea.setTabSize(4);
    sqlCommandsArea.setMargin(new Insets(5, 5, 5, 5));
    sqlCommandsArea.addKeyListener(this);
    txtCommandScroll = new RTextScrollPane(sqlCommandsArea);
    commandPanel.add(txtCommandScroll, BorderLayout.CENTER);

    txtResultArea = new JTextPane();
    txtResultArea.setEditable(false);
    txtResultArea.setMargin(new Insets(5, 5, 5, 5));
    txtResultArea.setFont(new Font("monospaced", Font.PLAIN, 12));
    JPanel noWrapPanel = new JPanel(new BorderLayout());
    noWrapPanel.add(txtResultArea);
    txtResultScroll = new JScrollPane(noWrapPanel);
    txtResultScroll.getVerticalScrollBar().setUnitIncrement(16);

    doc = txtResultArea.getStyledDocument();
    style = txtResultArea.addStyle("SQL result", null);

    // Apply theme
    try (InputStream in = NodusMapPanel.class.getResourceAsStream("eclipse.xml")) {
      if (in != null) {
        Theme theme = Theme.load(in);
        theme.apply(sqlCommandsArea);
      }
    } catch (IOException ioe) { // Should never happen
      ioe.printStackTrace();
    }

    gridResultArea = new GridSwing();
    sorter = new TableSorter(gridResultArea);
    resultTable = new JTable(sorter);
    resultScrollPane = new JScrollPane(resultTable);

    resultPanel.add(resultScrollPane, BorderLayout.CENTER);

    // Set up the tree
    rootNode = new DefaultMutableTreeNode("Connection");
    treeModel = new DefaultTreeModel(rootNode);
    tree = new JTree(treeModel);
    tree.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent event) {
            showTableMenu(event);
          }

          @Override
          public void mouseReleased(MouseEvent event) {
            showTableMenu(event);
          }
        });
    treeScrollPane = new JScrollPane(tree);

    treeScrollPane.setPreferredSize(new Dimension(120, 400));
    treeScrollPane.setMinimumSize(new Dimension(70, 100));
    txtCommandScroll.setPreferredSize(new Dimension(360, 100));
    txtCommandScroll.setMinimumSize(new Dimension(180, 100));
    resultScrollPane.setPreferredSize(new Dimension(460, 300));

    ewSplitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treeScrollPane, nsSplitPane);
    ewSplitPane.setContinuousLayout(true);

    contentPane.add(ewSplitPane, BorderLayout.CENTER);
  }

  /** Uses the row under the pointer, even when a different row was selected. */
  private void showTableMenu(MouseEvent event) {
    if (!event.isPopupTrigger()) {
      return;
    }
    TreePath path = tree.getPathForLocation(event.getX(), event.getY());
    if (path == null || !(path.getLastPathComponent() instanceof TableNode)) {
      return;
    }
    tree.setSelectionPath(path);
    JPopupMenu menu = createTableMenu((TableNode) path.getLastPathComponent());
    if (menu != null) {
      menu.show(tree, event.getX(), event.getY());
    }
  }

  /** Offers exports for all table rows and protects layer tables from rename and drop. */
  private JPopupMenu createTableMenu(TableNode table) {
    if (!isCurrentTable(table)) {
      return null;
    }
    JPopupMenu menu = new JPopupMenu();
    menu.add(createTableExportMenu(table));
    JMenuItem copy = new JMenuItem(i18n.get(SQLConsole.class, "Copy_table", "Copy table…"));
    copy.addActionListener(event -> promptTableName(table, TableAction.COPY, copy.getText()));
    menu.add(copy);
    if (!operations.isLayerTable(table.name())) {
      JMenuItem rename = new JMenuItem(i18n.get(SQLConsole.class, "Rename_table", "Rename table…"));
      rename.addActionListener(
          event -> promptTableName(table, TableAction.RENAME, rename.getText()));
      menu.add(rename);
      JMenuItem drop = new JMenuItem(i18n.get(SQLConsole.class, "Drop_table", "Drop table…"));
      drop.addActionListener(event -> promptDropTable(table, drop.getText()));
      menu.add(drop);
    }
    return menu;
  }

  /** Lists the formats supported by the console's export commands. */
  private JMenu createTableExportMenu(TableNode table) {
    JMenu menu = new JMenu(i18n.get(SQLConsole.class, "Export_table", "Export"));
    addExportItem(menu, table, EXPORTDBF, "DBF");
    addExportItem(menu, table, EXPORTCSV, i18n.get(SQLConsole.class, "Export_csv", "CSV"));
    addExportItem(
        menu,
        table,
        EXPORTCSVH,
        i18n.get(SQLConsole.class, "Export_csv_headers", "CSV with column names"));
    addExportItem(menu, table, EXPORTXLS, "Excel (.xls)");
    addExportItem(menu, table, EXPORTXLSX, "Excel (.xlsx)");
    addExportItem(menu, table, EXPORTODS, "OpenDocument (.ods)");
    addExportItem(menu, table, EXPORTPARQUET, "Parquet");
    return menu;
  }

  /** Connects a format choice to the export command for the selected table. */
  private void addExportItem(JMenu menu, TableNode table, String operation, String label) {
    JMenuItem item = new JMenuItem(label);
    item.addActionListener(
        event -> {
          if (isCurrentTable(table)) {
            executeInBackground(
                () -> execute(
                    true, operations.tableExportCommand(jdbcConnection, table, operation)),
                false);
          }
        });
    menu.add(item);
  }

  /** Runs a table action without replacing or executing the text in the editor. */
  private void executeTableAction(TableNode table, TableAction action, String newName) {
    executeInBackground(
        () -> {
          String command = operations.tableActionSql(jdbcConnection, table, action, newName);
          return command == null || execute(true, command);
        },
        false);
  }

  private boolean isCurrentTable(TableNode table) {
    return !executingCommands && table.getParent() == rootNode;
  }

  private void promptTableName(TableNode table, TableAction action, String title) {
    boolean copy = action == TableAction.COPY;
    String message =
        copy
            ? i18n.get(SQLConsole.class, "Copy_table_name", "Enter a name for the copy of {0}.")
            : i18n.get(SQLConsole.class, "New_table_name", "Enter a new name for {0}.");
    String prompt = MessageFormat.format(message, table.qualifiedLabel());
    String suggested = copy ? table.name() + "_copy" : table.name();
    Object name =
        JOptionPane.showInputDialog(
            window, prompt, title, JOptionPane.QUESTION_MESSAGE, null, null, suggested);
    if (name != null && isCurrentTable(table)) {
      executeTableAction(table, action, name.toString().strip());
    }
  }

  private void promptDropTable(TableNode table, String title) {
    String prompt =
        MessageFormat.format(
            i18n.get(
                SQLConsole.class,
                "Confirm_drop_table",
                "Drop table {0}? Its data will be permanently deleted."),
            table.qualifiedLabel());
    Object[] options = {
      i18n.get(SQLConsole.class, "Drop", "Drop"), i18n.get(SQLConsole.class, "Cancel", "Cancel")
    };
    int choice =
        JOptionPane.showOptionDialog(
            window,
            prompt,
            title,
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            options,
            options[1]);
    if (choice == JOptionPane.YES_OPTION && isCurrentTable(table)) {
      executeTableAction(table, TableAction.DROP, null);
    }
  }

  /** Creates the GUI. */
  private void initialize(Frame owner) {
    final String title = i18n.get(SQLConsole.class, "SQL_Console", "SQL Console");
    window = owner == null ? new JFrame(title) : new JDialog(owner, title, false);
    window.setName(getClass().getName());
    window.setIconImage(
        Toolkit.getDefaultToolkit().createImage(NodusMapPanel.class.getResource("nodus.png")));
    window.addWindowListener(this);

    final Container contentPane = ((RootPaneContainer) window).getContentPane();
    contentPane.add(
        createWindowHeader(
            Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx(),
            owner == null ? KeyEvent.VK_Q : KeyEvent.VK_W),
        BorderLayout.NORTH);
    initGUI(contentPane);
    window.pack();
    oldCursor = window.getCursor();

    history = new SQLConsoleHistory(nodusProject);
    Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
    Dimension size = new Dimension((int) (screen.width * 0.66), (int) (screen.height * 0.66));
    if (screen.width >= 640) {
      window.setSize(size);
      window.setLocation((screen.width - size.width) / 2, (screen.height - size.height) / 2);
    } else {
      window.setLocation(0, 0);
      window.setSize(screen);
    }

    history.loadHistory();
    GUIUtils.installToolTips(this, window);
    window.setVisible(true);
    sqlCommandsArea.requestFocus();
  }

  /** Places the menu in the console itself, above the command toolbar. */
  private JPanel createWindowHeader(int shortcutMask, int closeKey) {
    JPanel header = new JPanel(new BorderLayout());
    header.add(createMenuBar(shortcutMask, closeKey), BorderLayout.NORTH);
    header.add(createToolBar(), BorderLayout.CENTER);
    return header;
  }

  /** Builds the File and View menus with shortcuts scoped to the console window. */
  private JMenuBar createMenuBar(int shortcutMask, int closeKey) {
    JMenuItem menuOpenScript =
        new JMenuItem(i18n.get(SQLConsole.class, "Open_script", "Open script"));
    menuOpenScript.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, shortcutMask));
    menuOpenScript.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            menuOpenScript_actionPerformed(e);
          }
        });

    JMenuItem menuSaveScript =
        new JMenuItem(i18n.get(SQLConsole.class, "Save_script", "Save script"));
    menuSaveScript.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, shortcutMask));
    menuSaveScript.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            menuSaveScript_actionPerformed(e);
          }
        });

    JMenuItem menuSaveScriptAs =
        new JMenuItem(i18n.get(SQLConsole.class, "Save_script_as", "Save script as"));
    menuSaveScriptAs.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            menuSaveScriptAs_actionPerformed(e);
          }
        });

    JMenuItem menuSaveResult =
        new JMenuItem(i18n.get(SQLConsole.class, "Save_result", "Save result"));
    menuSaveResult.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            menuSaveResult_actionPerformed(e);
          }
        });

    JMenuItem menuPurge =
        new JMenuItem(i18n.get(SQLConsole.class, "Purge_project", "Purge project"));
    menuPurge.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            menuPurge_actionPerformed(e);
          }
        });

    JMenuItem menuExit = new JMenuItem(i18n.get(SQLConsole.class, "Exit", "Exit"));
    menuExit.setAccelerator(KeyStroke.getKeyStroke(closeKey, shortcutMask));
    menuExit.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            menuExit_actionPerformed(e);
          }
        });

    JMenu menuFile = new JMenu(i18n.get(SQLConsole.class, "File", "File"));
    GUIUtils.setToolTip(
        menuFile,
        SQLConsole.class,
        "menuFile",
        "Open, save, or export SQL console files and results.");
    menuFile.add(menuOpenScript);
    menuFile.add(menuSaveScript);
    menuFile.add(menuSaveScriptAs);
    menuFile.add(menuSaveResult);
    menuFile.add(menuPurge);
    menuFile.add(menuExit);

    JMenuBar bar = new JMenuBar();
    bar.add(menuFile);

    JMenuItem menuRefreshTree =
        new JMenuItem(i18n.get(SQLConsole.class, "Refresh_tree", "Refresh tree"));
    menuRefreshTree.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            menuRefreshTree_actionPerformed(e);
          }
        });

    menuResultInGrid =
        new JMenuItem(i18n.get(SQLConsole.class, "Results_in_grid", "Results in grid"));

    menuResultInGrid.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            menuResultInGrid_actionPerformed(e);
          }
        });

    menuResultInText =
        new JMenuItem(i18n.get(SQLConsole.class, "Results_in_text", "Results in text"));
    menuResultInText.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            menuResultInText_actionPerformed(e);
          }
        });

    JMenu menuView = new JMenu(i18n.get(SQLConsole.class, "View", "View"));
    GUIUtils.setToolTip(
        menuView,
        SQLConsole.class,
        "menuView",
        "Refresh the database tree or change the result display.");
    menuView.add(menuRefreshTree);
    menuView.add(menuResultInGrid);
    menuView.add(menuResultInText);
    menuView.addSeparator();
    JMenuItem menuCommandHistory =
        new JMenuItem(i18n.get(SQLConsole.class, "Command_history", "Command history…"));
    menuCommandHistory.setAccelerator(
        KeyStroke.getKeyStroke(KeyEvent.VK_H, shortcutMask | InputEvent.SHIFT_DOWN_MASK));
    menuCommandHistory.addActionListener(event -> showRecentCommands());
    menuView.add(menuCommandHistory);
    bar.add(menuView);

    return bar;
  }

  /** Returns the current title of the console's window. */
  private String getWindowTitle() {
    return window instanceof Dialog ? ((Dialog) window).getTitle() : ((Frame) window).getTitle();
  }

  /** Updates the title to reflect the script currently open in the console. */
  private void setWindowTitle(String title) {
    if (window instanceof Dialog) {
      ((Dialog) window).setTitle(title);
    } else {
      ((Frame) window).setTitle(title);
    }
  }

  /**
   * Handle F5 and Ctrl + Enter.
   *
   * @hidden
   */
  @Override
  public void keyPressed(KeyEvent evt) {
    // F5 key for Refresh tree
    if (evt.getKeyCode() == KeyEvent.VK_F5) {
      evt.consume();
      refreshTree();
    }

    // Ctrl + Enter to execute SQL statement
    if (evt.getKeyCode() == KeyEvent.VK_ENTER && (evt.isControlDown() || evt.isMetaDown())) {
      evt.consume();
      executeSQLStatements();
    }
  }

  /**
   * .
   *
   * @hidden
   */
  @Override
  public void keyReleased(KeyEvent k) {
    // Must be overridden
  }

  /**
   * .
   *
   * @hidden
   */
  @Override
  public void keyTyped(KeyEvent evt) {
    // Must be overridden
  }

  /** Replaces the visible tree contents with a freshly rebuilt detached root. */
  private void applyTreeRoot(DefaultMutableTreeNode rebuiltRoot) {
    rootNode.removeAllChildren();
    rootNode.setUserObject(rebuiltRoot.getUserObject());

    while (rebuiltRoot.getChildCount() > 0) {
      rootNode.add((MutableTreeNode) rebuiltRoot.getFirstChild());
    }

    treeModel.nodeStructureChanged(rootNode);
  }

  /**
   * Exit the console.
   *
   * @param e ActionEvent
   */
  private void menuExit_actionPerformed(ActionEvent e) {
    windowClosing(null);
  }

  /**
   * Open SQL command batch file and load it into command text area.
   *
   * @param e ActionEvent
   */
  private void menuOpenScript_actionPerformed(ActionEvent e) {
    JFileChooser f = new JFileChooser(".");
    f.setFileFilter(
        new NodusFileFilter(
            NodusC.TYPE_SQL, i18n.get(SQLConsole.class, "SQL_command_files", "SQL command files")));

    f.setDialogTitle(i18n.get(SQLConsole.class, "Open_Script_", "Open Script..."));

    if (defDirectory != null) {
      f.setCurrentDirectory(new File(defDirectory));
    }

    int option = f.showOpenDialog(window);
    if (option == JFileChooser.APPROVE_OPTION) {
      File file = f.getSelectedFile();
      if (file != null) {
        loadScript(file);
      }
    }
  }

  /** Loads a script and remembers its origin even if it contains only one command. */
  void loadScript(File file) {
    scriptFileName = file.getAbsolutePath();
    if (withGUI) {
      String name = nodusMapPanel.getDisplayFullPath() ? scriptFileName : file.getName();
      setWindowTitle(i18n.get(SQLConsole.class, "SQL_Console", "SQL Console") + " [" + name + "]");
    }
    sqlCommandsArea.setText(SQLConsoleScript.readFile(scriptFileName));
    sqlCommandsArea.setCaretPosition(0);
  }

  /**
   * Drops all project related tables from database.
   *
   * @param e ActionEvent
   */
  private void menuPurge_actionPerformed(ActionEvent e) {
    int answer =
        JOptionPane.showConfirmDialog(
            window,
            i18n.get(
                SQLConsole.class,
                "Do_you_really_want_to_drop_all_the_project_related_tables",
                "Do you really want to drop all the project related tables?"),
            NodusC.APPNAME,
            JOptionPane.YES_NO_OPTION);

    if (answer == JOptionPane.YES_OPTION) {

      // drop node tables
      NodusEsriLayer[] layer = nodusProject.getNodeLayers();

      for (NodusEsriLayer element : layer) {
        JDBCUtils.dropTable(element.getTableName());
      }

      // drop node link tables
      layer = nodusProject.getLinkLayers();

      for (NodusEsriLayer element : layer) {
        JDBCUtils.dropTable(element.getTableName());
      }

      // Drop O-D table
      String defValue =
          nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_OD;
      JDBCUtils.dropTable(nodusProject.getLocalProperty(NodusC.PROP_EXC_TABLE, defValue));

      // Drop exclusions
      defValue = nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_EXC;
      JDBCUtils.dropTable(nodusProject.getLocalProperty(NodusC.PROP_EXC_TABLE, defValue));

      // Drop assignment results
      for (int scenario = 0; scenario < NodusC.MAXSCENARIOS; scenario++) {
        nodusProject.removeScenario(scenario);
      }

      // Now close project
      windowClosing(null);
      nodusProject.close();
    }
  }

  /**
   * Refresh the tables/fields tree.
   *
   * @param e ActionEvent
   */
  private void menuRefreshTree_actionPerformed(ActionEvent e) {
    refreshTree();
  }

  /**
   * Tells the console to display the results in a grid.
   *
   * @param e ActionEvent
   */
  private void menuResultInGrid_actionPerformed(ActionEvent e) {
    typeOfResultFormat = 0;
    resultPanel.removeAll();
    resultPanel.add(resultScrollPane, BorderLayout.CENTER);
    resultPanel.doLayout();
    gridResultArea.fireTableChanged(null);
    resultPanel.repaint();
  }

  /**
   * Menu command to select the text formatting of results.
   *
   * @param e ActionEvent
   */
  private void menuResultInText_actionPerformed(ActionEvent e) {

    typeOfResultFormat = 1;
    if (!withGUI) {
      return;
    }

    resultPanel.removeAll();
    resultPanel.add(txtResultScroll, BorderLayout.CENTER);
    resultPanel.doLayout();
    resultPanel.repaint();
  }

  /**
   * Save the result of a query in a text file.
   *
   * @param e ActionEvent
   */
  private void menuSaveResult_actionPerformed(ActionEvent e) {
    JFileChooser f = new JFileChooser(".");

    f.setFileFilter(new NodusFileFilter(NodusC.TYPE_TXT, "SQL results"));

    f.setDialogTitle(i18n.get(SQLConsole.class, "Save_result_", "Save result..."));

    if (defDirectory != null) {
      f.setCurrentDirectory(new File(defDirectory));
    }

    int option = f.showSaveDialog(window);

    if (option == JFileChooser.APPROVE_OPTION) {
      File file = f.getSelectedFile();

      if (file != null) {
        String fileName = file.getAbsolutePath();
        if (file.getName().lastIndexOf(".") == -1) {
          fileName += NodusC.TYPE_TXT;
        }
        if (!operations.confirmFileOverwrite(new File(fileName))) {
          return;
        }

        boolean isGrid = true;
        if (typeOfResultFormat == 1) {
          isGrid = false;
        }

        if (isGrid) {
          menuResultInText_actionPerformed(null);
        }

        SQLConsoleScript.writeFile(fileName, txtResultArea.getText());

        if (isGrid) {
          menuResultInGrid_actionPerformed(null);
        }
      }
    }
  }

  /**
   * Save the content of the command text area in a SQL text file.
   *
   * @param e ActionEvent
   */
  private void menuSaveScript_actionPerformed(ActionEvent e) {

    if (scriptFileName == null) {
      saveScriptAs();

    } else {
      SQLConsoleScript.writeFile(scriptFileName, sqlCommandsArea.getText());
    }
  }

  /** Save As the content of the command text area in a SQL text file. */
  private void menuSaveScriptAs_actionPerformed(ActionEvent e) {
    saveScriptAs();
  }

  /** Clear all existing nodes from the tree model and rebuild from scratch. */
  private void refreshTree() {
    if (executingCommands) {
      return;
    }

    final Cursor oldC = treeScrollPane.getCursor();
    rootNode.removeAllChildren();
    treeModel.nodeStructureChanged(rootNode);
    treeScrollPane.setCursor(new Cursor(Cursor.WAIT_CURSOR));

    SwingWorker<DefaultMutableTreeNode, Void> worker =
        new SwingWorker<DefaultMutableTreeNode, Void>() {
          @Override
          protected DefaultMutableTreeNode doInBackground() {
            return SQLConsoleMetadata.build(jdbcConnection, metaData);
          }

          @Override
          protected void done() {
            try {
              applyTreeRoot(get());
            } catch (Exception e) {
              e.printStackTrace();
            } finally {
              treeScrollPane.setCursor(oldC);
            }
          }
        };

    worker.execute();
  }

  /** Resets the command area, tell it it doesn't contain a script anymore. */
  public void resetScript() {
    scriptFileName = null;
    if (withGUI) {
      setWindowTitle(i18n.get(SQLConsole.class, "SQL_Console", "SQL Console"));
    }
  }

  /**
   * Runs an SQL batch. Existing export files are overwritten without prompting.
   *
   * @param sqlCommands A vector containing a batch of SQL commands.
   * @return True on success
   */
  public boolean runBatch(String[] sqlCommands) {
    try {
      sqlCommandsArea = new RSyntaxTextArea();
      sqlCommandsArea.setText(SQLConsoleScript.joinCommands(sqlCommands));
      return execute(true);
    } finally {
      closeStatement();
    }
  }

  /** Save a SQL batch file. */
  private void saveScriptAs() {

    JFileChooser f = new JFileChooser(".");
    f.setFileFilter(
        new NodusFileFilter(
            NodusC.TYPE_SQL, i18n.get(SQLConsole.class, "SQL_command_files", "SQL command files")));
    f.setDialogTitle(i18n.get(SQLConsole.class, "Save_script", "Save script"));

    if (defDirectory != null) {
      f.setCurrentDirectory(new File(defDirectory));
    }

    int option = f.showSaveDialog(window);

    String oldSrcriptFileName = scriptFileName;
    if (option == JFileChooser.APPROVE_OPTION) {
      File file = f.getSelectedFile();

      if (file != null) {
        int answer = JOptionPane.YES_OPTION;
        scriptFileName = file.getAbsolutePath();

        // Add extension if needed
        String extension = "." + ((NodusFileFilter) f.getFileFilter()).getExtension();
        if (!scriptFileName.endsWith(extension)) {
          scriptFileName += extension;
          file = new File(scriptFileName);
        }

        if (file.exists()) {
          answer =
              JOptionPane.showConfirmDialog(
                  window,
                  i18n.get(SQLConsole.class, "Overwrite", "Overwrite?"),
                  i18n.get(SQLConsole.class, "File_exists", "File exists"),
                  JOptionPane.YES_NO_OPTION);
        }

        if (answer == JOptionPane.YES_OPTION) {
          SQLConsoleScript.writeFile(scriptFileName, sqlCommandsArea.getText());

          // Update title with or without full path
          String name = file.getName();
          if (nodusMapPanel.getDisplayFullPath()) {
            name = scriptFileName;
          }
          setWindowTitle(
              i18n.get(SQLConsole.class, "SQL_Console", "SQL Console") + " [" + name + "]");

        } else {
          scriptFileName = oldSrcriptFileName;
        }
      }
    }
  }

  /** Sets or unsets the wait cursor. */
  private void setBusy(boolean busy) {
    if (!withGUI) {
      return;
    }

    if (!SwingUtilities.isEventDispatchThread()) {
      runOnEdtAndWait(() -> setBusy(busy));
      return;
    }

    if (busy) {
      jbuttonExecute.setEnabled(false);
      window.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
      sqlCommandsArea.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
      nodusMapPanel.setBusy(true);
    } else {
      jbuttonExecute.setEnabled(true);
      window.setCursor(oldCursor);
      sqlCommandsArea.setCursor(oldCursor);
      nodusMapPanel.setBusy(false);
    }
  }

  /** Updates the result text area. */
  private void updateTextResult() {
    if (withGUI) {
      runOnEdtAndWait(
          () -> {
            if (typeOfResultFormat == 1) {
              String result = SQLConsoleResults.asText(gridResultArea, displayHeaders);
              if (result.length() > 0) {
                if (lastQueryResult != null) {
                  textResults.add(
                      new TextResult(
                          lastQueryResult,
                          displayHeaders,
                          doc.getLength(),
                          result.length() + NL.length()));
                }
                addToTxtResultArea(result + NL, false);
              }
            }
          });
      return;
    }

    if (typeOfResultFormat == 1) {
      String result = SQLConsoleResults.asText(gridResultArea, displayHeaders);
      if (result.length() > 0) {
        System.out.println(result);
      }
    }
  }

  /**
   * .
   *
   * @hidden
   */
  @Override
  public void windowActivated(WindowEvent e) {
    // Must be overridden
  }

  /**
   * Close all the open children frames (Statistics dialog box could be currently visible).
   *
   * @param e WindowEvent
   * @hidden
   */
  @Override
  public void windowClosed(WindowEvent e) {
    // Close window and child
    if (statDlg != null) {
      statDlg.setVisible(false);
    }
  }

  /**
   * Closing window event.
   *
   * @param ev WindowEvent
   * @hidden
   */
  @Override
  public void windowClosing(WindowEvent ev) {
    cancelImport();
    closeStatement();

    if (withGUI) {
      history.saveHistory();
    }
    if (window != null) {
      window.dispose();
    }
  }

  /**
   * Add the given text to the text result area.SQL statements will be displayed in blue and bold,
   * the results in regular black.
   *
   * @param textToAdd The text to add to the result area.
   * @param isCommand If true, the text will be displayed in bold blue.
   */
  private void addToTxtResultArea(String textToAdd, boolean isCommand) {
    if (withGUI && !SwingUtilities.isEventDispatchThread()) {
      runOnEdtAndWait(() -> addToTxtResultArea(textToAdd, isCommand));
      return;
    }

    if (isCommand) {
      StyleConstants.setForeground(style, Color.blue);
      StyleConstants.setBold(style, true);
    } else {
      StyleConstants.setForeground(style, Color.black);
      StyleConstants.setBold(style, false);
    }

    try {
      doc.insertString(doc.getLength(), textToAdd, style);
      txtResultArea.setCaretPosition(txtResultArea.getDocument().getLength());
    } catch (BadLocationException e) {
      e.printStackTrace();
    }
  }

  /** Returns the SQL command text from the editor, safely from any thread. */
  private String getSqlCommandsText() {
    if (!withGUI || SwingUtilities.isEventDispatchThread()) {
      return sqlCommandsArea.getText();
    }

    FutureTask<String> task = new FutureTask<>(sqlCommandsArea::getText);
    runOnEdtAndWait(task);
    try {
      return task.get();
    } catch (Exception e) {
      throw new IllegalStateException("Unable to read SQL command text", e);
    }
  }

  /** Clears both result panes from the EDT. */
  private void clearGuiResults() {
    runOnEdtAndWait(
        () -> {
          txtResultArea.setText(null);
          textResults.clear();
          lastQueryResult = null;
          gridResultArea.clear();
        });
  }

  /** Clears only the grid result area from the EDT. */
  private void clearGridResultArea() {
    if (!withGUI) {
      return;
    }

    runOnEdtAndWait(
        () -> {
          lastQueryResult = null;
          gridResultArea.clear();
        });
  }

  /** Clears only the text result area from the EDT. */
  private void clearTextResultArea() {
    if (!withGUI) {
      return;
    }

    runOnEdtAndWait(
        () -> {
          txtResultArea.setText("");
          textResults.clear();
        });
  }

  /** Shows a one-cell result in the grid, safely from any thread. */
  private void showSingleValueResult(String head, String value) {
    runOnEdtAndWait(
        () -> {
          lastQueryResult = null;
          String[] header = {head};
          String[] row = {value};
          gridResultArea.setHead(header);
          gridResultArea.addRow(row);
        });
  }

  /** Applies a fully materialized result set to the grid on the EDT. */
  private void applyFormattedResultSet(SQLConsoleResults.FormattedResult result) {
    runOnEdtAndWait(
        () -> {
          lastQueryResult = result;
          gridResultArea.clear();
          gridResultArea.setHead(result.header);
          if (withGUI) {
            sorter.setTableHeader(resultTable.getTableHeader());
            jbuttonExecute.setForeground(result.maxRowsReached ? Color.RED : colorButton);
          }
          for (String[] row : result.rows(decimalPlaces)) {
            gridResultArea.addRow(row);
          }
          gridResultArea.fireTableChanged(null);
        });
  }

  /** Refreshes query displays from their original values without rerunning SQL. */
  private void setDecimalPlaces(int places) {
    if (places < -1 || places > 20) {
      throw new IllegalArgumentException("Decimal places must be All (-1) or between 0 and 20");
    }
    runOnEdtAndWait(
        () -> {
          decimalPlaces = places;
          nodusProject.setLocalProperty(DECIMAL_PLACES_KEY, places);
          if (lastQueryResult != null) {
            applyFormattedResultSet(lastQueryResult);
          }
          int shift = 0;
          for (TextResult entry : textResults) {
            String text = SQLConsoleResults.asText(entry.result, places, entry.headers) + NL;
            entry.start += shift;
            try {
              doc.remove(entry.start, entry.length);
              StyleConstants.setForeground(style, Color.black);
              StyleConstants.setBold(style, false);
              doc.insertString(entry.start, text, style);
            } catch (BadLocationException e) {
              throw new IllegalStateException("Unable to refresh SQL result precision", e);
            }
            shift += text.length() - entry.length;
            entry.length = text.length();
          }
        });
  }

  /** Displays a message dialog safely from any thread. */
  private void showMessageDialogOnEdt(String message, String title, int messageType) {
    runOnEdtAndWait(() -> JOptionPane.showMessageDialog(null, message, title, messageType));
  }

  /** Runs {@code task} on the EDT and waits for completion when called off the EDT. */
  private void runOnEdtAndWait(Runnable task) {
    if (!withGUI || SwingUtilities.isEventDispatchThread()) {
      task.run();
      return;
    }

    try {
      SwingUtilities.invokeAndWait(task);
    } catch (Exception e) {
      throw new IllegalStateException("Unable to execute task on EDT", e);
    }
  }

  /**
   * .
   *
   * @hidden
   */
  @Override
  public void windowDeactivated(WindowEvent e) {
    // Must be overridden
  }

  /**
   * .
   *
   * @hidden
   */
  @Override
  public void windowDeiconified(WindowEvent e) {
    // Must be overridden
  }

  /**
   * .
   *
   * @hidden
   */
  @Override
  public void windowIconified(WindowEvent e) {
    // Must be overridden
  }

  /**
   * .
   *
   * @hidden
   */
  @Override
  public void windowOpened(WindowEvent e) {
    // Must be overridden
  }
}
