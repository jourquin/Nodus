/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer.legend;

import com.bbn.openmap.Environment;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer.LegendSymbol;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import edu.uclouvain.swing.JPositionChooser;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.math.BigDecimal;
import java.math.MathContext;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Paints the titles and quantitative legends for the node and link results on a map. */
public final class ResultMapDecoration {
  private static final I18n i18n = Environment.getI18n();
  private static final int MARGIN = 12;
  private static final int PADDING = 10;
  private static final Color PAPER = new Color(255, 255, 255, 244);
  private static final Color INK = new Color(35, 44, 54);
  private static final Color BORDER = new Color(147, 156, 166);
  private static final int SWATCH_STEP = 42;

  /** Map positions for a title and legend. */
  public enum Position {
    /** Left end of the upper edge. */
    UPPER_LEFT(JPositionChooser.Position.TOP_LEFT),
    /** Center of the upper edge. */
    CENTER_TOP(JPositionChooser.Position.TOP_CENTER),
    /** Right end of the upper edge. */
    UPPER_RIGHT(JPositionChooser.Position.TOP_RIGHT),
    /** Left end of the lower edge. */
    BOTTOM_LEFT(JPositionChooser.Position.BOTTOM_LEFT),
    /** Center of the lower edge. */
    CENTER_BOTTOM(JPositionChooser.Position.BOTTOM_CENTER),
    /** Right end of the lower edge. */
    BOTTOM_RIGHT(JPositionChooser.Position.BOTTOM_RIGHT);

    private final JPositionChooser.Position chooserPosition;
    private final int column;
    private final boolean bottom;

    Position(JPositionChooser.Position chooserPosition) {
      this.chooserPosition = chooserPosition;
      column = chooserPosition.getColumn();
      bottom = chooserPosition.getRow() == 2;
    }

    /**
     * Returns the corresponding selection in a six-position chooser.
     *
     * @return the chooser position
     */
    public JPositionChooser.Position chooserPosition() {
      return chooserPosition;
    }

    /**
     * Converts a six-position chooser selection to a map position.
     *
     * @param position the selected position
     * @return the corresponding map position
     */
    public static Position fromChooser(JPositionChooser.Position position) {
      return switch (position) {
        case TOP_LEFT -> UPPER_LEFT;
        case TOP_CENTER -> CENTER_TOP;
        case TOP_RIGHT -> UPPER_RIGHT;
        case BOTTOM_LEFT -> BOTTOM_LEFT;
        case BOTTOM_CENTER -> CENTER_BOTTOM;
        case BOTTOM_RIGHT -> BOTTOM_RIGHT;
        default -> throw new IllegalArgumentException("Invalid legend position: " + position);
      };
    }

    private int edge(Rectangle view) {
      return bottom ? view.y + view.height - MARGIN : view.y + MARGIN;
    }
  }

  /**
   * User-supplied map annotation settings.
   *
   * @param title title to draw, or an empty string to omit it
   * @param unit unit label, or an empty string to use the result's default
   * @param showLegend whether to draw the legend
   * @param position anchor for the annotation, or {@code null} for automatic placement
   */
  public record Options(String title, String unit, boolean showLegend, Position position) {
    /**
     * Removes leading and trailing whitespace from the labels.
     *
     * @param title title to draw, or an empty string to omit it
     * @param unit unit label, or an empty string to use the result's default
     * @param showLegend whether to draw the legend
     * @param position anchor for the annotation, or {@code null} for automatic placement
     */
    public Options {
      title = title.strip();
      unit = unit.strip();
    }

    /**
     * Creates annotation settings with automatic placement.
     *
     * @param title title to draw, or an empty string to omit it
     * @param unit unit label, or an empty string to use the result's default
     * @param showLegend whether to draw the legend
     */
    public Options(String title, String unit, boolean showLegend) {
      this(title, unit, showLegend, null);
    }
  }

