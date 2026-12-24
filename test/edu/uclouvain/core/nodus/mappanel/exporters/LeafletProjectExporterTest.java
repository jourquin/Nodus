/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.Layer;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.dataAccess.shape.EsriPolyline;
import com.bbn.openmap.dataAccess.shape.EsriPolylineList;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import edu.uclouvain.core.nodus.compute.real.RealLink;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LeafletProjectExporterTest {
  @TempDir Path directory;

  @Test
  void embedsMapResultsAndDecorationsAndHonorsFilters() throws Exception {
    EsriPolylineList lines = new EsriPolylineList();
    lines.add(link(true));
    lines.add(link(false));
    DbfTableModel model = new DbfTableModel(1);
    model.setColumnName(0, "NAME");
    model.setType(0, DbfTableModel.TYPE_CHARACTER);
    model.addRecord(List.of("Route </script>"));
    model.addRecord(List.of("Filtered feature"));
    NodusEsriLayer layer = new NodusEsriLayer() {
      @Override
      public synchronized EsriGraphicList getEsriGraphicList() {
        return lines;
      }

      @Override
      public DbfTableModel getModel() {
        return model;
      }

      @Override
      public boolean isDisplayResults() {
        return true;
      }
    };
    layer.setName("Roads");
    layer.setVisible(true);
    Path file = directory.resolve("view.html");
    assertTrue(LeafletProjectExporter.export(file, "Network", new Layer[] {layer},
        new Mercator(new LatLonPoint.Double(50, 5), 1000000, 800, 600), Color.WHITE,
        new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB),
        MapExportSupport.ExportProgress.silent(1)).isEmpty());
    String html = Files.readString(file);
    assertTrue(html.contains("Leaflet 2.0.0"));
    assertTrue(html.contains("data:image\\/png;base64,"));
    assertTrue(html.contains("\"result\":-125.75"));
    assertTrue(html.contains("\"weight\":4.5"));
    assertTrue(html.contains("\"dashArray\":\"3.0 2.0\""));
    assertTrue(html.contains("Route \\u003c\\/script>"));
    assertFalse(html.contains("Filtered feature"));
    assertFalse(html.contains("Route </script>"));
    assertEquals(2, html.split("</script>", -1).length - 1);
    assertFalse(lines.get(1).isVisible());
  }

  private static EsriPolyline link(boolean visible) {
    EsriPolyline link = new EsriPolyline(new double[] {50, 4, 51, 5},
        OMGraphic.DECIMAL_DEGREES, OMGraphic.LINETYPE_STRAIGHT);
    link.setVisible(visible);
    link.setLinePaint(Color.RED);
    link.setStroke(new BasicStroke(4.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10,
        new float[] {3, 2}, 0));
    RealLink result = new RealLink();
    result.setResult(-125.75);
    result.setSize(-4.5f);
    link.putAttribute(0, result);
    return link;
  }
}
