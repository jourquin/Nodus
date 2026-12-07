#!/bin/bash
#-------------------------------------------------------------------------------
# Copyright (c) 1991-2026 Université catholique de Louvain, 
# Center for Operations Research and Econometrics (CORE)
# http://www.uclouvain.be
# 
# This file is part of Nodus.
# 
# Nodus is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
# 
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
# GNU General Public License for more details.
# 
# You should have received a copy of the GNU General Public License
# along with this program.  If not, see http://www.gnu.org/licenses/.
#-------------------------------------------------------------------------------

# The applet receives Finder's document events and calls the usual Java launcher.
set -eu
cd -P -- "$(dirname -- "$0")"
install_dir=$PWD
build_dir=$(mktemp -d "$install_dir/.appify.XXXXXX")
trap 'rm -rf "$build_dir"' EXIT
app="$build_dir/Nodus9.app"

cat > "$build_dir/Launcher.applescript" <<'APPLESCRIPT'
use framework "Foundation"

on run
    launchNodus({})
end run

on open projectFiles
    repeat with projectFile in projectFiles
        launchNodus({POSIX path of projectFile})
    end repeat
end open

on launchNodus(projectArguments)
    set appBundle to current application's NSBundle's mainBundle()
    set installDirectory to appBundle's bundleURL()'s URLByDeletingLastPathComponent()
    set launcher to installDirectory's URLByAppendingPathComponent:"nodus9.sh"
    current application's NSTask's launchedTaskWithLaunchPath:(launcher's |path|()) arguments:projectArguments
end launchNodus
APPLESCRIPT

/usr/bin/osacompile -o "$app" "$build_dir/Launcher.applescript"
cp nodus.icns "$app/Contents/Resources/nodus.icns"
chmod +x nodus9.sh

cat > "$app/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple Computer//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>CFBundleExecutable</key>
	<string>droplet</string>
	<key>CFBundleIdentifier</key>
	<string>be.uclouvain.nodus9</string>
	<key>CFBundleIconFile</key>
	<string>nodus.icns</string>
	<key>CFBundleName</key>
	<string>Nodus9</string>
	<key>CFBundlePackageType</key>
	<string>APPL</string>
	<key>LSUIElement</key>
	<true/>
	<key>OSAAppletShowStartupScreen</key>
	<false/>
	<key>CFBundleDocumentTypes</key>
	<array>
		<dict>
			<key>CFBundleTypeName</key>
			<string>Nodus Project</string>
			<key>CFBundleTypeIconFile</key>
			<string>nodus.icns</string>
			<key>CFBundleTypeRole</key>
			<string>Editor</string>
			<key>LSHandlerRank</key>
			<string>Owner</string>
			<key>LSItemContentTypes</key>
			<array><string>be.uclouvain.nodus.project</string></array>
		</dict>
	</array>
	<key>UTExportedTypeDeclarations</key>
	<array>
		<dict>
			<key>UTTypeIdentifier</key>
			<string>be.uclouvain.nodus.project</string>
			<key>UTTypeDescription</key>
			<string>Nodus Project</string>
			<key>UTTypeIconFile</key>
			<string>nodus.icns</string>
			<key>UTTypeConformsTo</key>
			<array>
				<string>public.data</string>
				<string>public.content</string>
			</array>
			<key>UTTypeTagSpecification</key>
			<dict>
				<key>public.filename-extension</key>
				<array><string>nodus</string></array>
				<key>public.mime-type</key>
				<array><string>application/x-nodus-project</string></array>
			</dict>
		</dict>
	</array>
</dict>
</plist>
PLIST

# The generated executable was signed before we supplied the document metadata.
/usr/bin/codesign --force --sign - "$app"
rm -rf "$install_dir/Nodus9.app"
mv "$app" "$install_dir/Nodus9.app"
lsregister=/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister
if ! "$lsregister" -f "$install_dir/Nodus9.app"; then
    echo "Nodus9.app was created. Select it in Finder's Open With menu to associate .nodus files." >&2
fi

