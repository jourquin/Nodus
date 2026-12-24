/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.bbn.openmap.Layer;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.dataAccess.shape.EsriPolyline;
import com.bbn.openmap.dataAccess.shape.EsriPolylineList;
import com.bbn.openmap.layer.legend.LegendLayer.ExportSettings;
import com.bbn.openmap.layer.legend.ResultMapDecoration.Position;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.proj.Mercator;
import com.bbn.openmap.proj.coords.LatLonPoint;
import edu.uclouvain.core.nodus.compute.real.RealLink;
import edu.uclouvain.core.nodus.mappanel.exporters.GrassProjectWriter.Style;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportGeometry.Type;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.ExportProgress;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.ExportStatus;
import edu.uclouvain.core.nodus.mappanel.exporters.MapExportSupport.Extent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

class GrassProjectExporterTest {
  @TempDir Path directory;

  @Test
  void writesPortableWorkspaceWithFiltersAndNativeDecorations() throws Exception {
    GrassProjectWriter writer = new GrassProjectWriter("Network",
        new Extent(1, 2, 3, 4, 3857));
    writer.addVector("Roads", "roads", false, Type.LINE, "style", "visible", "width",
        "diameter", Map.of(new Style(Color.RED, Color.RED, false), 0));
    writer.addDecorations(new ExportSettings("Results & paths", Position.CENTER_TOP, true,
        Position.UPPER_RIGHT));
    writer.addBackground(Color.LIGHT_GRAY);
    Path file = directory.resolve("workspace.gxw");
    writer.write(file);
    Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(file.toFile()).getDocumentElement();
    assertEquals("gxw", root.getTagName());
    assertEquals(0, root.getElementsByTagName("session").getLength());
    Element layer = (Element) root.getElementsByTagName("layer").item(0);
    assertEquals("0", layer.getAttribute("checked"));
    assertEquals("roads@PERMANENT", parameter(layer, "map"));
    assertEquals("visible = 1 AND style = 0", parameter(layer, "where"));
    assertEquals("width", parameter(layer, "width_column"));
    Element title = (Element) root.getElementsByTagName("overlay").item(1);
    assertEquals("d.text", title.getAttribute("name"));
    assertEquals("Results & paths", parameter(title, "text"));
    assertEquals("50,97", parameter(title, "at"));
    Element background = (Element) root.getElementsByTagName("layer").item(1);
    assertEquals("d.background color=192:192:192", background.getAttribute("name"));

    Path localFile = directory.resolve("local.gxw");
    writer.writeLocal(localFile, directory.resolve("nodus_demo"));
    Element localRoot = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(localFile.toFile()).getDocumentElement();
    Element session = (Element) localRoot.getElementsByTagName("session").item(0);
    assertEquals(directory.toAbsolutePath().normalize().toString(),
        session.getElementsByTagName("database").item(0).getTextContent());
    assertEquals("nodus_demo", session.getElementsByTagName("location").item(0).getTextContent());
    assertEquals("PERMANENT", session.getElementsByTagName("mapset").item(0).getTextContent());
  }

  @Test
  void launcherPassesTheExtractedProjectAndWorkspaceAsSeparateArguments() throws Exception {
    assumeTrue(Files.isExecutable(Path.of("/bin/bash")));
    Path project = Files.createDirectory(directory.resolve("map with spaces & 'quote'"));
    Files.createDirectory(project.resolve("PERMANENT"));
    Files.writeString(project.resolve("workspace-portable.gxw"), "<gxw/>");
    List<Path> launchers = GrassProjectLauncher.write(project);
    Path command = directory.resolve("fake grass");
    Files.writeString(command, "#!/bin/bash\nprintf '%s\\n' \"$@\"\n");
    Files.setPosixFilePermissions(command, PosixFilePermissions.fromString("rwx------"));
    for (Path launcher : launchers) {
      ProcessBuilder builder = new ProcessBuilder("/bin/bash", launcher.toString());
      builder.environment().put("GRASS_EXECUTABLE", command.toString());
      Process process = builder.start();
      List<String> arguments;
      try (var reader = process.inputReader()) {
        arguments = reader.lines().toList();
      }
      assertEquals(0, process.waitFor());
      Path actualProject = project.toRealPath();
      assertEquals(List.of(actualProject.resolve("PERMANENT").toString(), "--exec", "g.gui", "-f",
          "workspace=" + actualProject.resolve("workspace-portable.gxw")), arguments);
    }
    assertTrue(Files.isRegularFile(project.resolve(GrassProjectLauncher.WINDOWS_FILE_NAME)));
  }

