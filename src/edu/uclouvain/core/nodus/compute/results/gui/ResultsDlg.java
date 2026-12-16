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

package edu.uclouvain.core.nodus.compute.results.gui;

import com.bbn.openmap.Environment;
import com.bbn.openmap.Layer;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.layer.LabelLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.core.nodus.compute.results.DetailedPathSelection;
import edu.uclouvain.core.nodus.compute.results.LinkResults;
import edu.uclouvain.core.nodus.compute.results.NodeResults;
import edu.uclouvain.core.nodus.compute.results.ResultMapDecoration;
import edu.uclouvain.core.nodus.compute.results.ResultMapDecoration.Position;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import edu.uclouvain.core.nodus.database.gui.StatDlg;
import edu.uclouvain.core.nodus.swing.EscapeDialog;
import edu.uclouvain.core.nodus.swing.JPositionChooser;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.sql.SQLException;
import java.text.MessageFormat;
import java.util.Iterator;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;

/**
 * Dialog box that is used to ask the user which type of results he wants to display on the
 * networks.
 *
 * @author Bart Jourquin
 */
public class ResultsDlg extends EscapeDialog {

  private static final long serialVersionUID = -6643630055356676869L;

  private static I18n i18n = Environment.getI18n();

  private static final int actionLinkPath = 12;

  private static final int actionLinkQuantities = 10;

  private static final int actionLinkTimeDependentQuantities = 13;

  private static final int actionLinkTimeDependentVehicles = 14;

  private static final int actionLinkVehicles = 11;

  private static final int actionNodeOD = 0;

  /** Set of possible results to display on links. */
  private static String[] linkActions = {
    i18n.get(ResultsDlg.class, "Assigned_quantities", "Assigned quantities"),
    i18n.get(ResultsDlg.class, "Assigned_vehicles", "Assigned vehicles"),
    i18n.get(ResultsDlg.class, "Path", "Path"),
    i18n.get(ResultsDlg.class, "Time_dependent_quantities", "Time dependent quantities"),
    i18n.get(ResultsDlg.class, "Time_dependent_vehicles", "Time dependent vehicles")
  };

  /** Set of possible results to display on nodes. */
  static String[] nodeActions = {i18n.get(ResultsDlg.class, "OD_matrix", "O-D matrix")};

  /** . */
  private JComboBox<String> actionsComboBox = new JComboBox<>();

  /** . */
  private ButtonGroup buttonGroup = new ButtonGroup();

  /** . */
  private JButton cancelButton = new JButton();

  /** . */
  private int currentAction = -1;

  /** . */
  private int currentScenario;

  /** . */
  private JButton defaultQueryButton = null;

  /** . */
  private JCheckBox exportCheckBox = null;

  /** . */
  private GridBagLayout gridBagLayout1 = new GridBagLayout();

  /** . */
  private JRadioButton linkRadioButton = new JRadioButton();

  /** . */
  private String linksQuantitiesQueryString = "";

  /** . */
  private String dynamicQuantitiesQueryString = "";

  /** . */
  private String dynamicVehiclesQueryString = "";

  /** . */
  private String linksVehiclesQueryString = "";

  /** . */
  private JPanel mainPanel = new JPanel();

  /** . */
  private JRadioButton nodeRadioButton = new JRadioButton();

  /** . */
  private String nodesQuantitiesQueryString = "";

  /** . */
  private NodusMapPanel nodusMapPanel;

  /** . */
  private NodusProject nodusProject;

  /** . */
  private JButton okButton = new JButton();

  /** . */
  private String pathQueryString = "";

  /** . */
  private JButton resetButton = new JButton();

  /** . */
  private JLabel sqlLabel = new JLabel();

  /** . */
  private RSyntaxTextArea sqlTextPane = new RSyntaxTextArea();

  /** . */
  private final JButton statsButton = new JButton();

  /** Compares observed modal matrices with a saved assignment. */
  private final JButton performanceButton = new JButton();

  /** . */
  private final JCheckBox relativeToViewCheckBox = new JCheckBox();

  private String mapTitle = "";
  private String mapUnit = "";
  private Position mapPosition = Position.UPPER_LEFT;
  private final JCheckBox showLegend = new JCheckBox();
  private final JButton legendButton = new JButton();

