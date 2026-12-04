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

import edu.uclouvain.core.nodus.database.csv.CsvOptions;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Vector;

/** Script parsing and text-file storage for the SQL console. */
final class SQLConsoleScript {
  private static final String NL = System.lineSeparator();

  private SQLConsoleScript() {}

  /** Keeps batch information even when variable definitions leave only one executable command. */
  static final class ParsedSQLCommands {
    final Vector<String> commands;
    final boolean multipleCommands;

    final boolean batchFile;

    private ParsedSQLCommands(
        Vector<String> commands, boolean multipleCommands, boolean batchFile) {
      this.commands = commands;
      this.multipleCommands = multipleCommands;
      this.batchFile = batchFile;
    }
  }

  /** Returns true if the statement is exactly the given command, ignoring case and edge spaces. */
  static boolean isCommand(String sqlStmt, String command) {
    return sqlStmt != null && sqlStmt.trim().equalsIgnoreCase(command);
  }

  /**
   * Returns true if the statement starts with the given command followed by a whitespace boundary.
   */
  static boolean startsWithCommand(String sqlStmt, String command) {
    if (sqlStmt == null) {
      return false;
    }

    String trimmed = sqlStmt.trim();
    int commandLength = command.length();
    if (!trimmed.regionMatches(true, 0, command, 0, commandLength)) {
      return false;
    }

    return trimmed.length() == commandLength
        || Character.isWhitespace(trimmed.charAt(commandLength));
  }

  /** Decodes a single import/export basename, keeping whitespace inside identifier quotes. */
  static String tableArgument(String sqlStmt, String command) {
    if (!startsWithCommand(sqlStmt, command)) {
      throw new IllegalArgumentException("Expected " + command + " followed by a table name");
    }
    String argument = sqlStmt.trim().substring(command.length()).trim();
    if (argument.isEmpty()) {
      return argument;
    }
    char quote = argument.charAt(0);
    if (!isArgumentQuote(quote)) {
      // Preserve the historical form in which the whole remainder is an unquoted basename.
      return argument;
    }
    StringBuilder name = new StringBuilder();
    for (int i = 1; i < argument.length(); i++) {
      char value = argument.charAt(i);
      if (value != quote) {
        name.append(value);
      } else if (i + 1 < argument.length() && argument.charAt(i + 1) == quote) {
        name.append(quote);
        i++;
      } else {
        if (!argument.substring(i + 1).isBlank()) {
          throw new IllegalArgumentException("Expected one table name after " + command);
        }
        return name.toString();
      }
    }
    throw new IllegalArgumentException("Unterminated quoted table name after " + command);
  }

