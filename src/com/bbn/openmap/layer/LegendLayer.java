/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer;

import com.bbn.openmap.Environment;
import com.bbn.openmap.Layer;
import com.bbn.openmap.event.ProjectionEvent;
import com.bbn.openmap.layer.NetworkLegend.Grouping;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.proj.Length;
import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.compute.results.ResultMapDecoration;
import edu.uclouvain.core.nodus.compute.results.ResultMapDecoration.Options;
import edu.uclouvain.core.nodus.compute.results.ResultMapDecoration.Position;
import edu.uclouvain.core.nodus.compute.results.ResultMapDecoration.Presentation;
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

/** Project layer for map titles, legends, a scale bar, and a compass. */
public final class LegendLayer extends Layer {
  private static final long serialVersionUID = 1L;
  private static final I18n i18n = Environment.getI18n();
  private static final String VISIBLE = "legend.visible";
  private static final String SHOW_LEGEND = "legend.show";
  private static final String MAP_TITLE = "legend.map.title";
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

  /** Base network legend used when neither result is visible. */
  private volatile NetworkLegend networkLegend;

  /** Current link result annotation, or {@code null} if none is set. */
  private volatile Result links;

  /** Current node result annotation, or {@code null} if none is set. */
  private volatile Result nodes;

  /** Whether to show legend entries for the network or results. */
  private volatile boolean showLegend = true;

  /** IDs of layers omitted from the legend. */
  private volatile Set<String> excludedLayers = Set.of();

  /** Grouping choices for the base network legend. */
  private volatile Grouping grouping = Grouping.BY_LAYER;