  /**
   * Initializes the dialog box.
   *
   * @param mapPanel The NodusMapPanel
   */
  public ResultsDlg(NodusMapPanel mapPanel) {
    super(mapPanel.getMainFrame(), "", true);
    setTitle(i18n.get(ResultsDlg.class, "Display_results", "Display results"));

    nodusMapPanel = mapPanel;
    nodusProject = nodusMapPanel.getNodusProject();
    currentScenario = nodusProject.getLocalProperty(NodusC.PROP_SCENARIO, 0);

    initialize();
    getRootPane().setDefaultButton(okButton);

    setLocationRelativeTo(nodusMapPanel);
  }

  /**
   * Updates the text area with a SQL statement corresponding to the result to display.
   *
   * @param e ActionEvent
   */
  private void actionsComboBox_actionPerformed(ActionEvent e) {
    sqlTextPane.setText("");

    int index = actionsComboBox.getSelectedIndex();
    currentAction = -1;
    getExportCheckBox().setEnabled(true);
    if (index > 0) {
      index--;

      if (nodeRadioButton.isSelected()) {
        switch (index) {
          case 0: // Display O-D matrix
            currentAction = actionNodeOD;
            sqlTextPane.setText(getODQueryString());

            break;
          default:
            break;
        }
      } else {
        switch (index) {
          case 0: // Display assigned quantities
            currentAction = actionLinkQuantities;
            sqlTextPane.setText(getVolumesQueryString(NodusC.DBF_QUANTITY));

            break;

          case 1: // Display assigned vehicles
            currentAction = actionLinkVehicles;
            sqlTextPane.setText(getVolumesQueryString(NodusC.DBF_VEHICLES));

            break;

          case 2: // Display path
            currentAction = actionLinkPath;
            sqlTextPane.setText(getPathQueryString());

            break;

          case 3: // Time dependent assigned (quantities)
            currentAction = actionLinkTimeDependentQuantities;
            sqlTextPane.setText(getVolumesQueryString(NodusC.DBF_QUANTITY, true));
            getExportCheckBox().setSelected(false);
            getExportCheckBox().setEnabled(false);
            break;

          case 4: // Time dependent assigned (vehicles)
            currentAction = actionLinkTimeDependentVehicles;
            sqlTextPane.setText(getVolumesQueryString(NodusC.DBF_VEHICLES, true));
            getExportCheckBox().setSelected(false);
            getExportCheckBox().setEnabled(false);
            break;
          default:
            break;
        }
      }
    }
    updateMapDecorationFields();
  }

  private void updateMapDecorationFields() {
    boolean selected = currentAction >= 0;
    showLegend.setEnabled(selected);
    legendButton.setEnabled(selected);
    mapTitle =
        selected
            ? MessageFormat.format(
                i18n.get(ResultsDlg.class, "Default_map_title", "{0} — Scenario {1}"),
                actionsComboBox.getSelectedItem(),
                Integer.toString(currentScenario))
            : "";
    mapUnit =
        currentAction == actionLinkVehicles || currentAction == actionLinkTimeDependentVehicles
            ? i18n.get(ResultsDlg.class, "Vehicle_units", "vehicles")
            : "";
  }

  /**
   * Just closes the dialog box.
   *
   * @param e ActionEvent
   */
  private void cancelButton_actionPerformed(ActionEvent e) {
    setVisible(false);
  }

  /**
   * Resets the default query string for the selected action.
   *
   * @param e Action event
   */
  private void defaultButton_actionPerformed(ActionEvent e) {
    switch (currentAction) {
      case actionNodeOD:
        nodesQuantitiesQueryString = "";
        sqlTextPane.setText(getODQueryString());
        break;

      case actionLinkQuantities:
        linksQuantitiesQueryString = "";
        sqlTextPane.setText(getVolumesQueryString(NodusC.DBF_QUANTITY));
        break;

      case actionLinkVehicles:
        linksVehiclesQueryString = "";
        sqlTextPane.setText(getVolumesQueryString(NodusC.DBF_VEHICLES));
        break;

      case actionLinkPath:
        pathQueryString = "";
        sqlTextPane.setText(getPathQueryString());
        break;

      case actionLinkTimeDependentQuantities:
        dynamicQuantitiesQueryString = "";
        sqlTextPane.setText(getVolumesQueryString(NodusC.DBF_QUANTITY, true));
        break;

      case actionLinkTimeDependentVehicles:
        dynamicVehiclesQueryString = "";
        sqlTextPane.setText(getVolumesQueryString(NodusC.DBF_VEHICLES, true));
        break;

      default:
        break;
    }

    actionsComboBox_actionPerformed(e);
  }

