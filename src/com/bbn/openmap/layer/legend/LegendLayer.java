/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer.legend;

import com.bbn.openmap.Environment;
import com.bbn.openmap.Layer;
import com.bbn.openmap.event.ProjectionEvent;
import com.bbn.openmap.layer.legend.NetworkLegend.Grouping;
import com.bbn.openmap.layer.legend.ResultMapDecoration.Options;
import com.bbn.openmap.layer.legend.ResultMapDecoration.Position;
import com.bbn.openmap.layer.legend.ResultMapDecoration.Presentation;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.proj.Length;
import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.swing.DefaultCheckListModel;
import edu.uclouvain.swing.JCheckList;
import edu.uclouvain.swing.JPositionChooser;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.function.DoubleSupplier;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import javax.swing.Box;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/** Project layer for map titles, legends, a scale bar, and a compass. */
public final class LegendLayer extends Layer {
  private static final long serialVersionUID = 1L;
  private static final I18n i18n = Environment.getI18n();
  private static final String VISIBLE = "legend.visible";
  private static final String SHOW_LEGEND = "legend.show";
  private static final String MAP_TITLE = "legend.map.title";
  private static final String TITLE_VISIBLE = "legend.title.visible";
  private static final String TITLE_POSITION = "legend.title.position";
  private static final String RESULTS_VISIBLE = "legend.results.visible";
  private static final String RESULTS_POSITION = "legend.results.position";
  private static final String LEGEND_POSITION = "legend.position";
  private static final String LEGEND_LAYER = "legend.layer.";
  private static final String LINKS_BY_MODE = "legend.links.byMode";
  private static final String NODES_BY_SYMBOL = "legend.nodes.bySymbol";
  private static final String SCALE_VISIBLE = "legend.scale.visible";
  private static final String SCALE_POSITION = "legend.scale.position";
  private static final String SCALE_UNIT = "legend.scale.unit";
  private static final String COMPASS_VISIBLE = "legend.compass.visible";
  private static final String COMPASS_POSITION = "legend.compass.position";
  private static final Position DEFAULT_COMPASS_POSITION = Position.UPPER_RIGHT;
  private static final int CHECKBOX_INSET = 5;
  private static final List<Length> SCALE_UNITS =
      List.of(Length.KM, Length.METER, Length.NM, Length.MILE);

  private record Labels(String title, String unit) {}

  private record LayerChoice(String id, String label) {
    @Override
    public String toString() {
      return label;
    }
  }

  private record GroupingChoices(JRadioButton byMode, JRadioButton bySymbol) {
    Grouping selection() {
      return new Grouping(byMode.isSelected(), bySymbol.isSelected());
    }
  }

  private record Result(ResultMapDecoration decoration, Position position, Labels edited) {
    Result at(Position position) {
      return new Result(decoration, position, edited);
    }

    Labels labels() {
      Options defaults = decoration.options();
      return edited == null ? new Labels(defaults.title(), defaults.unit()) : edited;
    }

    static Result visible(Result result) {
      return result != null && result.decoration().isVisible() ? result : null;
    }
  }

  private record Scale(boolean visible, Position position, Length unit) {}

  private record Compass(boolean visible, Position position) {}

  /** Supplies the zoom threshold for rendering detailed network styles. */
  private final DoubleSupplier renderingScaleThreshold;

  /** Base network legend. */
  private volatile NetworkLegend networkLegend;

  /** Current link result annotation, or {@code null} if none is set. */
  private volatile Result links;

  /** Current node result annotation, or {@code null} if none is set. */
  private volatile Result nodes;

  /** Whether to show the network's legend entries. */
  private volatile boolean showLegend = true;

  /** IDs of layers omitted from the legend. */
  private volatile Set<String> excludedLayers = Set.of();

  /** Grouping choices for the base network legend. */
  private volatile Grouping grouping = Grouping.BY_LAYER;

  /** Text of the independent map title. */
  private volatile String mapTitle = "";

  /** Whether to draw the map title. */
  private volatile boolean showTitle = true;

