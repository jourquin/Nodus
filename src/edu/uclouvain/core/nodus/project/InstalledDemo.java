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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarFile;

/** Verifies the demo payload against the manifest in the running installer-built Nodus JAR. */
public final class InstalledDemo {
  /** Map origin approved for the demo's verified Belgian WMS layer. */
  static final URI WMS_ORIGIN = URI.create("https://cartoweb.wms.ngi.be:443");
  /** Endpoint configured in the installer demo. */
  static final String WMS_ENDPOINT = "https://cartoweb.wms.ngi.be/service";

  /** Resource generated only for the application JAR inside the installer. */
  private static final String MANIFEST = "META-INF/nodus-installed-demo.properties";
  /** Fixed project and companion names relative to the installed demo folder. */
  private static final Path PROJECT = Path.of("demo.nodus");
  private static final Path OPEN_MAP = Path.of("demo.openmap");

  /** Resolved directory that contains the verified payload. */
  private final Path directory;
  /** Expected byte counts and fingerprints indexed by absolute installed paths. */
  private final Map<Path, FileStamp> files;
  /** Verified project contents passed directly to the project settings loader. */
  private final byte[] projectBytes;

  private InstalledDemo(Path directory, Map<Path, FileStamp> files, byte[] projectBytes) {
    this.directory = directory;
    this.files = files;
    this.projectBytes = projectBytes;
  }

  /**
   * Verifies all shipped demo files for this opening. A source build or an ordinary JAR without
   * an installer manifest uses the usual approval flow.
   *
   * @param requested project path selected by the user
   * @return verified demo, or null if its location or contents do not match
   */
  public static InstalledDemo verify(Path requested) {
    if (!requested.endsWith(Path.of("demo").resolve(PROJECT))) {
      return null;
    }
    try {
      var codeSource = InstalledDemo.class.getProtectionDomain().getCodeSource();
      if (codeSource == null || !"file".equals(codeSource.getLocation().getProtocol())) {
        return null;
      }
      Path jar = Path.of(codeSource.getLocation().toURI()).toRealPath();
      if (!Files.isRegularFile(jar)) {
        return null;
      }
      // Read the manifest from this JAR itself, independent of other classpath resources.
      try (var archive = new JarFile(jar.toFile())) {
        var entry = archive.getJarEntry(MANIFEST);
        if (entry == null) {
          return null;
        }
        try (InputStream manifest = archive.getInputStream(entry)) {
          return verify(jar.getParent(), requested, manifest);
        }
      }
    } catch (IOException | URISyntaxException | IllegalArgumentException | SecurityException e) {
      return null;
    }
  }

  /** Checks the installed path and each entry in the bundled manifest. */
  static InstalledDemo verify(Path installation, Path requested, InputStream manifest)
      throws IOException {
    Path directory = installation.resolve("demo");
    Path project = directory.resolve(PROJECT);
    if (!requested.toAbsolutePath().normalize().equals(project)
        || !isInstalledFile(project)) {
      return null;
    }
    Properties entries = new Properties();
    entries.load(manifest);
    Map<Path, FileStamp> files = new LinkedHashMap<>();
    for (String name : entries.stringPropertyNames()) {
      Path relative = Path.of(name);
      if (relative.isAbsolute() || !relative.normalize().equals(relative)
          || relative.startsWith("..") || !portablePath(relative).equals(name)) {
        return null;
      }
      Path file = directory.resolve(relative);
      FileStamp expected = FileStamp.parse(entries.getProperty(name));
      if (!isInstalledFile(file) || !expected.matches(file)) {
        return null;
      }
      files.put(file, expected);
    }
    FileStamp projectStamp = files.get(project);
    if (projectStamp == null || !files.containsKey(directory.resolve(OPEN_MAP))) {
      return null;
    }
    byte[] bytes = projectStamp.readVerified(project);
    return bytes == null ? null : new InstalledDemo(directory, Map.copyOf(files), bytes);
  }

  /**
   * Identifies the verified project on disk.
   *
   * @return the project's resolved path
   */
  public Path project() {
    return directory.resolve(PROJECT);
  }

  /**
   * Opens a stream over the project bytes used to authorize this opening.
   *
   * @return a fresh stream over the verified project configuration
   */
  public InputStream openProject() {
    return new ByteArrayInputStream(projectBytes);
  }

