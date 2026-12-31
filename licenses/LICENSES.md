# Licenses of Nodus and bundled libraries

Nodus source code is distributed under the GNU General Public License, version 3 or
later; see the root [LICENSE](../LICENSE). Third-party components retain their own
licenses, including OpenMap code and other adapted sources with their original headers.

This inventory covers the JAR families currently stored in `lib/`, `lib/groovy/`,
`jdbcDrivers/` and `devtools/`, including optional Groovy components and build/test tools. Bundled Leaflet resources are
also listed below.
Versions describe the checked-in files, not the latest upstream releases. License names
were checked against bundled license texts, manifests, Maven metadata and upstream sources.
The tables summarize the main component licenses; embedded third-party notices still apply.

Common license texts in this directory include [Apache-2.0](ApacheV2.license),
[GPL-3.0](GPL_v3.license), [LGPL-2.1](LGPL_v2_1.license), [LGPL-3.0](LGPL_v3.license), [H2](H2.license),
[HSQLDB](HSQLDB-BSD.license), [OpenMap](OpenMap.license), [JUNG](BSD-jung.license),
[Py4J](BSD-Py4J.license), [parsii](MIT-Parsii.license) and [SLF4J](MIT-slf4j.license).
Other license and attribution texts are provided inside individual JARs, commonly under
`META-INF/LICENSE*`, `META-INF/NOTICE*` or `META-INF/licenses/`, or by the linked upstream
projects. This index does not replace those texts.

## Application libraries in `lib/`

