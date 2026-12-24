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

package edu.uclouvain.core.nodus.compute.modalsplit.gui;

import com.bbn.openmap.Environment;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.assign.AssignmentParameters;
import edu.uclouvain.core.nodus.compute.costs.CostParser;
import edu.uclouvain.core.nodus.compute.modalsplit.LogitCalibration;
import edu.uclouvain.core.nodus.compute.modalsplit.LogitCalibrationPanel;
import edu.uclouvain.core.nodus.compute.modalsplit.LogitCalibrationSettings;
import edu.uclouvain.core.nodus.compute.modalsplit.ModalEstimationOutput;
import edu.uclouvain.core.nodus.compute.modalsplit.ModalParameterTable;
import edu.uclouvain.core.nodus.compute.modalsplit.ModalTransform;
import edu.uclouvain.core.nodus.compute.od.ODReader;
import edu.uclouvain.core.nodus.gui.HeapMemoryMonitor;
import edu.uclouvain.core.nodus.helpbrowser.HelpBrowser;
import edu.uclouvain.core.nodus.project.TransportNames;
import edu.uclouvain.core.nodus.swing.EscapeDialog;
import edu.uclouvain.core.nodus.utils.HardwareUtils;
import edu.uclouvain.core.nodus.utils.SoundPlayer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GraphicsConfiguration;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingWorker;

/**
 * Starts independent modal-choice estimation from the Project menu.
 *
 * <p>Observed matrices and routing controls belong to the project, not to an assignment scenario.
 * Estimation runs in the background, reports progress through the main window (including its cancel
 * control), and writes coefficients only after all groups fit successfully. The normal Assignment
 * command remains disabled while routing and fitting run. Completion never launches an assignment,
 * changes its OD selection or publishes scenario results.
 *
 * <p>Estimation uses the selected source cost file without numbered scenario overrides. A database
 * table named after the output cost file receives behavioral parameters and optional bounded
 * OD/group pivots. The output is either a copy with the {@code @paramTable} pointer or, if the
 * destination field is blank, an update to the source file. Diagnostics are saved as {@code
 * <output-stem>_params.html} in the project directory. A single confirmation covers the existing
 * destination file and parameter table. An existing destination's cost definitions can be kept
 * while updating its estimated parameters, settings comments and table pointer. An optional
 * merged OD table sums the modal matrices by commodity group, origin and destination for later
 * selection in Assignment; replacing its contents offers cancel, overwrite or skip. The isolated
 * routing pass always performs one search per mode/means without cost markup. Legacy scenario,
 * iteration and markup preferences are ignored.
 *
 * <p>Construct and show the dialog on Swing's event dispatch thread. Controls hold a draft until
 * Estimate validates it, persists project-level preferences and acquires the shared computation
 * slot by disabling Assignment. The dialog then closes and a {@link SwingWorker} runs the {@link
 * LogitCalibration} workflow; completion restores the menu and plays the outcome sound on the event
 * thread. Closing this dialog before starting discards draft edits. Once started, the main progress
 * control handles cancellation and no partial coefficients are saved.
 *
 * <p>{@link LogitCalibrationPanel} owns the observed-table editor and reference selection; {@link
 * ModalChoiceFormula} displays the selected model's equations. The model selector stores stable
 * short names, not translated captions. Preferences under {@code modalChoiceEstimation.} are
 * separate from assignment scenarios. No field in this dialog overrides assignment demand.
 */
public final class ModalChoiceEstimationDlg extends EscapeDialog {
  private static final long serialVersionUID = -3764840165326503487L;
  /** Prefix for estimation preferences stored independently of assignment scenarios. */
  private static final String PREFIX = "modalChoiceEstimation.";
  /** Stable model identifiers in the same order as the translated selector entries. */
  private static final String[] METHODS = {"MNL", "MNP", "Proportional"};
  private static final int DATA_TAB = 0;
  private static final int MODEL_TAB = 1;
  /** Translation service for labels, tooltips and estimation messages. */
  private final I18n i18n = Environment.getI18n();
  /** Main window providing progress, cancellation, assignment access and sounds. */
  private final NodusMapPanel mapPanel;
  /** Open project supplying observed tables, cost files and saved estimation preferences. */
  private final NodusProject project;
  /** Keeps data and model controls in separate pages above the shared actions. */
  private final JTabbedPane tabs = new JTabbedPane();
  /** Model selector whose index maps to the stable identifiers in {@link #METHODS}. */
  private final JComboBox<String> method = new JComboBox<>();
  /** Existing project file supplying transport costs. */
  private final JComboBox<String> costFile = new JComboBox<>();
  /** Optional name for a calibrated copy in the project folder. */
  private final JTextField destinationCosts = new JTextField(24);
  /** Optional destination for summed modal demand, for later selection in Assignment. */
  private final JTextField mergedMatrix = new JTextField(24);
  /** Fast or exact multi-flow algorithm used to compute modal route costs. */
  private final JComboBox<String> routing = new JComboBox<>();
  /** Adds bounded OD/group residual utilities after behavioral estimation. */
  private final JCheckBox estimatePivots = new JCheckBox();
  /** Includes post-estimation cost and time sensitivities in the HTML report. */
  private final JCheckBox computeElasticities = new JCheckBox();
  /** Selects separate or joint estimation of the commodity groups. */
  private final JComboBox<String> commodityEstimation = new JComboBox<>();
  /** Common cost coefficient when checked; otherwise one coefficient per mode. */
  private final JCheckBox conditional = new JCheckBox();
  /** Transformation of the separate cost variable. */
  private final JComboBox<String> costTransform = new JComboBox<>();
  /** Includes transit time as a separate explanatory variable. */
  private final JCheckBox includeTime = new JCheckBox();
  /** Adds the value-of-time charge to cost before transformation when checked. */
  private final JCheckBox generalizedCost = new JCheckBox();
  /** Holds the source file's value-of-time rates fixed during estimation. */
  private final JCheckBox exogenousVot = new JCheckBox();
  /** Transformation of cost after adding the value-of-time charge. */
  private final JComboBox<String> generalizedCostTransform = new JComboBox<>();
  /** Uses only the movement portion of route duration when checked. */
  private final JCheckBox movingTimeOnly = new JCheckBox();
  /** Converts route duration from seconds to hours when checked. */
  private final JCheckBox timeInHours = new JCheckBox();
  /** Shares the transit-time coefficient or value of time across modes when checked. */
  private final JCheckBox conditionalTime = new JCheckBox();
  /** Transformation of transit time when included as a separate variable. */
  private final JComboBox<String> timeTransform = new JComboBox<>();
  /** Symmetric search range for the fitted Box–Cox exponents. */
  private final JComboBox<String> boxCoxRange = new JComboBox<>();
  /** Label for the Box–Cox range selector, enabled alongside the selector. */
  private final JLabel boxCoxRangeLabel = new JLabel();
  /** Remembered cost transformation for Logit and Probit. */
  private ModalTransform costChoice;
  /** Remembered cost transformation for the Proportional method. */
  private ModalTransform proportionalCostChoice;
  /** Whether the selected source cost file defines transit-time functions. */
  private boolean sourceHasTime;
  /** Whether the selected source cost file defines any base value-of-time rates. */
  private boolean sourceHasVot;
  /** Opens the saved HTML report after successful estimation. */
  private final JCheckBox displayReport = new JCheckBox();
  /** Maximum absolute utility correction fitted for each nonreference mode. */
  private final JSpinner pivotMaxAbs;
  /** Maximum admissible route-length ratio; zero disables the detour limit. */
  private final JSpinner detour;
  /** Worker count for routing and independent commodity-group fits. */
  private final JSpinner threads;
  /** Draft mapping of modes to observed OD tables, including the reference mode selection. */
  private final LogitCalibrationPanel observations;
  /** Probability and utility equations for the currently selected model. */
  private final ModalChoiceFormula formula = new ModalChoiceFormula();

