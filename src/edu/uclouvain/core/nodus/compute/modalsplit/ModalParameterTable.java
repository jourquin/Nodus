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

package edu.uclouvain.core.nodus.compute.modalsplit;

import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.assign.AssignmentParameters;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.Map;
import java.util.Properties;

/** Database-backed parameters shared by the three embedded modal-choice methods. */
public final class ModalParameterTable {
  @FunctionalInterface
  interface SaveAction {
    void run() throws Exception;
  }

  static final String POINTER = "@paramTable";
  static final String METHOD = "@nodus.method";
  static final String PIVOTS = "@nodus.estimatePivots";
  static final String PIVOT_MAX_ABS = "@nodus.pivotMaxAbs";
  /** Default maximum absolute value of an estimated pivot. */
  public static final double DEFAULT_PIVOT_MAX_ABS = 8;
  // Fewer JDBC bulk calls for short pivot rows, with a cap on each batch's payload.
  private static final int MAX_BATCH_ROWS = 5000;
  private static final int MAX_BATCH_CHARS = 512 * 1024;
  // A 191-character UTF-8 key stays below MariaDB's 1000-byte index limit with utf8mb4.
  private static final int MAX_KEY_LENGTH = 191;
  private static final String COLUMNS =
      " (param_key VARCHAR("
          + MAX_KEY_LENGTH
          + ") NOT NULL PRIMARY KEY,"
          + " param_value VARCHAR(4096) NOT NULL, param_type VARCHAR(32) NOT NULL)";

  private ModalParameterTable() {}

  static String modelPrefix(String method) {
    return "@nodus." + method.toLowerCase(java.util.Locale.ROOT) + ".";
  }

  /**
   * Uses the selected cost file's stem so its parameter table has a predictable name.
   *
   * @param fileName file name ending in .costs
   * @return the validated parameter table name
   */
  public static String nameForCostFile(String fileName) {
    if (fileName == null
        || fileName.length() <= ".costs".length()
        || !fileName.endsWith(".costs")) {
      throw new IllegalArgumentException("Select a .costs file for modal choice estimation");
    }
    return validateName(fileName.substring(0, fileName.length() - ".costs".length()) + "_params");
  }

  static String validateName(String name) {
    if (name == null || name.length() > 64 || !name.matches("[A-Za-z0-9_&()-][A-Za-z0-9_ &()-]*")) {
      throw new IllegalArgumentException(
          "The cost file name must produce a table name of at most 64 characters, "
              + "using only letters, digits, spaces, underscores, hyphens, ampersands "
              + "or parentheses (without a leading space)");
    }
    return name;
  }

  /** Quotes a validated identifier using the active database's own quote character. */
  private static String quoted(Connection connection, String name) throws SQLException {
    validateName(name);
    String existing = JDBCUtils.findTableName(connection, name);
    return existing == null ? newTableIdentifier(connection, name)
        : JDBCUtils.quoteIdentifier(connection, existing);
  }

  private static String newTableIdentifier(Connection connection, String name) throws SQLException {
    if (name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
      return name;
    }
    return JDBCUtils.quoteIdentifier(connection, name);
  }

  static boolean exists(Connection connection, String name) throws SQLException {
    validateName(name);
    return JDBCUtils.findTableName(connection, name) != null;
  }

  static Properties load(AssignmentParameters assignment, String method) {
    String name = assignment.getCostFunctions().getProperty(POINTER);
    if (name == null || name.isBlank()) {
      return assignment
          .getCostFunctions(); // Existing projects retain their saved coefficient files.
    }
    NodusProject project = assignment.getNodusProject();
    Connection main = project.getMainJDBCConnection();
    Properties values = new Properties();
    try (Connection fresh = openFreshReader(project, main)) {
      readParameters(fresh == null ? main : fresh, name, values);
    } catch (Exception failure) {
      throw new IllegalArgumentException(
          "Cannot read modal-choice parameter table " + name, failure);
    }
    String storedMethod = values.getProperty(METHOD);
    if (!method.equals(storedMethod)) {
      throw new IllegalArgumentException(
          "Parameter table " + name + " is for " + storedMethod + ", not " + method);
    }
    return values;
  }

