/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 *
 * <p>Center for Operations Research and Econometrics (CORE)
 *
 * <p>http://www.uclouvain.be
 *
 * <p>This file is part of JPositionChooser, originally developed for Nodus.
 *
 * <p>JPositionChooser is free software: you can redistribute it and/or modify it under the terms
 * of the GNU General Public License as published by the Free Software Foundation, either version
 * 3 of the License, or (at your option) any later version.
 *
 * <p>This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * <p>You should have received a copy of the GNU General Public License along with this program. If
 * not, see http://www.gnu.org/licenses/.
 */

package javax.swing;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.Objects;

/**
 * A Swing component for selecting the position of text or another object within a rectangular area.
 *
 * <p>The chooser displays either nine positions in a 3-by-3 grid or six positions in a 2-by-3 grid
 * (the middle row is omitted). Exactly one position is selected at all times. The icons are drawn
 * using Java2D and require no image resources or third-party libraries. The default mode uses
 * map thumbnails. Compact mode displays directional arrows in the same grid.
 *
 * <p>The number of positions can be changed after construction. When the middle row is removed, an
 * existing selection in that row is moved to the top row in the same column.
 *
 * <p>Listen to the bound {@code position} property to receive both user and programmatic selection
 * changes. The bound {@code numberOfPositions} property reports changes in the grid size.
 *
 * <p>As with other Swing components, construct and modify this component on the Event Dispatch
 * Thread.
 *
 * @see Position
 * @see GridBagConstraints#anchor
 */
public class JPositionChooser extends JPanel {

  private static final long serialVersionUID = 1L;

  /** Number of positions when the middle row is omitted. */
  public static final int SIX_POSITIONS = 6;

  /** Number of positions when all three rows are displayed. */
  public static final int NINE_POSITIONS = 9;

  /** Name of the bound selection property. */
  public static final String POSITION_PROPERTY = "position";

  /** Name of the bound grid-size property. */
  public static final String NUMBER_OF_POSITIONS_PROPERTY = "numberOfPositions";

  /** Name of the bound compact-mode property. */
  public static final String COMPACT_PROPERTY = "compact";

  /**
   * The nine possible locations, ordered from left to right and from top to bottom. Coordinates are
   * zero-based grid indices.
   */
  public enum Position {

    /** Top-left corner. */
    TOP_LEFT(0, 0, "Top left", GridBagConstraints.NORTHWEST),
    /** Centered along the top edge. */
    TOP_CENTER(0, 1, "Top center", GridBagConstraints.NORTH),
    /** Top-right corner. */
    TOP_RIGHT(0, 2, "Top right", GridBagConstraints.NORTHEAST),
    /** Centered along the left edge. */
    MIDDLE_LEFT(1, 0, "Middle left", GridBagConstraints.WEST),
    /** Center of the area. */
    CENTER(1, 1, "Center", GridBagConstraints.CENTER),
    /** Centered along the right edge. */
    MIDDLE_RIGHT(1, 2, "Middle right", GridBagConstraints.EAST),
    /** Bottom-left corner. */
    BOTTOM_LEFT(2, 0, "Bottom left", GridBagConstraints.SOUTHWEST),
    /** Centered along the bottom edge. */
    BOTTOM_CENTER(2, 1, "Bottom center", GridBagConstraints.SOUTH),
    /** Bottom-right corner. */
    BOTTOM_RIGHT(2, 2, "Bottom right", GridBagConstraints.SOUTHEAST);

    private final int row;
    private final int column;
    private final String displayName;
    private final int gridBagAnchor;

    Position(int row, int column, String displayName, int gridBagAnchor) {
      this.row = row;
      this.column = column;
      this.displayName = displayName;
      this.gridBagAnchor = gridBagAnchor;
    }

    /**
     * Returns the row in the complete three-row grid.
     *
     * @return 0 (top), 1 (middle), or 2 (bottom), in either chooser mode
     */
    public int getRow() {
      return row;
    }

    /**
     * Returns the column in the grid.
     *
     * @return 0 (left), 1 (center), or 2 (right)
     */
    public int getColumn() {
      return column;
    }

