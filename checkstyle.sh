cd /Users/jourquinb/git/Nodus

plugins=/Applications/Eclipse.app/Contents/Eclipse/plugins
workdir=$(mktemp -d)
eclipse_java="$plugins/org.eclipse.justj.openjdk.hotspot.jre.full.macosx.aarch64_27.0.1.v20261130-1926/jre/bin/java"

unzip -p "$plugins/net.sf.eclipsecs.checkstyle_14.2.0.202612102255.jar" \
  checkstyle-14.2.0-all.jar > "$workdir/checkstyle.jar" &&
"$eclipse_java" -jar "$workdir/checkstyle.jar" \
  -c devtools/nodus_checks.xml -e src/org/knowm src test

