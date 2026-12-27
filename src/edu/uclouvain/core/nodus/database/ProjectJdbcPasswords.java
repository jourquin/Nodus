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

import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.utils.CommentedProperties;
import edu.uclouvain.core.nodus.utils.PropertiesFileSave;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Properties;

/** Resolves JDBC passwords for one project opening and migrates legacy project settings. */
public class ProjectJdbcPasswords {
  static final String STORE_PROPERTY = "jdbc.password.store";
  private static final String SYSTEM_STORE = "system";
  private static final String PASSWORD = NodusC.PROP_JDBC_PASSWORD;
  private static final List<String> CONNECTION_PROPERTIES = List.of(
      NodusC.PROP_JDBC_DRIVER, NodusC.PROP_JDBC_URL, NodusC.PROP_JDBC_USERNAME,
      NodusC.PROP_EMBEDDED_DB, PASSWORD, STORE_PROPERTY);

  /** Reason the project needs the user to enter a database password. */
  public enum PromptReason {
    /** No database password is available. */
    MISSING,

    /** The system credential store cannot be read. */
    UNAVAILABLE,

    /** The database rejected the saved password. */
    REJECTED,

    /** The project contains different passwords for the same database. */
    CONFLICTING,

    /** The database rejected the password from the URL. */
    URL_PASSWORD_REJECTED
  }

  /** User's choice when a project file contains a legacy password. */
  public enum MigrationChoice {
    /** Move the password to the system credential store. */
    MIGRATE,

    /** Use the password for this session and leave the project file as it is. */
    KEEP,

    /** Stop opening the project. */
    CANCEL
  }

  /** Problem encountered while saving a password or migrating the project files. */
  public enum Warning {
    /** The system credential store could not save or verify the password. */
    STORE_UNAVAILABLE,

    /** The project files could not be fully updated after the password was saved. */
    MIGRATION_INCOMPLETE
  }

  /**
   * Password and save preference entered by the user.
   *
   * @param password entered database password
   * @param remember whether to save the password in the system credential store
   */
  public record Entry(String password, boolean remember) {
    @Override
    public String toString() {
      return "JDBC password entry";
    }
  }

  /** User interaction for password entry, legacy migration and warnings. */
  public interface Dialogs {
    /**
     * Prompts for the database password.
     *
     * @param reason why the prompt is needed
     * @return the password entry, or null if the user cancels
     * @throws SQLException if the prompt cannot be shown
     */
    Entry password(PromptReason reason) throws SQLException;

    /**
     * Asks how to handle the legacy password in the project file.
     *
     * @return the user's migration choice
     */
    MigrationChoice migrate();

    /**
     * Asks how to handle a password in the project's JDBC URL.
     *
     * @return the user's migration choice
     */
    default MigrationChoice migrateUrlPassword() {
      return migrate();
    }

    /**
     * Asks whether to continue after the URL password could not be saved to the credential store.
     *
     * @return whether to continue for this session
     */
    default boolean useUrlPasswordForSession() {
      warn(Warning.STORE_UNAVAILABLE);
      return true;
    }

    /**
     * Reports a problem saving or migrating a password.
     *
     * @param warning the problem to report
     */
    void warn(Warning warning);
  }

  /** Opens the project's JDBC connection with the supplied password. */
  @FunctionalInterface
  public interface Connector {
    /**
     * Attempts to open the database connection.
     *
     * @param password database password to use for this attempt
     * @throws Exception if the connection attempt fails
     */
    void connect(String password) throws Exception;
  }

  private final Path project;
  private final CommentedProperties projectProperties;
  private final JdbcPasswordStore store;
  private final String driver;
  private final UrlCredentials urlCredentials;
  private final String key;

  /**
   * Prepares password resolution for one project opening.
   *
   * @param project project file
   * @param projectProperties loaded project settings
   * @param store system credential store accessor
   * @param driver JDBC driver class name
   * @param user database account name
   * @throws IOException if the project path cannot be resolved
   */
  public ProjectJdbcPasswords(
      Path project, CommentedProperties projectProperties, JdbcPasswordStore store,
      String driver, String user) throws IOException {
    this.project = project;
    this.projectProperties = projectProperties;
    this.store = store;
    this.driver = driver;
    // Managed databases use the selected filename, including when it is a symbolic link. Their
    // port can change without changing the database. Explicit URLs retain their full settings.
    String configuredUrl = projectProperties.getProperty(NodusC.PROP_JDBC_URL);
    urlCredentials = splitUrlCredentials(driver, configuredUrl);
    String endpoint = urlCredentials.url();
    if (endpoint == null) {
      Path requested = project.toAbsolutePath();
      endpoint = requested.getParent().toRealPath().resolve(requested.getFileName()).toString();
    }
    key = key(project.toRealPath().toString(), driver, endpoint, user);
  }

