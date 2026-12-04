/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.database;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.Locale;

/** Storage limits used when choosing SQL column definitions for file imports. */
public final class ImportSqlTypes {
  private final boolean mysqlFamily;
  private final boolean postgres;
  private final int maxScale;

  /**
   * Determines the available SQL types and storage limits from the target database metadata.
   *
   * @param connection the connection to the target database
   * @throws SQLException if the database metadata cannot be read
   */
  public ImportSqlTypes(Connection connection) throws SQLException {
    DatabaseMetaData metadata = connection.getMetaData();
    String product = metadata.getDatabaseProductName().toLowerCase(Locale.ROOT);
    boolean maria = product.contains("mariadb");
    mysqlFamily = maria || product.contains("mysql");
    postgres = product.contains("postgresql");
    int major = maria ? metadata.getDatabaseMajorVersion() : 0;
    maxScale = (major > 10 || major == 10 && metadata.getDatabaseMinorVersion() >= 2) ? 38 : 30;
  }

  /**
   * Identifies databases that use the MySQL family import rules.
   *
   * @return {@code true} for MySQL or MariaDB
   */
  public boolean isMySqlFamily() {
    return mysqlFamily;
  }

  /**
   * Checks whether temporal imports can use nanosecond precision in native SQL columns.
   *
   * @return {@code true} if the import uses native types for nanosecond values
   */
  public boolean supportsNanoseconds() {
    return !mysqlFamily && !postgres;
  }

  /**
   * Checks a decimal column against the import limits for the target database.
   *
   * @param precision the total number of decimal digits
   * @param scale the number of digits to the right of the decimal point
   * @return {@code true} if the column fits the decimal limits applied by the import
   */
  public boolean supportsDecimal(int precision, int scale) {
    return (!mysqlFamily || precision <= 65 && scale <= maxScale)
        && (!postgres || precision <= 1000);
  }

  /**
   * Estimates row storage for MySQL and MariaDB using utf8mb4 and a per-column allowance.
   *
   * @param totalVarcharLength the sum of the declared character lengths of all VARCHAR columns
   * @param columnCount the total number of columns in the imported table
   * @return {@code true} if the estimated row size requires LONGTEXT instead of VARCHAR
   */
  public boolean useLongText(long totalVarcharLength, int columnCount) {
    return mysqlFamily && totalVarcharLength * 4 + columnCount * 32L > 65535;
  }
}
