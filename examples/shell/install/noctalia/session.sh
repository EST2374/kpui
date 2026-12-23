# The noctalia shell beside the kpui shell, which has no
# lock screen of its own yet: noctalia runs as nothing but one, with the settings of lock.toml,
# and so also locks before the machine sleeps. Should the kpui shell crash three times in a row,
# noctalia takes over as a whole, and the keys bound to "kpui-shell msg ..." reach it.
#
# Used by copying this folder's files to ~/.config/kpui-shell/ (see the README).
export KPUI_SHELL_LOCK="noctalia msg session lock"

beside_start() {
    has noctalia || return
    # One that runs already, as somebody's whole shell, can lock as well.
    pgrep -u "$(id -u)" -x noctalia >/dev/null && return
    # Settings of its own: those of a noctalia that is used as a whole are elsewhere and stay as they are.
    lock="${XDG_STATE_HOME:-$HOME/.local/state}/kpui-shell/noctalia"
    mkdir -p "$lock/config/noctalia" "$lock/state/noctalia"
    [ -e "$lock/state/noctalia/settings.toml" ] || cp "$(dirname "$session")/lock.toml" "$lock/state/noctalia/settings.toml"
    XDG_CONFIG_HOME="$lock/config" XDG_STATE_HOME="$lock/state" noctalia >/dev/null 2>&1 &
    beside=$!
}

fallback() { has noctalia && exec noctalia; }

fallback_msg() {
    pgrep -u "$(id -u)" -x noctalia >/dev/null || { echo "kpui-shell is not running"; return; }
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