    /**
     * Returns the English display name, also used in tooltips.
     *
     * @return a human-readable position name
     */
    public String getDisplayName() {
      return displayName;
    }

    /**
     * Returns the corresponding absolute GridBagLayout anchor.
     *
     * @return a {@link GridBagConstraints} anchor constant
     */
    public int getGridBagAnchor() {
      return gridBagAnchor;
    }

    /**
     * Returns the horizontal alignment, suitable for a JLabel.
     *
     * @return LEFT, CENTER, or RIGHT from {@link SwingConstants}
     */
    public int getHorizontalAlignment() {
      return column == 0
          ? SwingConstants.LEFT
          : column == 2 ? SwingConstants.RIGHT : SwingConstants.CENTER;
    }

    /**
     * Returns the vertical alignment, suitable for a JLabel.
     *
     * @return TOP, CENTER, or BOTTOM from {@link SwingConstants}
     */
    public int getVerticalAlignment() {
      return row == 0
          ? SwingConstants.TOP
          : row == 2 ? SwingConstants.BOTTOM : SwingConstants.CENTER;
    }
  }

  private final JToggleButton[] buttons = new JToggleButton[Position.values().length];
  private final ButtonGroup group = new ButtonGroup();
  private Position position;
  private int numberOfPositions;
  private boolean compact;

  /** Creates a nine-position chooser with the center selected initially. */
  public JPositionChooser() {
    this(NINE_POSITIONS);
  }

  /**
   * Creates a chooser with the requested number of positions. The initial selection is CENTER in
   * nine-position mode and TOP_CENTER in six-position mode.
   *
   * @param numberOfPositions either 6 or 9
   * @throws IllegalArgumentException if the number is not 6 or 9
   */
  public JPositionChooser(int numberOfPositions) {
    this(
        numberOfPositions,
        numberOfPositions == SIX_POSITIONS ? Position.TOP_CENTER : Position.CENTER);
  }

  /**
   * Creates a chooser with an explicit initial selection.
   *
   * @param numberOfPositions either 6 or 9
   * @param initialPosition the initial selection
   * @throws IllegalArgumentException for an invalid count or unavailable position
   * @throws NullPointerException if initialPosition is null
   */
  public JPositionChooser(int numberOfPositions, Position initialPosition) {
    validateCount(numberOfPositions);
    Objects.requireNonNull(initialPosition, "initialPosition");
    if (!isAvailable(initialPosition, numberOfPositions)) {
      throw new IllegalArgumentException("Position is not available: " + initialPosition);
    }

    this.numberOfPositions = numberOfPositions;
    this.position = initialPosition;

    getAccessibleContext().setAccessibleName("Position chooser");

    for (Position p : Position.values()) {
      JToggleButton button = new JToggleButton(new PositionIcon(p));
      button.setMargin(new Insets(4, 5, 4, 5));
      button.setToolTipText(p.getDisplayName());
      button.getAccessibleContext().setAccessibleName(p.getDisplayName());
      // Do not change the default Swing button UI or selection painting.
      button.addActionListener(event -> setPosition(p));
      buttons[p.ordinal()] = button;
      group.add(button);
    }

    rebuildGrid();
  }

  /**
   * Returns the currently selected position.
   *
   * @return the selected position, never null
   */
  public Position getPosition() {
    return position;
  }

  /**
   * Selects a position and updates the corresponding toggle button. A property-change event is
   * fired only when the selection changes.
   *
   * @param position the requested position
   * @throws NullPointerException if position is null
   * @throws IllegalArgumentException if the position is not available in the current mode
   */
  public void setPosition(Position position) {
    Objects.requireNonNull(position, "position");
    if (!isPositionAvailable(position)) {
      throw new IllegalArgumentException("Position is not available: " + position);
    }

    Position oldPosition = this.position;
    this.position = position;
    buttons[position.ordinal()].setSelected(true);
    firePropertyChange(POSITION_PROPERTY, oldPosition, position);
  }

