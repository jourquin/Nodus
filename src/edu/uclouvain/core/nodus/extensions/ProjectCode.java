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

import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.project.InstalledDemo;
import edu.uclouvain.core.nodus.utils.FileUtils;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.zip.ZipException;

/** Inventories automatically loaded project code and prepares verified copies for this opening. */
public final class ProjectCode {
  private static final String VERSION = "SHA-256/v1";

  private record Asset(Path source, String fingerprint) {}

  private final Path project;
  private final Path directory;
  private final Path hook;
  private final List<String> assignmentScripts;
  private final Map<Path, Asset> inventory = new TreeMap<>();
  private final Map<Path, Asset> archives = new LinkedHashMap<>();

  private ProjectCode(Path project, Collection<String> assignmentScripts) throws IOException {
    Path requested = project.toAbsolutePath().normalize();
    directory = requested.getParent().toRealPath();
    this.project = requested.toRealPath();
    String name = requested.getFileName().toString();
    String baseName = name.endsWith(NodusC.TYPE_NODUS)
        ? name.substring(0, name.length() - NodusC.TYPE_NODUS.length()) : name;
    hook = directory.resolve(baseName + NodusC.TYPE_GROOVY);
    this.assignmentScripts = List.copyOf(assignmentScripts);
  }

  /**
   * Inventories the lifecycle hook, plugin archives, and configured assignment scripts.
   *
   * @param project the project file being opened
   * @param assignmentScripts configured post-assignment script names
   * @return the code paths and fingerprints for this opening
   * @throws IOException if a code file or a declared archive dependency cannot be verified
   */
  public static ProjectCode inspect(Path project, Collection<String> assignmentScripts)
      throws IOException {
    ProjectCode code = new ProjectCode(project, assignmentScripts);
    File[] jars = PluginClassPath.listJarCandidates(code.directory.toFile());
    if (jars == null) {
      throw new IOException("Unable to list project plugins.");
    }
    boolean hasHook = Files.isRegularFile(code.hook);
    if (!hasHook && jars.length == 0 && assignmentScripts.isEmpty()) {
      return code;
    }

    code.inventory.putAll(code.fileInventory(true));
    for (File jar : jars) {
      code.record(jar.toPath());
      File target = PluginClassPath.resolveJar(jar);
      if (target != null) {
        code.addArchive(code.directory.relativize(jar.toPath()), target.toPath().toRealPath());
      }
    }
    return code;
  }

  private Map<Path, Asset> fileInventory(boolean includeArchives) throws IOException {
    Map<Path, Asset> scripts = new TreeMap<>();
    try (var files = Files.walk(directory)) {
      for (Path path : (Iterable<Path>) files
          .filter(file -> isGroovy(file) || (includeArchives && isArchive(file)))
          .filter(Files::isRegularFile)::iterator) {
        scripts.put(path, asset(path.toRealPath()));
      }
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    for (String name : assignmentScripts) {
      Path path = scriptPath(name);
      if (Files.isRegularFile(path) && !scripts.containsKey(path)) {
        scripts.put(path, asset(path.toRealPath()));
      }
    }
    return scripts;
  }

  private static boolean isGroovy(Path file) {
    return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(NodusC.TYPE_GROOVY);
  }

  private static boolean isArchive(Path file) {
    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
    return name.endsWith(".jar") || name.endsWith(".jar.lnk");
  }

  private void record(Path path) throws IOException {
    inventory.put(path, asset(path.toRealPath()));
  }

  private static Asset asset(Path source) throws IOException {
    return new Asset(source, HexFormat.of().formatHex(ModalPluginUpgrader.fingerprint(source)));
  }

  private void addArchive(Path placement, Path source) throws IOException {
    Path path = directory.resolve(placement);
    Asset existing = archives.get(placement);
    if (existing != null) {
      if (!existing.source().equals(source)) {
        throw new IOException("Conflicting plugin files for " + placement + ".");
      }
      return;
    }
    Asset jar = asset(source);
    archives.put(placement, jar);
    // Keep shortcut bytes in the inventory as well as the resolved archive bytes.
    inventory.putIfAbsent(path, jar);
    for (Path reference : archiveReferences(source)) {
      Path requestedDependency = source.getParent().resolve(reference).normalize();
      Path target = path.getParent().resolve(reference).normalize();
      if (!requestedDependency.startsWith(directory) || !target.startsWith(directory)) {
        throw new IOException("Plugin dependency points outside the project folder.");
      }
      Path dependency = requestedDependency.toRealPath();
      if (!dependency.startsWith(directory) || !Files.isRegularFile(dependency)) {
        throw new IOException("Plugin dependencies must be archive files in the project folder.");
      }
      addArchive(directory.relativize(target), dependency);
    }
  }

  private static List<Path> archiveReferences(Path archive) throws IOException {
    try (JarFile jar = new JarFile(archive.toFile(), false)) {
      if (jar.getJarEntry("META-INF/INDEX.LIST") != null) {
        throw new IOException("An indexed project plugin JAR cannot be verified: "
            + archive.getFileName());
      }
      var manifest = jar.getManifest();
      String classPath = manifest == null
          ? null
          : manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
      if (classPath == null || classPath.isBlank()) {
        return List.of();
      }
      List<Path> references = new ArrayList<>();
      for (String entry : classPath.strip().split("\\s+")) {
        URI uri = URI.create(entry);
        String path = uri.getPath();
        if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawQuery() != null
            || uri.getRawFragment() != null || path == null || path.isEmpty()
            || path.endsWith("/") || path.contains("\\") || Path.of(path).isAbsolute()) {
          throw new IOException("Unsupported project plugin Class-Path entry in "
              + archive.getFileName() + ".");
        }
        references.add(Path.of(path));
      }
      return references;
    } catch (ZipException e) {
      // Plugin discovery already ignores invalid archives. Preserve the file's fingerprint.
      return List.of();
    } catch (IllegalArgumentException e) {
      throw new IOException(
          "Invalid project plugin Class-Path in " + archive.getFileName() + ".", e);
    }
  }

