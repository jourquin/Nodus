# Saving and exporting maps in Nodus

Nodus 9.2 can save the current map and visible results for use in GIS, a web
browser or a vector graphics editor. Set the current map extent, layer
visibility, rendering styles, results and Legend layer before saving or
exporting.

## Choose a format

| Menu | File format | Use |
| --- | --- | --- |
| File > Save view as... > GIF, JPEG or PNG | Raster image | A static picture of the map |
| File > Save view as... > SVG | `.svg` | Editable vector illustration for publications |
| File > Save view as... > EPS | `.eps` | Encapsulated PostScript illustration for publications |
| File > Print > Save PDF | `.pdf` | Page-formatted map for printing and publication |
| File > Export view as... > QGIS project | `.qgz` | Editable GIS project |
| File > Export view as... > Google Earth | `.kmz` | Geographic visualization in Google Earth |
| File > Export view as... > GRASS GIS project | `.zip` | Native GRASS project with a graphical workspace |
| File > Export view as... > Leaflet HTML map | `.html` | Interactive map shared as one HTML file |

Choose the destination file when prompted. The geographic exporters write a
snapshot of the map's layer data and currently displayed results. The exported
files contain their geographic features and attributes, so they can be opened
independently of the Nodus project files and database. These formats do not
provide the full Nodus assignment model, scenarios, cost functions or OD tables.

The geographic exporters may report layers or rendering settings that could not
be transferred. Read that list after the export. Some rendering features differ
between applications.

## QGIS

Open the exported `.qgz` file in QGIS. Geographic vector data are stored as
GeoJSON attachments inside the compressed project. The project includes the
layer order, styles, visibility, labels, feature filters and displayed numeric
results. Decorations are reproduced from the rendered Nodus legends and
annotations. A print layout named **Nodus map view** is included when decorations
are exported.

Compatible online XYZ and WMS backgrounds retain their server URLs. They require
access to those servers. Mercator and geographic map views are supported;
other projections are exported in WGS 84 and reported.

## Google Earth

Open the `.kmz` file in Google Earth. It contains KML geometry, attributes,
result values and screen overlays for the map decorations. Google Earth supplies
its own background imagery. Dashed lines and line casing styles may be
simplified. The exporter reports affected visible layers.

## GRASS GIS

GRASS GIS must be installed on the computer running the exporter. Nodus tries to
locate the GRASS command-line launcher. If needed, select it when prompted or
set the `GRASS_EXECUTABLE` environment variable to its path.

The ZIP includes a native GRASS project, its `PERMANENT` mapset, vector maps and
attribute tables, and an associated workspace. Unzip it and keep the extracted
project folder together. On the destination computer, install GRASS and open the
appropriate launcher in that folder:

- macOS: double-click `Open in GRASS.command`.
- Windows: double-click `Open in GRASS.bat`.
- Linux: run `bash "Open in GRASS.sh"` in the extracted folder.

These launchers select the mapset and `workspace-portable.gxw`, including when the
folder has been moved. A direct double-click on a workspace may start GRASS in a
different project. To open a workspace manually, select the extracted project's
`PERMANENT` mapset in GRASS, then use **File > Workspace > Open** with
`workspace-portable.gxw`. The path-specific `workspace.gxw` is intended for the
original extraction location beside the ZIP.

GRASS uses native vector drawing and label commands. Some line styling and
opacity options are simplified. Online backgrounds are omitted. If map
decorations were present, the folder includes `nodus-decorations.png`, preserving
their original appearance; the workspace also reproduces supported decorations.
The ZIP contains a README with the opening instructions.

## Leaflet

Open the exported HTML in a modern web browser. It embeds Leaflet's JavaScript
and CSS, geographic vector data, attributes, displayed numeric results and
map decorations.

The browser provides zooming, panning, layer selection and clickable features
with attribute popups. Individual features hidden by Nodus's current rendering
or filtering settings are omitted. A compatible online XYZ or WMS layer needs
Internet access. The embedded geographic data and interaction can work offline
without installing Nodus, Leaflet or a GIS.

## SVG and raster images

Use **File > Save view as... > SVG** to save an editable drawing of the current map.
The SVG retains the projected view and visible layer order. Vector drawing
operations preserve geometry, line weights, dash patterns, symbols and text.
Layer groups can be edited independently in Inkscape. Raster basemap imagery is
embedded when it is present in the view. The SVG is a graphic for publication;
for geographic attributes and coordinates, use one of the GIS or HTML formats.

GIF, JPEG and PNG are static images. They are useful for sharing the rendered
map when editable vector graphics are unnecessary.

Use **File > Save view as... > EPS** to save the visible map as an Encapsulated
PostScript illustration without added margins. Apache XML Graphics Commons
preserves opaque vector graphics and selectively rasterizes regions requiring
transparency.

## Printing and PDF

Use **File > Print** to open the print preview of the current map. Choose the
paper size, orientation and margins in millimeters. The map is fitted inside the
margins with its aspect ratio preserved. Reduce **Map size (% of fit)** to leave
more space on the page, and use **Center map** to center it within the margins.
The dotted guides in the preview indicate the printable area. Press Escape or
click **Close** to dismiss the preview.

Click **Print** to select a printer, or **Save PDF** to produce a PDF directly,
even on a computer without a printer. The preview and both output options use
the same captured map drawing and page layout. Network geometry and annotations
are vector graphics, while raster basemap imagery is embedded as images. Text is
drawn as vector glyph outlines to preserve its appearance across output devices.
The visible title, legends, compass and scale bar are included.

## Legends and results

Open the Legend layer properties to choose a title, network symbol legend,
result legends, scale bar and compass. Position and visibility are controlled
independently. Show the desired assignment results before export. The GIS and
Leaflet exports include the currently displayed numeric result values where
supported, along with styling information.

For SQL table exchange, the SQL console supports CSV, DBF, XLS/XLSX, ODS and
Parquet. Use that workflow to exchange full database tables or assignment tables
independently of the map.
