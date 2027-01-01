# kpui shell

A prototype of a Linux desktop shell drawn with kpui: a bar, a control center, notifications and
a wallpaper on every monitor, as layers of a Wayland compositor, a window switcher, a dock and a
lock screen. One native program, no JVM. What it can do follows noctalia; the look is kpui's own.

- **Left:** the applications (recent ones first, categories, icons, arrows and Enter, and sums
  such as `12*7`), the wallpapers, the monitors, the workspaces (click or turn the wheel;
  in Hyprland those with a name, too, which get the next free number) and the active window's title.
- **Middle:** the clock with the weather; a click opens a calendar with week numbers and, where
  the kpui Calendar app is used, with what is in it: a dot in its calendar's colour below each day,
  and a list of the day chosen and the ones after it.
- **Right:** what plays, the tray with its menus, notifications, the clipboard's history, network,
  Bluetooth, volume and brightness (turn the wheel), the battery, the control center, and locking,
  logging out, suspending, restarting and shutting down (keys 1 to 5; what ends the session asks
  once more).
- **Control center:** Home, Media, Audio, Display, System, Power, Network, Bluetooth, Weather,
  Calendar and Notifications, with night light, caffeine, do not disturb and power profiles.
- **Settings** (the gear in the control center): light, dark or as the system, a colour scheme and
  any accent colour, or the colours of the wallpaper, which change with it, the shape of every surface and control (kpui's drop, round, pill, square, leaf,
  or the controls of Material 3), when the night light comes on (at sunset or at set times) and how warm it is,
  after how many minutes without a key or the pointer to lock and to switch the screens off, the
  dock and the desktop's widgets. A right click on the bar opens them too.
- **The bar's buttons** are arranged there: each can go further left or right and to another side,
  be hidden, or get a colour. A panel opens on the side its button is on; its key works while the
  button is hidden.
- **Window switcher:** hold SUPER and press Tab to go through the windows, the one used last first;
  letting go takes the one chosen. Shift goes back, Escape leaves everything as it was.
- **Dock** (off at first): the applications kept there and those that run, along the lower edge.
- **Desktop:** a clock, the weather, what plays, the weather in 3D, an animation and the sound in bars on the wallpaper. They stay where they
  are until "Arrange widgets" (in the settings, or with a right click on one) lets them be dragged; "Done" ends that.
  Their background can be full, faint or none; without one the 3D house stands alone on the wallpaper. Dragged with the mouse
  it turns, and two clicks turn it back. The animation is a Lottie: a boat at sunset, or any `.json` file from
  `~/.local/share/kpui-shell/animations`, chosen in the settings. Both move only while they can be seen: not under a
  window, not after 30 seconds without a touch of the keyboard or the pointer, and not with the profile that saves power.
  "Sound in bars" shows what the speakers play, the low sounds on the left, while a player says that it plays: under the
  same rules, but for five minutes without a touch, since who listens leaves the machine alone, and with the profile that
  saves power it rests only on the battery, and says so. It is there, and listens, only then; the microphone is never read.
- **Keys**, bound in the compositor: an emoji picker, screenshots (all, a part, a part only copied,
  or to draw on with satty), a colour from the screen, and volume and brightness, which show their level for a moment.
- **Notifications** come up in a corner, with their buttons, and stay in the history. The settings say
  which corner, and after how many seconds they go; none goes while the pointer is on them.

```bash
./gradlew :examples:shell:runReleaseExecutableLinuxX64 -PrunArgs="--wallpaper"
```

`--wallpaper` draws the desktop's background from the start; without it, one appears when a
picture is chosen. `--panel launcher` starts with that panel or page open. While it runs,
`kpui-shell msg <command>` tells it what to do, for a compositor's key bindings: the name of a
panel or page opens and closes it, and there are `volume-up`, `brightness-down`, `play-pause`,
`do-not-disturb`, `windows`, `color-picker`, `lock` and more (a wrong one lists them all).

```bash
examples/shell/install/install.sh
```

