# kpui shell

A prototype of a Linux desktop shell drawn with kpui: a bar, a control center, notifications and
a wallpaper, as layers of a Wayland compositor. One native program, no JVM. It is an experiment,
not a replacement for a full shell. What it can do follows the bar of
noctalia; the look is kpui's own.

- **Left:** the applications (recent ones first, categories, icons, arrows and Enter, and sums
  such as `12*7`), the wallpapers, the monitors, Hyprland's workspaces (click or turn the wheel)
  and the active window's title.
- **Middle:** the clock with the weather; a click opens a calendar with week numbers.
- **Right:** what plays, the tray with its menus, notifications, the clipboard's history, network,
  Bluetooth, volume and brightness (turn the wheel), the battery, the control center, and locking,
  logging out, suspending, restarting and shutting down (keys 1 to 5; what ends the session asks
  once more).
- **Control center:** Home, Media, Audio, Display, System, Power, Network, Bluetooth, Weather,
  Calendar and Notifications, with night light, caffeine, do not disturb and power profiles.
- **Keys**, bound in the compositor: an emoji picker, screenshots (all, a part, or to draw on with
  satty), and volume and brightness, which show their level for a moment.
- **Notifications** come up in the corner, with their buttons, and stay in the history.

```bash
./gradlew :examples:shell:runReleaseExecutableLinuxX64 -PrunArgs="--wallpaper"
```

`--wallpaper` draws the desktop's background from the start; without it, one appears when a
picture is chosen. `--panel launcher` starts with that panel or page open. While it runs,
`kpui-shell msg <command>` tells it what to do, for a compositor's key bindings: the name of a
panel or page opens and closes it, and there are `volume-up`, `brightness-down`, `play-pause`,
`do-not-disturb`, `lock` and more (a wrong one lists them all).

```bash
examples/shell/install/install.sh
```

installs it for the user: `~/.local/bin/kpui-shell` runs the shell and starts it again after a
crash, `kpui-shell stop` ends it. `install/hyprland.lua` is what Hyprland's configuration needs
for it: the start with the session and a key for each command.

It has no lock screen of its own. `lock` runs the command `KPUI_SHELL_LOCK` names, or else
hyprlock or swaylock where one is installed, or else asks the session to lock
(`loginctl lock-session`), which hypridle and swayidle answer.

A session can add to the start script in `~/.config/kpui-shell/session.sh`: a program that runs
beside the shell, what takes over when the shell crashed three times in a row, and what
`kpui-shell msg` does meanwhile. `install/noctalia` is such an addition, for the noctalia shell
as the lock screen (which then also locks before the machine sleeps) and as what to fall back
on:

```bash
mkdir -p ~/.config/kpui-shell && cp examples/shell/install/noctalia/* ~/.config/kpui-shell/
```

Another bar can keep running: the compositor puts one below the other. The notifications then go
to whichever started first, and come here when that one ends.

## What it needs

A compositor with wlr-layer-shell. Workspaces, the window's title, starting applications,
monitors and night light are Hyprland's. Building takes libsystemd's library (for D-Bus). The
rest uses the tools a Wayland desktop has, and what is missing is left out: `pactl`,
`brightnessctl`, `nmcli`, `wl-clipboard`, `curl`, `grim`, `slurp` and `satty` for screenshots, and `magick` and `rsvg-convert` for pictures
that are not PNG. The names of the emoji come from the list `KPUI_SHELL_EMOJI` names (JSON,
`[{"emoji", "name", "keywords"}]`) or from noctalia's where that is installed. Settings are in
`~/.local/state/kpui-shell`, shrunk pictures in `~/.cache/kpui-shell`. Wallpapers are the
pictures in `Wallpapers` in the user's pictures folder (or the folder `KPUI_SHELL_WALLPAPERS`
names), screenshots go to `Screenshots` there.

- The **clipboard's** history is only in memory, its pictures in `$XDG_RUNTIME_DIR`; what a
  password manager marks as secret is left out.
- The **weather** is Open-Meteo's, for the time zone's city until another place is named. No
  service is asked where the machine is.
- **Monitors** are written to `~/.config/hypr/config/monitors.lua` (or `KPUI_SHELL_MONITORS`), of
  which only the `hl.monitor` blocks change. Unless kept within 15 seconds, the old file comes back.

## How it works

`ApplicationScope.layer(LayerOptions(...))` in kpui-native opens an SDL window whose Wayland
surface is a layer instead of a normal window. The panels are ordinary kpui popovers of the bar's
window. While one is open the surface grows over the screen, so there is room for it, a press
anywhere closes it, and it has the keyboard; the room reserved for the bar stays the same, so no
window moves.

`ShellModel` holds what is shown and `ShellSystem` is what it asks of the machine; both are common
code, and the tests drive them without a desktop. `linuxMain` is the system: `Bus` speaks D-Bus
through sd-bus, `Notifier` is the notification server and the tray, `Devices` Bluetooth and
power, `Connections` the network (over D-Bus too; `nmcli` only for what its page does), `Sound` what
`pactl` says, `Pictures` icons and covers.

A bar runs all day, so it does nothing while nothing happens: what it shows follows what the
system tells (D-Bus signals, `pactl subscribe`, Hyprland's events, the kernel for the backlight),
and what only a page of the control center shows (the processor's load, a song's position) is
read while that page is open. A tool such as `pactl` is started for the one thing that changed,
never just to look: starting one costs more than the bar itself does in seconds. Waiting is done
on the UI thread, whose loop sleeps until the next timer is due, and what blocks runs on threads
of the shell's own (`Threads`):
kotlinx.coroutines' pools wake each of their threads ten times a second on Kotlin/Native. Idle,
it takes 0.02 to 0.07 s of processor time a minute and wakes about three times a second
(measured in a Hyprland session on a laptop; 1.7 s and 275 times before it worked this way).

## What is missing

A lock screen of its own, settings, tooltips, an audio visualizer, calendar events,
Bluetooth devices that want a code typed, and more than one screen: the bar is on the one the
compositor picks.
