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

package edu.uclouvain.core.nodus.compute.od;

import com.bbn.openmap.Environment;
import com.bbn.openmap.omGraphics.OMPoint;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.assign.AssignmentComputingTimes;
import edu.uclouvain.core.nodus.compute.assign.AssignmentComputingTimes.OutsidePhase;
import edu.uclouvain.core.nodus.compute.assign.AssignmentComputingTimes.OutsideScope;
import edu.uclouvain.core.nodus.compute.assign.AssignmentParameters;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.core.nodus.compute.virtual.VirtualNetwork;
import edu.uclouvain.core.nodus.compute.virtual.VirtualNodeList;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.MessageFormat;
import java.util.Locale;
import java.util.Vector;
import javax.swing.JOptionPane;

/**
 * Loads an origin destination matrix.
 *
 * @author Bart Jourquin
 */
public class ODReader {

  /** I18N mechanism. */
  private static I18n i18n = Environment.getI18n();

  /**
   * Returns OD candidate tables in the project connection's current catalog and schema.
   *
   * <p>Only column names are inspected; demand rows are not read. Metadata identifiers retain their
   * exact spelling. Discovery leaves the connection, its transaction and shared JDBC state intact.
   *
   * @param nodusProject The Nodus project.
   * @return A Vector containing table names corresponding to valid OD tables.
   */
  public static Vector<String> getValidODTables(NodusProject nodusProject) {

    String vnetTablePrefix =
        nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_VNET;
    vnetTablePrefix =
        nodusProject
            .getLocalProperty(NodusC.PROP_VNET_TABLE, vnetTablePrefix)
            .toLowerCase(Locale.ROOT);

    String pathTablePrefix =
        nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_PATH;
    pathTablePrefix =
        nodusProject
            .getLocalProperty(NodusC.PROP_PATH_TABLE_PREFIX, pathTablePrefix)
            .toLowerCase(Locale.ROOT);

    String excTablePrefix =
        nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_EXC;
    excTablePrefix =
        nodusProject
            .getLocalProperty(NodusC.PROP_EXC_TABLE, excTablePrefix)
            .toLowerCase(Locale.ROOT);

    String serviceTablePrefix =
        nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_SERVICES;
    serviceTablePrefix =
        nodusProject
            .getLocalProperty(NodusC.PROP_SERVICES_TABLE_PREFIX, serviceTablePrefix)
            .toLowerCase(Locale.ROOT);

    Connection jdbcConnection = nodusProject.getMainJDBCConnection();
    Vector<String> tables = new Vector<>();
    if (jdbcConnection == null) {
      return tables;
    }

    try {
      DatabaseMetaData metadata = jdbcConnection.getMetaData();
      String schema = jdbcConnection.getSchema();
      String quotes = metadata.getIdentifierQuoteString();
      if (quotes == null || quotes.isBlank()) {
        throw new SQLException("This database cannot quote OD table identifiers.");
      }
      try (ResultSet result =
          metadata.getTables(jdbcConnection.getCatalog(), schema, "%", new String[] {"TABLE"})) {
        while (result.next()) {
          // Schema arguments are JDBC patterns: underscores and percent signs can match others.
          if (schema != null && !schema.equals(result.getString("TABLE_SCHEM"))) {
            continue;
          }
          // Keep only valid OD tables
          String tableName = result.getString("TABLE_NAME");
          String s = tableName.toLowerCase(Locale.ROOT);
          if (s.startsWith(vnetTablePrefix)) {
            continue;
          }
          if (s.startsWith(pathTablePrefix)) {
            continue;
          }
          if (s.startsWith(excTablePrefix)) {
            continue;
          }
          if (s.startsWith(serviceTablePrefix)) {
            continue;
          }
          if (nodusProject.getLayer(tableName) != null) {
            continue;
          }
          if (!ODReader.isValidBasicODTable(jdbcConnection, tableName, quotes)) {
            continue;
          }
          tables.addElement(tableName);
        }
      }

    } catch (SQLException e) {
      e.printStackTrace();
      return tables;
    }

    return tables;
  }

