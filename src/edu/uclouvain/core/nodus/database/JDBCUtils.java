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

package edu.uclouvain.core.nodus.database;

import edu.uclouvain.core.nodus.NodusC;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.DecimalFormat;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import javax.sql.rowset.CachedRowSet;
import javax.sql.rowset.RowSetProvider;
import javax.swing.JOptionPane;

/**
 * Some handy JDBC utilities.
 *
 * @author Bart Jourquin
 */
public class JDBCUtils {

  /** H2. */
  public static final int DB_H2 = 5;

  /** HSQLDB. */
  public static final int DB_HSQLDB = 2;

  /** MySQL - MariaDB. */
  public static final int DB_MYSQL = 1;

  /** PostgreSQL. */
  public static final int DB_POSTGRESQL = 3;

  /** Any other DBMS - Could work with Nodus or not, as not tested. */
  public static final int DB_UNKNOWN = -1;

  private static int dbEngine;

  private static DatabaseMetaData dmd;

  private static Connection jdbcConnection = null;

  private static String catalog = null;

  private static String schema = null;

  /**
   * Returns the shared project connection used by metadata and schema operations.
   *
   * @return the active connection, or null when none is configured; callers must not close it
   */
  public static Connection getConnection() {
    return jdbcConnection;
  }

  /**
   * Create an index on a table.
   *
   * @param index A JDBCIndex object.
   * @return True on success.
   */
  public static boolean createIndex(JDBCIndex index) {

    if (jdbcConnection == null) {
      return false;
    }

    String sqlStmt =
        "CREATE INDEX "
            + getQuotedCompliantIdentifier(index.getIndexName())
            + " ON "
            + getQuotedCompliantIdentifier(index.getTableName())
            + "("
            + getQuotedCompliantIdentifier(index.getIndexFieldName())
            + ")";

    return executeIndexStatement(sqlStmt);
  }

  /**
   * Creates indexes on the same table, combining their construction on MySQL and MariaDB.
   *
   * @param indexes The indexes to be created on one table.
   * @return True if all indexes were created.
   */
  public static boolean createIndexes(JDBCIndex... indexes) {
    if (jdbcConnection == null || indexes.length == 0) {
      return false;
    }

    String table = indexes[0].getTableName();
    for (JDBCIndex index : indexes) {
      if (!table.equals(index.getTableName())) {
        return false;
      }
    }

    if (dbEngine != DB_MYSQL || indexes.length == 1) {
      for (JDBCIndex index : indexes) {
        if (!createIndex(index)) {
          return false;
        }
      }
      return true;
    }

    // Both engines can construct multiple secondary indexes in one ALTER TABLE operation.
    StringJoiner clauses = new StringJoiner(", ");
    for (JDBCIndex index : indexes) {
      clauses.add(
          "ADD INDEX "
              + getQuotedCompliantIdentifier(index.getIndexName())
              + " ("
              + getQuotedCompliantIdentifier(index.getIndexFieldName())
              + ")");
    }
    return executeIndexStatement(
        "ALTER TABLE " + getQuotedCompliantIdentifier(table) + " " + clauses);
  }

  private static boolean executeIndexStatement(String sqlStmt) {
    try (Statement stmt = jdbcConnection.createStatement()) {
      stmt.execute(sqlStmt);
    } catch (SQLException e) {
      JOptionPane.showMessageDialog(null, e.toString(), NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);
      return false;
    }
    return true;
  }

  /**
   * Create table without index.
   *
   * @param tableName The name of the table.
   * @param fields An array of fields.
   * @return True on success.
   */
  public static boolean createTable(String tableName, JDBCField[] fields) {
    return createTable(tableName, fields, null);
  }