  /**
   * Opens an estimation draft, restoring project preferences and legacy observed-table mappings.
   *
   * @param panel the open project's main window
   */
  public ModalChoiceEstimationDlg(NodusMapPanel panel) {
    super(panel.getMainFrame(), "", true);
    mapPanel = panel;
    project = panel.getNodusProject();
    setTitle(text("Title", "Modal choice estimation"));
    method.addItem(text("MNL", "Multinomial logit"));
    method.addItem(text("MNP", "Multinomial probit"));
    method.addItem(text("Proportional", "Proportional"));
    String savedMethod = project.getLocalProperty(PREFIX + "method", "MNL");
    for (int index = 0; index < METHODS.length; index++) {
      if (METHODS[index].equals(savedMethod)) {
        method.setSelectedIndex(index);
      }
    }
    routing.addItem(text("Fast", "Fast multi-flow"));
    routing.addItem(text("Exact", "Exact multi-flow"));
    routing.setSelectedIndex(project.getLocalProperty(PREFIX + "exact", false) ? 1 : 0);
    File directory = new File(project.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH));
    String[] files = directory.list((dir, name) -> name.endsWith(".costs"));
    if (files != null) {
      Arrays.sort(files);
      Arrays.stream(files).forEach(costFile::addItem);
    }
    // Estimation keeps its own last-used file, even when Assignment selects another one.
    String previousFile =
        project.getLocalProperty(
            PREFIX + "costFile", project.getLocalProperty(NodusC.PROP_COST_FUNCTIONS, ""));
    for (int index = 0; index < costFile.getItemCount(); index++) {
      if (previousFile.equals(costFile.getItemAt(index))) {
        costFile.setSelectedIndex(index);
      }
    }
    detour = spinner("detour", 0, 0, 1000, 0.1);
    threads = spinner("threads", HardwareUtils.getNbCores(), 1, 1024, 1);
    double savedPivotMaxAbs =
        project.getLocalProperty(PREFIX + "pivotMaxAbs", ModalParameterTable.DEFAULT_PIVOT_MAX_ABS);
    if (!Double.isFinite(savedPivotMaxAbs) || savedPivotMaxAbs <= 0) {
      savedPivotMaxAbs = ModalParameterTable.DEFAULT_PIVOT_MAX_ABS;
    }
    pivotMaxAbs = new JSpinner(new SpinnerNumberModel(savedPivotMaxAbs, 0.0, null, 0.5));
    ((JSpinner.DefaultEditor) pivotMaxAbs.getEditor()).getTextField().setColumns(8);
    tooltip(
        pivotMaxAbs,
        "pivotMaxAbs",
        "Maximum absolute pivot utility; enter a positive value (default 8).");
    commodityEstimation.addItem(text("SeparateGroups", "Separate by group"));
    commodityEstimation.addItem(text("JointGroups", "Joint across groups"));
    commodityEstimation.setSelectedIndex(
        project.getLocalProperty(PREFIX + "jointCommodityGroups", false) ? 1 : 0);
    tooltip(commodityEstimation, "commodityEstimation",
        "<html>Joint Logit and Probit share sensitivities and keep group-specific constants."
            + "<br>Joint Proportional shares each modal cost factor across groups.</html>");
    estimatePivots.setText(text("EstimatePivots", "Estimate pivots"));
    estimatePivots.setSelected(project.getLocalProperty(PREFIX + "estimatePivots", false));
    pivotMaxAbs.setEnabled(estimatePivots.isSelected());
    estimatePivots.addActionListener(
        event -> {
          pivotMaxAbs.setEnabled(estimatePivots.isSelected());
          updateFormula();
        });
    tooltip(
        estimatePivots,
        "estimatePivots",
        "Add bounded utility constants for each mode, OD pair and commodity group.");
    computeElasticities.setText(text("ComputeElasticities", "Compute elasticities"));
    computeElasticities.setSelected(
        project.getLocalProperty(PREFIX + "computeElasticities", false));
    tooltip(computeElasticities, "computeElasticities",
        "Save own-mode and cross-mode cost and transit-time elasticities in a linked report.");
    conditional.setText(text("Conditional", "Conditional cost coefficients"));
    conditional.setSelected(project.getLocalProperty(PREFIX + "conditional", true));
    tooltip(
        conditional,
        "conditional",
        "Checked: estimate one common cost coefficient across modes."
            + " Unchecked: estimate a separate cost coefficient for each mode.");
    conditional.addActionListener(event -> updateFormula());
    costChoice = savedTransform("costTransform", "logCost", true);
    proportionalCostChoice =
        savedTransform("proportionalCostTransform", "proportionalLogCost", false);
    configureTransformMenu(costTransform, text("CostTransform", "Cost transformation"));
    costTransform.addActionListener(event -> {
      if (isProportional()) {
        proportionalCostChoice = selectedTransform(costTransform);
      } else {
        costChoice = selectedTransform(costTransform);
      }
      updateFormula();
    });
    includeTime.setText(text("IncludeTime", "Include transit time"));
    includeTime.setSelected(project.getLocalProperty(PREFIX + "includeTime", false));
    includeTime.addActionListener(event -> updateFormula());
    movingTimeOnly.setText(text("MovingTimeOnly", "Moving time only"));
    movingTimeOnly.setSelected(project.getLocalProperty(PREFIX + "movingTimeOnly", false));
    tooltip(movingTimeOnly, "movingTimeOnly",
        "Checked: use time on movement links only. Unchecked: use the complete route duration.");
    timeInHours.setText(text("TimeInHours", "Use hours"));
    timeInHours.setSelected(project.getLocalProperty(PREFIX + "timeInHours", false));
    tooltip(timeInHours, "timeInHours",
        "Convert seconds to hours before applying the transformation.");
    conditionalTime.setText(text("ConditionalTime", "Conditional transit-time coefficients"));
    conditionalTime.setSelected(project.getLocalProperty(PREFIX + "conditionalTime", false));
    conditionalTime.addActionListener(event -> updateFormula());
    configureTransformMenu(timeTransform, text("TimeTransform", "Transit-time transformation"));
    timeTransform.setSelectedIndex(savedTransform("timeTransform", "logTime", false).ordinal());
    timeTransform.addActionListener(event -> updateFormula());
    tooltip(includeTime, "includeTime",
        "Use the duration of each mode's cheapest admissible route.");
    tooltip(timeTransform, "timeTransform",
        "Natural-log and Box–Cox transformations require positive route durations.");
    boxCoxRangeLabel.setText(text("BoxCoxRange", "Box–Cox λ range"));
    boxCoxRangeLabel.setLabelFor(boxCoxRange);
    for (int limit = LogitCalibration.MIN_BOX_COX_LIMIT;
        limit <= LogitCalibration.MAX_BOX_COX_LIMIT; limit++) {
      boxCoxRange.addItem("−" + limit + " / +" + limit);
    }
    int savedLimit =
        project.getLocalProperty(PREFIX + "boxCoxLimit", LogitCalibration.DEFAULT_BOX_COX_LIMIT);
    if (savedLimit < LogitCalibration.MIN_BOX_COX_LIMIT
        || savedLimit > LogitCalibration.MAX_BOX_COX_LIMIT) {
      savedLimit = LogitCalibration.DEFAULT_BOX_COX_LIMIT;
    }
    boxCoxRange.setSelectedIndex(savedLimit - LogitCalibration.MIN_BOX_COX_LIMIT);
    tooltip(boxCoxRange, "boxCoxRange", "Use this search range for each fitted Box–Cox exponent.");
    boxCoxRangeLabel.setToolTipText(boxCoxRange.getToolTipText());
    generalizedCost.setText(text("GeneralizedCost", "Generalized cost specification"));
    generalizedCost.setSelected(project.getLocalProperty(PREFIX + "generalizedCost", false));
    configureTransformMenu(generalizedCostTransform,
        text("GeneralizedCostTransform", "Generalized-cost transformation"));
    generalizedCostTransform.setSelectedIndex(
        savedTransform("generalizedCostTransform", ModalTransform.LOG).ordinal());
    generalizedCostTransform.addActionListener(event -> updateFormula());
    generalizedCost.addActionListener(event -> updateFormula());
    timeInHours.addActionListener(event -> updateFormula());
    tooltip(generalizedCost, "generalizedCost",
        "<html>Use monetary cost + value of time"
            + " × selected route duration. Use monetary costs without a separate cargo-time"
            + " charge.</html>");
    exogenousVot.setText(text("ExogenousVot", "Use exogenous VOT values"));
    exogenousVot.setSelected(project.getLocalProperty(PREFIX + "exogenousVot", false));
    exogenousVot.addActionListener(event -> updateFormula());
    tooltip(exogenousVot, "exogenousVot",
        "<html>Hold the source file's VOT values fixed in monetary units per tonne-hour."
            + "<br>Requires VOT declarations and transit-time functions in the source file."
            + "<br>With separate transformations, VOT applies at the fitted sample references."
            + "</html>");
    LogitCalibrationSettings settings = LogitCalibrationSettings.NONE;
    try {
      settings =
          LogitCalibrationSettings.decode(
              project.getLocalProperty(LogitCalibrationSettings.PROPERTY, ""));
    } catch (IllegalArgumentException failure) {
      panel.showAssignmentMessage(failure.getMessage(), JOptionPane.WARNING_MESSAGE);
    }
    observations = new LogitCalibrationPanel(
        ODReader.getValidODTables(project), settings,
        mode -> TransportNames.modeName(project::getProperty, mode));
    observations.setPreferredVisibleRows(5);
    observations.addReferenceChangeListener(event -> updateFormula());
    readSourceCapabilities();
    updateModel();
    method.addActionListener(event -> updateModel());
    costFile.addActionListener(event -> {
      readSourceCapabilities();
      updateModel();
    });
    tooltip(
        method,
        "method",
        "Each run estimates only the selected method using all mapped modal OD tables.");
    tooltip(
        costFile,
        "costFile",
        "<html>Choose the existing file supplying transport costs."
            + "<br>Base and commodity/class definitions apply."
            + " Numbered scenario overrides are ignored.</html>");
    tooltip(
        routing,
        "routing",
        "<html>Compute modal costs with fast Dijkstra or exact A-star routing."
            + "<br>Both use one search per mode/means, without cost markup.</html>");
    tooltip(
        detour,
        "detour",
        "<html>Maximum route length as a multiple of the least-cost reference"
            + " route's length.<br>Set 0 to disable the detour limit.</html>");
    tooltip(
        threads,
        "threads",
        "<html>Set the number of workers used for route costs and"
            + " commodity-group parameter fitting.</html>");
    destinationCosts.setText(project.getLocalProperty(PREFIX + "destinationCosts", ""));
    tooltip(
        destinationCosts,
        "destinationCosts",
        "<html>Enter a file name to save a calibrated copy in the project folder."
            + "<br>The destination name also names the parameter table and report."
            + "<br>Leave blank to update the source cost file.</html>");
    mergedMatrix.setText(project.getLocalProperty(PREFIX + "mergedMatrix", ""));
    tooltip(
        mergedMatrix,
        "mergedMatrix",
        "<html>Optional OD table containing summed quantities by group, origin and destination."
            + "<br>Leave blank to skip merging. Select this table later in Assignment.</html>");
    tabs.addTab(text("DataAndRouting", "Data and routing"), scrollTab(dataPage()));
    tabs.addTab(text("Specification", "Model specification"), scrollTab(modelPage()));
    JPanel content = new JPanel(new BorderLayout(0, 8));
    content.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
    content.add(tabs, BorderLayout.CENTER);
    content.add(actions(), BorderLayout.SOUTH);
    setContentPane(content);
    packToScreen(panel);
  }

  private JPanel dataPage() {
    JPanel controls = new JPanel(new GridLayout(0, 2, 12, 4));
    addControl(controls, text("Costs", "Source cost functions:"), costFile);
    addControl(controls, text("DestinationCosts", "Destination cost functions (optional):"),
        destinationCosts);
    addControl(controls, text("MergedMatrix", "Merged OD table (optional):"), mergedMatrix);
    addControl(controls, text("Routing", "Route-cost computation:"), routing);
    addControl(controls, text("Detour", "Maximum detour ratio (0 = unlimited):"), detour);
    addControl(controls, text("Threads", "Worker threads:"), threads);
    JPanel data = new JPanel(new BorderLayout(0, 12));
    data.add(controls, BorderLayout.NORTH);
    data.add(observations, BorderLayout.CENTER);
    return data;
  }

  private JPanel modelPage() {
    JPanel options = new JPanel(new GridBagLayout());
    addModelOption(options, controlLabel(text("Method", "Modal-choice method:"), method), 0, 0);
    addModelOption(options, method, 0, 1);
    JLabel commodityLabel = controlLabel(
        text("CommodityEstimation", "Commodity-group estimation"), commodityEstimation);
    addModelOption(options, commodityLabel, 1, 0);
    addModelOption(options, commodityEstimation, 1, 1);
    addModelOption(options, conditional, 2, 0);
    addModelOption(options, costTransform, 2, 1);
    addModelOption(options, includeTime, 3, 0);
    addModelOption(options, conditionalTime, 4, 0);
    addModelOption(options, timeTransform, 4, 1);
    addModelOption(options, movingTimeOnly, 5, 0);
    addModelOption(options, timeInHours, 5, 1);
    JPanel boxCoxRangeRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
    boxCoxRangeRow.add(boxCoxRangeLabel);
    boxCoxRangeRow.add(javax.swing.Box.createHorizontalStrut(8));
    boxCoxRangeRow.add(boxCoxRange);
    addModelOption(options, generalizedCost, 6, 0);
    addModelOption(options, generalizedCostTransform, 6, 1);
    addModelOption(options, exogenousVot, 7, 0);
    addModelOption(options, boxCoxRangeRow, 7, 1);
    JPanel pivotLimitRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
    pivotLimitRow.add(controlLabel(text("PivotMaxAbs", "Maximum absolute pivot:"), pivotMaxAbs));
    pivotLimitRow.add(javax.swing.Box.createHorizontalStrut(8));
    pivotLimitRow.add(pivotMaxAbs);
    addModelOption(options, estimatePivots, 8, 0);
    addModelOption(options, pivotLimitRow, 8, 1);
    addModelOption(options, computeElasticities, 9, 0);
    JPanel formulaPreview = new JPanel(new BorderLayout());
    formulaPreview.setBorder(
        BorderFactory.createTitledBorder(text("Specification", "Model specification")));
    formulaPreview.add(formula, BorderLayout.CENTER);
    JPanel specification = new JPanel(new BorderLayout(0, 8));
    specification.add(options, BorderLayout.NORTH);
    specification.add(formulaPreview, BorderLayout.SOUTH);
    JPanel model = new JPanel(new BorderLayout());
    model.add(specification, BorderLayout.NORTH);
    return model;
  }

  private static JScrollPane scrollTab(JPanel page) {
    page.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
    JScrollPane scroll = new JScrollPane(page);
    scroll.setBorder(BorderFactory.createEmptyBorder());
    scroll.getVerticalScrollBar().setUnitIncrement(page.getFontMetrics(page.getFont()).getHeight());
    return scroll;
  }

  private JPanel actions() {
    final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
    JButton cancel = new JButton(text("Cancel", "Cancel"));
    JButton estimate = new JButton(text("Estimate", "Estimate"));
    tooltip(cancel, "cancel", "Close the dialog without estimating or saving changes.");
    tooltip(
        estimate,
        "estimate",
        "Compute modal costs and save estimated parameters in the database table.");
    estimate.setEnabled(costFile.getItemCount() > 0);
    cancel.addActionListener(event -> dispose());
    estimate.addActionListener(event -> startEstimation());
    buttons.add(cancel);
    buttons.add(estimate);
    displayReport.setText(text("DisplayReport", "Display estimation report in web browser"));
    displayReport.setSelected(project.getLocalProperty(PREFIX + "displayReport", false));
    tooltip(
        displayReport,
        "displayReport",
        "Open the HTML estimation report in the web browser after successful estimation.");
    JPanel actions = new JPanel(new BorderLayout());
    actions.add(displayReport, BorderLayout.WEST);
    actions.add(buttons, BorderLayout.EAST);
    getRootPane().setDefaultButton(estimate);
    return actions;
  }

  private void packToScreen(Component owner) {
    pack();
    GraphicsConfiguration display = getGraphicsConfiguration();
    Rectangle screen = display.getBounds();
    Insets insets = getToolkit().getScreenInsets(display);
    screen.x += insets.left;
    screen.y += insets.top;
    screen.width -= insets.left + insets.right;
    screen.height -= insets.top + insets.bottom;
    setSize(Math.min(getWidth(), screen.width), Math.min(getHeight(), screen.height));
    setLocationRelativeTo(owner);
    setLocation(
        Math.max(screen.x, Math.min(getX(), screen.x + screen.width - getWidth())),
        Math.max(screen.y, Math.min(getY(), screen.y + screen.height - getHeight())));
  }

  private boolean isProportional() {
    return "Proportional".equals(selectedMethod());
  }

  private void readSourceCapabilities() {
    sourceHasTime = false;
    sourceHasVot = false;
    String name = (String) costFile.getSelectedItem();
    if (name == null) {
      return;
    }
    Path folder = Path.of(project.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH));
    try (InputStream input = Files.newInputStream(folder.resolve(name))) {
      Properties costs = new Properties();
      costs.load(input);
      sourceHasTime = CostParser.hasDurationFunctions(costs);
      sourceHasVot = !CostParser.baseValueOfTimeProperties(costs).isEmpty();
    } catch (IOException | IllegalArgumentException ignored) {
      // The selected file is validated again when estimation starts.
    }
  }

  private boolean includesTime() {
    return !isProportional() && sourceHasTime && includeTime.isSelected();
  }

  private boolean usesGeneralizedCost() {
    return sourceHasTime && !isProportional() && generalizedCost.isSelected();
  }

  private boolean usesExogenousVot() {
    return sourceHasTime && sourceHasVot && exogenousVot.isSelected();
  }

  /** Keeps the reference, transformations and equations synchronized with the selection. */
  private void updateModel() {
    observations.setMethod(selectedMethod());
    costTransform.setSelectedIndex(
        (isProportional() ? proportionalCostChoice : costChoice).ordinal());
    tooltip(costTransform, isProportional() ? "proportionalCostTransform" : "costTransform",
        isProportional()
            ? "Transform the cost used in inverse weights. Log and Box–Cox require costs above 1."
            : "Transform the cost of each mode's cheapest admissible route.");
    generalizedCost.setEnabled(sourceHasTime && !isProportional());
    updateFormula();
  }

  private void updateFormula() {
    boolean useGeneralizedCost = usesGeneralizedCost();
    final boolean useExogenousVot = usesExogenousVot();
    final boolean timeAvailable = !isProportional() && sourceHasTime;
    boolean separateTime = includesTime() && !useGeneralizedCost;
    final boolean useTimeOptions = separateTime || useGeneralizedCost || useExogenousVot;
    conditional.setEnabled(!isProportional() && !useGeneralizedCost);
    costTransform.setEnabled(!useGeneralizedCost);
    generalizedCostTransform.setEnabled(useGeneralizedCost);
    exogenousVot.setEnabled(sourceHasTime && sourceHasVot);
    includeTime.setVisible(timeAvailable);
    conditionalTime.setVisible(timeAvailable);
    timeTransform.setVisible(timeAvailable);
    movingTimeOnly.setVisible(timeAvailable || (sourceHasTime && sourceHasVot));
    timeInHours.setVisible(timeAvailable || (sourceHasTime && sourceHasVot));
    includeTime.setEnabled(timeAvailable && !useGeneralizedCost);
    timeTransform.setEnabled(separateTime);
    conditionalTime.setEnabled(useTimeOptions && !useExogenousVot);
    if (useGeneralizedCost) {
      tooltip(conditionalTime, "conditionalTime.generalized",
          "Checked: estimate one shared value of time across modes."
              + " Unchecked: estimate a separate value of time for each mode.");
    } else {
      tooltip(conditionalTime, "conditionalTime",
          "Checked: estimate one common transit-time coefficient across modes."
              + " Unchecked: estimate a separate transit-time coefficient for each mode.");
    }
    movingTimeOnly.setEnabled(useTimeOptions);
    timeInHours.setEnabled(useTimeOptions);
    ModalTransform activeCostTransform =
        selectedTransform(useGeneralizedCost ? generalizedCostTransform : costTransform);
    boolean boxCoxSelected = activeCostTransform == ModalTransform.BOX_COX
        || (separateTime && selectedTransform(timeTransform) == ModalTransform.BOX_COX);
    boxCoxRange.setEnabled(boxCoxSelected);
    boxCoxRangeLabel.setEnabled(boxCoxSelected);
    formula.setMethod(
        selectedMethod(), estimatePivots.isSelected(), observations.getReferenceMode(),
        conditional.isSelected(), activeCostTransform, separateTime,
        selectedTransform(timeTransform), conditionalTime.isSelected() && !useExogenousVot,
        useGeneralizedCost,
        timeInHours.isSelected(), useExogenousVot);
  }

  private static void addModelOption(JPanel panel, JComponent control, int row, int column) {
    GridBagConstraints position = new GridBagConstraints();
    position.gridx = column;
    position.gridy = row;
    position.weightx = column == 1 ? 1 : 0;
    position.anchor = GridBagConstraints.LINE_START;
    position.insets = new Insets(1, 12, 1, 12);
    panel.add(control, position);
  }

  private ModalTransform savedTransform(String name, String oldName, boolean defaultLog) {
    return savedTransform(name,
        ModalTransform.fromLog(project.getLocalProperty(PREFIX + oldName, defaultLog)));
  }

  private ModalTransform savedTransform(String name, ModalTransform fallback) {
    try {
      return ModalTransform.valueOf(project.getLocalProperty(PREFIX + name, fallback.name()));
    } catch (IllegalArgumentException invalid) {
      return fallback;
    }
  }

  private void configureTransformMenu(JComboBox<String> menu, String accessibleName) {
    menu.addItem(text("NoTransform", "No transform"));
    menu.addItem(text("LnTransform", "Ln transform"));
    menu.addItem(text("BoxCoxTransform", "Box–Cox transform"));
    menu.getAccessibleContext().setAccessibleName(accessibleName);
  }

  private static ModalTransform selectedTransform(JComboBox<String> menu) {
    return ModalTransform.values()[menu.getSelectedIndex()];
  }

  /**
   * Adds a label/control pair and makes the control's explanatory tooltip available on its label.
   */
  private static void addControl(JPanel controls, String text, JComponent component) {
    controls.add(controlLabel(text, component));
    controls.add(component);
  }

  private static JLabel controlLabel(String text, JComponent component) {
    JLabel label = new JLabel(text);
    label.setLabelFor(component);
    label.setToolTipText(component.getToolTipText());
    return label;
  }

  /** Uses Nodus's localized tooltip keys, including the editable part of a spinner. */
  private void tooltip(JComponent component, String key, String fallback) {
    component.setToolTipText(text("tooltip." + key, fallback));
    if (component instanceof JSpinner) {
      JSpinner.DefaultEditor editor = (JSpinner.DefaultEditor) ((JSpinner) component).getEditor();
      editor.getTextField().setToolTipText(component.getToolTipText());
    }
  }

  /** Returns the stable stored method ID corresponding to the localized selector caption. */
  private String selectedMethod() {
    return METHODS[method.getSelectedIndex()];
  }

  /**
   * Restores a finite in-range project preference, falling back to the supplied default otherwise.
   */
  private JSpinner spinner(String key, double fallback, double min, double max, double step) {
    double saved = project.getLocalProperty(PREFIX + key, fallback);
    if (!Double.isFinite(saved) || saved < min || saved > max) {
      saved = fallback;
    }
    if (step == 1) {
      return new JSpinner(new SpinnerNumberModel((int) saved, (int) min, (int) max, 1));
    }
    return new JSpinner(new SpinnerNumberModel(saved, min, max, step));
  }

  /** Resolves a project-local destination. */
  private Path outputPath(Path source) throws IOException {
    String name = destinationCosts.getText().strip();
    if (name.isEmpty()) {
      return source;
    }
    if (!name.endsWith(NodusC.TYPE_COSTS)) {
      name += NodusC.TYPE_COSTS;
    }
    try {
      ModalParameterTable.nameForCostFile(name);
    } catch (IllegalArgumentException failure) {
      throw new IllegalArgumentException(
          text(
              "InvalidDestinationCosts",
              "Enter a file name with up to 57 characters before .costs. Use letters A–Z,"
                  + " digits, spaces, underscores, hyphens, ampersands or parentheses."));
    }
    Path output = source.resolveSibling(name);
    if (source.getFileName().toString().equalsIgnoreCase(name)
        || (Files.exists(output) && Files.isSameFile(source, output))) {
      throw new IllegalArgumentException(
          text(
              "SameDestinationCosts", "Choose a destination different from the source cost file."));
    }
    if (Files.isSymbolicLink(output)) {
      throw new IllegalArgumentException(
          text("LinkedDestinationCosts", "Choose a regular file for the destination."));
    }
    return output;
  }

  private ModalEstimationOutput confirmOutputs(ModalEstimationOutput output, boolean tableExists) {
    if (!output.requiresConfirmation()) {
      if (tableExists
          && JOptionPane.showConfirmDialog(
                  this,
                  text(
                          "OverwriteTable",
                          "The parameter table already exists. Replace its contents?")
                      + "\n"
                      + output.parameterTable(),
                  getTitle(),
                  JOptionPane.YES_NO_OPTION,
                  JOptionPane.WARNING_MESSAGE)
              != JOptionPane.YES_OPTION) {
        return null;
      }
      return output;
    }
    String message =
        text("OverwriteCostFile", "The destination cost file already exists.")
            + "\n"
            + output.costFile().getFileName();
    if (tableExists) {
      message +=
          "\n\n"
              + text(
                  "ReplaceParameterTableContents",
                  "Continuing will replace the contents of this parameter table.")
              + "\n"
              + output.parameterTable();
    }
    String[] choices = {
      text("Cancel", "Cancel"),
      text("Overwrite", "Overwrite"),
      text("KeepAndUpdateParams", "Keep and update params")
    };
    int choice =
        JOptionPane.showOptionDialog(
            this,
            message,
            getTitle(),
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            choices,
            choices[0]);
    if (choice == 1) {
      return output;
    }
    return choice == 2 ? output.keepingDestination() : null;
  }

  /**
   * Commits the draft, persists valid preferences and starts one background estimation.
   *
   * <p>Validation errors keep the dialog open. Only after validation and the assignment-menu guard
   * pass are preferences saved and the dialog disposed. The worker owns the calibration's
   * try-with-resources scope and always restores the shared menu on completion. Confirmed
   * cancellation is silent here because the progress control already handled that interaction.
   */
  private void startEstimation() {
    final LogitCalibrationSettings settings;
    final AssignmentParameters parameters = new AssignmentParameters(project);
    final boolean exact = routing.getSelectedIndex() == 1;
    final boolean pivots = estimatePivots.isSelected();
    final boolean elasticities = computeElasticities.isSelected();
    final boolean jointCommodityGroups = commodityEstimation.getSelectedIndex() == 1;
    final boolean conditionalFit = conditional.isSelected();
    final ModalTransform selectedCostTransform = selectedTransform(costTransform);
    final boolean useTime = includesTime();
    final boolean useGeneralizedCost = usesGeneralizedCost();
    final boolean useExogenousVot = usesExogenousVot();
    final ModalTransform selectedGeneralizedCostTransform =
        selectedTransform(generalizedCostTransform);
    final ModalTransform selectedTimeTransform = selectedTransform(timeTransform);
    final boolean conditionalTimeFit = conditionalTime.isSelected();
    final boolean movingOnly = movingTimeOnly.isSelected();
    final boolean inHours = timeInHours.isSelected();
    final int lambdaLimit = LogitCalibration.MIN_BOX_COX_LIMIT + boxCoxRange.getSelectedIndex();
    final boolean openReport = displayReport.isSelected();
    final String selectedCostFile;
    final ModalEstimationOutput requestedOutput;
    final double maxAbs;
    int validationTab = DATA_TAB;
    try {
      settings = observations.getSettings();
      for (JSpinner spinner : new JSpinner[] {detour, threads}) {
        spinner.commitEdit();
      }
      parameters.setModalSplitMethodName(selectedMethod());
      selectedCostFile = costFile.getSelectedItem().toString();
      parameters.setCostFunctions(selectedCostFile);
      Path source = parameters.getCostFunctionsPath();
      requestedOutput = ModalEstimationOutput.prepare(
          source, outputPath(source), mergedMatrix.getText(), settings);
      parameters.setMaxDetourRatio(((Number) detour.getValue()).doubleValue());
      parameters.setThreads(((Number) threads.getValue()).intValue());
      validationTab = MODEL_TAB;
      if (pivots) {
        pivotMaxAbs.commitEdit();
      }
      maxAbs =
          ModalParameterTable.validatePivotMaxAbs(((Number) pivotMaxAbs.getValue()).doubleValue());
    } catch (Exception failure) {
      tabs.setSelectedIndex(validationTab);
      JOptionPane.showMessageDialog(
          this, failure.getMessage(), getTitle(), JOptionPane.ERROR_MESSAGE);
      return;
    }
    if (!mapPanel.getAssignmentMenuItem().isEnabled()) {
      return;
    }
    final boolean tableExists;
    final boolean mergedExists;
    try {
      tableExists = requestedOutput.parameterTableExists(project.getMainJDBCConnection());
      mergedExists = requestedOutput.mergedTableExists(project.getMainJDBCConnection());
    } catch (Exception failure) {
      tabs.setSelectedIndex(DATA_TAB);
      JOptionPane.showMessageDialog(
          this, failure.getMessage(), getTitle(), JOptionPane.ERROR_MESSAGE);
      return;
    }
    final ModalEstimationOutput output = confirmOutputs(requestedOutput, tableExists);
    if (output == null) {
      return;
    }
    int mergeChoice = 1;
    if (mergedExists) {
      String[] choices = {
        text("Cancel", "Cancel"), text("Overwrite", "Overwrite"), text("SkipMerge", "Skip merging")
      };
      mergeChoice =
          JOptionPane.showOptionDialog(
              this,
              text("OverwriteMergedMatrix", "The merged OD table already exists.")
                  + "\n"
                  + output.mergedTable(),
              getTitle(),
              JOptionPane.DEFAULT_OPTION,
              JOptionPane.WARNING_MESSAGE,
              null,
              choices,
              choices[0]);
      if (mergeChoice != 1 && mergeChoice != 2) {
        return;
      }
    }
    // Skipping applies only to this run; retain the requested name for the next estimation.
    final boolean mergeOutput = mergeChoice != 2;
    final boolean overwriteMerge = mergedExists && mergeChoice == 1;
    project.setLocalProperty(LogitCalibrationSettings.PROPERTY, settings.encode());
    project.setLocalProperty(PREFIX + "mergedMatrix", output.mergedTable());
    project.setLocalProperty(PREFIX + "method", selectedMethod());
    project.setLocalProperty(PREFIX + "costFile", selectedCostFile);
    project.setLocalProperty(
        PREFIX + "destinationCosts",
        output.isCopy() ? output.costFile().getFileName().toString() : "");
    project.setLocalProperty(PREFIX + "exact", exact);
    project.setLocalProperty(PREFIX + "detour", detour.getValue().toString());
    project.setLocalProperty(PREFIX + "threads", threads.getValue().toString());
    project.setLocalProperty(PREFIX + "estimatePivots", pivots);
    project.setLocalProperty(PREFIX + "computeElasticities", elasticities);
    project.setLocalProperty(PREFIX + "jointCommodityGroups", jointCommodityGroups);
    project.setLocalProperty(PREFIX + "conditional", conditionalFit);
    project.setLocalProperty(PREFIX + "costTransform", costChoice.name());
    project.setLocalProperty(PREFIX + "proportionalCostTransform", proportionalCostChoice.name());
    project.setLocalProperty(PREFIX + "includeTime", includeTime.isSelected());
    project.setLocalProperty(PREFIX + "generalizedCost", generalizedCost.isSelected());
    project.setLocalProperty(PREFIX + "exogenousVot", exogenousVot.isSelected());
    project.setLocalProperty(PREFIX + "generalizedCostTransform",
        selectedGeneralizedCostTransform.name());
    project.setLocalProperty(PREFIX + "timeTransform", selectedTimeTransform.name());
    project.setLocalProperty(PREFIX + "conditionalTime", conditionalTimeFit);
    project.setLocalProperty(PREFIX + "movingTimeOnly", movingOnly);
    project.setLocalProperty(PREFIX + "timeInHours", inHours);
    project.setLocalProperty(PREFIX + "boxCoxLimit", Integer.toString(lambdaLimit));
    project.setLocalProperty(PREFIX + "displayReport", openReport);
    project.setLocalProperty(PREFIX + "pivotMaxAbs", Double.toString(maxAbs));
    mapPanel.getAssignmentMenuItem().setEnabled(false);
    mapPanel.beginCancellableTask();
    dispose();
    new SwingWorker<Boolean, Void>() {
      private boolean warnAboutBounds;
      private boolean warnAboutTimeValues;

      @Override
      protected Boolean doInBackground() throws Exception {
        try (LogitCalibration calibration = new LogitCalibration(parameters, settings)) {
          calibration.setJointCommodityGroups(jointCommodityGroups);
          calibration.setConditional(conditionalFit);
          calibration.setVariables(selectedCostTransform, useTime, selectedTimeTransform);
          calibration.setConditionalTime(conditionalTimeFit);
          calibration.setGeneralizedCost(useGeneralizedCost);
          calibration.setExogenousVot(useExogenousVot);
          calibration.setComputeElasticities(elasticities);
          calibration.setGeneralizedCostTransform(selectedGeneralizedCostTransform);
          calibration.setTransitTimeOptions(movingOnly, inHours);
          calibration.setBoxCoxLimit(lambdaLimit);
          boolean saved = calibration.estimateToTable(
              exact, pivots, maxAbs, mergeOutput, overwriteMerge, output);
          warnAboutBounds = saved && calibration.hasNonNegativeCoefficients();
          warnAboutTimeValues = saved && calibration.hasNonPositiveTimeValues();
          return saved;
        }
      }

      @Override
      protected void done() {
        try {
          if (get() && !mapPanel.isTaskCancelled()) {
            mapPanel.getSoundPlayer().play(SoundPlayer.SOUND_OK);
            if (warnAboutBounds || warnAboutTimeValues) {
              StringBuilder warning = new StringBuilder();
              if (warnAboutBounds) {
                warning.append(text("CoefficientBoundWarning",
                    "One or more cost or transit-time coefficients reached the zero upper bound."))
                    .append('\n');
              }
              if (warnAboutTimeValues) {
                warning.append(text("TimeValueBoundWarning",
                    "One or more values of time were estimated at zero.")).append('\n');
              }
              warning.append(text("BoundaryEstimatesSaved",
                  "The estimates were saved. See the report for the affected parameters."));
              mapPanel.showAssignmentMessage(warning.toString(), JOptionPane.WARNING_MESSAGE);
            }
            if (openReport) {
              new HelpBrowser().launchBrowser(output.reportFile().toUri());
            }
          } else {
            mapPanel.getSoundPlayer().play(SoundPlayer.SOUND_FAILURE);
          }
        } catch (InterruptedException failure) {
          Thread.currentThread().interrupt();
          mapPanel.getSoundPlayer().play(SoundPlayer.SOUND_FAILURE);
        } catch (ExecutionException failure) {
          if (failure.getCause() instanceof OutOfMemoryError exhausted) {
            HeapMemoryMonitor.showOutOfMemory(mapPanel, exhausted);
          } else if (!(failure.getCause() instanceof CancellationException)) {
            mapPanel.showAssignmentMessage(
                failure.getCause().getMessage(), JOptionPane.ERROR_MESSAGE);
          }
          mapPanel.getSoundPlayer().play(SoundPlayer.SOUND_FAILURE);
        } catch (CancellationException cancelled) {
          // Cancellation leaves previous coefficients and scenario results untouched.
          mapPanel.getSoundPlayer().play(SoundPlayer.SOUND_FAILURE);
        } finally {
          mapPanel.endCancellableTask();
          mapPanel.getAssignmentMenuItem().setEnabled(true);
          mapPanel.resetText();
        }
      }
    }.execute();
  }

  private String text(String key, String fallback) {
    return i18n.get(ModalChoiceEstimationDlg.class, key, fallback);
  }
}
