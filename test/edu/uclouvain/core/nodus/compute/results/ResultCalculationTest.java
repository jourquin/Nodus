/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.compute.results;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.Layer;
import com.bbn.openmap.event.LayerEvent;
import com.bbn.openmap.gui.menu.PNGImageFormatter;
import com.bbn.openmap.layer.legend.ResultMapDecoration;
import com.bbn.openmap.layer.legend.ResultMapDecoration.Position;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.OMPoint;
import edu.uclouvain.core.nodus.compute.results.ResultsFixture.Links;
import edu.uclouvain.core.nodus.compute.results.ResultsFixture.Nodes;
import edu.uclouvain.core.nodus.database.dbf.DBFReader;
import edu.uclouvain.swing.JPositionChooser;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.swing.JCheckBox;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

@Tag("integration")
@ResourceLock("JDBCUtils")
@Timeout(20)
class ResultCalculationTest {
  private static final String PATH_QUERY = "SELECT id,qty,grp,mode,means FROM results";
  @TempDir Path directory;

  @FunctionalInterface
  private interface Example {
    void run(ResultsFixture fixture, boolean links) throws Exception;
  }

  private Stream<DynamicTest> examples(String label, Example example) {
    return Stream.of(false, true)
        .flatMap(
            hsql ->
                Stream.of(false, true)
                    .map(
                        links ->
                            DynamicTest.dynamicTest(
                                "HSQLDB=" + hsql + ", links=" + links + ": " + label,
                                () -> {
                                  try (ResultsFixture f = new ResultsFixture(directory, hsql)) {
                                    example.run(f, links);
                                    f.assertClean();
                                  }
                                })));
  }

  private boolean display(
      ResultsFixture f, boolean links, boolean relative, boolean export, String sql) {
    return links
        ? new Links(f, relative, export).displayVolumes(sql)
        : new Nodes(f, relative, export).readOD(sql);
  }

  @Test
  void nodeAndLinkAnnotationsFollowTheirOwnResultLayers() throws Exception {
    try (ResultsFixture f = new ResultsFixture(directory, false)) {
      f.add(30, 80, 8, 1, 0);
      ResultMapDecoration.Options linkOptions =
          new ResultMapDecoration.Options("Assigned freight", "tonnes", true);
      ResultMapDecoration.Options nodeOptions =
          new ResultMapDecoration.Options("Demand by origin", "", false);
      assertTrue(
          new LinkResults(f.panel, false, false, linkOptions)
              .displayVolumes("SELECT id,qty FROM results"));
      assertTrue(
          new NodeResults(f.panel, false, false, nodeOptions).readOD("SELECT id,qty FROM results"));
      BufferedImage combined = paintAnnotations(f);
      assertTrue(combined.getRGB(20, 22) != 0, "Link title and legend on the left");
      assertTrue(combined.getRGB(780, 22) != 0, "Node title on the right");

      f.legend.setResult(true, null);
      BufferedImage nodesOnly = paintAnnotations(f);
      assertTrue(nodesOnly.getRGB(20, 22) != 0, "Remaining node title moves to the left");
      assertEquals(0, nodesOnly.getRGB(780, 22));

      assertTrue(new NodeResults(f.panel, false, false).readOD("SELECT id,qty FROM results"));
      assertTrue(paintAnnotations(f).getRGB(20, 22) != 0, "Scripted results have a legend");
      f.assertClean();
    }
  }

