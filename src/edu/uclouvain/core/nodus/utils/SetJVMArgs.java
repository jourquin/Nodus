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

package edu.uclouvain.core.nodus.utils;

import java.awt.GraphicsEnvironment;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringWriter;
import java.lang.management.ManagementFactory;
import java.nio.charset.Charset;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.io.FileUtils;

/**
 * This utility is called in order to set reasonable heap settings in
 * a "jvmargs.sh" or "jvmargs.bat" file if it doesn't exist yet.
 *
 * <p>On a 64-bit JVM, the default heap limit is 45% of available RAM, evaluated by HotSpot at
 * launch. Java selects the initial heap size. The former 32-bit limit is retained.
 *
 * <p>Since Nodus 8.1, the additional -Dfile.encoding=UTF8 flag is set.
 *
 * <p>Since Nodus 8.4, version-dependent JVM flags are set dynamically in the generated JVM
 * arguments file.
 *
 * <p>Since Nodus 9.0, legacy single-assignment files are upgraded while preserving custom
 * arguments.
 *
 * <p>Since Nodus 8.1 Build 20220103, the Times font is also installed on Mac OS Monterey machines
 * if needed.
 *
 * @author Bart Jourquin
 */
public class SetJVMArgs {

  /** Number of bytes in one mebibyte. */
  public static final long MIB = 1024L * 1024;
  /** Percentage of available memory used to size the automatic heap limit. */
  public static final double AUTOMATIC_PERCENTAGE = 45.0;
  private static final String AUTOMATIC_ARGUMENT = "-XX:MaxRAMPercentage=45.0";
  /** Treat quoted values as part of their argument, not as independent JVM options. */
  private static final Pattern JVM_ARGUMENT = Pattern.compile("(?:[^\\s\"']+|\"[^\"]*\"|'[^']*')+");

  /**
   * Entry point.
   *
   * @param args Not used
   */
  public static void main(String[] args) {
    new SetJVMArgs();
  }

  /** Sets the default heap values in the launcher script. */
  public SetJVMArgs() {

    Path script = getScriptPath();
    try {
      if (!Files.exists(script) && !Files.isSymbolicLink(script)) {
        // Get the heap settings and add UTF-8 encoding flag
        String parameters = automaticHeapArguments() + " -Dfile.encoding=UTF-8";
        createScript(script, parameters, isRunningOnWindows());
      } else {
        upgradeLegacyScript(script, isRunningOnWindows());
        migrateDefaultHeap(script, isRunningOnWindows(), getTotalMemory(), is32Bit());
      }
    } catch (IOException e) {
      e.printStackTrace();
    }

    // Install the Times font if needed
    installTimesFontIfNeeded();
  }

  /**
   * Upgrades legacy single assignments and the previous generated shell format. Custom multi-line
   * scripts are left alone because they may contain user-defined logic. The first backup is never
   * overwritten.
   *
   * @param scriptFile The existing JVM arguments file.
   * @param windows Whether this is a Windows batch file.
   * @throws IOException If reading, backing up or writing the script fails.
   */
  static void upgradeLegacyScript(Path scriptFile, boolean windows) throws IOException {
    if (Files.isSymbolicLink(scriptFile)) {
      return;
    }
    String script = Files.readString(scriptFile, Charset.defaultCharset()).strip();
    String assignment =
        windows
            ? "(?i)@?set[ \\t]+(?:\"JVMARGS=([^\\r\\n]*)\"|JVMARGS=([^\\r\\n]*))"
            : "(?:export[ \\t]+)?JVMARGS=\"([^\\r\\n]*)\"";
    Matcher match = Pattern.compile(assignment).matcher(script);
    if (!match.matches()) {
      if (!windows) {
        Matcher firstLine = Pattern.compile("JVMARGS=\"([^\\r\\n]*)\"\\r?\\n").matcher(script);
        if (firstLine.lookingAt()) {
          String parameters = firstLine.group(1);
          String previous = renderScript(parameters, false, false).strip();
          if (script.replace("\r\n", "\n").equals(previous.replace("\r\n", "\n"))) {
            backupAndCreateScript(scriptFile, parameters, false);
          }
        }
      }
      return;
    }
    String parameters = match.group(1);
    if (parameters == null) {
      parameters = match.group(2);
    }
    // Do not reinterpret shell commands or user-defined variable expansion as static arguments.
    if (parameters.matches(".*[;&|<>`$%].*")) {
      return;
    }

    Matcher arguments = JVM_ARGUMENT.matcher(parameters);
    StringBuffer updated = new StringBuffer();
    boolean changed = false;
    while (arguments.find()) {
      if (arguments.group().matches("--illegal-access=(deny|permit|warn|debug)")) {
        arguments.appendReplacement(updated, "");
        changed = true;
      }
    }
    if (!changed) {
      return;
    }
    arguments.appendTail(updated);

    backupAndCreateScript(scriptFile, updated.toString().strip(), windows);
  }

