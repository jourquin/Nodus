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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import edu.uclouvain.core.nodus.database.JdbcPasswordStore;
import edu.uclouvain.core.nodus.utils.CommentedProperties;
import edu.uclouvain.core.nodus.utils.ProjectJdbcPasswords;
import edu.uclouvain.core.nodus.utils.ProjectJdbcPasswords.Entry;
import edu.uclouvain.core.nodus.utils.ProjectJdbcPasswords.MigrationChoice;
import edu.uclouvain.core.nodus.utils.ProjectJdbcPasswords.PromptReason;
import edu.uclouvain.core.nodus.utils.ProjectJdbcPasswords.Warning;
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
    CommentedProperties properties = new CommentedProperties();
    try (var input = Files.newInputStream(file)) {
      properties.load(input);
    }
    return new ProjectJdbcPasswords(file, properties, store, "org.postgresql.Driver", "test-user");
  }

  private static final class Store implements JdbcPasswordStore {
    private final Map<String, String> values = new HashMap<>();
    private boolean returnMissing;

    @Override
    public String find(String key) {
      return returnMissing ? null : values.get(key);
    }

    @Override
    public void save(String key, String password) {
      values.put(key, password);
    }
  }

  private static final class Dialogs implements ProjectJdbcPasswords.Dialogs {
    private final List<Warning> warnings = new ArrayList<>();
    private final List<PromptReason> prompts = new ArrayList<>();
    private Entry entry;

    @Override
    public Entry password(PromptReason reason) {
      prompts.add(reason);
      return entry;
    }

    @Override
    public MigrationChoice migrate() {
      return MigrationChoice.MIGRATE;
    }

    @Override
    public void warn(Warning warning) {
      warnings.add(warning);
    }
  }
}
