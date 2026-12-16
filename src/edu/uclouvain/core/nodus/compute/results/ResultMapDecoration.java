/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.compute.results;

import com.bbn.openmap.Environment;
import com.bbn.openmap.MapBean;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusMapPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Paint;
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

  private enum Key {
    LINKS,
    NODES
  }

  /** Map positions for a title and legend. */
  public enum Position {
    /** Left end of the upper edge. */
    UPPER_LEFT(0, false),
    /** Center of the upper edge. */
    CENTER_TOP(1, false),
    /** Right end of the upper edge. */
    UPPER_RIGHT(2, false),
    /** Left end of the lower edge. */
    BOTTOM_LEFT(0, true),
    /** Center of the lower edge. */
    CENTER_BOTTOM(1, true),
    /** Right end of the lower edge. */
    BOTTOM_RIGHT(2, true);

    private final int column;
    private final boolean bottom;

    Position(int column, boolean bottom) {
      this.column = column;
      this.bottom = bottom;
    }

    private int edge(int height) {
      return bottom ? height - MARGIN : MARGIN;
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
  private final NodusMapPanel panel;
  private final String heading;
  private final String scope;
  private final String signNote;
  private final Map<NodusEsriLayer, LinkColors> linkColors;
  private final List<Sample> samples;

  ResultMapDecoration(
      Options options,
      String defaultUnit,
      boolean links,
      NodusEsriLayer[] layers,
      NodusMapPanel panel,
      double magnitude,
      int maximum,
      boolean relativeToView,
      Map<NodusEsriLayer, LinkColors> linkColors,
      boolean hasNegative) {
    this.options = options;
    this.links = links;
    this.layers = List.of(layers);
    this.panel = panel;
    String unit = options.unit().isEmpty() ? defaultUnit : options.unit();
    String symbol =
        links
            ? text("Link_width", "Link width by magnitude")
            : text("Node_size", "Node size by magnitude");
    heading = unit.isEmpty() ? symbol : symbol + " (" + unit + ")";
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

  void displayOn(MapBean map) {
    map.putClientProperty(links ? Key.LINKS : Key.NODES, this);
    map.repaint();
  }

  /**
   * Clears one result's title and legend when its layers are reset.
   *
   * @param map map displaying the result
   * @param links whether to clear the link result or the node result
   */
  public static void clear(MapBean map, boolean links) {
    Key key = links ? Key.LINKS : Key.NODES;
    if (map.getClientProperty(key) != null) {
      map.putClientProperty(key, null);
      map.repaint();
    }
  }

  /**
   * Clears the map's result annotations when the scenario or project changes.
   *
   * @param map map displaying the results
   */
  public static void clear(MapBean map) {
    clear(map, true);
    clear(map, false);
  }

  /**
   * Checks whether a map export might need a title or legend.
   *
   * @param map map to export
   * @return whether the map has a result decoration
   */
  public static boolean isPresent(MapBean map) {
    return map.getClientProperty(Key.LINKS) != null || map.getClientProperty(Key.NODES) != null;
  }

  /**
   * Returns the current or suggested position for a result in the dialog.
   *
   * @param map map displaying the results
   * @param links whether the position applies to link results or node results
   * @return the map position to select
   */
  public static Position positionFor(MapBean map, boolean links) {
    ResultMapDecoration current =
        (ResultMapDecoration) map.getClientProperty(links ? Key.LINKS : Key.NODES);
    if (current != null && current.options.position() != null) {
      return current.options.position();
    }
    return links || visibleDecoration(map, Key.LINKS) == null
        ? Position.UPPER_LEFT
        : Position.UPPER_RIGHT;
  }

  /**
   * Draws the same result annotations on the map and on an exported render.
   *
   * @param map map holding the current results
   * @param graphics drawing surface
   * @param width drawing width
   * @param height drawing height
   */
  public static void paint(MapBean map, Graphics2D graphics, int width, int height) {
    ResultMapDecoration link = visibleDecoration(map, Key.LINKS);
    ResultMapDecoration node = visibleDecoration(map, Key.NODES);
    if (link == null && node == null || width <= 2 * MARGIN || height <= 2 * MARGIN) {
      return;
    }
    Position linkPosition = positionFor(map, true);
    Position nodePosition = positionFor(map, false);
    int availableWidth = width - 2 * MARGIN;
    int availableHeight = height - 2 * MARGIN;
    if (link != null && node != null) {
      if (linkPosition == nodePosition) {
        int edge = linkPosition.edge(height);
        int linkHeight =
            link.paintCard(
                graphics,
                linkPosition,
                width,
                availableWidth,
                edge,
                (availableHeight - MARGIN) / 2);
        int used = linkHeight == 0 ? 0 : linkHeight + MARGIN;
        int nextEdge = edge + (nodePosition.bottom ? -used : used);
        node.paintCard(
            graphics, nodePosition, width, availableWidth, nextEdge, availableHeight - used);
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
      link.paintCard(
          graphics,
          linkPosition,
          width,
          availableWidth,
          linkPosition.edge(height),
          availableHeight);
    }
    if (node != null) {
      node.paintCard(
          graphics,
          nodePosition,
          width,
          availableWidth,
          nodePosition.edge(height),
          availableHeight);
    }
  }

  private static ResultMapDecoration visibleDecoration(MapBean map, Key key) {
    ResultMapDecoration decoration = (ResultMapDecoration) map.getClientProperty(key);
    return decoration != null
            && decoration.layers.stream()
                .anyMatch(layer -> layer.isVisible() && layer.isDisplayResults())
        ? decoration
        : null;
  }

  private int paintCard(
      Graphics2D graphics,
      Position position,
      int width,
      int availableWidth,
      int edge,
      int availableHeight) {
    if (availableWidth <= 2 * PADDING || availableHeight <= 2 * PADDING) {
      return 0;
    }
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
      boolean showStyles = options.showLegend() && stylesVisible();
      List<SampleRow> rows = showStyles && !samples.isEmpty() ? sampleRows() : List.of();
      if (options.showLegend()) {
        if (!showStyles) {
          notes.add(text("Styles_disabled", "Result symbols are currently hidden"));
        } else if (samples.isEmpty()) {
          notes.add(text("Empty_scale", "No nonzero values in the scaling range"));
        }
        if (!scope.isEmpty()) {
          notes.add(scope);
        }
        if (!rows.isEmpty() && !signNote.isEmpty()) {
          notes.add(signNote);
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
        cellWidth = Math.max(cellWidth, links ? 56 : Math.min(208, (int) largest + 8));
      }
      int contentWidth =
          Math.max(cellWidth * samples.size(), titleMetrics.stringWidth(options.title()));
      if (options.showLegend()) {
        contentWidth = Math.max(contentWidth, metrics.stringWidth(heading));
        for (String note : notes) {
          contentWidth = Math.max(contentWidth, metrics.stringWidth(note));
        }
      }
      int cardWidth = Math.min(availableWidth, contentWidth + 2 * PADDING);
      int innerWidth = cardWidth - 2 * PADDING;
      int x = MARGIN + (width - 2 * MARGIN - cardWidth) * position.column / 2;
      int textHeight =
          (options.title().isEmpty() ? 0 : titleMetrics.getHeight() + 3)
              + (options.showLegend() ? metrics.getHeight() * (1 + notes.size()) : 0);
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
      if (options.showLegend()) {
        g.setFont(normal);
        drawText(g, heading, x + PADDING, y + metrics.getAscent(), innerWidth);
        y += metrics.getHeight();
        if (symbolHeight > 0) {
          for (SampleRow row : rows) {
            paintSamples(g, x + PADDING, y + 4, cell, symbolHeight, largest, row);
            y += rowHeight;
          }
        }
        for (String note : notes) {
          drawText(g, note, x + PADDING, y + metrics.getAscent(), innerWidth);
          y += metrics.getHeight();
        }
      }
      return cardHeight;
    } finally {
      g.dispose();
    }
  }

  private boolean stylesVisible() {
    float limit = panel.getRenderingScaleThreshold();
    return (limit == -1 || panel.getMapBean().getScale() <= limit)
        && layers.stream()
            .anyMatch(ResultMapDecoration::showsResultStyles);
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