  /**
   * Parses named CSV options without splitting historical unquoted basenames at ordinary spaces.
   */
  static CsvArguments csvArguments(String sqlStmt, String command) {
    if (!startsWithCommand(sqlStmt, command)) {
      throw new IllegalArgumentException("Expected " + command + " followed by a table name");
    }
    String argument = sqlStmt.trim().substring(command.length()).trim();
    if (argument.isEmpty()) {
      return new CsvArguments("", new CsvOptions());
    }
    int optionStart = -1;
    String table;
    if (isArgumentQuote(argument.charAt(0))) {
      CsvToken name = csvToken(argument, 0);
      table = name.value;
      optionStart = name.end;
      if (optionStart < argument.length()
          && !Character.isWhitespace(argument.charAt(optionStart))) {
        throw new IllegalArgumentException("Expected whitespace after the CSV basename");
      }
    } else {
      int offset = 0;
      boolean first = true;
      while (offset < argument.length()) {
        CsvToken token = csvToken(argument, offset);
        if (!first && !token.quoted && csvOption(token.value)) {
          optionStart = token.start;
          break;
        }
        first = false;
        offset = token.end;
        while (offset < argument.length() && Character.isWhitespace(argument.charAt(offset))) {
          offset++;
        }
      }
      if (optionStart < 0) {
        return new CsvArguments(tableArgument(sqlStmt, command), new CsvOptions());
      }
      table = argument.substring(0, optionStart).trim();
    }
    String encoding = null;
    char delimiter = ',';
    boolean automatic = false;
    boolean encodingSeen = false;
    boolean delimiterSeen = false;
    int offset = optionStart;
    while (offset < argument.length()) {
      while (offset < argument.length() && Character.isWhitespace(argument.charAt(offset))) {
        offset++;
      }
      if (offset == argument.length()) {
        break;
      }
      CsvToken option = csvToken(argument, offset);
      if (option.quoted || !csvOption(option.value)) {
        throw new IllegalArgumentException("Unknown CSV option: " + option.value);
      }
      offset = option.end;
      while (offset < argument.length() && Character.isWhitespace(argument.charAt(offset))) {
        offset++;
      }
      if (offset == argument.length()) {
        throw new IllegalArgumentException("Expected a value after " + option.value);
      }
      CsvToken value = csvToken(argument, offset);
      if (!value.quoted && csvOption(value.value)) {
        throw new IllegalArgumentException("Expected a value after " + option.value);
      }
      offset = value.end;
      if (offset < argument.length() && !Character.isWhitespace(argument.charAt(offset))) {
        throw new IllegalArgumentException("Expected whitespace after the CSV option value");
      }
      if (option.value.equalsIgnoreCase("ENCODING")) {
        if (encodingSeen) {
          throw new IllegalArgumentException("Duplicate CSV ENCODING option");
        }
        encodingSeen = true;
        encoding = value.value;
      } else {
        if (delimiterSeen) {
          throw new IllegalArgumentException("Duplicate CSV DELIMITER option");
        }
        delimiterSeen = true;
        if (!value.quoted && value.value.equalsIgnoreCase("AUTO")) {
          if (!command.regionMatches(true, 0, "IMPORT", 0, 6)) {
            throw new IllegalArgumentException("DELIMITER AUTO is only valid for CSV imports");
          }
          automatic = true;
        } else if (!value.quoted && value.value.equalsIgnoreCase("TAB")) {
          delimiter = '\t';
        } else if (value.quoted && value.value.length() == 1) {
          delimiter = value.value.charAt(0);
        } else {
          throw new IllegalArgumentException(
              "CSV DELIMITER requires a quoted character, TAB or AUTO");
        }
      }
    }
    return new CsvArguments(table, new CsvOptions(encoding, delimiter, automatic));
  }

  private static boolean csvOption(String text) {
    return text.equalsIgnoreCase("ENCODING") || text.equalsIgnoreCase("DELIMITER");
  }

  private static boolean isArgumentQuote(char value) {
    return value == '"' || value == '`' || value == '\'';
  }

  private static CsvToken csvToken(String text, int start) {
    char quote = text.charAt(start);
    if (!isArgumentQuote(quote)) {
      int end = start;
      while (end < text.length() && !Character.isWhitespace(text.charAt(end))) {
        end++;
      }
      return new CsvToken(text.substring(start, end), start, end, false);
    }
    StringBuilder value = new StringBuilder();
    for (int i = start + 1; i < text.length(); i++) {
      char next = text.charAt(i);
      if (next != quote) {
        value.append(next);
      } else if (i + 1 < text.length() && text.charAt(i + 1) == quote) {
        value.append(quote);
        i++;
      } else {
        return new CsvToken(value.toString(), start, i + 1, true);
      }
    }
    throw new IllegalArgumentException("Unterminated quoted CSV argument");
  }

  /** One CSV command's existing basename and validated optional format. */
  static final class CsvArguments {
    final String table;
    final CsvOptions options;

    CsvArguments(String table, CsvOptions options) {
      this.table = table;
      this.options = options;
    }
  }

  private static final class CsvToken {
    final String value;
    final int start;
    final int end;
    final boolean quoted;

    CsvToken(String value, int start, int end, boolean quoted) {
      this.value = value;
      this.start = start;
      this.end = end;
      this.quoted = quoted;
    }
  }

  /**
   * Reads a SQL batch file.
   *
   * @param file String
   * @return String
   */
  static String readFile(String file) {
    try {
      return Files.readString(Path.of(file), Charset.defaultCharset());
    } catch (IOException e) {
      return e.getMessage();
    }
  }

  /**
   * Writes an SQL batch file or an output text file.
   *
   * @param file String
   * @param text String
   */
  static void writeFile(String file, String text) {
    try (FileWriter write = new FileWriter(file)) {
      write.write(text);
    } catch (IOException e) {
      e.printStackTrace();
    }
  }

  /**
   * Splits commands at unquoted semicolons and retains the final command with or without a
   * delimiter. Nodus's existing textual variable substitutions are applied afterwards.
   *
   * @throws IllegalArgumentException if a quote or block comment is not closed
   */
  static ParsedSQLCommands parseSQLCommands(String sqlCommand) {
    return parseSQLCommands(sqlCommand, Syntax.STANDARD);
  }