  /**
   * A result and the legend layer settings to use for this render.
   *
   * @param decoration result symbols and values, or {@code null} for a standalone title
   * @param options title, unit, visibility, and resolved position
   */
  public record Presentation(ResultMapDecoration decoration, Options options) {}

  /**
   * Rendered symbols and their shared label in a base network legend.
   *
   * @param label layer, mode, or style description
   * @param symbols distinct symbols as rendered on the map
   */
  public record NetworkEntry(String label, List<LegendSymbol> symbols) {
    /**
     * Captures the symbols used to draw this entry.
     *
     * @param label layer, mode, or style description
     * @param symbols distinct symbols as rendered on the map
     */
    public NetworkEntry {
      symbols = List.copyOf(symbols);
      if (symbols.isEmpty()) {
        throw new IllegalArgumentException("A network legend entry needs a symbol");
      }
    }

    /**
     * Creates an entry with one symbol.
     *
     * @param label layer, mode, or style description
     * @param symbol symbol as rendered on the map
     */
    public NetworkEntry(String label, LegendSymbol symbol) {
      this(label, List.of(symbol));
    }

    /**
     * Returns the first swatch of this entry.
     *
     * @return the first symbol
     */
    public LegendSymbol symbol() {
      return symbols.get(0);
    }
  }

  record Sample(String label, float size) {}

  record SampleRow(List<Sample> samples, List<Paint> paints, boolean negative) {}

  private record ResultView(
      Projection projection, Predicate<NodusEsriLayer> included, boolean renderStyles) {}

  private static final class Range {
    private double minimum = Double.POSITIVE_INFINITY;
    private double maximum;
    private final Set<Paint> paints = new LinkedHashSet<>();

    void add(double value, Paint paint) {
      minimum = Math.min(minimum, value);
      maximum = Math.max(maximum, value);
      paints.add(paint == null ? INK : paint);
    }
  }

  private final Options options;
  private final boolean links;
  private final List<NodusEsriLayer> layers;
  private final String symbol;
  private final String scope;
  private final double magnitude;
  private final int maximum;

  /**
   * Creates the legend annotation for a displayed link or node result.
   *
   * @param options title, unit, visibility, and position options
   * @param defaultUnit fallback unit for the displayed result
   * @param links whether this is a link result
   * @param layers layers displaying the result
   * @param magnitude reference magnitude for the result display
   * @param maximum configured maximum symbol size
   * @param relativeToView whether symbol sizes are based on the display viewport
   */
  public ResultMapDecoration(
      Options options,
      String defaultUnit,
      boolean links,
      NodusEsriLayer[] layers,
      double magnitude,
      int maximum,
      boolean relativeToView) {
    this.options =
        options.unit().isEmpty() && !defaultUnit.isEmpty()
            ? new Options(options.title(), defaultUnit, options.showLegend(), options.position())
            : options;
    this.links = links;
    this.layers = List.of(layers);
    symbol =
        links
            ? text("Link_width", "Link width by magnitude")
            : text("Node_size", "Node size by magnitude");
    scope = relativeToView
        ? text("View_scale", "Symbol sizes use the view when results were displayed")
        : "";
    this.magnitude = magnitude;
    this.maximum = maximum;
  }

  /**
   * Returns the signed stroke width or point radius used for a result.
   *
   * @param value result value
   * @param magnitude reference magnitude for the result display
   * @param maximum configured maximum symbol size
   * @param links whether to size link strokes or node radii
   * @return the signed display size in pixels
   */
  public static float symbolSize(double value, double magnitude, int maximum, boolean links) {
    if (value == 0) {
      return 0;
    }
    double ratio = magnitude > 0 ? Math.min(1, Math.abs(value) / magnitude) : 1;
    double size =
        links
            ? 1 + Math.round(maximum * ratio)
            : Math.max(Math.max(1, maximum / 10.0), Math.round(maximum * ratio));
    return (float) Math.copySign(size, value);
  }

