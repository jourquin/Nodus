/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * Center for Operations Research and Econometrics (CORE)
 *
 * This file is part of Nodus and is distributed under the GNU General Public License,
 * version 3 or later. See LICENSE for details.
 */

package edu.uclouvain.core.nodus.utils;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Registers the per-user Explorer handler and forwards selected files to the Nodus launcher. */
public final class WindowsProjectFileAssociation {

  private static final String CLASSES = "HKEY_CURRENT_USER\\Software\\Classes";
  private static final String CAPABILITIES = "Software\\Nodus9\\Capabilities";
  private static final String PROJECT_TYPE = "UCLouvain.Nodus.Project";
  private static final String CLASS_NAME = WindowsProjectFileAssociation.class.getName();

  private WindowsProjectFileAssociation() {}

  /**
   * Registers the handler when invoked by IzPack without arguments, or opens the selected project
   * when invoked by Explorer.
   *
   * @param args the selected project path, if any
   * @throws URISyntaxException if the installed JAR has an invalid location
   * @throws IOException if the registry could not be updated or the launcher could not be started
   * @throws InterruptedException if registry import is interrupted
   */
  public static void main(String[] args)
      throws URISyntaxException, IOException, InterruptedException {
    Path jar =
        Path.of(WindowsProjectFileAssociation.class.getProtectionDomain().getCodeSource()
            .getLocation().toURI());
    Path javaw = Path.of(System.getProperty("java.home"), "bin", "javaw.exe");
    Path system = Path.of(System.getenv("SystemRoot"), "System32");

    if (args.length == 0) {
      register(jar, javaw, system.resolve("reg.exe"));
    } else if (args.length == 1) {
      launch(jar.getParent(), javaw, system.resolve("cmd.exe"), args[0]);
    }
  }

  private static void register(Path jar, Path javaw, Path reg)
      throws IOException, InterruptedException {
    String command = "\"" + javaw + "\" -cp \"" + jar + "\" " + CLASS_NAME + " \"%1\"";
    String icon = jar.resolveSibling("nodus.ico") + ",0";
    String definition = String.join("\r\n",
        "\uFEFFWindows Registry Editor Version 5.00",
        "",
        "[" + CLASSES + "\\" + PROJECT_TYPE + "]",
        "@=\"Nodus Project\"",
        "",
        "[" + CLASSES + "\\" + PROJECT_TYPE + "\\DefaultIcon]",
        registryValue(icon),
        "",
        "[" + CLASSES + "\\" + PROJECT_TYPE + "\\shell\\open\\command]",
        registryValue(command),
        "",
        "[" + CLASSES + "\\.nodus\\OpenWithProgids]",
        "\"" + PROJECT_TYPE + "\"=hex(0):",
        "",
        "[HKEY_CURRENT_USER\\" + CAPABILITIES + "]",
        "\"ApplicationName\"=\"Nodus 9\"",
        "\"ApplicationDescription\"=\"Open Nodus project files\"",
        "",
        "[HKEY_CURRENT_USER\\" + CAPABILITIES + "\\FileAssociations]",
        "\".nodus\"=\"" + PROJECT_TYPE + "\"",
        "",
        "[HKEY_CURRENT_USER\\Software\\RegisteredApplications]",
        "\"Nodus 9\"=\"" + CAPABILITIES.replace("\\", "\\\\") + "\"",
        "");

    Path registryFile = Files.createTempFile("nodus-file-association-", ".reg");
    try {
      Files.writeString(registryFile, definition, StandardCharsets.UTF_16LE);
      Process importRegistry = new ProcessBuilder(reg.toString(), "import", registryFile.toString())
          .inheritIO().start();
      if (importRegistry.waitFor() != 0) {
        throw new IOException("Unable to register .nodus files with Windows.");
      }
    } finally {
      Files.deleteIfExists(registryFile);
    }
  }

  private static String registryValue(String value) {
    return "@=\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  private static void launch(Path installDirectory, Path javaw, Path cmd, String project)
      throws IOException {
    ProcessBuilder launcher =
        new ProcessBuilder(cmd.toString(), "/d", "/v:off", "/c", ".\\nodus9.bat");
    launcher.directory(installDirectory.toFile());
    // Keep the Explorer path out of cmd's command line and pass it to the batch file as data.
    launcher.environment().put("NODUS9_PROJECT_FILE", project);
    launcher.environment().put("NODUS9_JAVAW", javaw.toString());
    launcher.redirectOutput(ProcessBuilder.Redirect.DISCARD);
    launcher.redirectError(ProcessBuilder.Redirect.DISCARD);
    launcher.start();
  }
}