  /**
   * Returns the URL to validate and use for this opening. For MariaDB and PostgreSQL it has no
   * database password parameter.
   *
   * @param defaultUrl URL to use when the project does not specify one
   * @return the connection URL
   */
  public String connectionUrl(String defaultUrl) {
    return Objects.requireNonNullElse(urlCredentials.url(), defaultUrl);
  }

  /**
   * Resolves the password, opens the JDBC connection and handles any legacy password migration.
   *
   * @param connector callback that opens the database connection
   * @param dialogs callbacks for password entry, migration and warnings
   * @return whether the connection succeeded and the user chose to continue opening the project
   * @throws Exception if a connection attempt or password prompt fails
   */
  public boolean connect(Connector connector, Dialogs dialogs) throws Exception {
    String legacy = projectProperties.getProperty(PASSWORD, "");
    if (!urlCredentials.passwords().isEmpty()) {
      return connectWithUrlPassword(legacy, connector, dialogs);
    }
    if (!legacy.isEmpty()) {
      connector.connect(legacy);
      return switch (dialogs.migrate()) {
        case CANCEL -> false;
        case KEEP -> true;
        case MIGRATE -> {
          remember(legacy, dialogs);
          yield true;
        }
      };
    }

    String password = "";
    boolean storeUnavailable = false;
    if (SYSTEM_STORE.equals(projectProperties.getProperty(STORE_PROPERTY))) {
      try {
        password = store.find(key);
      } catch (IOException e) {
        password = null;
        storeUnavailable = true;
      }
    }
    Entry entry = null;
    if (password == null) {
      entry = dialogs.password(storeUnavailable ? PromptReason.UNAVAILABLE : PromptReason.MISSING);
      if (entry == null) {
        return false;
      }
      password = entry.password();
    }
    try {
      connector.connect(password);
    } catch (SQLException e) {
      if (entry != null || !isAuthenticationFailure(e)) {
        throw e;
      }
      entry = dialogs.password(password.isEmpty() ? PromptReason.MISSING : PromptReason.REJECTED);
      if (entry == null) {
        return false;
      }
      connector.connect(entry.password());
    }
    if (entry != null && entry.remember() && !storeUnavailable && !entry.password().isEmpty()) {
      remember(entry.password(), dialogs);
    }
    return true;
  }

  private boolean connectWithUrlPassword(String legacy, Connector connector, Dialogs dialogs)
      throws Exception {
    MigrationChoice choice = dialogs.migrateUrlPassword();
    if (choice == MigrationChoice.CANCEL) {
      return false;
    }

    List<String> passwords = new ArrayList<>();
    for (String value : urlCredentials.passwords()) {
      passwords.add(decodeUrlPassword(value));
    }
    if (!legacy.isEmpty()) {
      passwords.add(legacy);
    }

    String password = passwords.get(0);
    PromptReason reason = null;
    if (passwords.stream().distinct().count() > 1) {
      reason = PromptReason.CONFLICTING;
    } else {
      try {
        connector.connect(password);
      } catch (SQLException e) {
        if (!isAuthenticationFailure(e)) {
          throw e;
        }
        reason = PromptReason.URL_PASSWORD_REJECTED;
      }
    }
    if (reason != null) {
      Entry entered = dialogs.password(reason);
      if (entered == null) {
        return false;
      }
      password = entered.password();
      connector.connect(password);
    }
    return choice != MigrationChoice.MIGRATE || remember(password, dialogs);
  }

  private String decodeUrlPassword(String value) throws SQLException {
    if (driver.equals(ProjectJdbcConnection.POSTGRESQL_DRIVER)) {
      try {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
      } catch (IllegalArgumentException e) {
        throw new SQLException("Invalid encoding for the password in jdbc.url.");
      }
    }
    // MariaDB Connector/J uses the query value literally, including '+' and percent escapes.
    return value;
  }

  private record UrlCredentials(String url, List<String> passwords) {
    @Override
    public String toString() {
      return "JDBC URL credentials";
    }
  }

