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

package com.bbn.openmap.layer.shape;

import com.bbn.openmap.Environment;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.dataAccess.shape.EsriPoint;
import com.bbn.openmap.dataAccess.shape.EsriPointList;
import com.bbn.openmap.dataAccess.shape.EsriPolyline;
import com.bbn.openmap.dataAccess.shape.EsriPolylineList;
import com.bbn.openmap.dataAccess.shape.EsriShapeExport;
import com.bbn.openmap.dataAccess.shape.NodusDbfTableModel;
import com.bbn.openmap.dataAccess.shape.NodusMetaDbfTableModel;
import com.bbn.openmap.dataAccess.shape.ShapeConstants;
import com.bbn.openmap.dataAccess.shape.input.ShxInputStream;
import com.bbn.openmap.dataAccess.shape.output.ShpOutputStream;
import com.bbn.openmap.dataAccess.shape.output.ShxOutputStream;
import com.bbn.openmap.layer.location.NodusLocationHandler;
import com.bbn.openmap.layer.shape.gui.DbfEditDlg;
import com.bbn.openmap.layer.shape.gui.SelectPropertiesDlg;
import com.bbn.openmap.omGraphics.NodusOMGraphic;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.proj.GreatCircle;
import com.bbn.openmap.proj.Length;
import com.bbn.openmap.util.I18n;
import com.bbn.openmap.util.PropUtils;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.real.RealLink;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.core.nodus.compute.real.RealNode;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.database.LayerFileSave;
import edu.uclouvain.core.nodus.database.TableImport;
import edu.uclouvain.core.nodus.database.dbf.DbfFiles;
import edu.uclouvain.core.nodus.database.dbf.ExportDBF;
import edu.uclouvain.core.nodus.database.dbf.ImportDBF;
import edu.uclouvain.core.nodus.database.dbf.LayerAttributeException;
import edu.uclouvain.core.nodus.services.ServiceHandler;
import edu.uclouvain.core.nodus.swing.GUIUtils;
import edu.uclouvain.core.nodus.utils.ProjectConnectionStatus;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.GridLayout;
import java.awt.MouseInfo;
import java.awt.Paint;
import java.awt.Point;
import java.awt.Stroke;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.text.MessageFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.Vector;
import java.util.logging.Level;
import javax.swing.JButton;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * This layer extends the original OpenMap EsriLayer, allowing the edition of the content of the DBF
 * records associated to the shapes. It is also one of the core elements of Nodus.
 *
 * @author Bart Jourquin
 */
public class NodusEsriLayer extends FastEsriLayer implements ShapeConstants {

  private static final long serialVersionUID = -3838171020002907199L;

  /** I18N mechanism. */
  private static final I18n i18n = Environment.getI18n();

  /** Used for cut and paste. */
  private int copyRecordIndex = -1;

  /**
   * Variables that control what must be saved: - DirtyShp must be set to true when an OMGraphic is
   * added, deleted or moved - DirtyDbf must be set to true when a dbf record is modified, added or
   * deleted.
   */
  private boolean dirtyDbf = false;

  /**
   * Variables that control what must be saved: - DirtyShp must be set to true when an OMGraphic is
   * added, deleted or moved - DirtyDbf must be set to true when a dbf record is modified, added or
   * deleted.
   */
  private boolean dirtyShp = false;

  /**
   * Let the user the possibility to display or not the dbf fields of a given. OMGraphic in gesture
   * mode
   */
  private boolean displayDbfTooltips = true;

  /** This variables decides which type of rendering is to be used. */
  private volatile boolean displayResults = false;

  /** Cached mapping from rendered symbols to mode or style IDs for visible base graphics. */
  private volatile Map<LegendSymbol, List<Integer>> legendSymbols;

  /**
   * Appearance of a line or point as rendered by a network layer.
   *
   * @param point whether this is a point symbol
   * @param oval whether the point is an oval
   * @param radius point radius
   * @param line outline or line paint
   * @param fill point fill paint
   * @param matting line casing paint
   * @param stroke outline or line stroke
   */
  public record LegendSymbol(
      boolean point,
      boolean oval,
      int radius,
      Paint line,
      Paint fill,
      Paint matting,
      Stroke stroke) {}

  /** Used to know if an edit operation was canceled. */
  private boolean isCanceled;

  /** Set to true when the layers are ready to be painted. */
  private boolean isReady = false;

  /**
   * Name of the variable that can be used in the cost functions and that represents this layer. The
   * variable itself is a 0/1 integer value
   */
  private String layerVarName = null;

  /** List of links that have sample origin and destination. */
  private LinkedList<Integer> linksToRemove = null;

  /** Location handler that is associated withb this layer. */
  private NodusLocationHandler nodusLocationHandler = null;

  /** NodusProject associated to this layer. */
  private NodusProject nodusProject;

  /**
   * Used to store the correspondence between a node or link number and its entry in the
   * omGraphicList/dbfTableModel.
   */
  private HashMap<Integer, Integer> numIndex = new HashMap<>();

  /**
   * Let the user the possibility to render the graphics according to the "style" field of the dbf
   * file.
   */
  private boolean renderStyles = false;

  /** Used in doPrepare() to detect if the styles must be be refreshed. */
  private float previousScale = -1;

  /** Previous rendering scale threshold. */
  private float previousRenderingScaleThreshold;

  /** Indicates if the styles must be refreshed. */
  private boolean stylesMustBeRefreshed = true;

  /** All what we need to connect to the relevant dbf file. */
  private String tableName;

  /** Encoding selected at load time and preserved by attribute saves. */
  private Charset dbfCharset = StandardCharsets.UTF_8;

  /** All what we need to connect to the relevant dbf file. */
  private String tablePath;

  /** Reference to this class needed by a callback. */
  private NodusEsriLayer thisNodusEsriLayer;

  /** Query string used to filter EsriGraphics. */
  private String whereStmt = "";

  /** SQL exclusions are independent of temporary hiding of zero assignment results. */
  private final Set<OMGraphic> hiddenByFilter = Collections.newSetFromMap(new IdentityHashMap<>());

  /** Used to check if the resources maintained by this layer are disposed or not. */
  private boolean disposed = false;

  /** Default constructor. */
  public NodusEsriLayer() {
    super();
  }

  /**
   * Used by the integrity tester to store links which have same origin and destination.
   *
   * @param num Num of link to remove
   */
  public void addLinkToRemove(int num) {
    if (linksToRemove == null) {
      linksToRemove = new LinkedList<>();
    }

    linksToRemove.add(num);
  }

  /** Inserts a new num/index couple in the NumIndex HashMap. */
  private void addNumIndexForLastRecord() {
    int index = getModel().getRowCount() - 1;
    int num = JDBCUtils.getInt(getModel().getValueAt(index, NodusC.DBF_IDX_NUM));
    numIndex.put(Integer.valueOf(num), Integer.valueOf(index));
  }

  /**
   * Adds a node to the layer without opening the Dbf editor.
   *
   * @param point The node to add.
   * @param newNum The ID to associate to this new node.
   * @return True if added
   */
  public boolean addRecord(EsriPoint point, int newNum) {
    return addRecord(point, newNum, false);
  }