  /**
   * Returns the number of positions currently displayed.
   *
   * @return 6 or 9
   */
  public int getNumberOfPositions() {
    return numberOfPositions;
  }

  /**
   * Changes the number of positions without recreating the chooser. Reducing the grid to six
   * positions preserves the current selection unless it is in the middle row, in which case the
   * corresponding top-row position is selected. Both bound properties are updated before
   * property-change listeners are notified.
   *
   * @param numberOfPositions either 6 or 9
   * @throws IllegalArgumentException if the number is not 6 or 9
   */
  public void setNumberOfPositions(int numberOfPositions) {
    validateCount(numberOfPositions);
    int oldCount = this.numberOfPositions;
    if (oldCount == numberOfPositions) {
      return;
    }

    final Position oldPosition = position;
    this.numberOfPositions = numberOfPositions;

    if (!isPositionAvailable(position)) {
      // Moving to the six-position grid: retain the column.
      position = Position.values()[position.getColumn()];
    }

    rebuildGrid();
    firePropertyChange(NUMBER_OF_POSITIONS_PROPERTY, oldCount, numberOfPositions);
    firePropertyChange(POSITION_PROPERTY, oldPosition, position);
  }

  /**
   * Tests whether a position can be selected in the current mode.
   *
   * @param position the position to test; null is not available
   * @return true if the position is displayed
   */
  public boolean isPositionAvailable(Position position) {
    return isAvailable(position, numberOfPositions);
  }

  /**
   * Returns whether the chooser uses compact directional arrows.
   *
   * @return whether compact mode is enabled
   */
  public boolean isCompact() {
    return compact;
  }

  /**
   * Switches between compact arrows and full position thumbnails.
   *
   * @param compact whether to use compact arrows
   */
  public void setCompact(boolean compact) {
    boolean oldCompact = this.compact;
    if (oldCompact == compact) {
      return;
    }

    this.compact = compact;
    for (Position p : Position.values()) {
      JToggleButton button = buttons[p.ordinal()];
      button.setIcon(compact ? new ArrowIcon(p) : new PositionIcon(p));
      button.setMargin(compact ? new Insets(0, 0, 0, 0) : new Insets(4, 5, 4, 5));
      button.setContentAreaFilled(!compact);
      button.setBorderPainted(!compact);
      button.setPreferredSize(compact ? new Dimension(22, 22) : null);
    }
    rebuildGrid();
    firePropertyChange(COMPACT_PROPERTY, oldCompact, compact);
  }

  /**
   * Enables or disables the chooser and all of its toggle buttons. The current selection is
   * preserved.
   *
   * @param enabled whether the chooser accepts user interaction
   */
  @Override
  public void setEnabled(boolean enabled) {
    super.setEnabled(enabled);
    // Keep this override safe if invoked during superclass construction.
    if (buttons != null) {
      for (JToggleButton button : buttons) {
        if (button != null) {
          button.setEnabled(enabled);
        }
      }
    }
  }

  private static void validateCount(int count) {
    if (count != SIX_POSITIONS && count != NINE_POSITIONS) {
      throw new IllegalArgumentException("Number of positions must be 6 or 9: " + count);
    }
  }

  private static boolean isAvailable(Position position, int count) {
    return position != null && (count == NINE_POSITIONS || position.getRow() != 1);
  }

  /**
   * Rebuilds the visible grid using the existing toggle buttons. The middle-row buttons are not
   * added in six-position mode.
   */
  private void rebuildGrid() {
    removeAll();
    int gap = compact ? 0 : 2;
    setLayout(new GridLayout(numberOfPositions / 3, 3, gap, gap));

    for (Position p : Position.values()) {
      JToggleButton button = buttons[p.ordinal()];
      if (isPositionAvailable(p)) {
        add(button);
      }
    }

    buttons[position.ordinal()].setSelected(true);
    revalidate();
    repaint();
  }

  /** A directional arrow, with a square for the center of the grid. */
  private static final class ArrowIcon implements Icon, java.io.Serializable {
    private static final long serialVersionUID = 1L;
    private static final int SIZE = 18;
    private static final Color BLUE = new Color(0x1971C2);
    private final Position position;

