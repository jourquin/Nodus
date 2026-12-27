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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords.Entry;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords.MigrationChoice;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords.PromptReason;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords.Warning;
import edu.uclouvain.core.nodus.utils.CommentedProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class ProjectJdbcPasswordsTest {
  @TempDir Path directory;
  private final Store store = new Store();
  private final Dialogs dialogs = new Dialogs();

  @Test
  void mariaDbUrlMigrationPreservesLiteralPasswordAndOptions() throws Exception {
    checkUrlMigration(
        "org.mariadb.jdbc.Driver", "jdbc:mariadb://localhost/network", "p%26+%25=word");
  }

  @Test
  void mariaDbUrlMigrationSupportsTheMysqlScheme() throws Exception {
    checkUrlMigration("org.mariadb.jdbc.Driver", "jdbc:mysql://localhost/network", "p%26+%25=word");
  }

  @Test
  void postgresUrlMigrationDecodesPasswordAndPreservesOptions() throws Exception {
    checkUrlMigration("org.postgresql.Driver", "jdbc:postgresql://localhost/network", "p& %=word");
  }

  private void checkUrlMigration(String driver, String base, String expected)
      throws Exception {
    Path file = directory.resolve("project.nodus");
    Path sidecar = directory.resolve("project.nodus.local");
    String url = base + "?sslmode=verify-full&password=p%26+%25=word&connectTimeout=10"
        + (base.startsWith("jdbc:mysql:") ? "&permitMysqlScheme=true" : "");
    Files.writeString(
        file, "# Keep this comment\njdbc.url=" + url + "\njdbc.password.store=system\n");
    Files.writeString(sidecar, "jdbc.url=" + url + "\njdbc.password=stale\noption=keep\n");
    ProjectJdbcPasswords credentials = workflow(file, driver);

    String driverPassword = driver.equals("org.postgresql.Driver")
        ? org.postgresql.Driver.parseURL(url, null).getProperty("password")
        : org.mariadb.jdbc.Configuration.parse(url).password();
    assertEquals(expected, driverPassword);
    String connectionUrl =
        ProjectJdbcConnection.prepare(driver, credentials.connectionUrl(""), "test-user", "").url();
    String cleanUrl = url.replace("&password=p%26+%25=word", "");
    assertEquals(cleanUrl, connectionUrl);
    assertTrue(credentials.connect(password -> assertEquals(expected, password), dialogs));

    CommentedProperties project = read(file);
    assertEquals(cleanUrl, project.getProperty("jdbc.url"));
    assertEquals("system", project.getProperty("jdbc.password.store"));
    assertEquals(cleanUrl, read(sidecar).getProperty("jdbc.url"));
    assertEquals("keep", read(sidecar).getProperty("option"));
    assertFalse(read(sidecar).containsKey("jdbc.password"));
    assertTrue(Files.readString(file).contains("# Keep this comment"));
    assertTrue(
        workflow(file, driver).connect(password -> assertEquals(expected, password), dialogs));
    assertEquals(1, dialogs.urlMigrationPrompts);
    assertTrue(dialogs.prompts.isEmpty());
    assertTrue(dialogs.warnings.isEmpty());
  }

  @Test
  void urlMigrationOffersSessionUseOrCancellationWhenStoreIsUnavailable() throws Exception {
    Path file = directory.resolve("project.nodus");
    String original = "jdbc.url=jdbc:postgresql://localhost/network?password=legacy-secret\n";
    Files.writeString(file, original);
    store.unavailable = true;
    dialogs.sessionOnStoreFailure = true;

    assertTrue(
        workflow(file).connect(password -> assertEquals("legacy-secret", password), dialogs));
    assertEquals(1, dialogs.storeFallbackPrompts);
    assertEquals(original, Files.readString(file));

    dialogs.sessionOnStoreFailure = false;
    assertFalse(
        workflow(file).connect(password -> assertEquals("legacy-secret", password), dialogs));
    assertEquals(2, dialogs.storeFallbackPrompts);
    assertEquals(original, Files.readString(file));

    dialogs.choice = MigrationChoice.KEEP;
    assertTrue(
        workflow(file).connect(password -> assertEquals("legacy-secret", password), dialogs));
    assertEquals(2, dialogs.storeFallbackPrompts);
    assertEquals(original, Files.readString(file));
  }

  @Test
  void conflictingUrlAndProjectPasswordsRequireUserInput() throws Exception {
    Path file = directory.resolve("project.nodus");
    Files.writeString(file, "jdbc.url=jdbc:postgresql://localhost/network"
        + "?PASSWORD=one&password=two\njdbc.password=three\n");
    assertFalse(workflow(file).connect(
        password -> fail("Conflicting passwords must not be tried"), dialogs));
    dialogs.entry = new Entry("entered", false);
    assertTrue(workflow(file).connect(password -> assertEquals("entered", password), dialogs));
    assertEquals(List.of(PromptReason.CONFLICTING, PromptReason.CONFLICTING), dialogs.prompts);
    assertEquals("jdbc:postgresql://localhost/network", read(file).getProperty("jdbc.url"));
    assertFalse(read(file).containsKey("jdbc.password"));
  }

  @Test
  void customDriverOwnsItsUrlEvenIfTheSchemeMatchesABundledDriver() throws Exception {
    Path file = directory.resolve("project.nodus");
    String url = "jdbc:postgresql://localhost/network?password=%custom";
    Files.writeString(file, "jdbc.url=" + url + "\n");
    ProjectJdbcPasswords credentials = workflow(file, "example.CustomDriver");

    assertEquals(url, credentials.connectionUrl(""));
    assertTrue(credentials.connect(password -> assertEquals("", password), dialogs));
    assertEquals(0, dialogs.urlMigrationPrompts);
  }

  @Test
  void invalidPostgresPasswordEncodingNeverReachesTheDriverOrTheErrorMessage() throws Exception {
    Path file = directory.resolve("project.nodus");
    String url = "jdbc:postgresql://localhost/network?password=bad%xy";
    Files.writeString(file, "jdbc.url=" + url + "\n");
    ProjectJdbcPasswords credentials = workflow(file);
    SQLException error = assertThrows(SQLException.class,
        () -> credentials.connect(password -> fail("Invalid password encoding"), dialogs));
    assertEquals("Invalid encoding for the password in jdbc.url.", error.getMessage());
  }

  @Test
  void failedStoreVerificationLeavesBothProjectFilesUntouched() throws Exception {
    Path file = directory.resolve("legacy.nodus");
    Path sidecar = directory.resolve("legacy.nodus.local");
    String legacy = "jdbc.password=existing\n";
    Files.writeString(file, legacy);
    Files.writeString(sidecar, legacy);
    store.returnMissing = true;

    assertTrue(workflow(file).connect(password -> assertEquals("existing", password), dialogs));
    assertEquals(List.of(Warning.STORE_UNAVAILABLE), dialogs.warnings);
    assertEquals(legacy, Files.readString(file));
    assertEquals(legacy, Files.readString(sidecar));
  }

  @Test
  void changedConnectionSettingsPreventMigrationFromOverwritingTheProject() throws Exception {
    Path file = directory.resolve("project.nodus");
    String original = "jdbc.url=jdbc:postgresql://server.example/network\njdbc.password=existing\n";
    String edited = original.replace("server.example", "other.example");
    Files.writeString(file, original);
    ProjectJdbcPasswords credentials = workflow(file);

    assertTrue(credentials.connect(password -> Files.writeString(file, edited), dialogs));
    assertEquals(List.of(Warning.MIGRATION_INCOMPLETE), dialogs.warnings);
    assertEquals(edited, Files.readString(file));
  }

  @Test
  void authenticationRetryCanRememberAPasswordForTheSameEndpoint() throws Exception {
    Path file = directory.resolve("project.nodus");
    Files.writeString(file, "jdbc.url=jdbc:postgresql://server.example/network\n");
    dialogs.entry = new Entry("entered", true);
    List<String> used = new ArrayList<>();
    assertTrue(workflow(file).connect(password -> {
      used.add(password);
      if (password.isEmpty()) {
        throw new SQLException("Authentication required", "28P01");
      }
    }, dialogs));
    assertEquals(List.of("", "entered"), used);
    assertEquals(List.of(PromptReason.MISSING), dialogs.prompts);
    assertTrue(Files.readString(file).contains("jdbc.password.store=system"));
    assertFalse(Files.readString(file).contains("entered"));
    assertTrue(workflow(file).connect(password -> assertEquals("entered", password), dialogs));

    Files.writeString(file, Files.readString(file).replace("server.example", "other.example"));
    dialogs.entry = null;
    assertFalse(workflow(file).connect(password -> fail("A changed endpoint requires a password"),
        dialogs));
    assertEquals(List.of(PromptReason.MISSING, PromptReason.MISSING), dialogs.prompts);
  }

  @Test
  @EnabledOnOs({OS.LINUX, OS.MAC})
  void managedDatabaseAliasUsesItsOwnCredential() throws Exception {
    Path file = directory.resolve("managed.nodus");
    Files.writeString(file, "jdbc.password=existing\n");
    assertTrue(workflow(file).connect(password -> assertEquals("existing", password), dialogs));

    Path alias = Files.createSymbolicLink(directory.resolve("alias.nodus"), file.getFileName());
    assertFalse(workflow(alias).connect(password -> fail("The alias selects a different database"),
        dialogs));
    assertEquals(List.of(PromptReason.MISSING), dialogs.prompts);
  }

  private ProjectJdbcPasswords workflow(Path file) throws Exception {
    return workflow(file, "org.postgresql.Driver");
  }

  private ProjectJdbcPasswords workflow(Path file, String driver) throws Exception {
    return new ProjectJdbcPasswords(file, read(file), store, driver, "test-user");
  }

  private static CommentedProperties read(Path file) throws IOException {
    CommentedProperties properties = new CommentedProperties();
    try (var input = Files.newInputStream(file)) {
      properties.load(input);
    }
    return properties;
  }

  private static final class Store implements JdbcPasswordStore {
    private final Map<String, String> values = new HashMap<>();
    private boolean returnMissing;
    private boolean unavailable;

    @Override
    public String find(String key) {
      return returnMissing ? null : values.get(key);
    }

    @Override
    public void save(String key, String password) throws IOException {
      if (unavailable) {
        throw new IOException("Store unavailable");
      }
      values.put(key, password);
    }
  }

  private static final class Dialogs implements ProjectJdbcPasswords.Dialogs {
    private final List<Warning> warnings = new ArrayList<>();
    private final List<PromptReason> prompts = new ArrayList<>();
    private Entry entry;
    private MigrationChoice choice = MigrationChoice.MIGRATE;
    private boolean sessionOnStoreFailure;
    private int urlMigrationPrompts;
    private int storeFallbackPrompts;

    @Override
    public Entry password(PromptReason reason) {
      prompts.add(reason);
      return entry;
    }

    @Override
    public MigrationChoice migrate() {
      return choice;
    }

    @Override
    public MigrationChoice migrateUrlPassword() {
      urlMigrationPrompts++;
      return choice;
    }

    @Override
    public boolean useUrlPasswordForSession() {
      storeFallbackPrompts++;
      return sessionOnStoreFailure;
    }

    @Override
    public void warn(Warning warning) {
      warnings.add(warning);
    }
  }
}
