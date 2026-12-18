/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Runs the installed GRASS command-line tools in a private export session. */
final class GrassCommand {
  private final List<String> launcher;
  private final Path workingDirectory;
  private final Path config;

  GrassCommand(Path executable, Path workingDirectory) throws IOException {
    launcher = new ArrayList<>();
    // The macOS application has a bundled Python and a separate CLI entry point.
    Path python = executable.resolveSibling("python3");
    if (executable.toString().contains(".app/Contents/Resources/bin/")
        && Files.isExecutable(python)) {
      launcher.add(python.toString());
    }
    launcher.add(executable.toAbsolutePath().toString());
    this.workingDirectory = workingDirectory;
    config = Files.createDirectories(workingDirectory.resolve("grass-config"));
  }

  static Path findExecutable() {
    String configured = System.getenv("GRASS_EXECUTABLE");
    if (configured != null && !configured.isBlank()) {
      Path path = Path.of(configured);
      if (Files.isRegularFile(path)) {
        return path;
      }
    }
    String path = System.getenv("PATH");
    if (path != null) {
      for (String directory : path.split(Pattern.quote(java.io.File.pathSeparator))) {
        Path found = findLauncher(Path.of(directory));
        if (found != null) {
          return found;
        }
      }
    }
    String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
    if (os.contains("mac")) {
      for (Path applications : List.of(Path.of("/Applications"),
          Path.of(System.getProperty("user.home"), "Applications"))) {
        Path found = findInstalled(applications, ".app", "Contents/Resources/bin");
        if (found != null) {
          return found;
        }
      }
    } else if (os.contains("win")) {
      for (String variable : List.of("ProgramFiles", "ProgramFiles(x86)", "OSGEO4W_ROOT")) {
        String directory = System.getenv(variable);
        if (directory != null) {
          Path found = findInstalled(Path.of(directory), "", "");
          if (found == null) {
            found = findInstalled(Path.of(directory), "", "bin");
          }
          if (found == null) {
            found = findLauncher(Path.of(directory, "bin"));
          }
          if (found != null) {
            return found;
          }
        }
      }
      Path osgeo = findLauncher(Path.of("C:/OSGeo4W/bin"));
      if (osgeo != null) {
        return osgeo;
      }
    } else {
      for (Path directory : List.of(Path.of("/usr/bin"), Path.of("/usr/local/bin"))) {
        Path found = findLauncher(directory);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  private static Path findInstalled(Path directory, String suffix, String bin) {
    if (!Files.isDirectory(directory)) {
      return null;
    }
    try (var entries = Files.list(directory)) {
      return entries.filter(p -> {
        String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.startsWith("grass") && name.endsWith(suffix);
      }).sorted(Comparator.reverseOrder()).map(p -> findLauncher(p.resolve(bin)))
          .filter(java.util.Objects::nonNull).findFirst().orElse(null);
    } catch (IOException ignored) {
      return null;
    }
  }

  private static Path findLauncher(Path directory) {
    if (!Files.isDirectory(directory)) {
      return null;
    }
    try (var entries = Files.list(directory)) {
      return entries.filter(p -> p.getFileName().toString().matches(
          "(?i)grass[0-9]*(?:\\.bat|\\.exe)?"))
          .filter(Files::isRegularFile).filter(Files::isExecutable)
          .sorted(Comparator.comparing(p -> p.getFileName().toString().equals("grass") ? "0" : "1"))
          .findFirst().orElse(null);
    } catch (IOException ignored) {
      return null;
    }
  }

  void run(String... arguments) throws IOException, InterruptedException {
    List<String> command = new ArrayList<>(launcher);
    command.addAll(List.of(arguments));
    final Path log = workingDirectory.resolve("grass.log");
    ProcessBuilder builder = new ProcessBuilder(command);
    builder.directory(workingDirectory.toFile());
    builder.environment().put("GRASS_CONFIG_DIR", config.toString());
    // The launcher's batch mode uses the bundled GISBASE and a temporary session.
    builder.environment().put("GRASS_MESSAGE_FORMAT", "plain");
    builder.redirectErrorStream(true).redirectOutput(log.toFile());
    Process process = builder.start();
    try {
      if (process.waitFor() != 0) {
        String output = Files.readString(log);
        throw new IOException("GRASS " + String.join(" ", arguments) + "\n"
            + output.substring(Math.max(0, output.length() - 8000)));
      }
    } catch (InterruptedException interrupted) {
      process.destroyForcibly();
      Thread.currentThread().interrupt();
      throw interrupted;
    }
  }
}
