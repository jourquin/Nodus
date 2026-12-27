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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectJdbcConnectionTest {
  @TempDir Path directory;

  @Test
  void rejectsNonDriverWithoutRunningItsInitializer() {
    String driverName = NonDriver.class.getName();
    assertThrows(
        SQLException.class,
        () -> ProjectJdbcConnection.prepare(driverName, "jdbc:nodus-test:network", "", ""));
    assertNull(System.getProperty("nodus.test.nonDriverInitialized"));
  }

  @Test
  void validatesKnownOptionsAndMismatchedUrls() throws SQLException {
    ProjectJdbcConnection.prepare("org.h2.Driver", "jdbc:h2:mem:test;MODE=PostgreSQL", "", "");
    ProjectJdbcConnection.prepare(
        "org.hsqldb.jdbcDriver", "jdbc:hsqldb:mem:test;shutdown=true", "sa", "");
    ProjectJdbcConnection.prepare(
        "org.mariadb.jdbc.Driver",
        "jdbc:mariadb://localhost/test?sessionVariables=default_storage_engine=InnoDB",
        "", "");
    ProjectJdbcConnection.prepare(
        "org.postgresql.Driver", "jdbc:postgresql://localhost/test?sslmode=verify-full", "", "");
    ProjectJdbcConnection.prepare(
        "org.postgresql.Driver", "jdbc:postgresql://localhost/test?ssl", "", "");
    ProjectJdbcConnection.prepare(
        "org.mariadb.jdbc.Driver", "jdbc:mysql://localhost/test?permitMysqlScheme", "", "");

    assertThrows(
        SQLException.class,
        () -> ProjectJdbcConnection.prepare(
            "org.h2.Driver", "jdbc:h2:mem:test;INIT=unused", "", ""));
    assertThrows(
        SQLException.class,
        () -> ProjectJdbcConnection.prepare("org.h2.Driver", "jdbc:hsqldb:mem:test", "", ""));
    assertThrows(
        SQLException.class,
        () -> ProjectJdbcConnection.prepare(
            "org.mariadb.jdbc.Driver", "jdbc:mariadb://localhost/test?initSql=unused", "", ""));
    assertThrows(
        SQLException.class,
        () -> ProjectJdbcConnection.prepare(
            "org.postgresql.Driver", "jdbc:postgresql://localhost/test?socketFactory=unused",
            "", ""));
    assertThrows(
        SQLException.class,
        () -> ProjectJdbcConnection.prepare(
            "org.postgresql.Driver", "jdbc:postgresql://localhost/test?password=unused", "", ""));
    assertThrows(
        SQLException.class,
        () -> ProjectJdbcConnection.prepare(
            "org.mariadb.jdbc.Driver", "jdbc:mariadb://localhost/test?password=unused", "", ""));
  }

  @Test
  void copiedDriverWorksAndTheSameJarOutsideTheInstallationIsRejected() throws Exception {
    Path installed = Files.createDirectory(directory.resolve("jdbcDrivers")).resolve("custom.jar");
    Path elsewhere = directory.resolve("custom.jar");
    String entry = CustomDriver.class.getName().replace('.', '/') + ".class";
    try (InputStream bytes = CustomDriver.class.getResourceAsStream("/" + entry);
        JarOutputStream jar = new JarOutputStream(Files.newOutputStream(elsewhere))) {
      jar.putNextEntry(new JarEntry(entry));
      bytes.transferTo(jar);
      jar.closeEntry();
    }
    Files.copy(elsewhere, installed);
    runProbe(elsewhere, false);
    runProbe(installed, true);
  }

  private void runProbe(Path driver, boolean installed) throws Exception {
    Path log = directory.resolve(installed ? "installed.log" : "elsewhere.log");
    Process probe =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-DNODUS_HOME=" + directory,
                "-cp", driver + File.pathSeparator + System.getProperty("java.class.path"),
                DriverProbe.class.getName(), Boolean.toString(installed))
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start();
    try {
      assertTrue(probe.waitFor(15, TimeUnit.SECONDS), "Driver probe did not exit");
      assertEquals(0, probe.exitValue(), Files.readString(log));
    } finally {
      if (probe.isAlive()) {
        probe.destroyForcibly();
      }
    }
  }

  public static final class NonDriver {
    static {
      System.setProperty("nodus.test.nonDriverInitialized", "true");
    }
  }

  /** A driver with its own URL syntax, and no JDBC service registration metadata in its JAR. */
  public static final class CustomDriver extends org.h2.Driver {
    static {
      System.setProperty("nodus.test.customDriverInitialized", "true");
    }

    @Override
    public boolean acceptsURL(String url) {
      return url.startsWith("jdbc:nodus-test:");
    }

    @Override
    public Connection connect(String url, Properties info) throws SQLException {
      return acceptsURL(url) ? super.connect("jdbc:h2:mem:customJdbc", info) : null;
    }
  }

  /** Runs with the fixture JAR first on its classpath, like a copied driver. */
  public static final class DriverProbe {
    public static void main(String[] args) throws SQLException {
      String driver = CustomDriver.class.getName();
      String url = "jdbc:nodus-test:network;databaseName=demo";
      if (!Boolean.parseBoolean(args[0])) {
        SQLException error = assertThrows(
            SQLException.class, () -> ProjectJdbcConnection.prepare(driver, url, "sa", ""));
        assertTrue(error.getMessage().contains("jdbcDrivers"));
        assertNull(System.getProperty("nodus.test.customDriverInitialized"));
        return;
      }

      ProjectJdbcConnection settings = ProjectJdbcConnection.prepare(driver, url, "sa", "");
      assertNull(System.getProperty("nodus.test.customDriverInitialized"));
      try (Connection connection = settings.connect()) {
        assertFalse(connection.getAutoCommit());
        assertEquals("jdbc:h2:mem:customJdbc", connection.getMetaData().getURL());
      }
      assertThrows(
          SQLException.class,
          () -> ProjectJdbcConnection.prepare(driver, "jdbc:h2:mem:test", "sa", "").connect());
    }
  }
}
