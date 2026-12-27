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

package edu.uclouvain.core.nodus.extensions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectCodeTest {
  @TempDir Path home;

  @Test
  void manifestDependencyIsFingerprintedAndLoadedFromTheVerifiedCopy() throws Exception {
    Path project = Files.createFile(home.resolve("network.nodus"));
    Path helper = Files.createDirectory(home.resolve("lib")).resolve("helper.jar");
    writeJar(home.resolve("plugin.jar"), "lib/helper.jar", 1);
    writeJar(helper, null, 2);

    ProjectCode approved = ProjectCode.inspect(project, List.of());
    Path staged;
    try (ProjectCode.StagedPlugins plugins = approved.stagePlugins()) {
      staged = plugins.directory().toPath();
      assertEquals(-1, Files.mismatch(helper, staged.resolve("lib/helper.jar")));
      writeJar(helper, null, 3);
      assertNotEquals(-1, Files.mismatch(helper, staged.resolve("lib/helper.jar")));
    }
    assertFalse(Files.exists(staged));
    assertThrows(IOException.class, approved::stagePlugins);

    ProjectCode changed = ProjectCode.inspect(project, List.of());
    assertNotEquals(approved.fingerprints(), changed.fingerprints());
    assertEquals(List.of(Path.of("lib", "helper.jar").toString()),
        changed.changesFrom(approved.fingerprints()));
  }

  @Test
  void addingOrRemovingCodeChangesApprovalWithoutIncludingNetworkData() throws Exception {
    Path project = Files.createFile(home.resolve("network.nodus"));
    Path data = Files.writeString(home.resolve("layer.dbf"), "first");
    final Path hook = Files.writeString(home.resolve("network.groovy"), "// initial hook");
    ProjectCode approved = ProjectCode.inspect(project, List.of());
    Files.writeString(data, "edited");
    assertEquals(approved.fingerprints(), ProjectCode.inspect(project, List.of()).fingerprints());

    Path helper = Files.writeString(home.resolve("helper.groovy"), "// helper");
    assertEquals(List.of("helper.groovy"),
        ProjectCode.inspect(project, List.of()).changesFrom(approved.fingerprints()));
    assertThrows(IOException.class, approved::hookRunner);
    Files.delete(helper);
    Files.delete(hook);
    ProjectCode removed = ProjectCode.inspect(project, List.of());
    assertFalse(removed.hasCode());
    assertEquals(List.of("network.groovy"), removed.changesFrom(approved.fingerprints()));
  }

  @Test
  void pluginDependenciesOutsideTheProjectCannotBeApproved() throws Exception {
    Path location = Files.createDirectory(home.resolve("project"));
    Path project = Files.createFile(location.resolve("network.nodus"));
    writeJar(home.resolve("helper.jar"), null, 2);
    writeJar(location.resolve("plugin.jar"), "../helper.jar", 1);

    IOException problem =
        assertThrows(IOException.class, () -> ProjectCode.inspect(project, List.of()));
    assertTrue(problem.getMessage().contains("project folder"));
  }

  private static void writeJar(Path file, String classPath, int value) throws IOException {
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    if (classPath != null) {
      manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, classPath);
    }
    try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(file), manifest)) {
      jar.putNextEntry(new JarEntry("fixture"));
      jar.write(value);
      jar.closeEntry();
    }
  }
}