  @Test
  void titleAndLegendCanBePlacedAtEachMapPosition() throws Exception {
    try (ResultsFixture f = new ResultsFixture(directory, false)) {
      f.add(30, 80, 8, 1, 0);
      Map<Position, Point> positions =
          Map.of(
              Position.UPPER_LEFT, new Point(20, 22),
              Position.CENTER_TOP, new Point(400, 22),
              Position.UPPER_RIGHT, new Point(780, 22),
              Position.BOTTOM_LEFT, new Point(20, 578),
              Position.CENTER_BOTTOM, new Point(400, 578),
              Position.BOTTOM_RIGHT, new Point(780, 578));
      for (Position position : Position.values()) {
        ResultMapDecoration.Options options =
            new ResultMapDecoration.Options("Assigned freight", "tonnes", true, position);
        assertTrue(
            new LinkResults(f.panel, false, false, options)
                .displayVolumes("SELECT id,qty FROM results"));
        assertEquals(position, f.legend.positionFor(true));

        BufferedImage map = paintAnnotations(f);
        positions.forEach(
            (anchor, point) ->
                assertEquals(
                    anchor == position,
                    map.getRGB(point.x, point.y) != 0,
                    position + " placement at " + anchor));
      }
      f.assertClean();
    }
  }

  @Test
  void mapTitleHasItsOwnPositionAndSurvivesClearingResults() throws Exception {
    try (ResultsFixture f = new ResultsFixture(directory, false)) {
      Properties settings = new Properties();
      settings.setProperty("legend.map.title", "  Freight network  ");
      settings.setProperty("legend.show", "false");
      settings.setProperty("legend.position", "BOTTOM_RIGHT");
      f.legend.restoreSettings(settings);
      assertTrue(paintAnnotations(f).getRGB(780, 578) != 0, "Standalone title at bottom right");

      f.add(30, 80, 8, 1, 0);
      ResultMapDecoration.Options options =
          new ResultMapDecoration.Options("Assigned freight", "", false, Position.UPPER_LEFT);
      assertTrue(
          new LinkResults(f.panel, false, false, options)
              .displayVolumes("SELECT id,qty FROM results"));
      BufferedImage result = paintAnnotations(f);
      assertTrue(result.getRGB(20, 22) != 0, "Title specific to the displayed result");
      assertTrue(result.getRGB(780, 578) != 0, "Map title remains independent");

      f.legend.clearResults();
      assertTrue(paintAnnotations(f).getRGB(780, 578) != 0, "Standalone title remains");
      SwingUtilities.invokeAndWait(
          () -> positionChoosers((Container) f.legend.getGUI()).get(0)
              .setPosition(JPositionChooser.Position.TOP_LEFT));
      f.legend.saveSettings(settings);
      assertEquals("Freight network", settings.getProperty("legend.map.title"));
      f.legend.restoreSettings(new Properties());
      assertEquals(0, paintAnnotations(f).getRGB(20, 22));
      f.legend.restoreSettings(settings);
      assertTrue(paintAnnotations(f).getRGB(20, 22) != 0, "Saved title and position restored");
      f.assertClean();
    }
  }

  @Test
  void resultsThatChooseTheSamePositionStackTowardTheMapInterior() throws Exception {
    try (ResultsFixture f = new ResultsFixture(directory, false)) {
      f.add(30, 80, 8, 1, 0);
      ResultMapDecoration.Options links =
          new ResultMapDecoration.Options("Assigned freight", "", false, Position.BOTTOM_RIGHT);
      ResultMapDecoration.Options nodes =
          new ResultMapDecoration.Options("Demand by origin", "", false, Position.BOTTOM_RIGHT);
      assertTrue(
          new LinkResults(f.panel, false, false, links)
              .displayVolumes("SELECT id,qty FROM results"));
      assertTrue(
          new NodeResults(f.panel, false, false, nodes).readOD("SELECT id,qty FROM results"));
      BufferedImage combined = paintAnnotations(f);
      assertTrue(combined.getRGB(780, 578) != 0, "Link title at the selected edge");
      assertEquals(0, combined.getRGB(780, 542), "Gap between the titles");
      assertTrue(combined.getRGB(780, 524) != 0, "Node title stacked above the link title");

      f.legend.setResult(true, null);
      BufferedImage nodesOnly = paintAnnotations(f);
      assertTrue(nodesOnly.getRGB(780, 578) != 0, "Remaining node title at the selected edge");
      assertEquals(0, nodesOnly.getRGB(780, 524));
      f.assertClean();
    }
  }