  /**
   * Create a table with index(es).
   *
   * @param tableName The name of the table.
   * @param fields An array of fields.
   * @param indexes An array of indexes.
   * @return True on success.
   */
  public static boolean createTable(String tableName, JDBCField[] fields, JDBCIndex[] indexes) {

    if (jdbcConnection == null) {
      return false;
    }

    if (tableName == null || tableName.isBlank() || fields == null || fields.length == 0) {
      return false;
    }

    final String sqlStmt;

    try {
      StringBuilder sql = new StringBuilder();

      sql.append("CREATE TABLE ").append(getQuotedCompliantIdentifier(tableName)).append(" (");

      for (int i = 0; i < fields.length; i++) {
        if (fields[i] == null) {
          return false;
        }

        String fieldName = fields[i].getFieldName();
        String fieldType = fields[i].getFieldType();

        if (fieldName == null || fieldName.isBlank() || fieldType == null || fieldType.isBlank()) {
          return false;
        }

        sql.append(getQuotedCompliantIdentifier(fieldName)).append(" ").append(fieldType);

        if (i < fields.length - 1) {
          sql.append(", ");
        }
      }

      sql.append(")");
      sqlStmt = sql.toString();

    } catch (Exception ex) {
      ex.printStackTrace();
      JOptionPane.showMessageDialog(null, ex.toString(), NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);
      return false;
    }

    try (Statement stmt = jdbcConnection.createStatement()) {

      // Only drop the old table after the new SQL has been fully validated and built.
      dropTable(tableName);

      stmt.execute(sqlStmt);

    } catch (Exception ex) {
      ex.printStackTrace();
      JOptionPane.showMessageDialog(null, ex.toString(), NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);
      return false;
    }

    // Create the indexes after the table has been successfully created.
    if (indexes != null) {
      for (JDBCIndex index : indexes) {
        if (index == null || !createIndex(index)) {
          return false;
        }
      }
    }

    return true;
  }

  /**
   * Drops a table from the database.
   *
   * @param tableName The name of the table to drop.
   */
  public static void dropTable(String tableName) {
    if (jdbcConnection == null) {
      return;
    }

    if (tableExists(tableName)) {
      try (Statement stmt = jdbcConnection.createStatement()) {
        stmt.execute("DROP TABLE " + getQuotedCompliantIdentifier(tableName));
      } catch (SQLException e) {
        e.printStackTrace();
      }
    }
  }

  /**
   * Tries to convert the content of an object to an byte.
   *
   * @param object The Object to convert.
   * @return The converted value or Byte.MIN_VALUE on error.
   */
  public static byte getByte(Object object) {
    if (object instanceof BigDecimal) {
      BigDecimal v = (BigDecimal) object;

      return v.byteValue();
    }

    if (object instanceof BigInteger) {
      BigInteger v = (BigInteger) object;

      return v.byteValue();
    }

    if (object instanceof Short) {
      Short v = (Short) object;

      return v.byteValue();
    }

    if (object instanceof Integer) {
      Integer v = (Integer) object;

      return v.byteValue();
    }

    if (object instanceof Long) {
      Long v = (Long) object;

      return v.byteValue();
    }

    if (object instanceof Float) {
      Float v = (Float) object;

      return v.byteValue();
    }

    if (object instanceof Double) {
      Double v = (Double) object;

      return v.byteValue();
    }

    System.err.println("Unsuported type " + object.toString());

    return Byte.MIN_VALUE;
  }

  /**
   * Returns metadata about the columns of a database table.
   *
   * <p><strong>Resource ownership:</strong> the returned {@link ResultSet} must be closed by the
   * caller. This method does not close the {@code ResultSet} because it is returned to the caller
   * for iteration.
   *
   * <p>Typical usage:
   *
   * <pre>{@code
   * try (ResultSet rs = JDBCUtils.getColumns(tableName)) {
   *     while (rs.next()) {
   *         String columnName = rs.getString("COLUMN_NAME");
   *         // Use column metadata...
   *     }
   * }
   * }</pre>
   *
   * <p>Failing to close the returned {@code ResultSet} may keep JDBC resources, statements,
   * metadata objects, or database-driver internal structures alive longer than necessary.
   *
   * @param tableName the name of the table whose columns are requested
   * @return a {@code ResultSet} containing exact-table column metadata; the caller is responsible
   *     for closing it
   * @throws SQLException if the metadata query fails
   */
  public static ResultSet getColumns(String tableName) throws SQLException {
    return getColumns(jdbcConnection, tableName);
  }

  /**
   * Reads columns for one literal table name in the supplied connection's current catalog/schema.
   * Underscores and percent signs are escaped instead of matching similarly named tables. For a
   * literal metadata escape character, drivers disagree about escaping; a detached result is
   * filtered by exact table/schema names instead. The caller owns the returned result in both
   * cases.
   *
   * @param connection caller-owned connection
   * @param tableName literal unquoted table name
   * @return exact-table column metadata, positioned before its first row
   * @throws SQLException if metadata cannot be read
   */
  public static ResultSet getColumns(Connection connection, String tableName) throws SQLException {
    DatabaseMetaData metadata = connection.getMetaData();
    return columnsForName(connection, metadata, normalizedIdentifier(metadata, tableName));
  }