  /** Anchor of the map title. */
  private volatile Position titlePosition = Position.CENTER_TOP;

  /** Whether to draw the result legends. */
  private volatile boolean showResults = true;

  /** User-selected result legend anchor, or {@code null} for automatic placement. */
  private volatile Position resultsPosition;

  private record ResultControls(
      JCheckBox checkbox, JButton editor, JPositionChooser chooser, JLabel label) {
    void setAvailable(boolean available) {
      checkbox.setEnabled(available);
      editor.setEnabled(available);
      chooser.setEnabled(available);
      label.setEnabled(available);
    }
  }

  /** Result controls in the current properties editor, if created. */
  private volatile ResultControls resultControls;

  /** Prevents programmatic position updates from changing the saved result position. */
  private boolean refreshingResultControls;

  /** Refreshes result controls when a network layer starts or stops displaying results. */
  private final PropertyChangeListener resultVisibilityListener = event -> refreshResultControls();

  /** Refreshes result controls when a network layer is shown or hidden. */
  private final ComponentAdapter layerVisibilityListener =
      new ComponentAdapter() {
        @Override
        public void componentShown(ComponentEvent event) {
          refreshResultControls();
        }

        @Override
        public void componentHidden(ComponentEvent event) {
          refreshResultControls();
        }
      };

  /** User-selected default legend position, or {@code null} to use automatic placement. */
  private volatile Position legendPosition;

  /** Scale bar visibility, position, and distance unit. */
  private volatile Scale scale = new Scale(false, Position.BOTTOM_RIGHT, Length.KM);

  /** Compass visibility and position. */
  private volatile Compass compass = new Compass(false, DEFAULT_COMPASS_POSITION);

  /** Creates a legend layer with no zoom threshold for result styles. */
  public LegendLayer() {
    this(() -> -1);
  }

  /**
   * Creates a mandatory layer for an open project.
   *
   * @param renderingScaleThreshold the map's current threshold for detailed result styles
   */
  public LegendLayer(DoubleSupplier renderingScaleThreshold) {
    this.renderingScaleThreshold = renderingScaleThreshold;
    setName(text("Legend", "Legend"));
    setRemovable(false);
    setVisible(true);
  }

  /**
   * Supplies the base network layers and labels.
   *
   * @param links project link layers
   * @param nodes project node layers
   * @param projectProperties project properties containing optional mode labels
   * @param nodeStyleName lookup for a configured node style name
   */
  public void setNetwork(
      NodusEsriLayer[] links,
      NodusEsriLayer[] nodes,
      Properties projectProperties,
      IntFunction<String> nodeStyleName) {
    removeLayerListeners();
    networkLegend = new NetworkLegend(links, nodes, projectProperties, nodeStyleName);
    for (NodusEsriLayer layer : networkLegend.layers()) {
      layer.addComponentListener(layerVisibilityListener);
      layer.addPropertyChangeListener("displayResults", resultVisibilityListener);
    }
    refreshResultControls();
    repaint();
  }

  /**
   * Replaces the annotation for one result family.
   *
   * @param linkResult whether the result represents links
   * @param decoration the new annotation, or {@code null} to clear it
   */
  public synchronized void setResult(boolean linkResult, ResultMapDecoration decoration) {
    Result previous = linkResult ? links : nodes;
    Result result = null;
    if (decoration != null) {
      Position position = decoration.position();
      Labels edited = previous == null ? null : previous.edited();
      if (position == null && previous != null) {
        position = previous.position();
      }
      result = new Result(decoration, position, edited);
    }
    if (linkResult) {
      links = result;
    } else {
      nodes = result;
    }
    refreshResultControls();
    repaint();
  }

  /** Clears result annotations when the scenario changes. */
  public synchronized void clearResults() {
    links = null;
    nodes = null;
    refreshResultControls();
    repaint();
  }

