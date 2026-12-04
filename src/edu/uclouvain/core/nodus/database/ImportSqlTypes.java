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

  public ImportSqlTypes(Connection connection) throws SQLException {
    DatabaseMetaData metadata = connection.getMetaData();
    String product = metadata.getDatabaseProductName().toLowerCase(Locale.ROOT);
    boolean maria = product.contains("mariadb");
    mysqlFamily = maria || product.contains("mysql");
    postgres = product.contains("postgresql");
    int major = maria ? metadata.getDatabaseMajorVersion() : 0;
    maxScale = (major > 10 || major == 10 && metadata.getDatabaseMinorVersion() >= 2) ? 38 : 30;
  }

  public boolean isMySqlFamily() {
    return mysqlFamily;
  }

  public boolean supportsNanoseconds() {
    return !mysqlFamily && !postgres;
  }

  public boolean supportsDecimal(int precision, int scale) {
    return (!mysqlFamily || precision <= 65 && scale <= maxScale)
        && (!postgres || precision <= 1000);
  }

  /** Reserves space for utf8mb4 and fixed-width columns within the MySQL family row limit. */
  public boolean useLongText(long totalVarcharLength, int columnCount) {
    return mysqlFamily && totalVarcharLength * 4 + columnCount * 32L > 65535;
  }
}
