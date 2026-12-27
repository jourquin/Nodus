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

package edu.uclouvain.core.nodus.database;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import javax.lang.model.SourceVersion;

/** Validates project connection settings before initializing the requested JDBC driver. */
public final class ProjectJdbcConnection {
  private static final String H2_DRIVER = "org.h2.Driver";
  private static final String HSQLDB_DRIVER = "org.hsqldb.jdbcDriver";
  private static final String HSQLDB_JDBC_DRIVER = "org.hsqldb.jdbc.JDBCDriver";
  private static final String MARIADB_DRIVER = "org.mariadb.jdbc.Driver";
  private static final String POSTGRESQL_DRIVER = "org.postgresql.Driver";

  private static final String H2_URL = "jdbc:h2:";
  private static final String HSQLDB_URL = "jdbc:hsqldb:";
  private static final String MARIADB_URL = "jdbc:mariadb:";
  private static final String MYSQL_URL = "jdbc:mysql:";
  private static final String POSTGRESQL_URL = "jdbc:postgresql:";

  private static final Set<String> H2_OPTIONS =
      Set.of(
          "ACCESS_MODE_DATA", "AUTO_RECONNECT", "AUTO_SERVER", "AUTO_SERVER_PORT", "CACHE_SIZE",
          "CASE_INSENSITIVE_IDENTIFIERS", "CIPHER", "DATABASE_TO_LOWER", "DATABASE_TO_UPPER",
          "DB_CLOSE_DELAY", "DB_CLOSE_ON_EXIT", "FILE_LOCK", "IFEXISTS", "LOCK_TIMEOUT", "MODE",
          "NON_KEYWORDS", "SCHEMA");
  private static final Set<String> HSQLDB_OPTIONS =
      Set.of(
          "READONLY", "SHUTDOWN", "IFEXISTS", "CREATE", "HSQLDB.DEFAULT_TABLE_TYPE", "HSQLDB.TX",
          "HSQLDB.WRITE_DELAY", "HSQLDB.WRITE_DELAY_MILLIS", "HSQLDB.CACHE_ROWS",
          "HSQLDB.CACHE_SIZE", "SQL.SYNTAX_MYS", "SQL.SYNTAX_PGS", "SQL.SYNTAX_ORA",
          "SQL.SYNTAX_MSS");
  private static final Set<String> MARIADB_OPTIONS =
      Set.of(
          "APPLICATIONNAME", "CONNECTTIMEOUT", "LOCALSOCKET", "PASSWORD", "PERMITMYSQLSCHEME",
          "SESSIONVARIABLES", "SOCKETTIMEOUT", "SSLMODE", "USESSL", "USECOMPRESSION", "USER",
          "USESERVERPREPSTMTS", "TCPKEEPALIVE", "SERVERSSLCERT", "TRUSTSTORE", "TRUSTSTOREPASSWORD",
          "KEYSTORE", "KEYSTOREPASSWORD");
  private static final Set<String> POSTGRESQL_OPTIONS =
      Set.of(
          "APPLICATIONNAME", "CONNECTTIMEOUT", "CURRENTSCHEMA", "DEFAULTROWFETCHSIZE",
          "LOADBALANCEHOSTS", "LOGINTIMEOUT", "PASSWORD", "PREFERQUERYMODE", "PREPARETHRESHOLD",
          "READONLY", "READONLYMODE", "SOCKETTIMEOUT", "SSL", "SSLCERT", "SSLKEY", "SSLMODE",
          "SSLROOTCERT", "TARGETSERVERTYPE", "TCPKEEPALIVE", "USER");

