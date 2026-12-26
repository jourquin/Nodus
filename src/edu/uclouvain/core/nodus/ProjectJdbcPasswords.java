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

package edu.uclouvain.core.nodus;

import edu.uclouvain.core.nodus.database.JdbcPasswordStore;
import edu.uclouvain.core.nodus.utils.CommentedProperties;
import edu.uclouvain.core.nodus.utils.PropertiesFileSave;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Properties;

/** Resolves JDBC passwords for one project opening and migrates legacy project settings. */
final class ProjectJdbcPasswords {
  static final String STORE_PROPERTY = "jdbc.password.store";
  private static final String SYSTEM_STORE = "system";
  private static final String PASSWORD = NodusC.PROP_JDBC_PASSWORD;
  private static final List<String> CONNECTION_PROPERTIES = List.of(
      NodusC.PROP_JDBC_DRIVER, NodusC.PROP_JDBC_URL, NodusC.PROP_JDBC_USERNAME,
      NodusC.PROP_EMBEDDED_DB, PASSWORD, STORE_PROPERTY);

  enum PromptReason { MISSING, UNAVAILABLE, REJECTED }
  enum MigrationChoice { MIGRATE, KEEP, CANCEL }
  enum Warning { STORE_UNAVAILABLE, MIGRATION_INCOMPLETE }

  record Entry(String password, boolean remember) {
    @Override
    public String toString() {
      return "JDBC password entry";
    }
  }

  interface Dialogs {
    Entry password(PromptReason reason) throws SQLException;
    MigrationChoice migrate();
    void warn(Warning warning);
  }

  @FunctionalInterface
  interface Connector {
    void connect(String password) throws Exception;
  }

  private final Path project;
  private final CommentedProperties projectProperties;
  private final JdbcPasswordStore store;
  private final String key;

  ProjectJdbcPasswords(Path project, CommentedProperties projectProperties, JdbcPasswordStore store,
      String driver, String user) throws IOException {
    this.project = project;
    this.projectProperties = projectProperties;
    this.store = store;
    // Managed databases use the selected filename, including when it is a symbolic link. Their
    // port can change without changing the database. Explicit URLs retain their full settings.
    String endpoint = projectProperties.getProperty(NodusC.PROP_JDBC_URL);
    if (endpoint == null) {
      Path requested = project.toAbsolutePath();
      endpoint = requested.getParent().toRealPath().resolve(requested.getFileName()).toString();
    }
    key = key(project.toRealPath().toString(), driver, endpoint, user);
  }

  boolean connect(Connector connector, Dialogs dialogs) throws Exception {
    String legacy = projectProperties.getProperty(PASSWORD, "");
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

  private static boolean isAuthenticationFailure(SQLException e) {
    String state = e.getSQLState();
    return e instanceof java.sql.SQLInvalidAuthorizationSpecException
        || state != null && state.startsWith("28");
  }

  private void remember(String password, Dialogs dialogs) {
    try {
      store.save(key, password);
      if (!password.equals(store.find(key))) {
        throw new IOException("Could not verify the saved JDBC password.");
      }
    } catch (IOException e) {
      dialogs.warn(Warning.STORE_UNAVAILABLE);
      return;
    }
    // A project already using the store only needs the stored password replaced.
    if (SYSTEM_STORE.equals(projectProperties.getProperty(STORE_PROPERTY))
        && !projectProperties.containsKey(PASSWORD)) {
      return;
    }
    try {
      migrateFiles();
    } catch (IOException | IllegalArgumentException | SecurityException e) {
      dialogs.warn(Warning.MIGRATION_INCOMPLETE);
    }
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
    current.remove(PASSWORD);
    current.setProperty(STORE_PROPERTY, SYSTEM_STORE);
    new PropertiesFileSave().save(project, current);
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
    if (properties.remove(PASSWORD) != null) {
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
