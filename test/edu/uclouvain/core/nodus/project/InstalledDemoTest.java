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

package edu.uclouvain.core.nodus.project;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.uclouvain.core.nodus.extensions.ProjectCode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InstalledDemoTest {
  private static final Map<String, String> SHIPPED = Map.of(
      "demo.nodus", "openmap.layers=demo\n",
      "demo.openmap", "WMS.wmsserver=https://cartoweb.wms.ngi.be/service\n",
      "demo.groovy", "return;\n",
      "network.dbf", "network fixture");

  @TempDir Path temporary;

  @Test
  void matchesOnlyTheInstalledDemoAndIgnoresGeneratedFiles() throws Exception {
    Path install = temporary.toRealPath();
    Path project = stageDemo(install);
    Files.writeString(project.resolveSibling("demo.nodus.local"), "map.scale=1000");
    Files.writeString(project.resolveSibling("nodus.log"), "Opened");
    InstalledDemo demo = verify(install, project);
    assertNotNull(demo);
    try (var source = demo.openProject();
        var map = demo.openMap(project.resolveSibling("demo.openmap"))) {
      assertEquals(SHIPPED.get("demo.nodus"),
          new String(source.readAllBytes(), StandardCharsets.UTF_8));
      assertEquals(SHIPPED.get("demo.openmap"),
          new String(map.readAllBytes(), StandardCharsets.UTF_8));
    }
    assertTrue(ProjectCode.inspect(project, List.of()).matchesInstalledDemo(demo));
    assertNull(verify(install, stageDemo(Files.createDirectory(install.resolve("other")))));
  }

  @Test
  void changesToAnyShippedFileRevokeTheInstallerMatch() throws Exception {
    Path install = temporary.toRealPath();
    Path project = stageDemo(install);
    InstalledDemo original = verify(install, project);
    assertNotNull(original);
    for (var entry : SHIPPED.entrySet()) {
      Path file = project.resolveSibling(entry.getKey());
      Files.writeString(file, entry.getValue().replaceFirst(".", "_"));
      assertNull(verify(install, project), entry.getKey());
      if (entry.getKey().equals("demo.openmap")) {
        assertNull(original.openMap(file));
      }
      Files.writeString(file, entry.getValue());
    }
    Files.delete(project.resolveSibling("network.dbf"));
    assertNull(verify(install, project));
  }

  @Test
  void rejectsNewCodeAndFingerprintsFromAChangedOpening() throws Exception {
    Path install = temporary.toRealPath();
    Path project = stageDemo(install);
    InstalledDemo demo = verify(install, project);
    assertNotNull(demo);
    Path extra = Files.writeString(project.resolveSibling("extra.groovy"), "return;\n");
    assertFalse(ProjectCode.inspect(project, List.of()).matchesInstalledDemo(demo));
    Files.delete(extra);
    Files.writeString(project.resolveSibling("demo.groovy"), "// modified");
    assertFalse(ProjectCode.inspect(project, List.of()).matchesInstalledDemo(demo));
  }

  private static Path stageDemo(Path directory) throws IOException {
    Path demo = Files.createDirectory(directory.resolve("demo"));
    for (var entry : SHIPPED.entrySet()) {
      Files.writeString(demo.resolve(entry.getKey()), entry.getValue());
    }
    InstalledDemo.main(new String[] {demo.toString(), directory.toString()});
    return demo.resolve("demo.nodus");
  }

  private static InstalledDemo verify(Path installation, Path project) throws IOException {
    try (var manifest = Files.newInputStream(
        installation.resolve("META-INF/nodus-installed-demo.properties"))) {
      return InstalledDemo.verify(installation, project, manifest);
    }
  }
}
