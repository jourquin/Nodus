#!/bin/sh

# Register Nodus with freedesktop-compatible desktops for the installing user.
set -eu
cd -P -- "$(dirname -- "$0")"
install_dir=$PWD
mime_file="$install_dir/uclouvain-nodus.xml"
desktop_file="$install_dir/uclouvain-nodus.desktop"
mime_type=application/x-nodus-project

if ! command -v xdg-mime >/dev/null || ! command -v xdg-desktop-menu >/dev/null; then
    echo "Install xdg-utils to register Nodus project files." >&2
    exit 0
fi

if [ "${1:-}" = --uninstall ]; then
    xdg-desktop-menu uninstall --mode user "$desktop_file"
    xdg-mime uninstall --mode user "$mime_file"
    exit
fi

# Exec values are unescaped twice, once as desktop-entry strings and once as arguments.
launcher=$(printf '%s' "$install_dir/nodus9.sh" |
    sed -e 's/\\/\\\\\\\\/g' -e 's/["`$]/\\\\&/g' -e 's/%/%%/g')
icon=$(printf '%s' "$install_dir/nodus.png" | sed 's/\\/\\\\/g')
cat > "$desktop_file" <<EOF
[Desktop Entry]
Type=Application
Name=Nodus 9
Exec="$launcher" %f
Icon=$icon
MimeType=$mime_type;
Categories=Education;Science;
EOF

xdg-mime install --mode user "$mime_file"
xdg-desktop-menu install --mode user "$desktop_file"
if [ -z "$(xdg-mime query default "$mime_type")" ]; then
    xdg-mime default uclouvain-nodus.desktop "$mime_type"
fi
