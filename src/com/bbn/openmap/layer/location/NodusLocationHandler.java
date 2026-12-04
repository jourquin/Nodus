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

package com.bbn.openmap.layer.location;

import com.bbn.openmap.Environment;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriPoint;
import com.bbn.openmap.dataAccess.shape.EsriPolyline;
import com.bbn.openmap.layer.location.gui.LocationFieldChooserDlg;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.omGraphics.OMPoly;
import com.bbn.openmap.proj.GreatCircle;
import com.bbn.openmap.proj.ProjMath;
import com.bbn.openmap.util.ColorFactory;
import com.bbn.openmap.util.I18n;
import com.bbn.openmap.util.PropUtils;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.compute.real.RealLink;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.core.nodus.compute.real.RealNode;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.swing.GUIUtils;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.geom.Point2D;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Properties;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JOptionPane;
import javax.swing.JRootPane;

/**
 * The NodusLocationHandler is an AbstractLocationHandler that uses the values of a given field of
 * the .dbf file of an EsriLayer as label. Alternatively, other data (results) associated to the
 * OMGraphics of the same layer can be displayed.
 *
 * @author Bart Jourquin
 */
public class NodusLocationHandler extends AbstractLocationHandler
    implements LocationHandler, ActionListener {

  private static I18n i18n = Environment.getI18n();

  /**
   * Transforms a Font to a string suitable to be stored in a property file.
   *
   * @param f Font
   * @return String
   */
  private static String getFontString(Font f) {
    String style = "";

    if (f.isPlain()) {
      style = "-PLAIN-";
    }

    if (f.isBold()) {
      style = "-BOLD-";
    }

    if (f.isItalic()) {
      style = "-ITALIC-";
    }

    if (f.isBold() && f.isItalic()) {
      style = "-BOLDITALIC-";
    }

    return f.getFamily() + style + f.getSize();
  }

  /** Replaces the rereadFiles button of the original GUI with a "Query database". */
  private Box box = null;

  private Connection con;

  /** Type of labels to display : regular (.dbf related) or results elsewhere computed?. */
  private boolean displayResults = false;

  /** Font name. */
  private Font fontName = new Font("Default", java.awt.Font.PLAIN, 12);

  private OMGraphicList graphicList = new OMGraphicList();

  /** By default, no field is displayed. */

  private String locationFieldName = "";

  /** SQL "WHERE" statement that can be used to filter the fields to display. */
  private String locationWhereStmt = "";

  /** The geographical coords of the object will be found in a EsriGraphicList. */
  private NodusEsriLayer nodusEsriLayer;

  /** Used to limit the DB query to cases where the filter has changed. */
  String oldLocationQueryString = "";

  /** The properties file associated to the project. */
  private Properties projectProperties;

  /** Display or not the labels. */
  private boolean isVisible = true;

  /**
   * Associate this location handler to a given NodusEsriLayer.
   *
   * @param layer NodusEsriLayer
   */
  public NodusLocationHandler(NodusEsriLayer layer) {
    nodusEsriLayer = layer;
    con = nodusEsriLayer.getNodusMapPanel().getNodusProject().getMainJDBCConnection();
  }

  /**
   * The Action Listener method, that reacts to widgets actions.
   *
   * @param e ActionEvent
   */
  @Override
  public void actionPerformed(ActionEvent e) {

    String cmd = e.getActionCommand();

    if (cmd.equals(readDataCommand)) {
      LocationFieldChooserDlg dbfFieldChooserDlg =
          new LocationFieldChooserDlg(
              nodusEsriLayer.getNodusMapPanel().getMainFrame(), getLayer().getName(), this);

      // Hide GUI
      Component p = box;
      while (p != null) {
        if (p instanceof JRootPane) {
          p.getParent().setVisible(false);
          break;
        }
        p = p.getParent();
      }

      dbfFieldChooserDlg.setVisible(true);
      reset();
      reloadData();
      getLayer().doPrepare();
    } else if (cmd.equals(showLocationsCommand)) {
      JCheckBox locationCheck = (JCheckBox) e.getSource();
      setShowLocations(locationCheck.isSelected());
      nodusEsriLayer
          .getNodusMapPanel()
          .getNodusProject()
          .setLocalProperty(
              nodusEsriLayer.getTableName() + NodusC.PROP_SHOW_LOCATIONS,
              Boolean.toString(isShowLocations()));
      getLayer().repaint();
    } else if (cmd.equals(showNamesCommand)) {
      JCheckBox namesCheck = (JCheckBox) e.getSource();
      setShowNames(namesCheck.isSelected());
      nodusEsriLayer
          .getNodusMapPanel()
          .getNodusProject()
          .setLocalProperty(
              nodusEsriLayer.getTableName() + NodusC.PROP_SHOW_NAMES,
              Boolean.toString(isShowNames()));
      getLayer().repaint();
    }
  }

  /**
   * Fills a vector of OMGraphics to represent the data from this handler.
   *
   * @param nwLat NorthWest latitude of area of interest.
   * @param nwLon NorthWest longitude of area of interest.
   * @param seLat SouthEast latitude of area of interest.
   * @param seLon SouthEast longitude of area of interest.
   * @param graphicList Vector to add Locations to. If null, the LocationHandler should create a new
   *     Vector to place graphics into.
   * @return The OMGraphicList passed in.
   */
  @Override
  public synchronized OMGraphicList get(
      double nwLat, double nwLon, double seLat, double seLon, OMGraphicList graphicList) {

    if (graphicList == null) {
      graphicList = new OMGraphicList();
    }

    if (this.graphicList != null) {
      graphicList.addAll(this.graphicList);
    }

    return graphicList;
  }

  /** Releases references held by this location handler. */
  public synchronized void dispose() {
    if (nodusEsriLayer != null && nodusEsriLayer.getEsriGraphicList() != null) {
      Iterator<OMGraphic> it = nodusEsriLayer.getEsriGraphicList().iterator();
      while (it.hasNext()) {
        OMGraphic omg = it.next();
        Object o = omg.getAttribute(0);

        if (o instanceof RealNetworkObject) {
          ((RealNetworkObject) o).setLocation(null);
        }
      }
    }

    if (graphicList != null) {
      graphicList.clear();
      graphicList = null;
    }

    if (box != null) {
      for (Component component : box.getComponents()) {
        if (component instanceof javax.swing.AbstractButton) {
          ((javax.swing.AbstractButton) component).removeActionListener(this);
        }
      }

      box.removeAll();
      box = null;
    }

    con = null;
    nodusEsriLayer = null;
    projectProperties = null;
    locationFieldName = "";
    locationWhereStmt = "";
    oldLocationQueryString = "";
  }

  /**
   * Computes the "center" of a polyline as the center of the chunk that contains the location at
   * the half of its total length.
   *
   * @param omp OMPoly
   * @return Float
   */
  private Point2D.Double getCenter(OMPoly omp) {
    Point2D.Double p = null;

    double[] ll = omp.getLatLonArray();

    // Compute the total length of the polyline
    double totalLength = 0;
    int nbPairs = ll.length / 2;

    for (int k = 0; k < nbPairs - 1; k++) {
      totalLength +=
          GreatCircle.sphericalDistance(ll[k * 2], ll[k * 2 + 1], ll[k * 2 + 2], ll[k * 2 + 3]);
    }

    // Go to half of its length
    float currentLength = 0;

    for (int k = 0; k < nbPairs - 1; k++) {
      currentLength +=
          GreatCircle.sphericalDistance(ll[k * 2], ll[k * 2 + 1], ll[k * 2 + 2], ll[k * 2 + 3]);

      if (currentLength >= totalLength / 2) {
        // Take the middle of this chunk and transform the obtained
        // point in Deg
        double lat = (ll[k * 2] + ll[k * 2 + 2]) / 2;
        double lon = (ll[k * 2 + 1] + ll[k * 2 + 3]) / 2;
        p = new Point2D.Double(ProjMath.radToDeg(lat), ProjMath.radToDeg(lon));

        break;
      }
    }

    return p;
  }

  /**
   * Get CurrentFieldIndex.
   *
   * @return int
   */
  public int getLocationFieldIndex() {
    return nodusEsriLayer.getModel().getColumnIndexForName(locationFieldName);
  }

  /**
   * Get the name of the field that is used as location label.
   *
   * @return The name of the field.
   */
  public String getLocationFieldName() {
    return locationFieldName;
  }

  /**
   * Returns the SQL string used to filter the labels.
   *
   * @return String
   */
  public String getWhereStmt() {
    return locationWhereStmt;
  }

  /**
   * Returns the NodusEsriLayer that is associated to this location handler.
   *
   * @return NodusEsriLayer
   */
  public NodusEsriLayer getEsriLayer() {
    return nodusEsriLayer;
  }

  /**
   * Creates the GUI associated to this handler.
   *
   * @return The component to display
   */
  @Override
  public java.awt.Component getGUI() {
    if (box == null) {

      JCheckBox showDbLocationCheck =
          new JCheckBox(
              i18n.get(NodusLocationHandler.class, "Show_Locations", "Show Locations"),
              isShowLocations());

      showDbLocationCheck.setActionCommand(showLocationsCommand);
      GUIUtils.setToolTip(
          showDbLocationCheck,
          NodusLocationHandler.class,
          "showDbLocationCheck",
          "Show location symbols read from the layer database.");
      showDbLocationCheck.addActionListener(this);

      JCheckBox showNameCheck =
          new JCheckBox(
              i18n.get(NodusLocationHandler.class, "Show_Location_Names", "Show Location Names"),
              isShowNames());

      showNameCheck.setActionCommand(showNamesCommand);
      GUIUtils.setToolTip(
          showNameCheck,
          NodusLocationHandler.class,
          "showNameCheck",
          "Show labels beside the location symbols.");
      showNameCheck.addActionListener(this);

      JButton rereadFilesButton =
          new JButton(
              i18n.get(
                  NodusLocationHandler.class,
                  "Query_database_for_labels",
                  "Query database for labels"));

      rereadFilesButton.setActionCommand(readDataCommand);
      GUIUtils.setToolTip(
          rereadFilesButton,
          NodusLocationHandler.class,
          "rereadFilesButton",
          "Reload location labels from the project database.");
      rereadFilesButton.addActionListener(this);
      rereadFilesButton.setHorizontalAlignment((int) Component.CENTER_ALIGNMENT);

      box = Box.createVerticalBox();
      box.add(showDbLocationCheck);
      box.add(showNameCheck);
      box.add(rereadFilesButton);
    }

    return box;
  }

  /**
   * Returns the structure of the .dbf file associated to this location hander.
   *
   * @return DbfTableModel
   */
  public DbfTableModel getModel() {
    return nodusEsriLayer.getModel();
  }

  /**
   * Get the name of the font used to display the labels.
   *
   * @return Font
   */
  public Font getFontName() {
    return fontName;
  }

  /**
   * Get the table name associated to this location handler.
   *
   * @return String
   */
  public String getTableName() {
    return nodusEsriLayer.getTableName();
  }

  /**
   * Returns true if "results" labels are currently displayed.
   *
   * @return boolean
   */
  public boolean isDisplayResults() {
    return displayResults;
  }

  /** Force the reload of the locations. */
  public synchronized void reset() {
    oldLocationQueryString = "";
  }

  /** Loads locations and their label text using the configured database field and filter. */
  @Override
  public synchronized void reloadData() {
    LabelQuery query = isVisible ? labelQuery() : null;
    if (query == null) {
      if (graphicList != null) {
        graphicList.clear();
      }
      return;
    }
    if (!oldLocationQueryString.equals(query.sql)) {
      try {
        applyLabels(query, query.read(con));
      } catch (SQLException failure) {
        if (!(failure instanceof java.sql.SQLNonTransientConnectionException)) {
          failure.printStackTrace();
          JOptionPane.showMessageDialog(
              null, failure.toString(), "SQL error", JOptionPane.ERROR_MESSAGE);
        }
      }
    } else {
      updateDisplayedLocations();
    }
  }

  synchronized LabelQuery labelQuery() {
    if (nodusEsriLayer == null || nodusEsriLayer.getEsriGraphicList() == null) {
      return null;
    }
    int fieldIndex = getLocationFieldIndex();
    if (!displayResults && fieldIndex == -1) {
      return null;
    }
    String sql = "SELECT " + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM);
    if (!displayResults) {
      String field = nodusEsriLayer.getModel().getColumnName(fieldIndex);
      sql += ", " + JDBCUtils.getQuotedCompliantIdentifier(field);
    }
    sql += " FROM " + JDBCUtils.getQuotedCompliantIdentifier(nodusEsriLayer.getTableName());
    if (!locationWhereStmt.isEmpty()) {
      sql += " WHERE " + locationWhereStmt;
    }
    return new LabelQuery(sql, !displayResults);
  }

  /** A query and projection that can be read on a worker and applied on the EDT. */
  static final class LabelQuery {
    final String sql;
    final boolean readsName;

    LabelQuery(String sql, boolean readsName) {
      this.sql = sql;
      this.readsName = readsName;
    }

    Map<Integer, String> read(Connection connection) throws SQLException {
      Map<Integer, String> labels = new HashMap<>();
      try (Statement statement = connection.createStatement();
          ResultSet rows = statement.executeQuery(sql)) {
        while (rows.next()) {
          int id = JDBCUtils.getInt(rows.getObject(1));
          labels.put(id, readsName ? formatLabel(rows.getObject(2)) : "");
        }
      }
      return labels;
    }

    private static String formatLabel(Object value) {
      if (value == null) {
        return "";
      }
      if (value instanceof BigDecimal) {
        return ((BigDecimal) value).stripTrailingZeros().toPlainString();
      }
      if (value instanceof Date) {
        return ((Date) value).toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE);
      }
      return value.toString();
    }
  }

  synchronized void applyLabels(LabelQuery query, Map<Integer, String> names) {
    LabelQuery current = labelQuery();
    if (current == null || !current.sql.equals(query.sql)) {
      return;
    }
    OMGraphicList source = nodusEsriLayer.getEsriGraphicList();
    // Clear the previous selection only after the new query succeeds.
    for (OMGraphic graphic : source) {
      Object data = graphic.getAttribute(0);
      if (data instanceof RealNetworkObject) {
        ((RealNetworkObject) data).setLocation(null);
      }
    }
    for (Map.Entry<Integer, String> entry : names.entrySet()) {
      int index = nodusEsriLayer.getNumIndex(entry.getKey());
      if (index < 0 || index >= source.size()) {
        continue;
      }

      OMGraphic graphic = source.get(index);
      double lat;
      double lon;
      if (graphic instanceof EsriPolyline) {
        Point2D.Double center = getCenter((OMPoly) graphic);
        if (center == null) {
          continue;
        }
        lat = center.x;
        lon = center.y;
      } else {
        EsriPoint point = (EsriPoint) graphic;
        lat = point.getLat();
        lon = point.getLon();
      }

      if (graphic.getAttribute(0) == null) {
        graphic.putAttribute(0, graphic instanceof EsriPolyline ? new RealLink() : new RealNode());
      }
      BasicLocation location = new BasicLocation(lat, lon, entry.getValue(), null);
      location.setLocationHandler(this);
      RealNetworkObject object = (RealNetworkObject) graphic.getAttribute(0);
      object.setLocation(location);
      object.setRowIndex(index);
    }
    oldLocationQueryString = query.sql;
    updateDisplayedLocations();
  }

  private void updateDisplayedLocations() {
    graphicList.clear();
    if (!isVisible) {
      return;
    }
    NumberFormat resultFormat = NumberFormat.getInstance();
    resultFormat.setMaximumFractionDigits(2);
    for (OMGraphic graphic : nodusEsriLayer.getEsriGraphicList()) {
      Object data = graphic.getAttribute(0);
      if (!graphic.isVisible() || !(data instanceof RealNetworkObject)) {
        continue;
      }
      RealNetworkObject object = (RealNetworkObject) data;
      BasicLocation location = object.getLocation();
      if (location == null) {
        continue;
      }
      String label =
          displayResults
              ? (object.getSize() == 0 ? "" : resultFormat.format(object.getResult()))
              : location.getName();
      if (label == null || label.isEmpty()) {
        continue;
      }
      graphicList.add(location);
      location.setName(label);
      location.setShowName(isShowNames());
      location.setShowLocation(isShowLocations());
      location.setLocationPaint(getLocationColor());
      location.getLabel().setLinePaint(getNameColor());
      location.getLabel().setFont(getFontName());
      location.getLabel().setVisible(true);
      location.getLocationMarker().setVisible(true);
    }
  }

  /**
   * Sets the field name to display and updates the property file.
   *
   * @param fieldName The name of the DBF field to display.
   */
  public void setLocationFieldName(String fieldName) {

    this.locationFieldName = fieldName;
    if (fieldName != null) {
      projectProperties.setProperty(
          nodusEsriLayer.getTableName() + NodusC.PROP_LOCATION_FIELD_NAME, fieldName);
    } else {
      projectProperties.remove(nodusEsriLayer.getTableName() + NodusC.PROP_LOCATION_FIELD_NAME);
    }
  }

  /**
   * Sets CurrentWhereStmt and update property file.
   *
   * @param currentWhereStmt java.lang.String
   */
  public void setWhereStmt(String currentWhereStmt) {
    locationWhereStmt = currentWhereStmt;
    projectProperties.setProperty(
        nodusEsriLayer.getTableName() + NodusC.PROP_LOCATION_WHERESTMT, locationWhereStmt);
  }

  /**
   * Forces the results to be displayed instead of regular labels if "true" is passed.
   *
   * @param b boolean
   */
  public void setDisplayResults(boolean b) {
    displayResults = b;
  }

  /**
   * Sets the color name used to display the labels and update property file.
   *
   * @param color Color
   */
  @Override
  public void setNameColor(Color color) {
    super.setNameColor(color);
    projectProperties.setProperty(
        nodusEsriLayer.getTableName() + NodusC.PROP_COLOR, ColorFactory.getHexColorString(color));
  }

  /**
   * Sets the font used to display the labels and update the property file.
   *
   * @param nameFont Font
   */
  public void setFontName(Font nameFont) {
    fontName = nameFont;

    String code = getFontString(fontName);
    projectProperties.setProperty(nodusEsriLayer.getTableName() + NodusC.PROP_FONT, code);
  }

  /**
   * Make the locations stored in this handler visible or not. This is used to synchronize the
   * display of the locations with the display of their correspondent NodusEsriLayer.
   *
   * @param visible If true, the locations and location names are displayed if the correspondent
   *     checkboxes are checked.
   */
  public void setVisible(boolean visible) {
    if (this.isVisible != visible) {
      this.isVisible = visible;
      reloadData();
    }
  }

  /**
   * Loads information stored in the property file (previously used field index, SQL filter
   * statement, font, color and display parameters.
   *
   * @param prefix String
   * @param properties Properties
   */
  @Override
  public void setProperties(String prefix, Properties properties) {
    projectProperties = properties;

    // Restore saved settings
    locationFieldName =
        projectProperties.getProperty(
            nodusEsriLayer.getTableName() + NodusC.PROP_LOCATION_FIELD_NAME, "");
    locationWhereStmt =
        projectProperties.getProperty(
            nodusEsriLayer.getTableName() + NodusC.PROP_LOCATION_WHERESTMT, "");

    String value;
    value = projectProperties.getProperty(nodusEsriLayer.getTableName() + NodusC.PROP_FONT, "");

    if (value.length() > 0) {
      fontName =
          Font.decode(
              projectProperties.getProperty(nodusEsriLayer.getTableName() + NodusC.PROP_FONT));
    }

    setNameColor(
        PropUtils.parseColorFromProperties(
            projectProperties, nodusEsriLayer.getTableName() + NodusC.PROP_COLOR, "FF000000"));

    setShowNames(
        PropUtils.booleanFromProperties(
            projectProperties, nodusEsriLayer.getTableName() + NodusC.PROP_SHOW_NAMES, true));
    setShowLocations(
        PropUtils.booleanFromProperties(
            projectProperties, nodusEsriLayer.getTableName() + NodusC.PROP_SHOW_LOCATIONS, true));
  }
}
