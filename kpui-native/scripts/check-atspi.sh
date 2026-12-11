#!/bin/sh
# Runs a kpui native program on a D-Bus session of its own with an AT-SPI bus switched on, as
# when Orca runs, and prints what AT-SPI sees of it (atspi-tree.py, which takes the arguments
# after the program). The desktop's own session and settings are not touched: the program runs
# with SDL's offscreen driver, settings live in memory, and everything ends with the script.
#
#   ./gradlew :examples:native:linkDebugExecutableLinuxX64
#   kpui-native/scripts/check-atspi.sh examples/native/build/bin/linuxX64/debugExecutable/kpui-gallery.kexe \
#       --press "+:button" --set "Steps:slider=9"
#
# The program's own arguments go in KPUI_ARGS, split at spaces; the native editor, say:
#
#   KPUI_ARGS=path/to/File.kt kpui-native/scripts/check-atspi.sh \
#       examples/editor/native/build/bin/linuxX64/debugExecutable/kpui-editor.kexe --text "File.kt:text"
#
# Needs dbus-run-session, at-spi2-core and Python's GObject bindings for Atspi.
set -eu
program=$(realpath "$1")
shift
here=$(dirname "$(realpath "$0")")
launcher=$(ls /usr/lib/at-spi-bus-launcher /usr/libexec/at-spi-bus-launcher /usr/lib/at-spi2-core/at-spi-bus-launcher 2>/dev/null | head -n 1)
registry=$(ls /usr/lib/at-spi2-registryd /usr/libexec/at-spi2-registryd /usr/lib/at-spi2-core/at-spi2-registryd 2>/dev/null | head -n 1)

exec dbus-run-session -- env GSETTINGS_BACKEND=memory SDL_VIDEO_DRIVER=offscreen \
    sh -c '
        "$1" --launch-immediately >/dev/null 2>&1 &
        sleep 1
        # The registry is started by the session bus on a desktop; this one cannot activate it.
        "$2" >/dev/null 2>&1 &
        sleep 1
        busctl --user set-property org.a11y.Bus /org/a11y/bus org.a11y.Status IsEnabled b true
        # KPUI_ARGS is split at spaces on purpose: it holds the arguments of the program.
        "$3" ${KPUI_ARGS:-} >/dev/null 2>&1 &
        program=$!
        sleep 3
        shift 4
        python3 -I "$0" "$@"
        kill $program
    ' "$here/atspi-tree.py" "$launcher" "$registry" "$program" -- "$@" 2>&1 | grep -v "dbus-daemon\[\|DeprecationWarning\|get_action_name"