installs it for the user: `~/.local/bin/kpui-shell` runs the shell and starts it again after a
crash, `kpui-shell stop` ends it. A single thing that fails inside it (a notification it cannot
read, a service that answers something else) does not end it: it is written into
`~/.local/state/kpui-shell/faults.log`, which is what to send along with a report, and the rest
goes on. What a compositor's configuration needs for it, the start with the session and a key for
each command, is in `install/hyprland.lua`, `install/sway.conf` and `install/niri.kdl`; for a
desktop that starts what `~/.config/autostart` holds (KDE Plasma, COSMIC, Wayfire),
`install/kpui-shell.desktop` goes there (labwc: the command into `~/.config/labwc/autostart`), and
its keys are set in the desktop's own settings. `install.sh` says at its end which of them fits
the desktop it ran in. Started with `KPUI_FRAME_LOG=<file>` it writes down when each of its
surfaces was asked for a picture and drew one, for a widget that stands still when it should move.

## On a phone

`kpui-shell --phone` is another shell for a small screen, made of the same model: a status bar
that a finger pulls down for the quick settings, what plays and the notifications, which a swipe
to the side takes away; a home screen with a dock and, on a swipe up, all the apps; a strip at the
foot, from which a swipe up leads home, or to the apps that run where the finger rests on its way;
and a lock screen. `kpui-shell phone-demo` shows all of it in a window, with made-up apps and
nothing behind the switches (PIN 1234, password `kpui`).

```bash
./gradlew :examples:shell:runReleaseExecutableLinuxX64 -PrunArgs=phone-demo
```

- It **opens to a PIN, to the password** of the account, or to either. `kpui-shell pin` sets a PIN,
  `kpui-shell pin off` forgets it; its hash is in `~/.local/state/kpui-shell/pin`, made by
  libcrypt as the system's passwords are. After five wrong ones in a row each further try has to
  wait, 30 seconds first and up to an hour. Without a PIN and without PAM a swipe opens it.
- The lock screen is **no real lock yet**: a surface over the others, since phoc, the compositor
  of Phosh, has no ext-session-lock. Whoever can make the shell crash is in. It is on every screen,
  also one that is plugged in meanwhile, and there before anything else at the start. It shows which
  apps have something to say, not what.
- It needs a compositor with wlr-layer-shell and was tried in phoc 0.59, not on a phone.
- `kpui-shell msg` takes `home`, `windows`, `launcher`, `notifications`, `lock`, `close` and the
  commands that are not about the desktop's panels.
- The **apps that run** are cards, the one used last first: a tap goes to one, a swipe up closes it.
  An app that is open is gone back to and not started again, and one that starts shows its icon
  until its window is there. Which windows are open comes from wlr-foreign-toplevel-management,
  their pictures from the protocol phoc has for Phosh; elsewhere a card has the app's icon. The
  pictures are made when the cards are shown and are gone with them.
- Missing: calls and SMS, turning the screen, a cutout's place in the status bar.

## Locking

`kpui-shell msg lock`, or `kpui-shell lock` when the shell does not run, locks the session
(ext-session-lock) with a lock screen on every monitor: the time, what plays, and a field for the
password, which PAM checks. The service is `kpui-shell` if `/etc/pam.d` has one, else
`system-auth`, `common-auth` or `login`; an empty password is never asked about, since wrong
tries may lock the account. The shell also locks before the machine sleeps, which waits for it,
and when logind asks for it (`loginctl lock-session`).

The lock screen is a process of its own. The session stays locked whatever happens to the shell,
and should the lock screen itself crash, it is started again; Hyprland lets the new one take over
only with `misc.allow_session_lock_restore`, which `install/hyprland.lua` sets. `pkill -USR1 -f
lock-screen` opens the session, for a way in from another terminal.

A command in `KPUI_SHELL_LOCK` locks instead; locking before sleep is then its business too.
Where the lock screen cannot lock (no PAM), hyprlock or swaylock is used where one is installed,
before sleep too. If nothing locked, a notification says "Not locked" and stays: a desk that
only seems locked is worse than one that says it is open.

Installing a new build while the shell runs changes nothing for locking: the running shell
starts the lock screen of the new one.

A session can add to the start script in `~/.config/kpui-shell/session.sh`: a program that runs
beside the shell, what takes over when the shell crashed three times in a row, and what
`kpui-shell msg` does meanwhile. `install/noctalia` is such an addition, for the noctalia shell
as what to fall back on; until it has to, the lock is this shell's own:

```bash
mkdir -p ~/.config/kpui-shell && cp examples/shell/install/noctalia/session.sh ~/.config/kpui-shell/
```

