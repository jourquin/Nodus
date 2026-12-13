/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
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

import com.bbn.openmap.Environment;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.database.ImportProgress;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.database.csv.CsvOptions;
import edu.uclouvain.core.nodus.database.csv.ExportCSV;
import edu.uclouvain.core.nodus.database.csv.ImportCSV;
import edu.uclouvain.core.nodus.database.dbf.ExportDBF;
import edu.uclouvain.core.nodus.database.dbf.ImportDBF;
import edu.uclouvain.core.nodus.database.gui.SQLConsoleMetadata.TableNode;
import edu.uclouvain.core.nodus.database.xls.ExportXLS;
import edu.uclouvain.core.nodus.database.xls.ImportXLS;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.text.MessageFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Nodus data commands, overwrite checks, and safeguards for layer tables. */
final class SQLConsoleOperations {
  enum TableAction {
    COPY,
    RENAME,
    DROP
  }

  static final String CLEARSCENARIO = "CLEARSCENARIO";

  static final String EXPORTPARQUET = "EXPORTPARQUET";
  static final String IMPORTPARQUET = "IMPORTPARQUET";
  static final String EXPORTODS = "EXPORTODS";
  static final String IMPORTODS = "IMPORTODS";
  static final String IMPORTODSH = "IMPORTODSH";

  static final String EXPORTCSV = "EXPORTCSV";

  static final String EXPORTCSVH = "EXPORTCSVH";

  static final String EXPORTDBF = "EXPORTDBF";

  static final String EXPORTXLS = "EXPORTXLS";

  static final String EXPORTXLSX = "EXPORTXLSX";

  static final String EXTRACTSHP = "EXTRACTSHP";

  static final String IMPORTCSV = "IMPORTCSV";

  static final String IMPORTCSVH = "IMPORTCSVH";

  static final String IMPORTDBF = "IMPORTDBF";

  static final String IMPORTXLS = "IMPORTXLS";
  static final String IMPORTXLSH = "IMPORTXLSH";

  static final String IMPORTXLSX = "IMPORTXLSX";
  static final String IMPORTXLSXH = "IMPORTXLSXH";

  private static final I18n i18n = Environment.getI18n();
  private static final String NL = System.lineSeparator();
  private static final Pattern UNQUOTED_HYPHENATED_DROP =
      Pattern.compile("(?i)DROP\\s+TABLE\\s+([a-z0-9_]+(?:-[a-z0-9_]+)+)");
  private final SQLConsole console;
  private final NodusProject nodusProject;
  private final NodusMapPanel nodusMapPanel;
  private final boolean withGUI;

  SQLConsoleOperations(SQLConsole console, NodusProject project, boolean withGUI) {
    this.console = console;
    this.nodusProject = project;
    this.nodusMapPanel = project.getNodusMapPanel();
    this.withGUI = withGUI;
  }

  /** Suggests valid SQL after an unquoted DROP failed on an existing hyphenated table. */
  static String quotedDropSuggestion(Connection connection, String sql) {
    Matcher match = UNQUOTED_HYPHENATED_DROP.matcher(sql.strip());
    if (!match.matches()) {
      return null;
    }
    try {
      String name = JDBCUtils.findTableName(connection, match.group(1));
      return name == null ? null : "DROP TABLE " + JDBCUtils.quoteIdentifier(connection, name);
    } catch (SQLException ignored) {
      // The original SQL error is still available when metadata cannot supply a suggestion.
      return null;
    }
  }

  /** Checks the actual shapefile basename used as a table name by each node or link layer. */
  boolean isLayerTable(String name) {
    for (NodusEsriLayer[] layers :
        new NodusEsriLayer[][] {nodusProject.getNodeLayers(), nodusProject.getLinkLayers()}) {
      if (layers == null) {
        continue;
      }
      for (NodusEsriLayer layer : layers) {
        if (layer != null && name.equalsIgnoreCase(layer.getTableName())) {
          return true;
        }
      }
    }
    return false;
  }

