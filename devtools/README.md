# Nodus development tools

This directory contains the formatter, lexer generator, Checkstyle configuration,
bundled Checkstyle JAR, installer XML schemas, installer libraries and test annotations used by the project.
Run the Ant commands below from the repository root, using a JDK 17 or later and a full
Apache Ant installation (1.10.18 is used in CI). The [test guide](../test/README.md) covers Ant and Eclipse setup.

## Build and test targets

The generated [build.xml](../build.xml) imports [build-user.xml](../build-user.xml),
which defines the custom targets. After exporting the Eclipse project to Ant again,
check that `build.xml` still imports `build-user.xml`.

| Command | Result |
| --- | --- |
| `ant` or `ant build` | Compiles application and tests; no test execution or JAR packaging. |
| `ant Test` | Builds the application and runs all JUnit 5 unit and integration tests. |
| `ant -f build-tests.xml` | Runs the same suite; this file's default target is `Test`. |
| `ant Jar` | Rebuilds and packages `nodus9.jar`, including a new build ID; does not run tests. |
| `ant Installer` | Runs tests, then builds the application JAR, API docs and installer, including the maintained HTML help pages and existing demo PDF. |
| `ant InstallerNoTests` | Builds the application JAR, API docs and installer without running the JUnit suite. |
| `ant ApiDoc` | Generates the API documentation in `api/` from the current Java sources. |

The installer is written to `BinaryDistribution/Nodus9-install.jar`. Test failures
stop the `Installer` target before packaging. Use `ant -projecthelp` to list the
available targets; `build-user.xml` itself has no default target.

The complete forked test suite has a five-minute timeout. On slower machines,
override it in milliseconds, for example `ant -Dtest.timeout=600000 Installer`
for ten minutes. In Eclipse, set `test.timeout` on the Ant launch configuration's
Properties tab. Individual JUnit test timeouts still apply.


## Java formatting and Checkstyle