  /**
   * Tests if a given table is a valid basic OD table.
   *
   * @param jdbcConnection A JDBC connection.
   * @param odTableName A Table name.
   * @param quotes Identifier quotes supplied by this connection's metadata.
   * @return True if the table is a valid OD table.
   */
  private static boolean isValidBasicODTable(
      Connection jdbcConnection, String odTableName, String quotes) {

    // Test the structure of the table
    try (Statement stmt = jdbcConnection.createStatement();
        ResultSet rs =
            stmt.executeQuery(
                "SELECT * FROM "
                    + quotes
                    + odTableName.replace(quotes, quotes + quotes)
                    + quotes
                    + " WHERE 1 = 0")) {

      // Get result set meta data
      ResultSetMetaData rsmd = rs.getMetaData();
      int numColumns = rsmd.getColumnCount();

      // Get the column names; column indices start from 1
      boolean grpField = false;
      boolean orgField = false;
      boolean dstField = false;
      boolean qtyField = false;
      boolean hasIterationField = false;
      for (int i = 1; i < numColumns + 1; i++) {
        String columnName = rsmd.getColumnName(i);
        if (columnName.equalsIgnoreCase(NodusC.DBF_GROUP)) {
          grpField = true;
        }
        if (columnName.equalsIgnoreCase(NodusC.DBF_ORIGIN)) {
          orgField = true;
        }
        if (columnName.equalsIgnoreCase(NodusC.DBF_DESTINATION)) {
          dstField = true;
        }
        if (columnName.equalsIgnoreCase(NodusC.DBF_QUANTITY)) {
          qtyField = true;
        }

        // The path header tables contain the same fields has an OD matrix, but also other fields.
        if (columnName.equalsIgnoreCase(NodusC.DBF_ITERATION)) {
          hasIterationField = true;
          break;
        }
      }
      if (!grpField || !orgField || !dstField || !qtyField || hasIterationField) {
        return false;
      }

    } catch (SQLException e) {

      return false;
    }
    return true;
  }

  /* Will contain true in the cells for which there is a demand. */
  private boolean[] demandForGroup = new boolean[NodusC.MAXMM];

  private boolean hasClasses = false;

  private boolean isOk = true;

  private boolean isTimeDependent;

  private Connection jdbcConnection;

  private boolean limitedToHighligthedArea;

  private byte maxClass = 0;

  private int nbRecords;

  private NodusMapPanel nodusMapPanel;

  private String quotedOdTable;

  private double totalQuantity = 0;

  private long loadedRecords;

  private String whereStmt;

  private final AssignmentComputingTimes computingTimes;

  /**
   * Initializes the OD reader.
   *
   * @param ap AssignmentParameters
   */
  public ODReader(AssignmentParameters ap) {
    this(ap, ap.getNodusProject().getMainJDBCConnection());
  }

  /**
   * Reads the OD table through a caller-owned connection.
   *
   * @param ap the assignment parameters that identify the demand table and its filters
   * @param connection the open JDBC connection used to read the demand table
   */
  public ODReader(AssignmentParameters ap, Connection connection) {
    computingTimes = ap.getComputingTimes();
    jdbcConnection = connection;
    try (OutsideScope timing = computingTimes.outside(OutsidePhase.DEMAND)) {
      initialize(ap);
    }
  }