  /** Builds a command using the exact source name and the project's naming convention. */
  String tableActionSql(Connection connection, TableNode table, TableAction action, String newName)
      throws SQLException {
    String target = JDBCUtils.getCompliantIdentifier(newName);
    if ((action != TableAction.COPY && isLayerTable(table.name()))
        || (target != null && isLayerTable(target))) {
      throw new SQLException(
          i18n.get(
              SQLConsole.class,
              "Layer_table_change_forbidden",
              "A layer table name must match its shapefile."));
    }
    String namespace = table.namespace();
    String qualifier =
        namespace == null ? "" : JDBCUtils.quoteIdentifier(connection, namespace) + ".";
    String source = qualifier + JDBCUtils.quoteIdentifier(connection, table.name());
    if (action == TableAction.DROP) {
      return "DROP TABLE " + source;
    }
    int engine = JDBCUtils.getDbEngine();
    validateTableName(connection, target, engine);
    if (action == TableAction.RENAME && target.equals(table.name())) {
      return null;
    }
    String destination = JDBCUtils.quoteIdentifier(connection, target);
    if (action == TableAction.COPY) {
      String select = "SELECT * FROM " + source;
      return "CREATE TABLE " + qualifier + destination + " AS "
          + (engine == JDBCUtils.DB_HSQLDB ? "(" + select + ") WITH DATA" : select);
    }
    // MySQL-family renames can move a table across catalogs unless both names are qualified.
    return "ALTER TABLE " + source + " RENAME TO "
        + (engine == JDBCUtils.DB_MYSQL ? qualifier : "") + destination;
  }

  private static void validateTableName(Connection connection, String name, int engine)
      throws SQLException {
    if (name != null && !name.isBlank() && name.indexOf(0) < 0) {
      int maximum = connection.getMetaData().getMaxTableNameLength();
      // PostgreSQL silently truncates names at its byte limit, including quoted names.
      int length =
          engine == JDBCUtils.DB_POSTGRESQL
              ? name.getBytes(StandardCharsets.UTF_8).length
              : name.length();
      if (maximum <= 0 || length <= maximum) {
        return;
      }
    }
    throw new SQLException(
        i18n.get(SQLConsole.class, "Invalid_new_table_name", "Enter a valid table name."));
  }

