/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 *
 * This file is part of Nodus, distributed under the GNU General Public License,
 * version 3 or later. See http://www.gnu.org/licenses/.
 */

package edu.uclouvain.core.nodus;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.bbn.openmap.MapBean;
import com.bbn.openmap.event.NavMouseMode;
import java.awt.event.MouseWheelEvent;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

/** Checks the main map's wheel filter with OpenMap's navigation mode. */
@Isolated("Changes the public NodusC wheel zoom threshold")
class NodusMapWheelZoomTest {
  private static final float INITIAL_SCALE = 10_000_000.0f;

  @Test
  void smallEventsWaitForTheThresholdAndKeepTheirDirection() throws Exception {
    try (RuntimeSettingsFixture ignored = new RuntimeSettingsFixture()) {
      NodusC.mapWheelZoomThreshold = 1.0;
      SwingUtilities.invokeAndWait(
          () -> {
            MapBean map = createMap();
            wheel(map, 1000, -1, -0.25);
            wheel(map, 1010, 0, -0.25);
            assertEquals(INITIAL_SCALE, map.getScale());

            wheel(map, 1020, 0, -0.5);
            assertEquals(INITIAL_SCALE * 0.9f, map.getScale());

            wheel(map, 1030, 1, 1.0);
            assertEquals(INITIAL_SCALE * 0.9f * 1.1f, map.getScale());
          });
    }
  }

  @Test
  void oppositeMovementsCancelAndSeparateGesturesDoNotAccumulate() throws Exception {
    try (RuntimeSettingsFixture ignored = new RuntimeSettingsFixture()) {
      NodusC.mapWheelZoomThreshold = 1.0;
      SwingUtilities.invokeAndWait(
          () -> {
            MapBean map = createMap();
            wheel(map, 1000, 0, 0.75);
            wheel(map, 1010, 0, -0.75);
            wheel(map, 1020, 0, 0.5);
            wheel(map, 1300, 0, 0.5);
            assertEquals(INITIAL_SCALE, map.getScale());

            wheel(map, 1310, 0, 0.5);
            assertEquals(INITIAL_SCALE * 1.1f, map.getScale());
          });
    }
  }

  @Test
  void thresholdIsReadFromTheLiveSetting() throws Exception {
    try (RuntimeSettingsFixture ignored = new RuntimeSettingsFixture()) {
      SwingUtilities.invokeAndWait(
          () -> {
            NodusC.mapWheelZoomThreshold = 2.0;
            MapBean map = createMap();
            wheel(map, 1000, 1, 1.0);
            assertEquals(INITIAL_SCALE, map.getScale());

            NodusC.mapWheelZoomThreshold = Double.NaN;
            wheel(map, 1010, 0, 0.25);
            assertEquals(INITIAL_SCALE, map.getScale());

            NodusC.mapWheelZoomThreshold = 0.0;
            wheel(map, 1020, 0, 0.0);
            assertEquals(INITIAL_SCALE, map.getScale());
            wheel(map, 1030, 0, 0.25);
            assertEquals(INITIAL_SCALE * 1.1f, map.getScale());
          });
    }
  }

  private static MapBean createMap() {
    MapBean map = new NodusMapPanel().getMapBean();
    map.setScale(INITIAL_SCALE);
    NavMouseMode navigation = new NavMouseMode();
    navigation.setNoMouseWheelListenerTimer(true);
    map.addMouseWheelListener(navigation);
    return map;
  }

  private static void wheel(MapBean map, long when, int notches, double preciseRotation) {
    map.dispatchEvent(
        new MouseWheelEvent(
            map, MouseWheelEvent.MOUSE_WHEEL, when, 0, 0, 0, 0, 0, 0, false,
            MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, notches, preciseRotation));
  }
}