Another bar can keep running: the compositor puts one below the other. The notifications then go
to whichever started first, and come here when that one ends or gives them up.

## Compositors

The shell needs a compositor with wlr-layer-shell, which is every Wayland desktop but GNOME's.
What Wayland has no common words for is asked of each compositor in its own way (`Desktop` in
`linuxMain`), found by what it puts into the environment; `KPUI_SHELL_DESKTOP` (`hyprland`, `sway`,
`niri` or `wayland`) chooses instead.

| | Hyprland | Sway | niri | others (KDE Plasma, labwc, river, Wayfire, COSMIC) |
| --- | --- | --- | --- | --- |
| Workspaces, window title, dock, window switcher, keyboard layout | its sockets | its IPC | its IPC | not shown |
| Monitors | written to its configuration | while it runs (`output`) | while it runs (`niri msg output`) | while it runs, with `wlr-randr` |
| Night light | its colour matrix | gamma curves (wlr-gamma-control) | the same | the same, where there is the protocol (not KDE) |
| Screens off when idle | `dpms` | `output * power off` | its action | wlr-output-power-management, or `kscreen-doctor` |
| Log out | its `exit` | its `exit` | its `Quit` | `loginctl terminate-session` |

Applications are started by Hyprland itself, elsewhere in a session of their own (`setsid`), so
that they outlive the bar. Where the monitors are changed while the compositor runs, they are as
before once it starts again: what is to stay belongs in its own configuration. niri numbers its
workspaces on each monitor, and the bar shows those numbers; Sway's workspaces with a name and no
number are not shown. Locking needs ext-session-lock, which KDE lacks: there `loginctl
lock-session` asks KDE's own lock screen. Besides Hyprland it was tried in Sway 1.12, niri 26.04,
labwc 0.20, Wayfire 0.11, KDE Plasma 6.8 and COSMIC 1.12.0; what Sway and niri answer is also read in
`CompositorsTest`. A compositor started as a window inside another one takes that one's
environment along, `HYPRLAND_INSTANCE_SIGNATURE` too: there `KPUI_SHELL_DESKTOP` says which it is.

## What it needs

For 64-bit ARM it is cross-compiled against the packages the root project fetches, as the native
gallery is, not against the machine's own: `./gradlew :examples:shell:linkReleaseExecutableLinuxArm64`.
`install.sh` installs the x86-64 one.

Building takes libsystemd's library (for D-Bus). The rest uses the tools a Wayland desktop has, and what is missing is left out: `pactl` (and `parec`, which
comes with it, for the sound's bars), `brightnessctl`, `ddcutil` for the brightness of monitors on a cable, `nmcli`, `wl-clipboard`,
`curl`, `grim`, `slurp` and `satty` for screenshots, `hyprpicker` for colours (or else `slurp`, `grim` and `magick`), `wlr-randr` for the
monitors outside Hyprland, Sway and niri, and `magick` and `rsvg-convert` for pictures
that are not PNG. The names of the emoji come from the list `KPUI_SHELL_EMOJI` names (JSON,
`[{"emoji", "name", "keywords"}]`) or from noctalia's where that is installed. Settings are in
`~/.local/state/kpui-shell`, shrunk icons and wallpapers in `~/.cache/kpui-shell`, where one that was not
used for 30 days goes. Nothing of any other picture gets onto the disk: a notification's, a screenshot's or
a copied one's is made smaller in `$XDG_RUNTIME_DIR` and removed once it is read, and a cover from the web
stays there for an hour after it was last shown. Only a player's cover is fetched from the web. Those of the first 40 wallpapers
of a folder are made ahead, one after the other and at the lowest priority; they take some megabytes each. Wallpapers are the
pictures in the folder chosen in the wallpaper panel; without one, or while it is not there, in
the folder `KPUI_SHELL_WALLPAPERS` names or `Wallpapers` in the user's pictures folder.
Screenshots go to `Screenshots` there.

- The **clipboard's** history is only in memory, its pictures in `$XDG_RUNTIME_DIR`; what a
  password manager marks as secret is left out.
- The **weather** is Open-Meteo's, for the time zone's city until another place is named. No
  service is asked where the machine is.