  /**
   * Reads columns of a table or view, preferring its exact name over the database's folded name.
   *
   * @param connection caller-owned connection
   * @param tableName unquoted table or view name
   * @return column metadata owned by the caller
   * @throws SQLException if metadata cannot be read
   */
  public static ResultSet getExistingColumns(Connection connection, String tableName)
      throws SQLException {
    DatabaseMetaData metadata = connection.getMetaData();
    return columnsForName(connection, metadata, tableName(connection, tableName, null, false));
  }

  private static ResultSet columnsForName(
      Connection connection, DatabaseMetaData metadata, String name) throws SQLException {
    String currentSchema = connection.getSchema();
    String schemaPattern = literalMetadataPattern(metadata, currentSchema);
    String tablePattern = literalMetadataPattern(metadata, name);
    ResultSet columns =
        metadata.getColumns(connection.getCatalog(), schemaPattern, tablePattern, null);
    if (tablePattern != null && (currentSchema == null || schemaPattern != null)) {
      return columns;
    }
    CachedRowSet exact;
    try (ResultSet rows = columns) {
      exact = RowSetProvider.newFactory().createCachedRowSet();
      exact.populate(rows);
    }
    while (exact.next()) {
      if (!name.equals(exact.getString("TABLE_NAME"))
          || (currentSchema != null && !currentSchema.equals(exact.getString("TABLE_SCHEM")))) {
        exact.deleteRow();
      }
    }
    exact.beforeFirst();
    return exact;
  }

  /**
   * Returns an identifier (table or field name) that complies with the constraints of the DBMS,
   * i.e. change to lower of upper cases if needed.
   *
   * @param identifier The identifier to test.
   * @return The compliant identifier.
   */
  public static String getCompliantIdentifier(String identifier) {
    return getIdentifier(identifier, false);
  }

  /**
   * Returns the SQL expression needed to properly insert a date in a row.
   *
   * @param date String in the YYYYMMDD format (8 numeric characters).
   * @return A string in the YYYY-MM-DD format or null on error.
   */
  public static String getDate(String date) {

    if (jdbcConnection == null) {
      return null;
    }

    // Test length must be 8.
    if (date.length() != 8) {
      System.err.println("Invalid date format:" + date);
      return null;
    }

    // All characters must be digits
    for (int i = 0; i < date.length(); i++) {
      if (!Character.isDigit(date.charAt(i))) {
        System.err.println("Invalid date format:" + date);
        return null;
      }
    }

    // Convert in "YYYY-MM-DD" format
    String date2 = date.substring(0, 4) + "-" + date.substring(4, 6) + "-" + date.substring(6, 8);

    return "'" + date2 + "'";
  }

  /**
   * Returns the ID of the DBMS.
   *
   * @return The ID of the database.
   */
  public static int getDbEngine() {

    if (jdbcConnection == null) {
      System.err.println("JDBC Connection not set.");
      return DB_UNKNOWN;
    }

    try {
      DatabaseMetaData dmd = jdbcConnection.getMetaData();
      String productName = dmd.getDatabaseProductName();

      if (productName.toLowerCase().indexOf("mysql") != -1) {
        return DB_MYSQL;
      }

      // Consider MariaDB as a MySQL database
      if (productName.toLowerCase().indexOf("mariadb") != -1) {
        return DB_MYSQL;
      }

      if (productName.toLowerCase().indexOf("hsql") != -1) {
        return DB_HSQLDB;
      }

      if (productName.toLowerCase().indexOf("postgresql") != -1) {
        return DB_POSTGRESQL;
      }

      if (productName.toLowerCase().indexOf("h2") != -1) {
        return DB_H2;
      }

    } catch (SQLException e) {
      e.printStackTrace();
    }

    return DB_UNKNOWN;
  }

  /**
   * Returns the ID of the DBMS.
   *
   * @param jdbcConnection A Connection to a database.
   * @return The ID of the database. @Deprecated Use {@link JDBCUtils#setConnection(Connection)} and
   *     {@link JDBCUtils#getDbEngine()}
   */
  @Deprecated
  public static int getDbEngine(Connection jdbcConnection) {

    setConnection(jdbcConnection);
    return getDbEngine();
  }

  /**
   * Returns the name of the DB engine.
   *
   * @return The product name of the DBMS.
   */
  public static String getDbEngineName() {

    if (jdbcConnection == null) {
      System.err.println("JDBC Connection not set.");
      return "";
    }

    try {
      DatabaseMetaData dmd = jdbcConnection.getMetaData();
      return dmd.getDatabaseProductName();

    } catch (SQLException e) {
      e.printStackTrace();
    }

    return "";
  }