  private static UrlCredentials splitUrlCredentials(String driver, String url) {
    if (url == null || !driver.equals(ProjectJdbcConnection.defaultDriver(url))
        || !(driver.equals(ProjectJdbcConnection.MARIADB_DRIVER)
            || driver.equals(ProjectJdbcConnection.POSTGRESQL_DRIVER))) {
      return new UrlCredentials(url, List.of());
    }
    int start = url.indexOf('?');
    if (start < 0) {
      return new UrlCredentials(url, List.of());
    }
    List<String> passwords = new ArrayList<>();
    List<String> options = new ArrayList<>();
    for (String option : url.substring(start + 1).split("&", -1)) {
      int equals = option.indexOf('=');
      String name = equals < 0 ? option : option.substring(0, equals);
      if (name.equalsIgnoreCase("password")) {
        passwords.add(equals < 0 ? "" : option.substring(equals + 1));
      } else {
        options.add(option);
      }
    }
    if (passwords.isEmpty()) {
      return new UrlCredentials(url, List.of());
    }
    String query = String.join("&", options);
    return new UrlCredentials(
        url.substring(0, start) + (query.isEmpty() ? "" : "?" + query), passwords);
  }

  private static boolean isAuthenticationFailure(SQLException e) {
    String state = e.getSQLState();
    return e instanceof java.sql.SQLInvalidAuthorizationSpecException
        || state != null && state.startsWith("28");
  }

  private boolean remember(String password, Dialogs dialogs) {
    boolean migrateUrl = !urlCredentials.passwords().isEmpty();
    try {
      store.save(key, password);
      if (!password.equals(store.find(key))) {
        throw new IOException("Could not verify the saved JDBC password.");
      }
    } catch (IOException e) {
      if (migrateUrl) {
        return dialogs.useUrlPasswordForSession();
      }
      dialogs.warn(Warning.STORE_UNAVAILABLE);
      return true;
    }
    // A project already using the store only needs the stored password replaced.
    if (SYSTEM_STORE.equals(projectProperties.getProperty(STORE_PROPERTY))
        && !projectProperties.containsKey(PASSWORD)
        && !migrateUrl) {
      return true;
    }
    try {
      migrateFiles();
    } catch (IOException | IllegalArgumentException | SecurityException e) {
      dialogs.warn(Warning.MIGRATION_INCOMPLETE);
    }
    return true;
  }

  private void migrateFiles() throws IOException {
    CommentedProperties current = new CommentedProperties();
    try (InputStream input = Files.newInputStream(project)) {
      current.load(input);
    }
    for (String property : CONNECTION_PROPERTIES) {
      if (!Objects.equals(current.getProperty(property), projectProperties.getProperty(property))) {
        throw new IOException("The JDBC settings changed while the project was opening.");
      }
    }
    removeSidecarPassword();
    if (!urlCredentials.passwords().isEmpty()) {
      current.setProperty(NodusC.PROP_JDBC_URL, urlCredentials.url());
    }
    current.remove(PASSWORD);
    current.setProperty(STORE_PROPERTY, SYSTEM_STORE);
    new PropertiesFileSave().save(project, current);
    if (!urlCredentials.passwords().isEmpty()) {
      projectProperties.setProperty(NodusC.PROP_JDBC_URL, urlCredentials.url());
    }
    projectProperties.remove(PASSWORD);
    projectProperties.setProperty(STORE_PROPERTY, SYSTEM_STORE);
  }

  private void removeSidecarPassword() throws IOException {
    Path sidecar = Path.of(project + NodusC.TYPE_LOCAL);
    if (Files.notExists(sidecar, LinkOption.NOFOLLOW_LINKS)) {
      return;
    }
    Properties properties = new Properties();
    try (InputStream input = Files.newInputStream(sidecar, LinkOption.NOFOLLOW_LINKS)) {
      properties.load(input);
    }
    boolean changed = properties.remove(PASSWORD) != null;
    UrlCredentials sidecarUrl =
        splitUrlCredentials(driver, properties.getProperty(NodusC.PROP_JDBC_URL));
    if (!sidecarUrl.passwords().isEmpty()) {
      properties.setProperty(NodusC.PROP_JDBC_URL, sidecarUrl.url());
      changed = true;
    }
    if (changed) {
      new PropertiesFileSave().save(sidecar, properties);
    }
  }

  private static String key(String... values) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      for (String value : values) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
      }
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required by Java", e);
    }
  }
}