  @Test
  void openMapImageExporterRendersTheScaleCompassAndResultLegend() throws Exception {
    try (ResultsFixture f = new ResultsFixture(directory, false)) {
      f.panel.map.setBckgrnd(Color.BLACK);
      f.panel.map.setLayers(
          new LayerEvent(f.panel.layers, LayerEvent.REPLACE, new Layer[] {f.legend}));
      f.add(30, 80, 8, 1, 0);
      ResultMapDecoration.Options options =
          new ResultMapDecoration.Options("Assigned freight", "tonnes", true);
      assertTrue(
          new LinkResults(f.panel, false, false, options)
              .displayVolumes("SELECT id,qty FROM results"));
      SwingUtilities.invokeAndWait(
          () -> {
            Container palette = (Container) f.legend.getGUI();
            List<JPositionChooser> choosers = positionChoosers(palette);
            assertEquals(5, choosers.size());
            for (JPositionChooser chooser : choosers) {
              assertEquals(6, chooser.getNumberOfPositions());
              assertTrue(chooser.isCompact());
            }
            choosers.get(2).setPosition(JPositionChooser.Position.BOTTOM_LEFT);
            choosers.get(3).setPosition(JPositionChooser.Position.TOP_RIGHT);
            choosers.get(4).setPosition(JPositionChooser.Position.BOTTOM_RIGHT);
            JCheckBox showLegend = toolbarCheckboxes(palette).get(1);
            palette.setSize(palette.getPreferredSize());
            palette.doLayout();
            showLegend.getParent().doLayout();
            List<JCheckBox> checkboxes =
                Stream.of(palette.getComponents())
                    .filter(JCheckBox.class::isInstance)
                    .map(JCheckBox.class::cast)
                    .toList();
            JCheckBox showScale = checkboxes.get(0);
            JCheckBox showCompass = checkboxes.get(1);
            assertEquals(
                showLegend.getParent().getX() + showLegend.getX(), showScale.getX());
            assertEquals(showScale.getX(), showCompass.getX());
            assertFalse(showScale.isSelected());
            assertFalse(showCompass.isSelected());
            showScale.doClick(0);
            showCompass.doClick(0);
          });

      BufferedImage exported = exportResized(f);
      assertTrue(new Color(exported.getRGB(620, 22)).getRed() > 200, "Scale at upper right");
      assertTrue(new Color(exported.getRGB(20, 458)).getRed() > 200, "Legend at bottom left");
      assertTrue(new Color(exported.getRGB(610, 441)).getRed() > 200, "Compass at bottom right");

      moveResults(f, JPositionChooser.Position.TOP_LEFT);
      BufferedImage bothAtTop = exportResized(f);
      assertTrue(new Color(bothAtTop.getRGB(620, 22)).getRed() > 200, "Scale stays at upper right");
      assertTrue(new Color(bothAtTop.getRGB(20, 22)).getRed() > 200, "Legend stays at upper left");

      moveResults(f, JPositionChooser.Position.TOP_RIGHT);
      BufferedImage stacked = exportResized(f);
      assertTrue(new Color(stacked.getRGB(620, 22)).getRed() > 200, "Scale stays at upper right");
      assertTrue(new Color(stacked.getRGB(620, 70)).getRed() > 200, "Legend clears the scale");

      SwingUtilities.invokeAndWait(
          () ->
              positionChoosers((Container) f.legend.getGUI())
                  .get(4)
                  .setPosition(JPositionChooser.Position.TOP_RIGHT));
      BufferedImage allStacked = exportResized(f);
      assertTrue(new Color(allStacked.getRGB(620, 22)).getRed() > 200, "Scale at the edge");
      assertTrue(new Color(allStacked.getRGB(620, 87)).getRed() > 200, "Compass below the scale");
      assertTrue(new Color(allStacked.getRGB(620, 135)).getRed() > 200, "Legend below the compass");
      assertEquals(Color.BLACK.getRGB(), allStacked.getRGB(610, 441), "Compass left bottom right");

      f.legend.clearResults();
      BufferedImage withoutResult = exportResized(f);
      assertTrue(new Color(withoutResult.getRGB(620, 22)).getRed() > 200);
      assertTrue(new Color(withoutResult.getRGB(620, 87)).getRed() > 200);
      assertEquals(Color.BLACK.getRGB(), withoutResult.getRGB(20, 458));

      f.legend.setVisible(false);
      BufferedImage hidden = exportResized(f);
      assertEquals(Color.BLACK.getRGB(), hidden.getRGB(620, 22));
      assertEquals(Color.BLACK.getRGB(), hidden.getRGB(620, 87));
      f.assertClean();
    }
  }