  /**
   * Adds a node to the layer and opens or not the Dbf editor.
   *
   * @param point The node to add.
   * @param newNum The ID to associate to this new node.
   * @param displayGUI If true, the DBF editor will be displayed
   * @return True if added
   */
  public boolean addRecord(EsriPoint point, int newNum, boolean displayGUI) {
    OMGraphicList list = getEsriGraphicList();

    if (list != null) {
      synchronized (list) {
        if (!executeEditSql(
            "INSERT INTO "
                + JDBCUtils.getQuotedCompliantIdentifier(getTableName())
                + " ("
                + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM)
                + ") VALUES ("
                + newNum
                + ")")) {
          return false;
        }
        point.generate(getProjection());
        point.putAttribute(0, new RealNode());
        list.add(point);
        invalidateSpatialIndex();

        updateNumIndex();
        getModel().addBlankRecord();

        // Set new number at the right place in the new record
        Double num = Double.valueOf(newNum);
        getModel().setValueAt(num, getModel().getRowCount() - 1, NodusC.DBF_IDX_NUM);
        addNumIndexForLastRecord();

        // Set style (default = 0)
        getModel()
            .setValueAt(Double.valueOf(0), getModel().getRowCount() - 1, NodusC.DBF_IDX_STYLE);

        // Set transhipment state (default = 0)
        getModel()
            .setValueAt(Double.valueOf(0), getModel().getRowCount() - 1, NodusC.DBF_IDX_TRANSHIP);

        isCanceled = false;
        if (displayGUI) {
          // Now edit this new record
          graphicIndex = list.size() - 1;

          DbfEditDlg dbfDlg = new DbfEditDlg(this, graphicIndex, true);
          Point p = MouseInfo.getPointerInfo().getLocation();
          dbfDlg.setLocation(p);
          GUIUtils.keepDialogInScreen(dbfDlg);
          dbfDlg.setVisible(true);
        }

        if (isCanceled) {
          removeLastRecord();
          return false;
        } else {
          setDirtyShp(true);
          dirtyDbf = true;
          reloadLabels();
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Adds a link to the layer and opens the Dbf editor.
   *
   * @param link The link to add
   * @param newNumber The ID of the new link
   * @param numNode1 The ID of the origin node
   * @param numNode2 The ID of the destination node
   * @return True if added
   */
  public boolean addRecord(EsriPolyline link, int newNumber, int numNode1, int numNode2) {
    return addRecord(link, newNumber, numNode1, numNode2, true);
  }

  /**
   * Adds a link to the layer.
   *
   * @param link The link to add
   * @param newNumber The ID of the new link
   * @param numNode1 The ID of the origin node
   * @param numNode2 The ID of the destination node
   * @param displayGUI If true, opens the Dbf editor
   * @return True if added
   */
  public boolean addRecord(
      EsriPolyline link, int newNumber, int numNode1, int numNode2, boolean displayGUI) {

    link.putAttribute(0, new RealLink());
    OMGraphicList list = getEsriGraphicList();
    if (list != null) {
      synchronized (list) {
        if (!executeEditSql(
            "INSERT INTO "
                + JDBCUtils.getQuotedCompliantIdentifier(getTableName())
                + " ("
                + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM)
                + ", "
                + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NODE1)
                + ", "
                + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NODE2)
                + ") VALUES ("
                + newNumber
                + ", "
                + numNode1
                + ", "
                + numNode2
                + ")")) {
          return false;
        }
        list.add(link);
        invalidateSpatialIndex();
        updateNumIndex();
        getModel().addBlankRecord();

        // Set new number at the right place in the new record
        Double num = Double.valueOf(newNumber);
        getModel().setValueAt(num, getModel().getRowCount() - 1, NodusC.DBF_IDX_NUM);

        // Set style (default = 0)
        getModel()
            .setValueAt(Double.valueOf(0), getModel().getRowCount() - 1, NodusC.DBF_IDX_STYLE);

        // Set "enabled" (default = 1)
        getModel()
            .setValueAt(Double.valueOf(1), getModel().getRowCount() - 1, NodusC.DBF_IDX_ENABLED);

        // We also have to set the end nodes,
        Double node = Double.valueOf(numNode1);
        getModel().setValueAt(node, getModel().getRowCount() - 1, NodusC.DBF_IDX_NODE1);
        node = Double.valueOf(numNode2);
        getModel().setValueAt(node, getModel().getRowCount() - 1, NodusC.DBF_IDX_NODE2);
        addNumIndexForLastRecord();

        isCanceled = false;
        if (displayGUI) {
          // Now edit this new record
          graphicIndex = list.size() - 1;

          DbfEditDlg dbfDlg = new DbfEditDlg(this, graphicIndex, true);
          Point p = MouseInfo.getPointerInfo().getLocation();
          dbfDlg.setLocation(p);
          GUIUtils.keepDialogInScreen(dbfDlg);
          dbfDlg.setVisible(true);
        }

        if (isCanceled) {
          removeLastRecord();
          return false;
        } else {
          setDirtyShp(true);
          dirtyDbf = true;
          reloadLabels();
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Adds a node or link for which the record is known.
   *
   * @param graphic OMGraphic The node or link to add.
   * @param record ArrayList The record to associate to this new node or link.
   */
  public void addRecord(EsriPolyline graphic, List<Object> record) {
    insertRecord(graphic, record);
  }

  /**
   * Inserts a complete link record, publishing geometry only after the SQL write succeeds.
   *
   * @param graphic geometry of the new link
   * @param record complete attribute values in the layer's column order
   * @return true after updating SQL and in-memory state; false if the SQL insert fails
   */
  public boolean insertRecord(EsriPolyline graphic, List<Object> record) {
    String sqlStmt = "INSERT INTO ";
    sqlStmt += JDBCUtils.getQuotedCompliantIdentifier(getTableName()) + " VALUES( ";

    for (int i = 0; i < getModel().getColumnCount(); i++) {
      Object cell = record.get(i);
      byte type = getModel().getType(i);

      if (type == DbfTableModel.TYPE_NUMERIC) {
        if (getModel().getDecimalCount(i) > 0) {
          sqlStmt += JDBCUtils.getDouble(cell);
        } else {
          sqlStmt += JDBCUtils.getInt(cell);
        }
      } else {
        String s = cell.toString();
        sqlStmt += '\'' + s.replace("'", "''") + '\'';
      }

      if (i < getModel().getColumnCount() - 1) {
        sqlStmt += ", ";
      }
    }

    sqlStmt += ")";

    if (!executeEditSql(sqlStmt)) {
      return false;
    }
    graphic.putAttribute(0, new RealLink());
    getEsriGraphicList().add(graphic);
    invalidateSpatialIndex();
    getModel().addRecord(new ArrayList<>(record));
    updateNumIndex();

    reloadLabels();
    dirtyDbf = true;
    setDirtyShp(true);
    return true;
  }

  /**
   * Applies a SQL query to filter the objects to display.
   *
   * @param whereStmt A SQL query string ("WHERE ...")
   */
  public void applyWhereFilter(String whereStmt) {
    // Save the "where" statement
    this.whereStmt = whereStmt;
    nodusProject.setLocalProperty(tableName + NodusC.PROP_WHERESTMT, this.whereStmt);

    // Create complete query string
    String sqlstmt =
        "SELECT "
            + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM)
            + " FROM "
            + JDBCUtils.getQuotedCompliantIdentifier(tableName);

    // Add a where condition if it exists
    if (this.whereStmt.length() > 0) {
      sqlstmt += " WHERE " + this.whereStmt;
    }

    stylesMustBeRefreshed = true;
    hiddenByFilter.clear();

    /*
     * First prepare the existing list of graphics. If a "WHERE" statement is found in the query
     * string, all the graphics must be set to non-visible, then only the graphics that are in the
     *  result query set will be set to visible. If no "WHERE" statement is found, all the
     *  graphics are set to be visible.
     */
    if (sqlstmt.indexOf("WHERE") < 0) {
      setVisibility(true);
      legendSymbols = null;
      return;
    }

    /*
     * We have to query the database...
     */
    setVisibility(false);
    hiddenByFilter.addAll(getEsriGraphicList());

    try {
      // connect to database and execute query
      Connection con = nodusProject.getMainJDBCConnection();

      try (Statement stmt = con.createStatement();
          ResultSet rs = stmt.executeQuery(sqlstmt)) {

        // Retrieve result of query
        EsriGraphicList list = getEsriGraphicList();

        while (rs.next()) {
          // Index for 'num' in graphicList
          int index = getNumIndex(JDBCUtils.getInt(rs.getObject(1)));

          OMGraphic omGraphic = list.getOMGraphicAt(index);
          hiddenByFilter.remove(omGraphic);
          omGraphic.setVisible(true);
        }
      }

    } catch (Exception ex) {
      JOptionPane.showMessageDialog(
          null,
          ex.toString(),
          i18n.get(NodusEsriLayer.class, "SQL_error", "SQL error"),
          JOptionPane.ERROR_MESSAGE);
    } finally {
      legendSymbols = null;
    }
  }

  /** Attach the rendering style to all the graphics of the list. */
  public synchronized void attachStyles() {
    EsriGraphicList list = getEsriGraphicList();
    Iterator<OMGraphic> lit = list.iterator();
    int index = 0;

    while (lit.hasNext()) {
      OMGraphic omGraphic = lit.next();
      omGraphic.setSelected(false);
      attachStyle(omGraphic, index);
      index++;
    }
    getLegendSymbols();
  }

  /**
   * Set the rendering style to a given OMGraphic.
   *
   * @param omGraphic The graphic to which the style must be attached.
   * @param index The index of this graphic in the graphic list.
   */
  public synchronized void attachStyle(OMGraphic omGraphic, int index) {
    legendSymbols = null;

    omGraphic.setVisible(!hiddenByFilter.contains(omGraphic));
    if (!omGraphic.isVisible()) {
      return;
    }

    NodusOMGraphic model = getStyle(omGraphic, index);

    if (model == null) {
      return;
    }

    float scale = getNodusMapPanel().getMapBean().getScale();
    float renderingThreshold = getNodusMapPanel().getRenderingScaleThreshold();

    // Only display basic geometry with a color
    if (!renderStyles || (scale > renderingThreshold && renderingThreshold != -1)) {
      if (omGraphic instanceof EsriPolyline) {
        // Draw 1 pixel line, with default color
        EsriPolyline epl = (EsriPolyline) omGraphic;
        epl.setStroke(new BasicStroke(1));
        epl.setLinePaint(model.getDefaultLinePaint());
        epl.setMatted(false);
      } else {
        /*
         * Draw a small empty rectangle, with default color
         */
        EsriPoint point = (EsriPoint) omGraphic;
        point.setOval(false);
        point.setRadius(2);
        point.setLinePaint(model.getDefaultLinePaint());
        point.setFillPaint(null);
      }
      return;
    }

    if (omGraphic instanceof EsriPolyline) {
      /* Render links */
      EsriPolyline epl = (EsriPolyline) omGraphic;
      Paint lineColor = model.getLineColor();
      Paint matingColor = model.getMattingPaint();

      /*
       * If a result is attached to this graphic, create a new stroke with the width
       *  stored as result.
       */
      if (displayResults) {

        RealLink rl = (RealLink) omGraphic.getAttribute(0);

        if (rl.getSize() != 0) {
          float width = rl.getSize();
          lineColor = model.getResultLinePaint(width < 0);

          /* Make a visual difference between positive and negative values,
           * using the alternative colors.
           */
          if (width < 0) {
            width *= -1;
            matingColor = model.getAltMattingPaint();
          }

          BasicStroke bs = (BasicStroke) model.getStroke();
          epl.setStroke(
              new BasicStroke(
                  width,
                  bs.getEndCap(),
                  bs.getLineJoin(),
                  bs.getMiterLimit(),
                  bs.getDashArray(),
                  bs.getDashPhase()));
          epl.setVisible(true);
        } else {
          epl.setVisible(false);
        }
      } else {
        epl.setStroke(model.getStroke());
      }

      epl.setLinePaint(lineColor);
      epl.setMattingPaint(matingColor);
      epl.setMatted(model.isMatted());
    } else {
      /* Render nodes */
      EsriPoint p = (EsriPoint) omGraphic;
      int radius;

      Paint lineColor = model.getLineColor();
      Paint fillColor = model.getFillColor();

      if (displayResults) {
        RealNetworkObject rnbo = (RealNetworkObject) omGraphic.getAttribute(0);
        radius = (int) rnbo.getSize();

        if (radius == 0) {
          p.setVisible(false);
        } else {
          /*
           * Make a visual difference between positive and negative values,
           * using the alternative colors.
           */
          if (radius < 0) {
            radius *= -1;
            lineColor = model.getAltLinePaint();
            fillColor = model.getAltFillPaint();
          }
        }
      } else {
        radius = model.getRadius();
      }

      p.setRadius(radius);
      p.setLinePaint(lineColor);
      p.setFillPaint(fillColor);
      p.setOval(model.isOval());
      p.setStroke(model.getStroke());
    }
  }

  /** Releases layer-specific references and collections when the project is closed. */
  @Override
  public synchronized void dispose() {
    disposed = true;
    isReady = false;
    dirtyDbf = false;
    dirtyShp = false;
    displayResults = false;
    legendSymbols = null;
    stylesMustBeRefreshed = true;
    previousScale = -1;

    if (linksToRemove != null) {
      linksToRemove.clear();
      linksToRemove = null;
    }

    if (numIndex != null) {
      numIndex.clear();
    }

    layerVarName = null;
    nodusLocationHandler = null;
    nodusProject = null;
    tableName = null;
    tablePath = null;
    thisNodusEsriLayer = null;
    whereStmt = "";
    hiddenByFilter.clear();

    super.dispose();
  }

  /**
   * This methods updates the styles depending in the rendering scale threshold before calling the
   * original method.
   */
  @Override
  public void doPrepare() {
    isReady = false;

    if (disposed || nodusProject == null) {
      return;
    }

    float currentScale = getNodusMapPanel().getMapBean().getScale();
    float renderingScaleThreshold = getNodusMapPanel().getRenderingScaleThreshold();

    // First call
    if (stylesMustBeRefreshed) {
      previousScale = currentScale;
      previousRenderingScaleThreshold = renderingScaleThreshold;
    } else {
      if (previousRenderingScaleThreshold != renderingScaleThreshold) {
        stylesMustBeRefreshed = true;
        previousRenderingScaleThreshold = renderingScaleThreshold;
      } else {
        if (previousScale > renderingScaleThreshold && currentScale <= renderingScaleThreshold) {
          stylesMustBeRefreshed = true;
        } else {
          if (previousScale <= renderingScaleThreshold && currentScale > renderingScaleThreshold) {
            stylesMustBeRefreshed = true;
          }
        }
        previousScale = currentScale;
      }
    }

    if (stylesMustBeRefreshed) {
      attachStyles();
      stylesMustBeRefreshed = false;
    }

    isReady = true;
    super.doPrepare();
  }

  @Override
  public void paint(Graphics graphics) {
    super.paint(graphics);

    if (disposed || nodusProject == null || !(getEsriGraphicList() instanceof EsriPolylineList)) {
      return;
    }

    ServiceHandler serviceHandler = nodusProject.getServiceHandler();
    if (serviceHandler != null && serviceHandler.isGUIVisible()) {
      serviceHandler.renderCurrentServiceOverlay(graphics, getVisibleEsriGraphicList());
    }
  }

  /** Called by getGUI(). Displays the table model and allows to edit its structure */
  private void editTableStructure() {

    NodusMetaDbfTableModel.logger.setLevel(Level.OFF);

    NodusDbfTableModel ndtm = new NodusDbfTableModel(this);
    String dbfFile = tablePath + tableName + NodusC.TYPE_DBF;
    ndtm.showGUI(dbfFile, DbfTableModel.MODIFY_COLUMN_MASK | DbfTableModel.DONE_MASK);
  }

  /**
   * Commits an update statement to the DBMS.
   *
   * @param sqlStmt The SQL update sentence.
   */
  public void executeUpdateSqlStmt(final String sqlStmt) {
    try {
      Connection con = nodusProject.getMainJDBCConnection();

      try (Statement stmt = con.createStatement()) {
        stmt.executeUpdate(sqlStmt);
      }
    } catch (Exception ex) {
      System.out.println(ex.toString());
    }
  }

  private boolean executeEditSql(String sql) {
    try (Statement statement = nodusProject.getMainJDBCConnection().createStatement()) {
      statement.executeUpdate(sql);
      return true;
    } catch (java.sql.SQLException error) {
      reportEditError(error);
      return false;
    }
  }

  /**
   * Captures appended records and optionally one existing record for a compound edit. The caller
   * must roll back SQL separately before restoring this in-memory state.
   *
   * @param row Existing row to capture, or -1 for an append-only edit
   * @return State to restore if the compound edit fails
   */
  public EditState captureEditState(int row) {
    return new EditState(row);
  }

  /** In-memory checkpoint for an append or a single-record replacement. */
  public final class EditState {
    private final int count = getModel().getRowCount();
    private final boolean savedDirtyShp = dirtyShp;
    private final boolean savedDirtyDbf = dirtyDbf;
    private final int row;
    private final List<Object> record;
    private final OMGraphic graphic;

    private EditState(int row) {
      this.row = row;
      record = row < 0 ? null : new ArrayList<>(getModel().getRecord(row));
      graphic = row < 0 ? null : getEsriGraphicList().getOMGraphicAt(row);
    }

    /** Restores geometry, attributes, identifier indexes and dirty flags after SQL rollback. */
    public void restore() {
      EsriGraphicList list = getEsriGraphicList();
      while (getModel().getRowCount() > count) {
        getModel().remove(getModel().getRowCount() - 1);
      }
      while (list.size() > count) {
        hiddenByFilter.remove(list.getOMGraphicAt(list.size() - 1));
        list.remove(list.size() - 1);
      }
      if (row >= 0) {
        list.setOMGraphicAt(graphic, row);
        for (int column = 0; column < record.size(); column++) {
          getModel().setValueAt(record.get(column), row, column);
        }
      }
      updateNumIndex();
      invalidateSpatialIndex();
      dirtyShp = savedDirtyShp;
      dirtyDbf = savedDirtyDbf;
      reloadLabels();
    }
  }

  /**
   * Replaces one link and its attributes after successfully updating its SQL row.
   *
   * @param row zero-based index of the existing link in the layer
   * @param graphic replacement link geometry
   * @param record replacement attribute values in the layer's column order
   * @return true after updating SQL and in-memory state; false if the SQL update fails
   */
  public boolean replaceRecord(int row, EsriPolyline graphic, List<Object> record) {
    StringBuilder sql =
        new StringBuilder("UPDATE ")
            .append(JDBCUtils.getQuotedCompliantIdentifier(getTableName()))
            .append(" SET ");
    for (int i = 0; i < record.size(); i++) {
      if (i > 0) {
        sql.append(", ");
      }
      sql.append(JDBCUtils.getQuotedCompliantIdentifier(getModel().getColumnName(i))).append('=');
      Object cell = record.get(i);
      if (getModel().getType(i) == DbfTableModel.TYPE_NUMERIC) {
        if (getModel().getDecimalCount(i) > 0) {
          sql.append(JDBCUtils.getDouble(cell));
        } else {
          sql.append(JDBCUtils.getInt(cell));
        }
      } else {
        sql.append('\'').append(cell.toString().replace("'", "''")).append('\'');
      }
    }
    sql.append(" WHERE ")
        .append(JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM))
        .append('=')
        .append(JDBCUtils.getInt(getModel().getValueAt(row, NodusC.DBF_IDX_NUM)));
    if (!executeEditSql(sql.toString())) {
      return false;
    }
    getEsriGraphicList().setOMGraphicAt(graphic, row);
    for (int i = 0; i < record.size(); i++) {
      getModel().setValueAt(record.get(i), row, i);
    }
    updateNumIndex();
    attachStyle(graphic, row);
    setDirtyShp(true);
    dirtyDbf = true;
    return true;
  }

  /**
   * Reports a failed network edit. Tests can capture the error without opening a dialog.
   *
   * @param error failure encountered while writing the edit to the database
   */
  protected void reportEditError(Exception error) {
    JOptionPane.showMessageDialog(
        null,
        error.toString(),
        i18n.get(NodusEsriLayer.class, "SQL_error", "SQL error"),
        JOptionPane.ERROR_MESSAGE);
  }

  /**
   * Creates a new shape file that contains a subset of the one associated with this layer. The
   * WHERE statement is used in a SQL query to filter the shapes to extract.
   *
   * @param toFile Name of the new shapefile to create
   * @param whereStmt SQL where statement used to filter the shapes to export
   * @return True on success.
   */
  public boolean extract(String toFile, String whereStmt) {

    // Create query string
    String sqlstmt =
        "SELECT "
            + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM)
            + " FROM "
            + tableName
            + " WHERE "
            + whereStmt;

    // Create an EsriGraphic list that will hold the shapes to save
    EsriGraphicList egl;

    if (getType() == SHAPE_TYPE_POLYLINE) {
      egl = new EsriPolylineList();
    } else {
      egl = new EsriPointList();
    }

    // Create a dbfTableModel for the shapes to save
    DbfTableModel tableModel = getModel().headerClone();

    try {
      // connect to database and execute query
      Connection con = nodusProject.getMainJDBCConnection();

      try (Statement stmt = con.createStatement();
          ResultSet rs = stmt.executeQuery(sqlstmt)) {

        // Retrieve result of query
        EsriGraphicList list = getEsriGraphicList();

        while (rs.next()) {
          // Index for 'num' in graphicList
          int index = getNumIndex(JDBCUtils.getInt(rs.getObject(1)));

          // Get graphic and save it in list
          OMGraphic omGraphic = list.getOMGraphicAt(index);
          egl.add(omGraphic);

          // Get dbf record and save it in table
          tableModel.addRecord(getModel().getRecord(index));
        }
      }
    } catch (Exception ex) {
      JOptionPane.showMessageDialog(
          null,
          ex.getMessage(),
          i18n.get(NodusEsriLayer.class, "SQL_error", "SQL error"),
          JOptionPane.ERROR_MESSAGE);

      return false;
    }

    /*
     * Save the extracted shapes, but save dbf file separately as openMap routine is broken...
     */
    EsriShapeExport exporter = new EsriShapeExport(egl, (DbfTableModel) null, tablePath + toFile);
    exporter.setWriteDBF(false);
    exporter.export();
    egl.clear();

    // Save the dbf file
    ExportDBF.exportTable(nodusProject, toFile + NodusC.TYPE_DBF, tableModel);

    return true;
  }

  /** Reject invalid numeric attributes before any legacy repairs can modify the layer. */
  private void validateNumericAttributes(DbfTableModel model) {
    for (int column = 0; column < model.getColumnCount(); column++) {
      char type = (char) model.getType(column);
      if (type != 'N' && type != 'F') {
        continue;
      }
      for (int row = 0; row < model.getRowCount(); row++) {
        Object value = model.getValueAt(row, column);
        if (value instanceof Number && Double.isFinite(((Number) value).doubleValue())) {
          continue;
        }
        String layer = tableName == null ? getName() : tableName;
        String file =
            tablePath == null
                ? layer + NodusC.TYPE_DBF
                : Path.of(tablePath, layer + NodusC.TYPE_DBF).toString();
        String found =
            value == null || (value instanceof String && ((String) value).isBlank())
                ? i18n.get(NodusEsriLayer.class, "Empty_numeric_value", "empty")
                : String.valueOf(value);
        throw new LayerAttributeException(
            MessageFormat.format(
                i18n.get(
                    NodusEsriLayer.class,
                    "Invalid_numeric_attribute",
                    "Cannot open layer \"{0}\".\nDBF: {1}\nRecord: {2}; field: {3}"
                        + "\nExpected a finite numeric value; found {4}."
                        + "\nCorrect the DBF value, then reopen the project."),
                layer,
                file,
                row + 1,
                model.getColumnName(column),
                found));
      }
    }
  }

  /** Validate numeric values, then normalize legacy dates and logical fields. */
  private void fixDBFFile() {
    DbfTableModel tm = getModel();
    validateNumericAttributes(tm);

    SimpleDateFormat dateFormat = new SimpleDateFormat("yyyyMMdd");
    dateFormat.setLenient(false);
    String defaultDate = dateFormat.format(new Date(0));

    boolean mustBeFixed = false;

    for (int col = 0; col < tm.getColumnCount(); col++) {
      char type = (char) tm.getType(col);

      for (int row = 0; row < tm.getRowCount(); row++) {
        Object o = tm.getValueAt(row, col);
        // Replace unset dates with default standard value
        if (type == DbfTableModel.TYPE_DATE) {
          try {
            dateFormat.parse(o instanceof String ? (String) o : "");
          } catch (ParseException pe) {
            tm.setValueAt(defaultDate, row, col);
            mustBeFixed = true;
          }
        }
      }
    }

    // Convert DBF Logical to SQL NUMERIC as all DBMS's don't support booleans
    for (int col = 0; col < tm.getColumnCount(); col++) {
      char type = (char) tm.getType(col);
      if (type == DbfTableModel.TYPE_LOGICAL) {
        mustBeFixed = true;
        tm.setType(col, DbfTableModel.TYPE_NUMERIC);
        tm.setLength(col, 1);
        tm.setDecimalCount(col, (byte) 0);

        // Change logical values to 1 (true) or 0 (false)
        for (int row = 0; row < tm.getRowCount(); row++) {
          Object o = tm.getValueAt(row, col);
          if ("T".equals(o)) {
            tm.setValueAt(Double.valueOf(1.0), row, col);
          } else {
            tm.setValueAt(Double.valueOf(0.0), row, col);
          }
        }
      }
    }

    if (mustBeFixed) {
      ExportDBF.exportTable(nodusProject, tableName + NodusC.TYPE_DBF, tm);

      // Force reimport in SQL database
      JDBCUtils.dropTable(tableName);
    }
  }

  /**
   * Fix non standard ShapeFiles, written by OpenMap.
   *
   * @param shapeFileName The name of the shapefile
   */
  private void fixShapeFile(String shapeFileName) {

    try {
      URL shx = PropUtils.getResourceOrFileOrURL(shapeFileName + ".shx");
      int[][] index;

      try (InputStream is = shx.openStream()) {
        ShxInputStream pis = new ShxInputStream(is);
        index = pis.getIndex();
      }

      // Do not test empty shapefiles
      if (index[0].length == 0) {
        return;
      }

      try (RandomAccessFile raf = new RandomAccessFile(shapeFileName + ".shp", "rw")) {
        raf.seek(24);
        int contentLength = raf.readInt();

        int indexedContentLength = index[0][index[0].length - 1] + index[1][index[1].length - 1];

        if (contentLength != indexedContentLength) {
          raf.seek(24);
          raf.writeInt(indexedContentLength);
        }
      }

    } catch (Exception e) {
      e.printStackTrace();
    }
  }

  /**
   * Get the index of the "copied" record.
   *
   * @return int Index of the record to copy.
   */
  public int getCopyRecordIndex() {
    return copyRecordIndex;
  }

  /**
   * Returns the state of the display of the DbfTooltips.
   *
   * @return boolean True if the Dbf tooltips must be displayed.
   */
  public boolean getDisplayDbfToolTips() {
    return displayDbfTooltips;
  }

  /**
   * Display the properties dialog.
   *
   * @return Component
   */
  @Override
  public Component getGUI() {

    final JPanel holder = new JPanel(new GridLayout(0, 1));

    JButton selectProperties =
        new JButton(i18n.get(NodusEsriLayer.class, "Select_properties", "Select properties"));
    GUIUtils.setToolTip(
        selectProperties,
        NodusEsriLayer.class,
        "selectProperties",
        "Choose which attributes and results this layer displays.");

    holder.add(selectProperties);
    selectProperties.addActionListener(
        new ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            SelectPropertiesDlg dlg = new SelectPropertiesDlg(thisNodusEsriLayer);

            // Hide the GUI
            Component c = holder.getParent();
            while (c != null) {
              c.setVisible(false);
              c = c.getParent();
            }
            dlg.setVisible(true);
          }
        });

