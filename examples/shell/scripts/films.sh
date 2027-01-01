#!/bin/sh
# Draws the shell's two films for the project's site (ShellFilms.kt) with a made-up system, without a
# screen and without touching a shell that runs, and has the videos made in site/images/films.
#
#   examples/shell/scripts/films.sh            both films; needs ffmpeg
#   examples/shell/scripts/films.sh 3,8.5      only the frames at those seconds, to look at
set -e
cd "$(dirname "$0")/../../.."
./gradlew -Pfilms :examples:shell:linkReleaseTestLinuxX64
frames=$PWD/examples/desktop/build/site-films
rm -rf "$frames/shell" "$frames/phone-shell"
mkdir -p "$frames"
program=$PWD/examples/shell/build/bin/linuxX64/releaseTest/test.kexe
LD_LIBRARY_PATH=$(echo "$PWD"/build/wgpu-native/*/lib "$PWD"/build/accesskit/*/lib | tr ' ' ':')
export LD_LIBRARY_PATH KPUI_FILMS="$frames"
if [ -n "$1" ]; then
    KPUI_FILM_AT=$1 "$program" --ktest_filter='dev.kpui.shell.ShellFilms.*'
    exit
fi
# Every process lives through the whole film and draws its own part of it.
parts=4
running=
for part in $(seq 0 $((parts - 1))); do
    KPUI_FILM_PART=$part/$parts "$program" --ktest_filter='dev.kpui.shell.ShellFilms.*' &
    running="$running $!"
done
for one in $running; do wait "$one"; done
for film in shell phone-shell; do ./gradlew :examples:desktop:siteFilms -Pfilm=$film; done