    ArrowIcon(Position position) {
      this.position = position;
    }

    @Override
    public int getIconWidth() {
      return SIZE;
    }

    @Override
    public int getIconHeight() {
      return SIZE;
    }

    @Override
    public void paintIcon(Component component, Graphics graphics, int x, int y) {
      Graphics2D g = (Graphics2D) graphics.create();
      try {
        g.translate(x, y);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        boolean selected =
            component instanceof AbstractButton && ((AbstractButton) component).isSelected();
        boolean enabled = component == null || component.isEnabled();
        boolean focused = component != null && component.isFocusOwner();
        if (selected) {
          g.setColor(new Color(25, 113, 194, 70));
          g.fillRoundRect(0, 0, SIZE, SIZE, 5, 5);
        }
        if (selected || focused) {
          g.setColor(enabled ? BLUE : Color.GRAY);
          g.drawRoundRect(0, 0, SIZE - 1, SIZE - 1, 5, 5);
        }
        g.setColor(enabled ? BLUE : Color.GRAY);
        g.translate(SIZE / 2.0, SIZE / 2.0);
        if (position == Position.CENTER) {
          g.setStroke(new BasicStroke(2));
          g.draw(new Rectangle2D.Double(-3, -3, 6, 6));
          return;
        }

        g.rotate(Math.atan2(position.getColumn() - 1, 1 - position.getRow()));
        Path2D arrow = new Path2D.Double();
        arrow.moveTo(0, -7);
        arrow.lineTo(5, -1);
        arrow.lineTo(2, -1);
        arrow.lineTo(2, 5);
        arrow.lineTo(-2, 5);
        arrow.lineTo(-2, -1);
        arrow.lineTo(-5, -1);
        arrow.closePath();
        g.fill(arrow);
      } finally {
        g.dispose();
      }
    }
  }

  /**
   * An independently drawn icon showing a rectangular frame and a three-line text block at one of
   * the nine positions. Java2D draws in logical coordinates, allowing normal HiDPI scaling.
   */
  private static final class PositionIcon implements Icon, java.io.Serializable {

    private static final long serialVersionUID = 1L;
    private static final int WIDTH = 28;
    private static final int HEIGHT = 24;
    private final Position position;

    PositionIcon(Position position) {
      this.position = position;
    }

    @Override
    public int getIconWidth() {
      return WIDTH;
    }

    @Override
    public int getIconHeight() {
      return HEIGHT;
    }

    @Override
    public void paintIcon(Component component, Graphics graphics, int x, int y) {
      Graphics2D g = (Graphics2D) graphics.create();
      try {
        g.translate(x, y);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        Color color = component == null ? null : component.getForeground();
        if (component != null && !component.isEnabled()) {
          Color disabled = UIManager.getColor("Button.disabledText");
          if (disabled != null) {
            color = disabled;
          }
        }
        if (color == null) {
          color = Color.GRAY;
        }

        // Draw the boundary in the same color as the text, but lighter.
        g.setColor(
            new Color(
                color.getRed(),
                color.getGreen(),
                color.getBlue(),
                Math.round(color.getAlpha() * 0.55f)));
        g.setStroke(new BasicStroke(1f));
        g.draw(new Rectangle2D.Double(1.5, 1.5, 25, 21));

        // Anchor the text block within the boundary, leaving a gap.
        double blockX = 4.5 + position.getColumn() * 5.5;
        double blockY = 4.5 + position.getRow() * 4.5;

        g.setColor(color);
        g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

        for (int line = 0; line < 3; line++) {
          double length = line == 2 ? 5 : 8;
          double startX = blockX;
          if (position.getColumn() == 1) {
            startX += (8 - length) / 2;
          } else if (position.getColumn() == 2) {
            startX += 8 - length;
          }
          double lineY = blockY + line * 3;
          g.draw(new Line2D.Double(startX, lineY, startX + length, lineY));
        }
      } finally {
        g.dispose();
      }
    }
  }
}
