/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.compute.results;

import com.bbn.openmap.Environment;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.swing.JPositionChooser;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.math.BigDecimal;
import java.math.MathContext;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Paints the titles and quantitative legends for the node and link results on a map. */
public final class ResultMapDecoration {
  private static final I18n i18n = Environment.getI18n();
  private static final int MARGIN = 12;
  private static final int PADDING = 10;
  private static final Color PAPER = new Color(255, 255, 255, 244);
  private static final Color INK = new Color(35, 44, 54);
  private static final Color BORDER = new Color(147, 156, 166);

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
    /** Removes leading and trailing whitespace from the labels. */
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

  private record Sample(String label, float size) {}

  private record SampleRow(String sign, List<Paint> paints) {}

  /** The line paints actually used by positive and negative results in a layer. */
  record LinkColors(Set<Paint> positive, Set<Paint> negative) {
    LinkColors() {
      this(new LinkedHashSet<>(), new LinkedHashSet<>());
    }

    void add(boolean isNegative, Paint paint) {
      (isNegative ? negative : positive).add(paint == null ? INK : paint);
    }
  }

  private final Options options;
  private final boolean links;
  private final List<NodusEsriLayer> layers;
  private final String symbol;
  private final String scope;
  private final String signNote;
  private final Map<NodusEsriLayer, LinkColors> linkColors;
  private final List<Sample> samples;

  ResultMapDecoration(
      Options options,
      String defaultUnit,
      boolean links,
      NodusEsriLayer[] layers,
      double magnitude,
      int maximum,
      boolean relativeToView,
      Map<NodusEsriLayer, LinkColors> linkColors,
      boolean hasNegative) {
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
    scope = relativeToView ? text("View_scale", "Scale based on the selected view") : "";
    this.linkColors = linkColors;
    signNote =
        !links && hasNegative
            ? text("Negative_values", "Negative values use alternate layer colors")
            : "";
    samples = options.showLegend() ? samples(magnitude, maximum, links) : List.of();
  }