  private SampleRow sampleRow(Range range, String sign) {
    NumberFormat format = NumberFormat.getNumberInstance();
    format.setMaximumFractionDigits(5);
    List<Double> values =
        List.of(range.minimum, range.minimum + (range.maximum - range.minimum) / 2, range.maximum)
            .stream().distinct().toList();
    List<String> labels = new ArrayList<>(values.size());
    for (double value : values) {
      BigDecimal rounded = BigDecimal.valueOf(value).round(new MathContext(6));
      labels.add(
          value < 0.001 || value >= 1e7
              ? rounded.stripTrailingZeros().toString()
              : format.format(rounded));
    }
    boolean distinct = new LinkedHashSet<>(labels).size() == values.size();
    List<Sample> samples = new ArrayList<>(values.size());
    for (int i = 0; i < values.size(); i++) {
      double value = values.get(i);
      String label =
          distinct ? labels.get(i) : BigDecimal.valueOf(value).stripTrailingZeros().toString();
      float size = symbolSize(value, magnitude, maximum, links);
      samples.add(new Sample(sign + label, links ? size : 2f * (int) size));
    }
    return new SampleRow(samples, List.copyOf(range.paints), sign.equals("−"));
  }

  /**
   * Returns the result's requested position.
   *
   * @return the position, or {@code null} for the layer's default
   */
  public Position position() {
    return options.position();
  }

  /**
   * Returns the result's default legend options, including the resolved display unit.
   *
   * @return the default options
   */
  public Options options() {
    return options;
  }

  /**
   * Checks whether this result has a visible map layer.
   *
   * @return whether the result's annotation can be displayed
   */
  public boolean isVisible() {
    return isVisible(layer -> true);
  }

  /**
   * Checks whether a visible result layer is included in the legend.
   *
   * @param included layer selection for the legend
   * @return whether an included layer displays these results
   */
  public boolean isVisible(Predicate<NodusEsriLayer> included) {
    return layers.stream().anyMatch(
        layer -> layer.isVisible() && layer.isDisplayResults() && included.test(layer));
  }

  /**
   * Draws a standalone map title using the same placement and appearance as a result title.
   *
   * @param graphics drawing surface
   * @param view available area of the map
   * @param reserved area occupied by the scale, if displayed
   * @param title title to display
   * @param position anchor for the title
   */
  public static void paintTitle(
      Graphics2D graphics, Rectangle view, Rectangle reserved, String title, Position position) {
    paintTitle(graphics, view, title, position, reservation(reserved));
  }

  /**
   * Draws a standalone map title around any other decorations.
   *
   * @param graphics drawing surface
   * @param view available area of the map
   * @param title title to display
   * @param position anchor for the title
   * @param reserved areas already occupied by decorations
   */
  public static void paintTitle(
      Graphics2D graphics,
      Rectangle view,
      String title,
      Position position,
      List<Rectangle> reserved) {
    paintTitleCard(graphics, view, title, position, reserved);
  }

  static Rectangle paintTitleCard(
      Graphics2D graphics, Rectangle view, String title, Position position,
      List<Rectangle> reserved) {
    if (title.isBlank()) {
      return null;
    }
    Options options = new Options(title, "", false, position);
    return paintCard(
        graphics, new Presentation(null, options), view, view.width - 2 * MARGIN,
        position.edge(view), view.height - 2 * MARGIN, reserved,
        new ResultView(null, layer -> true, false), false);
  }

  /**
   * Paints a map title and the symbols of the visible base network.
   *
   * @param graphics drawing surface
   * @param view available area of the map
   * @param reserved area occupied by the scale
   * @param title optional map title
   * @param position anchor of the legend
   * @param entries visible symbols and their labels
   */
  public static void paintNetwork(
      Graphics2D graphics,
      Rectangle view,
      Rectangle reserved,
      String title,
      Position position,
      List<NetworkEntry> entries) {
    paintNetwork(graphics, view, title, position, entries, reservation(reserved));
  }