  @Test
  void linuxLauncherFindsAUnixVersionedGrassCommand() throws Exception {
    assumeTrue(Files.isExecutable(Path.of("/bin/bash")));
    assumeTrue(Files.isExecutable(Path.of("/usr/bin/dirname")));
    Path project = Files.createDirectory(directory.resolve("moved project"));
    final Path mapset = Files.createDirectory(project.resolve("PERMANENT"));
    Path workspace = project.resolve("workspace-portable.gxw");
    Files.writeString(workspace, "<gxw/>");
    GrassProjectLauncher.write(project);
    Path bin = Files.createDirectory(directory.resolve("test bin"));
    Files.createSymbolicLink(bin.resolve("dirname"), Path.of("/usr/bin/dirname"));
    Path uname = bin.resolve("uname");
    Files.writeString(uname, "#!/bin/bash\necho Linux\n");
    Path grass = bin.resolve("grass85");
    Files.writeString(grass, "#!/bin/bash\nprintf '%s\\n' \"$@\"\n");
    for (Path command : List.of(uname, grass)) {
      Files.setPosixFilePermissions(command, PosixFilePermissions.fromString("rwx------"));
    }
    ProcessBuilder builder = new ProcessBuilder("/bin/bash",
        project.resolve(GrassProjectLauncher.LINUX_FILE_NAME).toString());
    builder.environment().remove("GRASS_EXECUTABLE");
    builder.environment().put("PATH", bin.toString());
    Process process = builder.start();
    List<String> arguments;
    try (var reader = process.inputReader()) {
      arguments = reader.lines().toList();
    }
    assertEquals(0, process.waitFor());
    assertEquals(List.of(mapset.toRealPath().toString(), "--exec", "g.gui", "-f",
        "workspace=" + workspace.toRealPath()), arguments);
  }

  @Test
  @EnabledOnOs(OS.WINDOWS)
  void windowsLauncherUsesTheExtractedMapsetAndWorkspace() throws Exception {
    Path project = Files.createDirectory(directory.resolve("map with spaces"));
    Path mapset = Files.createDirectory(project.resolve("PERMANENT"));
    Files.writeString(mapset.resolve("DEFAULT_WIND"), "");
    Path workspace = project.resolve("workspace-portable.gxw");
    Files.writeString(workspace, "<gxw/>");
    GrassProjectLauncher.write(project);
    Path command = directory.resolve("fake grass.bat");
    Files.writeString(command, "@echo off\r\necho \"%~1\"\r\necho \"%~2\"\r\necho \"%~3\"\r\n"
        + "echo \"%~4\"\r\necho \"%~5\"\r\n");
    ProcessBuilder builder = new ProcessBuilder(
        project.resolve(GrassProjectLauncher.WINDOWS_FILE_NAME).toString());
    builder.environment().put("GRASS_EXECUTABLE", command.toString());
    builder.redirectErrorStream(true);
    Process process = builder.start();
    process.getOutputStream().close();
    List<String> arguments;
    try (var reader = process.inputReader()) {
      arguments = reader.lines().map(line -> line.replace("\"", "")).toList();
    }
    assertEquals(0, process.waitFor());
    assertEquals(List.of(mapset.toString(), "--exec", "g.gui", "-f",
        "workspace=" + workspace), arguments);
  }