  static ParsedSQLCommands parseSQLCommands(String sqlCommand, Syntax syntax) {
    final CommandScanner scanner = new CommandScanner(sqlCommand, syntax, false);
    scanner.scan();
    if (!scanner.delimited) {
      return new ParsedSQLCommands(scanner.commands, false, false);
    }
    final Vector<String> parsedCommands = new Vector<>();
    final Map<String, String> variables = new TreeMap<>();
    for (String command : scanner.commands) {
      String currentCommand = command;
      // Keep textual @@ substitutions compatible with existing scripts, including their spacing.
      if (currentCommand.startsWith("@@")) {
        final int idx = currentCommand.indexOf(":=");
        if (idx != -1) {
          variables.put(currentCommand.substring(0, idx).trim(), currentCommand.substring(idx + 2));
          continue;
        }
      }
      final List<String> varNames = new ArrayList<>(variables.keySet());
      varNames.sort(
          (first, second) -> {
            final int byLength = Integer.compare(second.length(), first.length());
            return byLength == 0 ? first.compareTo(second) : byLength;
          });
      for (String varName : varNames) {
        currentCommand = currentCommand.replace(varName, variables.get(varName) + " ");
      }
      parsedCommands.add(currentCommand);
    }
    return new ParsedSQLCommands(parsedCommands, scanner.commands.size() > 1, scanner.delimited);
  }

  /** Places array-element separators on their own lines, beyond any trailing line comment. */
  static String joinCommands(String[] commands) {
    final StringBuilder text = new StringBuilder();
    for (String command : commands) {
      text.append(command.trim()).append(NL).append(';').append(NL);
    }
    return text.toString();
  }

  /** A single insertion in the original editor text. */
  static final class HistoryInsertion {
    final int offset;
    final String text;

    HistoryInsertion(int offset, String text) {
      this.offset = offset;
      this.text = text;
    }
  }

  /** Returns an insertion for scripts, or null when recall should replace a standalone command. */
  static HistoryInsertion historyInsertion(
      String script, int caret, boolean namedScript, String command) {
    return historyInsertion(script, caret, namedScript, command, Syntax.STANDARD);
  }

  static HistoryInsertion historyInsertion(
      String script, int caret, boolean namedScript, String command, Syntax syntax) {
    SourcePosition position = new SourcePosition(script, caret);
    CommandScanner existing = new CommandScanner(script, syntax, false);
    try {
      existing.scan(position);
    } catch (IllegalArgumentException ex) {
      if (namedScript || existing.delimited) {
        throw ex;
      }
      return null;
    }
    if (!namedScript && !existing.delimited) {
      return null;
    }

    String recalled = command.strip();
    CommandScanner selected = new CommandScanner(recalled, syntax, false);
    selected.scan();

    StringBuilder insertion = new StringBuilder();
    int offset = position.offset;
    if (existing.undelimitedCommand && offset > position.statementStart) {
      offset = script.length();
      appendDelimiter(insertion, existing.endsInLineComment);
    }
    if (insertion.length() > 0
        || offset > 0 && !CommandScanner.lineBreak(script.charAt(offset - 1))) {
      insertion.append('\n');
    }
    insertion.append(recalled);
    if (selected.undelimitedCommand) {
      appendDelimiter(insertion, selected.endsInLineComment);
    }
    if (offset == script.length() || !CommandScanner.lineBreak(script.charAt(offset))) {
      insertion.append('\n');
    }
    return new HistoryInsertion(offset, insertion.toString());
  }

  private static void appendDelimiter(StringBuilder insertion, boolean afterLineComment) {
    if (afterLineComment) {
      insertion.append('\n');
    }
    insertion.append(';');
  }

  /** Tracks caret boundaries in the source without changing the execution parser's output. */
  private static final class SourcePosition {
    private final String text;
    private int offset;
    private int statementStart = -1;
    private int lastStatementEnd = -1;

    SourcePosition(String text, int offset) {
      this.text = text;
      this.offset = offset;
    }

    void token(int start) {
      if (statementStart < 0) {
        statementStart = start;
      }
    }

    void delimiter(int end) {
      if (statementStart >= 0 && offset > statementStart && offset < end) {
        offset = end;
      }
      statementStart = -1;
      lastStatementEnd = end;
    }