  /**
   * Paints a map title and the symbols of the visible base network around other decorations.
   *
   * @param graphics drawing surface
   * @param view available area of the map
   * @param title optional map title
   * @param position anchor of the legend
   * @param entries visible symbols and their labels
   * @param reserved areas already occupied by decorations
   */
  public static void paintNetwork(
      Graphics2D graphics,
      Rectangle view,
      String title,
      Position position,
      List<NetworkEntry> entries,
      List<Rectangle> reserved) {
    paintNetworkCard(graphics, view, title, position, entries, reserved, false);
  }

  static Rectangle paintNetworkCard(
      Graphics2D graphics,
      Rectangle view,
      String title,
      Position position,
      List<NetworkEntry> entries,
      List<Rectangle> reserved,
      boolean shareEdge) {
    int availableWidth = view.width - 2 * MARGIN;
    if (entries.isEmpty() || availableWidth <= 2 * PADDING + SWATCH_STEP) {
      return paintTitleCard(graphics, view, title, position, reserved);
    }

    Graphics2D g = cardGraphics(graphics);
    try {
      Font normal = g.getFont().deriveFont(Font.PLAIN, 12f);
      Font bold = normal.deriveFont(Font.BOLD, 14f);
      FontMetrics labels = g.getFontMetrics(normal);
      FontMetrics heading = g.getFontMetrics(bold);
      int labelWidth =
          entries.stream().mapToInt(entry -> labels.stringWidth(entry.label())).max().orElse(0);
      int swatches = entries.stream().mapToInt(entry -> entry.symbols().size()).max().orElse(1);
      int contentWidth = availableWidth - 2 * PADDING;
      int labelRoom = Math.min(labelWidth, contentWidth / 2);
      int columns = Math.min(swatches, Math.max(1, (contentWidth - labelRoom) / SWATCH_STEP));
      int labelOffset = columns * SWATCH_STEP;
      int width =
          Math.min(
              availableWidth,
              2 * PADDING + Math.max(heading.stringWidth(title), labelOffset + labelWidth));
      int x = view.x + MARGIN + (availableWidth - width) * position.column / 2;
      int edge = position.edge(view);
      int inset = clearance(reserved, x, width, edge, position.bottom);
      int oppositeInset =
          clearance(reserved, x, width, oppositeEdge(view, position), !position.bottom);
      int titleHeight = title.isEmpty() ? 0 : heading.getHeight() + 3;
      int rowHeight = Math.max(19, labels.getHeight() + 3);
      int availableHeight = view.height - 2 * MARGIN - inset - oppositeInset;
      if (shareEdge) {
        availableHeight = (availableHeight - MARGIN) / 2;
      }
      int rows = (availableHeight - 2 * PADDING - titleHeight) / rowHeight;
      if (rows < 1) {
        return paintTitleCard(graphics, view, title, position, reserved);
      }

      int shown = 0;
      int used = 0;
      while (shown < entries.size()) {
        int lines = swatchRows(entries.get(shown), columns);
        int remaining = shown + 1 < entries.size() ? 1 : 0;
        if (used + lines + remaining > rows) {
          break;
        }
        used += lines;
        shown++;
      }
      boolean moreEntries = shown < entries.size();
      int height = 2 * PADDING + titleHeight + (used + (moreEntries ? 1 : 0)) * rowHeight;
      int y = position.bottom ? edge - inset - height : edge + inset;
      paintFrame(g, x, y, width, height);
      int left = x + PADDING;
      int innerWidth = width - 2 * PADDING;
      int top = y + PADDING;
      if (!title.isEmpty()) {
        g.setFont(bold);
        drawText(g, title, left, top + heading.getAscent(), innerWidth);
        top += titleHeight;
      }
      g.setFont(normal);
      for (int i = 0; i < shown; i++) {
        NetworkEntry entry = entries.get(i);
        int baseline = top + (rowHeight - labels.getHeight()) / 2 + labels.getAscent();
        for (int sample = 0; sample < entry.symbols().size(); sample++) {
          int sampleX = left + sample % columns * SWATCH_STEP;
          int sampleY = top + sample / columns * rowHeight;
          paintNetworkSymbol(
              g, entry.symbols().get(sample), sampleX, sampleY, SWATCH_STEP - 8, rowHeight);
        }
        drawText(g, entry.label(), left + labelOffset, baseline, innerWidth - labelOffset);
        top += swatchRows(entry, columns) * rowHeight;
      }
      if (moreEntries) {
        drawText(g, "… +" + (entries.size() - shown), left, top + labels.getAscent(), innerWidth);
      }
      return new Rectangle(x, position.bottom ? y : edge, width, height + inset);
    } finally {
      g.dispose();
    }
  }