  @Test
  void excludedLayersDoNotContributeResultSwatchesAndSelectionIsSaved() throws Exception {
    try (ResultsFixture f = new ResultsFixture(directory, false)) {
      f.add(30, 8, 1, 1, 0);
      f.add(20, -4, 1, 1, 0);
      f.legend.setNetwork(f.links, f.nodes, new Properties(), id -> null);
      ResultMapDecoration.Options options = new ResultMapDecoration.Options("Flows", "t", true);
      assertTrue(
          new LinkResults(f.panel, false, false, options)
              .displayVolumes("SELECT id,qty FROM results"));
      assertTrue(firstSwatchRow(paintAnnotations(f), Color.RED) >= 0);
      Properties choices = new Properties();
      String layerKey = "legend.layer." + f.links[1].getTableName();
      choices.setProperty(layerKey, "false");
      f.legend.restoreSettings(choices);
      BufferedImage filtered = paintAnnotations(f);
      assertTrue(firstSwatchRow(filtered, Color.BLUE) >= 0);
      assertEquals(-1, firstSwatchRow(filtered, Color.RED));
      assertTrue(f.links[1].isVisible(), "Legend choices must not change map layer visibility");
      Properties saved = new Properties();
      f.legend.saveSettings(saved);
      assertEquals("false", saved.getProperty(layerKey));
      f.assertClean();
    }
  }

