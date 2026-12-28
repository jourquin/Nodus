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

package edu.uclouvain.core.nodus.utils;

import edu.uclouvain.core.nodus.NodusC;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Stores application preferences in {@code .nodus9.properties} in the user's home directory.
 *
 * <p>On first use, an existing {@code .nodus8.properties} file is copied unchanged if the new file
 * does not exist. Subsequent loads and saves use only the new file, leaving Nodus 8 preferences
 * intact. An existing Nodus 9 file, including an empty one, always takes precedence.
 */
public final class NodusPreferences {

  /** Current application preferences filename. */
  static final String FILE_NAME = ".nodus9.properties";
  private static final String LOCK_FILE = FILE_NAME + ".lock";
  private static final String PROJECT_TRUST_PREFIX = "trustedProject.";
  private static final String PROJECT_F9_PREFIX = "F9.";
  /** Property prefix followed by the resolved project file path. */
  private static final String MAP_SERVERS_PREFIX = "mapServers.";
  private static final String RECENT_PROJECT_PREFIX = "recentProject.";
  private static final int RECENT_PROJECT_LIMIT = 5;

  /** Bridge credentials in this file must be readable only by the current user on POSIX systems. */
  private static final Set<PosixFilePermission> PRIVATE_PERMISSIONS =
      EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);

  /** Prevents instantiation of this persistence utility. */
  private NodusPreferences() {}

  /**
   * Loads preferences, copying the previous version's file when needed.
   *
   * @param home User's home directory
   * @return Saved preferences, or empty preferences when neither version's file exists
   * @throws IOException If the migration or reading an existing file fails
   */
  public static Properties load(Path home) throws IOException {
    Path file = home.resolve(FILE_NAME);
    Path legacyFile = home.resolve(".nodus8.properties");
    if (Files.notExists(file) && Files.isRegularFile(legacyFile)) {
      try {
        Files.copy(legacyFile, file);
      } catch (FileAlreadyExistsException ex) {
        // Another Nodus instance created the file; use it without replacing its preferences.
      }
    }

    Properties properties = new Properties();
    if (Files.notExists(file)) {
      return properties;
    }
    try (InputStream in = Files.newInputStream(file)) {
      properties.load(in);
    }
    String lastPath = properties.getProperty(NodusC.PROP_LAST_PATH);
    String lastProject = properties.getProperty(NodusC.PROP_LAST_PROJECT);
    if (getRecentProjects(properties).isEmpty() && lastPath != null && lastProject != null) {
      File project = new File(lastPath, lastProject);
      if (project.isFile()) {
        rememberRecentProject(properties, project.getPath());
      }
    }
    return properties;
  }

  /**
   * Returns existing project file paths, newest first.
   *
   * @param properties Application preferences containing the recent-project entries
   * @return Existing project file paths, newest first, without duplicates
   */
  public static List<String> getRecentProjects(Properties properties) {
    List<String> projects = new ArrayList<>();
    for (Path path : recentProjectPaths(properties)) {
      if (Files.isRegularFile(path)) {
        projects.add(path.toString());
      }
    }
    return projects;
  }

  private static Set<Path> recentProjectPaths(Properties properties) {
    Set<Path> projects = new LinkedHashSet<>();
    for (int i = 0; i < RECENT_PROJECT_LIMIT; i++) {
      Path path = recentProjectPath(properties.getProperty(RECENT_PROJECT_PREFIX + i));
      if (path != null) {
        projects.add(path);
      }
    }
    return projects;
  }

  private static Path recentProjectPath(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    Path path;
    try {
      path = Path.of(value).toAbsolutePath();
    } catch (InvalidPathException ex) {
      return null;
    }
    if (path.getFileName() != null) {
      try {
        // A project opened through a file symlink still uses that filename for its database.
        return Files.isSymbolicLink(path)
            ? path.getParent().toRealPath().resolve(path.getFileName())
            : path.toRealPath();
      } catch (IOException ex) {
        // Keep the original absolute path when it cannot currently be resolved.
      }
    }
    return path;
  }

  /**
   * Promotes a successfully opened project and keeps at most five entries.
   *
   * @param properties Application preferences to update
   * @param projectPath File path of the successfully opened project
   */
  public static void rememberRecentProject(Properties properties, String projectPath) {
    Path path = recentProjectPath(projectPath);
    if (path == null) {
      return;
    }

    List<Path> projects = new ArrayList<>(recentProjectPaths(properties));
    projects.removeIf(NodusPreferences::projectMissing);
    projects.remove(path);
    projects.add(0, path);
    writeRecentProjects(properties, projects);
  }

  private static boolean writeRecentProjects(Properties properties, List<Path> projects) {
    boolean changed = false;
    for (int i = 0; i < RECENT_PROJECT_LIMIT; i++) {
      String key = RECENT_PROJECT_PREFIX + i;
      if (i < projects.size()) {
        String path = projects.get(i).toString();
        changed |= !path.equals(properties.setProperty(key, path));
      } else {
        changed |= properties.remove(key) != null;
      }
    }
    return changed;
  }

  private static boolean projectMissing(Path path) {
    // An inaccessible path is omitted from the menu, but its registration can still be valid.
    return Files.notExists(path) || Files.isDirectory(path);
  }

  private static boolean cleanRecentProjects(Properties properties) {
    List<Path> projects = recentProjectPaths(properties).stream()
        .filter(path -> !projectMissing(path))
        .toList();
    return writeRecentProjects(properties, projects);
  }

  /**
   * Cleans recent entries and removes registrations for missing projects from the latest saved
   * preferences.
   *
   * @param home User's home directory
   * @param properties Current in-memory application preferences
   * @throws IOException If the saved preferences cannot be safely read or updated
   */
  public static void pruneMissingProjects(Path home, Properties properties) throws IOException {
    cleanRecentProjects(properties);
    if (Files.notExists(home.resolve(FILE_NAME), LinkOption.NOFOLLOW_LINKS)) {
      return;
    }
    withLock(home, () -> {
      Properties saved = readCodePreferences(home);
      boolean changed = cleanRecentProjects(saved);
      for (String key : saved.stringPropertyNames()) {
        if (key.startsWith(PROJECT_TRUST_PREFIX)) {
          Path path = recentProjectPath(key.substring(PROJECT_TRUST_PREFIX.length()));
          if (path == null || projectMissing(path)) {
            saved.remove(key);
            properties.remove(key);
            changed = true;
          }
        }
      }
      if (changed) {
        saveLocked(home, saved);
      }
    });
  }

  /**
   * Saves application state to the Nodus 9 file without modifying the previous version's file.
   * Writes a replacement file so readers see complete preferences; its POSIX permissions are
   * owner-only because bridge credentials are stored here. Project trust, F9, and map server
   * approvals are loaded under the lock to preserve changes made since startup.
   *
   * @param home User's home directory
   * @param properties Current application preferences
   * @throws IOException If the preferences cannot be written
   */
  public static void save(Path home, Properties properties) throws IOException {
    withLock(home, () -> {
      Properties merged = new Properties();
      merged.putAll(properties);
      cleanRecentProjects(merged);
      merged.stringPropertyNames().stream()
          .filter(NodusPreferences::isDiskManagedSetting)
          .forEach(merged::remove);
      Properties fromDisk = readCodePreferences(home);
      for (String name : fromDisk.stringPropertyNames()) {
        if (isDiskManagedSetting(name)) {
          merged.setProperty(name, fromDisk.getProperty(name));
        }
      }
      saveLocked(home, merged);
    });
  }

  /** Identifies settings that general saves must read from the latest disk version. */
  private static boolean isDiskManagedSetting(String name) {
    return name.startsWith(PROJECT_TRUST_PREFIX) || name.startsWith(PROJECT_F9_PREFIX)
        || name.startsWith(MAP_SERVERS_PREFIX);
  }

  /**
   * Checks whether a map server origin was approved for this project.
   *
   * @param home user home directory
   * @param project real project path
   * @param origin normalized HTTP or HTTPS origin
   * @return whether the preferences contain this approval
   * @throws IOException if the preferences cannot be read safely
   */
  public static boolean isMapServerApproved(Path home, Path project, String origin)
      throws IOException {
    return mapServers(readCodePreferences(home), MAP_SERVERS_PREFIX + project).contains(origin);
  }

  /**
   * Remembers a map server for this project alongside the approvals already saved on disk.
   *
   * @param home user home directory
   * @param project real project path
   * @param origin normalized HTTP or HTTPS origin
   * @throws IOException if the approval cannot be saved safely
   */
  public static void approveMapServer(Path home, Path project, String origin) throws IOException {
    withLock(home, () -> {
      Properties preferences = readCodePreferences(home);
      String key = MAP_SERVERS_PREFIX + project;
      Set<String> approved = mapServers(preferences, key);
      if (approved.add(origin)) {
        preferences.setProperty(key, String.join(" ", approved));
        saveLocked(home, preferences);
      }
    });
  }

  /**
   * A remembered map server approval.
   *
   * @param projectPath the saved full project path
   * @param origin the approved HTTP or HTTPS origin
   */
  public record MapServerApproval(String projectPath, String origin) {}

  /**
   * Lists remembered map servers by project, including projects that have moved or been deleted.
   *
   * @param home user home directory
   * @return approvals sorted by project path and origin
   * @throws IOException if the preferences cannot be read safely
   */
  public static List<MapServerApproval> getMapServerApprovals(Path home) throws IOException {
    Properties preferences = readCodePreferences(home);
    return preferences.stringPropertyNames().stream()
        .filter(key -> key.startsWith(MAP_SERVERS_PREFIX))
        .sorted()
        .flatMap(key -> mapServers(preferences, key).stream().sorted()
            .map(origin -> new MapServerApproval(key.substring(MAP_SERVERS_PREFIX.length()),
                origin)))
        .toList();
  }

  /**
   * Revokes one saved map server approval using the latest preferences on disk.
   *
   * @param home user home directory
   * @param approval project path and origin selected for revocation
   * @throws IOException if the preferences cannot be updated safely
   */
  public static void revokeMapServer(Path home, MapServerApproval approval) throws IOException {
    withLock(home, () -> {
      Properties preferences = readCodePreferences(home);
      String key = MAP_SERVERS_PREFIX + approval.projectPath();
      Set<String> approved = mapServers(preferences, key);
      if (approved.remove(approval.origin())) {
        if (approved.isEmpty()) {
          preferences.remove(key);
        } else {
          preferences.setProperty(key, String.join(" ", approved));
        }
        saveLocked(home, preferences);
      }
    });
  }

  /** Reads the space-delimited origins for one project into an ordered, editable set. */
  private static Set<String> mapServers(Properties preferences, String key) {
    String saved = preferences.getProperty(key, "").strip();
    return saved.isEmpty()
        ? new LinkedHashSet<>() : new LinkedHashSet<>(List.of(saved.split("\\s+")));
  }

  /**
   * Reads the current F9 mapping for the project from the user's preferences file.
   *
   * @param home user home directory
   * @param project real project path
   * @return the configured class name, or null if the project has no mapping
   * @throws IOException if the preferences cannot be read safely
   */
  public static String projectDeveloperHook(Path home, Path project) throws IOException {
    return readCodePreferences(home).getProperty(PROJECT_F9_PREFIX + project);
  }

  /**
   * Reads a project's approved code fingerprints from the current user preferences.
   *
   * @param home user home directory
   * @param project real project path
   * @return the saved fingerprints, or null if the project is unregistered
   * @throws IOException if the preferences cannot be read safely
   */
  public static String registeredProjectCode(Path home, Path project) throws IOException {
    return readCodePreferences(home).getProperty(PROJECT_TRUST_PREFIX + project);
  }

  /**
   * Records fingerprints immediately without discarding other Nodus instances' approvals.
   *
   * @param home user home directory
   * @param project real project path
   * @param fingerprints approved project code fingerprints
   * @throws IOException if the registration cannot be written
   */
  public static void registerProjectCode(Path home, Path project, String fingerprints)
      throws IOException {
    withLock(home, () -> {
      Properties preferences = readCodePreferences(home);
      preferences.setProperty(PROJECT_TRUST_PREFIX + project, fingerprints);
      saveLocked(home, preferences);
    });
  }

  /**
   * Lists the saved project paths, including projects that have moved or been deleted.
   *
   * @param home user home directory
   * @return sorted registered project paths
   * @throws IOException if the preferences cannot be read safely
   */
  public static List<String> getRegisteredProjects(Path home) throws IOException {
    return readCodePreferences(home).stringPropertyNames().stream()
        .filter(name -> name.startsWith(PROJECT_TRUST_PREFIX))
        .map(name -> name.substring(PROJECT_TRUST_PREFIX.length()))
        .sorted()
        .toList();
  }

  /**
   * Removes the saved approval for the selected project path.
   *
   * @param home user home directory
   * @param projectPath the exact saved path returned by {@link #getRegisteredProjects(Path)}
   * @throws IOException if the updated preferences cannot be saved
   */
  public static void unregisterProject(Path home, String projectPath) throws IOException {
    withLock(home, () -> {
      Properties preferences = readCodePreferences(home);
      if (preferences.remove(PROJECT_TRUST_PREFIX + projectPath) != null) {
        saveLocked(home, preferences);
      }
    });
  }

  private static Properties readCodePreferences(Path home) throws IOException {
    Path file = home.resolve(FILE_NAME);
    Properties properties = new Properties();
    if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
      return properties;
    }
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("Project code settings require a regular " + FILE_NAME + " file.");
    }
    if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
      // Older versions permitted readable preferences. Code settings require a private writer.
      Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(file);
      if (permissions.contains(PosixFilePermission.GROUP_WRITE)
          || permissions.contains(PosixFilePermission.OTHERS_WRITE)) {
        throw new IOException(
            "Project code settings require private " + FILE_NAME + " permissions.");
      }
    }
    try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
      properties.load(input);
    } catch (IllegalArgumentException ex) {
      throw new IOException("Invalid " + FILE_NAME + " file.", ex);
    }
    return properties;
  }

  @FunctionalInterface
  interface LockedOperation {
    void run() throws IOException;
  }

  static synchronized void withLock(Path home, LockedOperation operation) throws IOException {
    Path lockFile = home.resolve(LOCK_FILE);
    try (FileChannel channel =
            FileChannel.open(
                lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS);
        FileLock ignored = channel.lock()) {
      if (Files.getFileStore(lockFile).supportsFileAttributeView("posix")) {
        Files.setPosixFilePermissions(lockFile, PRIVATE_PERMISSIONS);
      }
      operation.run();
    }
  }

  /** Writes preferences while the caller owns the preferences lock. */
  static void saveLocked(Path home, Properties properties) throws IOException {
    FileAttribute<?>[] attributes =
        Files.getFileStore(home).supportsFileAttributeView("posix")
            ? new FileAttribute<?>[] {PosixFilePermissions.asFileAttribute(PRIVATE_PERMISSIONS)}
            : new FileAttribute<?>[0];
    Path temporary = Files.createTempFile(home, ".nodus9-", ".tmp", attributes);
    try {
      try (OutputStream out = Files.newOutputStream(temporary)) {
        properties.store(out, null);
      }
      Path destination = home.resolve(FILE_NAME);
      try {
        Files.move(
            temporary,
            destination,
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException ex) {
        Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  /** Restricts access to an existing preferences file without rewriting its contents. */
  static void protect(Path home) throws IOException {
    Path file = home.resolve(FILE_NAME);
    if (Files.exists(file) && Files.getFileStore(file).supportsFileAttributeView("posix")) {
      Files.setPosixFilePermissions(file, PRIVATE_PERMISSIONS);
    }
  }
}