    JButton editDatabase =
        new JButton(i18n.get(NodusEsriLayer.class, "Table_content", "Table content and structure"));
    GUIUtils.setToolTip(
        editDatabase,
        NodusEsriLayer.class,
        "editDatabase",
        "Open the layer attribute table and edit its structure.");
    holder.add(editDatabase);
    editDatabase.addActionListener(
        new ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            // Hide the GUI
            Component c = holder.getParent();
            while (c != null) {
              c.setVisible(false);
              c = c.getParent();
            }
            editTableStructure();
          }
        });

    return holder;
  }

  /**
   * Returns the name of the variable that will represent this layer in the cost functions.
   *
   * <p>The variable itself can contain a 0 or 1 value.
   *
   * <p>A cost function can thus be related to the layer in which an object is stored. For instance,
   * if variable name is "MyLayer", a cost function could be "MyLayer*(someCostExpression) +
   * (1-MyLayer)*(SomeOtherCostExpression)". Thus, "SomeCostExpression" will be applied to the
   * objects of MyLayer and "SomeOtherCostExpression" to objects belonging to other layers
   *
   * @return The "layer" variable name.
   */
  public String getLayerVariableName() {
    if (layerVarName == null) {
      String key = getTableName() + NodusC.PROP_VARIABLE_NAME;
      layerVarName = nodusProject.getLocalProperty(key, getTableName());
    }

    return layerVarName;
  }

  /**
   * Returns the NodusLocationHandler associated to this layer.
   *
   * @return NodusLocationHandler
   */
  public NodusLocationHandler getLocationHandler() {
    return nodusLocationHandler;
  }

  /**
   * Computes total length of a Polyline expressed in kilometers.
   *
   * @param epl EsriPolyline
   * @param unit Length
   * @return float
   */
  public static float getLength(EsriPolyline epl, Length unit) {
    float length = 0;
    double[] ll = epl.getLatLonArray();
    int nbPairs = ll.length / 2;

    for (int k = 0; k < nbPairs - 1; k++) {
      length +=
          GreatCircle.sphericalDistance(ll[k * 2], ll[k * 2 + 1], ll[k * 2 + 2], ll[k * 2 + 3]);
    }

    return unit.fromRadians(length);
  }

  /**
   * Returns the main frame this layer belongs to.
   *
   * @return nodusMapPanel
   */
  public NodusMapPanel getNodusMapPanel() {
    return nodusProject.getNodusMapPanel();
  }

  /**
   * Returns a HashMap which retrieved the index (position) of a given node or link ID in the
   * ShapeFile.
   *
   * @return The HashMap.
   */
  public HashMap<Integer, Integer> getIndex() {
    return numIndex;
  }

  /**
   * Retrieves the index of an object in the ShapeFile from the "num" field in the .dbf file. Return
   * -1 if not found.
   *
   * @param num The ID of a node or link.
   * @return The index of the object in the ShapeFile.
   */
  public int getNumIndex(int num) {
    if (numIndex.size() == 0) {
      updateNumIndex();
    }

    Object o = numIndex.get(Integer.valueOf(num));

    if (o == null) {
      return -1;
    }

    Integer index = (Integer) o;

    return index.intValue();
  }

  /**
   * Returns the Style of a give OMGraphic, embedded in a NodusOmGraphic.
   *
   * @param omg OMGraphic
   * @param index int
   * @return NodusOMGraphic
   */
  public NodusOMGraphic getStyle(OMGraphic omg, int index) {
    int style = 0;

    List<Object> values = getModel().getRecord(index);

    style = (int) Float.parseFloat(values.get(NodusC.DBF_IDX_STYLE).toString());

    int nbStyles = nodusProject.getNbStyles(omg);

    if (nbStyles > 0) {
      if (style < 0 || style >= nbStyles) {
        System.err.println(NodusC.DBF_STYLE + " value out of bounds");

        return null;
      }
    }

    return nodusProject.getStyle(omg, style);
  }

  /**
   * Returns the state of the display of the style rendering.
   *
   * @return boolean True if the styles of the graphics must be rendered.
   */
  public boolean getStyleRendering() {
    return renderStyles;
  }

  /**
   * Returns the name of the shape files (without any path or extensions).
   *
   * @return String
   */
  public String getTableName() {
    return tableName;
  }

  /**
   * Returns the path to the shape files.
   *
   * @return String
   */
  public String getTablePath() {
    return tablePath;
  }

  /**
   * Returns a string representing the content of the .dbf record of a given graphic. The returned
   * string is HTML code, or null if the tooltips must not be displayed.
   *
   * @param omg The graphic for which the description must be displayed.
   * @return String HTML code or null.
   */
  @Override
  public String getToolTipTextFor(OMGraphic omg) {

    if (displayDbfTooltips) {
      return super.getToolTipTextFor(omg);
    } else {
      return null;
    }
  }

  /**
   * Returns the type (PolyLine or Point) of the graphics stored in this layer.
   *
   * @return SHAPE_TYPE_POLYLINE or SHAPE_TYPE_POINT.
   */
  @Override
  public int getType() {
    int type = SHAPE_TYPE_POLYLINE;
    EsriGraphicList egl = getEsriGraphicList();

    if (egl instanceof EsriPointList) {
      type = SHAPE_TYPE_POINT;
    }

    return type;
  }

  /**
   * Returns the current WHERE statement used to filter the graphics to display.
   *
   * @return String
   */
  public String getWhereStmt() {
    return whereStmt;
  }

  /**
   * Tests if the OmGraphics, the table model.
   *
   * @return True if something was modified since last save.
   */
  public boolean isDirty() {
    if (dirtyShp || dirtyDbf) {
      return true;
    }

    return false;
  }

  /**
   * Returns the state of the "results" display.
   *
   * @return True if the layer currently displays a "result" (OD or assignment).
   */
  public boolean isDisplayResults() {
    return displayResults;
  }

  /**
   * Returns the state of the layer.
   *
   * @return True if the graphics are ready to be displayed.
   */
  public boolean isReady() {
    return isReady;
  }

  /**
   * Tests the existence of a given node or link number.
   *
   * @param num int
   * @return True if objet ID "num" exists in this layer.
   */
  public boolean numExists(int num) {
    if (numIndex == null) {
      updateNumIndex();
    }

    Integer n = Integer.valueOf(num);

    if (numIndex != null && numIndex.get(n) == null) {
      return false;
    }

    return true;
  }

  /** Removes all the links for which node1 = node2 (loops). */
  public void purgeLinks() {
    if (linksToRemove != null) {
      Iterator<Integer> it = linksToRemove.iterator();
      logger.info("Purge project");
      while (it.hasNext()) {
        Integer linkNum = it.next();

        // Get index of object to remove
        Integer idx = numIndex.get(linkNum);

        if (idx != null) {
          System.out.println(
              MessageFormat.format(
                  i18n.get(NodusEsriLayer.class, "Removing_link", "Removing link {0}"),
                  linkNum.intValue()));
          removeRecord(idx.intValue(), false);
        }
      }

      linksToRemove.clear();
      linksToRemove = null;
      System.gc();
    }
  }

  /** Forces the associated LocationHandler to reload its data. */
  public void reloadLabels() {
    if (nodusLocationHandler != null) {
      if (nodusLocationHandler.isShowLocations() || nodusLocationHandler.isShowNames()) {
        nodusLocationHandler.reset();
        nodusLocationHandler.reloadData();
        nodusLocationHandler.getLayer().doPrepare();
      }
    }
  }

  /**
   * Removes the last created record. Used when an edit operation on a new created link or nodes is
   * canceled.
   */
  void removeLastRecord() {
    // Find index and num of last recoord
    int index = getModel().getRowCount() - 1;

    // Remove the shape in list
    EsriGraphicList list = getEsriGraphicList();

    synchronized (list) {
      hiddenByFilter.remove(list.getOMGraphicAt(index));
      list.remove(index);
      invalidateSpatialIndex();
    }

    // Keep the ID of the record for further use
    int num = JDBCUtils.getInt(getModel().getValueAt(index, NodusC.DBF_IDX_NUM));

    // Remove the dbf record in memory
    getModel().remove(index);

    updateNumIndex();

    // Remove the dbf record in the database table
    String sqlStmt =
        "DELETE FROM "
            + JDBCUtils.getQuotedCompliantIdentifier(getTableName())
            + " WHERE "
            + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM)
            + " = "
            + num;
    executeUpdateSqlStmt(sqlStmt);
  }

  /**
   * Removes the given graphic.
   *
   * @param index The index of the graphic to remove.
   */
  public void removeRecord(int index) {
    removeRecord(index, true);
  }

  /**
   * Removes the given graphic.
   *
   * @param index The index of the graphic to remove.
   * @param refreshLabels If true, forces the labels to be refreshed.
   */
  public void removeRecord(int index, boolean refreshLabels) {
    EsriGraphicList list = getEsriGraphicList();

    synchronized (list) {
      int num = JDBCUtils.getInt(getModel().getValueAt(index, NodusC.DBF_IDX_NUM));

      String sqlStmt =
          "DELETE FROM "
              + JDBCUtils.getQuotedCompliantIdentifier(getTableName())
              + " WHERE "
              + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM)
              + " = "
              + num;
      if (!executeEditSql(sqlStmt)) {
        return;
      }
      hiddenByFilter.remove(list.getOMGraphicAt(index));
      list.remove(index);
      getModel().remove(index);
      updateNumIndex();
      setDirtyShp(true);
      dirtyDbf = true;
    }

    if (refreshLabels) {
      reloadLabels();
    }
  }

  /**
   * Removes rows in one batch, preserving the order and object identity of the surviving records.
   * Unlike repeated {@link #removeRecord(int)}, this compacts the lists and rebuilds the identifier
   * index once. All SQL deletes must succeed before any in-memory state is changed.
   *
   * @param indices zero-based row positions before this call; duplicate positions are ignored
   * @param refreshLabels whether to refresh labels once after compaction
   * @throws SQLException if deletion fails; SQL is rolled back to the batch's savepoint
   * @throws IndexOutOfBoundsException if any position is outside the current model
   */
  public void removeRecords(Collection<Integer> indices, boolean refreshLabels)
      throws SQLException {
    EsriGraphicList list = getEsriGraphicList();
    synchronized (list) {
      DbfTableModel model = getModel();
      int count = model.getRowCount();
      BitSet removed = new BitSet(count);
      for (int index : indices) {
        if (index < 0 || index >= count) {
          throw new IndexOutOfBoundsException("Invalid layer row: " + index);
        }
        removed.set(index);
      }
      if (removed.isEmpty()) {
        return;
      }
      deleteRecordBatch(model, removed);

      List<List<Object>> survivors = new ArrayList<>(count - removed.cardinality());
      for (int row = 0; row < count; row++) {
        OMGraphic graphic = list.getOMGraphicAt(row);
        if (removed.get(row)) {
          hiddenByFilter.remove(graphic);
        } else {
          list.setOMGraphicAt(graphic, survivors.size());
          survivors.add(model.getRecord(row));
        }
      }
      // Removing only from the tail avoids repeated shifts in OpenMap's array-backed lists.
      while (list.size() > survivors.size()) {
        list.remove(list.size() - 1);
      }
      while (model.getRowCount() > 0) {
        model.remove(model.getRowCount() - 1);
      }
      for (List<Object> record : survivors) {
        model.addRecord(record);
      }
      updateNumIndex();
      setDirtyShp(true);
      dirtyDbf = true;
      model.fireTableDataChanged();
    }
    if (refreshLabels) {
      reloadLabels();
    }
  }

  /** Deletes a bounded batch without committing or rolling back earlier caller-owned work. */
  private void deleteRecordBatch(DbfTableModel model, BitSet removed) throws SQLException {
    Connection connection = nodusProject.getMainJDBCConnection();
    boolean autoCommit = connection.getAutoCommit();
    boolean restoreAutoCommit = autoCommit;
    Savepoint savepoint = null;
    try {
      if (autoCommit) {
        connection.setAutoCommit(false);
      }
      savepoint = connection.setSavepoint();
      String sql =
          "DELETE FROM "
              + JDBCUtils.getQuotedCompliantIdentifier(getTableName())
              + " WHERE "
              + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM)
              + " IN (";
      int batchSize = Math.min(NodusC.MAXBATCHSIZE, nodusProject.getSqlBatchSize());
      List<Integer> numbers = new ArrayList<>(batchSize);
      for (int row = removed.nextSetBit(0); row >= 0; row = removed.nextSetBit(row + 1)) {
        numbers.add(JDBCUtils.getInt(model.getValueAt(row, NodusC.DBF_IDX_NUM)));
        if (numbers.size() == batchSize) {
          deleteRecordNumbers(connection, sql, numbers);
          numbers.clear();
        }
      }
      if (!numbers.isEmpty()) {
        deleteRecordNumbers(connection, sql, numbers);
      }
      if (autoCommit) {
        connection.commit();
      } else {
        connection.releaseSavepoint(savepoint);
      }
    } catch (SQLException | RuntimeException error) {
      try {
        if (savepoint != null) {
          connection.rollback(savepoint);
        } else if (autoCommit) {
          connection.rollback();
        }
      } catch (SQLException recovery) {
        restoreAutoCommit = false;
        error.addSuppressed(recovery);
      }
      throw error;
    } finally {
      if (restoreAutoCommit) {
        connection.setAutoCommit(true);
      }
    }
  }

  /** Deletes a set of IDs together, avoiding one table scan per row on unindexed layer tables. */
  private static void deleteRecordNumbers(Connection connection, String prefix, List<Integer> ids)
      throws SQLException {
    String sql = prefix + String.join(",", Collections.nCopies(ids.size(), "?")) + ")";
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < ids.size(); i++) {
        statement.setInt(i + 1, ids.get(i));
      }
      statement.executeUpdate();
    }
  }

  /**
   * The rollback mechanism just deletes the SQL table associated with the .dbf file. In order to
   * keep the .dbf file and the SQL table synchronized, the latest must be deleted if the user
   * decides not to save the changes he made into the dbfTable.
   */
  public void rollback() {
    if (dirtyDbf) {
      JDBCUtils.dropTable(getTableName());
    }
  }

  /**
   * The Save method writes the data into .shp, .shx and .dbf files. It also updates the imported
   * .dbf tables.
   */
  public void save() {
    if (!saveChanges()) {
      throw new IllegalStateException("Could not save layer " + tableName);
    }
  }

  /**
   * Saves changed sidecars as a recoverable set, retaining dirty state on any failure.
   *
   * @return true if the layer was already clean or all changed sidecars were saved
   */
  public synchronized boolean saveChanges() {
    if (!isDirty()) {
      return true;
    }
    if (!ProjectConnectionStatus.canSaveNetworkEdits(nodusProject)) {
      return false;
    }
    nodusProject.getNodusMapPanel().setBusy(true);
    try {
      Path directory = Path.of(nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH));
      try (LayerFileSave save = createFileSave(directory)) {
        if (dirtyShp) {
          Path shp = save.stage(tableName + NodusC.TYPE_SHP);
          Path shx = save.stage(tableName + NodusC.TYPE_SHX);
          EsriGraphicList graphics = getEsriGraphicList();
          if (getModel().getRowCount() == 0) {
            graphics =
                getType() == SHAPE_TYPE_POLYLINE ? new EsriPolylineList() : new EsriPointList();
          }
          try (OutputStream geometry = Files.newOutputStream(shp);
              OutputStream index = Files.newOutputStream(shx)) {
            int[][] offsets = new ShpOutputStream(geometry).writeGeometry(graphics);
            new ShxOutputStream(index).writeIndex(offsets, graphics.getType());
          }
        }
        if (dirtyDbf
            && !ExportDBF.exportFile(
                save.stage(tableName + NodusC.TYPE_DBF), getModel(), dbfCharset)) {
          throw new IOException("Could not write attributes for layer " + tableName);
        }
        if (dirtyDbf) {
          DbfFiles.writeCpg(
              save.stage(
                  DbfFiles.cpg(directory.resolve(tableName + NodusC.TYPE_DBF))
                      .getFileName()
                      .toString()),
              dbfCharset);
        }
        save.commit();
      }
      dirtyShp = false;
      dirtyDbf = false;
      return true;
    } catch (Exception error) {
      reportSaveError(error);
      return false;
    } finally {
      nodusProject.getNodusMapPanel().setBusy(false);
    }
  }

  /**
   * Creates the file replacement transaction used by this layer.
   *
   * @param directory project directory containing the layer files
   * @return a transaction for staging and replacing this layer's files
   * @throws IOException if recovery or staging directory creation fails
   */
  protected LayerFileSave createFileSave(Path directory) throws IOException {
    return new LayerFileSave(directory, tableName);
  }

  /**
   * Reports save errors without discarding the edited layer.
   *
   * @param error the failure that prevented the save
   */
  protected void reportSaveError(Exception error) {
    TableImport.reportError(error);
  }

  /**
   * Saves a given record in the database.
   *
   * @param num The ID of the node or link to save
   */
  void saveRecord(int num) {
    Object cell;
    String sqlStmt = "UPDATE ";
    sqlStmt += JDBCUtils.getQuotedCompliantIdentifier(getTableName()) + " SET ";

    for (int i = 0; i < getModel().getColumnCount(); i++) {
      sqlStmt += JDBCUtils.getQuotedCompliantIdentifier(getModel().getColumnName(i)) + '=';
      cell = getModel().getValueAt(graphicIndex, i);

      byte type = getModel().getType(i);

      if (type == DbfTableModel.TYPE_NUMERIC) {
        if (getModel().getDecimalCount(i) > 0) {
          sqlStmt += JDBCUtils.getDouble(cell);
        } else {
          sqlStmt += JDBCUtils.getInt(cell);
        }
      } else {
        sqlStmt += '\'' + cell.toString().replace("'", "''") + '\'';
      }

      if (i < getModel().getColumnCount() - 1) {
        sqlStmt += ", ";
      }
    }

    sqlStmt += " WHERE " + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_NUM) + " = " + num;
    executeUpdateSqlStmt(sqlStmt);
    setDirtyDbf(true);
  }

  /**
   * Intercepts <i>mouseClicked </i> events to display a <b>DbfDlg </b> in order to edit the DBF
   * record associated with the selected shape.
   *
   * <p>A double click opens the DBF editor.
   *
   * <p>A single click, while the service editor is listening, adds or removes the graphic to the
   * service.
   *
   * @param omgl The graphic to select.
   */
  @Override
  public void select(OMGraphicList omgl) {
    EsriGraphicList list = getEsriGraphicList();

    ServiceHandler serviceEditor = nodusProject.getServiceHandler();
    graphicIndex = -1;

    MouseEvent me = getMouseEventInterpreter().getCurrentMouseEvent();

    if (list != null && omgl != null && !omgl.isEmpty()) {

      OMGraphic omg = omgl.get(0);

      if (omg != null) {

        // graphicIndex has to be set before selectEntry called.
        graphicIndex = list.indexOf(omg);

        if (graphicIndex != -1) {
          // Double click for database editing
          if (me.getClickCount() == 2) {
            omg.select();
            omg.render(getGraphics());

            if (omg.isVisible()) {
              // Display the dialog close to the graphic to edit
              DbfEditDlg dbfDlg = new DbfEditDlg(this, graphicIndex, false);
              if (me.getComponent() != null && me.getComponent().isShowing()) {
                Point p = me.getLocationOnScreen();
                dbfDlg.setLocation(p);
                GUIUtils.keepDialogInScreen(dbfDlg);
              } else {
                dbfDlg.setLocationRelativeTo(this);
              }
              dbfDlg.setVisible(true);

              omg.deselect();
              omg.render(getGraphics());

              // Repaint the line that is being edited if there is one
              nodusProject.getServiceHandler().paintService(true);
              repaint();
            }

          } else {
            if (me.getButton() == MouseEvent.BUTTON1 && serviceEditor.isListening()) {
              List<Object> record = getModel().getRecord(graphicIndex);

              if (serviceEditor.addOrRemoveLink(omg, record, me)) {
                me.consume();
                repaint();
              }

            } else {
              me.consume();
            }
          }
        }
      }
    }
  }

  /**
   * Used by DbfEditDlg to let this layer know if an edit operation was canceled.
   *
   * @param canceled True to cancel the edition.
   */
  public void setCanceled(boolean canceled) {
    isCanceled = canceled;
  }

  /**
   * Save the index of the record that is copied.
   *
   * @param index Index of the record
   */
  public void setCopyRecordIndex(int index) {
    copyRecordIndex = index;
  }

  /**
   * Must be called once there is any change in the .dbf records.
   *
   * @param flag True to tell that the .dbf file will need to be saved.
   */
  public void setDirtyDbf(boolean flag) {
    dirtyDbf = flag;
    if (flag) {
      legendSymbols = null;
    }
  }

  @Override
  public void invalidateSpatialIndex() {
    super.invalidateSpatialIndex();
    legendSymbols = null;
  }

  /**
   * Must be called when there is any change in the OMGraphic.
   *
   * @param flag True to tell that the .shp file will need to be saved.
   */
  public void setDirtyShp(boolean flag) {
    dirtyShp = flag;
    if (flag) {
      invalidateSpatialIndex();
    }
  }

  /**
   * Enables/disables the display of the DbfTooltips.
   *
   * @param displayDbfTooltips True or false
   */
  public void setDisplayDbfToolTips(boolean displayDbfTooltips) {
    this.displayDbfTooltips = displayDbfTooltips;
    nodusProject.setLocalProperty(tableName + NodusC.PROP_DBF_TOOLTIPS, displayDbfTooltips);
  }

  /**
   * Enables/disables the "results" display.
   *
   * @param displayResults True or false
   */
  public void setDisplayResults(boolean displayResults) {
    boolean previous = this.displayResults;
    this.displayResults = displayResults;
    legendSymbols = null;
    firePropertyChange("displayResults", previous, displayResults);
  }

  /**
   * Associates a NodusLocationHandler to this layer.
   *
   * @param nodusLocationHandler Location handler
   */
  public void setLocationHandler(NodusLocationHandler nodusLocationHandler) {
    this.nodusLocationHandler = nodusLocationHandler;
  }

  /**
   * Creates the layer and associates it with the Nodus project.
   *
   * @param nodusProject Nodus project
   * @param layerName Layer name
   */
  public void setProject(NodusProject nodusProject, String layerName) {

    this.nodusProject = nodusProject;
    legendSymbols = null;

    if (layerName == null) {
      System.err.println("NodusEsriLayer.setProject: layer name is null");
      return;
    }

    // Basic settings needed to create a valid EsriLayer
    tablePath = nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH);
    tableName = nodusProject.getLocalProperty(layerName + NodusC.PROP_NAME);
    try {
      LayerFileSave.recover(Path.of(tablePath), tableName);
    } catch (IOException error) {
      throw new IllegalStateException("Cannot recover layer " + tableName, error);
    }

    /*
     * Fix the shape file if bugged (shape created/ files written by means of
     * OpenMap versions prior to 4.6.4 where wrong).
     */
    fixShapeFile(tablePath + tableName);

    Properties p = new Properties();
    String shapeFile = tablePath + tableName + NodusC.TYPE_SHP;
    String indexFile = tablePath + tableName + NodusC.TYPE_SHX;
    String dbfFile = tablePath + tableName + NodusC.TYPE_DBF;
    p.setProperty(layerName + NodusC.TYPE_SHP, shapeFile);
    p.setProperty(layerName + NodusC.TYPE_SHX, indexFile);
    p.setProperty(layerName + NodusC.TYPE_DBF, dbfFile);

    setProperties(layerName, p);

    // Restore saved settings
    displayDbfTooltips =
        Boolean.valueOf(nodusProject.getLocalProperty(tableName + NodusC.PROP_DBF_TOOLTIPS, "true"))
            .booleanValue();
    renderStyles =
        Boolean.valueOf(
                nodusProject.getLocalProperty(tableName + NodusC.PROP_RENDER_STYLES, "true"))
            .booleanValue();
    whereStmt = nodusProject.getLocalProperty(tableName + NodusC.PROP_WHERESTMT, "");

    /* Attach a RealLink or a RealNode object to the graphic... */
    EsriGraphicList list = getEsriGraphicList();
    // OpenMap's legacy loader uses the JVM default charset. Replace its attribute model with
    // the same per-file decoder used by database imports, before exposing the loaded layer.
    Path dbfPath = Path.of(dbfFile);
    try {
      DbfFiles.Table attributes =
          DbfFiles.readModel(dbfPath, DbfFiles.override(nodusProject, dbfPath));
      if (attributes.model.getRowCount() != list.size()) {
        throw new IOException("Different SHP and DBF record counts for " + tableName);
      }
      dbfCharset = attributes.charset;
      setModel(attributes.model);
      for (int row = 0; row < list.size(); row++) {
        list.getOMGraphicAt(row)
            .putAttribute(SHAPE_DBF_INFO_ATTRIBUTE, attributes.model.getRecord(row));
      }
    } catch (IOException failure) {
      throw new LayerAttributeException(
          "Cannot read DBF attributes for " + tableName + ":\n" + failure.getMessage(), failure);
    }
    Iterator<OMGraphic> lit = list.iterator();
    while (lit.hasNext()) {
      OMGraphic omGraphic = lit.next();
      if (omGraphic instanceof EsriPolyline) {
        omGraphic.putAttribute(0, new RealLink());
      } else {
        omGraphic.putAttribute(0, new RealNode());
      }
    }

    // Suppress null values in DBF files
    fixDBFFile();

    // Verify if dbf table must be imported in database
    if (!JDBCUtils.tableExists(layerName)) {
      final String importMessage =
          MessageFormat.format(
              i18n.get(NodusEsriLayer.class, "Importing", "Importing \"{0}\" in database"),
              layerName);
      SwingUtilities.invokeLater(
          () -> {
            if (this.nodusProject != null && this.nodusProject.getNodusMapPanel() != null) {
              this.nodusProject.getNodusMapPanel().setText(importMessage);
            }
          });
      ImportDBF.importTable(nodusProject, layerName);
    }

    thisNodusEsriLayer = this;

    applyWhereFilter(whereStmt);

    updateNumIndex();

    setConsumeEvents(true);
  }

  /**
   * Enables/disables the rendering of the styles of the graphics.
   *
   * @param renderStyles True or false
   */
  public void setStyleRendering(boolean renderStyles) {
    this.renderStyles = renderStyles;
    legendSymbols = null;
    nodusProject.setLocalProperty(tableName + NodusC.PROP_RENDER_STYLES, renderStyles);
  }

  /**
   * Groups visible base graphics by their rendered symbols.
   *
   * @return the symbols and associated mode IDs for links or style IDs for points
   */
  public synchronized Map<LegendSymbol, List<Integer>> getLegendSymbols() {
    if (disposed) {
      return Map.of();
    }
    Map<LegendSymbol, List<Integer>> cached = legendSymbols;
    if (cached != null) {
      return cached;
    }
    EsriGraphicList graphics = getEsriGraphicList();
    DbfTableModel model = getModel();
    if (graphics == null || model == null) {
      return Map.of();
    }
    Map<LegendSymbol, Set<Integer>> symbols = new LinkedHashMap<>();
    boolean nodes = graphics instanceof EsriPointList;
    boolean resultStyles = false;
    if (displayResults && renderStyles) {
      float threshold = getNodusMapPanel().getRenderingScaleThreshold();
      resultStyles = threshold == -1 || getNodusMapPanel().getMapBean().getScale() <= threshold;
    }
    int column = nodes ? NodusC.DBF_IDX_STYLE : NodusC.DBF_IDX_MODE;
    int rows = Math.min(graphics.size(), model.getRowCount());
    for (int row = 0; row < rows; row++) {
      OMGraphic graphic = graphics.getOMGraphicAt(row);
      if (!graphic.isVisible()) {
        continue;
      }
      LegendSymbol symbol =
          resultStyles ? baseLegendSymbol(graphic, row) : legendSymbol(graphic);
      if (symbol == null) {
        continue;
      }
      Set<Integer> ids = symbols.computeIfAbsent(symbol, ignored -> new TreeSet<>());
      if (column < model.getColumnCount()) {
        int id = JDBCUtils.getInt(model.getValueAt(row, column));
        if (id != Integer.MIN_VALUE) {
          ids.add(id);
        }
      }
    }
    Map<LegendSymbol, List<Integer>> snapshot = new LinkedHashMap<>();
    symbols.forEach((symbol, ids) -> snapshot.put(symbol, List.copyOf(ids)));
    Map<LegendSymbol, List<Integer>> current = Collections.unmodifiableMap(snapshot);
    legendSymbols = current;
    return current;
  }

  private LegendSymbol baseLegendSymbol(OMGraphic graphic, int row) {
    NodusOMGraphic model = getStyle(graphic, row);
    if (model == null) {
      return null;
    }
    Paint line = visiblePaint(model.getLineColor());
    if (graphic instanceof EsriPoint) {
      Paint fill = visiblePaint(model.getFillColor());
      return line == null && fill == null
          ? null
          : new LegendSymbol(
              true, model.isOval(), model.getRadius(), line, fill, null, model.getStroke());
    }
    Paint matting = model.isMatted() ? visiblePaint(model.getMattingPaint()) : null;
    return line == null && matting == null
        ? null
        : new LegendSymbol(false, false, 0, line, null, matting, model.getStroke());
  }

  private static LegendSymbol legendSymbol(OMGraphic graphic) {
    Paint line = visiblePaint(graphic.getLinePaint());
    Paint matting = graphic.isMatted() ? visiblePaint(graphic.getMattingPaint()) : null;
    if (graphic instanceof EsriPoint point) {
      Paint fill = visiblePaint(point.getFillPaint());
      return line == null && fill == null && matting == null
          ? null
          : new LegendSymbol(
              true, point.isOval(), point.getRadius(), line, fill, matting, graphic.getStroke());
    }
    return line == null && matting == null
        ? null
        : new LegendSymbol(false, false, 0, line, null, matting, graphic.getStroke());
  }

  private static Paint visiblePaint(Paint paint) {
    return paint instanceof Color color && color.getAlpha() == 0 ? null : paint;
  }

  /**
   * Set/resets the visibility of the graphics in the list.
   *
   * @param visibility True or false
   */
  void setVisibility(boolean visibility) {
    EsriGraphicList list = getEsriGraphicList();
    Iterator<OMGraphic> lit = list.iterator();

    while (lit.hasNext()) {
      OMGraphic omg = lit.next();
      omg.setVisible(visibility);
    }
  }

  /**
   * This method updates the content of the DbfTable (and writes it to disk) with the content of the
   * DBMS table. The structure of the SQL table must be identical to the DbfTableModel of this
   * layer.
   *
   * @return True if the table was successfully updated and saved.
   */
  public boolean updateDbfTableModel() {
    try {
      Connection con = nodusProject.getMainJDBCConnection();

      Vector<String> names = new Vector<>();
      Vector<Integer> sizes = new Vector<>();
      Vector<Integer> decimalDigits = new Vector<>();
      Map<String, Integer> numericColumns = new LinkedHashMap<>();

      try (ResultSet rs = JDBCUtils.getColumns(tableName)) {
        while (rs.next()) {
          names.add(rs.getString("COLUMN_NAME"));
          String typeName = rs.getString("TYPE_NAME").toUpperCase();
          decimalDigits.add(rs.getInt("DECIMAL_DIGITS"));

          if (typeName.contains("CHAR")) {
            sizes.add(rs.getInt("COLUMN_SIZE"));
          } else if (!typeName.contains("DATE")) {
            // Resolve all numeric widths together after reading the column metadata.
            numericColumns.put(rs.getString("COLUMN_NAME"), rs.getInt("DECIMAL_DIGITS"));
            sizes.add(0);
          } else if (typeName.contains("DATE")) {
            sizes.add(8);
          }
        }
      }

      Map<String, Integer> numericWidths = JDBCUtils.getNumWidths(tableName, numericColumns);
      for (int i = 0; i < names.size(); i++) {
        Integer width = numericWidths.get(names.get(i));
        if (width != null) {
          sizes.set(i, width);
        }
      }

      DbfTableModel model = getModel();

      try (Statement stmt = con.createStatement()) {
        // The SQL table and the DbfTable model must have the same structure
        boolean error = false;

        // Must have same number of rows
        try (ResultSet rs =
            stmt.executeQuery(
                "select count(*) from " + JDBCUtils.getQuotedCompliantIdentifier(tableName))) {
          rs.next();
          int nbRows = rs.getInt(1);
          if (model.getRowCount() != nbRows) {
            error = true;
          }
        }

        // Must have the same number of columns
        int nbColumns = model.getColumnCount();
        if (names.size() != model.getColumnCount()) {
          error = true;
        }

        // Test the columns
        if (!error) {
          for (int i = 0; i < nbColumns; i++) {
            // Test field name
            if (!names.elementAt(i).equalsIgnoreCase(model.getColumnName(i))) {
              error = true;
              break;
            }

            // Test field type ?

            // Test field length
            if (sizes.elementAt(i) > model.getLength(i)) {
              error = true;
              break;
            }

            // Test decimal count
            if (decimalDigits.elementAt(i) > model.getDecimalCount(i)) {
              error = true;
              break;
            }
          }
        }

        if (error) {
          System.err.println(
              i18n.get(
                  NodusEsriLayer.class,
                  "Incompatible_table_structure",
                  "Incompatible table structure."));
          return false;
        }

        // Read the records
        String sqlStmt = "SELECT * FROM " + JDBCUtils.getQuotedCompliantIdentifier(tableName);

        try (ResultSet rs = stmt.executeQuery(sqlStmt)) {
          ResultSetMetaData rsmd = rs.getMetaData();
          nbColumns = rsmd.getColumnCount();

          // Must have same number of columns
          if (nbColumns != model.getColumnCount()) {
            System.err.println(
                i18n.get(
                    NodusEsriLayer.class,
                    "Incompatible_table_structure",
                    "Incompatible table structure."));
            return false;
          }

          Map<Integer, Object[]> pendingRows = new LinkedHashMap<>();
          SimpleDateFormat dateFormat = new SimpleDateFormat("yyyyMMdd");

          // Retrieve result of query
          while (rs.next()) {
            Object[] o = new Object[nbColumns];
            int num = -1;

            for (int i = 0; i < nbColumns; i++) {
              o[i] = rs.getObject(i + 1);

              if (i == 0) {
                num = JDBCUtils.getInt(o[i]);
              }
            }

            // Get record that corresponds to this num
            int index = getNumIndex(num);

            if (index == -1) {
              System.err.println(
                  MessageFormat.format(
                      i18n.get(
                          NodusEsriLayer.class, "Record_not_found", "Record {0} not found in {1}"),
                      num,
                      tableName));

              return false;
            }

            if (pendingRows.containsKey(index)) {
              System.err.println("Duplicate record identifier: " + num);
              return false;
            }

            // Validate and convert every row before changing the DBF model.
            for (int i = 0; i < model.getColumnCount(); i++) {
              // Transform Date into String with YYYYMMDD format
              if (model.getType(i) == DBF_TYPE_DATE.byteValue()) {
                if (o[i] instanceof Date) {
                  String s = dateFormat.format(o[i]);
                  o[i] = s;
                } else {
                  System.err.println(
                      "NodusEsriLayer:updateDbfTableModel - Not a Date ? Should never happen...");
                }
              }
            }
            pendingRows.put(index, o);
          }

          for (Map.Entry<Integer, Object[]> row : pendingRows.entrySet()) {
            for (int i = 0; i < model.getColumnCount(); i++) {
              model.setValueAt(row.getValue()[i], row.getKey(), i);
            }
          }
        }
      }

      // Reload labels
      getLocationHandler().reset();
      getLocationHandler().reloadData();

    } catch (Exception ex) {
      ex.printStackTrace();
      return false;
    }

    doPrepare();

    dirtyDbf = false;

    return true;
  }

  /** HashMap to retrieve the object index from the "num" field in .dbf. */
  private void updateNumIndex() {
    numIndex.clear();

    DbfTableModel model = getModel();

    for (int i = 0; i < model.getRowCount(); i++) {
      int num = JDBCUtils.getInt(getModel().getValueAt(i, NodusC.DBF_IDX_NUM));
      numIndex.put(Integer.valueOf(num), Integer.valueOf(i));
    }
  }
}
