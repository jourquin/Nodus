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

package com.bbn.openmap.layer.shape;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.dataAccess.shape.EsriPoint;
import com.bbn.openmap.dataAccess.shape.EsriPolyline;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.omGraphics.OMPoint;
import com.bbn.openmap.omGraphics.OMPoly;
import com.bbn.openmap.omGraphics.event.NodusMapMouseInterpreter;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import edu.uclouvain.core.nodus.compute.real.RealNetworkObject;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

/** Exercises geographic query invalidation and Gesture mode on prepared layers. */
@Tag("integration")
@ResourceLock("JDBCUtils")
class NodusEsriLayerSpatialIndexTest {
  @TempDir Path directory;

  @Test
  void gestureTargetsTheDisplayedLinkWhenAHiddenLinkOverlapsIt() throws Exception {
    try (LayerTestProject project = new LayerTestProject(directory, true)) {
      SwingUtilities.invokeAndWait(
          () -> {
            NodusEsriLayer layer = project.layer;
            layer.setProjection(new Mercator(new LatLonPoint.Double(0, .105), 100000, 200, 200));
            layer.setDisplayDbfToolTips(false);
            final OMGraphic hidden = project.graphic(10);
            OMPoly displayed = (OMPoly) project.graphic(20);
            displayed.setLocation(new double[] {0, .10, 0, .11}, OMGraphic.DECIMAL_DEGREES);

            AtomicReference<OMGraphic> doubleClicked = new AtomicReference<>();
            NodusMapMouseInterpreter mouse =
                new NodusMapMouseInterpreter(layer) {
                  @Override
                  public void select(OMGraphic graphic) {
                    if (getCurrentMouseEvent().getClickCount() == 2) {
                      doubleClicked.set(graphic);
                    }
                  }
                };
            layer.setMouseEventInterpreter(mouse);

            MouseEvent hover =
                new MouseEvent(layer, MouseEvent.MOUSE_MOVED, 1, 0, 100, 100, 0, false);
            layer.setList(layer.prepare());
            assertSame(hidden, mouse.getGeometryUnder(hover));
            layer.selectGraphic(hidden);

            ((RealNetworkObject) displayed.getAttribute(0)).setSize(8);
            layer.setDisplayResults(true);
            layer.attachStyles();
            layer.setList(layer.prepare());
            assertFalse(hidden.isVisible());
            assertTrue(displayed.isVisible());

            mouse.mouseMoved(hover);
            assertTrue(displayed.isSelected());
            assertFalse(hidden.isSelected());
            mouse.mouseClicked(
                new MouseEvent(
                    layer, MouseEvent.MOUSE_CLICKED, 2, 0, 100, 100, 2, false, MouseEvent.BUTTON1));
            assertSame(displayed, doubleClicked.get());

            displayed.setVisible(false);
            assertNull(mouse.getGeometryUnder(hover));
            layer.setDisplayResults(false);
            layer.attachStyles();
            assertSame(hidden, mouse.getGeometryUnder(hover));
          });
    }
  }

  @TestFactory
  Stream<DynamicTest> editsRefreshViewportSelectionWithoutManualIndexInvalidation() {
    return Stream.of(false, true)
        .map(
            links ->
                DynamicTest.dynamicTest(
                    links ? "links" : "nodes",
                    () -> {
                      try (LayerTestProject project = new LayerTestProject(directory, links)) {
                        final NodusEsriLayer layer = project.layer;
                        layer.setProjection(
                            new Mercator(new LatLonPoint.Double(0, .1), 100000, 200, 200));
                        final OMGraphic original = project.graphic(10);
                        assertEquals(List.of(original), visible(layer));
                        final OMGraphic inserted;
                        if (links) {
                          EsriPolyline line =
                              new EsriPolyline(
                                  new double[] {0, .105, 0, .115},
                                  OMGraphic.DECIMAL_DEGREES,
                                  OMGraphic.LINETYPE_STRAIGHT);
                          assertTrue(layer.addRecord(line, 40, 1, 2, false));
                          inserted = line;
                        } else {
                          EsriPoint point = new EsriPoint(0, .105);
                          assertTrue(layer.addRecord(point, 40, false));
                          inserted = point;
                        }
                        assertEquals(List.of(original, inserted), visible(layer));
                        if (links) {
                          ((OMPoly) original)
                              .setLocation(
                                  new double[] {10, 10, 10, 10.01}, OMGraphic.DECIMAL_DEGREES);
                        } else {
                          ((OMPoint) original).setLat(10);
                          ((OMPoint) original).setLon(10);
                        }
                        layer.setDirtyShp(true);
                        assertEquals(List.of(inserted), visible(layer));
                        layer.removeRecord(layer.getNumIndex(40), false);
                        assertEquals(List.of(), visible(layer));
                        assertEquals(3, layer.getModel().getRowCount());
                      }
                    }));
  }

  private static List<OMGraphic> visible(NodusEsriLayer layer) {
    assertNotNull(layer.prepare());
    List<OMGraphic> result = new ArrayList<>();
    flatten(layer.getVisibleEsriGraphicList(), result);
    return result;
  }

  private static void flatten(OMGraphicList source, List<OMGraphic> target) {
    for (OMGraphic graphic : source) {
      if (graphic instanceof OMGraphicList) {
        flatten((OMGraphicList) graphic, target);
      } else {
        target.add(graphic);
      }
    }
  }
}