[google-java-format-eclipse-plugin_1.6.0.jar](google-java-format-eclipse-plugin_1.6.0.jar)
is the bundled [google-java-format](https://github.com/google/google-java-format)
Eclipse plugin. Install it in Eclipse's `dropins` directory, restart Eclipse, and
select it as the formatter implementation in the Java code style preferences.

[nodus_checks.xml](nodus_checks.xml) is the project's Checkstyle configuration.
The root [.checkstyle](../.checkstyle) file already selects it as **Nodus checks**.
It is based on Google Java Style, with project-specific settings including:

- A 100-character Java line limit, with the explicit package/import/URL exemptions
  listed in `LineLength.ignorePattern`.
- Two-space basic indentation and four-space continuation indentation.
- `AbbreviationAsWordInName.allowedAbbreviationLength=4` for acronym-heavy names.
- Uppercase letters permitted in package segments after the first segment, for
  OpenMap packages. They are accepted by the pattern, not reported at info level.
- Warning severity by default; see the XML for all naming and Javadoc settings.

### Run Checkstyle manually

The target uses `devtools/checkstyle-14.2.0-all.jar`. If you need to replace it,
get a copy from the [Checkstyle 14.2.0 release](https://github.com/checkstyle/checkstyle/releases/tag/checkstyle-14.2.0).
Run Ant with Java 21 or later on macOS, Linux, or Windows.

```sh
ant Checkstyle
```

To use a JAR stored elsewhere, pass `"-Dcheckstyle.jar=path/to/checkstyle-14.2.0-all.jar"`
before the target name. In Eclipse, right-click `build-user.xml` and choose
**Run As > Ant Build...**. Select `Checkstyle` on the **Targets** tab. On the
**JRE** tab, choose **Run in the same JRE as the workspace** to use Eclipse's
bundled Java runtime. Checkstyle requires Java 21 or later.

The target prints diagnostics to the Ant console and scans `src` and `test`, excluding
`src/org/knowm`. Warnings are informational. Checkstyle runs only when requested.

## SQL lexer generation

[JFlex.jar](JFlex.jar) contains **JFlex 1.4.1**. The `ant JFlex` target opens its
graphical generator. The lexer specification is
[NodusSQLTokenMaker.flex](../src/edu/uclouvain/core/nodus/database/sql/NodusSQLTokenMaker.flex),
which defines SQL syntax highlighting, including Nodus-specific commands.

Follow the regeneration instructions in that file's header: the generated scanner
needs the documented adjustments to `zzRefill`, `yyreset` and `zzBuffer` before use.
The ordinary build uses the existing Java scanner and does not regenerate it.

## Installer libraries

[IzPack/](IzPack/) contains **IzPack 5.2.7** and its bundled dependencies. The
`Installer` target uses these libraries with
[installer.xml](../installer/installer.xml). The
[local XML schemas](IzPack/schema/README.md) support offline validation of the
installer definition and language packs.

## Test dependencies

[junit/](junit/README.md) contains API Guardian 1.1.2 and its license. JUnit Jupiter,
JUnit Platform and OpenTest4J are bundled under `lib/groovy/`. The JUnit launcher
Ant task must come from the installed Ant distribution (`ant-junitlauncher.jar`).

## HTML help maintenance

The application ships these HTML help pages. Update these files directly:

- [map-export.html](../doc/map-export/map-export.html)
- [services-workflow.html](../doc/services/services-workflow.html)
- [modal-choice-estimation.html](../doc/modal-choice/modal-choice-estimation.html)
- [modal-choice-migration.html](../doc/modal-choice/modal-choice-migration.html)
- [model-performance.html](../doc/model-performance/model-performance.html)

The matching Markdown versions are also kept in the repository. Ant does not
convert them; keep both versions consistent when changing these help pages using
[pandoc](https://pandoc.org).

Generate the modal-choice help pages from the repository root.

```sh
render_modal_help() {
  sed -E 's/(modal-choice-(estimation|migration)|model-performance)\.md\)/\1.html)/g' \
    "doc/modal-choice/$1.md" |
    pandoc -f markdown-smart -s --math-method=mathml --toc --toc-depth=2 \
      --metadata "pagetitle=$2" -c ../style.css -o "doc/modal-choice/$1.html"
}

render_modal_help modal-choice-estimation "Modal-choice estimation in Nodus"
render_modal_help modal-choice-migration "Modal-choice plugin migration in Nodus"
```

For the performance indicators page, run the following command.

```sh
pandoc doc/model-performance/model-performance.md \
  -f markdown-smart -s --math-method=mathml --toc --toc-depth=2 \
  --metadata 'pagetitle=Model performance indicators in Nodus' \
  -c ../style.css -o doc/model-performance/model-performance.html
```

Generate the map export and service lines help pages from the repository root.

```sh
pandoc doc/map-export/map-export.md -f markdown-smart -s --toc --toc-depth=2 \
  --metadata 'pagetitle=Saving and exporting maps in Nodus' \
  -c ../style.css -o doc/map-export/map-export.html

pandoc doc/services/services-workflow.md -f markdown-smart -s \
  --metadata 'pagetitle=Service Lines Workflow' \
  -c ../style.css -o doc/services/services-workflow.html
```

See the [license inventory](../licenses/LICENSES.md) for bundled components' licenses.

## Demo manual maintenance

Edit [Demo.odt](../demo/Demo.odt) in LibreOffice and manually export it to
[Demo.pdf](../demo/Demo.pdf) before building the installer. Update the table of
contents in Writer and retain its hyperlinks when exporting.
`ant Installer` packages the existing PDF; Ant does not generate it or require
LibreOffice.

## Parquet compilation and tests

[parquet/](parquet/README.md) contains Hadoop development dependencies, excluded
from the installer. Keep its API JAR on the compilation classpath and both JARs
on the test classpath. Production Parquet exports use the JDK GZIP implementation.
