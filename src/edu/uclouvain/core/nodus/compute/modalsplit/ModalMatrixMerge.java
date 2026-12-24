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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;

/** Optional assignment demand formed by summing the selected modal matrices. */
final class ModalMatrixMerge {
  private static final int BATCH_SIZE = 5000;

  private enum Dialect {
    MYSQL, H2, HSQLDB, POSTGRESQL;

    static Dialect forConnection(Connection connection) throws SQLException {
      String product = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
      if (product.contains("mariadb") || product.contains("mysql")) {
        return MYSQL;
      }
      if (product.contains("hsql")) {
        return HSQLDB;
      }
      if (product.equals("h2")) {
        return H2;
      }
      if (product.contains("postgresql")) {
        return POSTGRESQL;
      }
      return null;
    }
  }

  /** One session-local table and its additive, indexed merge syntax. */
  private record IndexedStage(Dialect dialect, Connection owner, String name, String quantityType) {
    String table() {
      return dialect == Dialect.HSQLDB ? "SESSION." + name : name;
    }

    String createSql() {
      String heading = switch (dialect) {
        case MYSQL, POSTGRESQL -> "CREATE TEMPORARY TABLE ";
        case H2 -> "CREATE LOCAL TEMPORARY TABLE ";
        case HSQLDB -> "DECLARE LOCAL TEMPORARY TABLE ";
      };
      String ending = switch (dialect) {
        case MYSQL -> " ENGINE=InnoDB";
        case HSQLDB, POSTGRESQL -> " ON COMMIT PRESERVE ROWS";
        case H2 -> "";
      };
      return heading + name + " (grp BIGINT, org BIGINT, dst BIGINT, qty " + quantityType
          + ", UNIQUE (grp, org, dst))" + ending;
    }

    String dropSql() {
      String drop =
          dialect == Dialect.MYSQL ? "DROP TEMPORARY TABLE IF EXISTS " : "DROP TABLE IF EXISTS ";
      return drop + table();
    }

    String upsert(String source, boolean values) {
      if (dialect == Dialect.MYSQL || dialect == Dialect.POSTGRESQL) {
        // PostgreSQL may rewrite batched VALUES into one INSERT, which cannot update
        // the same conflict key twice. A parameterized SELECT keeps each row separate.
        if (dialect == Dialect.POSTGRESQL && values) {
          source = "SELECT CAST(? AS BIGINT), CAST(? AS BIGINT), CAST(? AS BIGINT), "
              + "CAST(? AS " + quantityType + ")";
        }
        return "INSERT INTO " + table() + " (grp, org, dst, qty) " + source
            + (dialect == Dialect.MYSQL
                ? " ON DUPLICATE KEY UPDATE qty = " + table() + ".qty + VALUES(qty)"
                : " ON CONFLICT (grp, org, dst) DO UPDATE SET qty = " + table()
                    + ".qty + EXCLUDED.qty");
      }
      String relation = values ? "(VALUES (CAST(? AS BIGINT), CAST(? AS BIGINT), "
          + "CAST(? AS BIGINT), CAST(? AS " + quantityType + ")))"
          : "(" + source + ")";
      return "MERGE INTO " + table() + " AS target USING " + relation
          + " AS incoming(grp, org, dst, qty) ON (target.grp = incoming.grp"
          + " AND target.org = incoming.org AND target.dst = incoming.dst)"
          + " WHEN MATCHED THEN UPDATE SET qty = target.qty + incoming.qty"
          + " WHEN NOT MATCHED THEN INSERT (grp, org, dst, qty)"
          + " VALUES (incoming.grp, incoming.org, incoming.dst, incoming.qty)";
    }
  }

  private ModalMatrixMerge() {}

  static String validateName(String name, Collection<String> sources, String parameterTable) {
    if (name == null || name.isBlank()) {
      return "";
    }
    name = name.trim();
    if (name.length() > 64 || !name.matches("[A-Za-z0-9_&()-][A-Za-z0-9_ &()-]*")) {
      throw new IllegalArgumentException(
          "The merged OD table name must have at most 64 characters and use only letters, "
              + "digits, spaces, underscores, hyphens, ampersands or parentheses.");
    }
    for (String source : sources) {
      if (name.equalsIgnoreCase(source)) {
        throw new IllegalArgumentException(
            "The merged OD table must differ from every selected modal matrix: " + source);
      }
    }
    if (name.equalsIgnoreCase(parameterTable)) {
      throw new IllegalArgumentException(
          "The merged OD table must differ from the parameter table.");
    }
    return name;
  }

