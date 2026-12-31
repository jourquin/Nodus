# Nodus: advanced use and development

This guide is for advanced users and developers who configure Nodus or work on its code.
For an overview of the software, installation and build instructions, and platform-specific tips,
see the [main README](README.md).

For file-based settings, see the [advanced property configurations](https://github.com/jourquin/Nodus/blob/master/doc/advanced/advanced-property-configurations.md)
and [DBF text encoding](https://github.com/jourquin/Nodus/blob/master/doc/advanced/dbf-encoding.md).

- [Memory allocation and JVM options](#memory-allocation-and-jvm-arguments)
- [Application and project settings in NodusC.java](#application-and-project-settings)
- [Companion OpenMap layers](#companion-openmap-layers)
- [Local database servers and external JDBC connections](#local-database-servers-and-external-jdbc-connections)
- [Assignment information dialogs](#assignment-information-dialogs)
- [Assignment runtime audit](#assignment-runtime-audit)
- [Tests and continuous integration](#tests-and-continuous-integration)
- [Code quality tools](#code-quality-tools)

## Memory allocation and JVM arguments

Since version 9.2, Nodus uses the JVM's adaptive heap management. On a 64-bit JVM, the default launch option
is `-XX:MaxRAMPercentage=45.0`. Java chooses the initial heap size and calculates its maximum
at startup from the available RAM. For example, a 64 GiB computer has a maximum heap of about
28.8 GiB. The heap can grow or shrink during use, and increasing its maximum requires restarting
Nodus. On a 32-bit JVM the automatic maximum remains capped at approximately 1.4 GiB.

In **Global Preferences**, under **Performance**, select automatic sizing or enter a custom
maximum in MiB. The setting is saved in `jvmargs.sh` or `jvmargs.bat` in the installation directory.
Changing it replaces the previous heap sizing options and retains other JVM arguments. Restart Nodus
to apply the change. To configure manually, use `-Xmx` (for example, `-Xmx30g`) for a fixed maximum,
and optionally `-Xms` to set the initial heap.

At launch, Nodus migrates recognized former default heap pairs (including `-Xmx6144m -Xms2048m`)
to automatic sizing. Other custom heap settings and JVM arguments are preserved. A standalone
fixed maximum on a small computer may have been chosen manually, so it remains available for
explicit migration in Global Preferences. Nodus retains the original arguments file as `.bak`.
Scripts containing customized executable logic or additional argument files must be edited manually.

When retained heap usage stays above 90% through repeated garbage collections for at least five
seconds, Nodus displays a memory warning. It offers to increase the next launch's maximum when
enough RAM is available. Java heap exhaustion also offers this option when possible. A higher heap
limit leaves less memory for the operating system, database engines and other programs.

Since Nodus 8.4, the file also selects JVM options dynamically according to the Java version.
Since Nodus 9.0, these include `--illegal-access=deny` for Java 9–16 and
`--enable-native-access=ALL-UNNAMED` for Java 24 or later. The latter enables native access
for classpath libraries used by Nodus. On Java 24 or later, the `sun.misc.Unsafe` warning
policy is also set explicitly for compatibility with libraries that still use deprecated
memory-access methods.

Older releases could save `--illegal-access` permanently in a single-line `JVMARGS`
assignment. `SetJVMArgs` now upgrades these legacy files automatically, preserving custom
heap sizes and other arguments and saving the original as `jvmargs.sh.bak` or
`jvmargs.bat.bak`. The replacement selects its flags at each launch, so Java 17 and
later (including Java 27) receive no `--illegal-access` option. Custom multiline
scripts and single-line assignments containing shell commands or variable expansion are
left intact. In those files, manually remove any obsolete option that is applied unconditionally.

`SetJVMArgs` also adds a macOS-only
`--add-exports=java.desktop/com.apple.eawt=ALL-UNNAMED` option to generated
`jvmargs.sh` files to support full-screen mode in Groovy's native console. It upgrades the
previous generated shell format automatically, preserving custom JVM arguments
and the original backup. Custom multiline scripts remain unchanged; add the option
manually if needed.

## Application and project settings

Public settings in [NodusC.java](https://github.com/jourquin/Nodus/blob/master/src/edu/uclouvain/core/nodus/NodusC.java) can be configured
in the startup [nodus.groovy](nodus.groovy) script, a project's `[projectname].groovy` file,
or the Groovy console.

The Legend layer can display the map title, the network legend and the result legends together.
Use **Show title**, **Show legend** and **Show results** to control them independently,
with a position chooser for each annotation. The **Title** button opens the map title editor.
The result controls become available when a result is displayed.
Use **Results** to edit its caption and units.

The network legend describes the symbols of the visible network layers.
Set optional properties such as `mode.1=Road` in the project’s `.nodus` file to name the mode
IDs. Unnamed modes are shown by ID. Links that share a symbol within a layer use one entry with
all associated modes. Node entries use the layer's display name, with the configured node style
name where it identifies a distinct symbol within that layer.

Statistics charts also use the project’s mode names and can label each means within its mode.
For example, `mode.2=IWW` and `means.2,4=CEMT IV` produce **IWW, CEMT IV** for means 4 of
mode 2. A missing or blank name falls back to the corresponding numeric ID. See
[advanced property configurations](https://github.com/jourquin/Nodus/blob/master/doc/advanced/advanced-property-configurations.md) for the syntax.

In **Modal Choice Estimation** and **Model Performance** setup, the matrix grid shows named modes
as **Name (ID)**. Edit the numeric ID to change a row’s mode. The estimation reference spinner
shows the configured name beside its current ID. Their HTML reports also use the project names
in mode labels, with numeric IDs as the fallback.

In the Legend dialog, the **Legend layers** checklist controls which layers contribute to
the network and result legends. The selection is saved with the project. Result legend
samples use the smallest and largest visible nonzero values for each sign in the current
view, while their widths and sizes use the same scale as the map.

For the network legend, the **Network links** and **Network nodes** controls both default
to **By layer**. **By mode** groups links from checked layers into one row per mode with
one swatch for each distinct style. **By symbol** groups matching node markers and lists
the layer names next to each marker. Both grouping choices are saved with the project.

The scale bar and compass are off by default. Use **Show scale** to display the scale bar and
choose its position and distance unit.

The compass is off by default. Use **Show compass** in the Legend layer properties
to display a north arrow. **Compass position** offers six map positions independent
of the legend and scale bar. The compass and scale settings are saved with the project.

See the [map export guide](https://github.com/jourquin/Nodus/blob/master/doc/map-export/map-export.md) for exporting these annotations and
map results to GIS projects, standalone HTML and SVG.

The public Groovy setting `NodusC.mapWheelZoomThreshold` controls the minimum accumulated
mouse-wheel rotation for a zoom step. The default is 1.0 wheel notch. A value of 0.0 removes
the minimum, and negative or nonfinite values use the default. The current value is read on
each wheel event.

Settings are applied in the following order:

1. The values declared in `NodusC` provide the defaults.
2. Changes made by the startup `nodus.groovy` script become the application defaults for that session.
3. Each project starts with those application defaults; its own Groovy script can override them.

Before another project is loaded, all public mutable `NodusC` settings are restored to the application
defaults, even if the next project has no Groovy file. This includes timing reports, assignment
dialogs, estimation diagnostics, map options and the Exact MF algorithm selector. Changes made
in a project script or the Groovy console remain in effect until the next project is loaded.
A project's closing script still sees its current settings; canceling project closure leaves
those settings in place.

When you close a project, open another one, or quit, Nodus waits for any active assignment,
estimation or performance-indicator computation to finish before running the closing script
and releasing project resources. You can still cancel the computation through its normal
progress controls. This keeps the database connection and loaded layers available until
the worker has finished its cleanup.

Interrupted assignment and cost-parser coordinators also wait for every worker to terminate before
releasing the graph, output tables or project computation gate. A worker finishing a slow database
operation can therefore delay cancellation. Worker errors invalidate the computation; partial results
are not accepted merely because a worker thread has terminated.

Put a setting in the startup script to apply it to every project, or in a project's script
to apply it only to that project. The startup script runs once when the application launches.
It does not run again when you switch projects. Disabling reports leaves existing HTML reports intact.

### Assignment information dialogs

Assignment completion dialogs are enabled by default. To disable these informational dialogs for all
projects, add this to the startup `nodus.groovy` script:

```groovy
edu.uclouvain.core.nodus.NodusC.displayAssignmentInformationDialogs = false
```

Set it back to `true` to restore the dialogs. The setting is read when an assignment finishes;
it does not change calculations, saved results or completion metadata. Errors and warnings,
including warnings when the maximum iteration count is reached without convergence, remain visible.

### Assignment runtime audit

Set `NodusC.displayComputingTimes = true` to save a timing report as an HTML file in the project
directory for each assignment. The setting defaults to `false` and is read at the beginning of
`Assignment.run()`.
It can also be enabled from a Groovy script before running assignments:

```groovy
edu.uclouvain.core.nodus.NodusC.displayComputingTimes = true
```

Set `NodusC.displayComputingTimes = false` before starting an assignment to disable new reports.
Existing HTML files remain unchanged. `NodusC.displayMapComputingTimes` is independent: it controls
map preparation timings printed when panning or zooming and does not control assignment reports.

The report identifies the algorithm, scenario, configured thread count and completion status.
It reports the following durations in seconds:

- Total elapsed time for computation and saving, including final path batches, indexes and commits.
- Virtual-network initialization and generation.
- Cost and duration evaluation, including parser initialization, all iterations, OD classes, time slices and Frank–Wolfe line-search evaluations.
- Path and flow assignment: elapsed wall time across active workers, plus summed worker time excluding their database writer calls. This includes graph preparation, path reconstruction, modal split and flow updates.
- Database output: writer time for table creation, row preparation, path batches, equilibrium path updates, virtual-network results, indexes and commits.

Path writes overlap with the parallel assignment phase, so the reported rows must not be added together.
Summed worker time can exceed total elapsed time and includes waiting for the writer lock; it is
not CPU time. Total elapsed time also includes work not listed separately, such as loading demand and converting
volumes to vehicles. Completion dialogs and post-assignment scripts are excluded. Failed or
canceled runs save a partial audit, excluding subsequent failure cleanup.

## Companion OpenMap layers

A project can use a companion `.openmap` file for background shapefiles, tile maps and WMS layers.
Nodus keeps these layers available when you choose **Open without scripts and plugins**. It checks
the requested layer classes and components before creating them. A warning identifies unsupported
classes and component options, and the project's network remains viewable.

Each background layer gets its own settings. For example, an entry in `.openmap` cannot change
the project's JDBC URL. Nodus saves layer visibility and display preferences in `.nodus.local`.

For a complete example, supported layer classes, instructions for old tile configurations, and
the JVM option for installed custom layers, see the
[companion OpenMap configuration reference](https://github.com/jourquin/Nodus/blob/master/doc/advanced/advanced-property-configurations.md#companion-openmap-files).

## Local database servers and external JDBC connections

When no `jdbc.url` is specified in the `.nodus` file, Nodus manages the selected
built-in database. Set `embedded_db=H2` or `embedded_db=HSQLDB` in that file to
override the saved project setting and the global preference. Names are case-insensitive,
and the numeric values `5` (H2) and `2` (HSQLDB) are still accepted.

HSQLDB and H2 listen only on `127.0.0.1`, so R, Python,
and other JDBC clients on the same computer can connect while the project is open.
They are not accessible from another computer. The default ports are 9001 for
HSQLDB and 9092 for H2; override them with `hsqldbserverport` or
`h2serverport`. If a port is already in use, Nodus aborts project opening
rather than connecting to the database service using that port.

Existing database credentials are preserved. The demo's HSQLDB scripts still use
`SA` with an empty password and connect through `localhost`; `127.0.0.1` can also be used explicitly
to avoid differences in IPv6 hostname resolution. Loopback access does not isolate
the database from other users or processes on the same computer.

Nodus creates H2 project databases locally, then exposes only the project database
over TCP. TCP clients can create tables and modify data according to their database
privileges, but cannot create additional databases. H2's binding is configured at
application startup because H2 caches this setting.

The optional **JDBC drivers** installer pack installs the MariaDB and PostgreSQL
drivers in `jdbcDrivers/`. To use another driver, copy its JDBC JAR and any required
dependency JARs into that directory in your Nodus installation, then restart Nodus.
Set the vendor's driver class in `jdbc.driver` and its connection URL in `jdbc.url`.
Set `jdbc.user` to the database account. When Nodus prompts for the password, select
**Remember password in the system credential store** to use macOS Keychain, Windows
Credential Manager, or Linux Secret Service. If the store is unavailable, you can
enter the password for the current session. Set `jdbc.password.store=system` to request
the credential explicitly, including for custom drivers that report authentication
failures without a standard SQL state. `system` is the only recognized value for
`jdbc.password.store`. With the property absent, Nodus can open a database that accepts an empty
password without prompting.

When a project uses a nonempty `jdbc.password` entry, Nodus offers to migrate it after
connecting. It verifies the saved credential before removing the entry from the `.nodus`
file and its `.nodus.local` sidecar. The database password stays the same. A moved or
shared project can ask for the password again because the saved credential is scoped to
the original project path, JDBC driver, connection, and account. Enter credentials
separately from the JDBC URL. Migration applies to `jdbc.password` entries in the current
project files and to the `password` parameter in MariaDB and PostgreSQL JDBC URLs.
Nodus keeps the other URL options and passes the password to the driver separately.
Choose **Migrate password** to save it in the system credential store and remove it from
the project files. If the store is unavailable, you can choose **Use for this session**
or cancel opening. Session-only use leaves the password in the original project file.
Copies and backups may still contain the original password.

Nodus checks the driver's installation location and uses the selected driver
for the connection. For H2, HSQLDB, MariaDB and PostgreSQL, project URLs accept
supported connection options such as read-only access, timeouts and TLS.
Options for arbitrary connection-time SQL or Java factories are rejected. A custom driver
uses its own URL syntax and options.

When a table import, label refresh, or another operation needs a separate database session, Nodus
uses the same validated driver, URL, account and resolved password as the main project connection.
For extensions, `NodusProject.openSecondaryJdbcConnection()` opens an independent session with the
driver's transaction defaults. The caller closes the connection and selects a catalog or schema
if the operation needs one.

The **Compact DB when closing** project preference offers compaction
for writable H2 and HSQLDB files opened directly or through a Nodus-managed server.
Nodus asks for confirmation before starting compaction. Independently managed
servers and H2 connections using `AUTO_SERVER` retain their own shutdown policies.
To use a Nodus-managed server, omit `jdbc.url` and use the port properties above.

### MySQL/MariaDB storage engines

InnoDB is recommended for Nodus projects using MySQL or MariaDB. Nodus uses transactions and
savepoints to recover from failed edits and saves. MyISAM and other nontransactional engines
cannot provide that rollback protection. For a new database, use the bundled MariaDB driver:

```properties
jdbc.driver=org.mariadb.jdbc.Driver
jdbc.url=jdbc:mariadb://127.0.0.1:3306/DatabaseName
jdbc.user=your-username
jdbc.password.store=system
```

The database and account must already exist. The MariaDB driver can connect to MariaDB or MySQL
servers using this URL scheme. InnoDB is the standard server default, so no engine option is
normally needed. If the administrator selected another default, append
`?sessionVariables=default_storage_engine=InnoDB` to select InnoDB for this connection's new tables.
See MariaDB's [default-storage-engine setting](https://mariadb.com/docs/server/server-management/variables-and-modes/server-system-variables#default_storage_engine).
Explicit connection settings are honored, including a legacy MyISAM default. Changing
`default_storage_engine` affects newly created tables only; existing tables require a separate,
explicit conversion. Nodus never converts them automatically.

After imports and the project-opening script finish, Nodus checks the storage engines used by
base tables in the selected database, along with the session's default engine. It warns once
per project opening if any table or the session default uses a nontransactional engine. This
includes mixed InnoDB/MyISAM databases and empty databases with a nontransactional default.
Unknown engine capabilities or failed checks also produce a warning, but the project can still
finish opening. The check runs on a background thread, reads only metadata, and leaves
tables, session settings and pending transactions unchanged. The warning does not disable editing.

## Tests and continuous integration

Use JDK 17 or later and a full Apache Ant installation (1.10.18 is used in CI), including
`ant-junitlauncher.jar` in Ant's `lib` directory. From the repository root, run:

```sh
ant -f build-tests.xml
```

The default target compiles the application and runs the JUnit 5 suite in `test/`.
The suite includes unit tests, database integration tests, complete assignments and
OpenMap workflow tests. It runs without a graphical desktop or an existing project
database; database tests create private temporary H2 or HSQLDB databases, and file
tests use temporary directories. The command fails if any test fails.

Text and XML reports are written to `test-build/reports/`. Test classes are kept
separate from application classes and are not included in `nodus9.jar`.

To run a single test class:

```sh
ant -f build-tests.xml '-Dtest.includes=**/CostExpressionCacheTest.class' Test
```

To remove test output:

```sh
ant -f build-tests.xml CleanTests
```

In Eclipse, refresh the project and select **Run As > JUnit Test** for the `test` source
folder or an individual test class. For Ant, right-click `build-tests.xml` and choose
**Run As > Ant Build**. The `Test` target in `build-user.xml` forwards to the dedicated
build file, so `ant Test` also runs the suite. `ant Installer` runs the suite before
packaging and aborts if it fails.

[GitHub Actions](https://github.com/jourquin/Nodus/blob/master/.github/workflows/tests.yml) runs the full suite on Ubuntu with
Temurin Java 17, 25 and 27 for pushes and pull requests, and saves the reports as downloadable
artifacts. See the [test guide](https://github.com/jourquin/Nodus/blob/master/test/README.md) for coverage, Eclipse runtime setup
and guidelines for adding tests, and its
[CI instructions](https://github.com/jourquin/Nodus/blob/master/test/README.md#continuous-integration-on-github) for activation
and required status checks.

## Code quality tools

The [Checkstyle](https://checkstyle.org) plugin is used in Eclipse to check adherence to the
Google Java coding standard. The repository also bundles Checkstyle 14.2.0 for
`ant Checkstyle` (requires Java 21 or later). See the [development tools guide](https://github.com/jourquin/Nodus/blob/master/devtools/README.md). The [SpotBugs](https://spotbugs.github.io) plugin checks Java code
for potential bugs.

Since Nodus 8.4, OpenAI [Codex](https://github.com/openai/codex) has been used to detect
potential bugs, optimize algorithms and create unit tests.