  private static final Pattern OPTION_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_.]*");
  private static final Pattern EMBEDDED_OPTION_VALUE = Pattern.compile("[A-Za-z0-9_,-]+");
  private static final Pattern STORAGE_ENGINE =
      Pattern.compile("(?i)default_storage_engine=[a-z][a-z0-9_]*");

  private final Class<? extends Driver> driverClass;
  private final String url;
  private final String user;
  private final String password;

  private ProjectJdbcConnection(
      Class<? extends Driver> driverClass, String url, String user, String password) {
    this.driverClass = driverClass;
    this.url = url;
    this.user = user;
    this.password = password;
  }

  /**
   * Selects the bundled driver for a recognized URL when the project omitted the driver name.
   *
   * @param url JDBC URL
   * @return the bundled driver name, or an empty string if the URL requires an explicit driver
   */
  public static String defaultDriver(String url) {
    if (url.startsWith(H2_URL)) {
      return H2_DRIVER;
    }
    if (url.startsWith(HSQLDB_URL)) {
      return HSQLDB_DRIVER;
    }
    if (url.startsWith(MARIADB_URL) || url.startsWith(MYSQL_URL)) {
      return MARIADB_DRIVER;
    }
    if (url.startsWith(POSTGRESQL_URL)) {
      return POSTGRESQL_DRIVER;
    }
    return "";
  }

  /**
   * Checks the URL and loads the driver type without executing its initializer.
   *
   * @param driverName configured JDBC driver class
   * @param url configured JDBC URL
   * @param user database user
   * @param password database password
   * @return validated connection settings for this project opening
   * @throws SQLException if the driver or URL is not supported
   */
  public static ProjectJdbcConnection prepare(
      String driverName, String url, String user, String password) throws SQLException {
    validateUrl(driverName, url);
    if (!SourceVersion.isName(driverName)) {
      throw new SQLException("Set jdbc.driver to the class name of an installed JDBC driver.");
    }

    try {
      Class<? extends Driver> type =
          Class.forName(driverName, false, ProjectJdbcConnection.class.getClassLoader())
              .asSubclass(Driver.class);
      Path jar = codeLocation(type);
      Path home = installationDirectory();
      Path directory = jar.getParent();
      boolean bundled =
          (driverName.equals(H2_DRIVER)
                  || driverName.equals(HSQLDB_DRIVER)
                  || driverName.equals(HSQLDB_JDBC_DRIVER))
              && home.resolve("lib").equals(directory);
      if (!Files.isRegularFile(jar)
          || !jar.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")
          || (!bundled && !home.resolve("jdbcDrivers").equals(directory))) {
        throw new SQLException("Install the JDBC driver JAR in the Nodus jdbcDrivers directory.");
      }
      return new ProjectJdbcConnection(type, url, user, password);
    } catch (ClassNotFoundException e) {
      throw new SQLException("JDBC driver " + driverName
          + " was not found. Copy its JAR into the Nodus jdbcDrivers directory and restart Nodus.");
    } catch (ClassCastException e) {
      throw new SQLException(driverName + " does not implement java.sql.Driver.");
    } catch (IOException | URISyntaxException | LinkageError e) {
      throw new SQLException("Could not verify the installed JDBC driver " + driverName + ".");
    }
  }

  private static Path installationDirectory() throws IOException, URISyntaxException {
    String configured = System.getProperty("NODUS_HOME");
    if (configured != null && !configured.isBlank()) {
      return Path.of(configured).toRealPath();
    }
    // Both the distributed JAR and the source build's classes directory are under the Nodus root.
    return codeLocation(ProjectJdbcConnection.class).getParent();
  }

  private static Path codeLocation(Class<?> type) throws IOException, URISyntaxException {
    CodeSource source = type.getProtectionDomain().getCodeSource();
    if (source == null || !"file".equals(source.getLocation().getProtocol())) {
      throw new IOException("The class is not loaded from a local installation.");
    }
    return Path.of(source.getLocation().toURI()).toRealPath();
  }

  private static void validateUrl(String driverName, String url) throws SQLException {
    if (!url.startsWith("jdbc:") || url.chars().anyMatch(Character::isISOControl)) {
      throw new SQLException("Set jdbc.url to a valid JDBC URL.");
    }
    switch (driverName) {
      case H2_DRIVER -> validateEmbeddedUrl(url, H2_URL, H2_OPTIONS);
      case HSQLDB_DRIVER, HSQLDB_JDBC_DRIVER ->
          validateEmbeddedUrl(url, HSQLDB_URL, HSQLDB_OPTIONS);
      case MARIADB_DRIVER ->
          validateNetworkUrl(
              url, url.startsWith(MYSQL_URL) ? MYSQL_URL : MARIADB_URL, MARIADB_OPTIONS);
      case POSTGRESQL_DRIVER -> validateNetworkUrl(url, POSTGRESQL_URL, POSTGRESQL_OPTIONS);
      default -> {
        // A custom driver owns its URL syntax. connect() checks acceptsURL before opening it.
      }
    }
  }

  private static void validateEmbeddedUrl(String url, String prefix, Set<String> allowed)
      throws SQLException {
    requirePrefix(url, prefix);
    int optionsStart = url.indexOf(';');
    if (optionsStart < 0) {
      return;
    }
    // H2 recognizes escaped semicolon separators. Project options use the unescaped form.
    if (url.charAt(optionsStart - 1) == '\\') {
      throw new SQLException("Escaped JDBC URL option separators are not supported.");
    }
    Set<String> seen = new HashSet<>();
    for (String option : url.substring(optionsStart + 1).split(";")) {
      String[] entry = option.split("=", 2);
      String key = validateOption(entry[0], allowed, seen);
      if (entry.length != 2 || !EMBEDDED_OPTION_VALUE.matcher(entry[1]).matches()) {
        throw new SQLException("Unsupported value for JDBC URL option " + key + ".");
      }
    }
  }

  private static void validateNetworkUrl(String url, String prefix, Set<String> allowed)
      throws SQLException {
    requirePrefix(url, prefix);
    int optionsStart = url.indexOf('?');
    if (optionsStart < 0 || optionsStart == url.length() - 1) {
      return;
    }
    Set<String> seen = new HashSet<>();
    for (String option : url.substring(optionsStart + 1).split("&")) {
      String[] entry = option.split("=", 2);
      String key = validateOption(entry[0], allowed, seen);
      final String value;
      try {
        value = entry.length == 2 ? URLDecoder.decode(entry[1], StandardCharsets.UTF_8) : "";
      } catch (IllegalArgumentException e) {
        throw new SQLException("Invalid encoding for JDBC URL option " + key + ".");
      }
      if (value.chars().anyMatch(Character::isISOControl)
          || (key.equals("SESSIONVARIABLES") && !STORAGE_ENGINE.matcher(value).matches())) {
        throw new SQLException("Unsupported value for JDBC URL option " + key + ".");
      }
    }
  }

  private static void requirePrefix(String url, String prefix) throws SQLException {
    if (!url.startsWith(prefix) || url.length() == prefix.length()) {
      throw new SQLException("The selected JDBC driver requires a " + prefix + " URL.");
    }
  }

  private static String validateOption(
      String option, Set<String> allowed, Set<String> seen) throws SQLException {
    if (!OPTION_NAME.matcher(option).matches()) {
      throw new SQLException("Invalid JDBC URL option name.");
    }
    String key = option.toUpperCase(Locale.ROOT);
    if (!allowed.contains(key)) {
      throw new SQLException("Unsupported JDBC URL option " + key + ".");
    }
    if (!seen.add(key)) {
      throw new SQLException("Duplicate JDBC URL option " + key + ".");
    }
    return key;
  }

  /**
   * Gets the validated JDBC URL.
   *
   * @return the URL approved for this project opening
   */
  public String url() {
    return url;
  }

  /**
   * Supplies a resolved password to the validated connection settings.
   *
   * @param password database password for this project opening
   * @return the same validated connection with the resolved password
   */
  public ProjectJdbcConnection withPassword(String password) {
    return new ProjectJdbcConnection(driverClass, url, user, password);
  }

  /**
   * Opens a transaction-enabled connection using the selected driver.
   *
   * @return a connection owned by the caller
   * @throws SQLException if the driver cannot initialize or connect
   */
  public Connection connect() throws SQLException {
    Connection connection = connectWithDriverDefaults();
    try {
      connection.setAutoCommit(false);
      return connection;
    } catch (SQLException | RuntimeException e) {
      try {
        connection.close();
      } catch (SQLException | RuntimeException closeError) {
        e.addSuppressed(closeError);
      }
      throw e;
    }
  }

  /**
   * Opens a secondary connection without changing the driver's transaction defaults.
   *
   * @return a connection owned by the caller
   * @throws SQLException if the driver cannot initialize or connect
   */
  public Connection connectWithDriverDefaults() throws SQLException {
    final Driver driver;
    try {
      driver = driverClass.getConstructor().newInstance();
    } catch (ReflectiveOperationException | LinkageError e) {
      throw new SQLException("Could not initialize JDBC driver " + driverClass.getName() + ".");
    }
    if (!driver.acceptsURL(url)) {
      throw new SQLException("The selected JDBC driver does not accept jdbc.url.");
    }
    Connection connection = driver.connect(url, credentials(user, password));
    if (connection == null) {
      throw new SQLException("The selected JDBC driver did not open a connection.");
    }
    return connection;
  }

  static Properties credentials(String user, String password) {
    Properties credentials = new Properties();
    credentials.setProperty("user", user);
    credentials.setProperty("password", password);
    return credentials;
  }
}
