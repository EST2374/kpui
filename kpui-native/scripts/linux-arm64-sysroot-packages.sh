#!/bin/sh
# Writes gradle/linux-arm64-sysroot.txt: the Debian arm64 packages of kpui-native's linuxArm64
# sysroot (roadmap M11), with the SHA-256 that Debian's signed index lists for each.
#
# Runs in a Debian container (podman, or docker), which installs the arm64 libraries next to its
# own and then follows what they link (DT_NEEDED) from the six libraries kpui-native uses and
# from the C library Kotlin/Native's programs need. Only those packages are listed, so the
# sysroot holds what the tests need to load and nothing that apt would add for a desktop.
#
#   kpui-native/scripts/linux-arm64-sysroot-packages.sh [snapshot]
#
# The snapshot (default: the one gradle/linux-arm64-sysroot.gradle.kts names) is a time on
# snapshot.debian.org, such as 20261208T000000Z; change it there too when moving to another.
set -eu
cd "$(dirname "$0")/../.."
snapshot=${1:-$(sed -n 's/^val sysrootSnapshot = "\(.*\)"$/\1/p' gradle/linux-arm64-sysroot.gradle.kts)}
runtime=$(command -v podman || command -v docker)
out=gradle/linux-arm64-sysroot.txt

"$runtime" run --rm -i -e SNAPSHOT="$snapshot" docker.io/library/debian:sid-slim sh -eu > "$out.new" <<'EOF'
cat > /etc/apt/sources.list.d/debian.sources <<SOURCES
Types: deb
URIs: http://snapshot.debian.org/archive/debian/$SNAPSHOT
Suites: sid
Components: main
Signed-By: /usr/share/keyrings/debian-archive-keyring.gpg
Check-Valid-Until: no
SOURCES
rm -f /etc/apt/sources.list.d/debian.sources.dpkg* /etc/apt/sources.list
dpkg --add-architecture arm64
apt-get -qq update >/dev/null
dev="libfreetype-dev libharfbuzz-dev libfontconfig-dev libicu-dev libpng-dev libsdl3-dev"
apt-get -qq install -y --no-install-recommends binutils $(for p in $dev; do printf '%s:arm64 ' $p; done) \
    libcrypt1:arm64 >/dev/null 2>&1
lib=/usr/lib/aarch64-linux-gnu
# What the six libraries link, and what a Kotlin/Native program links (libcrypt among them).
todo="libfreetype.so.6 libharfbuzz.so.0 libfontconfig.so.1 libicuuc.so libpng16.so.16 libSDL3.so.0
      libc.so.6 libm.so.6 libdl.so.2 libpthread.so.0 librt.so.1 libutil.so.1 libresolv.so.2 libcrypt.so.1
      libgcc_s.so.1 libstdc++.so.6 ld-linux-aarch64.so.1"
seen=" "
packages=""
while [ -n "$(echo $todo)" ]; do
    set -- $todo; name=$1; shift; todo="$*"
    case "$seen" in *" $name "*) continue ;; esac
    seen="$seen$name "
    file=$(readlink -f "$lib/$name" 2>/dev/null || true)
    [ -f "$file" ] || file=$(find "$lib" -name "$name" | head -n 1)
    [ -f "$file" ] || { echo "missing: $name" >&2; exit 1; }
    packages="$packages $(dpkg -S "$file" | head -n 1 | cut -d: -f1-2)"
    todo="$todo $(readelf -d "$file" | sed -n 's/.*Shared library: \[\(.*\)\]/\1/p')"
done
# The C library loads these by name, so nothing links them: iconv's encodings beyond the basic ones
# (Shift_JIS and its like), which Debian keeps in a package of their own.
packages="$packages libc-gconv-modules-extra:arm64"
cat <<HEADER
# The Debian packages (arm64) that make kpui-native's sysroot for linuxArm64 (roadmap M11):
# the development files of FreeType, HarfBuzz, fontconfig, ICU, libpng and SDL3, every shared
# library they and Kotlin/Native's programs need at run time, and the C library's converters for
# iconv, so the tests can run under qemu-aarch64. Each line: the SHA-256 that Debian's signed
# package index lists, and the path in the archive. Made by
# kpui-native/scripts/linux-arm64-sysroot-packages.sh from Debian sid as of
# the snapshot named in gradle/linux-arm64-sysroot.gradle.kts; run it again to move to another.
HEADER
for p in $(echo $packages $(for p in $dev; do printf '%s:arm64 ' $p; done) | tr ' ' '\n' | sort -u); do
    apt-cache show --no-all-versions "$p" | awk '/^Filename:/ { f = $2 } /^SHA256:/ { s = $2 } END { print s "  " f }'
done | sort -k2
EOF
mv "$out.new" "$out"
echo "$(grep -vc '^#' "$out") packages in $out"
