/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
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

package edu.uclouvain.core.nodus.database.gui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.database.DatabaseFixture;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.database.dbf.DBFReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

/** Runs the real console, exporters and files while replacing only the user dialog response. */
@Tag("integration")
@ResourceLock("JDBCUtils")
class SQLConsoleExportTest {
  private static final byte[] ORIGINAL = "Keep this existing file".getBytes(StandardCharsets.UTF_8);

  @TempDir Path directory;

  @TestFactory
  List<DynamicTest> exportsTheExactHyphenatedTableInHsqldb() {
    List<DynamicTest> tests = new ArrayList<>();
    for (Format format : Format.values()) {
      tests.add(
          dynamicTest(format + "/hyphenated name", () -> verifyHyphenatedExport(format)));
    }
    return tests;
  }

  private void verifyHyphenatedExport(Format format) throws Exception {
    Path folder = Files.createTempDirectory(directory, "hyphenated-export-");
    try (DatabaseFixture db = new DatabaseFixture(folder, true);
        RecordingConsole console = new RecordingConsole(db.project)) {
      db.execute("CREATE TABLE \"mnl-pivot_params\" (num INTEGER)");
      db.execute("INSERT INTO \"mnl-pivot_params\" VALUES (42)");
      db.execute("CREATE TABLE \"MNL-PIVOT_PARAMS\" (num INTEGER)");
      db.execute("INSERT INTO \"MNL-PIVOT_PARAMS\" VALUES (99)");
      assertTrue(console.direct(format.name() + " mnl-pivot_params"));
      format.assertExport(folder.resolve("mnl-pivot_params" + format.extension));
    }
  }

  @Test
  void dbfExportsParameterColumnsAndRejectsOversizeValuesWithoutReplacingTheFile()
      throws Exception {
    try (DatabaseFixture db = new DatabaseFixture(directory, true);
        RecordingConsole console = new RecordingConsole(db.project)) {
      db.execute("CREATE TABLE \"mnl-pivot_params\" (param_key VARCHAR(191),"
          + " param_value VARCHAR(4096), param_type VARCHAR(32), param_valu VARCHAR(32))");
      db.execute(
          "INSERT INTO \"mnl-pivot_params\" VALUES ('@nodus.method','MNL','setting','extra')");
      Path output = directory.resolve("mnl-pivot_params.dbf");
      assertTrue(console.direct("EXPORTDBF 'mnl-pivot_params'"));
      try (DBFReader reader = new DBFReader(output.toString())) {
        assertEquals("PARAM_VA_1", reader.getField(1).getName());
        assertEquals("PARAM_VALU", reader.getField(3).getName());
        assertArrayEquals(new Object[] {"@nodus.method", "MNL", "setting", "extra"},
            reader.nextRecord());
      }
      final byte[] before = Files.readAllBytes(output);
      db.execute("UPDATE \"mnl-pivot_params\" SET param_value='" + "x".repeat(255) + "'");
      console.answer = JOptionPane.YES_OPTION;
      assertFalse(console.direct("EXPORTDBF \"mnl-pivot_params\""));
      assertArrayEquals(before, Files.readAllBytes(output));
    }
  }

  @TestFactory
  List<DynamicTest> quotedWhitespaceNamesWorkForEveryExport() {
    List<DynamicTest> tests = new ArrayList<>();
    for (Format format : Format.values()) {
      tests.add(
          dynamicTest(
              format + "/quoted spaces",
              () -> {
                Path folder = Files.createTempDirectory(directory, "spaced-export-");
                try (DatabaseFixture db = new DatabaseFixture(folder);
                    RecordingConsole console = new RecordingConsole(db.project)) {
                  String name = "traffic  flows";
                  String quoted = JDBCUtils.getQuotedCompliantIdentifier(name);
                  db.execute("CREATE TABLE " + quoted + " (num INTEGER)");
                  db.execute("INSERT INTO " + quoted + " VALUES (42)");
                  Path output = folder.resolve(name + format.extension);
                  assertTrue(console.direct(format.name() + " \"" + name + "\";"));
                  assertEquals(0, console.prompts);
                  format.assertExport(output);
                  // Compare entry names: a path containing literal quotes is invalid on Windows.
                  try (java.util.stream.Stream<Path> files = Files.list(folder)) {
                    assertFalse(
                        files.anyMatch(
                            file ->
                                file.getFileName()
                                    .toString()
                                    .equals("\"" + name + "\"" + format.extension)));
                  }
                  console.answer = JOptionPane.NO_OPTION;
                  byte[] before = Files.readAllBytes(output);
                  assertFalse(console.direct(format.name() + " \"" + name + "\";"));
                  assertEquals(1, console.prompts);
                  assertArrayEquals(before, Files.readAllBytes(output));
                }
              }));
    }
    return tests;
  }

