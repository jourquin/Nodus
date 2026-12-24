# Advanced property configurations

This note covers property reads from `.nodus9.properties` or `ProjectName.nodus` that are not
controlled by the GUI.

## Configuration-only properties

| Key or key family | File / lookup | Value or default | Purpose |
| --- | --- | --- | --- |
| `dbfCharset`, `<table>.dbfCharset` | Project/local | Java charset name; absent means CPG → DBF code page → UTF-8 | Explicit DBF encoding overrides shared by imports, network layers and exports. See [DBF encoding](dbf-encoding.md). |
| `import.tables` | Project file | Space-separated table names; absent means no extra tables | On project open, Nodus imports a listed DBF only if its table is missing from the project database. The reader accepts legacy `importTables` when this key is absent. |
| `openmap.layers` | Project file | Companion `.openmap` filename stem; absent means no additional map file | For example, `openmap.layers=demo` loads `demo.openmap` from the project directory. In the project file this is not a list of layer markers. |
| `mode.<id>` | Project file | Name for a transport mode; the default is its numeric ID | Labels in the network legend, assignment reference selector, statistics charts, and modal estimation and model performance setup. |
| `means.<mode-id>,<means-id>` | Project file | Name for a means within one transport mode; the default is its numeric ID | Labels in statistics charts and tables grouped by mode and means. |
| `color.mode.<id>` | Project file | Named color or color string; default is the built-in palette | Override mode colors in statistics pie charts. The reader loops through IDs 0–99. Invalid colors fall back to the existing color. |
| `<layer-table>.variableName` | Project/local | Cost-function variable identifier; default is the layer table name | Rename the layer-membership variable exposed to cost expressions; its value is zero or one depending on membership in the layer. |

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

## Developer hook

| Key | Lookup | Value / default | Behavior |
| --- | --- | --- | --- |
| `F9` | Project file first, then `.nodus9.properties` | Fully qualified Java class name. An absent or blank value disables the hook. | Pressing F9 invokes a public constructor accepting `NodusMapPanel`. |


## Legacy inputs still read but no longer written

| Legacy key | File / lookup | Value | Current replacement |
| --- | --- | --- | --- |
| `importTables` | Project file | Space-separated extra DBF table names | `import.tables` |

The modal-estimation dialog reads and saves its observed-table mapping under
`modalChoiceCalibration` only. `importTables` is present in the repository's demo
project, so its compatibility reader remains useful.

## Other properties

- The `openmap.layers` marker list, startup layers, scale/copyright settings and
  tile settings inside a companion `.openmap` file are handled by the OpenMap layer loader. The same spelling `openmap.layers` has different
  meanings in the two files.
- Bridge credential keys are generated and saved by `BridgeCredentials`; see the
  [Python and R bridge guide](../../scripts/Python_and_R_bridges.md).
- Public boolean fields such as `includeEstimationWorkflowDiagnostics` are runtime
  Groovy switches, not keys read from `.nodus9.properties` or `.nodus` files.