  private void refreshResultControls() {
    if (resultControls == null) {
      return;
    }
    if (!SwingUtilities.isEventDispatchThread()) {
      SwingUtilities.invokeLater(this::refreshResultControls);
      return;
    }
    ResultControls controls = resultControls;
    if (controls != null) {
      Result link = Result.visible(links);
      Result node = Result.visible(nodes);
      controls.setAvailable(link != null || node != null);
      refreshingResultControls = true;
      try {
        controls.chooser().setPosition(positionFor(link != null || node == null).chooserPosition());
      } finally {
        refreshingResultControls = false;
      }
    }
    repaint();
  }

  private void removeLayerListeners() {
    NetworkLegend network = networkLegend;
    if (network != null) {
      for (NodusEsriLayer layer : network.layers()) {
        layer.removeComponentListener(layerVisibilityListener);
        layer.removePropertyChangeListener("displayResults", resultVisibilityListener);
      }
    }
  }

  /**
   * Returns the current or suggested position for the corresponding result dialog.
   *
   * @param linkResult whether the position applies to links
   * @return the result position
   */
  public Position positionFor(boolean linkResult) {
    return resolvePosition(linkResult ? links : nodes, linkResult || Result.visible(links) == null);
  }

  private Position resolvePosition(Result result, boolean preferLeft) {
    if (result != null && result.position() != null) {
      return result.position();
    }
    Position configured = resultsPosition;
    if (configured != null) {
      return configured;
    }
    return preferLeft ? Position.UPPER_LEFT : Position.UPPER_RIGHT;
  }

  @Override
  public void projectionChanged(ProjectionEvent event) {
    if (setProjection(event) != null) {
      repaint();
    }
  }

  @Override
  public void paint(Graphics graphics) {
    renderDataForProjection(getProjection(), graphics);
  }

  @Override
  public void renderDataForProjection(Projection projection, Graphics graphics) {
    if (!isVisible() || !isProjectionOK(projection) || !(graphics instanceof Graphics2D g)) {
      return;
    }
    Scale scaleSettings = scale;
    Rectangle scaleBounds =
        scaleSettings.visible()
            ? MapScaleBar.paint(g, projection, scaleSettings.position(), scaleSettings.unit())
            : null;
    List<Rectangle> reserved = new ArrayList<>(2);
    if (scaleBounds != null) {
      reserved.add(scaleBounds);
    }
    Compass compassSettings = compass;
    if (compassSettings.visible()) {
      Rectangle compassBounds =
          MapCompass.paint(g, projection, compassSettings.position(), scaleBounds);
      if (compassBounds != null) {
        reserved.add(compassBounds);
      }
    }
    Result link = Result.visible(links);
    Result node = Result.visible(nodes);
    Rectangle view = new Rectangle(projection.getWidth(), projection.getHeight());
    Set<String> excluded = excludedLayers;
    Predicate<NodusEsriLayer> included = layer -> !excluded.contains(layerId(layer));
    Presentation linkPresentation = presentation(link, true, included);
    Presentation nodePresentation = presentation(node, linkPresentation == null, included);
    double threshold = renderingScaleThreshold.getAsDouble();
    Projection current = getProjection();
    boolean renderStyles =
        threshold == -1 || (current == null ? projection : current).getScale() <= threshold;
    if (showTitle) {
      reserve(
          reserved, ResultMapDecoration.paintTitleCard(g, view, mapTitle, titlePosition, reserved));
    }
    NetworkLegend network = networkLegend;
    if (network != null && showLegend) {
      Position position = networkPosition();
      boolean shareEdge =
          sameEdge(position, linkPresentation) || sameEdge(position, nodePresentation);
      reserve(
          reserved,
          ResultMapDecoration.paintNetworkCard(
              g, view, "", position, network.entries(renderStyles, included, grouping),
              reserved, shareEdge));
    }
    ResultMapDecoration.paint(
        g, view, linkPresentation, nodePresentation, renderStyles, projection, included, reserved);
  }

  private static void reserve(List<Rectangle> reserved, Rectangle bounds) {
    if (bounds != null) {
      reserved.add(bounds);
    }
  }

  private static boolean sameEdge(Position position, Presentation result) {
    return result != null
        && position.chooserPosition().getRow()
            == result.options().position().chooserPosition().getRow();
  }