  @TestFactory
  List<DynamicTest> overwriteScenarios() {
    List<DynamicTest> tests = new ArrayList<>();
    for (Format format : Format.values()) {
      add(
          tests,
          format,
          "declined direct command preserves existing bytes",
          (console, output) -> {
            Files.write(output, ORIGINAL);
            assertFalse(console.direct(format.command()));
            assertEquals(1, console.prompts);
            assertTrue(console.message.contains(output.getFileName().toString()));
            assertArrayEquals(ORIGINAL, Files.readAllBytes(output));
          });
      add(
          tests,
          format,
          "closing the prompt cancels a command ending in a semicolon",
          (console, output) -> {
            Files.write(output, ORIGINAL);
            console.answer = JOptionPane.CLOSED_OPTION;
            assertFalse(console.direct(format.command() + ";"));
            assertEquals(1, console.prompts);
            assertArrayEquals(ORIGINAL, Files.readAllBytes(output));
          });
      add(
          tests,
          format,
          "accepted direct command replaces the file",
          (console, output) -> {
            Files.write(output, ORIGINAL);
            console.answer = JOptionPane.YES_OPTION;
            assertTrue(console.direct(format.command()));
            assertEquals(1, console.prompts);
            format.assertExport(output);
          });
      add(
          tests,
          format,
          "new output requires no confirmation",
          (console, output) -> {
            assertTrue(console.direct(format.command()));
            assertEquals(0, console.prompts);
            format.assertExport(output);
          });
      add(
          tests,
          format,
          "single-command runBatch overwrites silently",
          (console, output) -> {
            Files.write(output, ORIGINAL);
            assertTrue(console.runBatch(new String[] {format.command()}));
            assertEquals(0, console.prompts);
            format.assertExport(output);
          });
      add(
          tests,
          format,
          "loaded one-command script overwrites silently",
          (console, output) -> {
            Files.write(output, ORIGINAL);
            Path script = output.resolveSibling("export.sql");
            Files.writeString(script, format.command());
            console.loadScript(script.toFile());
            assertTrue(console.execute(false));
            assertEquals(0, console.prompts);
            format.assertExport(output);
          });
      add(
          tests,
          format,
          "pasted batch overwrites silently",
          (console, output) -> {
            Files.write(output, ORIGINAL);
            assertTrue(console.direct("DISABLEECHO;\n" + format.command() + ";"));
            assertEquals(0, console.prompts);
            format.assertExport(output);
          });
      add(
          tests,
          format,
          "variable definition plus one export is a script",
          (console, output) -> {
            Files.write(output, ORIGINAL);
            assertTrue(console.direct("@@table:=testdata;\n" + format.name() + " @@table;"));
            assertEquals(0, console.prompts);
            format.assertExport(output);
          });
      add(
          tests,
          format,
          "direct command after runBatch asks again",
          (console, output) -> {
            assertTrue(console.runBatch(new String[] {format.command()}));
            final byte[] exported = Files.readAllBytes(output);
            assertFalse(console.direct(format.command()));
            assertEquals(1, console.prompts);
            assertArrayEquals(exported, Files.readAllBytes(output));
          });
      add(
          tests,
          format,
          "resetting a loaded script restores confirmation",
          (console, output) -> {
            Path script = output.resolveSibling("export.sql");
            Files.writeString(script, format.command() + ";");
            console.loadScript(script.toFile());
            assertTrue(console.execute(false));
            final byte[] exported = Files.readAllBytes(output);
            console.resetScript();
            assertFalse(console.direct(format.command()));
            assertEquals(1, console.prompts);
            assertArrayEquals(exported, Files.readAllBytes(output));
          });
    }
    return tests;
  }

