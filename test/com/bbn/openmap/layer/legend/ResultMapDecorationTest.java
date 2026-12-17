/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer.legend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import edu.uclouvain.core.nodus.compute.results.LinkResults;
import edu.uclouvain.core.nodus.compute.results.ResultsFixture;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

@Tag("integration")
@ResourceLock("JDBCUtils")
@Timeout(20)
class ResultMapDecorationTest {
  @TempDir Path directory;

  @Test
  void legendSamplesTrackTheSignedExtremesInTheCurrentViewport() throws Exception {
    try (ResultsFixture f = new ResultsFixture(directory, false)) {
      f.add(10, 2, 1, 1, 0);
      f.add(30, 8, 1, 1, 0);
      f.add(20, -4, 1, 1, 0);
      f.add(40, 100, 1, 1, 0);
      var panel = f.project().getNodusMapPanel();
      var links = f.project().getLinkLayers();
      ResultMapDecoration.Options options = new ResultMapDecoration.Options("Flows", "t", true);
      assertTrue(
          new LinkResults(panel, false, false, options)
              .displayVolumes("SELECT id,qty FROM results"));
      ResultMapDecoration decoration =
          new ResultMapDecoration(options, "t", true, links, 100, 10, false);
      var overview =
          decoration.sampleRows(List.of(links[0], links[1]), panel.getMapBean().getProjection());
      assertEquals(
          List.of("+2", "+5", "+8"),
          overview.get(0).samples().stream().map(ResultMapDecoration.Sample::label).toList());
      assertEquals(
          List.of("−4"),
          overview.get(1).samples().stream().map(ResultMapDecoration.Sample::label).toList());

      var close = new Mercator(new LatLonPoint.Double(0, 0.12), 50000, 800, 600);
      var closeSamples = decoration.sampleRows(List.of(links[0], links[1]), close);
      assertEquals(
          List.of("2"),
          closeSamples.get(0).samples().stream().map(ResultMapDecoration.Sample::label).toList());
      assertEquals(1, closeSamples.size());
      assertEquals(
          overview.get(0).samples().get(0).size(), closeSamples.get(0).samples().get(0).size());

      var elsewhere = new Mercator(new LatLonPoint.Double(0, 120), 10000000, 800, 600);
      assertEquals(
          "100",
          decoration.sampleRows(List.of(links[1]), elsewhere).get(0).samples().get(0).label());
      f.assertClean();
    }
  }
}