  /**
   * Returns the name of the DB engine.
   *
   * @param jdbcConnection A Connection to a database.
   * @return The product name of the DBMS. @Deprecated Use {@link
   *     JDBCUtils#setConnection(Connection)} and {@link JDBCUtils#getDbEngineName()}
   */
  @Deprecated
  public static String getDbEngineName(Connection jdbcConnection) {
    setConnection(jdbcConnection);
    return getDbEngineName();
  }

  /**
   * Tries to convert the content of an object to an double.
   *
   * @param object The Object to convert.
   * @return The converted value or Double.MIN_VALUE on error.
   */
  public static double getDouble(Object object) {
    if (object instanceof BigDecimal) {
      BigDecimal v = (BigDecimal) object;

      return v.doubleValue();
    }

    if (object instanceof BigInteger) {
      BigInteger v = (BigInteger) object;

      return v.doubleValue();
    }

    if (object instanceof Short) {
      Short v = (Short) object;

      return v.doubleValue();
    }

    if (object instanceof Integer) {
      Integer v = (Integer) object;

      return v.doubleValue();
    }

    if (object instanceof Long) {
      Long v = (Long) object;

      return v.doubleValue();
    }

    if (object instanceof Float) {
      Float v = (Float) object;

      return v.doubleValue();
    }

    if (object instanceof Double) {
      Double v = (Double) object;

      return v.doubleValue();
    }

    System.err.println("Unsuported type " + object.toString());

    return Double.MIN_VALUE;
  }

  /**
   * Tries to convert the content of an object to an float.
   *
   * @param object The Object to convert.
   * @return The converted value or Float.MIN_VALUE on error.
   */
  public static float getFloat(Object object) {
    double d = getDouble(object);

    if (d == Double.MIN_VALUE) {
      return Float.MIN_VALUE;
    } else {
      return (float) d;
    }
  }

  /** Returns a compliant identifier, with or without quotes. */
  private static String getIdentifier(String identifier, boolean quoted) {

    if (identifier == null) {
      return null;
    }

    if (jdbcConnection == null) {
      return identifier;
    }

    String formattedIdentifier = identifier;
    if (jdbcConnection == null) {
      return identifier;
    } else {

      try {

        // Lower or Upper case?
        if (dmd.storesMixedCaseIdentifiers()) {
          formattedIdentifier = identifier;
        } else if (dmd.storesLowerCaseIdentifiers()) {
          formattedIdentifier = identifier.toLowerCase();
        } else if (dmd.storesUpperCaseIdentifiers()) {
          formattedIdentifier = identifier.toUpperCase();
        }

        if (quoted) {
          String quotes = dmd.getIdentifierQuoteString();
          if (!quotes.equals(" ")) {
            // Could already be quoted...
            if (!formattedIdentifier.startsWith(quotes) || !formattedIdentifier.endsWith(quotes)) {
              formattedIdentifier =
                  quotes + formattedIdentifier.replace(quotes, quotes + quotes) + quotes;
            }
          }
        }

      } catch (Exception e) {
        System.err.println(e.toString());
        return null;
      }

      return formattedIdentifier;
    }
  }

  /**
   * Tries to convert the content of an object to an int.
   *
   * @param object The Object to convert.
   * @return The converted value or Integer.MIN_VALUE on error.
   */
  public static int getInt(Object object) {
    if (object instanceof BigDecimal) {
      BigDecimal v = (BigDecimal) object;

      return v.intValue();
    }

    if (object instanceof BigInteger) {
      BigInteger v = (BigInteger) object;

      return v.intValue();
    }

    if (object instanceof Short) {
      Short v = (Short) object;

      return v.intValue();
    }

    if (object instanceof Integer) {
      Integer v = (Integer) object;

      return v.intValue();
    }

    if (object instanceof Long) {
      Long v = (Long) object;

      return v.intValue();
    }

    if (object instanceof Float) {
      Float v = (Float) object;

      return v.intValue();
    }

    if (object instanceof Double) {
      Double v = (Double) object;

      return v.intValue();
    }

    if (object instanceof String) {
      Double v = Double.parseDouble((String) object);

      return v.intValue();
    }

    System.err.println("Unsuported type " + object.toString());

    return Integer.MIN_VALUE;
  }