  private static int swatchRows(NetworkEntry entry, int columns) {
    return 1 + (entry.symbols().size() - 1) / columns;
  }

  private static void paintNetworkSymbol(
      Graphics2D graphics, LegendSymbol symbol, int x, int y, int width, int height) {
    Graphics2D g = (Graphics2D) graphics.create(x, y, width, height);
    try {
      float cy = height / 2f;
      float cx = width / 2f;
      float radius = Math.min(symbol.radius(), (height - 3) / 2f);
      Shape shape;
      if (symbol.point()) {
        shape =
            symbol.oval()
                ? new Ellipse2D.Float(cx - radius, cy - radius, 2 * radius, 2 * radius)
                : new Rectangle2D.Float(cx - radius, cy - radius, 2 * radius, 2 * radius);
      } else {
        shape = new Line2D.Float(2, cy, width - 2, cy);
      }

      if (symbol.matting() != null && symbol.stroke() instanceof BasicStroke stroke) {
        g.setPaint(symbol.matting());
        g.setStroke(
            new BasicStroke(stroke.getLineWidth() + 2, stroke.getEndCap(), stroke.getLineJoin()));
        g.draw(shape);
      }
      if (symbol.fill() != null) {
        g.setPaint(symbol.fill());
        g.fill(shape);
      }
      if (symbol.line() != null && symbol.stroke() != null) {
        g.setPaint(symbol.line());
        g.setStroke(symbol.stroke());
        g.draw(shape);
      }
    } finally {
      g.dispose();
    }
  }

