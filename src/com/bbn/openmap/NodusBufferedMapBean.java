/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 *
 * This file is part of Nodus, distributed under the GNU General Public License,
 * version 3 or later. See http://www.gnu.org/licenses/.
 */

package com.bbn.openmap;

import edu.uclouvain.core.nodus.NodusC;
import java.awt.event.MouseWheelEvent;

/** Main map with a wheel zoom threshold. */
public class NodusBufferedMapBean extends BufferedMapBean {
  private static final long serialVersionUID = 1L;
  private static final long WHEEL_GESTURE_GAP_MILLIS = 150L;

  /** Timestamp of the last wheel event, in milliseconds. */
  private long lastWheelEventTime;

  /** Zoom threshold used for the last wheel event, in wheel notches. */
  private double lastThreshold;

  /** Accumulated wheel rotation that has yet to trigger a zoom step. */
  private double pendingRotation;

  /** Creates the buffered map used by the main window. */
  public NodusBufferedMapBean() {}

  @Override
  protected void processMouseWheelEvent(MouseWheelEvent event) {
    final double rotation = event.getPreciseWheelRotation();
    if (!Double.isFinite(rotation) || rotation == 0.0) {
      event.consume();
      return;
    }

    final double setting = NodusC.mapWheelZoomThreshold;
    final double threshold =
        Double.isFinite(setting) && setting >= 0.0
            ? setting
            : NodusC.DEFAULT_MAP_WHEEL_ZOOM_THRESHOLD;
    long gap = event.getWhen() - lastWheelEventTime;
    if (gap < 0 || gap >= WHEEL_GESTURE_GAP_MILLIS || threshold != lastThreshold) {
      pendingRotation = 0.0;
    }
    lastWheelEventTime = event.getWhen();
    lastThreshold = threshold;

    pendingRotation += rotation;
    if (Math.abs(pendingRotation) < threshold) {
      event.consume();
      return;
    }

    final double acceptedRotation = pendingRotation;
    pendingRotation = 0.0;
    int direction = acceptedRotation < 0.0 ? -1 : 1;
    if (Integer.signum(event.getWheelRotation()) == direction) {
      super.processMouseWheelEvent(event);
      return;
    }

    // OpenMap uses the integer direction and treats zero as a zoom out.
    event.consume();
    super.processMouseWheelEvent(
        new MouseWheelEvent(
            this,
            event.getID(),
            event.getWhen(),
            event.getModifiersEx(),
            event.getX(),
            event.getY(),
            event.getXOnScreen(),
            event.getYOnScreen(),
            event.getClickCount(),
            event.isPopupTrigger(),
            event.getScrollType(),
            event.getScrollAmount(),
            direction,
            acceptedRotation));
  }
}
