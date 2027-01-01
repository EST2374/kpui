# The noctalia shell as what to fall back on: should the kpui shell crash three times in a row,
# noctalia takes over as a whole, and the keys bound to "kpui-shell msg ..." reach it.
# Until then the kpui shell locks the session itself, also before the machine sleeps, and starts
# its lock screen again should that crash.
#
# Used by copying this file to ~/.config/kpui-shell/ (see the README).
fallback() { has noctalia && exec noctalia; }

fallback_msg() {
    pgrep -u "$(id -u)" -x noctalia >/dev/null || { echo "kpui-shell is not running"; return 1; }
    case "$1" in
        play-pause) noctalia msg media toggle ;;
        next|previous) noctalia msg media "$1" ;;
        lock) noctalia msg session lock ;;
        screenshot) noctalia msg screenshot-fullscreen ;;
        volume-*|brightness-*|mic-mute|screenshot-*) noctalia msg "$1" ;;
        emoji) noctalia msg panel-toggle launcher /emo ;;
        wallpapers) noctalia msg panel-toggle wallpaper ;;
        launcher|clipboard|session) noctalia msg panel-toggle "$1" ;;
        home) noctalia msg panel-toggle control-center ;;
        display) noctalia msg settings-toggle ;;
        *) noctalia msg panel-toggle control-center "$1" ;;
    esac
}