- [Apache Commons][commons] `commons-codec-*` — 1.23.0 — Apache-2.0
- Apache Commons `commons-collections4-*` — 4.6.0 — Apache-2.0
- Apache Commons `commons-compress-*` — 1.28.0 — Apache-2.0
- Apache Commons `commons-csv-*` — 1.14.1 — Apache-2.0
- Apache Commons `commons-io-*` — 2.22.0 — Apache-2.0
- Apache Commons `commons-lang3-*` — 3.22.0 — Apache-2.0
- Apache Commons `commons-logging-*` — 1.3.5 — Apache-2.0
- [Apache XML Graphics Commons](https://xmlgraphics.apache.org/commons/) `xmlgraphics-commons-*` — 2.12 — Apache-2.0
- Apache Commons `commons-math3-*` — 3.6.1 — Apache-2.0
- [CurvesAPI](https://github.com/virtuald/curvesapi) `curvesapi-*` — 1.08 — [BSD-3-Clause](BSD-CurvesAPI.license)
- [SparseBitSet](https://github.com/brettwooldridge/SparseBitSet) `SparseBitSet-*` — 1.3 — Apache-2.0
- [Apache HttpComponents][http] `httpclient5-*` — 5.6.5 — Apache-2.0
- Apache HttpComponents `httpcore5-*`, `httpcore5-h2-*` — 5.4.4 — Apache-2.0
- [Guava][guava] `guava-*` — 33.8.0-jre — Apache-2.0
- Guava `failureaccess-*` — 1.0.3 — Apache-2.0
- [J4R][j4r] `j4r-*` and `scripts/J4R_1.3.0.tar.gz` — 1.3.0 — [LGPL-3.0](LGPL_v3.license).
  Both distributions contain the same Java server with the [loopback](J4R-loopback.patch)
  and [classpath logging](J4R-classpath-logging.patch) patches applied. To reproduce it from the
  upstream tag, extract `ServerConfiguration.java` and `AbstractServer.java` from
  `j4r/net/server/` in `inst/java/j4r_server-1.3.0.jar`, normalize those sources to LF, and apply
  both patches with `patch -p1`. Compile the updated sources with `javac --release 8` and the
  upstream JAR on the classpath, then use `jar uf` to replace the sources and generated classes.
  Run `R CMD build` with that JAR in the R package's `inst/java` directory.
- [Java Native Access](https://github.com/java-native-access/jna) `jna-*` — 5.19.1 — Apache-2.0 or LGPL-2.1-or-later
- [JavaDBF4Nodus][javadbf] `javadbf4nodus-*` — 1.12.4 — LGPL-3.0
- [JCheckList][jchecklist] `JCheckList.jar` — Unversioned filename — Apache-2.0
- [JFreeChart][jfreechart] `jfreechart-*` — 1.5.6 — LGPL-2.1-or-later
- [JFreePDF](https://github.com/jfree/jfreepdf) `org.jfree.pdf-*` — 2.0.1 — [GPL-3.0-or-later](GPL_v3.license), Copyright 2013-2022 David Gilbert
- [JFreeSVG](https://github.com/jfree/jfreesvg) `org.jfree.svg-*` — 5.0.7 — [GPL-3.0-or-later](GPL_v3.license), Copyright 2013-present David Gilbert
- [json-simple][json-simple] `json-simple-*` — 1.1.1 — Apache-2.0
- [JPositionChooser](https://github.com/jourquin/JPositionChooser) `JPositionChooser.jar` — Unversioned filename — Apache-2.0
- [JResourcesMonitor][monitor] `JResourcesMonitor.jar` — Unversioned filename — Apache-2.0
- [JUNG][jung] `jung-*` — 2.1.1 — BSD-3-Clause
- [Apache Log4j][log4j] `log4j-api-*` — 2.25.6 — Apache-2.0
- Apache Log4j `log4j-to-slf4j-*` — 2.25.6 — Apache-2.0
- [OpenMap][openmap] `openmap-*` — 6.0 — OpenMap Software License Agreement
- [parsii][parsii] `parsii-*` — 5.0.1 — MIT
- [Apache POI][poi] `poi-*`, `poi-ooxml-*`, `poi-ooxml-full-*` — 6.0.1 — Apache-2.0
- [Py4J][py4j] `py4j-*.jar` — 0.10.9.9 — BSD-3-Clause
- [RSyntaxTextArea][rsyntax] `rsyntaxtextarea-*` — 4.0.2 — BSD-3-Clause
- [SLF4J][slf4j] `slf4j-nop-*` — 2.0.20 — MIT
- [XChart][xchart] `xchart-*` — 4.0.4 — Apache-2.0
- [Apache XMLBeans][xmlbeans] `xmlbeans-*` — 5.4.1 — Apache-2.0

## SVG export dependency

JFreeSVG 5.0.7 is bundled as an unmodified Maven Central artifact.

- [org.jfree.svg-5.0.7.jar](https://repo.maven.apache.org/maven2/org/jfree/org.jfree.svg/5.0.7/org.jfree.svg-5.0.7.jar)
  SHA-256: `428aa721651062e275842648b5bf4b023c9f2187c8a9113d6eea8bed2cb4d152`
- [Corresponding JFreeSVG 5.0.7 source archive](https://repo.maven.apache.org/maven2/org/jfree/org.jfree.svg/5.0.7/org.jfree.svg-5.0.7-sources.jar)
- [GPL version 3 license text](GPL_v3.license), or any later version.

## PDF print and export dependency

JFreePDF 2.0.1 is bundled as an unmodified Maven Central artifact.

- [org.jfree.pdf-2.0.1.jar](https://repo.maven.apache.org/maven2/org/jfree/org.jfree.pdf/2.0.1/org.jfree.pdf-2.0.1.jar)
  SHA-256: `811214d9297c9cd856c0c7b4389eea9c04879c2ea11eb34a926e2eed6ea3c877`
- [Corresponding JFreePDF 2.0.1 source archive](https://repo.maven.apache.org/maven2/org/jfree/org.jfree.pdf/2.0.1/org.jfree.pdf-2.0.1-sources.jar)
- [GPL version 3 license text](GPL_v3.license), or any later version.
- [BSD notice for the bundled Ascii85OutputStream class](BSD-JFreePDF-Ascii85.license)

## Leaflet export dependency

- [Leaflet](https://leafletjs.com/) — 2.0.0-beta.6 — BSD-2-Clause, bundled in
  `src/edu/uclouvain/core/nodus/mappanel/exporters/leaflet/`.
  The [license text](BSD-Leaflet.license)
  is embedded in the exported HTML alongside the library.

## Parquet dependencies

- [Apache Parquet](https://github.com/apache/parquet-java/tree/apache-parquet-1.18.2), `parquet-hadoop-bundle` — 1.18.2 — Apache-2.0; see [Parquet component terms and notices](Parquet-NOTICES.txt)
- [Apache Hadoop](https://hadoop.apache.org/releases.html), `hadoop-client-api`, `hadoop-client-runtime` in `devtools/parquet/` (build/test only) — 3.4.3 — Apache-2.0; see [Hadoop component terms and notices](https://github.com/jourquin/Nodus/blob/master/devtools/parquet/NOTICE.txt)
- [JTS Topology Suite](https://github.com/locationtech/jts/blob/1.20.0/LICENSES.md), `jts-core` — 1.20.0 — EDL-1.0 (BSD-3-Clause option), see [license](JTS-EDL-1.0.license)

These licenses permit redistribution with GPL-3.0-or-later Nodus.
[Apache documents Apache-2.0 compatibility with GPLv3](https://apache.org/licenses/GPL-compatibility.html).
The shared [Apache-2.0 license](ApacheV2.license) supplies the common terms.
Additional Parquet component terms and notices are consolidated in
[Parquet-NOTICES.txt](Parquet-NOTICES.txt). Hadoop build/test notices are in
[devtools/parquet/NOTICE.txt](https://github.com/jourquin/Nodus/blob/master/devtools/parquet/NOTICE.txt). Original embedded
license and notice files remain inside every unmodified JAR.
The installer includes both `lib/` and `licenses/`. ODS support uses the JDK ZIP/XML
APIs and existing Apache POI dependencies, without an additional library.
Exports use plain Parquet
configuration and the JDK GZIP implementation; imports use local read options
and GZIP/Snappy/uncompressed decoding: no Hadoop JARs or parquet-floor
are installed. The Parquet bundle and JTS total about 9 MiB. Hadoop API classes
are needed to compile Apache Parquet API overloads; the client runtime is used by
the independent reader in the test suite. Both are development dependencies only.

### Table format dependency downloads and checksums

Unmodified Maven Central artifacts bundled in `lib/` (runtime) and `devtools/parquet/` (build/test only). SHA-256 hashes:

- [parquet-hadoop-bundle-1.18.2.jar](https://repo.maven.apache.org/maven2/org/apache/parquet/parquet-hadoop-bundle/1.18.2/parquet-hadoop-bundle-1.18.2.jar)
  SHA-256: `d2dd293c2d13f66db0d04313860190ab74801571f0ca300d12fa14ffbcb960be`
- [hadoop-client-api-3.4.3.jar](https://repo.maven.apache.org/maven2/org/apache/hadoop/hadoop-client-api/3.4.3/hadoop-client-api-3.4.3.jar)
  SHA-256: `6443332781f26a7199009d9517cd1eb013fbf54ca1c9759a2a9e487542b1d52a`
- [hadoop-client-runtime-3.4.3.jar](https://repo.maven.apache.org/maven2/org/apache/hadoop/hadoop-client-runtime/3.4.3/hadoop-client-runtime-3.4.3.jar)
  SHA-256: `bd20267b0555766ae84697dd888f074ca326d8e2ec3c0008928a6ac2966c67de`
- [jts-core-1.20.0.jar](https://repo.maven.apache.org/maven2/org/locationtech/jts/jts-core/1.20.0/jts-core-1.20.0.jar)
  SHA-256: `6a783d8f9dba3d3cf7265435f134402f63c05838aa6cbcc4297ad3a5b2842baf`

The Hadoop client JARs are stored in `devtools/parquet/` and excluded from the installer.
Their distinct license/notice texts are consolidated in [devtools/parquet/NOTICE.txt](https://github.com/jourquin/Nodus/blob/master/devtools/parquet/NOTICE.txt).

### JTS upstream licensing context

The following licensing context is retained from the [JTS 1.20.0 upstream licensing file](https://github.com/locationtech/jts/blob/1.20.0/LICENSES.md) (dated May 30, 2017). Nodus distributes the binary under the EDL-1.0 option; its full text is in [JTS-EDL-1.0.license](JTS-EDL-1.0.license).

The Eclipse Foundation makes available all content in this project ("Content"). Unless otherwise indicated below, the Content is provided to you under the terms and conditions of either the [Eclipse Public License 2.0](https://www.eclipse.org/legal/epl/epl-v20.html) ("EPL") or the [Eclipse Distribution License 1.0](https://www.eclipse.org/org/documents/edl-v10/) (a BSD Style License).  For purposes of the EPL, "Program" will mean the Content.

If you did not receive this Content directly from the Eclipse Foundation, the Content is being redistributed by another party ("Redistributor") and different terms and conditions may apply to your use of any object code in the Content. Check the Redistributor's license that was provided with the Content. If no such license exists, contact the Redistributor. Unless otherwise indicated below, the terms and conditions of the EPL still apply to any source code in the Content and such source code may be obtained at [http://www.eclipse.org](https://www.eclipse.org/).

#### Third-party content

The Content includes items that have been sourced from third parties as set out below. If you did not receive this Content directly from the Eclipse Foundation, the following is provided for informational purposes only, and you should look to the Redistributor's license for terms and conditions of use.

##### GeoTools

JTS includes some code from the GeoTools project.  This code has been licensed to the JTS project under the [OSGeo BSD License][jts-osgeo] by the GeoTools PSC
([ORA contribution][jts-ora], [shapefile contribution][jts-shapefile]).

[jts-osgeo]: https://www.osgeo.org/wp-content/uploads/osgeo-bsd-license.pdf
[jts-ora]: https://github.com/geotools/geotools/wiki/JTS-ORA-Contribution
[jts-shapefile]: https://github.com/geotools/geotools/wiki/JTS-Shapefile-Contribution

## Database engines and JDBC drivers

The built-in engines are in `lib/`; the optional MariaDB and PostgreSQL drivers are
in `jdbcDrivers/`.

- [H2][h2] `h2-*` — 2.5.252 — MPL-2.0 OR EPL-1.0
- [HSQLDB][hsqldb] `hsqldb-*` — 2.7.4 — HSQLDB BSD-style license
- [MariaDB Connector/J][mariadb] `mariadb-java-client-*` — 3.5.11 — LGPL-2.1-or-later
- [PostgreSQL JDBC][postgresql] `postgresql-*` — 42.7.15 — BSD-2-Clause

The PostgreSQL JAR also includes BSD-2-Clause notices for its embedded SCRAM and
string-preparation dependencies.

## Groovy distribution and companion libraries in `lib/groovy/`

The Apache license of Groovy does not cover every separately bundled dependency.
JUnit 4 and JUnit 5, in particular, use different Eclipse Public License versions.
Some of these libraries serve optional Groovy modules rather than Nodus's main code.

- [Apache Groovy][groovy] `groovy-*` — 6.0.1 — Apache-2.0
- [Apache Ant][ant] `ant-*` — 1.10.18 — Apache-2.0
- [Apache Commons CLI][commons] `commons-cli-*` — 1.11.0 — Apache-2.0
- [commonmark-java](https://github.com/commonmark/commonmark-java) `commonmark-*` — 0.33.0 — BSD-2-Clause
- [FlatLaf](https://www.formdev.com/flatlaf/) `flatlaf-*`, `flatlaf-extras-*` — 3.8 — Apache-2.0
- [GPars][gpars] `gpars-*` — 1.2.1 — Apache-2.0
- [Hamcrest][hamcrest] `hamcrest-core-*` — 1.3 — BSD-3-Clause
- [Apache Ivy][ivy] `ivy-*` — 2.6.0 — Apache-2.0
- [Jackson][jackson] `jackson-annotations-*` — 2.23 — Apache-2.0
- Jackson `jackson-core-*`, `jackson-databind-*`, `jackson-dataformat-*`, `jackson-datatype-jsr310-*` — 2.23.0 — Apache-2.0
- [JLine][jline] `jline-*`, `jansi-*` — 4.7.0 (also `jline-terminal-jni-3.30.16.jar`) — [BSD-3-Clause](BSD-JLine.license)
- [JavaParser][javaparser] `javaparser-core-*` — 3.28.2 — Apache-2.0 OR LGPL-3.0
- [JCommander][jcommander] `jcommander-*` — 1.83 — Apache-2.0
- [JNA][jna] `jna-*` — 5.19.1 — Apache-2.0 OR LGPL-2.1-or-later
- [jQuery][jquery] `jquery-*` — 3.7.1 — MIT
- [JSR166y][jsr166] `jsr166y-*` — 1.7.0 — Public domain
- [JSVG](https://github.com/weisJ/jsvg) `jsvg-*` — 2.2.0 — MIT
- [JUnit 4][junit4] `junit-4*` — 4.13.2 — EPL-1.0
- [JUnit 5][junit5] `junit-jupiter-*` — 5.14.4 — EPL-2.0
- JUnit Platform `junit-platform-*` — 1.14.4 — EPL-2.0
- [Multiverse][multiverse] `multiverse-core-*` — 0.7.0 — Apache-2.0
- [MXParser][mxparser] `mxparser-*` — 1.2.2 — Indiana University Extreme! Lab license 1.2
- [OpenTest4J][opentest4j] `opentest4j-*` — 1.3.0 — Apache-2.0
- [abego TreeLayout][treelayout] `org.abego.treelayout.core-*` — 1.0.3 — BSD-3-Clause
- [QDox][qdox] `qdox-*` — 2.2.0 — Apache-2.0
- [SLF4J][slf4j] `slf4j-api-*` — 2.0.20 — MIT
- [SnakeYAML][snakeyaml] `snakeyaml-*` — 2.7 — Apache-2.0
- [TestNG][testng] `testng-*` — 7.12.0 — Apache-2.0
- [XStream][xstream] `xstream-*` — 1.4.21 — BSD-3-Clause

Groovy's embedded `META-INF/LICENSE` and `META-INF/NOTICE` also describe incorporated
code and documentation assets under additional licenses.

MXParser's bundled license requires this acknowledgement:

> This product includes software developed by the Indiana University Extreme! Lab.
> For further information please visit [http://www.extreme.indiana.edu/](https://web.archive.org/web/20160316002422/http://www.extreme.indiana.edu/)

## Development, installer and test tools in `devtools/`

- [google-java-format][formatter] Eclipse plugin — 1.6.0 — Apache-2.0; see embedded tools below
- [Checkstyle](https://checkstyle.org/) `checkstyle-14.2.0-all.jar` — 14.2.0 — LGPL-2.1-or-later; bundled development-only distribution, see its embedded third-party notices
- [JFlex][jflex] `JFlex.jar` — 1.4.1 — GPL; predates the BSD-licensed releases
- [IzPack][izpack] `IzPack/izpack-*` — 5.2.7 — Apache-2.0
- Apache Commons `IzPack/commons-compress-*` — 1.28.0 — Apache-2.0
- Apache Commons `IzPack/commons-io-*` — 2.21.0 — Apache-2.0
- Apache Commons `IzPack/commons-lang3-*` — 3.22.0 — Apache-2.0
- [JDOM](https://www.jdom.org/) `IzPack/jdom2-*` — 2.0.6.1 — JDOM license
- [jsoup](https://jsoup.org/) `IzPack/jsoup-*` — 1.24.1 — MIT
- [JLine][jline] `IzPack/jline-*` — 2.14.6 — BSD-3-Clause
- [PicoContainer][pico] `IzPack/picocontainer-*` — 2.15.2 — BSD-style license
- [XZ for Java][xz] `IzPack/xz-*` — 1.10 — 0BSD
- [API Guardian][apiguardian] `junit/apiguardian-api-*` — 1.1.2 — Apache-2.0

The formatter file is `google-java-format-eclipse-plugin_1.6.0.jar`. It embeds
`google-java-format-1.6.jar` and `guava-22.0.jar` (Apache-2.0), plus
`javac-shaded-9+181-r4173-1.jar` ([OpenJDK GPL-2.0 with the Classpath exception][javac]).
The bundled JFlex reports version 1.4.1; its license must not be confused with the
[BSD license introduced in JFlex 1.5.0][jflex-history].
IzPack's license is also supplied as [IzPack-Licence.txt](https://github.com/jourquin/Nodus/blob/master/devtools/IzPack/IzPack-Licence.txt),
and API Guardian's as [devtools/junit/LICENSE](https://github.com/jourquin/Nodus/blob/master/devtools/junit/LICENSE).

Eclipse and the JDK used for development are installed separately.
They are not part of the JAR inventory above. The same applies to a system Ant
installation; the Ant companion JARs bundled with Groovy are listed separately.



[commons]: https://commons.apache.org/
[http]: https://hc.apache.org/
[guava]: https://github.com/google/guava
[j4r]: https://github.com/CWFC-CCFB/J4R/tree/1.3.0
[javadbf]: https://github.com/jourquin/javadbf
[jchecklist]: https://github.com/jourquin/JCheckList
[jfreechart]: https://github.com/jfree/jfreechart
[json-simple]: https://github.com/fangyidong/json-simple
[monitor]: https://github.com/jourquin/JResourcesMonitor
[jung]: https://github.com/jrtom/jung
[log4j]: https://logging.apache.org/log4j/2.x/
[openmap]: https://openmap-java.org/
[parsii]: https://github.com/scireum/parsii
[poi]: https://poi.apache.org/
[py4j]: https://www.py4j.org/
[rsyntax]: https://github.com/bobbylight/RSyntaxTextArea
[slf4j]: https://www.slf4j.org/license.html
[xchart]: https://github.com/knowm/XChart
[xmlbeans]: https://xmlbeans.apache.org/
[h2]: https://github.com/h2database/h2database/blob/version-2.5.252/LICENSE.txt
[hsqldb]: https://hsqldb.org/web/hsqlLicense.html
[mariadb]: https://github.com/mariadb-corporation/mariadb-connector-j
[postgresql]: https://github.com/pgjdbc/pgjdbc/blob/REL42.7.15/LICENSE
[groovy]: https://github.com/apache/groovy/blob/GROOVY_6_0_1/LICENSE
[ant]: https://ant.apache.org/license.html
[gpars]: https://www.gpars.org/
[hamcrest]: https://github.com/hamcrest/JavaHamcrest
[ivy]: https://ant.apache.org/ivy/
[jackson]: https://github.com/FasterXML/jackson
[jline]: https://github.com/jline/jline3
[javaparser]: https://github.com/javaparser/javaparser
[jcommander]: https://github.com/cbeust/jcommander
[jna]: https://github.com/java-native-access/jna/blob/master/LICENSE
[jquery]: https://jquery.com/license/
[jsr166]: https://gee.cs.oswego.edu/dl/concurrency-interest/
[junit4]: https://github.com/junit-team/junit4/blob/main/LICENSE-junit.txt
[junit5]: https://github.com/junit-team/junit-framework/blob/r5.14.4/LICENSE.md
[multiverse]: https://github.com/pveentjer/Multiverse/blob/master/LICENSE
[mxparser]: https://github.com/x-stream/mxparser/blob/master/LICENSE.txt
[opentest4j]: https://github.com/ota4j-team/opentest4j
[treelayout]: https://github.com/abego/treelayout
[qdox]: https://github.com/paul-hammant/qdox
[snakeyaml]: https://bitbucket.org/snakeyaml/snakeyaml
[testng]: https://github.com/testng-team/testng
[xstream]: https://x-stream.github.io/license.html
[formatter]: https://github.com/google/google-java-format
[javac]: https://github.com/google/error-prone-javac/blob/master/LICENSE
[jflex]: https://jflex.de/
[jflex-history]: https://jflex.de/history.html
[izpack]: https://izpack.org/
[pico]: https://central.sonatype.com/artifact/org.picocontainer/picocontainer/2.15.2
[xz]: https://tukaani.org/xz/java.html
[apiguardian]: https://github.com/apiguardian-team/apiguardian