  @Test
  void titleNetworkAndResultsHaveIndependentControlsAndRenderTogether() throws Exception {
    try (ResultsFixture f = new ResultsFixture(directory, false)) {
      f.legend.setNetwork(f.links, new NodusEsriLayer[0],
          new Properties(), id -> null);
      Properties settings = new Properties();
      settings.setProperty("legend.map.title", "Freight network");
      settings.setProperty("legend.title.position", "CENTER_TOP");
      settings.setProperty("legend.position", "UPPER_LEFT");
      settings.setProperty("legend.results.position", "BOTTOM_RIGHT");
      f.legend.restoreSettings(settings);
      Container[] palette = new Container[1];
      SwingUtilities.invokeAndWait(() -> {
        palette[0] = (Container) f.legend.getGUI();
        assertFalse(toolbarCheckboxes(palette[0]).get(2).isEnabled());
        assertFalse(positionChoosers(palette[0]).get(2).isEnabled());
      });

      f.add(30, -80, 8, 1, 0);
      ResultMapDecoration.Options options =
          new ResultMapDecoration.Options("Assigned freight", "t", true);
      assertTrue(
          new LinkResults(f.panel, false, false, options)
              .displayVolumes("SELECT id,qty FROM results"));

      SwingUtilities.invokeAndWait(() -> {
        List<JCheckBox> checkboxes = toolbarCheckboxes(palette[0]);
        final JCheckBox showTitle = checkboxes.get(0);
        final JCheckBox showLegend = checkboxes.get(1);
        JCheckBox showResults = checkboxes.get(2);
        assertTrue(showResults.isEnabled());
        assertTrue(positionChoosers(palette[0]).get(2).isEnabled());
        BufferedImage combined = paintAnnotations(f);
        assertTrue(combined.getRGB(400, 22) != 0, "Map title at top center");
        assertTrue(firstSwatchRow(combined, Color.BLUE) >= 0, "Base network symbols");
        assertTrue(firstSwatchRow(combined, Color.RED) > 400, "Negative results at bottom right");

        showResults.doClick(0);
        BufferedImage withoutResults = paintAnnotations(f);
        assertEquals(-1, firstSwatchRow(withoutResults, Color.RED));
        assertTrue(firstSwatchRow(withoutResults, Color.BLUE) >= 0);
        assertTrue(withoutResults.getRGB(400, 22) != 0);
        assertTrue(f.links[0].isDisplayResults(), "Checkbox only changes the annotation");

        showResults.doClick(0);
        showLegend.doClick(0);
        BufferedImage withoutNetwork = paintAnnotations(f);
        assertEquals(-1, firstSwatchRow(withoutNetwork, Color.BLUE));
        assertTrue(firstSwatchRow(withoutNetwork, Color.RED) > 400);
        assertTrue(withoutNetwork.getRGB(400, 22) != 0);

        showTitle.doClick(0);
        assertEquals(0, paintAnnotations(f).getRGB(400, 22));
        showTitle.doClick(0);
        showLegend.doClick(0);
        positionChoosers(palette[0]).get(0).setPosition(JPositionChooser.Position.TOP_LEFT);
        positionChoosers(palette[0]).get(2).setPosition(JPositionChooser.Position.TOP_LEFT);
        BufferedImage stacked = paintAnnotations(f);
        assertTrue(stacked.getRGB(20, 22) != 0, "Title at the common anchor");
        int networkRow = firstSwatchRow(stacked, Color.BLUE);
        int resultRow = firstSwatchRow(stacked, Color.RED);
        assertTrue(networkRow > 50);
        assertTrue(resultRow > networkRow);
        f.links[0].setDisplayResults(false);
        f.links[1].setDisplayResults(false);
        assertFalse(showResults.isEnabled());
        f.links[0].setDisplayResults(true);
        assertTrue(showResults.isEnabled());
        f.legend.clearResults();
        assertFalse(showResults.isEnabled());
        assertFalse(positionChoosers(palette[0]).get(2).isEnabled());
      });
      f.assertClean();
    }
  }

  private static List<JCheckBox> toolbarCheckboxes(Container palette) {
    return Stream.of(palette.getComponents())
        .filter(JPanel.class::isInstance)
        .map(JPanel.class::cast)
        .flatMap(panel -> Stream.of(panel.getComponents()))
        .filter(JCheckBox.class::isInstance)
        .map(JCheckBox.class::cast)
        .toList();
  }

  private static List<JPositionChooser> positionChoosers(Container palette) {
    return Stream.of(palette.getComponents())
        .filter(JPositionChooser.class::isInstance)
        .map(JPositionChooser.class::cast)
        .toList();
  }

  private static void moveResults(ResultsFixture fixture, JPositionChooser.Position position)
      throws Exception {
    SwingUtilities.invokeAndWait(
        () -> positionChoosers((Container) fixture.legend.getGUI()).get(2).setPosition(position));
  }

  private static BufferedImage exportResized(ResultsFixture fixture) throws Exception {
    byte[] bytes = new PNGImageFormatter().getImageFromMapBean(fixture.panel.map, 640, 480);
    return ImageIO.read(new ByteArrayInputStream(bytes));
  }