  /** Validates and counts OD rows within the demand-preparation timing scope. */
  private void initialize(AssignmentParameters ap) {
    nodusMapPanel = ap.getNodusProject().getNodusMapPanel();

    final String odTableName = ap.getODMatrix();

    whereStmt = ap.getWhereStmt().trim();

    limitedToHighligthedArea = ap.isLimitedToHighlightedArea();

    isTimeDependent = ap.isTimeDependent();

    try {
      String actual = JDBCUtils.findTableName(jdbcConnection, odTableName);
      if (actual == null) {
        JOptionPane.showMessageDialog(
            null,
            MessageFormat.format(
                i18n.get(ODReader.class, "TableNotFound", "Table {0} not found"), odTableName),
            NodusC.APPNAME,
            JOptionPane.ERROR_MESSAGE);
        isOk = false;
        return;
      }
      quotedOdTable = JDBCUtils.quoteIdentifier(jdbcConnection, actual);
    } catch (SQLException failure) {
      JOptionPane.showMessageDialog(
          null, failure.getMessage(), NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);
      isOk = false;
      return;
    }

    nodusMapPanel.setBusy(true);

    // Test the structure of the table
    try (Statement stmt = jdbcConnection.createStatement();
        ResultSet rs = stmt.executeQuery("SELECT * FROM " + quotedOdTable + " WHERE 1 = 0")) {

      // Get result set meta data
      ResultSetMetaData rsmd = rs.getMetaData();
      int numColumns = rsmd.getColumnCount();

      // Get the column names; column indices start from 1
      boolean grpField = false;
      boolean orgField = false;
      boolean dstField = false;
      boolean qtyField = false;
      boolean timeField = false;
      for (int i = 1; i < numColumns + 1; i++) {
        String columnName = rsmd.getColumnName(i);
        if (columnName.equalsIgnoreCase(NodusC.DBF_GROUP)) {
          grpField = true;
        }
        if (columnName.equalsIgnoreCase(NodusC.DBF_ORIGIN)) {
          orgField = true;
        }
        if (columnName.equalsIgnoreCase(NodusC.DBF_DESTINATION)) {
          dstField = true;
        }
        if (columnName.equalsIgnoreCase(NodusC.DBF_QUANTITY)) {
          qtyField = true;
        }
        if (columnName.equalsIgnoreCase(NodusC.DBF_CLASS)) {
          hasClasses = true;
        }
        if (columnName.equalsIgnoreCase(NodusC.DBF_TIME)) {
          timeField = true;
        }
      }
      if (!grpField || !orgField || !dstField || !qtyField) {
        nodusMapPanel.setBusy(false);
        isOk = false;
        String msg = i18n.get(ODReader.class, "InvalidODStructure", "Invalid O-D table structure");
        JOptionPane.showMessageDialog(null, msg, NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);
        return;
      }

      /* Time dependent assignments needs temporal classes in OD matrix */
      if (isTimeDependent && !timeField) {
        nodusMapPanel.setBusy(false);
        isOk = false;
        String msg =
            i18n.get(
                ODReader.class,
                "Invalid_Table",
                "Time dependent O-D table structure must contain times");
        JOptionPane.showMessageDialog(null, msg, NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);
        return;
      }
    } catch (SQLException e) {
      nodusMapPanel.setBusy(false);
      isOk = false;
      return;
    }

    // Fetch number of records to read
    nodusMapPanel.setText(
        i18n.get(ODReader.class, "GettingRows", "Getting number of rows. Please wait..."));

    String sql = "SELECT COUNT(*) FROM " + quotedOdTable;

    if (whereStmt.length() > 0) {
      sql += " WHERE " + whereStmt;
    }

    try {
      // Open connection
      try (Statement stmt = jdbcConnection.createStatement();
          ResultSet rs = stmt.executeQuery(sql)) {
        rs.next();
        nbRecords = rs.getInt(1);
      }

    } catch (Exception e) {
      JOptionPane.showMessageDialog(
          null, e.getMessage(), NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);
      isOk = false;
    }

    nodusMapPanel.setBusy(false);
  }

  /**
   * Returns the total quantity contained in the OD matrix.
   *
   * @return The sum of the quantity (tons) of all OD cells.
   */
  public double getTotalQuantity() {
    return totalQuantity;
  }

  /**
   * Returns the number of OD records loaded into the virtual network after filtering.
   *
   * @return the number of loaded OD records
   */
  public long getLoadedRecords() {
    return loadedRecords;
  }

  /**
   * Loads the demand into the virtual network.
   *
   * @param vnet The virtual network
   * @return boolean True on success.
   */
  public boolean loadDemand(VirtualNetwork vnet) {
    try (OutsideScope timing = computingTimes.outside(OutsidePhase.DEMAND)) {
      return readDemand(vnet);
    }
  }