  /**
   * Tries to convert the content of an object to an long.
   *
   * @param object The Object to convert.
   * @return The converted value or Long.MIN_VALUE on error.
   */
  public static long getLong(Object object) {
    if (object instanceof BigDecimal) {
      BigDecimal v = (BigDecimal) object;

      return v.longValue();
    }

    if (object instanceof BigInteger) {
      BigInteger v = (BigInteger) object;

      return v.longValue();
    }

    if (object instanceof Short) {
      Short v = (Short) object;

      return v.longValue();
    }

    if (object instanceof Integer) {
      Integer v = (Integer) object;

      return v.longValue();
    }

    if (object instanceof Long) {
      Long v = (Long) object;

      return v.longValue();
    }

    if (object instanceof Float) {
      Float v = (Float) object;

      return v.longValue();
    }

    if (object instanceof Double) {
      Double v = (Double) object;

      return v.longValue();
    }

    if (object instanceof String) {
      Double v = Double.parseDouble((String) object);

      return v.longValue();
    }

    System.err.println("Unsuported type " + object.toString());

    return Long.MIN_VALUE;
  }

  /**
   * There is no reliable way to obtain a usable column width for numerical values in a SQL table.
   * This method returns a width based on the maximum/minimum values stored in the column. This is
   * useful when a SQL table must be exported as a DBF file.
   *
   * @param tableName The name of the table that contains the column to check.
   * @param fieldName The field name representing the column.
   * @param decimalDigits The number of digits to keep after the decimal point.
   * @return The width of the numerical field.
   */
  public static int getNumWidth(String tableName, String fieldName, int decimalDigits) {
    if (jdbcConnection == null) {
      return -1;
    }
    try {
      return getNumWidths(tableName, Collections.singletonMap(fieldName, decimalDigits))
          .get(fieldName);
    } catch (SQLException e) {
      e.printStackTrace();
      return -1;
    }
  }

  /**
   * Estimates DBF widths for numeric columns with one aggregate query for the entire table.
   *
   * <p>Each column contributes a MAX/MIN pair, avoiding two separate queries per column during
   * export or layer synchronization. Values use the same double conversion and fixed-decimal
   * formatting as {@link #getNumWidth(String, String, int)}. An empty table or all-NULL column is
   * formatted as zero, preserving JDBC's {@code getDouble} behavior. Widths are never cached, since
   * table contents may change between exports.
   *
   * @param tableName The table to inspect.
   * @param decimalDigits Numeric column names mapped to their required decimal counts.
   * @return Widths keyed by the supplied column names, or an empty map without querying the
   *     database if no numeric columns were supplied.
   * @throws SQLException If the connection is missing or the query fails. Callers must not export
   *     or accept a table structure using incomplete widths.
   */
  public static Map<String, Integer> getNumWidths(
      String tableName, Map<String, Integer> decimalDigits) throws SQLException {
    if (decimalDigits.isEmpty()) {
      return new LinkedHashMap<>();
    }
    if (jdbcConnection == null) {
      throw new SQLException("No JDBC connection for numeric column widths");
    }

    return getNumWidths(jdbcConnection, tableName, decimalDigits, false);
  }

  /**
   * Calculates numeric DBF field widths using exact column names from JDBC metadata.
   *
   * @param connection caller-owned connection
   * @param tableName unquoted table or view name
   * @param decimalDigits exact column names and their decimal scales
   * @return formatted widths by column name
   * @throws SQLException if the query fails
   */
  public static Map<String, Integer> getNumWidths(
      Connection connection, String tableName, Map<String, Integer> decimalDigits)
      throws SQLException {
    return getNumWidths(connection, tableName, decimalDigits, true);
  }