  @Test
  void signedLinkLegendUsesTheMapColorsAndTheSameScaleForBothSigns() throws Exception {
    try (ResultsFixture f = new ResultsFixture(directory, false)) {
      f.add(30, 80, 8, 1, 0);
      f.add(10, -80, -8, 1, 0);
      f.add(20, -40, -4, 1, 0);
      f.links[1].getStyle(f.graphic(true, 20), 0).setAltLinePaint(Color.ORANGE);
      ResultMapDecoration.Options options =
          new ResultMapDecoration.Options("Scenario 2 minus scenario 1", "tonnes", true);
      LinkResults result = new LinkResults(f.panel, false, false, options);
      assertTrue(result.displayVolumes("SELECT id,qty FROM results"));

      BufferedImage comparison = paintAnnotations(f);
      assertTrue(firstSwatchRow(comparison, Color.BLUE) >= 0);
      assertTrue(firstSwatchRow(comparison, Color.RED) > firstSwatchRow(comparison, Color.BLUE));
      assertEquals(
          firstSwatchRow(comparison, Color.RED), firstSwatchRow(comparison, Color.ORANGE));
      assertEquals(swatchThickness(comparison, Color.BLUE), swatchThickness(comparison, Color.RED));

      assertTrue(result.displayVolumes("SELECT id,qty FROM results WHERE qty < 0"));
      BufferedImage negativeOnly = paintAnnotations(f);
      assertEquals(-1, firstSwatchRow(negativeOnly, Color.BLUE));
      assertTrue(firstSwatchRow(negativeOnly, Color.RED) >= 0);
      f.assertClean();
    }
  }

  private static int firstSwatchRow(BufferedImage image, Color color) {
    for (int y = 0; y < image.getHeight(); y++) {
      if (rowContainsColor(image, color, y)) {
        return y;
      }
    }
    return -1;
  }

  private static long swatchThickness(BufferedImage image, Color color) {
    return java.util.stream.IntStream.range(0, image.getHeight())
        .filter(y -> rowContainsColor(image, color, y))
        .count();
  }

  private static boolean rowContainsColor(BufferedImage image, Color color, int y) {
    for (int x = 0; x < image.getWidth(); x++) {
      if (image.getRGB(x, y) == color.getRGB()) {
        return true;
      }
    }
    return false;
  }