  /**
   * Verifies the OpenMap companion and opens a stream over its verified contents.
   *
   * @param path path of the companion file selected by the project configuration
   * @return a stream over the verified companion, or null to use normal approvals
   */
  public InputStream openMap(Path path) {
    Path expected = directory.resolve(OPEN_MAP);
    if (!expected.equals(path.toAbsolutePath().normalize())) {
      return null;
    }
    try {
      byte[] bytes = files.get(expected).readVerified(expected);
      return bytes == null ? null : new ByteArrayInputStream(bytes);
    } catch (IOException | SecurityException e) {
      return null;
    }
  }

  /**
   * Checks an inventoried script or archive against its installed path and fingerprint.
   *
   * @param path absolute path where the project expects the code file
   * @param resolved real path of the inventoried code file
   * @param fingerprint SHA-256 fingerprint of the inventoried file, encoded as lowercase hex
   * @return true if the paths agree and the fingerprint matches the installer manifest
   */
  public boolean matchesCodeFile(Path path, Path resolved, String fingerprint) {
    FileStamp expected = files.get(path);
    return path.equals(resolved) && expected != null && expected.digest().equals(fingerprint);
  }

  /** Requires an ordinary local file at the expected path, without symlink redirection. */
  private static boolean isInstalledFile(Path path) throws IOException {
    return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && path.equals(path.toRealPath());
  }

  /** Encodes relative manifest paths independently of the platform running the build. */
  private static String portablePath(Path path) {
    return path.toString().replace(path.getFileSystem().getSeparator(), "/");
  }

  /**
   * Generates the manifest from the staging directory used by the Demo installer pack.
   *
   * @param args staged demo directory followed by the application classes directory
   * @throws IOException if a shipped file cannot be read or the manifest cannot be written
   */
  public static void main(String[] args) throws IOException {
    Path directory = Path.of(args[0]).toRealPath();
    Path manifest = Path.of(args[1]).resolve(MANIFEST);
    Properties entries = new Properties();
    try (var paths = Files.walk(directory)) {
      for (Path file : (Iterable<Path>) paths.filter(Files::isRegularFile)::iterator) {
        FileStamp stamp = FileStamp.of(file);
        entries.setProperty(portablePath(directory.relativize(file)), stamp.encode());
      }
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    if (!entries.containsKey(PROJECT.toString()) || !entries.containsKey(OPEN_MAP.toString())) {
      throw new IOException("The installer demo needs demo.nodus and demo.openmap.");
    }
    Files.createDirectories(manifest.getParent());
    try (OutputStream output = Files.newOutputStream(manifest)) {
      entries.store(output, "Nodus installer demo contents (size and SHA-256)");
    }
  }

  /** Records both length and SHA-256 for one installer entry. */
  private record FileStamp(long size, String digest) {
    static FileStamp of(Path file) throws IOException {
      MessageDigest digest = sha256();
      try (var input = new DigestInputStream(Files.newInputStream(file), digest)) {
        long size = input.transferTo(OutputStream.nullOutputStream());
        return new FileStamp(size, HexFormat.of().formatHex(digest.digest()));
      }
    }

    static FileStamp parse(String entry) {
      int separator = entry.indexOf(':');
      if (separator <= 0 || !entry.substring(separator + 1).matches("[0-9a-f]{64}")) {
        throw new IllegalArgumentException("Invalid installer demo file fingerprint");
      }
      return new FileStamp(Long.parseLong(entry.substring(0, separator)),
          entry.substring(separator + 1));
    }

    String encode() {
      return size + ":" + digest;
    }

    boolean matches(Path file) throws IOException {
      return Files.size(file) == size && equals(of(file));
    }

    /** Returns the exact bytes that passed validation for consumption by a settings parser. */
    byte[] readVerified(Path file) throws IOException {
      if (!isInstalledFile(file) || Files.size(file) != size) {
        return null;
      }
      try (InputStream input = Files.newInputStream(file)) {
        byte[] bytes = input.readNBytes(Math.toIntExact(size));
        return bytes.length == size && input.read() == -1
                && digest.equals(HexFormat.of().formatHex(sha256().digest(bytes)))
            ? bytes : null;
      }
    }

    private static MessageDigest sha256() {
      try {
        return MessageDigest.getInstance("SHA-256");
      } catch (NoSuchAlgorithmException e) {
        throw new IllegalStateException("SHA-256 is required by Java", e);
      }
    }
  }
}
