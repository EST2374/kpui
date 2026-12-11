#!/bin/sh
# Runs the desktop gallery (JVM, AWT) on a D-Bus session of its own with an AT-SPI bus switched
# on, as when Orca runs, and prints what AT-SPI sees of it through Java's ATK wrapper
# (kpui-native/scripts/atspi-tree.py, which takes the arguments after the script's own). The
# window opens on the screen for a few seconds; the desktop's own session is not touched.
#
#   ./gradlew :examples:desktop:installDist
#   kpui-core/scripts/check-atspi-jvm.sh --press "+:button" --type "Your name:text=Ada" --text "Your name:text"
#
# Another program is named by KPUI_PROGRAM (its installDist folder), KPUI_MAIN (its main class)
# and KPUI_APP (its window's title, by which AT-SPI knows it); KPUI_ARGS holds its arguments,
# split at spaces. The editor, say:
#
#   ./gradlew :examples:editor:desktop:installDist
#   KPUI_PROGRAM=examples/editor/desktop KPUI_MAIN=dev.kpui.editor.desktop.MainKt \
#       KPUI_APP="kpui Editor — src" KPUI_ARGS=src/App.kt kpui-core/scripts/check-atspi-jvm.sh --text "App.kt:text"
#
# Needs JDK 25, Java's ATK wrapper for it (Arch: java-atk-wrapper-openjdk, Debian and Ubuntu:
# libatk-wrapper-java-jni), dbus-run-session, at-spi2-core and Python's GObject bindings for
# Atspi. KPUI_JAVA names another java, KPUI_ATK_WRAPPER_JAR another place of the wrapper's jar.
set -eu
here=$(dirname "$(realpath "$0")")
repo=$(realpath "$here/../..")
program=${KPUI_PROGRAM:-examples/desktop}
lib="$repo/$program/build/install/$(basename "$program")/lib"
[ -d "$lib" ] || { echo "build it first: ./gradlew :$(echo "$program" | tr / :):installDist" >&2; exit 1; }
java=${KPUI_JAVA:-/usr/lib/jvm/java-25-openjdk/bin/java}
wrapper=${KPUI_ATK_WRAPPER_JAR:-$(ls /usr/lib/jvm/java-25-openjdk/lib/java-atk-wrapper.jar /usr/share/java/java-atk-wrapper.jar 2>/dev/null | head -n 1)}
launcher=$(ls /usr/lib/at-spi-bus-launcher /usr/libexec/at-spi-bus-launcher /usr/lib/at-spi2-core/at-spi-bus-launcher 2>/dev/null | head -n 1)
registry=$(ls /usr/lib/at-spi2-registryd /usr/libexec/at-spi2-registryd /usr/lib/at-spi2-core/at-spi2-registryd 2>/dev/null | head -n 1)

exec dbus-run-session -- env GSETTINGS_BACKEND=memory \
    sh -c '
        "$1" --launch-immediately >/dev/null 2>&1 &
        sleep 1
        # The registry is started by the session bus on a desktop; this one cannot activate it.
        "$2" >/dev/null 2>&1 &
        sleep 1
        busctl --user set-property org.a11y.Bus /org/a11y/bus org.a11y.Status IsEnabled b true
        # KPUI_ARGS is split at spaces on purpose: it holds the arguments of the program.
        "$3" --enable-native-access=ALL-UNNAMED \
            -Djavax.accessibility.assistive_technologies=org.GNOME.Accessibility.AtkWrapper \
            -cp "$4/*:$5" "$6" ${KPUI_ARGS:-} >/dev/null 2>&1 &
        program=$!
        sleep 6
        app=$7
        shift 8
        python3 -I "$0" --app "$app" "$@"
        kill $program
    ' "$repo/kpui-native/scripts/atspi-tree.py" "$launcher" "$registry" "$java" "$lib" "$wrapper" \
        "${KPUI_MAIN:-dev.kpui.examples.desktop.MainKt}" "${KPUI_APP:-kpui Gallery}" -- "$@" 2>&1 |
    grep -v "dbus-daemon\[\|DeprecationWarning\|get_action_name"