  /**
   * Gets the resolved project file.
   *
   * @return the real project file used as the key in local preferences
   */
  public Path project() {
    return project;
  }

  /**
   * Checks whether the project contains inventoried code.
   *
   * @return whether the project has any of the inventoried code files
   */
  public boolean hasCode() {
    return !inventory.isEmpty();
  }

  /**
   * Checks inventoried scripts, archives, and resolved dependencies against the installed demo.
   *
   * @param demo verified installer demo with the expected file fingerprints
   * @return true if the project path and every inventoried code file match
   */
  public boolean matchesInstalledDemo(InstalledDemo demo) {
    return project.equals(demo.project())
        && inventory.entrySet().stream().allMatch(entry -> demo.matchesCodeFile(
            entry.getKey(), entry.getValue().source(), entry.getValue().fingerprint()))
        && archives.entrySet().stream().allMatch(entry -> demo.matchesCodeFile(
            directory.resolve(entry.getKey()), entry.getValue().source(),
            entry.getValue().fingerprint()));
  }

  /**
   * Checks whether the project hook was inventoried.
   *
   * @return whether the original project-open and project-close hook exists in the inventory
   */
  public boolean hasHook() {
    return inventory.containsKey(hook);
  }

  private Map<String, String> fingerprintsByName() {
    Map<String, String> result = new TreeMap<>();
    inventory.forEach((path, asset) -> result.put(displayName(path), encodeAsset(asset)));
    archives.forEach((path, asset) -> result.put("[JAR] " + path, encodeAsset(asset)));
    return result;
  }

  private String displayName(Path path) {
    return path.startsWith(directory) ? directory.relativize(path).toString() : path.toString();
  }

  private static String encodeAsset(Asset asset) {
    return asset.fingerprint() + " " + encode(asset.source().toString());
  }