  @Test
  void exportsNativeProjectWithOriginalAttributesAndResultsWhenGrassIsInstalled() throws Exception {
    Path executable = GrassCommand.findExecutable();
    assumeTrue(executable != null, "GRASS GIS is not installed");
    EsriPolylineList lines = new EsriPolylineList();
    lines.add(link(4, -125.75, true));
    lines.add(link(5, 0, false));
    DbfTableModel dbf = new DbfTableModel(2);
    dbf.setColumnName(0, "NUM");
    dbf.setType(0, DbfTableModel.TYPE_NUMERIC);
    dbf.setColumnName(1, "NAME");
    dbf.setType(1, DbfTableModel.TYPE_CHARACTER);
    dbf.addRecord(List.of(10, "Road & rail"));
    dbf.addRecord(List.of(11, "Filtered"));
    NodusEsriLayer roads = new NodusEsriLayer() {
      @Override
      public synchronized EsriGraphicList getEsriGraphicList() {
        return lines;
      }

      @Override
      public DbfTableModel getModel() {
        return dbf;
      }

      @Override
      public boolean isDisplayResults() {
        return true;
      }
    };
    roads.setName("Roads");
    roads.setVisible(true);
    BufferedImage image = new BufferedImage(80, 60, BufferedImage.TYPE_INT_ARGB);
    image.setRGB(1, 1, Color.BLACK.getRGB());
    Mercator projection = new Mercator(new LatLonPoint.Double(50, 5), 1000000, 800, 600);
    Path zipPath = directory.resolve("view.zip");
    // An earlier extracted project must not be used by the new workspace.
    Files.createDirectory(directory.resolve("nodus_example"));
    List<ExportStatus> updates = new ArrayList<>();
    GrassProjectExporter.export(zipPath, "Example", new Layer[] {roads}, projection,
        Color.WHITE, image, executable, new ExportProgress(1, updates::add));
    assertEquals(List.of(0, 1, 1, 2, 3), updates.stream().map(ExportStatus::completed).toList());
    assertTrue(updates.get(1).message().contains("Roads"));
    assertTrue(updates.get(2).message().contains(MapExportSupport.text(
        "Export_GRASS_progress_import", "Importing into GRASS")));
    try (var archive = org.apache.commons.compress.archivers.zip.ZipFile.builder()
        .setPath(zipPath).get()) {
      for (String file : List.of(GrassProjectLauncher.MACOS_FILE_NAME,
          GrassProjectLauncher.LINUX_FILE_NAME)) {
        var launcher = archive.getEntry("nodus_example_2/" + file);
        assertNotNull(launcher);
        assertEquals(0755, launcher.getUnixMode() & 0777);
      }
      assertNotNull(archive.getEntry("nodus_example_2/" + GrassProjectLauncher.WINDOWS_FILE_NAME));
    }
    Path otherDatabase = Files.createDirectory(directory.resolve("new_database"));
    try (ZipFile zip = new ZipFile(zipPath.toFile())) {
      assertNotNull(zip.getEntry("nodus_example_2/PERMANENT/sqlite/sqlite.db"));
      assertNotNull(zip.getEntry("nodus_example_2/workspace.gxw"));
      assertNotNull(zip.getEntry("nodus_example_2/workspace-portable.gxw"));
      assertNotNull(zip.getEntry("nodus_example_2/nodus-decorations.png"));
      var entries = zip.entries();
      while (entries.hasMoreElements()) {
        var entry = entries.nextElement();
        Path output = otherDatabase.resolve(entry.getName());
        Files.createDirectories(output.getParent());
        try (var input = zip.getInputStream(entry)) {
          Files.copy(input, output);
        }
      }
    }
    Element localWorkspace = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(otherDatabase.resolve("nodus_example_2/workspace.gxw").toFile())
        .getDocumentElement();
    assertEquals("nodus_example_2",
        localWorkspace.getElementsByTagName("location").item(0).getTextContent());
    Element portableWorkspace = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(otherDatabase.resolve("nodus_example_2/workspace-portable.gxw").toFile())
        .getDocumentElement();
    assertEquals(0, portableWorkspace.getElementsByTagName("session").getLength());
    // Query the unpacked attribute table with GRASS itself, using a fresh GIS database path.
    Path session = Files.createDirectory(directory.resolve("session"));
    GrassCommand grass = new GrassCommand(executable, session);
    grass.run(otherDatabase.resolve("nodus_example_2/PERMANENT").toString(), "--exec",
        "v.db.select", "map=layer1_roads", "columns=NUM,NAME,result,nodus_size_px,nodus_visible",
        "--quiet");
    String data = Files.readString(session.resolve("grass.log"));
    assertTrue(data.contains("10|Road & rail|-125.75|4.5|1"), data);
    assertTrue(data.contains("11|Filtered|0|4.5|0"), data);
  }

  private static String parameter(Element element, String name) {
    var parameters = element.getElementsByTagName("parameter");
    for (int i = 0; i < parameters.getLength(); i++) {
      Element parameter = (Element) parameters.item(i);
      if (name.equals(parameter.getAttribute("name"))) {
        return parameter.getTextContent();
      }
    }
    throw new AssertionError("Missing parameter " + name);
  }

  private static EsriPolyline link(double longitude, double value, boolean visible) {
    EsriPolyline link = new EsriPolyline(new double[] {50, longitude, 50.2, longitude + 0.1},
        OMGraphic.DECIMAL_DEGREES, OMGraphic.LINETYPE_STRAIGHT);
    link.setVisible(visible);
    link.setLinePaint(Color.RED);
    link.setStroke(new BasicStroke(4.5f));
    RealLink result = new RealLink();
    result.setResult(value);
    result.setSize(4.5f);
    link.putAttribute(0, result);
    return link;
  }
}
