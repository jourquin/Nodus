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

package edu.uclouvain.core.nodus.database.dbf;

import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.ShapeConstants;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.database.LayerFileSave;
import edu.uclouvain.core.nodus.database.ProjectFilesTools;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Exports a database table in a .dbf table.
 *
 * @author Bart Jourquin
 */
public class ExportDBF implements ShapeConstants {
  private static final int MAX_FIELD_NAME_BYTES = 10;
  private static final int MAX_TEXT_FIELD_BYTES = DBFDataType.CHARACTER.getMaxSize();

  /** Default constructor. */
  public ExportDBF() {}

  /**
   * Creates a .dbf table. The name of the file will be the name of the exported table. It will be
   * located in the Nodus project directory.
   *
   * @param connection the project connection
   * @param tableName The name of the table to export.
   * @param file staged destination DBF
   * @param charset output charset
   * @return A DBFWriter, or {@code null} on error.
   */
  private static DBFWriter createTable(
      Connection connection, String tableName, Path file, Charset charset) {
    DBFField[] field;
    int fieldNum = 0;

    try (ResultSet col = JDBCUtils.getExistingColumns(connection, tableName)) {
      List<String> names = new ArrayList<>();
      List<String> types = new ArrayList<>();
      List<Integer> sizes = new ArrayList<>();
      List<Integer> decimalDigits = new ArrayList<>();
      Map<String, Integer> numericColumns = new LinkedHashMap<>();

      while (col.next()) {
        String columnName = col.getString("COLUMN_NAME");
        String typeName = col.getString("TYPE_NAME").toUpperCase();
        int decimalDigit = col.getInt("DECIMAL_DIGITS");

        names.add(columnName);
        types.add(typeName);
        decimalDigits.add(decimalDigit);

        if (typeName.contains("CHAR")) {
          sizes.add(Math.min(col.getInt("COLUMN_SIZE"), MAX_TEXT_FIELD_BYTES));
        } else if (typeName.contains("DATE")) {
          sizes.add(8);
        } else {
          // Numeric metadata widths are unreliable; collect these columns for one query below.
          numericColumns.put(columnName, decimalDigit);
          sizes.add(0);
        }
      }

      if (names.isEmpty()) {
        return null;
      }

      Map<String, Integer> numericWidths =
          JDBCUtils.getNumWidths(connection, tableName, numericColumns);
      Set<String> usedNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
      for (String name : names) {
        if (DBFUtils.encodeText(name, charset).length <= MAX_FIELD_NAME_BYTES) {
          usedNames.add(name);
        }
      }
      field = new DBFField[names.size()];

      // Transform into dbf fields.
      for (int i = 0; i < names.size(); i++) {
        fieldNum = i;

        char columnType = 'N';
        if (types.get(i).contains("CHAR")) {
          columnType = 'C';
        } else if (types.get(i).contains("DATE")) {
          columnType = 'D';
        }

        int decimalDigit = 0;
        if (columnType == 'N') {
          decimalDigit = decimalDigits.get(i);
        }

        int width = columnType == 'N' ? numericWidths.get(names.get(i)) : sizes.get(i);
        String fieldName = dbfColumnName(names.get(i), usedNames, charset);
        field[i] = new DBFField(fieldName, columnType, width, decimalDigit);
      }

      return new DBFWriter(file.toString(), field, charset);

    } catch (Exception e) {
      System.out.println("Field " + fieldNum + ": " + e.toString());
      return null;
    }
  }

  /**
   * Creates the .dbf file from a DbfTableModel and saves it in the directory given as parameter.
   *
   * @param file staged destination DBF
   * @param model The DbfTableModel that contains the data to export.
   * @param charset output charset
   * @return A DBFWriter, or {@code null} on error.
   */
  private static DBFWriter createTable(Path file, DbfTableModel model, Charset charset) {
    DBFField[] field = new DBFField[model.getColumnCount()];

    try {
      for (int i = 0; i < model.getColumnCount(); i++) {
        byte byteType = model.getType(i);

        char charType = 'N';
        if (byteType == DBF_TYPE_CHARACTER.byteValue()) {
          charType = 'C';
        } else if (byteType == DBF_TYPE_DATE.byteValue()) {
          charType = 'D';
        }

        field[i] =
            new DBFField(
                model.getColumnName(i), charType, model.getLength(i), model.getDecimalCount(i));
      }

      return new DBFWriter(file.toString(), field, charset);
    } catch (Exception e) {
      System.out.println(e.toString());
      return null;
    }
  }