  private static Map<String, Integer> getNumWidths(
      Connection connection, String tableName, Map<String, Integer> decimalDigits,
      boolean exactColumns) throws SQLException {
    Map<String, Integer> widths = new LinkedHashMap<>();
    if (decimalDigits.isEmpty()) {
      return widths;
    }
    String quotedTable = exactColumns
        ? getQuotedTableIdentifier(connection, tableName)
        : getQuotedCompliantIdentifier(tableName);
    StringJoiner sql = new StringJoiner(", ", "SELECT ", " FROM " + quotedTable);
    for (String fieldName : decimalDigits.keySet()) {
      String quotedName = exactColumns
          ? quoteIdentifier(connection, fieldName)
          : getQuotedCompliantIdentifier(fieldName);
      sql.add("MAX(" + quotedName + "), MIN(" + quotedName + ")");
    }

    try (Statement stmt = connection.createStatement();
        ResultSet rs = stmt.executeQuery(sql.toString())) {
      if (!rs.next()) {
        throw new SQLException("No aggregate row for numeric column widths");
      }
      int column = 1;
      for (Map.Entry<String, Integer> field : decimalDigits.entrySet()) {
        int digits = field.getValue();
        StringBuilder pattern = new StringBuilder("#");
        if (digits > 0) {
          pattern.append('.');
          for (int i = 0; i < digits; i++) {
            pattern.append('0');
          }
        }
        DecimalFormat format = new DecimalFormat(pattern.toString());
        format.setMaximumFractionDigits(digits);
        int maxWidth = format.format(rs.getDouble(column++)).length();
        int minWidth = format.format(rs.getDouble(column++)).length();
        widths.put(field.getKey(), Math.max(maxWidth, minWidth));
      }
    }
    return widths;
  }

  /**
   * Returns an identifier (table or field name) that complies with the constraints of the DBMS,
   * i.e. change to lower of upper cases if needed. The method also adds quotes, depending on those
   * used by the DBMS (none, single or double quotes).
   *
   * @param identifier The identifier to test.
   * @return The compliant identifier.
   */
  public static String getQuotedCompliantIdentifier(String identifier) {
    return getIdentifier(identifier, true);
  }

  /**
   * Returns metadata about database tables matching the given table name pattern.
   *
   * <p><strong>Resource ownership:</strong> the returned {@link ResultSet} is live and must be
   * closed by the caller. This method does not close the {@code ResultSet} because it is returned
   * to the caller for iteration.
   *
   * <p>Typical usage:
   *
   * <pre>{@code
   * try (ResultSet rs = JDBCUtils.getTables()) {
   *     while (rs.next()) {
   *         String tableName = rs.getString("TABLE_NAME");
   *         // Use table metadata...
   *     }
   * }
   * }</pre>
   *
   * <p>Failing to close the returned {@code ResultSet} may keep JDBC resources, statements,
   * metadata objects, or database-driver internal structures alive longer than necessary.
   *
   * @return a live {@code ResultSet} containing table metadata; the caller is responsible for
   *     closing it
   * @throws SQLException if the metadata query fails
   */
  public static ResultSet getTables() throws SQLException {
    return getTables(null);
  }

  /**
   * Tests if the given table name exists. Note that the returned ResultSet must be closed by the
   * caller.
   *
   * @return A non-empyu result set if table exits.
   * @throws SQLException on error.
   */
  private static ResultSet getTables(String tableName) throws SQLException {
    String[] userTables = {"TABLE"};
    ResultSet rs = dmd.getTables(catalog, schema, getCompliantIdentifier(tableName), userTables);
    return rs;
  }

  /**
   * Tests if the DB engine supports batch processing.
   *
   * @return True if batch is supported.
   */
  public static boolean hasBatchSupport() {

    boolean hasBatchSupport = false;

    try {
      if (dmd.supportsBatchUpdates()) {
        hasBatchSupport = true;
      }
    } catch (SQLException e) {
      e.printStackTrace();
    }
    return hasBatchSupport;
  }

  /**
   * Tests if the given field is present in a table.
   *
   * @param tableName The name of the table to check.
   * @param fieldName The name of the field to check.
   * @return True on success.
   */
  public static boolean hasField(String tableName, String fieldName) {

    if (jdbcConnection == null) {
      return false;
    }

    try {
      return findColumn(jdbcConnection, unquotedTableName(tableName), fieldName) != null;
    } catch (SQLException e) {
      e.printStackTrace();
      return false;
    }
  }

  private static String findColumn(Connection connection, String tableName, String fieldName)
      throws SQLException {
    try (ResultSet columns = getExistingColumns(connection, tableName)) {
      while (columns.next()) {
        String actual = columns.getString("COLUMN_NAME");
        if (actual.equalsIgnoreCase(fieldName)) {
          return actual;
        }
      }
      return null;
    }
  }

  private static String unquotedTableName(String name) throws SQLException {
    String quote = jdbcConnection.getMetaData().getIdentifierQuoteString();
    if (name != null && quote != null && !quote.isBlank() && name.length() >= 2 * quote.length()
        && name.startsWith(quote) && name.endsWith(quote)) {
      return name.substring(quote.length(), name.length() - quote.length())
          .replace(quote + quote, quote);
    }
    return name;
  }