  private Position networkPosition() {
    Position position = legendPosition;
    return position == null ? Position.UPPER_LEFT : position;
  }

  /**
   * Native map decorations that can be recreated by another GIS application.
   *
   * @param title visible map title, or an empty string
   * @param titlePosition title anchor
   * @param networkLegend whether the network legend is displayed
   * @param networkPosition network legend anchor
   */
  public record ExportSettings(String title, Position titlePosition, boolean networkLegend,
      Position networkPosition) {}

  /**
   * Returns the current title and network legend settings for map export.
   *
   * @return the visible title and legend settings
   */
  public ExportSettings exportSettings() {
    return new ExportSettings(showTitle ? mapTitle : "", titlePosition, showLegend,
        networkPosition());
  }

  private Presentation presentation(
      Result result, boolean preferLeft, Predicate<NodusEsriLayer> included) {
    if (!showResults || result == null || !result.decoration().isVisible(included)) {
      return null;
    }
    Labels labels = result.labels();
    boolean show = result.decoration().options().showLegend();
    if (!show && labels.title().isEmpty()) {
      return null;
    }
    return new Presentation(
        result.decoration(),
        new Options(labels.title(), labels.unit(), show, resolvePosition(result, preferLeft)));
  }

  @Override
  public Component getGUI() {
    JPanel controls = new JPanel(new GridBagLayout());
    JCheckBox showMapTitle = new JCheckBox(text("Show_title", "Show title"), showTitle);
    showMapTitle.addActionListener(event -> {
      showTitle = showMapTitle.isSelected();
      repaint();
    });
    JButton titleButton = new JButton(text("Title", "Title"));
    titleButton.addActionListener(event -> editMapTitle(controls));
    addToolbar(controls, 0, showMapTitle, titleButton);
    JPositionChooser titleChooser = positionChooser(titlePosition);
    titleChooser.addPropertyChangeListener(
        JPositionChooser.POSITION_PROPERTY, event -> {
          titlePosition = Position.fromChooser(titleChooser.getPosition());
          repaint();
        });
    addSetting(controls, 1, text("Title_position", "Title position"), titleChooser);

    JCheckBox showNetwork = new JCheckBox(text("Show_legend", "Show legend"), showLegend);
    showNetwork.addActionListener(event -> {
      showLegend = showNetwork.isSelected();
      repaint();
    });
    JButton legendButton = new JButton(text("Legend", "Legend"));
    legendButton.addActionListener(event -> editLegend(controls));
    addToolbar(controls, 2, showNetwork, legendButton);
    JPositionChooser legendChooser = positionChooser(networkPosition());
    legendChooser.addPropertyChangeListener(
        JPositionChooser.POSITION_PROPERTY, event -> {
          legendPosition = Position.fromChooser(legendChooser.getPosition());
          repaint();
        });
    addSetting(controls, 3, text("Legend_position", "Legend position"), legendChooser);

    JCheckBox showResultLegend = new JCheckBox(text("Show_results", "Show results"), showResults);
    showResultLegend.addActionListener(event -> {
      showResults = showResultLegend.isSelected();
      repaint();
    });
    JButton resultButton = new JButton(text("Results", "Results"));
    resultButton.addActionListener(event -> editResultLabels(controls));
    addToolbar(controls, 4, showResultLegend, resultButton);
    boolean chooseLinkPosition = Result.visible(links) != null || Result.visible(nodes) == null;
    JPositionChooser resultChooser = positionChooser(positionFor(chooseLinkPosition));
    resultChooser.addPropertyChangeListener(
        JPositionChooser.POSITION_PROPERTY,
        event -> {
          if (!refreshingResultControls) {
            moveResults(Position.fromChooser(resultChooser.getPosition()));
          }
        });
    JLabel resultLabel =
        addSetting(controls, 5, text("Results_position", "Results position"), resultChooser);
    ResultControls availability =
        new ResultControls(showResultLegend, resultButton, resultChooser, resultLabel);
    resultControls = availability;
    availability.setAvailable(Result.visible(links) != null || Result.visible(nodes) != null);

    Scale scaleSettings = scale;
    JCheckBox showScale = new JCheckBox(text("Show_scale", "Show scale"), scaleSettings.visible());
    JPositionChooser scaleChooser = positionChooser(scaleSettings.position());
    JComboBox<Length> units = new JComboBox<>(SCALE_UNITS.toArray(Length[]::new));
    units.setSelectedItem(scaleSettings.unit());
    Runnable updateScale =
        () -> {
          scale =
              new Scale(
                  showScale.isSelected(),
                  Position.fromChooser(scaleChooser.getPosition()),
                  (Length) units.getSelectedItem());
          repaint();
        };
    showScale.addActionListener(event -> updateScale.run());
    units.addActionListener(event -> updateScale.run());
    scaleChooser.addPropertyChangeListener(
        JPositionChooser.POSITION_PROPERTY, event -> updateScale.run());
    GridBagConstraints checkbox = new GridBagConstraints();
    checkbox.gridx = 0;
    checkbox.gridy = 6;
    checkbox.gridwidth = 2;
    checkbox.anchor = GridBagConstraints.LINE_START;
    checkbox.insets = new Insets(8, CHECKBOX_INSET, 0, CHECKBOX_INSET);
    controls.add(showScale, checkbox);
    addSetting(controls, 7, text("Scale_position", "Scale position"), scaleChooser);
    addSetting(controls, 8, text("Scale_units", "Scale units"), units);

    Compass compassSettings = compass;
    JCheckBox showCompass =
        new JCheckBox(text("Show_compass", "Show compass"), compassSettings.visible());
    JPositionChooser compassChooser = positionChooser(compassSettings.position());
    Runnable updateCompass =
        () -> {
          compass =
              new Compass(
                  showCompass.isSelected(), Position.fromChooser(compassChooser.getPosition()));
          repaint();
        };
    showCompass.addActionListener(event -> updateCompass.run());
    compassChooser.addPropertyChangeListener(
        JPositionChooser.POSITION_PROPERTY, event -> updateCompass.run());
    checkbox.gridy = 9;
    controls.add(showCompass, checkbox);
    addSetting(controls, 10, text("Compass_position", "Compass position"), compassChooser);
    return controls;
  }