  /** Finds the exact identifier in the active schema, including case-preserving table names. */
  private static String existing(Connection connection, String name) throws SQLException {
    String catalog = connection.getCatalog();
    String schema = connection.getSchema();
    try (ResultSet tables =
        connection.getMetaData().getTables(catalog, schema, "%", null)) {
      while (tables.next()) {
        // JDBC treats the schema as a pattern, including underscores and percent signs.
        if ((catalog != null && !catalog.equals(tables.getString("TABLE_CAT")))
            || (schema != null && !schema.equals(tables.getString("TABLE_SCHEM")))) {
          continue;
        }
        if (name.equalsIgnoreCase(tables.getString("TABLE_NAME"))) {
          String type = tables.getString("TABLE_TYPE");
          if (!"TABLE".equals(type) && !"BASE TABLE".equals(type)) {
            throw new SQLException("The merged OD name refers to a non-table object: " + name);
          }
          return tables.getString("TABLE_NAME");
        }
      }
    }
    return null;
  }

  static boolean exists(Connection connection, String name) throws SQLException {
    String actual = existing(connection, name);
    if (actual == null) {
      return false;
    }
    columns(connection, actual);
    return true;
  }

  private static String quoted(Connection connection, String name) throws SQLException {
    String quote = connection.getMetaData().getIdentifierQuoteString();
    if (quote == null || quote.isBlank()) {
      throw new SQLException("This database cannot quote OD table identifiers.");
    }
    return quote + name.replace(quote, quote + quote) + quote;
  }

  private static Map<String, String> columns(Connection connection, String table)
      throws SQLException {
    Map<String, String> columns = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    try (Statement statement = connection.createStatement();
        ResultSet result =
            statement.executeQuery("SELECT * FROM " + quoted(connection, table) + " WHERE 1=0")) {
      for (int index = 1; index <= result.getMetaData().getColumnCount(); index++) {
        String name = result.getMetaData().getColumnName(index);
        columns.put(name, quoted(connection, name));
      }
    }
    if (!columns.keySet().containsAll(List.of("grp", "org", "dst", "qty"))
        || columns.containsKey("iteration")) {
      throw new SQLException("Not a basic OD table: " + table);
    }
    return columns;
  }

  /**
   * Creates an empty destination before the parameter transaction (DDL can implicitly commit). Its
   * contents are subsequently written inside that transaction, so a failed or canceled save
   * restores an existing destination together with the previous parameters.
   */
  static Prepared prepare(
      Connection connection,
      String name,
      Collection<String> sources,
      String parameterTable,
      boolean overwrite)
      throws SQLException {
    return prepare(connection, connection, name, sources, parameterTable, overwrite);
  }