  private static List<Sample> samples(double magnitude, int maximum, boolean links) {
    List<Sample> samples = new ArrayList<>(3);
    NumberFormat format = NumberFormat.getNumberInstance();
    format.setMaximumFractionDigits(5);
    for (double fraction : new double[] {0.25, 0.5, 1.0}) {
      double value = magnitude * fraction;
      if (value == 0) {
        continue;
      }
      BigDecimal rounded = BigDecimal.valueOf(value).round(new MathContext(4));
      String label =
          value < 0.001 || value >= 1e7
              ? rounded.stripTrailingZeros().toString()
              : format.format(rounded);
      if (samples.isEmpty() || !samples.get(samples.size() - 1).label().equals(label)) {
        float size = ResultDisplay.symbolSize(rounded.doubleValue(), magnitude, maximum, links);
        samples.add(new Sample(label, links ? size : 2f * (int) size));
      }
    }
    return samples;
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
    return layers.stream().anyMatch(layer -> layer.isVisible() && layer.isDisplayResults());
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
    if (!title.isBlank()) {
      Options options = new Options(title, "", false, position);
      paint(graphics, view, reserved, new Presentation(null, options), null, false);
    }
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
    if (link == null && node == null || view.width <= 2 * MARGIN || view.height <= 2 * MARGIN) {
      return;
    }
    int availableWidth = view.width - 2 * MARGIN;
    int availableHeight = view.height - 2 * MARGIN;
    Position linkPosition = link == null ? null : link.options().position();
    Position nodePosition = node == null ? null : node.options().position();
    if (link != null && node != null) {
      if (linkPosition == nodePosition) {
        int edge = linkPosition.edge(view);
        int linkHeight =
            paintCard(
                graphics,
                link,
                view,
                availableWidth,
                edge,
                (availableHeight - MARGIN) / 2,
                reserved,
                renderStyles);
        int used = linkHeight == 0 ? 0 : linkHeight + MARGIN;
        int nextEdge = edge + (nodePosition.bottom ? -used : used);
        paintCard(
            graphics,
            node,
            view,
            availableWidth,
            nextEdge,
            availableHeight - used,
            reserved,
            renderStyles);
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
          renderStyles);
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
          renderStyles);
    }
  }

  private static int paintCard(
      Graphics2D graphics,
      Presentation presentation,
      Rectangle view,
      int availableWidth,
      int edge,
      int availableHeight,
      Rectangle reserved,
      boolean renderStyles) {
    if (availableWidth <= 2 * PADDING || availableHeight <= 2 * PADDING) {
      return 0;
    }
    Options options = presentation.options();
    Position position = options.position();
    ResultMapDecoration decoration = presentation.decoration();
    boolean showLegend = decoration != null && options.showLegend();
    List<Sample> samples = showLegend ? decoration.samples : List.of();
    Graphics2D g = (Graphics2D) graphics.create();
    try {
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setRenderingHint(
          RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
      Font normal = g.getFont().deriveFont(Font.PLAIN, 12f);
      Font bold = normal.deriveFont(Font.BOLD, 14f);
      FontMetrics metrics = g.getFontMetrics(normal);
      FontMetrics titleMetrics = g.getFontMetrics(bold);
      List<String> notes = new ArrayList<>(2);
      boolean showStyles =
          showLegend
              && renderStyles
              && decoration.layers.stream().anyMatch(ResultMapDecoration::showsResultStyles);
      List<SampleRow> rows = showStyles && !samples.isEmpty() ? decoration.sampleRows() : List.of();
      String heading = "";
      if (showLegend) {
        heading =
            options.unit().isEmpty()
                ? decoration.symbol
                : decoration.symbol + " (" + options.unit() + ")";
        if (!showStyles) {
          notes.add(text("Styles_disabled", "Result symbols are currently hidden"));
        } else if (samples.isEmpty()) {
          notes.add(text("Empty_scale", "No nonzero values in the scaling range"));
        }
        if (!decoration.scope.isEmpty()) {
          notes.add(decoration.scope);
        }
        if (!rows.isEmpty() && !decoration.signNote.isEmpty()) {
          notes.add(decoration.signNote);
        }
      }
      int cellWidth = 0;
      float largest = 0;
      if (!rows.isEmpty()) {
        int signWidth =
            rows.stream().mapToInt(row -> metrics.stringWidth(row.sign())).max().orElse(0);
        for (Sample sample : samples) {
          cellWidth = Math.max(cellWidth, metrics.stringWidth(sample.label()) + signWidth + 14);
          largest = Math.max(largest, sample.size());
        }
        cellWidth = Math.max(cellWidth, decoration.links ? 56 : Math.min(208, (int) largest + 8));
      }
      int contentWidth =
          Math.max(cellWidth * samples.size(), titleMetrics.stringWidth(options.title()));
      if (showLegend) {
        contentWidth = Math.max(contentWidth, metrics.stringWidth(heading));
        for (String note : notes) {
          contentWidth = Math.max(contentWidth, metrics.stringWidth(note));
        }
      }
      int cardWidth = Math.min(availableWidth, contentWidth + 2 * PADDING);
      int x = view.x + MARGIN + (view.width - 2 * MARGIN - cardWidth) * position.column / 2;
      int inset = clearance(reserved, x, cardWidth, edge, position.bottom);
      availableHeight -= inset;
      if (availableHeight <= 2 * PADDING) {
        return 0;
      }
      edge += position.bottom ? -inset : inset;
      int innerWidth = cardWidth - 2 * PADDING;
      int textHeight =
          (options.title().isEmpty() ? 0 : titleMetrics.getHeight() + 3)
              + (showLegend ? metrics.getHeight() * (1 + notes.size()) : 0);
      int cell = rows.isEmpty() ? 0 : innerWidth / samples.size();
      int symbolRoom =
          (availableHeight - 2 * PADDING - textHeight) / Math.max(1, rows.size())
              - metrics.getHeight() - 8;
      int naturalHeight = Math.max(20, (int) largest + 4);
      int symbolHeight = Math.min(naturalHeight, Math.min(cell - 4, symbolRoom));
      int rowHeight = symbolHeight > 0 ? symbolHeight + metrics.getHeight() + 8 : 0;
      int cardHeight =
          Math.min(availableHeight, 2 * PADDING + textHeight + rowHeight * rows.size());
      int top = position.bottom ? edge - cardHeight : edge;
      g.setColor(PAPER);
      g.fillRoundRect(x, top, cardWidth, cardHeight, 12, 12);
      g.setColor(BORDER);
      g.drawRoundRect(x, top, cardWidth, cardHeight, 12, 12);
      g.setColor(INK);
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
      return cardHeight + inset;
    } finally {
      g.dispose();
    }
  }

  private static int clearance(Rectangle reserved, int x, int width, int edge, boolean bottom) {
    if (reserved == null
        || x >= reserved.x + reserved.width
        || x + width <= reserved.x
        || edge < reserved.y
        || edge > reserved.y + reserved.height) {
      return 0;
    }
    return (bottom ? edge - reserved.y : reserved.y + reserved.height - edge) + MARGIN;
  }

  private static boolean showsResultStyles(NodusEsriLayer layer) {
    return layer.isVisible() && layer.isDisplayResults() && layer.getStyleRendering();
  }

  private List<SampleRow> sampleRows() {
    if (!links) {
      return List.of(new SampleRow("", List.of(INK)));
    }
    LinkColors visible = new LinkColors();
    linkColors.forEach(
        (layer, colors) -> {
          if (showsResultStyles(layer)) {
            visible.positive().addAll(colors.positive());
            visible.negative().addAll(colors.negative());
          }
        });
    if (visible.negative().isEmpty()) {
      return List.of(
          new SampleRow(
              "",
              visible.positive().isEmpty() ? List.of(INK) : List.copyOf(visible.positive())));
    }
    SampleRow negative = new SampleRow("−", List.copyOf(visible.negative()));
    return visible.positive().isEmpty()
        ? List.of(negative)
        : List.of(new SampleRow("+", List.copyOf(visible.positive())), negative);
  }

  private void paintSamples(
      Graphics2D g, int x, int y, int cell, int height, float largest, SampleRow row) {
    float scale = Math.min(1, height / largest);
    FontMetrics metrics = g.getFontMetrics();
    for (Sample sample : samples) {
      float size = sample.size() * scale;
      float centerX = x + cell / 2f;
      float centerY = y + height / 2f;
      if (links) {
        paintLineSample(g, x + 3, centerY, Math.max(1, cell - 6), size, row.paints());
      } else {
        g.fill(new Ellipse2D.Float(centerX - size / 2, centerY - size / 2, size, size));
      }
      g.setColor(INK);
      String label = row.sign() + sample.label();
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