  /**
   * This method initializes jButton.
   *
   * @return javax.swing.JButton
   */
  private JButton getDefaultQueryButton() {
    if (defaultQueryButton == null) {
      defaultQueryButton = new JButton();
      defaultQueryButton.setText(i18n.get(ResultsDlg.class, "Default_query", "Default query"));
      defaultQueryButton.addActionListener(
          new java.awt.event.ActionListener() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
              defaultButton_actionPerformed(e);
            }
          });
    }

    return defaultQueryButton;
  }

  /**
   * This method initializes jCheckBox.
   *
   * @return javax.swing.JCheckBox
   */
  private JCheckBox getExportCheckBox() {
    if (exportCheckBox == null) {
      exportCheckBox = new JCheckBox();
      exportCheckBox.setText(i18n.get(ResultsDlg.class, "Export", "Export"));
    }
    return exportCheckBox;
  }

  /**
   * Builds a template SQL query string for the display of the assigned volumes. <br>
   * Example :<br>
   * select link, sum(qty) from project_vnet1 where link1 = link2 group by link1 <br>
   * or <br>
   * select link, sum(veh) from project_vnet1 where link1 = link2 group by link1 <br>
   *
   * @param typeOfVolume String
   * @return String
   */
  private String getVolumesQueryString(String typeOfVolume) {
    return getVolumesQueryString(typeOfVolume, false);
  }

  /**
   * Builds an SQL query string for the display of the assignment.
   *
   * @param typeOfVolume NodusC.DBF_QUANTITY or NodusC.DBF_VEHICLES.
   * @param isTimeDependent True if the result to display is time dependent.
   * @return The query string.
   */
  private String getVolumesQueryString(String typeOfVolume, boolean isTimeDependent) {
    String saved;
    if (typeOfVolume.equals(NodusC.DBF_QUANTITY)) {
      saved = isTimeDependent ? dynamicQuantitiesQueryString : linksQuantitiesQueryString;
    } else {
      saved = isTimeDependent ? dynamicVehiclesQueryString : linksVehiclesQueryString;
    }

    // Build a new one
    String defValue =
        nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_VNET;
    String tableName =
        nodusProject.getLocalProperty(NodusC.PROP_VNET_TABLE, defValue) + currentScenario;

    String timeString = "";
    if (isTimeDependent) {
      timeString = ", " + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_TIME);
    }

    String select = "SELECT "
        + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_LINK1)
        + ", SUM("
        + JDBCUtils.getQuotedCompliantIdentifier(typeOfVolume)
        + ") FROM ";
    String filter = " WHERE "
        + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_LINK1)
        + " = "
        + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_LINK2)
        + " GROUP BY "
        + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_LINK1)
        + timeString;
    return isGeneratedQuery(saved, select, tableName, filter)
        ? select + JDBCUtils.getQuotedCompliantIdentifier(tableName) + filter
        : saved;
  }

  /** Recognizes both an unset query and the former generated query with a bare table name. */
  private static boolean isGeneratedQuery(
      String saved, String select, String table, String suffix) {
    return saved.isEmpty()
        || saved.strip().equalsIgnoreCase(
            select + JDBCUtils.getCompliantIdentifier(table) + suffix);
  }

  /**
   * Builds a template SQL query string for the display of the O-D matrix. <br>
   * Example: <br>
   * select org, sum(qty) from miniod group by org <br>
   *
   * @return String.
   */
  private String getODQueryString() {
    // Get the OD table associated to the current scenario
    String tableName = nodusProject.getLocalProperty(NodusC.PROP_OD_TABLE + currentScenario, null);

    // Get default one if not found
    if (tableName == null) {
      String defValue =
          nodusProject.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME) + NodusC.SUFFIX_OD;
      tableName = nodusProject.getLocalProperty(NodusC.PROP_OD_TABLE, defValue);
    }

    String select = "SELECT "
        + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_ORIGIN)
        + ", SUM("
        + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_QUANTITY)
        + ") FROM ";
    String grouping = " GROUP BY " + JDBCUtils.getQuotedCompliantIdentifier(NodusC.DBF_ORIGIN);
    if (!isGeneratedQuery(nodesQuantitiesQueryString, select, tableName, grouping)) {
      return nodesQuantitiesQueryString;
    }

    String quoted;
    try {
      quoted = JDBCUtils.getQuotedTableIdentifier(nodusProject.getMainJDBCConnection(), tableName);
    } catch (SQLException unavailable) {
      quoted = JDBCUtils.getQuotedCompliantIdentifier(tableName);
    }
    return select + quoted + grouping;
  }

  /**
   * Builds a template SQL query string for the display of a path between two nodes. <br>
   * The user just has to replace the "???" by the wanted origin and destination node numbers.
   *
   * @return String
   */
  private String getPathQueryString() {
    return pathQueryString.isEmpty()
        ? DetailedPathSelection.defaultQuery(nodusProject, currentScenario)
        : pathQueryString;
  }

  /** Initializes the GUI components of the dialog box. */
  private void initialize() {
    setContentPane(mainPanel);

    final GridBagConstraints resetButtonConstraints =
        new GridBagConstraints(
            2,
            4,
            1,
            1,
            0.0,
            0.0,
            GridBagConstraints.EAST,
            GridBagConstraints.NONE,
            new Insets(5, 5, 0, 5),
            0,
            0);

    final GridBagConstraints defaultQueryButtonConstraints = new GridBagConstraints();

    sqlTextPane.setSyntaxEditingStyle(SyntaxConstants.SYNTAX_STYLE_SQL);
    sqlTextPane.setHighlightCurrentLine(false);
    sqlTextPane.setLineWrap(true);
    mainPanel.setLayout(gridBagLayout1);
    nodeRadioButton.setEnabled(true);
    nodeRadioButton.setText(i18n.get(ResultsDlg.class, "Nodes", "Nodes"));
    nodeRadioButton.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            nodeRadioButton_actionPerformed(e);
          }
        });

    linkRadioButton.setSelected(true);
    linkRadioButton.setText(i18n.get(ResultsDlg.class, "Links", "Links"));
    linkRadioButton.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            linkRadioButton_actionPerformed(e);
          }
        });
    resetButton.setSelectedIcon(null);

    resetButton.setText(i18n.get(ResultsDlg.class, "Reset_display", "Reset display"));
    resetButton.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            resetButton_actionPerformed(e);
          }
        });

    buttonGroup.add(nodeRadioButton);
    buttonGroup.add(linkRadioButton);

    sqlLabel.setText(i18n.get(ResultsDlg.class, "SQL_statement", "SQL statement (if relevant):"));

    sqlTextPane.setMinimumSize(new Dimension(500, 100));
    sqlTextPane.setPreferredSize(new Dimension(500, 100));
    sqlTextPane.setText("");
    okButton.setText(i18n.get(ResultsDlg.class, "Ok", "Ok"));
    okButton.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            okButton_actionPerformed(e);
          }
        });

    cancelButton.setText(i18n.get(ResultsDlg.class, "Cancel", "Cancel"));
    cancelButton.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            cancelButton_actionPerformed(e);
          }
        });

    statsButton.setText(i18n.get(ResultsDlg.class, "Statistics", "Statistics"));
    GridBagConstraints statsButtonConstraints = new GridBagConstraints();
    statsButtonConstraints.anchor = GridBagConstraints.EAST;
    statsButtonConstraints.insets = new Insets(5, 5, 0, 0);
    statsButtonConstraints.gridx = 5;
    statsButtonConstraints.gridy = 4;
    statsButton.addActionListener(
        new ActionListener() {
          public void actionPerformed(ActionEvent e) {
            StatDlg statDlg = new StatDlg(nodusProject, null);
            statDlg.setVisible(true);
          }
        });

    GridBagConstraints relativeToViewGridBagConstraint = new GridBagConstraints();
    relativeToViewGridBagConstraint.anchor = GridBagConstraints.EAST;
    relativeToViewGridBagConstraint.insets = new Insets(0, 0, 5, 5);
    relativeToViewGridBagConstraint.gridx = 4;
    relativeToViewGridBagConstraint.gridy = 1;
    relativeToViewCheckBox.setText(
        i18n.get(ResultsDlg.class, "Relative_to_view", "Relative to view"));
    mainPanel.add(relativeToViewCheckBox, relativeToViewGridBagConstraint);

    GridBagConstraints exportGridBagConstraint = new GridBagConstraints();
    exportGridBagConstraint.gridx = 5;
    exportGridBagConstraint.anchor = GridBagConstraints.EAST;
    exportGridBagConstraint.insets = new Insets(0, 0, 5, 10);
    exportGridBagConstraint.gridy = 1;
    mainPanel.add(getExportCheckBox(), exportGridBagConstraint);
    mainPanel.add(statsButton, statsButtonConstraints);
    performanceButton.setText(i18n.get(ResultsDlg.class, "Performance", "Performance"));
    performanceButton.setToolTipText(
        i18n.get(
            ResultsDlg.class,
            "tooltip.performanceButton",
            "Compare reference modal OD matrices with a saved assignment."));
    performanceButton.addActionListener(
        event -> new PerformanceDlg(this, nodusMapPanel).setVisible(true));
    mainPanel.add(
        performanceButton,
        new GridBagConstraints(
            4,
            4,
            1,
            1,
            0,
            0,
            GridBagConstraints.EAST,
            GridBagConstraints.NONE,
            new Insets(5, 5, 0, 0),
            0,
            0));

    actionsComboBox.setMinimumSize(new Dimension(350, 24));
    actionsComboBox.setPreferredSize(new Dimension(350, 24));
    actionsComboBox.addActionListener(
        new java.awt.event.ActionListener() {
          @Override
          public void actionPerformed(ActionEvent e) {
            actionsComboBox_actionPerformed(e);
          }
        });

    mainPanel.add(
        sqlLabel,
        new GridBagConstraints(
            0,
            1,
            3,
            1,
            0.0,
            0.0,
            GridBagConstraints.WEST,
            GridBagConstraints.NONE,
            new Insets(0, 10, 5, 5),
            0,
            0));
    mainPanel.add(
        actionsComboBox,
        new GridBagConstraints(
            2,
            0,
            4,
            1,
            0.0,
            0.0,
            GridBagConstraints.EAST,
            GridBagConstraints.HORIZONTAL,
            new Insets(5, 0, 5, 10),
            0,
            0));
    mainPanel.add(
        sqlTextPane,
        new GridBagConstraints(
            0,
            2,
            6,
            1,
            0.5,
            0.5,
            GridBagConstraints.CENTER,
            GridBagConstraints.BOTH,
            new Insets(5, 10, 5, 10),
            0,
            0));
    mainPanel.add(
        mapDecorationControls(),
        new GridBagConstraints(
            0,
            3,
            6,
            1,
            1,
            0,
            GridBagConstraints.WEST,
            GridBagConstraints.HORIZONTAL,
            new Insets(0, 5, 0, 5),
            0,
            0));
    mainPanel.add(
        cancelButton,
        new GridBagConstraints(
            0,
            4,
            1,
            1,
            0.0,
            0.0,
            GridBagConstraints.WEST,
            GridBagConstraints.NONE,
            new Insets(5, 5, 0, 5),
            0,
            0));
    mainPanel.add(
        okButton,
        new GridBagConstraints(
            1,
            4,
            1,
            1,
            0.0,
            0.0,
            GridBagConstraints.WEST,
            GridBagConstraints.NONE,
            new Insets(5, 5, 0, 5),
            0,
            0));
    mainPanel.add(
        linkRadioButton,
        new GridBagConstraints(
            1,
            0,
            1,
            1,
            0.0,
            0.0,
            GridBagConstraints.CENTER,
            GridBagConstraints.NONE,
            new Insets(5, 5, 5, 5),
            0,
            0));
    mainPanel.add(
        nodeRadioButton,
        new GridBagConstraints(
            0,
            0,
            1,
            1,
            0.0,
            0.0,
            GridBagConstraints.WEST,
            GridBagConstraints.NONE,
            new Insets(10, 10, 10, 10),
            0,
            0));

    // Get the last saved query strings
    nodesQuantitiesQueryString =
        nodusProject.getLocalProperty(NodusC.PROP_NODES_QUANTITIES_QUERY + currentScenario, "");
    linksQuantitiesQueryString =
        nodusProject.getLocalProperty(NodusC.PROP_LINKS_QUANTITIES_QUERY + currentScenario, "");
    dynamicQuantitiesQueryString =
        nodusProject.getLocalProperty(NodusC.PROP_DYNAMIC_QUANTITIES_QUERY + currentScenario, "");
    linksVehiclesQueryString =
        nodusProject.getLocalProperty(NodusC.PROP_LINKS_VEHICLES_QUERY + currentScenario, "");
    pathQueryString = nodusProject.getLocalProperty(NodusC.PROP_PATH_QUERY + currentScenario, "");
    dynamicVehiclesQueryString =
        nodusProject.getLocalProperty(NodusC.PROP_DYNAMIC_VEHICLES_QUERY + currentScenario, "");

    setActions();

    defaultQueryButtonConstraints.gridx = 3;
    defaultQueryButtonConstraints.gridy = 4;
    defaultQueryButtonConstraints.insets = new Insets(5, 5, 0, 5);
    defaultQueryButtonConstraints.anchor = GridBagConstraints.WEST;
    resetButtonConstraints.anchor = java.awt.GridBagConstraints.WEST;
    mainPanel.add(resetButton, resetButtonConstraints);
    mainPanel.add(getDefaultQueryButton(), defaultQueryButtonConstraints);

    pack();
  }

  private JPanel mapDecorationControls() {
    showLegend.setText(i18n.get(ResultsDlg.class, "Show_legend", "Show legend"));
    showLegend.setSelected(true);
    legendButton.setText(i18n.get(ResultsDlg.class, "Legend", "Legend"));
    legendButton.addActionListener(event -> editLegend());
    JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEADING));
    controls.add(showLegend);
    controls.add(legendButton);
    return controls;
  }

  private void editLegend() {
    JTextField title = new JTextField(mapTitle, 24);
    JTextField unit = new JTextField(mapUnit, 12);
    title.setToolTipText(
        i18n.get(ResultsDlg.class, "tooltip.mapTitle", "Leave blank to omit the map title."));
    unit.setToolTipText(
        i18n.get(ResultsDlg.class, "tooltip.mapUnit", "Units shown in the map legend."));

    JPanel fields = new JPanel(new GridBagLayout());
    addLegendField(fields, 0, i18n.get(ResultsDlg.class, "Map_title", "Map title"), title);
    addLegendField(fields, 1, i18n.get(ResultsDlg.class, "Map_units", "Units"), unit);
    JPositionChooser position =
        new JPositionChooser(JPositionChooser.SIX_POSITIONS, chooserPosition(mapPosition));
    addLegendField(fields, 2, i18n.get(ResultsDlg.class, "Map_position", "Position"), position);
    int choice =
        JOptionPane.showConfirmDialog(
            this,
            fields,
            legendButton.getText(),
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE);
    if (choice == JOptionPane.OK_OPTION) {
      mapTitle = title.getText();
      mapUnit = unit.getText();
      mapPosition = resultPosition(position.getPosition());
    }
  }

  private static void addLegendField(JPanel fields, int row, String name, JComponent field) {
    JLabel label = new JLabel(name);
    label.setLabelFor(field);
    GridBagConstraints constraints = new GridBagConstraints();
    constraints.gridx = 0;
    constraints.gridy = row;
    constraints.anchor =
        field instanceof JTextField
            ? GridBagConstraints.BASELINE_LEADING
            : GridBagConstraints.LINE_START;
    constraints.insets = new Insets(3, 0, 3, 8);
    fields.add(label, constraints);
    constraints.gridx = 1;
    constraints.insets.right = 0;
    fields.add(field, constraints);
  }

  private static JPositionChooser.Position chooserPosition(Position position) {
    return switch (position) {
      case UPPER_LEFT -> JPositionChooser.Position.TOP_LEFT;
      case CENTER_TOP -> JPositionChooser.Position.TOP_CENTER;
      case UPPER_RIGHT -> JPositionChooser.Position.TOP_RIGHT;
      case BOTTOM_LEFT -> JPositionChooser.Position.BOTTOM_LEFT;
      case CENTER_BOTTOM -> JPositionChooser.Position.BOTTOM_CENTER;
      case BOTTOM_RIGHT -> JPositionChooser.Position.BOTTOM_RIGHT;
    };
  }

  private static Position resultPosition(JPositionChooser.Position position) {
    return switch (position) {
      case TOP_LEFT -> Position.UPPER_LEFT;
      case TOP_CENTER -> Position.CENTER_TOP;
      case TOP_RIGHT -> Position.UPPER_RIGHT;
      case BOTTOM_LEFT -> Position.BOTTOM_LEFT;
      case BOTTOM_CENTER -> Position.CENTER_BOTTOM;
      case BOTTOM_RIGHT -> Position.BOTTOM_RIGHT;
      default -> throw new IllegalArgumentException("Invalid legend position: " + position);
    };
  }

  /**
   * Updates the possible types of results for links.
   *
   * @param e ActionEvent
   */
  private void linkRadioButton_actionPerformed(ActionEvent e) {
    setActions();
  }

  /**
   * Updates the possible types of results for nodes.
   *
   * @param e ActionEvent
   */
  private void nodeRadioButton_actionPerformed(ActionEvent e) {
    setActions();
  }

  /**
   * Retrieve the selected options and launches the operation to perform.
   *
   * @param e ActionEvent
   */
  private void okButton_actionPerformed(ActionEvent e) {
    boolean success = true;

    boolean export = exportCheckBox.isSelected();
    boolean relativeToView = relativeToViewCheckBox.isSelected();
    ResultMapDecoration.Options decoration =
        new ResultMapDecoration.Options(mapTitle, mapUnit, showLegend.isSelected(), mapPosition);

    setVisible(false);

    // Map edition is not allowed when results are displayed
    nodusMapPanel.getNodusDrawingToolLauncher().cancel();

    int index = actionsComboBox.getSelectedIndex();
    if (index > 0) {
      index--;

      if (nodeRadioButton.isSelected()) {
        NodeResults nr = new NodeResults(nodusMapPanel, relativeToView, export, decoration);

        switch (index) {
          case 0: // Display volumes
            resetLayers();
            nodesQuantitiesQueryString = sqlTextPane.getText();
            nodusProject.setLocalProperty(
                NodusC.PROP_NODES_QUANTITIES_QUERY + currentScenario, nodesQuantitiesQueryString);
            success = nr.readOD(sqlTextPane.getText());
            break;

          default:
            break;
        }
      } else {
        LinkResults lr = new LinkResults(nodusMapPanel, relativeToView, export, decoration);

        switch (index) {
          case 0: // Display assigned quantities
            resetLayers();
            linksQuantitiesQueryString = sqlTextPane.getText();
            nodusProject.setLocalProperty(
                NodusC.PROP_LINKS_QUANTITIES_QUERY + currentScenario, linksQuantitiesQueryString);
            success = lr.displayVolumes(sqlTextPane.getText());

            break;

          case 1: // Display assigned vehicles
            resetLayers();
            linksVehiclesQueryString = sqlTextPane.getText();
            nodusProject.setLocalProperty(
                NodusC.PROP_LINKS_VEHICLES_QUERY + currentScenario, linksVehiclesQueryString);
            success = lr.displayVolumes(sqlTextPane.getText());

            break;

          case 2: // Display path
            resetLayers();
            pathQueryString = sqlTextPane.getText();
            nodusProject.setLocalProperty(
                NodusC.PROP_PATH_QUERY + currentScenario, pathQueryString);
            success = lr.displayPath(sqlTextPane.getText());

            break;

          case 3: // Display time dependent assigned quantities
            resetLayers();
            dynamicQuantitiesQueryString = sqlTextPane.getText();
            nodusProject.setLocalProperty(
                NodusC.PROP_DYNAMIC_QUANTITIES_QUERY + currentScenario,
                dynamicQuantitiesQueryString);
            success =
                lr.displayTimeDependentFlows(
                    sqlTextPane.getText(),
                    successResult -> {
                      if (lr.isPlaybackProjectOpen()) {
                        handleTimeDependentDisplayFinished(successResult);
                      }
                    });
            break;

          case 4: // Display time dependent assigned vehicles
            resetLayers();
            dynamicVehiclesQueryString = sqlTextPane.getText();
            nodusProject.setLocalProperty(
                NodusC.PROP_DYNAMIC_VEHICLES_QUERY + currentScenario, dynamicVehiclesQueryString);
            success =
                lr.displayTimeDependentFlows(
                    sqlTextPane.getText(),
                    successResult -> {
                      if (lr.isPlaybackProjectOpen()) {
                        handleTimeDependentDisplayFinished(successResult);
                      }
                    });
            break;

          default:
            break;
        }
      }
    }

    if (!success) {
      setVisible(true);
    }
  }

  /** Restores the dialog/layers after time-dependent playback finishes. */
  private void handleTimeDependentDisplayFinished(boolean success) {
    resetLayers();
    if (!success) {
      setVisible(true);
    }
  }

  /**
   * Reset the "display results" flag of all the layers and repaint the map.
   *
   * @param e ActionEvent
   */
  private void resetButton_actionPerformed(ActionEvent e) {
    setVisible(false);
    resetLayers();
  }

  /** Resets the "display results" state of the layers. */
  public void resetLayers() {
    NodusEsriLayer[] layers;

    ResultMapDecoration.clear(nodusMapPanel.getMapBean(), linkRadioButton.isSelected());
    if (nodeRadioButton.isSelected()) {
      layers = nodusProject.getNodeLayers();
    } else {
      DetailedPathSelection.clear(nodusMapPanel);
      layers = nodusProject.getLinkLayers();
    }

    if (layers == null) {
      return;
    }

    for (NodusEsriLayer element : layers) {
      if (element == null) {
        continue;
      }

      // Reset the user defined attribute of each graphic
      EsriGraphicList egl = element.getEsriGraphicList();
      if (egl != null) {
        Iterator<?> it = egl.iterator();
        while (it.hasNext()) {
          OMGraphic omg = (OMGraphic) it.next();
          RealNetworkObject rn = (RealNetworkObject) omg.getAttribute(0);
          if (rn != null) {
            rn.setResult(0.0);
          }
        }
      }

      element.setDisplayResults(false);

      // A layer can temporarily or permanently have no location handler,
      // especially during/after disposal.
      if (element.getLocationHandler() != null) {
        element.getLocationHandler().setDisplayResults(false);
        element.getLocationHandler().reloadData();
      }

      element.applyWhereFilter(element.getWhereStmt());
      element.attachStyles();
      element.doPrepare();
    }

    // Is a label layer present?
    LabelLayer labelLayer = null;
    Layer[] l = nodusMapPanel.getLayerHandler().getLayers();
    for (Layer element : l) {
      if ("com.bbn.openmap.layer.LabelLayer".equals(element.getClass().getName())) {
        labelLayer = (LabelLayer) element;
        break;
      }
    }

    if (labelLayer != null) {
      labelLayer.setLabelText("");
      labelLayer.doPrepare();
    }
  }

  /**
   * Fills the combo with the possible results to display for a given type of graphics (nodes or
   * links).
   */
  private void setActions() {
    actionsComboBox.removeAllItems();
    sqlTextPane.setText("");

    String[] actions = nodeActions;

    if (linkRadioButton.isSelected()) {
      actions = linkActions;
    }

    actionsComboBox.addItem(
        i18n.get(ResultsDlg.class, "Choose_type_of_display", "Choose type of display:"));

    for (String element : actions) {
      actionsComboBox.addItem(element);
    }
    mapPosition =
        ResultMapDecoration.positionFor(nodusMapPanel.getMapBean(), linkRadioButton.isSelected());
  }
}