  private static Graphics2D cardGraphics(Graphics2D graphics) {
    Graphics2D g = (Graphics2D) graphics.create();
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    g.setRenderingHint(
        RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    return g;
  }

  private static void paintFrame(Graphics2D g, int x, int y, int width, int height) {
    g.setColor(PAPER);
    g.fillRoundRect(x, y, width, height, 12, 12);
    g.setColor(BORDER);
    g.drawRoundRect(x, y, width, height, 12, 12);
    g.setColor(INK);
  }

  /**
   * Draws the visible result annotations in the area allocated by the legend layer.
   *
   * @param graphics drawing surface
   * @param view available area of the map
   * @param reserved area occupied by the scale, if displayed
   * @param link link result to draw, if any
   * @param node node result to draw, if any
   * @param renderStyles whether the map's zoom allows full result symbology
   */
  public static void paint(
      Graphics2D graphics,
      Rectangle view,
      Rectangle reserved,
      Presentation link,
      Presentation node,
      boolean renderStyles) {
    paint(graphics, view, reserved, link, node, renderStyles, null, layer -> true);
  }

  /**
   * Draws result annotations using the result values of the included layers in this viewport.
   *
   * @param graphics drawing surface
   * @param view available area of the map
   * @param reserved area occupied by the scale
   * @param link link result to draw, if any
   * @param node node result to draw, if any
   * @param renderStyles whether the map shows full result symbology
   * @param projection map viewport, or {@code null} for the full network
   * @param included layer selection for the legend
   */
  public static void paint(
      Graphics2D graphics,
      Rectangle view,
      Rectangle reserved,
      Presentation link,
      Presentation node,
      boolean renderStyles,
      Projection projection,
      Predicate<NodusEsriLayer> included) {
    paint(graphics, view, link, node, renderStyles, projection, included, reservation(reserved));
  }

  /**
   * Draws result annotations around other decorations using the selected layers' visible values.
   *
   * @param graphics drawing surface
   * @param view available area of the map
   * @param link link result to draw, if any
   * @param node node result to draw, if any
   * @param renderStyles whether the map shows full result symbology
   * @param projection map viewport, or {@code null} for the full network
   * @param included layer selection for the legend
   * @param reserved areas already occupied by decorations
   */
  public static void paint(
      Graphics2D graphics,
      Rectangle view,
      Presentation link,
      Presentation node,
      boolean renderStyles,
      Projection projection,
      Predicate<NodusEsriLayer> included,
      List<Rectangle> reserved) {
    if (link == null && node == null || view.width <= 2 * MARGIN || view.height <= 2 * MARGIN) {
      return;
    }
    ResultView resultView = new ResultView(projection, included, renderStyles);
    int availableWidth = view.width - 2 * MARGIN;
    int availableHeight = view.height - 2 * MARGIN;
    Position linkPosition = link == null ? null : link.options().position();
    Position nodePosition = node == null ? null : node.options().position();
    if (link != null && node != null) {
      if (linkPosition == nodePosition) {
        int edge = linkPosition.edge(view);
        Rectangle linkBounds =
            paintCard(
                graphics,
                link,
                view,
                availableWidth,
                edge,
                availableHeight,
                reserved,
                resultView, true);
        int used = linkBounds == null ? 0 : linkBounds.height + MARGIN;
        int nextEdge = edge + (nodePosition.bottom ? -used : used);
        paintCard(
            graphics,
            node,
            view,
            availableWidth,
            nextEdge,
            availableHeight - used,
            reserved,
            resultView, false);
        return;
      }
      if (linkPosition.bottom == nodePosition.bottom) {
        boolean usesCenter = linkPosition.column == 1 || nodePosition.column == 1;
        availableWidth =
            (availableWidth - (usesCenter ? 2 * MARGIN : MARGIN)) / (usesCenter ? 3 : 2);
      } else {
        availableHeight = (availableHeight - MARGIN) / 2;
      }
    }
    if (link != null) {
      paintCard(
          graphics,
          link,
          view,
          availableWidth,
          linkPosition.edge(view),
          availableHeight,
          reserved,
          resultView, false);
    }
    if (node != null) {
      paintCard(
          graphics,
          node,
          view,
          availableWidth,
          nodePosition.edge(view),
          availableHeight,
          reserved,
          resultView, false);
    }
  }

  private static Rectangle paintCard(
      Graphics2D graphics,
      Presentation presentation,
      Rectangle view,
      int availableWidth,
      int edge,
      int availableHeight,
      List<Rectangle> reserved,
      ResultView resultView,
      boolean shareHeight) {
    if (availableWidth <= 2 * PADDING || availableHeight <= 2 * PADDING) {
      return null;
    }
    Options options = presentation.options();
    Position position = options.position();
    ResultMapDecoration decoration = presentation.decoration();
    boolean showLegend = decoration != null && options.showLegend();
    Graphics2D g = cardGraphics(graphics);
    try {
      Font normal = g.getFont().deriveFont(Font.PLAIN, 12f);
      Font bold = normal.deriveFont(Font.BOLD, 14f);
      FontMetrics metrics = g.getFontMetrics(normal);
      FontMetrics titleMetrics = g.getFontMetrics(bold);
      List<String> notes = new ArrayList<>(2);
      List<SampleRow> rows = List.of();
      String heading = "";
      if (showLegend) {
        heading =
            options.unit().isEmpty()
                ? decoration.symbol
                : decoration.symbol + " (" + options.unit() + ")";
        List<NodusEsriLayer> styledLayers = decoration.layers.stream()
            .filter(resultView.included())
            .filter(ResultMapDecoration::showsResultStyles)
            .toList();
        if (!resultView.renderStyles() || styledLayers.isEmpty()) {
          notes.add(text("Styles_disabled", "Result symbols are currently hidden"));
        } else {
          rows = decoration.sampleRows(styledLayers, resultView.projection());
          if (rows.isEmpty()) {
            notes.add(text("Empty_scale", "No nonzero results visible in the selected layers"));
          }
        }
        if (!decoration.scope.isEmpty()) {
          notes.add(decoration.scope);
        }
        if (!decoration.links && rows.stream().anyMatch(SampleRow::negative)) {
          notes.add(text("Negative_values", "Negative values use alternate layer colors"));
        }
      }
      int cellWidth = 0;
      int columns = 0;
      float largest = 0;
      if (!rows.isEmpty()) {
        for (SampleRow row : rows) {
          columns = Math.max(columns, row.samples().size());
          for (Sample sample : row.samples()) {
            cellWidth = Math.max(cellWidth, metrics.stringWidth(sample.label()) + 14);
            largest = Math.max(largest, sample.size());
          }
        }
        cellWidth = Math.max(cellWidth, decoration.links ? 56 : Math.min(208, (int) largest + 8));
      }
      int contentWidth =
          Math.max(cellWidth * columns, titleMetrics.stringWidth(options.title()));
      if (showLegend) {
        contentWidth = Math.max(contentWidth, metrics.stringWidth(heading));
        for (String note : notes) {
          contentWidth = Math.max(contentWidth, metrics.stringWidth(note));
        }
      }
      int cardWidth = Math.min(availableWidth, contentWidth + 2 * PADDING);
      int x = view.x + MARGIN + (view.width - 2 * MARGIN - cardWidth) * position.column / 2;
      int inset = clearance(reserved, x, cardWidth, edge, position.bottom);
      int opposite = oppositeEdge(view, position);
      int oppositeInset = clearance(reserved, x, cardWidth, opposite, !position.bottom);
      availableHeight =
          Math.min(availableHeight, Math.abs(edge - opposite) - oppositeInset) - inset;
      if (shareHeight) {
        availableHeight = (availableHeight - MARGIN) / 2;
      }
      if (availableHeight <= 2 * PADDING) {
        return null;
      }
      edge += position.bottom ? -inset : inset;
      int innerWidth = cardWidth - 2 * PADDING;
      int textHeight =
          (options.title().isEmpty() ? 0 : titleMetrics.getHeight() + 3)
              + (showLegend ? metrics.getHeight() * (1 + notes.size()) : 0);
      int cell = columns == 0 ? 0 : innerWidth / columns;
      int symbolRoom =
          (availableHeight - 2 * PADDING - textHeight) / Math.max(1, rows.size())
              - metrics.getHeight() - 8;
      int naturalHeight = Math.max(20, (int) largest + 4);
      int symbolHeight = Math.min(naturalHeight, Math.min(cell - 4, symbolRoom));
      int rowHeight = symbolHeight > 0 ? symbolHeight + metrics.getHeight() + 8 : 0;
      int cardHeight =
          Math.min(availableHeight, 2 * PADDING + textHeight + rowHeight * rows.size());
      int top = position.bottom ? edge - cardHeight : edge;
      paintFrame(g, x, top, cardWidth, cardHeight);
      g.clipRect(x + PADDING, top, innerWidth, cardHeight);
      int y = top + PADDING;
      if (!options.title().isEmpty()) {
        g.setFont(bold);
        drawText(g, options.title(), x + PADDING, y + titleMetrics.getAscent(), innerWidth);
        y += titleMetrics.getHeight() + 3;
      }
      if (showLegend) {
        g.setFont(normal);
        drawText(g, heading, x + PADDING, y + metrics.getAscent(), innerWidth);
        y += metrics.getHeight();
        if (symbolHeight > 0) {
          for (SampleRow row : rows) {
            decoration.paintSamples(g, x + PADDING, y + 4, cell, symbolHeight, largest, row);
            y += rowHeight;
          }
        }
        for (String note : notes) {
          drawText(g, note, x + PADDING, y + metrics.getAscent(), innerWidth);
          y += metrics.getHeight();
        }
      }
      return new Rectangle(x, position.bottom ? top : top - inset, cardWidth, cardHeight + inset);
    } finally {
      g.dispose();
    }
  }

  private static int oppositeEdge(Rectangle view, Position position) {
    return position.bottom ? view.y + MARGIN : view.y + view.height - MARGIN;
  }

  private static int clearance(
      List<Rectangle> reserved, int x, int width, int edge, boolean bottom) {
    int inset = 0;
    for (Rectangle bounds : reserved) {
      if (x < bounds.x + bounds.width && x + width > bounds.x
          && edge >= bounds.y && edge <= bounds.y + bounds.height) {
        int depth = bottom ? edge - bounds.y : bounds.y + bounds.height - edge;
        inset = Math.max(inset, depth + MARGIN);
      }
    }
    return inset;
  }

  private static List<Rectangle> reservation(Rectangle reserved) {
    return reserved == null ? List.of() : List.of(reserved);
  }

  private static boolean showsResultStyles(NodusEsriLayer layer) {
    return layer.isVisible() && layer.isDisplayResults() && layer.getStyleRendering();
  }

  List<SampleRow> sampleRows(List<NodusEsriLayer> selected, Projection projection) {
    Range positive = new Range();
    Range negative = new Range();
    for (NodusEsriLayer layer : selected) {
      for (OMGraphic graphic : layer.getGraphicsInView(projection)) {
        if (!graphic.isVisible()
            || !(graphic.getAttribute(0) instanceof RealNetworkObject result)) {
          continue;
        }
        double value = result.getResult();
        if (value != 0 && Double.isFinite(value)) {
          Range range = value > 0 ? positive : negative;
          range.add(Math.abs(value), links ? graphic.getLinePaint() : INK);
        }
      }
    }
    List<SampleRow> rows = new ArrayList<>(2);
    if (positive.maximum > 0) {
      rows.add(sampleRow(positive, negative.maximum > 0 ? "+" : ""));
    }
    if (negative.maximum > 0) {
      rows.add(sampleRow(negative, "−"));
    }
    return rows;
  }

  private void paintSamples(
      Graphics2D g, int x, int y, int cell, int height, float largest, SampleRow row) {
    float scale = Math.min(1, height / largest);
    FontMetrics metrics = g.getFontMetrics();
    for (Sample sample : row.samples()) {
      float size = sample.size() * scale;
      float centerX = x + cell / 2f;
      float centerY = y + height / 2f;
      if (links) {
        paintLineSample(g, x + 3, centerY, Math.max(1, cell - 6), size, row.paints());
      } else {
        g.fill(new Ellipse2D.Float(centerX - size / 2, centerY - size / 2, size, size));
      }
      g.setColor(INK);
      String label = sample.label();
      int labelWidth = metrics.stringWidth(label);
      drawText(
          g,
          label,
          x + Math.max(0, (cell - labelWidth) / 2),
          y + height + metrics.getAscent() + 2,
          cell);
      x += cell;
    }
  }

  private static void paintLineSample(
      Graphics2D g, float x, float y, int length, float size, List<Paint> paints) {
    float segment = (float) length / paints.size();
    g.setStroke(new BasicStroke(size, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
    for (Paint paint : paints) {
      g.setPaint(paint);
      g.draw(new Line2D.Float(x, y, x + segment, y));
      x += segment;
    }
  }

  private static void drawText(Graphics2D g, String text, int x, int y, int width) {
    FontMetrics metrics = g.getFontMetrics();
    if (metrics.stringWidth(text) <= width) {
      g.drawString(text, x, y);
      return;
    }
    String ellipsis = "…";
    int end = Math.min(text.length(), width / Math.max(1, metrics.charWidth('i')));
    if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) {
      end--;
    }
    while (end > 0 && metrics.stringWidth(text.substring(0, end) + ellipsis) > width) {
      end = text.offsetByCodePoints(end, -1);
    }
    g.drawString(text.substring(0, end) + ellipsis, x, y);
  }

  private static String text(String key, String fallback) {
    return i18n.get(ResultMapDecoration.class, key, fallback);
  }
}
