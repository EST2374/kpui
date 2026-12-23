#!/usr/bin/env bash
# Makes the GIF files and their WebP twins again. Needs ffmpeg (with libwebp), ImageMagick
# and Python 3.
# Every frame says its number and how long it stays, so that a wrong timing can be read off it.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p gif webp
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
font=${FONT:-DejaVu-Sans-Bold}

# make <name> <times it plays, 0 for ever> <delay of each frame in ms>...
make() {
    local name=$1 plays=$2; shift 2
    local count=$# i=0 last=0 ms angle x y
    local list=$work/$name.txt
    echo "ffconcat version 1.0" > "$list"
    for ms in "$@"; do
        angle=$((360 * i / count))
        read -r x y < <(awk -v a="$angle" 'BEGIN { r = a * 3.14159265 / 180; print 120 + 95 * sin(r), 120 - 95 * cos(r) }')
        # No smoothed edges: a GIF pixel is either there or not. The middle of the ring and the
        # corners stay see-through; the red dot moves, and must leave nothing behind.
        magick -size 240x240 xc:none +antialias \
            -fill none -stroke '#2f6fde' -strokewidth 18 -draw 'circle 120,120 120,25' \
            -stroke none -fill '#e5484d' -draw "circle $x,$y $x,$(awk -v y="$y" 'BEGIN { print y - 20 }')" \
            -font "$font" -gravity center -fill '#30a46c' -pointsize 46 -annotate +0-14 "$((i + 1))/$count" \
            -fill '#f5a623' -pointsize 24 -annotate +0+30 "$ms ms" \
            "PNG32:$work/$name-$i.png"
        # The option gives the picture a clock of 10 ms; without it ffmpeg rounds to 40 ms.
        printf "file '%s'\noption framerate 100\nduration %s\n" "$work/$name-$i.png" "$(awk -v m="$ms" 'BEGIN { print m / 1000 }')" >> "$list"
        last=$ms; i=$((i + 1))
    done
    # A GIF counts how often it repeats (-1: plays once), a WebP how often it plays.
    local repeats=0
    [ "$plays" -gt 0 ] && repeats=$((plays - 1))
    ffmpeg -v error -y -f concat -safe 0 -i "$list" -fps_mode passthrough \
        -filter_complex 'split[a][b];[a]palettegen=reserve_transparent=1:stats_mode=full[p];[b][p]paletteuse=dither=none:alpha_threshold=128' \
        -loop "$repeats" -final_delay "$((last / 10))" "gif/$name.gif"
    ffmpeg -v error -y -i "gif/$name.gif" -fps_mode passthrough \
        -c:v libwebp_anim -lossless 1 -loop "$plays" "webp/$name.webp"
    # ffmpeg does not pass on how long the last frame stays and writes the average of the others.
    # The time is three bytes in the head of the file's last ANMF chunk; put the right one there.
    python3 - "webp/$name.webp" "$last" <<'PY'
import struct, sys
path, millis = sys.argv[1], int(sys.argv[2])
data = bytearray(open(path, "rb").read())
at, frame = 12, None
while at + 8 <= len(data):
    size = struct.unpack("<I", data[at + 4:at + 8])[0]
    if data[at:at + 4] == b"ANMF":
        frame = at + 8
    at += 8 + size + size % 2
data[frame + 12:frame + 15] = millis.to_bytes(3, "little")
open(path, "wb").write(data)
PY
}

make alpha-delays 0 1000 100 100 100 50 50 50 50 20 20 20 20 250 500
make loop-3-times 3 200 200 200 200 200 600