  /**
   * Return true if a column in a table contains several different values.
   *
   * @param tableName The name of the table to check.
   * @param fieldName The name of the field to check.
   * @return True on success.
   */
  public static boolean hasSeveralValues(String tableName, String fieldName) {

    if (jdbcConnection == null) {
      return false;
    }

    try {
      // Older results may omit optional columns. Probe metadata without failing their transaction.
      String name = unquotedTableName(tableName);
      String column = findColumn(jdbcConnection, name, fieldName);
      if (column == null) {
        return false;
      }
      String sql =
          "SELECT DISTINCT "
              + quoteIdentifier(jdbcConnection, column)
              + " FROM "
              + getQuotedTableIdentifier(jdbcConnection, name);
      try (Statement stmt = jdbcConnection.createStatement()) {
        stmt.setMaxRows(2);
        try (ResultSet rows = stmt.executeQuery(sql)) {
          return rows.next() && rows.next();
        }
      }
    } catch (SQLException e) {
      return false;
    }
  }

  /**
   * Renames a table in the database.
   *
   * @param currentTableName The current table name.
   * @param newTableName The new name of the table.
   * @return True on success.
   */
  public static boolean renameTable(String currentTableName, String newTableName) {

    if (jdbcConnection == null) {
      return false;
    }

    String currentTableIdentifier = getQuotedCompliantIdentifier(currentTableName);
    String newTableIdentifier = getQuotedCompliantIdentifier(newTableName);

    if (tableExists(currentTableName)) {
      String sqlStmt = "alter table " + currentTableIdentifier + " rename to " + newTableIdentifier;

      try (Statement stmt = jdbcConnection.createStatement()) {
        stmt.execute(sqlStmt);
      } catch (SQLException e) {
        e.printStackTrace();
        return false;
      }
    }

    return true;
  }

  /** Clears the resources linked to the connection. */
  private static void clearConnectionState() {
    jdbcConnection = null;
    dmd = null;
    catalog = null;
    schema = null;
    dbEngine = DB_UNKNOWN;
  }

  /**
   * Set the JDBC connection.
   *
   * @param con JDBC connection
   * @return False on error.
   */
  public static boolean setConnection(Connection con) {
    jdbcConnection = con;

    if (con == null) {
      clearConnectionState();
      return true;
    }

    dbEngine = getDbEngine();

    try {
      dmd = jdbcConnection.getMetaData();
    } catch (SQLException e) {
      e.printStackTrace();
      clearConnectionState();
      return false;
    }

    schema = null;
    if (dbEngine == DB_H2) {
      schema = "PUBLIC";
    }

    catalog = null;
    if (dbEngine == DB_MYSQL) {
      catalog = "";
    }

    return true;
  }

  /** H2 and HSQLDB databases can be compacted at shutdown time. */
  public static void shutdownCompact() {
    Connection connection = jdbcConnection;

    if (connection == null) {
      return;
    }

    try {
      if (dbEngine == DB_HSQLDB || dbEngine == DB_H2) {
        // Compact database
        try (Statement stmt = connection.createStatement()) {
          stmt.execute("SHUTDOWN COMPACT");
        }
      }
    } catch (SQLException e) {
      e.printStackTrace();
    } finally {
      clearConnectionState();
    }
  }

  /**
   * H2 and HSQLDB databases can be compacted at shutdown time.
   *
   * @param jdbcConnection An open JDBC connection. @Deprecated Replaced by {@link
   *     JDBCUtils#shutdownCompact()}
   */
  @Deprecated
  public static void shutdownCompact(Connection jdbcConnection) {
    if (jdbcConnection == null) {
      return;
    }

    try {
      String productName = jdbcConnection.getMetaData().getDatabaseProductName().toLowerCase();
      if (productName.contains("hsql") || productName.contains("h2")) {

        // Compact database
        try (Statement stmt = jdbcConnection.createStatement()) {
          stmt.execute("SHUTDOWN COMPACT");
        }
      }
    } catch (SQLException e) {
      e.printStackTrace();
    }
  }

  /**
   * Returns true if a the table already exists in the database.
   *
   * @param tableName The name of the table to check.
   * @return True on success.
   */
  public static boolean tableExists(String tableName) {
    if (jdbcConnection == null || dmd == null) {
      return false;
    }
    try {
      return tableExists(jdbcConnection, tableName);
    } catch (SQLException e) {
      e.printStackTrace();
    }
    return false;
  }