  private static void readParameters(Connection connection, String name, Properties values)
      throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rows =
            statement.executeQuery(
                "SELECT param_key, param_value FROM " + quoted(connection, name))) {
      while (rows.next()) {
        String key = rows.getString(1);
        String value = rows.getString(2);
        if (key == null || value == null || values.putIfAbsent(key, value) != null) {
          throw new IllegalArgumentException("Invalid or duplicate parameter key in " + name);
        }
      }
    }
  }

  /**
   * Reads the cost file's method using a current snapshot when the project transaction has fixed
   * read visibility. Estimation saves its parameters in an independently committed transaction.
   *
   * @param project project supplying the database
   * @param costFile selected cost-functions file
   * @return the stored method name, or null if the file or table does not declare one
   * @throws IOException if the selected cost file cannot be read
   * @throws SQLException if the linked parameter table cannot be read
   */
  public static String methodForProjectCostFile(NodusProject project, Path costFile)
      throws IOException, SQLException {
    return methodForProjectCosts(project, readCostFile(costFile));
  }

  /**
   * Resolves the linked modal method from an already loaded snapshot of the cost file.
   *
   * @param project project supplying the database
   * @param costs loaded cost-file properties
   * @return the stored method name, or null if none is declared
   * @throws SQLException if the linked parameter table or its method cannot be read
   */
  public static String methodForProjectCosts(NodusProject project, Properties costs)
      throws SQLException {
    String table = linkedTable(costs);
    if (table == null) {
      return null;
    }
    Connection main = project.getMainJDBCConnection();
    try (Connection fresh = openFreshReader(project, main)) {
      return methodForTable(fresh == null ? main : fresh, table);
    }
  }

  /**
   * Returns the modal method declared by the parameter table linked from a cost file, if present. A
   * cost file without a table pointer, or a plugin table without method metadata, leaves the choice
   * to the user. Embedded methods still require matching metadata when loading their parameters for
   * an assignment.
   *
   * @param connection the project's database connection
   * @param costFile the selected cost-functions file
   * @return the stored method name, or null when there is no table pointer or method declaration
   * @throws IOException if the selected cost file cannot be read
   * @throws SQLException if the linked parameter table cannot be read or declares an empty method
   */
  public static String methodForCostFile(Connection connection, Path costFile)
      throws IOException, SQLException {
    String table = linkedTable(readCostFile(costFile));
    return table == null ? null : methodForTable(connection, table);
  }

  private static Properties readCostFile(Path costFile) throws IOException {
    Properties costs = new Properties();
    try (InputStream input = Files.newInputStream(costFile)) {
      costs.load(input);
    }
    return costs;
  }

  private static String linkedTable(Properties costs) {
    String table = costs.getProperty(POINTER);
    return table == null || table.isBlank() ? null : table;
  }

  private static String methodForTable(Connection connection, String table) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT param_value FROM " + quoted(connection, table) + " WHERE param_key=?")) {
      statement.setString(1, METHOD);
      try (ResultSet rows = statement.executeQuery()) {
        if (!rows.next()) {
          // @paramTable is also used by plugins whose parameter tables have their own keys.
          // Only an explicit @nodus.method declaration selects and locks a method in the dialog.
          return null;
        }
        String method = rows.getString(1);
        if (method == null || method.isBlank()) {
          throw new SQLException("Parameter table " + table + " has no " + METHOD + " value");
        }
        return method;
      }
    }
  }

  /** A repeatable snapshot can predate the committed parameter table or its newest rows. */
  private static Connection openFreshReader(NodusProject project, Connection main)
      throws SQLException {
    if (main == null) {
      throw new SQLException("No project database connection");
    }
    if (main.getAutoCommit()) {
      return null;
    }
    int isolation = main.getTransactionIsolation();
    return isolation == Connection.TRANSACTION_REPEATABLE_READ
            || isolation == Connection.TRANSACTION_SERIALIZABLE
        ? openIndependentConnection(project, main)
        : null;
  }

  /** Opens a connection owned by the modal workflow, in the same database and schema. */
  static Connection openIndependentConnection(NodusProject project, Connection main)
      throws SQLException {
    Connection separate =
        DriverManager.getConnection(
            project.getLocalProperty(NodusC.PROP_JDBC_URL, main.getMetaData().getURL()),
            project.getLocalProperty(NodusC.PROP_JDBC_USERNAME, main.getMetaData().getUserName()),
            project.getLocalProperty(NodusC.PROP_JDBC_PASSWORD, ""));
    try {
      String catalog = main.getCatalog();
      if (catalog != null && !catalog.equals(separate.getCatalog())) {
        separate.setCatalog(catalog);
      }
      String schema = main.getSchema();
      if (schema != null && !schema.equals(separate.getSchema())) {
        separate.setSchema(schema);
      }
      return separate;
    } catch (SQLException | RuntimeException failure) {
      try {
        separate.close();
      } catch (SQLException closeFailure) {
        failure.addSuppressed(closeFailure);
      }
      throw failure;
    }
  }

  static void checkSchema(Connection connection, String name) throws Exception {
    checkQuotedSchema(connection, quoted(connection, name));
  }

  private static void checkQuotedSchema(Connection connection, String table) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet ignored = statement.executeQuery(
            "SELECT param_key, param_value, param_type FROM " + table + " WHERE 1=0")) {
      // A selected existing table must have the same key/value layout as the export.
    }
  }

  /**
   * Checks the requested upper bound on the magnitude of an estimated pivot.
   *
   * @param maxAbs finite positive pivot bound
   * @return the validated bound
   */
  public static double validatePivotMaxAbs(double maxAbs) {
    if (!Double.isFinite(maxAbs) || maxAbs <= 0) {
      throw new IllegalArgumentException(
          "Pivot maximum absolute value must be finite and positive");
    }
    return maxAbs;
  }

  static double pivotMaxAbs(Properties values) {
    String text = values.getProperty(PIVOT_MAX_ABS, Double.toString(DEFAULT_PIVOT_MAX_ABS));
    try {
      return validatePivotMaxAbs(Double.parseDouble(text));
    } catch (NumberFormatException failure) {
      throw new IllegalArgumentException("Invalid pivot maximum absolute value: " + text, failure);
    }
  }

  static double pivot(
      Properties values, int mode, int origin, int destination, int group, double maxAbs) {
    String value = values.getProperty(pivotKey(mode, origin, destination, group));
    if (value == null) {
      return 0;
    }
    try {
      double pivot = Double.parseDouble(value);
      if (Double.isFinite(pivot) && Math.abs(pivot) <= Math.nextUp(maxAbs)) {
        return pivot;
      }
    } catch (NumberFormatException ignored) {
      // Report the key below.
    }
    throw new IllegalArgumentException("Invalid modal-choice pivot: " + value);
  }

  static String pivotKey(int mode, int origin, int destination, int group) {
    return "pivot." + mode + "." + origin + "." + destination + "." + group;
  }

  static void save(Connection connection, String name, Properties values) throws Exception {
    save(connection, name, values, () -> true);
  }

  static void save(
      Connection connection,
      String name,
      Properties values,
      java.util.function.BooleanSupplier proceed)
      throws Exception {
    save(connection, name, values, proceed, () -> {}, () -> {});
  }

  /** Runs file installation before committing, and file recovery if the database save fails. */
  static void save(
      Connection connection,
      String name,
      Properties values,
      java.util.function.BooleanSupplier proceed,
      SaveAction beforeCommit,
      SaveAction onFailure)
      throws Exception {

    for (String key : values.stringPropertyNames()) {
      if (key.length() > MAX_KEY_LENGTH) {
        throw new IllegalArgumentException(
            "Modal parameter key exceeds " + MAX_KEY_LENGTH + " characters: " + key);
      }
    }
    boolean autoCommit = connection.getAutoCommit();
    String existing = JDBCUtils.findTableName(connection, validateName(name));
    boolean present = existing != null;
    boolean transactionalDdl =
        connection.getMetaData().supportsDataDefinitionAndDataManipulationTransactions()
            && !connection.getMetaData().dataDefinitionCausesTransactionCommit();
    if (!present && !autoCommit && !transactionalDdl) {
      // H2 and HSQLDB commit the caller's pending work when CREATE TABLE is executed.
      throw new SQLException(
          "Create parameter table " + name + " using a separate auto-commit connection");
    }
    final String table;
    if (present) {
      table = JDBCUtils.quoteIdentifier(connection, existing);
      checkQuotedSchema(connection, table);
    } else {
      table = newTableIdentifier(connection, name);
    }

    Savepoint savepoint = null;
    try {
      if (autoCommit) {
        connection.setAutoCommit(false);
      } else {
        savepoint = connection.setSavepoint();
      }
      if (!present) {
        try (Statement statement = connection.createStatement()) {
          statement.executeUpdate("CREATE TABLE " + table + COLUMNS);
        }
      }
      try (Statement statement = connection.createStatement()) {
        statement.executeUpdate("DELETE FROM " + table);
      }
      try (PreparedStatement insert =
          connection.prepareStatement(
              "INSERT INTO " + table + " (param_key,param_value,param_type) VALUES (?,?,?)")) {
        int count = 0;
        int batchChars = 0;
        for (Map.Entry<Object, Object> entry : values.entrySet()) {
          String key = (String) entry.getKey();
          String value = (String) entry.getValue();
          insert.setString(1, key);
          insert.setString(2, value);
          insert.setString(
              3,
              key.startsWith("pivot.")
                  ? "calibration"
                  : key.startsWith("@") ? "setting" : "coefficient");
          insert.addBatch();
          count++;
          batchChars += key.length() + value.length() + 32;
          if (count >= MAX_BATCH_ROWS || batchChars >= MAX_BATCH_CHARS) {
            if (!proceed.getAsBoolean() || Thread.currentThread().isInterrupted()) {
              throw new java.util.concurrent.CancellationException(
                  "Modal parameter saving canceled");
            }
            insert.executeBatch();
            count = 0;
            batchChars = 0;
          }
        }
        if (!proceed.getAsBoolean() || Thread.currentThread().isInterrupted()) {
          throw new java.util.concurrent.CancellationException("Modal parameter saving canceled");
        }
        if (count > 0) {
          insert.executeBatch();
        }
      }
      beforeCommit.run();
      if (!proceed.getAsBoolean() || Thread.currentThread().isInterrupted()) {
        throw new java.util.concurrent.CancellationException("Modal parameter saving canceled");
      }
      if (autoCommit) {
        connection.commit();
      }
    } catch (Exception failure) {
      try {
        if (savepoint == null) {
          connection.rollback();
        } else {
          connection.rollback(savepoint);
        }
      } catch (Exception rollbackFailure) {
        failure.addSuppressed(rollbackFailure);
      }
      try {
        onFailure.run();
      } catch (Exception recoveryFailure) {
        failure.addSuppressed(recoveryFailure);
      }
      if (!present && !transactionalDdl) {
        try (Statement statement = connection.createStatement()) {
          statement.executeUpdate("DROP TABLE IF EXISTS " + table);
        } catch (Exception cleanup) {
          failure.addSuppressed(cleanup);
        }
      }
      throw failure;
    } finally {
      if (autoCommit) {
        connection.setAutoCommit(true);
      }
    }
  }
}