  private static BufferedImage paintAnnotations(ResultsFixture fixture) {
    BufferedImage image = new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB);
    Graphics2D graphics = image.createGraphics();
    try {
      fixture.legend.renderDataForProjection(fixture.panel.map.getProjection(), graphics);
    } finally {
      graphics.dispose();
    }
    return image;
  }

  @TestFactory
  Stream<DynamicTest> quantitiesAndVehiclesReachTheCorrectObjectsAcrossLayers() {
    return Stream.of("qty", "veh")
        .flatMap(
            column ->
                examples(
                    column,
                    (f, links) -> {
                      f.add(30, 12.345, 5, 1, 0);
                      f.add(30, 2, 2, 2, 0);
                      f.add(10, -40.125, -9, 1, 0);
                      f.add(20, 0.125, 1, 1, 0);
                      f.add(50, 5000, 5000, 1, 0);
                      f.add(999, 9000, 9000, 1, 0);
                      final boolean quantities = column.equals("qty");
                      assertTrue(
                          display(f, links, false, false, "SELECT id," + column + " FROM results"));
                      assertEquals(quantities ? 14.345 : 7, f.object(links, 30).getResult(), 1e-10);
                      assertEquals(
                          quantities ? -40.125 : -9, f.object(links, 10).getResult(), 1e-10);
                      assertEquals(quantities ? 0.125 : 1, f.object(links, 20).getResult(), 1e-10);
                      assertEquals(0, f.object(links, 40).getSize());
                      assertFalse(f.graphic(links, 40).isVisible());
                      assertEquals(Color.RED, f.graphic(links, 10).getLinePaint());
                      assertTrue(f.object(links, 10).getSize() < 0);
                      assertTrue(
                          Math.abs(f.object(links, 10).getSize()) > f.object(links, 30).getSize());
                      assertFalse((links ? f.links : f.nodes)[2].isDisplayResults());
                      assertTrue(
                          display(
                              f,
                              links,
                              false,
                              false,
                              "SELECT id," + column + " FROM results WHERE id=20"));
                      assertEquals(0, f.object(links, 30).getResult());
                      assertEquals(links ? 11 : 20, f.object(links, 20).getSize());
                      assertTrue(
                          display(
                              f,
                              links,
                              false,
                              false,
                              "SELECT id," + column + " FROM results WHERE 1=0"));
                      for (int id : new int[] {10, 20, 30, 40}) {
                        assertEquals(0, f.object(links, id).getResult());
                        assertEquals(0, f.object(links, id).getSize());
                        assertFalse(f.graphic(links, id).isVisible());
                      }
                    }));
  }

  @TestFactory
  Stream<DynamicTest> zeroAndEqualSignedValuesHaveFiniteBoundedSizesAndCanReappear() {
    return Stream.of(0, 5, -5)
        .flatMap(
            value ->
                examples(
                    "equal " + value,
                    (f, links) -> {
                      f.add(30, value, value, 1, 0);
                      f.add(10, value, value, 1, 0);
                      final Links lr = new Links(f, false, false);
                      final Nodes nr = new Nodes(f, false, false);
                      final String sql = "SELECT id,qty FROM results";
                      assertTrue(links ? lr.displayVolumes(sql) : nr.readOD(sql));
                      for (int id : new int[] {10, 30}) {
                        assertEquals(value.doubleValue(), f.object(links, id).getResult());
                        assertEquals(
                            value == 0 ? 0 : Math.copySign(links ? 11 : 20, value),
                            f.object(links, id).getSize());
                      }
                      f.execute("UPDATE results SET qty=0");
                      assertTrue(links ? lr.displayVolumes(sql) : nr.readOD(sql));
                      assertFalse(f.graphic(links, 30).isVisible());
                      f.execute("UPDATE results SET qty=-7 WHERE id=30");
                      assertTrue(links ? lr.displayVolumes(sql) : nr.readOD(sql));
                      assertTrue(f.graphic(links, 30).isVisible());
                      assertEquals(Color.RED, f.graphic(links, 30).getLinePaint());
                      assertEquals(links ? -11 : -20, f.object(links, 30).getSize());
                    }));
  }

  @TestFactory
  Stream<DynamicTest> scalingRespectsTheViewLayerVisibilityAndSqlFilters() {
    return examples(
        "relative scaling and filters",
        (f, links) -> {
          f.add(30, 20, 2, 1, 0);
          f.add(10, 10, 1, 1, 0);
          f.add(40, 1000, 100, 1, 0); // Outside the view.
          f.add(50, 5000, 500, 1, 0); // Hidden layer.
          assertTrue(display(f, links, false, false, "SELECT id,qty FROM results"));
          final float globalSize = f.object(links, 30).getSize();
          assertTrue(display(f, links, true, false, "SELECT id,qty FROM results"));
          assertEquals(links ? 11 : 20, f.object(links, 30).getSize());
          assertEquals(links ? 6 : 10, f.object(links, 10).getSize());
          assertTrue(globalSize < f.object(links, 30).getSize());
          final com.bbn.openmap.layer.shape.NodusEsriLayer layer = (links ? f.links : f.nodes)[0];
          layer.applyWhereFilter("NUM=10");
          assertTrue(display(f, links, true, false, "SELECT id,qty FROM results"));
          assertFalse(f.graphic(links, 30).isVisible());
          assertEquals(links ? 11 : 20, f.object(links, 10).getSize());
          layer.applyWhereFilter("");
          assertTrue(display(f, links, true, false, "SELECT id,qty FROM results"));
          assertTrue(f.graphic(links, 30).isVisible());
        });
  }

  @TestFactory
  Stream<DynamicTest> repeatedPathLinksAccumulateQuantitiesAndRoundedUpVehicleCounts() {
    return Stream.of(false, true)
        .flatMap(
            hsql ->
                Stream.of(0, 1)
                    .map(
                        units ->
                            DynamicTest.dynamicTest(
                                "HSQLDB=" + hsql + " path units=" + units,
                                () -> {
                                  try (ResultsFixture f = new ResultsFixture(directory, hsql)) {
                                    f.add(30, 10.125, 0, 1, 0);
                                    f.add(30, 5.25, 0, 2, 0);
                                    f.add(10, 40.5, 0, 1, 0);
                                    f.add(20, -0.625, 0, 1, 0);
                                    f.add(999, 9000, 0, 1, 0);
                                    final Links lr = new Links(f, false, false);
                                    lr.units = units;
                                    assertTrue(
                                        lr.displayPath(
                                            "SELECT id,qty,grp,mode,means FROM results"));
                                    assertEquals(
                                        units == 0 ? 15.375 : 4, f.object(true, 30).getResult());
                                    assertEquals(
                                        units == 0 ? 40.5 : 5, f.object(true, 10).getResult());
                                    assertEquals(
                                        units == 0 ? -0.625 : -1, f.object(true, 20).getResult());
                                    assertTrue(
                                        f.object(true, 30).getSize()
                                            < f.object(true, 10).getSize());
                                    assertEquals(
                                        11,
                                        ((BasicStroke) f.graphic(true, 10).getStroke())
                                            .getLineWidth());
                                    assertTrue(lr.displayPath(PATH_QUERY + " WHERE id=20"));
                                    assertEquals(0, f.object(true, 30).getResult());
                                    assertEquals(-11, f.object(true, 20).getSize());
                                    f.assertClean();
                                  }
                                })));
  }

  @TestFactory
  Stream<DynamicTest> exportsRetainTwoDecimalsAndTheLayerRowOrder() {
    return examples(
        "DBF precision",
        (f, links) -> {
          f.add(30, 12.345, 2, 1, 0);
          f.add(10, -6.126, -1, 1, 0);
          f.add(20, 0.125, 1, 1, 0);
          assertTrue(display(f, links, false, true, "SELECT id,qty FROM results ORDER BY id"));
          assertEquals(12.345, f.object(links, 30).getResult());
          final String prefix = links ? "links_" : "nodes_";
          final Map<Integer, BigDecimal> exported = new LinkedHashMap<>();
          try (DBFReader reader =
              new DBFReader(directory.resolve(prefix + "a_results.dbf").toString())) {
            assertEquals(2, reader.getFieldCount());
            assertEquals(2, reader.getField(1).getDecimalCount());
            final List<Integer> ids = new ArrayList<>();
            while (reader.hasNextRecord()) {
              Object[] row = reader.nextRecord();
              int id = ((Number) row[0]).intValue();
              ids.add(id);
              exported.put(id, (BigDecimal) row[1]);
            }
            assertEquals(List.of(30, 10), ids);
          }
          assertEquals(0, new BigDecimal("12.35").compareTo(exported.get(30)));
          assertEquals(0, new BigDecimal("-6.13").compareTo(exported.get(10)));
          if (!links) {
            assertEquals(
                Math.abs(f.object(false, 30).getSize()),
                ((OMPoint) f.graphic(false, 30)).getRadius());
          }
        });
  }

  @TestFactory
  Stream<DynamicTest> queryFailuresRetainThePreviousValuesAndReleaseBusyState() {
    return examples(
        "SQL and null failures",
        (f, links) -> {
          f.add(30, 5, 1, 1, 0);
          final Links lr = new Links(f, false, false);
          final Nodes nr = new Nodes(f, false, false);
          final String sql = "SELECT id,qty FROM results";
          assertTrue(links ? lr.displayVolumes(sql) : nr.readOD(sql));
          assertFalse(
              links
                  ? lr.displayVolumes("SELECT missing FROM results")
                  : nr.readOD("SELECT missing FROM results"));
          assertEquals(5, f.object(links, 30).getResult());
          f.execute("UPDATE results SET qty=NULL");
          assertFalse(links ? lr.displayVolumes(sql) : nr.readOD(sql));
          assertEquals(5, f.object(links, 30).getResult());
          assertEquals(2, (links ? lr.errors : nr.errors).size());
          assertFalse(f.panel.busy);
        });
  }
}