  /** Title shown when no result annotation is visible. */
  private volatile String mapTitle = "";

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
   * Supplies the base network layers and labels to use when no result is visible.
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
    networkLegend = new NetworkLegend(links, nodes, projectProperties, nodeStyleName);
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
    repaint();
  }

  /** Clears result annotations when the scenario changes. */
  public synchronized void clearResults() {
    links = null;
    nodes = null;
    repaint();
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
    Position configured = legendPosition;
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
    boolean legendsVisible = showLegend;
    Set<String> excluded = excludedLayers;
    Predicate<NodusEsriLayer> included = layer -> !excluded.contains(layerId(layer));
    Presentation linkPresentation = presentation(link, true, legendsVisible, included);
    Presentation nodePresentation =
        presentation(node, linkPresentation == null, legendsVisible, included);
    double threshold = renderingScaleThreshold.getAsDouble();
    Projection current = getProjection();
    boolean renderStyles =
        threshold == -1 || (current == null ? projection : current).getScale() <= threshold;
    if (linkPresentation == null && nodePresentation == null) {
      NetworkLegend network = networkLegend;
      Position position = resolvePosition(null, true);
      if (network != null && legendsVisible && link == null && node == null) {
        ResultMapDecoration.paintNetwork(
            g,
            view,
            mapTitle,
            position,
            network.entries(renderStyles, included, grouping),
            reserved);
      } else {
        ResultMapDecoration.paintTitle(g, view, mapTitle, position, reserved);
      }
      return;
    }
    ResultMapDecoration.paint(
        g, view, linkPresentation, nodePresentation, renderStyles, projection, included, reserved);
  }

  private Presentation presentation(
      Result result, boolean preferLeft, boolean legendsVisible,
      Predicate<NodusEsriLayer> included) {
    if (result == null) {
      return null;
    }
    Labels labels = result.labels();
    boolean show =
        legendsVisible && result.decoration().options().showLegend()
            && result.decoration().isVisible(included);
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
    int checkboxInset = 5;
    JCheckBox showResultLegend = new JCheckBox(text("Show_legend", "Show legend"), showLegend);
    showResultLegend.addActionListener(
        event -> {
          showLegend = showResultLegend.isSelected();
          repaint();
        });
    JButton legendButton = new JButton(text("Legend", "Legend"));
    legendButton.addActionListener(event -> editLegend(controls));
    JPanel legendControls = new JPanel(new FlowLayout(FlowLayout.LEADING, checkboxInset, 0));
    legendControls.add(showResultLegend);
    legendControls.add(legendButton);
    GridBagConstraints toolbar = new GridBagConstraints();
    toolbar.gridx = 0;
    toolbar.gridy = 0;
    toolbar.gridwidth = 2;
    toolbar.anchor = GridBagConstraints.LINE_START;
    controls.add(legendControls, toolbar);

    boolean chooseLinkPosition = Result.visible(links) != null || Result.visible(nodes) == null;
    JPositionChooser legendChooser = positionChooser(positionFor(chooseLinkPosition));
    legendChooser.addPropertyChangeListener(
        JPositionChooser.POSITION_PROPERTY,
        event -> moveLegends(Position.fromChooser(legendChooser.getPosition())));
    addSetting(controls, 1, text("Legend_position", "Legend position"), legendChooser);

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
    checkbox.gridy = 2;
    checkbox.gridwidth = 2;
    checkbox.anchor = GridBagConstraints.LINE_START;
    checkbox.insets = new Insets(8, checkboxInset, 0, checkboxInset);
    controls.add(showScale, checkbox);
    addSetting(controls, 3, text("Scale_position", "Scale position"), scaleChooser);
    addSetting(controls, 4, text("Scale_units", "Scale units"), units);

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
    checkbox.gridy = 5;
    controls.add(showCompass, checkbox);
    addSetting(controls, 6, text("Compass_position", "Compass position"), compassChooser);
    return controls;
  }

  private static JPositionChooser positionChooser(Position position) {
    JPositionChooser chooser =
        new JPositionChooser(JPositionChooser.SIX_POSITIONS, position.chooserPosition());
    chooser.setCompact(true);
    return chooser;
  }

  private void editLegend(Component owner) {
    Result link = links;
    Result node = nodes;
    String dialogTitle = text("Legend", "Legend");
    JTextField title = new JTextField(24);
    title.setToolTipText(text("Map_title_tooltip", "Leave blank to omit the map title."));
    JPanel fields = new JPanel(new GridBagLayout());
    DefaultCheckListModel<LayerChoice> layers = addLayerChoices(fields);
    GroupingChoices groupingChoices = addGroupingChoices(fields);
    if (Result.visible(link) == null && Result.visible(node) == null) {
      title.setText(mapTitle);
      addSetting(fields, 0, text("Map_title", "Map title"), title);
      if (confirmLegendEdit(owner, fields, dialogTitle)) {
        saveNetworkChoices(layers, groupingChoices);
        mapTitle = title.getText().strip();
        repaint();
      }
      return;
    }

    JComboBox<String> resultChoice =
        new JComboBox<>(
            new String[] {
              text("Link_results", "Link results"), text("Node_results", "Node results")
            });
    resultChoice.setSelectedIndex(link == null ? 1 : 0);
    JTextField unit = new JTextField(12);
    Runnable load =
        () -> {
          Result result = resultChoice.getSelectedIndex() == 0 ? link : node;
          Labels labels = result.labels();
          title.setText(labels.title());
          unit.setText(labels.unit());
        };
    resultChoice.addActionListener(event -> load.run());
    load.run();

    if (link != null && node != null) {
      addSetting(fields, 0, text("Result", "Result"), resultChoice);
    }
    addSetting(fields, 1, text("Map_title", "Map title"), title);
    addSetting(fields, 2, text("Units", "Units"), unit);
    if (confirmLegendEdit(owner, fields, dialogTitle)) {
      saveNetworkChoices(layers, groupingChoices);
      editResult(
          resultChoice.getSelectedIndex() == 0,
          new Labels(title.getText().strip(), unit.getText().strip()));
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
      LayerChoice choice = new LayerChoice(layerId(layer), layer.getName());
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
      addSetting(fields, 5, label, new JScrollPane(list));
    }
    return model;
  }

  private GroupingChoices addGroupingChoices(JPanel fields) {
    Grouping saved = grouping;
    JRadioButton byMode = new JRadioButton(text("By_mode", "By mode"), saved.linksByMode());
    JRadioButton bySymbol = new JRadioButton(text("By_symbol", "By symbol"), saved.nodesBySymbol());
    NetworkLegend network = networkLegend;
    if (network != null && network.hasLinks()) {
      addGroupingChoice(fields, 3, text("Network_links", "Network links"), byMode);
    }
    if (network != null && network.hasNodes()) {
      addGroupingChoice(fields, 4, text("Network_nodes", "Network nodes"), bySymbol);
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

  private synchronized void moveLegends(Position position) {
    legendPosition = position;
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

  private static void addSetting(JPanel controls, int row, String text, JComponent control) {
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
    String prefix = marker + ".";
    if (!"com.bbn.openmap.layer.ScaleAndCompassLayer".equals(
        properties.getProperty(prefix + "class"))) {
      return false;
    }
    if (visible) {
      properties.putIfAbsent(SCALE_VISIBLE, "true");
      properties.putIfAbsent(SCALE_UNIT, properties.getProperty(prefix + "unitOfMeasure", "km"));
      properties.putIfAbsent(
          COMPASS_VISIBLE, properties.getProperty(prefix + "displayWindRose", "true"));
      properties.putIfAbsent(COMPASS_POSITION, Position.UPPER_LEFT.name());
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
    networkLegend = null;
    super.dispose();
  }

  private static String text(String key, String fallback) {
    return i18n.get(LegendLayer.class, key, fallback);
  }
}
