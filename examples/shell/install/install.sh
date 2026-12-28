#!/bin/sh
# Builds the shell and installs it for this user: the program in ~/.local/share/kpui-shell, the
# command kpui-shell in ~/.local/bin. A running one keeps going until it is started anew.
# The compositor's configuration is not touched: hyprland.lua, sway.conf and niri.kdl beside
# this file show what to add, and kpui-shell.desktop starts it in a desktop that reads
# ~/.config/autostart (KDE Plasma and others).
set -e
cd "$(dirname "$0")/../../.."
home_dir="${XDG_DATA_HOME:-$HOME/.local/share}/kpui-shell"
extra=""
[ -d build/wgpu-native ] && extra="-x :fetchWgpuNative"
[ -d build/accesskit ] && extra="$extra -x :fetchAccessKit"
./gradlew :examples:shell:linkReleaseExecutableLinuxX64 $extra --console=plain -q

mkdir -p "$home_dir" "$HOME/.local/bin"
rm -rf "$home_dir/app.new"
mkdir "$home_dir/app.new"
cp examples/shell/build/bin/linuxX64/releaseExecutable/kpui-shell.kexe build/accesskit/*/lib/libaccesskit.so "$home_dir/app.new/"
# The library for ARM64 lies beside it once that was built.
for library in build/wgpu-native/*/lib/libwgpu_native.so; do
    case "$library" in *-linux-aarch64/*) ;; *) cp "$library" "$home_dir/app.new/" ;; esac
done
# The one before stays beside it, to go back to.
rm -rf "$home_dir/app.old"
[ -d "$home_dir/app" ] && mv "$home_dir/app" "$home_dir/app.old"
mv "$home_dir/app.new" "$home_dir/app"
install -m 755 examples/shell/install/kpui-shell "$home_dir/kpui-shell"
ln -sf "$home_dir/kpui-shell" "$HOME/.local/bin/kpui-shell"
git log -1 --format='%h %s' > "$home_dir/version.txt"
echo "Installed kpui-shell ($(cat "$home_dir/version.txt"))"
# What to start it with, for the desktop this runs in.
here="examples/shell/install"
if [ -n "$HYPRLAND_INSTANCE_SIGNATURE" ]; then echo "Hyprland: see $here/hyprland.lua"
elif [ -n "$SWAYSOCK" ]; then echo "Sway: see $here/sway.conf"
elif [ -n "$NIRI_SOCKET" ]; then echo "niri: see $here/niri.kdl"
else
    case "${XDG_CURRENT_DESKTOP:-}" in
        *GNOME*) echo "GNOME has no wlr-layer-shell, so the shell cannot run in it." ;;
        *) echo "To start it with the session: cp $here/kpui-shell.desktop ~/.config/autostart/" ;;
    esac
fi