  static Prepared prepare(
      Connection connection,
      Connection reader,
      String name,
      Collection<String> sources,
      String parameterTable,
      boolean overwrite)
      throws SQLException {
    name = validateName(name, sources, parameterTable);
    if (name.isEmpty()) {
      throw new IllegalArgumentException("Supply a merged OD table name.");
    }
    List<String> queries = new ArrayList<>();
    for (String source : sources) {
      String actual = existing(reader, source);
      if (actual == null) {
        throw new SQLException("Modal OD table not found: " + source);
      }
      Map<String, String> fields = columns(reader, actual);
      queries.add(
          "SELECT "
              + fields.get("grp")
              + " AS grp, "
              + fields.get("org")
              + " AS org, "
              + fields.get("dst")
              + " AS dst, COALESCE("
              + fields.get("qty")
              + ", 0) AS qty FROM "
              + quoted(reader, actual));
    }
    if (queries.isEmpty()) {
      throw new IllegalArgumentException("Select modal OD tables to merge.");
    }
    String actual = existing(connection, name);
    boolean created = actual == null;
    if (!created && !overwrite) {
      throw new SQLException(
          "The merged OD table now exists; confirm replacement before retrying: " + name);
    }
    if (created) {
      if (!connection.getAutoCommit()) {
        throw new SQLException(
            "Create the merged OD table using a separate auto-commit connection.");
      }
      actual = name;
      if (name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
        if (connection.getMetaData().storesUpperCaseIdentifiers()) {
          actual = name.toUpperCase(java.util.Locale.ROOT);
        } else if (connection.getMetaData().storesLowerCaseIdentifiers()) {
          actual = name.toLowerCase(java.util.Locale.ROOT);
        }
      }
      try (Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            "CREATE TABLE "
                + quoted(connection, actual)
                + " (grp INTEGER, org INTEGER, dst INTEGER, qty DECIMAL(12,0))");
      }
    }
    Map<String, String> fields = columns(connection, actual);
    String table = quoted(connection, actual);
    boolean hasClass = fields.containsKey("class");
    String insertColumns =
        "INSERT INTO "
            + table
            + " ("
            + fields.get("grp")
            + ","
            + fields.get("org")
            + ","
            + fields.get("dst")
            + ","
            + fields.get("qty")
            + (hasClass ? "," + fields.get("class") : "")
            + ")";
    Prepared prepared = new Prepared(connection, reader, table, insertColumns, queries,
        hasClass, created);
    try {
      prepared.prepareIndexedStage();
      return prepared;
    } catch (SQLException | RuntimeException failure) {
      try {
        prepared.close();
      } catch (SQLException cleanup) {
        failure.addSuppressed(cleanup);
      }
      throw failure;
    }
  }

  static final class Prepared implements AutoCloseable {
    private final Connection connection;
    private final Connection reader;
    private final String table;
    private final String insertColumns;
    private final List<String> queries;
    private final boolean hasClass;
    private final boolean created;
    private IndexedStage indexedStage;
    private boolean completed;

    private Prepared(
        Connection connection,
        Connection reader,
        String table,
        String insertColumns,
        List<String> queries,
        boolean hasClass,
        boolean created) {
      this.connection = connection;
      this.reader = reader;
      this.table = table;
      this.insertColumns = insertColumns;
      this.queries = queries;
      this.hasClass = hasClass;
      this.created = created;
    }

    /** Prepares DDL before the save transaction, including on engines with committing DDL. */
    private void prepareIndexedStage() throws SQLException {
      Dialect dialect = Dialect.forConnection(connection);
      if (dialect == null || !connection.getAutoCommit()
          || (dialect == Dialect.MYSQL && reader == connection) || !numericSources()) {
        return;
      }
      String quantityType = quantityType(dialect);
      if (quantityType == null) {
        return;
      }
      // HSQLDB local temporary tables can be declared and dropped on the source connection
      // without committing pending work. This permits a set-based merge on that connection.
      Connection owner = dialect == Dialect.HSQLDB ? reader : connection;
      IndexedStage candidate = new IndexedStage(dialect, owner,
          quoted(owner, "NMM_" + UUID.randomUUID().toString().replace("-", "")), quantityType);
      try (Statement statement = owner.createStatement()) {
        try {
          statement.executeUpdate(candidate.createSql());
          indexedStage = candidate;
        } catch (SQLException unsupported) {
          // A database may deny temporary-table creation. Retain the original GROUP BY path.
          try {
            statement.executeUpdate(candidate.dropSql());
          } catch (SQLException cleanup) {
            unsupported.addSuppressed(cleanup);
            throw unsupported;
          }
        }
      }
    }

    void write() throws SQLException {
      if (connection.getAutoCommit()) {
        throw new SQLException("Merge OD quantities inside the parameter save transaction.");
      }
      try (Statement statement = connection.createStatement()) {
        statement.executeUpdate("DELETE FROM " + table);
      }
      // Read through the project connection: selected matrices can have pending edits which
      // must be included without committing unrelated project work on the saving connection.
      if (indexedStage != null) {
        writeIncrementally(indexedStage);
        return;
      }
      copyRows(aggregateQuery() + " GROUP BY grp, org, dst", destinationInsert(),
          reader != connection);
    }

    private String destinationInsert() {
      return insertColumns + " VALUES (?,?,?,?" + (hasClass ? ",0" : "") + ")";
    }

    private String aggregateQuery() {
      return "SELECT grp, org, dst, SUM(qty) AS qty FROM ("
          + String.join(" UNION ALL ", queries) + ") modal_quantities";
    }

    /** Retains SQL's original coercion/grouping for legacy tables with nonnumeric columns. */
    private boolean numericSources() throws SQLException {
      try (Statement statement = reader.createStatement()) {
        for (String source : queries) {
          try (ResultSet empty = statement.executeQuery(
              "SELECT * FROM (" + source + ") od_types WHERE 1=0")) {
            ResultSetMetaData columns = empty.getMetaData();
            for (int i = 1; i <= 3; i++) {
              switch (columns.getColumnType(i)) {
                case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT:
                  break;
                default:
                  return false;
              }
            }
            switch (columns.getColumnType(4)) {
              case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.NUMERIC,
                  Types.DECIMAL, Types.FLOAT, Types.REAL, Types.DOUBLE:
                break;
              default:
                return false;
            }
          }
        }
      }
      return true;
    }

    /** Obtain the database's SUM result type so staged quantities are not rounded prematurely. */
    private String quantityType(Dialect dialect) throws SQLException {
      try (Statement statement = reader.createStatement();
          ResultSet empty = statement.executeQuery(
              aggregateQuery() + " WHERE 1=0 GROUP BY grp, org, dst")) {
        ResultSetMetaData fields = empty.getMetaData();
        return switch (fields.getColumnType(4)) {
          case Types.FLOAT, Types.DOUBLE -> "DOUBLE PRECISION";
          case Types.REAL -> "REAL";
          case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> "BIGINT";
          case Types.NUMERIC, Types.DECIMAL -> {
            int precision = fields.getPrecision(4);
            int scale = fields.getScale(4);
            if (dialect == Dialect.POSTGRESQL) {
              yield "NUMERIC";
            }
            yield precision > 0 && scale >= 0 && scale <= precision
                ? "DECIMAL(" + precision + "," + scale + ")" : null;
          }
          default -> null;
        };
      }
    }

    /** Accumulates modal quantities by indexed OD key within the save transaction. */
    private void writeIncrementally(IndexedStage stage) throws SQLException {
      checkCanceled();
      try (Statement statement = stage.owner().createStatement()) {
        // A retry must start with an empty private table even if the previous save failed.
        statement.executeUpdate("DELETE FROM " + stage.table());
        boolean nullableKeys = false;
        for (String source : queries) {
          checkCanceled();
          if (stage.owner() == reader) {
            // A set-based merge must have at most one row per key in each source table.
            String grouped = "SELECT grp, org, dst, SUM(qty) AS qty FROM (" + source
                + ") modal_source GROUP BY grp, org, dst";
            statement.executeUpdate(stage.upsert(grouped, false));
          } else {
            // Read a pending-edit transaction using plain SELECTs, without locking its rows.
            nullableKeys |= copyRows(source, stage.upsert("VALUES (?,?,?,?)", true), true);
          }
        }
        checkCanceled();
        if (stage.owner() == reader) {
          statement.setMaxRows(1);
          try (ResultSet keys = statement.executeQuery("SELECT 1 FROM " + stage.table()
              + " WHERE grp IS NULL OR org IS NULL OR dst IS NULL")) {
            nullableKeys = keys.next();
          } finally {
            statement.setMaxRows(0);
          }
        }
        // A unique index does not combine NULL keys. Group them as in the original query.
        String quantity = nullableKeys ? "SUM(qty)" : "qty";
        String select = "SELECT grp, org, dst, " + quantity;
        String from = " FROM " + stage.table() + (nullableKeys ? " GROUP BY grp, org, dst" : "");
        // Round only when publishing the summed quantity to the destination.
        if (stage.owner() == connection) {
          statement.executeUpdate(insertColumns + " " + select + (hasClass ? ",0" : "") + from);
        } else {
          copyRows(select + from, destinationInsert(), true);
        }
        checkCanceled();
      }
    }

    private boolean copyRows(String query, String insert, boolean streaming) throws SQLException {
      boolean nullableKeys = false;
      // The reader can be the project connection, whose keepalive must wait for this read.
      synchronized (reader) {
        try (Statement select = reader.createStatement();
            PreparedStatement output = connection.prepareStatement(insert)) {
          if (streaming) {
            select.setFetchSize(BATCH_SIZE);
          }
          try (ResultSet rows = select.executeQuery(query)) {
            int batch = 0;
            while (rows.next()) {
              checkCanceled();
              for (int column = 1; column <= 3; column++) {
                Object key = rows.getObject(column);
                nullableKeys |= key == null;
                output.setObject(column, key);
              }
              output.setBigDecimal(4, rows.getBigDecimal(4));
              output.addBatch();
              if (++batch == BATCH_SIZE) {
                output.executeBatch();
                batch = 0;
              }
            }
            if (batch > 0) {
              output.executeBatch();
            }
          }
        }
      }
      return nullableKeys;
    }

    private static void checkCanceled() {
      if (Thread.currentThread().isInterrupted()) {
        throw new CancellationException("OD matrix merging canceled");
      }
    }

    void complete() {
      completed = true;
    }

    boolean usesIndexedStage() {
      return indexedStage != null;
    }

    @Override
    public void close() throws SQLException {
      try {
        if (indexedStage != null) {
          try (Statement statement = indexedStage.owner().createStatement()) {
            statement.executeUpdate(indexedStage.dropSql());
          }
        }
      } finally {
        if (created && !completed) {
          try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DROP TABLE " + table);
          }
        }
      }
    }
  }
}