- **Monitors** are written, in Hyprland, to `~/.config/hypr/config/monitors.lua` (or
  `KPUI_SHELL_MONITORS`), of which only the `hl.monitor` blocks change; elsewhere they are changed
  while the compositor runs. Unless kept within 15 seconds, they are made as they were.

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
`pactl` says, `Hearing` what the speakers play (through `parec`, for the desktop's bars, which `Spectrum`
works out in common code), `Pictures` icons and covers.

A bar runs all day, so it does nothing while nothing happens: what it shows follows what the
system tells (D-Bus signals, `pactl subscribe`, the compositor's events, the kernel for the backlight),
and what only a page of the control center shows (the processor's load, a song's position) is
read while that page is open. A tool such as `pactl` is started for the one thing that changed,
never just to look: starting one costs more than the bar itself does in seconds. Waiting is done
on the UI thread, whose loop sleeps until the next timer is due, and what blocks runs on threads
of the shell's own (`Threads`):
kotlinx.coroutines' pools wake each of their threads ten times a second on Kotlin/Native. Idle,
it takes 0.02 to 0.07 s of processor time a minute and wakes about three times a second
(measured in a Hyprland session on a laptop; 1.7 s and 275 times before it worked this way).
Kotlin's garbage collector, which comes every ten seconds even where there is nothing to collect,
is told to wait for garbage instead (`main`).

Right after the machine started, a service may answer late: systemd starts the one for the power
profiles only once everything else is up, the network included. So the windows and the
applications are read on a thread apart from the services, and the profiles by themselves; until
the compositor said which monitor is in use, a panel opened with a key is on the first.

With NVIDIA's driver there is a thread `[vkps] Update` in the process that wakes as often as the
screen refreshes, for 40 to 120 ms of processor time a minute on a 144 Hz screen (driver 620.85).
It is the driver's own, runs while nothing is drawn, and neither another present mode nor giving
the swapchain back stops it.

## Pairing over Bluetooth

The shell is BlueZ's agent (`BluetoothAgent`): what cannot be paired without the user is asked in the control
center, or in a notification while that is closed, since a phone may begin it too. A keyboard's code
is shown, with the digits typed on it so far; a phone's is compared; an old headset's PIN is typed.
A device that is refused is told so, and one that may connect does so without a question from then on.
Of several agents BlueZ asks the one that said last that it is the default one, so another
Bluetooth program that is open may be asked instead.

## The calendar's events

They are read from the folder the installed kpui Calendar keeps them in
(`~/.local/share/kpui/calendar`: a folder for each calendar, a file for each event), and the page
is as it was where there is none. Nothing is written there and nothing fetched: events are added,
changed, synced and reminded of in the app, which a click on one opens at it. Calendars switched
off in the app do not show; the birthdays it takes from the contacts are not shown yet.

`CalendarFolder` reads them with the app's own code for calendar files, series, exceptions and
time zones, compiled into the shell from `examples/apps`. That code asks Java's library for time zones,
so `java.util.TimeZone` is here once more, reading the system's `/usr/share/zoneinfo`. The files are looked at only while the
page is open, every five seconds, and parsed again only once they changed: 3000 events take a third of
a second the first time and 6 ms after that, on a thread that draws nothing.

## Several monitors

Every monitor has a bar and a wallpaper, also one that is plugged in later. A bar shows the
workspaces and the window's title of its own monitor, and a panel hangs from the bar it was
opened at. What comes up by itself, a panel opened with a key, a notification or a level, is on
the monitor in use. In the wallpaper panel one picture is chosen for all monitors or for one,
and after how many minutes another one of the folder fades in by itself (`wallpaper-next` does so at once).
"Another folder" there chooses where the pictures come from.

A monitor that shows the same as another gets a bar of its own once Mirror is None in the monitor
panel. Hyprland (0.57) keeps such a monitor from the programs until it was off for a moment, so the
panel switches it off and on again; who edits the configuration by hand does that with
`hyprctl eval 'hl.monitor({ output = "HDMI-A-1", disabled = true })'` and `hyprctl reload`. A
television that cuts off the edges, bar included, often shows them all in the resolution it likes
best, which is seldom the largest.

## What is missing

The name `org.freedesktop.ScreenSaver` on the session bus, through which some programs keep the
screen on while a video plays; those that tell the compositor are heard.