  /** Preserves the first backup before upgrading a recognized generated arguments file. */
  private static void backupAndCreateScript(Path scriptFile, String parameters, boolean windows)
      throws IOException {
    Path backup = scriptFile.resolveSibling(scriptFile.getFileName() + ".bak");
    if (!Files.exists(backup)) {
      Files.copy(scriptFile, backup);
    }
    Path staged =
        Files.createTempFile(scriptFile.toAbsolutePath().getParent(), ".jvmargs-", ".tmp");
    try {
      createScript(staged, parameters, windows);
      try {
        Files.setPosixFilePermissions(staged, Files.getPosixFilePermissions(scriptFile));
      } catch (UnsupportedOperationException ignored) {
        // Windows does not support POSIX permissions.
      }
      try {
        Files.move(staged, scriptFile, StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException ignored) {
        Files.move(staged, scriptFile, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(staged);
    }
  }

  private static boolean is32Bit() {
    return "32".equals(System.getProperty("sun.arch.data.model"));
  }

  private static String automaticHeapArguments() {
    return is32Bit() ? "-Xmx" + automaticHeapMiB() + "m" : AUTOMATIC_ARGUMENT;
  }

  /**
   * Estimates the automatic heap limit before JVM ergonomic adjustments.
   *
   * @return estimated maximum heap size in MiB
   */
  public static long automaticHeapMiB() {
    return automaticHeapMiB(getTotalMemory(), is32Bit());
  }

  static long automaticHeapMiB(long memory, boolean arch32) {
    long limit = (long) (memory * AUTOMATIC_PERCENTAGE / 100) / MIB;
    return arch32 ? Math.min(limit, 1433) : limit;
  }

  /** Migrates a recognized historical default while retaining all unrelated JVM arguments. */
  static void migrateDefaultHeap(Path script, boolean windows, long memory, boolean arch32)
      throws IOException {
    if (arch32) {
      return;
    }
    String parameters = editableArguments(script, windows);
    if (parameters == null) {
      return;
    }
    List<String> heap = heapArguments(parameters);
    long oldMax = Math.min(memory / 2 / MIB, 6144);
    List<String> oldDefault = new ArrayList<>();
    oldDefault.add("-Xmx" + oldMax + "m");
    if (memory >= 4096 * MIB) {
      oldDefault.add("-Xms2048m");
    }
    // The capped default also occurs in installations copied from a larger computer.
    // On small machines a lone -Xmx may equally be a hand-picked maximum. Keep it editable.
    if ((oldDefault.size() == 2 && heap.equals(oldDefault))
        || heap.equals(List.of("-Xmx6144m", "-Xms2048m"))) {
      backupAndCreateScript(script, replaceHeapArguments(parameters, AUTOMATIC_ARGUMENT), windows);
    }
  }

  /** Returns a launcher's editable arguments, or null for a script containing custom logic. */
  private static String editableArguments(Path script, boolean windows) throws IOException {
    if (Files.isSymbolicLink(script) || !Files.isRegularFile(script)) {
      return null;
    }
    String contents = Files.readString(script, Charset.defaultCharset()).strip();
    String firstLine = contents.lines().findFirst().orElse("");
    String assignment = windows
        ? "(?i)@?set[ \\t]+(?:\"JVMARGS=([^\\r\\n]*)\"|JVMARGS=([^\\r\\n]*))"
        : "(?:export[ \\t]+)?JVMARGS=\"([^\\r\\n]*)\"";
    Matcher match = Pattern.compile(assignment).matcher(firstLine);
    if (!match.matches()) {
      return null;
    }
    String parameters = match.group(1) != null ? match.group(1) : match.group(2);
    if (parameters.matches(".*[;&|<>`$%].*")) {
      return null;
    }
    String normalized = contents.replace("\r\n", "\n");
    if (!contents.equals(firstLine)
        && !normalized.equals(renderScript(parameters, windows, true).strip().replace("\r\n", "\n"))
        && !normalized.equals(
            renderScript(parameters, windows, false).strip().replace("\r\n", "\n"))) {
      return null;
    }
    // Argument files and flag files can contain additional heap options invisible to this editor.
    Matcher arguments = JVM_ARGUMENT.matcher(parameters);
    int end = 0;
    while (arguments.find()) {
      String argument = unquoteArgument(arguments.group());
      if (!parameters.substring(end, arguments.start()).isBlank()
          || argument.startsWith("@") || argument.startsWith("-XX:Flags=")) {
        return null;
      }
      end = arguments.end();
    }
    return parameters.substring(end).isBlank() ? parameters : null;
  }

  private static boolean isHeapArgument(String argument) {
    argument = unquoteArgument(argument);
    return argument.startsWith("-Xmx") || argument.startsWith("-Xms")
        || argument.matches(
            "-XX:(?:MaxHeapSize|MinHeapSize|InitialHeapSize|SoftMaxHeapSize|MaxRAM|"
                + "MaxRAMPercentage|MinRAMPercentage|InitialRAMPercentage|"
                + "MaxRAMFraction|MinRAMFraction|InitialRAMFraction)=.+");
  }

  private static String unquoteArgument(String argument) {
    if (argument.length() >= 2 && ((argument.startsWith("\"") && argument.endsWith("\""))
        || (argument.startsWith("'") && argument.endsWith("'")))) {
      return argument.substring(1, argument.length() - 1);
    }
    return argument;
  }

  private static List<String> heapArguments(String parameters) {
    List<String> heap = new ArrayList<>();
    Matcher matcher = JVM_ARGUMENT.matcher(parameters);
    while (matcher.find()) {
      if (isHeapArgument(matcher.group())) {
        heap.add(matcher.group());
      }
    }
    return heap;
  }

  private static String replaceHeapArguments(String parameters, String replacement) {
    Matcher matcher = JVM_ARGUMENT.matcher(parameters);
    StringBuffer updated = new StringBuffer();
    while (matcher.find()) {
      if (isHeapArgument(matcher.group())) {
        matcher.appendReplacement(updated, "");
      }
    }
    matcher.appendTail(updated);
    return (replacement + " " + updated.toString().strip()).strip();
  }

  /**
   * Heap settings for the next launch.
   *
   * @param editable whether Nodus can update the launcher settings
   * @param automatic whether the launcher selects the maximum automatically
   * @param maximumMiB configured or estimated heap limit in MiB
   */
  public record HeapSettings(boolean editable, boolean automatic, long maximumMiB) {}

  /**
   * Reads the current launcher heap settings.
   *
   * @return heap settings for the next launch
   * @throws IOException if the launcher configuration cannot be read
   */
  public static HeapSettings readHeapSettings() throws IOException {
    return readHeapSettings(getScriptPath(), isRunningOnWindows());
  }

  static HeapSettings readHeapSettings(Path script, boolean windows) throws IOException {
    long runningMiB = Runtime.getRuntime().maxMemory() / MIB;
    if (!Files.exists(script) && !Files.isSymbolicLink(script)) {
      return new HeapSettings(true, false, runningMiB);
    }
    String arguments = editableArguments(script, windows);
    if (arguments == null) {
      return new HeapSettings(false, false, runningMiB);
    }
    List<String> heap = heapArguments(arguments);
    if (heap.equals(List.of(automaticHeapArguments()))) {
      return new HeapSettings(true, true, automaticHeapMiB());
    }
    long maximum = -1;
    long sizingRam = getTotalMemory() / MIB;
    double percentage = -1;
    for (String token : heap) {
      String argument = unquoteArgument(token);
      if (argument.startsWith("-Xmx") || argument.startsWith("-XX:MaxHeapSize=")) {
        String size =
            argument.substring(argument.startsWith("-Xmx") ? 4 : "-XX:MaxHeapSize=".length());
        try {
          maximum = parseHeapMiB(size);
        } catch (IllegalArgumentException ignored) {
          // Use the effective running heap when a custom value cannot be represented in MiB.
        }
      } else if (argument.startsWith("-XX:MaxRAMPercentage=")) {
        try {
          percentage = Double.parseDouble(argument.substring("-XX:MaxRAMPercentage=".length()));
        } catch (NumberFormatException ignored) {
          // Retain the running maximum for an unsupported value.
        }
      } else if (argument.startsWith("-XX:MaxRAM=")) {
        try {
          sizingRam = parseHeapMiB(argument.substring("-XX:MaxRAM=".length()));
        } catch (IllegalArgumentException ignored) {
          // Retain the detected RAM for an unsupported value.
        }
      }
    }
    if (maximum < 0) {
      maximum = percentage > 0 && percentage <= 100
          ? (long) (sizingRam * percentage / 100) : runningMiB;
    }
    return new HeapSettings(true, false, maximum);
  }

  private static long parseHeapMiB(String value) {
    String size = value.toLowerCase(Locale.ROOT);
    long multiplier = 1;
    if (size.endsWith("g")) {
      multiplier = 1024 * MIB;
    } else if (size.endsWith("m")) {
      multiplier = MIB;
    } else if (size.endsWith("k")) {
      multiplier = 1024;
    }
    try {
      if (multiplier != 1) {
        size = size.substring(0, size.length() - 1);
      }
      return Math.max(1, Math.multiplyExact(Long.parseLong(size), multiplier) / MIB);
    } catch (ArithmeticException | NumberFormatException failure) {
      throw new IllegalArgumentException("Invalid heap size", failure);
    }
  }

  /**
   * Changes the heap options for the next launch and preserves the other options and backup.
   *
   * @param automatic whether to use automatic sizing
   * @param maximumMiB custom heap limit in MiB, used when automatic sizing is off
   * @throws IOException if the launcher configuration cannot be updated
   */
  public static void writeHeapSettings(boolean automatic, long maximumMiB) throws IOException {
    writeHeapSettings(getScriptPath(), isRunningOnWindows(), automatic, maximumMiB);
  }

  static void writeHeapSettings(Path script, boolean windows, boolean automatic, long maximumMiB)
      throws IOException {
    if (!automatic && (maximumMiB < 128 || maximumMiB > Long.MAX_VALUE / MIB
        || (is32Bit() && maximumMiB > 1433))) {
      throw new IllegalArgumentException("Invalid maximum heap size (MiB)");
    }
    String replacement = automatic ? automaticHeapArguments() : "-Xmx" + maximumMiB + "m";
    if (!Files.exists(script) && !Files.isSymbolicLink(script)) {
      createScript(script, replacement + " -Dfile.encoding=UTF-8", windows);
      return;
    }
    String parameters = editableArguments(script, windows);
    if (parameters == null) {
      throw new IOException("Custom launcher script: " + script);
    }
    if (!heapArguments(parameters).equals(List.of(replacement))) {
      backupAndCreateScript(script, replaceHeapArguments(parameters, replacement), windows);
    }
  }

  /**
   * Returns the total amount of RAM of the computer system.
   *
   * @return The total amount of RAM as a long integer.
   */
  public static long getTotalMemory() {
    java.lang.management.OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();

    if (bean instanceof com.sun.management.OperatingSystemMXBean) {
      long memory = ((com.sun.management.OperatingSystemMXBean) bean).getTotalMemorySize();
      if (memory > 0) {
        return memory;
      }
    }

    return 4L * 1024 * 1024 * 1024;
  }

  /**
   * Returns the name of the file in which the JVMARGS environment variable is set.
   *
   * @return Full path and file name
   */
  public static Path getScriptPath() {
    // Get script file name
    String homeDir = System.getProperty("NODUS_HOME", ".");
    String scriptFileName = homeDir + File.separator + "jvmargs";

    if (isRunningOnWindows()) {
      scriptFileName += ".bat";
    } else {
      scriptFileName += ".sh";
    }
    return Path.of(scriptFileName).toAbsolutePath();
  }

  /**
   * Tests if running on Windows on not.
   *
   * @return True if Windows, false if Linux or macOS
   */
  private static boolean isRunningOnWindows() {
    String os = System.getProperty("os.name");
    if (os.startsWith("Windows")) {
      return true;
    } else {
      return false;
    }
  }

  /**
   * Creates the shell script with the defined heap values.
   *
   * @param scriptFile The path to the file to update
   * @param parameters The parameters passed to the JVM
   * @param windows Whether to write a Windows batch file
   * @throws IOException If writing the script fails
   */
  static void createScript(Path scriptFile, String parameters, boolean windows) throws IOException {
    Files.writeString(
        scriptFile, renderScript(parameters, windows, true), Charset.defaultCharset());
  }

  /** Renders the current script, or the previous format for conservative migration matching. */
  private static String renderScript(String parameters, boolean windows, boolean includeMacExport)
      throws IOException {
    StringWriter script = new StringWriter();
    try (BufferedWriter bufferedWriter = new BufferedWriter(script)) {

      if (windows) {
        bufferedWriter.write("set \"JVMARGS=" + parameters + "\"");
        bufferedWriter.newLine();
        bufferedWriter.write("set JAVA_FEATURE=0");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "for /f \"tokens=3\" %%v in ('java.exe -version 2^>^&1 ^| findstr /i"
                + " \"version\"') do set JAVA_VERSION=%%~v");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "for /f \"tokens=1 delims=.-\" %%v in (\"%JAVA_VERSION%\") do set"
                + " JAVA_FEATURE=%%v");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "if %JAVA_FEATURE% GEQ 9 if %JAVA_FEATURE% LEQ 16 set"
                + " \"JVMARGS=%JVMARGS% --illegal-access=deny\"");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "if %JAVA_FEATURE% GEQ 24 set \"JVMARGS=%JVMARGS%"
                + " --enable-native-access=ALL-UNNAMED\"");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "if %JAVA_FEATURE% GEQ 24 if %JAVA_FEATURE% LEQ 25 set"
                + " \"JVMARGS=%JVMARGS% --sun-misc-unsafe-memory-access=allow\"");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "if %JAVA_FEATURE% GEQ 26 set \"JVMARGS=%JVMARGS%"
                + " --sun-misc-unsafe-memory-access=warn\"");
      } else {
        bufferedWriter.write("JVMARGS=\"" + parameters + "\"");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "JAVA_FEATURE=$(java -version 2>&1 | sed -n 's/.*version"
                + " \"\\([0-9][0-9]*\\).*/\\1/p' | head -n 1)");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "if [ -n \"$JAVA_FEATURE\" ] && [ \"$JAVA_FEATURE\" -ge 9 ]"
                + " && [ \"$JAVA_FEATURE\" -le 16 ] 2>/dev/null; then");
        bufferedWriter.newLine();
        bufferedWriter.write("    JVMARGS=\"$JVMARGS --illegal-access=deny\"");
        bufferedWriter.newLine();
        bufferedWriter.write("fi");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "if [ -n \"$JAVA_FEATURE\" ] && [ \"$JAVA_FEATURE\" -ge 24 ]" + " 2>/dev/null; then");
        bufferedWriter.newLine();
        bufferedWriter.write("    JVMARGS=\"$JVMARGS --enable-native-access=ALL-UNNAMED\"");
        bufferedWriter.newLine();
        bufferedWriter.write("fi");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "if [ -n \"$JAVA_FEATURE\" ] && [ \"$JAVA_FEATURE\" -ge 24 ]"
                + " && [ \"$JAVA_FEATURE\" -le 25 ] 2>/dev/null; then");
        bufferedWriter.newLine();
        bufferedWriter.write("    JVMARGS=\"$JVMARGS --sun-misc-unsafe-memory-access=allow\"");
        bufferedWriter.newLine();
        bufferedWriter.write("fi");
        bufferedWriter.newLine();
        bufferedWriter.write(
            "if [ -n \"$JAVA_FEATURE\" ] && [ \"$JAVA_FEATURE\" -ge 26 ]" + " 2>/dev/null; then");
        bufferedWriter.newLine();
        bufferedWriter.write("    JVMARGS=\"$JVMARGS --sun-misc-unsafe-memory-access=warn\"");
        bufferedWriter.newLine();
        bufferedWriter.write("fi");
        if (includeMacExport) {
          bufferedWriter.newLine();
          bufferedWriter.write("if [ \"$(uname -s)\" = \"Darwin\" ]; then");
          bufferedWriter.newLine();
          bufferedWriter.write(
              "    JVMARGS=\"$JVMARGS --add-exports=java.desktop/com.apple.eawt=ALL-UNNAMED\"");
          bufferedWriter.newLine();
          bufferedWriter.write("fi");
          bufferedWriter.newLine();
        }
      }
    }
    return script.toString();
  }

  /** The Times font is not always installed on MacOS. */
  private void installTimesFontIfNeeded() {

    if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("mac")) {
      return;
    }

    // Test if the Times font is installed
    GraphicsEnvironment g = null;
    PrintStream originalErr = System.err;

    try (PrintStream devNull = new PrintStream("/dev/null")) {
      // Intercept the macOS/font warning message
      System.setErr(devNull);
      g = GraphicsEnvironment.getLocalGraphicsEnvironment();
    } catch (FileNotFoundException e) {
      // If /dev/null cannot be opened, try without redirecting System.err
      try {
        g = GraphicsEnvironment.getLocalGraphicsEnvironment();
      } catch (RuntimeException e2) {
        e2.printStackTrace();
        return;
      }
    } finally {
      System.setErr(originalErr);
    }

    if (g == null) {
      return;
    }

    boolean isInstalled = false;
    String[] fonts = g.getAvailableFontFamilyNames();

    for (String font : fonts) {
      if ("Times".equals(font)) {
        isInstalled = true;
        break;
      }
    }

    // Install if needed
    if (!isInstalled) {
      String userDir = System.getProperty("user.home");
      File fontDir = new File(userDir + "/Library/Fonts/");

      if (!fontDir.exists() && !fontDir.mkdirs()) {
        System.err.println("Could not create font directory: " + fontDir);
        return;
      }

      File source = new File("share/times.ttf");
      File dest = new File(fontDir, "times.ttf");

      try {
        FileUtils.copyFile(source, dest);
      } catch (IOException e) {
        e.printStackTrace();
      }
    }
  }
}
