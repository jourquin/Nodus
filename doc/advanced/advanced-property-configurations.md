# Advanced property configurations

This note covers settings supplied through Nodus preferences files, project files and companion
OpenMap files.

## Configuration-only properties

- `dbfCharset` and `<table>.dbfCharset` take a Java charset name in the project or local file.
  Imports, network layers, and exports use these DBF encoding overrides. Without an override, Nodus
  checks the CPG file, then the DBF code page, then falls back to UTF-8. See
  [DBF encoding](dbf-encoding.md).
- `import.tables` takes space-separated table names in the project file. On project open, Nodus
  imports a listed DBF only if its table is missing from the project database. When the key is
  absent, Nodus also accepts the legacy `importTables` key. With neither key, Nodus imports no
  extra tables.
- Set `openmap.layers` in the project file to the filename stem of a companion `.openmap` file.
  For example, `openmap.layers=demo` loads `demo.openmap` from the project directory. When the key
  is absent, Nodus loads no companion map file. See [companion OpenMap files](#companion-openmap-files).
- `mode.<id>` names a transport mode in the project file. The default is its numeric ID. These
  names appear in the network legend, assignment reference selector, statistics charts, and
  modal estimation and model performance setup.
- `means.<mode-id>,<means-id>` names a means within a transport mode in the project file.
  The default is its numeric ID. These names appear in statistics charts and tables grouped
  by mode and means.
- `color.mode.<id>` takes a named color or color string in the project file and overrides the
  mode color in statistics pie charts. Nodus reads IDs 0–99. The default is the built-in palette,
  and invalid colors fall back to the existing color.
- `<layer-table>.variableName` takes a cost-function variable identifier in the project or local
  file. The default is the layer table name. The variable is one for members of the layer and
  zero otherwise.

These key families are configuration inputs without a built-in property writer.
The demo project illustrates optional mode names.

Examples of syntax are:

```properties
import.tables=od_road od_rail
openmap.layers=demo
mode.1=Road
mode.2=IWW
means.2,4=CEMT IV
color.mode.1=red
road_links.variableName=RoadNetwork
```

`means.2,4` names means 4 within mode 2. With the example above, a mode-and-means chart displays
**IWW, CEMT IV**. The Services editor shows these names in its shortest-path dropdowns, and the
Node Rules editor shows them in the rule list and the incoming and outgoing selectors. Blank names
are treated as absent. Selection, routing, and saved node rules use the numeric IDs. The Node Rules
editor retains special selections such as **Any mode**.

## Companion OpenMap files

In `ProjectName.nodus`, use `openmap.layers=background` to select `background.openmap` in the
project directory. In `background.openmap`, `openmap.layers` lists the layer markers, and
`openmap.startUpLayers` lists the markers that should initially be visible. A marker prefixes the
class and all options for that layer. Paths starting with `./` resolve from the project directory.

```properties
openmap.layers=boundaries tiles
openmap.startUpLayers=boundaries

boundaries.class=com.bbn.openmap.layer.shape.FastEsriLayer
boundaries.prettyName=Project boundaries
boundaries.shp=./boundaries.shp

tiles.class=com.bbn.openmap.layer.image.NodusMapTileLayer
tiles.prettyName=Local tiles
tiles.rootDir=./tiles
tiles.fileExt=png
tiles.mapTileTransform=com.bbn.openmap.dataAccess.mapTile.OSMMapTileCoordinateTransform
```

Nodus saves background layer visibility and supported display options, such as tile transparency,
WMS layer selection and Google map type, under `openmap.layer.<marker>.` in `ProjectName.nodus.local`.
Saved display settings take precedence for the same marker on later openings. Each layer's options
stay scoped to that layer. Use `ProjectName.nodus` for project-wide settings such as the database URL.

### WMS and tile server approvals

The network and local map layers can load while Nodus waits for permission to contact a WMS or tile
server. Nodus asks when you switch on a tile layer backed by an unapproved server. WMS layers
ask when they first need to contact an unapproved server. Choose
**Allow and remember for this project** to reuse the approval when you reopen the same project.
Choose **Allow for this opening** for a one-time approval, or **Skip server** to leave that source
inactive. Hidden layers can stay offline until you show them.

Approval covers one HTTP or HTTPS origin, identified by scheme, hostname, and port. A redirect or a
WMS capabilities document that names a different origin requires separate approval before Nodus
contacts it. Internal servers work with the same approval. Tile directories and supporting files
such as texture patterns and empty-tile shapefiles can be supplied as local paths.

Open **Nodus Preferences** and click **Map server approvals…** to see remembered servers and
their projects. Select a row and click **Revoke approval** to remove that server's approval for
the selected project. The change takes effect the next time you open the project.

Nodus saves these approvals on this computer in `.nodus9.properties`. A moved or renamed project
asks again.

Nodus preapproves the Belgian WMS when you show that layer in the installed demo and the
shipped files still match the installer manifest. This approval has no entry in **Map server
approvals…**. Changed or relocated demo projects, tile servers, and WMS requests redirected to
another origin follow the usual approval rules.

Nodus limits each tile response to 4 MiB, each WMS map image response to 32 MiB, and each WMS
capabilities document to 8 MiB. Before decoding, Nodus checks that a tile is at most 2,048 pixels
on each side and a WMS image is at most 8,192 pixels on each side and 16,777,216 pixels overall.
If a response exceeds a limit, Nodus names the affected layer and leaves the local network usable.

### Supported layer classes and components

Use the fully qualified name formed by joining the package and class name in this table for
`<marker>.class`.

| Layer type | Package | Classes |
| --- | --- | --- |
| Shapefile | `com.bbn.openmap.layer.shape` | `ShapeLayer`, `BufferedShapeLayer`, `EsriLayer`, `FastEsriLayer`, `NodusEsriLayer` |
| Tiles | `com.bbn.openmap.layer.image` | `MapTileLayer`, `NodusMapTileLayer`, `NodusGoogleTileLayer` |
| WMS | `com.bbn.openmap.layer.image` | `WMSLayer`, `NodusWMSLayer` |

Nodus translates recognized legacy names to their current counterparts, including the tile and WMS
names in the [demo project](https://github.com/jourquin/Nodus/blob/master/demo/demo.openmap). Legacy scale and compass layers contribute
their supported settings to the Legend layer.

Nodus checks class-based options such as coordinate transforms, tile factories, tile handlers,
and render and projection policies separately. If a layer class is unsupported, Nodus skips that
layer. If a component option is unsupported, Nodus ignores the option and uses the layer's
applicable default. Both cases produce a warning that identifies the layer or option.

The exact lists are maintained in
[`ProjectOpenMapLayers.java`](https://github.com/jourquin/Nodus/blob/master/src/edu/uclouvain/core/nodus/project/ProjectOpenMapLayers.java)
under `LAYER_CLASSES`, `COMPONENT_CLASSES`, `POLICIES`, and `TILE_FACTORIES`.

### Updating an older tile configuration

Use a tile directory or a server URL for `<marker>.rootDir`. If a project previously used a tile
JAR, unpack its image tiles into a directory. Move the supported settings you need from `tiles.omp`
into the companion `.openmap` file under the layer's marker, for example `<marker>.fileExt` or
`<marker>.mapTileTransform`. The tile root supplies images. The companion file supplies configuration.

Nodus chooses the tile cache location. For Nodus tile layers, `<marker>.cacheDirName` can specify a
simple cache directory name. Use letters, digits, underscores, hyphens, and optional periods after
the first character. Nodus ignores `<marker>.localCacheRootDir` in project tile options.

### Enabling an installed custom layer

An installed custom layer must be on the application classpath, extend `com.bbn.openmap.Layer`, and
provide a public no-argument constructor. The standard Nodus launchers include JARs in the
installation's `lib/` directory.

Append `-Dnodus.openmap.layerClasses=com.example.MyLayer,com.example.OtherLayer` to the existing
`JVMARGS` assignment in the installation's `jvmargs.sh` on macOS and Linux or `jvmargs.bat` on
Windows. Replace the sample names with the exact class names and restart Nodus. Set the relevant
`<marker>.class` to one of those names in the companion file.

Use this option only for layer code you trust. It enables the specified classes for projects opened
by that Nodus launch, including projects opened with **Open without scripts and plugins**. The
built-in checks on OpenMap component options still apply.

## Developer hook

F9 is available when Nodus runs from a compiled-classes directory, such as an Eclipse build.
For each project, add an entry to `.nodus9.properties` in your home directory. Prefix the
project file's full, resolved path with `F9.` and use the fully qualified Java class name
as the value.

```properties
# macOS or Linux
F9./Users/alex/Projects/Example\ Network.nodus=com.example.NetworkDebugHook

# Windows
F9.C\:\\Users\\alex\\Projects\\Example\ Network.nodus=com.example.NetworkDebugHook
```

In a Java properties key, escape spaces, colons, and equals signs with a backslash and write literal
backslashes as `\\`. Use the resolved path if the project is opened through a symbolic
link. Pressing F9 reads the current mapping and invokes a public constructor accepting
`NodusMapPanel` on a class available to the application. Remove the entry or leave its
value blank to disable the hook for that project. Move the entry to the new path if you
move the project file. To reuse an older `F9` setting from a project file or a global
preference, copy its class name into a per-project entry. The standalone JAR has F9 disabled.

## Legacy inputs still read but no longer written

| Legacy key | File / lookup | Value | Current replacement |
| --- | --- | --- | --- |
| `importTables` | Project file | Space-separated extra DBF table names | `import.tables` |

The modal-estimation dialog reads and saves its observed-table mapping under
`modalChoiceCalibration` only. `importTables` is present in the repository's demo
project, so its compatibility reader remains useful.

## Other properties

- Bridge credential keys are generated and saved by `BridgeCredentials`; see the
  [Python and R bridge guide](https://github.com/jourquin/Nodus/blob/master/scripts/Python_and_R_bridges.md).
- Public boolean fields such as `includeEstimationWorkflowDiagnostics` are runtime
  Groovy switches, not keys read from `.nodus9.properties` or `.nodus` files.
