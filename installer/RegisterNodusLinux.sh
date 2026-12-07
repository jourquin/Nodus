#!/bin/sh

# Register Nodus with freedesktop-compatible desktops for the installing user.
set -eu
cd -P -- "$(dirname -- "$0")"
install_dir=$PWD
# Some xdg-utils versions split absolute arguments containing spaces.
mime_file=uclouvain-nodus.xml
desktop_file=uclouvain-nodus.desktop
mime_type=application/x-nodus-project
mime_icon=${mime_type%/*}-${mime_type#*/}
mime_icon_size=128 # Dimensions of the bundled nodus.png.

if ! command -v xdg-mime >/dev/null || ! command -v xdg-desktop-menu >/dev/null; then
    echo "Install xdg-utils to register Nodus project files." >&2
    exit 0
fi

refresh_desktop_database() {
    # GNOME uses this cache to discover handlers. xdg-desktop-menu may leave it stale.
    if command -v update-desktop-database >/dev/null; then
        update-desktop-database "${XDG_DATA_HOME:-$HOME/.local/share}/applications"
    fi
}

if [ "${1:-}" = --uninstall ]; then
    xdg-desktop-menu uninstall --mode user "$desktop_file"
    refresh_desktop_database
    xdg-mime uninstall --mode user "$mime_file"
    if command -v xdg-icon-resource >/dev/null; then
        xdg-icon-resource uninstall --mode user --context mimetypes --size "$mime_icon_size" "$mime_icon"
    fi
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
default_app=$(xdg-mime query default "$mime_type")
xdg-desktop-menu install --mode user "$desktop_file"
refresh_desktop_database
if [ -z "$default_app" ]; then
    xdg-mime default "$desktop_file" "$mime_type"
fi
if command -v xdg-icon-resource >/dev/null; then
    xdg-icon-resource install --mode user --context mimetypes --size "$mime_icon_size" nodus.png "$mime_icon"
fi