  private static JPositionChooser positionChooser(Position position) {
    JPositionChooser chooser =
        new JPositionChooser(JPositionChooser.SIX_POSITIONS, position.chooserPosition());
    chooser.setCompact(true);
    return chooser;
  }

  private static void addToolbar(JPanel controls, int row, JCheckBox checkbox, JButton button) {
    JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEADING, CHECKBOX_INSET, 0));
    toolbar.add(checkbox);
    toolbar.add(button);
    GridBagConstraints cell = new GridBagConstraints();
    cell.gridx = 0;
    cell.gridy = row;
    cell.gridwidth = 2;
    cell.anchor = GridBagConstraints.LINE_START;
    cell.insets = new Insets(row == 0 ? 0 : 8, 0, 0, 0);
    controls.add(toolbar, cell);
  }

  private void editMapTitle(Component owner) {
    JTextField title = new JTextField(mapTitle, 24);
    title.setToolTipText(text("Map_title_tooltip", "Leave blank to omit the map title."));
    JPanel fields = new JPanel(new GridBagLayout());
    addSetting(fields, 0, text("Map_title", "Map title"), title);
    if (confirmLegendEdit(owner, fields, text("Title", "Title"))) {
      mapTitle = title.getText().strip();
      repaint();
    }
  }

  private void editLegend(Component owner) {
    JPanel fields = new JPanel(new GridBagLayout());
    GroupingChoices groupingChoices = addGroupingChoices(fields);
    DefaultCheckListModel<LayerChoice> layers = addLayerChoices(fields);
    if (confirmLegendEdit(owner, fields, text("Legend", "Legend"))) {
      saveNetworkChoices(layers, groupingChoices);
    }
  }

  private void editResultLabels(Component owner) {
    Result link = Result.visible(links);
    Result node = Result.visible(nodes);
    if (link == null && node == null) {
      return;
    }
    JTextField caption = new JTextField(24);
    JTextField unit = new JTextField(12);
    JComboBox<String> resultChoice =
        new JComboBox<>(
            new String[] {
              text("Link_results", "Link results"), text("Node_results", "Node results")
            });
    resultChoice.setSelectedIndex(link == null ? 1 : 0);
    Runnable load = () -> {
      Result result = resultChoice.getSelectedIndex() == 0 ? link : node;
      Labels labels = result.labels();
      caption.setText(labels.title());
      unit.setText(labels.unit());
    };
    resultChoice.addActionListener(event -> load.run());
    load.run();
    JPanel fields = new JPanel(new GridBagLayout());
    if (link != null && node != null) {
      addSetting(fields, 0, text("Result", "Result"), resultChoice);
    }
    addSetting(fields, 1, text("Result_caption", "Result caption"), caption);
    addSetting(fields, 2, text("Units", "Units"), unit);
    if (confirmLegendEdit(owner, fields, text("Results", "Results"))) {
      editResult(
          resultChoice.getSelectedIndex() == 0,
          new Labels(caption.getText().strip(), unit.getText().strip()));
    }
  }

  private DefaultCheckListModel<LayerChoice> addLayerChoices(JPanel fields) {
    DefaultCheckListModel<LayerChoice> model = new DefaultCheckListModel<>();
    NetworkLegend network = networkLegend;
    if (network == null) {
      return model;
    }
    Set<String> excluded = excludedLayers;
    for (NodusEsriLayer layer : network.layers()) {
      LayerChoice choice = new LayerChoice(layerId(layer), NetworkLegend.displayName(layer));
      model.addItem(choice);
      if (!excluded.contains(choice.id())) {
        model.checkItem(model.getSize() - 1);
      }
    }
    if (model.getSize() > 0) {
      JCheckList<LayerChoice> list = new JCheckList<>(model);
      list.setVisibleRowCount(Math.min(6, model.getSize()));
      String label = text("Legend_layers", "Legend layers");
      list.getAccessibleContext().setAccessibleName(label);
      addSetting(fields, 2, label, new JScrollPane(list));
    }
    return model;
  }

  private GroupingChoices addGroupingChoices(JPanel fields) {
    Grouping saved = grouping;
    JRadioButton byMode = new JRadioButton(text("By_mode", "By mode"), saved.linksByMode());
    JRadioButton bySymbol = new JRadioButton(text("By_symbol", "By symbol"), saved.nodesBySymbol());
    NetworkLegend network = networkLegend;
    if (network != null && network.hasLinks()) {
      addGroupingChoice(fields, 0, text("Network_links", "Network links"), byMode);
    }
    if (network != null && network.hasNodes()) {
      addGroupingChoice(fields, 1, text("Network_nodes", "Network nodes"), bySymbol);
    }
    return new GroupingChoices(byMode, bySymbol);
  }

  private static void addGroupingChoice(
      JPanel fields, int row, String label, JRadioButton alternative) {
    JRadioButton byLayer =
        new JRadioButton(text("By_layer", "By layer"), !alternative.isSelected());
    ButtonGroup buttons = new ButtonGroup();
    buttons.add(byLayer);
    buttons.add(alternative);
    JPanel choices = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
    choices.add(byLayer);
    choices.add(Box.createHorizontalStrut(8));
    choices.add(alternative);
    addSetting(fields, row, label, choices);
  }

  private void saveNetworkChoices(
      DefaultCheckListModel<LayerChoice> model, GroupingChoices groupingChoices) {
    Set<String> excluded = new HashSet<>(excludedLayers);
    for (int i = 0; i < model.getSize(); i++) {
      String id = model.getElementAt(i).id();
      if (model.isChecked(i)) {
        excluded.remove(id);
      } else {
        excluded.add(id);
      }
    }
    excludedLayers = Set.copyOf(excluded);
    grouping = groupingChoices.selection();
    repaint();
  }

  private static String layerId(NodusEsriLayer layer) {
    String table = layer.getTableName();
    return table == null || table.isBlank() ? layer.getName() : table;
  }

  private static boolean confirmLegendEdit(Component owner, JPanel fields, String title) {
    return JOptionPane.showConfirmDialog(
            owner, fields, title, JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
        == JOptionPane.OK_OPTION;
  }

  private synchronized void editResult(boolean linkResult, Labels labels) {
    Result result = linkResult ? links : nodes;
    if (result == null) {
      return;
    }
    Result edited = new Result(result.decoration(), result.position(), labels);
    if (linkResult) {
      links = edited;
    } else {
      nodes = edited;
    }
    repaint();
  }

  private synchronized void moveResults(Position position) {
    resultsPosition = position;
    Result link = links;
    Result node = nodes;
    if (link != null) {
      links = link.at(position);
    }
    if (node != null) {
      nodes = node.at(position);
    }
    repaint();
  }

  private static JLabel addSetting(JPanel controls, int row, String text, JComponent control) {
    JLabel label = new JLabel(text);
    label.setLabelFor(control);
    GridBagConstraints cell = new GridBagConstraints();
    cell.gridx = 0;
    cell.gridy = row;
    cell.anchor =
        control instanceof JTextField
            ? GridBagConstraints.BASELINE_LEADING
            : GridBagConstraints.LINE_START;
    cell.insets = new Insets(4, 8, 4, 8);
    controls.add(label, cell);
    cell.gridx = 1;
    cell.insets.left = 0;
    controls.add(control, cell);
    return label;
  }

  /**
   * Transfers the scale and compass preferences of a legacy OpenMap layer.
   *
   * @param marker the layer's property prefix
   * @param visible whether the layer is listed in the startup layers
   * @param properties the merged OpenMap and project-local properties
   * @return whether the layer is handled by the Legend layer
   */
  public static boolean migrateLegacyLayer(String marker, boolean visible, Properties properties) {
    return migrateLegacyLayer(marker, visible, properties, properties);
  }

  /**
   * Transfers recognized legacy scale and compass settings from separate layer properties.
   *
   * @param marker the layer's property prefix
   * @param visible whether the layer is listed in the startup layers
   * @param layerProperties the legacy layer configuration
   * @param projectProperties the project's saved display settings
   * @return whether the layer is handled by the Legend layer
   */
  public static boolean migrateLegacyLayer(
      String marker, boolean visible, Properties layerProperties, Properties projectProperties) {
    String prefix = marker + ".";
    if (!"com.bbn.openmap.layer.ScaleAndCompassLayer".equals(
        layerProperties.getProperty(prefix + "class"))) {
      return false;
    }
    if (visible) {
      projectProperties.putIfAbsent(SCALE_VISIBLE, "true");
      projectProperties.putIfAbsent(
          SCALE_UNIT, layerProperties.getProperty(prefix + "unitOfMeasure", "km"));
      projectProperties.putIfAbsent(
          COMPASS_VISIBLE, layerProperties.getProperty(prefix + "displayWindRose", "false"));
      projectProperties.putIfAbsent(COMPASS_POSITION, Position.UPPER_LEFT.name());
    }
    return true;
  }

  /**
   * Restores the project-local visibility and placement settings.
   *
   * @param properties the project's local settings
   */
  public void restoreSettings(Properties properties) {
    setVisible(Boolean.parseBoolean(properties.getProperty(VISIBLE, "true")));
    showLegend = Boolean.parseBoolean(properties.getProperty(SHOW_LEGEND, "true"));
    grouping = new Grouping(
        Boolean.parseBoolean(properties.getProperty(LINKS_BY_MODE)),
        Boolean.parseBoolean(properties.getProperty(NODES_BY_SYMBOL)));
    excludedLayers = properties.stringPropertyNames().stream()
        .filter(key -> key.startsWith(LEGEND_LAYER))
        .filter(key -> !Boolean.parseBoolean(properties.getProperty(key)))
        .map(key -> key.substring(LEGEND_LAYER.length()))
        .collect(Collectors.toUnmodifiableSet());
    mapTitle = properties.getProperty(MAP_TITLE, "").strip();
    legendPosition = readPosition(properties, LEGEND_POSITION, null);
    showTitle = Boolean.parseBoolean(properties.getProperty(TITLE_VISIBLE, "true"));
    titlePosition = readPosition(
        properties, TITLE_POSITION, legendPosition == null ? Position.CENTER_TOP : legendPosition);
    showResults = Boolean.parseBoolean(properties.getProperty(RESULTS_VISIBLE, "true"));
    resultsPosition = properties.getProperty(RESULTS_POSITION) == null
        ? legendPosition : readPosition(properties, RESULTS_POSITION, null);
    Length unit = Length.get(properties.getProperty(SCALE_UNIT, Length.KM.getAbbr()));
    scale =
        new Scale(
            Boolean.parseBoolean(properties.getProperty(SCALE_VISIBLE, "false")),
            readPosition(properties, SCALE_POSITION, Position.BOTTOM_RIGHT),
            unit != null && SCALE_UNITS.contains(unit) ? unit : Length.KM);
    compass =
        new Compass(
            Boolean.parseBoolean(properties.getProperty(COMPASS_VISIBLE, "false")),
            readPosition(properties, COMPASS_POSITION, DEFAULT_COMPASS_POSITION));
    repaint();
  }

  /**
   * Stores the layer preferences with the project's other map settings.
   *
   * @param properties the project's local settings
   */
  public void saveSettings(Properties properties) {
    properties.setProperty(VISIBLE, Boolean.toString(isVisible()));
    properties.setProperty(SHOW_LEGEND, Boolean.toString(showLegend));
    Grouping saved = grouping;
    if (saved.linksByMode()) {
      properties.setProperty(LINKS_BY_MODE, "true");
    } else {
      properties.remove(LINKS_BY_MODE);
    }
    if (saved.nodesBySymbol()) {
      properties.setProperty(NODES_BY_SYMBOL, "true");
    } else {
      properties.remove(NODES_BY_SYMBOL);
    }
    properties.stringPropertyNames().stream().filter(key -> key.startsWith(LEGEND_LAYER))
        .forEach(properties::remove);
    excludedLayers.forEach(id -> properties.setProperty(LEGEND_LAYER + id, "false"));
    String title = mapTitle;
    if (title.isEmpty()) {
      properties.remove(MAP_TITLE);
    } else {
      properties.setProperty(MAP_TITLE, title);
    }
    if (legendPosition != null) {
      properties.setProperty(LEGEND_POSITION, legendPosition.name());
    } else {
      properties.remove(LEGEND_POSITION);
    }
    properties.setProperty(TITLE_VISIBLE, Boolean.toString(showTitle));
    properties.setProperty(TITLE_POSITION, titlePosition.name());
    properties.setProperty(RESULTS_VISIBLE, Boolean.toString(showResults));
    properties.setProperty(
        RESULTS_POSITION, resultsPosition == null ? "AUTO" : resultsPosition.name());
    Scale scaleSettings = scale;
    properties.setProperty(SCALE_VISIBLE, Boolean.toString(scaleSettings.visible()));
    properties.setProperty(SCALE_POSITION, scaleSettings.position().name());
    properties.setProperty(SCALE_UNIT, scaleSettings.unit().getAbbr());
    Compass compassSettings = compass;
    properties.setProperty(COMPASS_VISIBLE, Boolean.toString(compassSettings.visible()));
    properties.setProperty(COMPASS_POSITION, compassSettings.position().name());
  }

  private static Position readPosition(Properties properties, String key, Position fallback) {
    String saved = properties.getProperty(key);
    try {
      return saved == null ? fallback : Position.valueOf(saved);
    } catch (IllegalArgumentException ex) {
      return fallback;
    }
  }

  @Override
  public synchronized void dispose() {
    links = null;
    nodes = null;
    removeLayerListeners();
    networkLegend = null;
    resultControls = null;
    super.dispose();
  }

  private static String text(String key, String fallback) {
    return i18n.get(LegendLayer.class, key, fallback);
  }
}