  /** Shortens long SQL column names and avoids collisions with existing DBF names. */
  private static String dbfColumnName(String name, Set<String> usedNames, Charset charset) {
    String candidate = namePrefix(name, MAX_FIELD_NAME_BYTES, charset);
    if (candidate.equals(name)) {
      return name;
    }
    for (int index = 1; !usedNames.add(candidate); index++) {
      String suffix = "_" + index;
      candidate = namePrefix(name, MAX_FIELD_NAME_BYTES - suffix.length(), charset) + suffix;
    }
    return candidate;
  }

  private static String namePrefix(String name, int bytes, Charset charset) {
    while (DBFUtils.encodeText(name, charset).length > bytes) {
      name = name.substring(0, name.offsetByCodePoints(name.length(), -1));
    }
    return name;
  }

  /**
   * Creates a temporary table with two fields: recno and num. This table will be used to ensure
   * that the export of the Esri linked DBF file is in the same order than the original one. This
   * will be done using the following sql statement:
   *
   * <p>"select table.* from table, tmp where table.num = tmp.num order by tmp.recno"
   *
   * <p>Returns true if the table was successfully created.
   *
   * @param path String
   * @param tableName String
   * @param jdbcConnection Connection
   * @param tmpTable String
   * @return boolean
   */
  private static boolean createTmpTable(
      String path, String tableName, Connection jdbcConnection, String tmpTable) {

    JDBCUtils.dropTable(tmpTable);

    try {
      String quotedTmpTable = JDBCUtils.getQuotedCompliantIdentifier(tmpTable);
      String sqlStmt =
          "CREATE TABLE "
              + quotedTmpTable
              + " ("
              + JDBCUtils.getQuotedCompliantIdentifier("recno")
              + " INTEGER, "
              + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM)
              + " NUMERIC(5,0))";

      try (Statement stmt = jdbcConnection.createStatement()) {
        stmt.execute(sqlStmt);
      }

      sqlStmt = "INSERT INTO " + quotedTmpTable + " VALUES(?, ?)";

      try (PreparedStatement ps = jdbcConnection.prepareStatement(sqlStmt);
          DBFReader dbfReader = DbfFiles.reader(Path.of(path, tableName + NodusC.TYPE_DBF), null)) {
        int n = 0;

        while (dbfReader.hasNextRecord()) {
          Object[] o = dbfReader.nextRecord();
          if (o == null) {
            continue;
          }
          ps.setInt(1, ++n);
          ps.setInt(2, Integer.parseInt(o[NodusC.DBF_IDX_NUM].toString()));
          ps.execute();
        }
      }

      return true;

    } catch (Exception ex) {
      ex.printStackTrace();
      return false;
    }
  }

  /**
   * This method exports the records of a table into a .dbf file. It is not to be used with Esri
   * shape files. Use exportEsriDbf instead.
   *
   * <p>Returns true if file was successfully exported.
   *
   * @param nodusProject NodusProject
   * @param tableName String
   * @return boolean
   */
  private static boolean exportDbf(NodusProject nodusProject, String tableName) {
    try {
      String sqlStmt = "SELECT * FROM "
          + JDBCUtils.getQuotedTableIdentifier(nodusProject.getMainJDBCConnection(), tableName);
      return exportQuery(nodusProject, tableName, sqlStmt);
    } catch (SQLException failure) {
      System.err.println(failure.toString());
      return false;
    }
  }

  /**
   * This method exports the records associated to an Esri shape file into a .dbf file. It ensures
   * that the records are saved in their original order, so that each record will remain associated
   * with its shape.
   *
   * @param nodusProject NodusProject
   * @param tableName String
   * @return boolean
   */
  private static boolean exportEsriDbf(NodusProject nodusProject, String tableName) {

    NodusEsriLayer layer = getLayerByTableName(nodusProject.getNodeLayers(), tableName);

    if (layer == null) {
      layer = getLayerByTableName(nodusProject.getLinkLayers(), tableName);
    }

    // If the table is not associated with a loaded layer.
    if (layer == null) {
      return exportGenericEsriDbf(nodusProject, tableName);
    }

    // Update the dbftableModel of the layer.
    if (!layer.updateDbfTableModel()) {
      return false;
    }

    // Write the dbf file.
    return ExportDBF.exportTable(nodusProject, tableName + NodusC.TYPE_DBF, layer.getModel());
  }

  /**
   * This method exports the records associated to an Esri shape file into a .dbf file. It ensures
   * that the records are saved in their original order, so that each record will remain associated
   * with its shape. This method is slow and should only be called by exportEsriDbf, because this
   * method uses another, faster, method for dbf tables that are associated to NodusEsriLayer.
   *
   * @param nodusProject NodusProject
   * @param tableName String
   * @return boolean
   */
  private static boolean exportGenericEsriDbf(NodusProject nodusProject, String tableName) {

    System.out.println("exportGenericEsriDbf ...");

    String tmp = JDBCUtils.getQuotedCompliantIdentifier("tmp");
    String path = nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH);

    if (!createTmpTable(path, tableName, nodusProject.getMainJDBCConnection(), "tmp")) {
      return false;
    }

    try {
      String table =
          JDBCUtils.getQuotedTableIdentifier(nodusProject.getMainJDBCConnection(), tableName);
      String num = JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM);
      String recno = JDBCUtils.getQuotedCompliantIdentifier("recno");
      String sqlStmt =
          "SELECT t.* FROM "
              + table
              + " t, "
              + tmp
              + " tmp WHERE t."
              + num
              + " = tmp."
              + num
              + " ORDER BY tmp."
              + recno;

      return exportQuery(nodusProject, tableName, sqlStmt);
    } catch (SQLException failure) {
      System.err.println(failure.toString());
      return false;
    } finally {
      JDBCUtils.dropTable("tmp");
    }
  }

  /**
   * Exports a database table in a .dbf table. The file will have the same name as the table, and
   * will be located in the project directory. The method returns true if the file was successfully
   * exported.
   *
   * @param nodusProject the Nodus project
   * @param tableName The name of the table to export.
   * @return True on success.
   */
  public static boolean exportTable(NodusProject nodusProject, String tableName) {

    String path = nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH);

    if (ProjectFilesTools.isValidLayer(path, tableName)) {
      return exportEsriDbf(nodusProject, tableName);
    } else {
      return exportDbf(nodusProject, tableName);
    }
  }

  /**
   * Exports a DbfTable model into a .dbf table, located in the project directory. The method
   * returns true if the file was successfully exported.
   *
   * @param nodusProject The Nodus project.
   * @param tableName The name of the table to export.
   * @param model The DbfTableModel that contains the data to export.
   * @return True on success.
   */
  public static boolean exportTable(
      NodusProject nodusProject, String tableName, DbfTableModel model) {
    String path = nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH);
    Path file = Path.of(path, tableName);
    try {
      Charset charset = DbfFiles.charset(file, DbfFiles.override(nodusProject, file));
      return stageOutput(file, charset, staged -> exportFile(staged, model, charset));
    } catch (Exception failure) {
      System.err.println(failure.toString());
      return false;
    }
  }

  /**
   * Writes a DBF model to an explicit file, including a staged layer-save file.
   *
   * @param file destination DBF file
   * @param model table data to write
   * @return true if the table was created and all records were written
   */
  public static boolean exportFile(java.nio.file.Path file, DbfTableModel model) {
    try {
      Charset charset = DbfFiles.charset(file, null);
      return stageOutput(file, charset, staged -> exportFile(staged, model, charset));
    } catch (Exception failure) {
      System.err.println(failure.toString());
      return false;
    }
  }

  /**
   * Writes one staged DBF using an explicit charset; the caller stages its CPG metadata too.
   *
   * @param file staged DBF destination
   * @param model attributes to write
   * @param charset encoding retained for this file
   * @return true if every record was written successfully
   */
  public static boolean exportFile(Path file, DbfTableModel model, Charset charset) {
    DBFWriter dbf = createTable(file, model, charset);

    if (dbf == null) {
      return false;
    }

    return fillTable(dbf, model);
  }

  /** Replaces DBF and CPG together, retaining the previous file set on any failure. */
  private static boolean stageOutput(Path file, Charset charset, Function<Path, Boolean> write)
      throws Exception {
    Path destination = file.toAbsolutePath();
    String name = destination.getFileName().toString();
    String stem = name.substring(0, name.length() - 4);
    try (LayerFileSave save = new LayerFileSave(destination.getParent(), stem)) {
      if (!write.apply(save.stage(name))) {
        return false;
      }
      DbfFiles.writeCpg(save.stage(DbfFiles.cpg(destination).getFileName().toString()), charset);
      save.commit();
      return true;
    }
  }

  private static boolean exportQuery(NodusProject project, String tableName, String sql) {
    Path file =
        Path.of(project.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH), tableName + NodusC.TYPE_DBF);
    try {
      Charset charset = DbfFiles.charset(file, DbfFiles.override(project, file));
      return stageOutput(
          file,
          charset,
          staged -> {
            DBFWriter writer =
                createTable(project.getMainJDBCConnection(), tableName, staged, charset);
            return writer != null && fillTable(project, writer, sql);
          });
    } catch (Exception failure) {
      System.err.println(failure.toString());
      return false;
    }
  }

  /**
   * Fills the .dbf table with the records fetched in the DbfTableModel.
   *
   * @param dbfWriter DBFWriter
   * @param model DbfTableModel
   * @return boolean
   */
  private static boolean fillTable(DBFWriter dbfWriter, DbfTableModel model) {

    SimpleDateFormat dateFormat = new SimpleDateFormat("yyyyMMdd");
    String defaultDate = dateFormat.format(new Date(0));
    boolean success = true;

    try (DBFWriter dbf = dbfWriter) {
      for (int i = 0; i < model.getRowCount(); i++) {
        Object[] o = new Object[model.getColumnCount()];

        for (int j = 0; j < model.getColumnCount(); j++) {
          o[j] = getDbfValue(model, i, j, dateFormat, defaultDate);
        }

        dbf.addRecord(o);
      }

    } catch (Exception e) {
      System.out.println(e);
      success = false;
    }

    return success;
  }

  /**
   * Fills the .dbf table with the records fetched by means of the SQL statement. Returns true if
   * the table was successfully filled.
   */
  private static boolean fillTable(NodusProject nodusProject, DBFWriter dbfWriter, String sqlStmt) {

    Connection con = nodusProject.getMainJDBCConnection();
    boolean success = true;

    try (DBFWriter dbf = dbfWriter;
        Statement stmt = con.createStatement();
        ResultSet rs = stmt.executeQuery(sqlStmt)) {

      ResultSetMetaData rsmd = rs.getMetaData();
      int nbColumns = rsmd.getColumnCount();

      while (rs.next()) {
        Object[] o = new Object[nbColumns];
        for (int i = 0; i < nbColumns; i++) {
          o[i] = rs.getObject(i + 1);
          if (o[i] instanceof String
              && rsmd.getPrecision(i + 1) > MAX_TEXT_FIELD_BYTES
              && DBFUtils.encodeText((String) o[i], dbf.getEffectiveCharset()).length
                  > MAX_TEXT_FIELD_BYTES) {
            throw new IOException(
                "Column " + rsmd.getColumnName(i + 1) + " exceeds the DBF text limit of "
                    + MAX_TEXT_FIELD_BYTES + " bytes. Export to CSV to retain the full value.");
          }
        }

        dbf.addRecord(o);
      }

    } catch (Exception ex) {
      System.out.println(ex.toString());
      success = false;
    }

    return success;
  }

  /** Returns the layer whose table name matches {@code tableName}. */
  private static NodusEsriLayer getLayerByTableName(NodusEsriLayer[] layers, String tableName) {
    if (layers == null || tableName == null) {
      return null;
    }

    for (NodusEsriLayer layer : layers) {
      if (layer == null || layer.getTableName() == null) {
        continue;
      }

      if (layer.getTableName().equals(tableName)) {
        return layer;
      }
    }

    return null;
  }

  /** Converts a DbfTableModel cell value to the value expected by the DBF writer. */
  private static Object getDbfValue(
      DbfTableModel model, int row, int column, SimpleDateFormat dateFormat, String defaultDate) {

    Object value = model.getValueAt(row, column);

    // Avoid empty numerical values.
    if (model.getType(column) == DBF_TYPE_NUMERIC.byteValue()
        && (value == null || value.equals(""))) {
      return Double.valueOf(0);
    }

    // Transform date string into Date.
    if (model.getType(column) == DBF_TYPE_DATE.byteValue() && !(value instanceof Date)) {
      String date = value == null ? defaultDate : value.toString();
      if (date.isEmpty()) {
        date = defaultDate;
      }

      try {
        return dateFormat.parse(date);
      } catch (ParseException e) {
        // Should never happen, but keep the legacy behavior and let DBFWriter reject the value if
        // needed.
        e.printStackTrace();
      }
    }

    return value;
  }
}