  /**
   * Checks an exact table name in the supplied connection's current catalog/schema. Unlike the
   * convenience overload, this method propagates metadata failures to persistence callers.
   *
   * @param connection caller-owned connection
   * @param tableName literal, unquoted table name; percent and underscore are not wildcards
   * @return whether that exact table exists
   * @throws SQLException if the table metadata cannot be read
   */
  public static boolean tableExists(Connection connection, String tableName) throws SQLException {
    if (tableName == null || tableName.isEmpty()) {
      return false;
    }
    DatabaseMetaData metadata = connection.getMetaData();
    return hasExactTable(connection, metadata, normalizedIdentifier(metadata, tableName),
        new String[] {"TABLE"});
  }

  /**
   * Finds a table by its exact name, falling back to the database's unquoted-name convention.
   * Searches only the current catalog and schema.
   *
   * @param connection caller-owned connection
   * @param name unquoted table name
   * @return the stored name, or null if no table matches
   * @throws SQLException if metadata cannot be read
   */
  public static String findTableName(Connection connection, String name) throws SQLException {
    if (name == null || name.isEmpty()) {
      return null;
    }
    return tableName(connection, name, new String[] {"TABLE"}, true);
  }

  /**
   * Quotes a table or view name, preserving the spelling of an existing quoted identifier.
   * A missing name is quoted using the database's unquoted-name convention.
   *
   * @param connection caller-owned connection
   * @param name unquoted table or view name
   * @return a quoted SQL identifier
   * @throws SQLException if metadata cannot be read or quoting is unsupported
   */
  public static String getQuotedTableIdentifier(Connection connection, String name)
      throws SQLException {
    return quoteIdentifier(connection, tableName(connection, name, null, false));
  }

  /**
   * Quotes an exact identifier without changing its case.
   *
   * @param connection caller-owned connection
   * @param name exact, unquoted identifier
   * @return a quoted SQL identifier
   * @throws SQLException if metadata cannot be read or quoting is unsupported
   */
  public static String quoteIdentifier(Connection connection, String name) throws SQLException {
    String quote = connection.getMetaData().getIdentifierQuoteString();
    if (quote == null || quote.isBlank()) {
      throw new SQLException("The database cannot quote identifier: " + name);
    }
    return quote + name.replace(quote, quote + quote) + quote;
  }

  private static String tableName(
      Connection connection, String name, String[] types, boolean requireExisting)
      throws SQLException {
    if (name == null || name.isEmpty()) {
      throw new SQLException("A table name is required");
    }
    DatabaseMetaData metadata = connection.getMetaData();
    String folded = normalizedIdentifier(metadata, name);
    if (!name.equals(folded) && hasExactTable(connection, metadata, name, types)) {
      return name;
    }
    return !requireExisting || hasExactTable(connection, metadata, folded, types) ? folded : null;
  }

  private static boolean hasExactTable(
      Connection connection, DatabaseMetaData metadata, String name, String[] types)
      throws SQLException {
    String currentSchema = connection.getSchema();
    try (ResultSet rows =
        metadata.getTables(
            connection.getCatalog(),
            literalMetadataPattern(metadata, currentSchema),
            literalMetadataPattern(metadata, name),
            types)) {
      while (rows.next()) {
        if (name.equals(rows.getString("TABLE_NAME"))
            && (currentSchema == null || currentSchema.equals(rows.getString("TABLE_SCHEM")))) {
          return true;
        }
      }
    }
    return false;
  }

  private static String normalizedIdentifier(DatabaseMetaData metadata, String name)
      throws SQLException {
    if (metadata.storesLowerCaseIdentifiers()) {
      return name.toLowerCase(java.util.Locale.ROOT);
    }
    if (metadata.storesUpperCaseIdentifiers()) {
      return name.toUpperCase(java.util.Locale.ROOT);
    }
    return name;
  }

  private static String literalMetadataPattern(DatabaseMetaData metadata, String name)
      throws SQLException {
    if (name == null) {
      return null;
    }
    String escape = metadata.getSearchStringEscape();
    if (escape == null || escape.isEmpty() || name.contains(escape)) {
      // Literal escape characters are handled inconsistently by drivers; compare names directly.
      return null;
    }
    return name.replace("_", escape + "_").replace("%", escape + "%");
  }

  /**
   * This constructor is maintained for backward compatibility (before Nodus 8).
   *
   * @param jdbcConnection The connection to the database @Deprecated Use JDBCUtils in a pure static
   *     way.
   */
  @Deprecated
  public JDBCUtils(Connection jdbcConnection) {
    setConnection(jdbcConnection);
  }
}