    void comment(int start, int end) {
      if (offset > start && offset < end) {
        offset = end;
      } else if (lastStatementEnd >= 0 && offset >= lastStatementEnd && offset <= start) {
        // Keep an inline comment with the terminated statement before it.
        for (int i = lastStatementEnd; i < start; i++) {
          char value = text.charAt(i);
          if (!Character.isWhitespace(value) || CommandScanner.lineBreak(value)) {
            return;
          }
        }
        offset = end;
        lastStatementEnd = end;
      }
    }
  }

  /** String and comment rules for the current database session. */
  static final class Syntax {
    static final Syntax STANDARD = new Syntax(false, false, false, false);
    final boolean mysql;
    final boolean postgres;
    final boolean escapeOrdinaryStrings;
    final boolean escapeDoubleQuotedStrings;

    Syntax(
        boolean mysql, boolean postgres, boolean escapeOrdinaryStrings,
        boolean escapeDoubleQuotedStrings) {
      this.mysql = mysql;
      this.postgres = postgres;
      this.escapeOrdinaryStrings = escapeOrdinaryStrings;
      this.escapeDoubleQuotedStrings = escapeDoubleQuotedStrings;
    }
  }

  /** Exposes SQL inside native comments to the layer guards without changing execution text. */
  static String sqlForLayerChecks(String sql, Syntax syntax) {
    if (!syntax.mysql || !sql.contains("/*")) {
      return sql;
    }
    CommandScanner scanner = new CommandScanner(sql, syntax, true);
    scanner.scan();
    return scanner.commands.isEmpty() ? "" : scanner.commands.firstElement();
  }

  /** A lexical scanner; statement syntax and execution remain the database's responsibility. */
  private static final class CommandScanner {
    private final String text;
    private final Syntax syntax;
    private final boolean expandExecutableComments;
    private final Vector<String> commands = new Vector<>();
    private final StringBuilder current = new StringBuilder();
    private boolean delimited;
    private boolean undelimitedCommand;
    private boolean endsInLineComment;

    CommandScanner(String text, Syntax syntax, boolean expandExecutableComments) {
      this.text = text;
      this.syntax = syntax;
      this.expandExecutableComments = expandExecutableComments;
    }

    void scan() {
      scan(null);
    }