  @TestFactory
  List<DynamicTest> missingTablesReportOnlyConsoleFailure() {
    List<DynamicTest> tests = new ArrayList<>();
    for (Format format : Format.values()) {
      for (boolean hsql : new boolean[] {false, true}) {
        for (boolean batch : new boolean[] {false, true}) {
          for (boolean existingFile : new boolean[] {false, true}) {
            String name =
                format
                    + " missing table: hsql="
                    + hsql
                    + ", batch="
                    + batch
                    + ", existingFile="
                    + existingFile;
            tests.add(
                dynamicTest(
                    name,
                    () -> {
                      Path folder = Files.createTempDirectory(directory, "missing-export-");
                      try (DatabaseFixture database = new DatabaseFixture(folder, hsql);
                          RecordingConsole console = new RecordingConsole(database.project)) {
                        Path output = folder.resolve("testdata" + format.extension);
                        if (existingFile) {
                          Files.write(output, ORIGINAL);
                        }
                        console.answer = JOptionPane.YES_OPTION;
                        PrintStream previousOut = System.out;
                        PrintStream previousErr = System.err;
                        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
                        try (PrintStream capture =
                            new PrintStream(diagnostics, true, StandardCharsets.UTF_8)) {
                          System.setOut(capture);
                          System.setErr(capture);
                          assertFalse(
                              batch
                                  ? console.runBatch(new String[] {format.command()})
                                  : console.direct(format.command()));
                        } finally {
                          System.setOut(previousOut);
                          System.setErr(previousErr);
                        }
                        String diagnostic = diagnostics.toString(StandardCharsets.UTF_8);
                        assertFalse(diagnostic.contains("\tat "), diagnostic);
                        assertFalse(diagnostic.contains("Caused by:"), diagnostic);
                        assertFalse(diagnostic.contains("Exception"), diagnostic);
                        assertFalse(diagnostic.contains("SQL statement:"), diagnostic);
                        assertTrue(
                            console.resultMessage.contains(format.name()), console.resultMessage);
                        assertTrue(
                            console.resultMessage.contains("testdata"), console.resultMessage);
                        if (existingFile) {
                          assertArrayEquals(ORIGINAL, Files.readAllBytes(output));
                        } else {
                          assertFalse(Files.exists(output));
                        }
                        try (java.util.stream.Stream<Path> files = Files.list(folder)) {
                          assertEquals(existingFile ? 1 : 0, files.count());
                        }
                        assertFalse(database.connection.isClosed());
                      }
                    }));
          }
        }
      }
    }
    return tests;
  }

  @TestFactory
  List<DynamicTest> viewsRemainExportable() {
    List<DynamicTest> tests = new ArrayList<>();
    for (Format format : Format.values()) {
      for (boolean hsql : new boolean[] {false, true}) {
        tests.add(
            dynamicTest(
                format + " view: hsql=" + hsql,
                () -> {
                  Path folder = Files.createTempDirectory(directory, "view-export-");
                  try (DatabaseFixture database = new DatabaseFixture(folder, hsql);
                      RecordingConsole console = new RecordingConsole(database.project)) {
                    database.execute("CREATE TABLE source_data (num INTEGER)");
                    database.execute("INSERT INTO source_data VALUES (42)");
                    database.execute("CREATE VIEW testdata AS SELECT num FROM source_data");
                    assertTrue(console.direct(format.command()));
                    format.assertExport(folder.resolve("testdata" + format.extension));
                    assertFalse(database.connection.isClosed());
                  }
                }));
      }
    }
    return tests;
  }