  private static String encode(String value) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(
        value.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Encodes the project code inventory for storage in preferences.
   *
   * @return the deterministic, versioned list of approved code paths and fingerprints
   */
  public String fingerprints() {
    StringBuilder result = new StringBuilder(VERSION);
    fingerprintsByName().forEach((name, value) ->
        result.append('\n').append(encode(name)).append('\t').append(value));
    return result.toString();
  }

  /**
   * Lists code paths that differ from a previous registration.
   *
   * @param registered the previously stored fingerprints
   * @return added, removed, or changed paths
   */
  public List<String> changesFrom(String registered) {
    Map<String, String> previous = new TreeMap<>();
    for (String row : registered.split("\n")) {
      int tab = row.indexOf('\t');
      if (tab > 0) {
        try {
          String name = new String(Base64.getUrlDecoder().decode(row.substring(0, tab)),
              StandardCharsets.UTF_8);
          previous.put(name, row.substring(tab + 1));
        } catch (IllegalArgumentException malformed) {
          return List.of();
        }
      }
    }
    Map<String, String> current = fingerprintsByName();
    TreeSet<String> changes = new TreeSet<>(previous.keySet());
    changes.addAll(current.keySet());
    changes.removeIf(name -> Objects.equals(previous.get(name), current.get(name)));
    return changes.stream().map(name -> name.startsWith("[JAR] ") ? name.substring(6) : name)
        .distinct().toList();
  }

  /**
   * Creates private copies of the approved JARs before class loaders can read them.
   *
   * @return the staged plugin directory and original paths, or null if there are no archives
   * @throws IOException if an archive changed or a dependency cannot be verified
   */
  public StagedPlugins stagePlugins() throws IOException {
    if (archives.isEmpty()) {
      return null;
    }
    Path stage = Files.createTempDirectory("nodus-project-plugins-").toRealPath();
    Map<File, File> sources = new LinkedHashMap<>();
    try {
      for (var entry : archives.entrySet()) {
        Path copy = stage.resolve(entry.getKey());
        Asset expected = entry.getValue();
        Files.createDirectories(copy.getParent());
        Files.copy(expected.source(), copy);
        if (!expected.fingerprint().equals(asset(copy).fingerprint())) {
          throw new IOException("Project plugin changed while opening: " + entry.getKey());
        }
        sources.put(copy.toFile(), expected.source().toFile());
      }
      for (File jar : sources.keySet()) {
        for (Path reference : archiveReferences(jar.toPath())) {
          Path dependency = jar.toPath().getParent().resolve(reference).normalize();
          if (!dependency.startsWith(stage) || !sources.containsKey(dependency.toFile())) {
            throw new IOException("Project plugin has an unverified dependency: " + reference);
          }
        }
      }
      return new StagedPlugins(stage.toFile(), Map.copyOf(sources));
    } catch (IOException | RuntimeException e) {
      try {
        FileUtils.deleteFile(stage.toFile());
      } catch (IOException cleanup) {
        e.addSuppressed(cleanup);
      }
      throw e;
    }
  }

  /**
   * Returns a runner that evaluates the verified hook bytes.
   *
   * @return runner for the hook, or null if there is no approved hook
   * @throws IOException if the hook changed
   */
  public ScriptRunner hookRunner() throws IOException {
    return verifiedRunner(hook);
  }

  /**
   * Returns a runner for the verified post-assignment script.
   *
   * @param name script name from the selected assignment settings
   * @return runner for the approved script, or null if the script was not inventoried
   * @throws IOException if the script changed
   */
  public ScriptRunner assignmentRunner(String name) throws IOException {
    return verifiedRunner(scriptPath(name));
  }

  private Path scriptPath(String name) throws IOException {
    String withExtension = name.toLowerCase(Locale.ROOT).endsWith(NodusC.TYPE_GROOVY)
        ? name : name + NodusC.TYPE_GROOVY;
    try {
      return directory.resolve(withExtension).normalize();
    } catch (InvalidPathException e) {
      throw new IOException("Invalid project script path.", e);
    }
  }

  private ScriptRunner verifiedRunner(Path path) throws IOException {
    Asset expected = inventory.get(path);
    if (expected == null) {
      return null;
    }
    Map<Path, Asset> currentScripts = fileInventory(false);
    long approvedCount = inventory.keySet().stream().filter(ProjectCode::isGroovy).count();
    if (currentScripts.size() != approvedCount
        || !currentScripts.entrySet().stream().allMatch(entry ->
            entry.getValue().equals(inventory.get(entry.getKey())))) {
      throw new IOException("Project scripts changed. Reopen the project to review them.");
    }
    Path source = path.toRealPath();
    if (!source.equals(expected.source())
        || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("Project script changed: " + displayName(path));
    }
    byte[] bytes = Files.readAllBytes(source);
    try {
      String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
      if (!expected.fingerprint().equals(actual)) {
        throw new IOException("Project script changed: " + displayName(path));
      }
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required by Java", e);
    }
    return new ScriptRunner(path.toString(), bytes);
  }

  /**
   * Owns this opening's verified archives. Close only after disposing both plugin class loaders.
   *
   * @param directory private staging directory
   * @param sources staged archives and their original locations
   */
  public record StagedPlugins(File directory, Map<File, File> sources) implements AutoCloseable {
    @Override
    public void close() throws IOException {
      FileUtils.deleteFile(directory);
    }
  }
}