    void scan(SourcePosition position) {
      char quote = 0;
      boolean escaped = false;
      int quoteStart = 0;
      String dollarQuote = null;
      int blockDepth = 0;
      int blockStart = 0;
      boolean lineComment = false;
      int lineCommentStart = 0;
      boolean lineStart = true;
      for (int index = 0; index < text.length(); index++) {
        final char value = text.charAt(index);
        final char next = index + 1 < text.length() ? text.charAt(index + 1) : 0;
        // Keep legacy full-line # comments without stripping PostgreSQL's inline # operators.
        final boolean hashComment = value == '#' && (lineStart || syntax.mysql);
        if (lineBreak(value)) {
          lineStart = true;
        } else if (!Character.isWhitespace(value)
            && !lineComment
            && blockDepth == 0
            && !(quote == 0 && dollarQuote == null && value == '/' && next == '*')) {
          lineStart = false;
        }
        if (lineComment) {
          if (lineBreak(value)) {
            lineComment = false;
            separate();
            if (position != null) {
              position.comment(lineCommentStart, index);
            }
          }
        } else if (blockDepth > 0) {
          if (!syntax.mysql && value == '/' && next == '*') {
            blockDepth++;
            index++;
          } else if (value == '*' && next == '/') {
            blockDepth--;
            index++;
            if (position != null && blockDepth == 0) {
              position.comment(blockStart, index + 1);
            }
          }
        } else if (dollarQuote != null) {
          if (text.startsWith(dollarQuote, index)) {
            current.append(dollarQuote);
            index += dollarQuote.length() - 1;
            dollarQuote = null;
          } else {
            current.append(value);
          }
        } else if (quote != 0) {
          current.append(value);
          if (value == '\\' && escaped && index + 1 < text.length()) {
            current.append(next);
            index++;
          } else if (value == quote) {
            if (next == quote) {
              current.append(next);
              index++;
            } else {
              quote = 0;
            }
          }
        } else if (value == '\'' || value == '"' || value == '`') {
          if (position != null) {
            position.token(index);
          }
          quote = value;
          escaped = value == '\'' && (syntax.escapeOrdinaryStrings || postgresEscapePrefix(index))
              || value == '"' && syntax.escapeDoubleQuotedStrings;
          quoteStart = index;
          current.append(value);
        } else if (value == '/' && next == '*') {
          int marker = nativeCommentMarker(index);
          if (marker != 0) {
            int end = text.indexOf("*/", index + marker);
            if (end < 0) {
              throw new IllegalArgumentException(
                  "Unterminated SQL block comment at character " + (index + 1));
            }
            separate();
            if (expandExecutableComments) {
              if (text.charAt(index + 2) != '+') {
                String body = text.substring(index + marker, end)
                    .replaceFirst("^\\d{5,6}(?!\\d)", "").strip();
                CommandScanner normalized = new CommandScanner(body, syntax, false);
                try {
                  normalized.scan();
                  current.append(String.join(";", normalized.commands));
                } catch (IllegalArgumentException partial) {
                  // A conditional fragment can be part of a larger statement.
                  current.append(body);
                }
              }
            } else {
              if (position != null) {
                position.token(index);
              }
              current.append(text, index, end + 2);
            }
            separate();
            index = end + 1;
            continue;
          }
          blockDepth = 1;
          blockStart = index;
          separate();
          index++;
        } else if (value == '-' && next == '-' && dashComment(index) || hashComment) {
          lineComment = true;
          lineCommentStart = index;
          separate();
          if (value == '-') {
            index++;
          }
        } else if (Character.isWhitespace(value) || value == '\u0085') { // Unicode newline
          separate();
        } else if (value == ';') {
          addCommand();
          delimited = true;
          if (position != null) {
            position.delimiter(index + 1);
          }
        } else {
          if (position != null) {
            position.token(index);
          }
          final String delimiter = syntax.mysql ? null : dollarDelimiter(index);
          if (delimiter != null) {
            dollarQuote = delimiter;
            quoteStart = index;
            current.append(delimiter);
            index += delimiter.length() - 1;
          } else {
            current.append(value);
          }
        }
      }
      if (quote != 0 || dollarQuote != null) {
        throw new IllegalArgumentException(
            "Unterminated SQL quote at character " + (quoteStart + 1));
      }
      if (blockDepth != 0) {
        throw new IllegalArgumentException(
            "Unterminated SQL block comment at character " + (blockStart + 1));
      }
      endsInLineComment = lineComment;
      if (position != null && lineComment) {
        position.comment(lineCommentStart, text.length());
      }
      undelimitedCommand = addCommand();
    }

    private boolean postgresEscapePrefix(int index) {
      if (!syntax.postgres || index == 0) {
        return false;
      }
      char prefix = text.charAt(index - 1);
      return (prefix == 'e' || prefix == 'E')
          && (index == 1 || !identifierPart(text.charAt(index - 2)));
    }

    private boolean dashComment(int index) {
      return !syntax.mysql || index + 2 == text.length()
          || Character.isWhitespace(text.charAt(index + 2))
          || Character.isISOControl(text.charAt(index + 2));
    }

    private int nativeCommentMarker(int index) {
      if (syntax.mysql) {
        if (text.startsWith("/*!", index) || text.startsWith("/*+", index)) {
          return 3;
        }
        if (text.startsWith("/*M!", index)) {
          return 4;
        }
      }
      return 0;
    }

    private void separate() {
      if (current.length() > 0 && current.charAt(current.length() - 1) != ' ') {
        current.append(' ');
      }
    }

    private static boolean lineBreak(char value) {
      return value == '\r'
          || value == '\n'
          || value == '\u000B'
          || value == '\f'
          || value == '\u0085'
          || value == '\u2028'
          || value == '\u2029'; // Unicode newlines
    }

    private boolean addCommand() {
      final String command = current.toString().trim();
      current.setLength(0);
      if (!command.isEmpty()) {
        commands.add(command);
        return true;
      }
      return false;
    }

    /** Dollar quoting starts at a token boundary; dollar signs inside identifiers are ordinary. */
    private String dollarDelimiter(int index) {
      if (text.charAt(index) != '$' || index > 0 && identifierPart(text.charAt(index - 1))) {
        return null;
      }
      for (int end = index + 1; end < text.length(); end++) {
        final char value = text.charAt(end);
        if (value == '$') {
          return text.substring(index, end + 1);
        }
        if (value != '_'
            && !Character.isLetter(value)
            && (end == index + 1 || !Character.isDigit(value))) {
          return null;
        }
      }
      return null;
    }

    private static boolean identifierPart(char value) {
      return Character.isLetterOrDigit(value) || value == '_' || value == '$';
    }
  }
}