  /** Builds an export command after checking that its basename identifies the selected table. */
  String tableExportCommand(Connection connection, TableNode table, String operation)
      throws SQLException {
    // Export commands use one unqualified name for both the source table and the output basename.
    if ((table.catalog != null && !table.catalog.equals(connection.getCatalog()))
        || (table.schema != null && !table.schema.equals(connection.getSchema()))) {
      throw new SQLException(
          i18n.get(
              SQLConsole.class,
              "Export_active_schema",
              "Select the table's database and schema before exporting it."));
    }
    String name = table.name();
    if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
      throw new SQLException(
          i18n.get(
              SQLConsole.class,
              "Export_invalid_basename",
              "The table name cannot be used as an export filename."));
    }
    return operation + " \"" + name.replace("\"", "\"\"") + "\"";
  }

  /**
   * Deletes all the tables related to a scenario.
   *
   * @param sqlCommand SQL command
   */
  void clearScenario(String sqlCommand) {
    String scenarioNumber = sqlCommand.toUpperCase();
    int index = scenarioNumber.indexOf(CLEARSCENARIO);

    if (index != -1) {
      scenarioNumber =
          sqlCommand.substring(index + CLEARSCENARIO.length(), sqlCommand.length()).trim();
    }

    int scenario;

    try {
      scenario = Integer.valueOf(scenarioNumber);
    } catch (NumberFormatException e) {
      console.displayMessageInResult(
          i18n.get(SQLConsole.class, "Usage", "Usage:"), CLEARSCENARIO + " n");
      return;
    }

    nodusProject.removeScenario(scenario);

    MessageFormat.format(
        i18n.get(SQLConsole.class, "_succeeded", "{0} of \"{1}\" succeeded."),
        CLEARSCENARIO,
        scenarioNumber);
    console.displayMessageInResult(CLEARSCENARIO, scenarioNumber);
  }

  /**
   * Routine that extracts a shapefile according to a where statement. The syntax must be as such:
   * "extractshp from shapefile1 to shapefile2 where 'some sql condition'".
   *
   * @param stmt The command string to process
   * @param confirmOverwrite Whether to ask before replacing existing output files
   * @return true on success.
   */
  boolean extractShp(String stmt, boolean confirmOverwrite) {
    String stmtLower = stmt.toLowerCase();

    // Get source shapefile name
    int index;
    String token = " from ";

    if ((index = stmtLower.indexOf(token)) == -1) {
      console.displayMessageInResult(
          i18n.get(SQLConsole.class, "Usage", "Usage:"),
          i18n.get(
              SQLConsole.class,
              "EXTRACTSHP_FROM",
              "EXTRACTSHP FROM shapefile1 TO shapefile2 WHERE some sql condition"));

      return false;
    }

    String fromClause = stmt.substring(index + token.length()).trim();
    String fromClauseLower = fromClause.toLowerCase();
    int toIndexInFromClause = fromClauseLower.indexOf(" to ");
    if (toIndexInFromClause == -1) {
      console.displayMessageInResult(
          i18n.get(SQLConsole.class, "Usage", "Usage:"),
          i18n.get(
              SQLConsole.class,
              "EXTRACTSHP_FROM",
              "EXTRACTSHP FROM shapefile1 TO shapefile2 WHERE some sql condition"));

      return false;
    }

    // Get the destination file name
    token = " to ";

    if ((index = stmtLower.indexOf(token)) == -1) {
      console.displayMessageInResult(
          i18n.get(SQLConsole.class, "Usage", "Usage:"),
          i18n.get(
              SQLConsole.class,
              "EXTRACTSHP_FROM",
              "EXTRACTSHP FROM shapefile1 TO shapefile2 WHERE some sql condition"));

      return false;
    }

    String toClause = stmt.substring(index + token.length()).trim();

    if ((index = toClause.indexOf(" ")) == -1) {
      console.displayMessageInResult(
          i18n.get(SQLConsole.class, "Usage", "Usage:"),
          i18n.get(
              SQLConsole.class,
              "EXTRACTSHP_FROM",
              "EXTRACTSHP FROM shapefile1 TO shapefile2 WHERE some sql condition"));

      return false;
    }

    String toShapefile = toClause.substring(0, index);

    // get where statement
    token = " where ";

    if ((index = stmtLower.indexOf(token)) == -1) {
      console.displayMessageInResult(
          i18n.get(SQLConsole.class, "Usage", "Usage:"),
          i18n.get(
              SQLConsole.class,
              "EXTRACTSHP_FROM",
              "EXTRACTSHP FROM shapefile1 TO shapefile2 WHERE some sql condition"));

      return false;
    }

    String whereStmt = stmt.substring(index + token.length()).trim();

    // Test if it is a valid link layer
    NodusEsriLayer[] layers = nodusProject.getLinkLayers();
    String fromShapefile = fromClause.substring(0, toIndexInFromClause).trim();

    // Check before either layer type can write over its own source files.
    if (fromShapefile.equals(toShapefile)) {
      console.displayMessageInResult(
          i18n.get(SQLConsole.class, "Error", "Error"),
          i18n.get(
              SQLConsole.class,
              "Cannot_extract_a_file_to_itself",
              "Cannot extract a file to itself."));
      return false;
    }

    for (NodusEsriLayer element : layers) {
      if (element.getTableName().equals(fromShapefile)) {
        if (confirmOverwrite
            && !confirmExportOverwrite(EXTRACTSHP, toShapefile, getExtractionFiles(toShapefile))) {
          return false;
        }
        boolean ok = element.extract(toShapefile, whereStmt);

        if (ok) {
          console.displayMessageInResult(
              "ExtractShp",
              MessageFormat.format(
                  i18n.get(SQLConsole.class, "successfuly_extracted", "{0} successfuly extracted."),
                  toShapefile));

          console.addToRecent(stmt);
        } else {
          console.displayMessageInResult(
              "ExtractShp",
              MessageFormat.format(
                  i18n.get(SQLConsole.class, "Error_on_extracting", "Error on extracting {0}"),
                  toShapefile));
        }

        return ok;
      }
    }

    // Test if it is a valid node layer
    layers = nodusProject.getNodeLayers();

    for (NodusEsriLayer element : layers) {
      if (element.getTableName().equals(fromShapefile)) {
        if (confirmOverwrite
            && !confirmExportOverwrite(EXTRACTSHP, toShapefile, getExtractionFiles(toShapefile))) {
          return false;
        }
        boolean ok = element.extract(toShapefile, whereStmt);

        if (ok) {
          console.displayMessageInResult(
              "ExtractShp",
              MessageFormat.format(
                  i18n.get(SQLConsole.class, "successfuly_extracted", "{0} successfuly extracted."),
                  toShapefile));
          console.addToRecent(stmt);

          return true;
        } else {
          console.displayMessageInResult(
              "ExtractShp",
              i18n.get(
                  SQLConsole.class, "Error_on_extracting", "Error on extracting {0}", toShapefile));

          return false;
        }
      }
    }

    // No valid layer was found
    console.displayMessageInResult(
        i18n.get(SQLConsole.class, "Error", "Error"),
        MessageFormat.format(
            i18n.get(SQLConsole.class, "is_not_a_valid_shapefile", "{0} is not a valid shapefile."),
            fromShapefile));

    return false;
  }

  /**
   * Handles the Nodus specific import/export commands.
   *
   * @param sqlStmt String The command to process
   * @param operation String The operation to process (IMPORTDBF, EXPORTDBF, IMPORTCSV,
   *     EXPORTCSV,...)
   * @param confirmOverwrite Whether to ask before replacing an existing table or output file
   * @return true on success.
   */
  boolean importExport(String sqlStmt, String operation, boolean confirmOverwrite) {
    final String tableName;
    final CsvOptions csvOptions;
    boolean csv =
        operation.equals(IMPORTCSV)
            || operation.equals(IMPORTCSVH)
            || operation.equals(EXPORTCSV)
            || operation.equals(EXPORTCSVH);
    try {
      if (csv) {
        SQLConsoleScript.CsvArguments arguments = SQLConsoleScript.csvArguments(sqlStmt, operation);
        tableName = arguments.table;
        csvOptions = arguments.options;
      } else {
        tableName = SQLConsoleScript.tableArgument(sqlStmt, operation);
        csvOptions = null;
      }
    } catch (IllegalArgumentException failure) {
      return reportImportProblem(operation, failure.getMessage());
    }

    if (tableName.length() == 0) {
      console.displayMessageInResult(
          i18n.get(SQLConsole.class, "Usage", "Usage:"),
          MessageFormat.format(
              csv
                  ? i18n.get(
                      SQLConsole.class,
                      "Csv_command_usage",
                      "{0} basename [ENCODING charset] [DELIMITER separator]")
                  : i18n.get(SQLConsole.class, "TableName", "{0} TableName"),
              operation));

      return false;
    }

    boolean importing = operation.startsWith("IMPORT");
    File tableFile = getTableFile(operation, tableName);
    if (importing && tableFile != null && (!tableFile.isFile() || !tableFile.canRead())) {
      return reportImportProblem(
          operation,
          MessageFormat.format(
              i18n.get(
                  SQLConsole.class,
                  "Import_source_unavailable",
                  "Source file not found or unreadable: {0}"),
              tableFile.getAbsolutePath()));
    }
    if (operation.equals(IMPORTCSV) && !JDBCUtils.tableExists(tableName)) {
      return reportImportProblem(
          operation,
          MessageFormat.format(
              i18n.get(
                  SQLConsole.class,
                  "Import_CSV_requires_table",
                  "Create table \"{0}\" with the required columns before importing CSV data."),
              tableName));
    }
    if (confirmOverwrite
        && !importing
        && tableFile != null
        && !confirmExportOverwrite(operation, tableName, tableFile)) {
      return false;
    }
    if (confirmOverwrite && importing && !confirmImportOverwrite(operation, tableName)) {
      return false;
    }

    boolean succeeded = false;
    Exception[] importError = {null};
    java.util.function.Consumer<Exception> report = error -> importError[0] = error;

    ImportProgress progress = importing ? console.beginImport(operation, tableName) : null;
    try {
      if (operation.equals(EXPORTPARQUET)) {
        succeeded =
            edu.uclouvain.core.nodus.database.parquet.ExportParquet.exportTable(
                nodusProject, tableName);
      } else if (operation.equals(IMPORTPARQUET)) {
        succeeded =
            edu.uclouvain.core.nodus.database.parquet.ImportParquet.importTable(
                nodusProject, tableName, report, progress);
      } else if (operation.equals(EXPORTODS)) {
        succeeded = ExportXLS.exportODS(nodusProject, tableName);
      } else if (operation.equals(IMPORTODS) || operation.equals(IMPORTODSH)) {
        succeeded =
            ImportXLS.importODS(
                nodusProject, tableName, operation.equals(IMPORTODSH), report, progress);
      } else if (operation.equals(EXPORTDBF)) {
        succeeded = ExportDBF.exportTable(nodusProject, tableName);
      } else if (operation.equals(IMPORTDBF)) {
        succeeded = ImportDBF.importTable(nodusProject, tableName, report, progress);
      } else if (operation.equals(EXPORTCSV)) {
        succeeded = ExportCSV.exportTable(nodusProject, tableName, false, csvOptions, report);
      } else if (operation.equals(EXPORTCSVH)) {
        succeeded = ExportCSV.exportTable(nodusProject, tableName, true, csvOptions, report);
      } else if (operation.equals(IMPORTCSV)) {
        succeeded =
            ImportCSV.importTable(
                nodusProject,
                tableName,
                false,
                message -> importError[0] = new java.sql.SQLException(message),
                progress,
                csvOptions);
      } else if (operation.equals(IMPORTCSVH)) {
        succeeded =
            ImportCSV.importTable(
                nodusProject,
                tableName,
                true,
                message -> importError[0] = new java.sql.SQLException(message),
                progress,
                csvOptions);
      } else if (operation.equals(IMPORTXLS) || operation.equals(IMPORTXLSH)) {
        succeeded =
            ImportXLS.importTable(
                nodusProject, tableName, false, operation.equals(IMPORTXLSH), report, progress);
      } else if (operation.equals(EXPORTXLS)) {
        succeeded = ExportXLS.exportTable(nodusProject, tableName, false);
      } else if (operation.equals(IMPORTXLSX) || operation.equals(IMPORTXLSXH)) {
        succeeded =
            ImportXLS.importTable(
                nodusProject, tableName, true, operation.equals(IMPORTXLSXH), report, progress);
      } else if (operation.equals(EXPORTXLSX)) {
        succeeded = ExportXLS.exportTable(nodusProject, tableName, true);
      }
    } finally {
      if (progress != null) {
        console.endImport(progress);
      }
    }

    if (!succeeded && importError[0] != null) {
      return reportImportProblem(
          operation,
          importError[0].getMessage() == null
              ? importError[0].toString()
              : importError[0].getMessage());
    }
    String g = "";
    if (succeeded) {
      if (importing) {
        g =
            MessageFormat.format(
                i18n.get(
                    SQLConsole.class,
                    "Import_succeeded",
                    "{0} of \"{1}\" succeeded: {2} records imported in {3} s."),
                operation,
                tableName,
                progress.getRecords(),
                String.format(java.util.Locale.ROOT, "%.1f", progress.getElapsedSeconds()));
      } else {
        g =
            MessageFormat.format(
                i18n.get(SQLConsole.class, "_succeeded", "{0} of \"{1}\" succeeded."),
                operation,
                tableName);
      }

    } else {
      g =
          MessageFormat.format(
              i18n.get(SQLConsole.class, "_failed", "{0} of \"{1}\" failed."),
              operation,
              tableName);
    }

    console.displayMessageInResult(operation, g);

    if (succeeded) {
      console.addToRecent(sqlStmt);
    }

    return succeeded;
  }

  /** Reports an input problem in the result area and in headless script output. */
  private boolean reportImportProblem(String operation, String message) {
    if (!withGUI && console.typeOfResultFormat != 1) {
      System.out.println(message);
    }
    console.displayMessageInResult(operation, message);
    return false;
  }

  /** Resolves the source or destination file used by the corresponding importer or exporter. */
  private File getTableFile(String operation, String tableName) {
    String extension;
    switch (operation) {
      case EXPORTPARQUET:
      case IMPORTPARQUET:
        extension = NodusC.TYPE_PARQUET;
        break;
      case EXPORTODS:
      case IMPORTODS:
      case IMPORTODSH:
        extension = NodusC.TYPE_ODS;
        break;
      case EXPORTDBF:
      case IMPORTDBF:
        extension = NodusC.TYPE_DBF;
        break;
      case EXPORTCSV:
      case EXPORTCSVH:
      case IMPORTCSV:
      case IMPORTCSVH:
        extension = NodusC.TYPE_CSV;
        break;
      case EXPORTXLS:
      case IMPORTXLS:
      case IMPORTXLSH:
        extension = NodusC.TYPE_XLS;
        break;
      case EXPORTXLSX:
      case IMPORTXLSX:
      case IMPORTXLSXH:
        extension = NodusC.TYPE_XLSX;
        break;
      default:
        return null;
    }
    return new File(
        nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH) + tableName + extension);
  }

  /** Lists the SHP/SHX and separately written DBF paths used by layer extraction. */
  private File[] getExtractionFiles(String name) {
    String path = nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH) + name;
    String shapePath = path;
    // OpenMap strips an optional shapefile extension; the separate DBF writer appends its own.
    if (path.endsWith(NodusC.TYPE_SHP)
        || path.endsWith(NodusC.TYPE_SHX)
        || path.endsWith(NodusC.TYPE_DBF)) {
      shapePath = path.substring(0, path.length() - 4);
    }
    return new File[] {
      new File(shapePath + NodusC.TYPE_SHP),
      new File(shapePath + NodusC.TYPE_SHX),
      new File(path + NodusC.TYPE_DBF)
    };
  }

  /** Asks before an importer can delete rows or replace the destination table's structure. */
  private boolean confirmImportOverwrite(String operation, String name) {
    if (!JDBCUtils.tableExists(name)) {
      return true;
    }
    String message =
        MessageFormat.format(
            i18n.get(
                SQLConsole.class,
                "Replace_existing_table",
                "Replace existing table \"{0}\"?\n\nIts current contents will be lost."),
            name);
    if (console.confirmOverwrite(message)) {
      return true;
    }
    return reportOverwriteCancelled(operation, name, "Import_cancelled");
  }

  /** Reports a declined export separately from a failed export, stopping the command batch. */
  private boolean confirmExportOverwrite(String operation, String name, File... files) {
    if (confirmFileOverwrite(files)) {
      return true;
    }
    return reportOverwriteCancelled(operation, name, "Export_cancelled");
  }

  /** Reports cancellation without adding the declined command to successful query history. */
  private boolean reportOverwriteCancelled(String operation, String name, String messageKey) {
    String message =
        MessageFormat.format(
            i18n.get(SQLConsole.class, messageKey, "{0} of \"{1}\" cancelled."), operation, name);
    if (!withGUI && console.typeOfResultFormat != 1) {
      System.out.println(message);
    }
    console.displayMessageInResult(operation, message);
    return false;
  }

  /** Asks once for all existing targets before any file is opened or layer data is updated. */
  boolean confirmFileOverwrite(File... files) {
    boolean fullPath = nodusMapPanel != null && nodusMapPanel.getDisplayFullPath();
    StringBuilder existing = new StringBuilder();
    for (File file : files) {
      if (file.exists()) {
        if (existing.length() > 0) {
          existing.append(NL);
        }
        existing.append(fullPath ? file.getAbsolutePath() : file.getName());
      }
    }
    if (existing.length() == 0) {
      return true;
    }
    String message =
        MessageFormat.format(
            i18n.get(SQLConsole.class, "Replace_existing_files", "Replace existing file?\n\n{0}"),
            existing.toString());
    return console.confirmOverwrite(message);
  }

  /**
   * Returns true if delete SQL operations are allowed. They are not allowed for the tables that
   * correspond to the DBF files of shapefiles.
   */
  boolean isDeleteAllowed(String sqlStmt) {
    String tableName = getProtectedTableName(sqlStmt, " from ", false);

    if (tableName == null) {
      // probably an error in the SQL statement. To be handled by the jdbc driver
      return true;
    }

    // Is it a Nodus layer?
    if (nodusProject.getLayer(tableName) == null) {
      return true;
    }

    console.displayMessageInResult(
        i18n.get(SQLConsole.class, "Error", "Error"),
        i18n.get(
            SQLConsole.class,
            "Delete_not_allowed_on_Nodus_layers",
            "SQL DELETE operations not allowed on Nodus layers"));
    return false;
  }

  /**
   * Returns true if insert SQL operations are allowed. They are not allowed for the tables that
   * correspond to the DBF files of shapefiles.
   */
  boolean isInsertAllowed(String sqlStmt) {
    String tableName = getProtectedTableName(sqlStmt, " into ", true);

    if (tableName == null) {
      // probably an error in the SQL statement. To be handled by the jdbc driver
      return true;
    }

    // Is it a Nodus layer?
    if (nodusProject.getLayer(tableName) == null) {
      return true;
    }

    console.displayMessageInResult(
        i18n.get(SQLConsole.class, "Error", "Error"),
        i18n.get(
            SQLConsole.class,
            "Insert_not_allowed_on_Nodus_layers",
            "SQL INSERT operations not allowed on Nodus layers"));
    return false;
  }

  /**
   * Extracts and normalizes the table name targeted by a protected SQL command.
   *
   * @param sqlStmt Full SQL statement.
   * @param token Clause token used to locate the table name.
   * @param stopAtParenthesis Whether an opening parenthesis may terminate the identifier.
   * @return The normalized table name, or {@code null} if the token was not found.
   */
  private String getProtectedTableName(String sqlStmt, String token, boolean stopAtParenthesis) {
    String lowerSqlStmt = sqlStmt.toLowerCase();
    int index = lowerSqlStmt.indexOf(token);
    if (index == -1) {
      return null;
    }

    String remainder = sqlStmt.substring(index + token.length()).trim();
    String identifier = extractSqlIdentifier(remainder, stopAtParenthesis);
    if (identifier == null || identifier.isBlank()) {
      return "";
    }

    String tableName = getLastQualifiedIdentifierPart(identifier);
    tableName = unquoteSqlIdentifier(tableName);
    return JDBCUtils.getCompliantIdentifier(tableName);
  }

  /** Reads a SQL identifier, preserving quoted segments and optional schema qualification. */
  private String extractSqlIdentifier(String text, boolean stopAtParenthesis) {
    StringBuilder identifier = new StringBuilder();
    boolean inQuotes = false;

    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '"') {
        inQuotes = !inQuotes;
        identifier.append(c);
        continue;
      }

      if (!inQuotes && (Character.isWhitespace(c) || c == ',' || (stopAtParenthesis && c == '('))) {
        break;
      }

      identifier.append(c);
    }

    return identifier.toString().trim();
  }

  /** Returns the rightmost part of a possibly schema-qualified SQL identifier. */
  private String getLastQualifiedIdentifierPart(String identifier) {
    boolean inQuotes = false;
    int splitIndex = -1;

    for (int i = 0; i < identifier.length(); i++) {
      char c = identifier.charAt(i);
      if (c == '"') {
        inQuotes = !inQuotes;
      } else if (c == '.' && !inQuotes) {
        splitIndex = i;
      }
    }

    if (splitIndex == -1) {
      return identifier;
    }

    return identifier.substring(splitIndex + 1).trim();
  }

  /** Removes surrounding double quotes from a SQL identifier. */
  private String unquoteSqlIdentifier(String identifier) {
    String trimmed = identifier.trim();
    if (trimmed.length() >= 2
        && trimmed.charAt(0) == '"'
        && trimmed.charAt(trimmed.length() - 1) == '"') {
      return trimmed.substring(1, trimmed.length() - 1);
    }
    return trimmed;
  }
}