  /** Loads and prepares all OD rows within the demand timing scope. */
  private boolean readDemand(VirtualNetwork vnet) {
    if (!isOk) {
      return false;
    }

    totalQuantity = 0;
    loadedRecords = 0;

    nodusMapPanel.setText(
        i18n.get(ODReader.class, "Querying", "Querying OD table. Please wait..."));

    // Sample: select grp, org, dst, qty from od
    String sqlStmt =
        "SELECT "
            + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_GROUP)
            + ", "
            + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_ORIGIN)
            + ", "
            + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_DESTINATION)
            + ", "
            + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_QUANTITY);

    // Time field
    if (isTimeDependent) {
      sqlStmt += ", " + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_TIME);
    }

    if (hasClasses) {
      sqlStmt += ", " + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_CLASS);
    }

    sqlStmt += " FROM " + quotedOdTable;

    // Add where statement if relevant
    if (whereStmt.length() > 0) {
      sqlStmt += " WHERE " + whereStmt;
    }

    // connect to database and execute query
    boolean progressStarted = false;
    try {
      nodusMapPanel.setBusy(true);

      try (Statement stmt = jdbcConnection.createStatement();
          ResultSet rs = stmt.executeQuery(sqlStmt)) {
        nodusMapPanel.startProgress(nbRecords);
        progressStarted = true;

        VirtualNodeList[] vnl = vnet.getVirtualNodeLists();

        // Get the records
        while (rs.next()) {
          if (!nodusMapPanel.updateProgress(
              i18n.get(ODReader.class, "LoadingMatrix", "Loading O-D matrix"))) {

            return false;
          }

          int group = 0;
          int origin = 0;
          int destination = 0;
          double quantity = 0;
          byte odClass = 0;
          int time = 0;
          int nbFields = 4;

          if (isTimeDependent) {
            nbFields++;
          }

          if (hasClasses) {
            nbFields++;
          }

          for (int i = 1; i <= nbFields; i++) {
            Object obj = rs.getObject(i);

            switch (i) {
              case 1: // Group
                int value1 = JDBCUtils.getInt(obj);
                if (value1 == Integer.MIN_VALUE) {
                  return false;
                }
                group = value1;
                demandForGroup[value1] = true;

                break;

              case 2: // org
                int value2 = JDBCUtils.getInt(obj);
                if (value2 == Integer.MIN_VALUE) {
                  return false;
                }
                origin = value2;

                break;

              case 3: // dst
                int value3 = JDBCUtils.getInt(obj);
                if (value3 == Integer.MIN_VALUE) {
                  return false;
                }
                destination = value3;

                break;

              case 4: // qty
                double value4 = JDBCUtils.getDouble(obj);
                if (value4 == Double.MIN_VALUE) {
                  return false;
                }
                quantity = value4;
                break;

              case 5:
                if (isTimeDependent) { // time
                  int value5 = JDBCUtils.getInt(obj);
                  if (value5 == Integer.MIN_VALUE) {
                    return false;
                  }
                  time = value5;
                } else { // class
                  byte value5 = JDBCUtils.getByte(obj);
                  if (value5 == Byte.MIN_VALUE) {
                    return false;
                  }
                  odClass = value5;
                  if (odClass > maxClass) {
                    maxClass = odClass;
                  }
                }
                break;
              case 6: // class in Time dependent case
                byte value6 = JDBCUtils.getByte(obj);
                if (value6 == Byte.MIN_VALUE) {
                  return false;
                }
                odClass = value6;
                if (odClass > maxClass) {
                  maxClass = odClass;
                }
                break;
              default:
                break;
            }
          }

          // Do not consider OD cells from an origin to itself
          if (origin == destination) {
            continue;
          }

          // add the demand to the relevant list
          if (group >= 0 && group < NodusC.MAXMM && quantity > 0) {
            int orgIndex = vnet.getNodeIndexInVirtualNodeList(origin, true);
            int dstIndex = vnet.getNodeIndexInVirtualNodeList(destination, true);

            // Both nodes must exist
            if (orgIndex == -1 || dstIndex == -1) {
              continue;
            }

            // Is in highlighted area?
            if (limitedToHighligthedArea) {
              OMPoint graphic = vnl[orgIndex].getGraphic();
              RealNetworkObject rl = (RealNetworkObject) graphic.getAttribute(0);
              if (!rl.isInHighlightedArea()) {
                continue;
              }

              // Also test destination
              graphic = vnl[dstIndex].getGraphic();
              rl = (RealNetworkObject) graphic.getAttribute(0);
              if (!rl.isInHighlightedArea()) {
                continue;
              }
            }
            // Add the demand to the list

            ODCell odCell = null;
            if (!hasClasses) {
              if (isTimeDependent) {
                odCell = new ODCell(group, origin, destination, quantity, time);
              } else {
                odCell = new ODCell(group, origin, destination, quantity);
              }
            } else {
              if (isTimeDependent) {
                odCell = new ODCell(group, origin, destination, quantity, time, odClass);
              } else {
                odCell = new ODCell(group, origin, destination, quantity, odClass);
              }
            }
            vnl[orgIndex].addDemand(odCell);
            totalQuantity += quantity;
            loadedRecords++;
          }
        }
      }
    } catch (Exception e) {
      String msg = e.toString();

      if (e instanceof ArrayIndexOutOfBoundsException) {
        msg = i18n.get(ODReader.class, "InvalidRecordFound", "Invalid record found in O-D table");
      }

      JOptionPane.showMessageDialog(null, msg, NodusC.APPNAME, JOptionPane.ERROR_MESSAGE);

      return false;
    } finally {
      nodusMapPanel.setBusy(false);
      if (progressStarted) {
        nodusMapPanel.stopProgress();
      }
    }

    // Get an array of group numbers for which there is a demand
    int nbGroups = 0;

    for (byte i = 0; i < NodusC.MAXMM; i++) {
      if (demandForGroup[i]) {
        nbGroups++;
      }
    }

    byte[] groupsToAssign = new byte[nbGroups];
    int j = 0;

    for (byte i = 0; i < NodusC.MAXMM; i++) {
      if (demandForGroup[i]) {
        groupsToAssign[j++] = i;
      }
    }

    vnet.setGroups(groupsToAssign);

    // Set the classes
    vnet.setMaxClass(maxClass);

    return true;
  }
}