  @Test
  void batchWorksWithoutAWindowAndLeavesTheProjectConnectionOpen() throws Exception {
    try (DatabaseFixture database = new DatabaseFixture(directory)) {
      try (RecordingConsole console = new RecordingConsole(database.project)) {
        assertNull(console.getFrame());
        assertTrue(
            console.runBatch(
                new String[] {
                  "CREATE TABLE testdata (num INTEGER)", "INSERT INTO testdata VALUES (42)",
                  "SELECT * FROM testdata", "EXPORTCSV testdata"
                }));
        Format.EXPORTCSV.assertExport(directory.resolve("testdata.csv"));
        assertTrue(console.runBatch(new String[] {"EXPORTCSVH testdata"}));
        Format.EXPORTCSVH.assertExport(directory.resolve("testdata.csv"));
      }
      assertFalse(database.connection.isClosed());
    }
  }

  private void add(List<DynamicTest> tests, Format format, String name, ExportCheck check) {
    tests.add(
        dynamicTest(
            format + ": " + name,
            () -> {
              Path folder = Files.createTempDirectory(directory, "export-");
              try (DatabaseFixture database = new DatabaseFixture(folder);
                  RecordingConsole console = new RecordingConsole(database.project)) {
                database.execute("CREATE TABLE testdata (num INTEGER)");
                database.execute("INSERT INTO testdata VALUES (42)");
                check.run(console, folder.resolve("testdata" + format.extension));
                assertFalse(database.connection.isClosed());
              }
            }));
  }

  private interface ExportCheck {
    void run(RecordingConsole console, Path output) throws Exception;
  }

  private enum Format {
    EXPORTCSV(".csv"),
    EXPORTCSVH(".csv"),
    EXPORTDBF(".dbf"),
    EXPORTXLS(".xls"),
    EXPORTXLSX(".xlsx"),
    EXPORTODS(".ods"),
    EXPORTPARQUET(".parquet");

    private final String extension;

    Format(String extension) {
      this.extension = extension;
    }

    String command() {
      return name() + " testdata";
    }

    void assertExport(Path output) throws Exception {
      if (this == EXPORTCSV || this == EXPORTCSVH) {
        assertEquals(
            this == EXPORTCSVH ? List.of("NUM", "42") : List.of("42"), Files.readAllLines(output));
      } else if (this == EXPORTDBF) {
        try (DBFReader reader = new DBFReader(output.toString())) {
          assertEquals(1, reader.getFieldCount());
          assertTrue(reader.hasNextRecord());
          assertEquals(42, ((Number) reader.nextRecord()[0]).intValue());
          assertFalse(reader.hasNextRecord());
        }
      } else if (this == EXPORTPARQUET) {
        assertEquals(
            "PAR1", new String(Files.readAllBytes(output), 0, 4, StandardCharsets.US_ASCII));
      } else if (this == EXPORTODS) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(output.toFile())) {
          assertTrue(zip.getEntry("content.xml") != null);
        }
      } else {
        try (InputStream input = Files.newInputStream(output);
            Workbook workbook = WorkbookFactory.create(input)) {
          assertEquals(1, workbook.getNumberOfSheets());
          assertEquals(1, workbook.getSheetAt(0).getLastRowNum());
          assertEquals(42, workbook.getSheetAt(0).getRow(1).getCell(0).getNumericCellValue());
        }
      }
    }
  }

  private static final class RecordingConsole extends SQLConsole implements AutoCloseable {
    private int prompts;
    private int answer = JOptionPane.NO_OPTION;
    private String message;
    private String resultMessage;

    RecordingConsole(NodusProject project) {
      super(project, false);
    }

    boolean direct(String command) {
      getSqlCommandArea().setText(command);
      return execute(false);
    }

    @Override
    void displayMessageInResult(String head, String text) {
      resultMessage = text;
      super.displayMessageInResult(head, text);
    }

    @Override
    protected int showOverwriteDialog(String text) {
      assertTrue(SwingUtilities.isEventDispatchThread());
      prompts++;
      message = text;
      return answer;
    }

    @Override
    public void close() {
      windowClosing(null);
    }
  }
}
