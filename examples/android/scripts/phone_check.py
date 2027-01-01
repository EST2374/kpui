#!/usr/bin/env python3
"""Smoke test of the example APK on an attached Android phone or emulator.

Builds the release APK of the current checkout, installs it with `install -r` (app data and the
launcher's saved dock stay), then drives the launcher and starts every example activity. It finds
what to tap through the accessibility tree (`uiautomator dump`), which kpui fills, so it does not
depend on the screen size or on which apps are installed.

Each check prints PASS or FAIL; screenshots and a report land in
`examples/android/build/phone-check/<time>/`. The exit code is the number of failed checks.

    python3 examples/android/scripts/phone_check.py               # build, install, check
    python3 examples/android/scripts/phone_check.py --no-build    # check what is installed
    python3 examples/android/scripts/phone_check.py --serial emulator-5554

The checks are regressions found on a Galaxy S24 (issues #113, #114, #115, popovers that vanished
in one frame after resting, submenus a tap closed again) plus "every activity starts without
crashing". Add a check here whenever a phone-only bug is fixed.

    python3 examples/android/scripts/phone_check.py --no-build --only popups

Python standard library only; needs `adb` on the path.
"""

import argparse
import datetime
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "dev.kpui.examples.gallery"
ACTIVITY_PREFIX = PACKAGE + "/dev.kpui.examples.android."
LAUNCHER = ACTIVITY_PREFIX + "LauncherActivity"
# Started one after the other to see that they come up and stay up. CallActivity is left out:
# it belongs to a call.
ACTIVITIES = ["MainActivity", "ChatActivity", "MusicActivity", "PhoneActivity",
              "MessagesActivity", "GalleryActivity", "NotesActivity", "CalendarActivity", "ViewerActivity", "HealthActivity"]
ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", ".."))


class Aborted(Exception):
    """Something other than kpui is on screen: the owner may be using the phone."""


class Phone:
    def __init__(self, serial, out_dir):
        self.serial = serial
        self.out_dir = out_dir
        size = self.shell("wm size").strip().split()[-1]
        self.width, self.height = (int(v) for v in size.split("x"))

    def adb(self, *args, binary=False):
        result = subprocess.run(["adb", "-s", self.serial, *args], capture_output=True)
        if binary:
            return result.stdout
        return result.stdout.decode(errors="replace")

    def shell(self, command):
        return self.adb("shell", command)

    def top_activity(self):
        dump = self.shell("dumpsys activity activities")
        match = re.search(r"topResumedActivity=ActivityRecord\{\S+ \S+ (\S+)", dump)
        return match.group(1) if match else ""

    def ensure_ours(self, what):
        """Stops the run when the phone shows another app, instead of tapping into it."""
        top = self.top_activity()
        if not top.startswith(PACKAGE + "/"):
            raise Aborted(f"{what}: '{top}' is in front, not kpui; the phone may be in use")
        return top

    def keyboard_shown(self):
        return "mInputShown=true" in self.shell("dumpsys input_method")

    def status_bar_bottom(self):
        dump = self.shell("dumpsys window")
        match = re.search(r"type=statusBars frame=\[\d+,\d+\]\[\d+,(\d+)\]", dump)
        return int(match.group(1)) if match else 0

    def keyboard_top(self):
        """Where the open keyboard begins, or the screen's bottom edge without one."""
        dump = self.shell("dumpsys window")
        match = re.search(r"type=ime frame=\[\d+,(\d+)\]\[\d+,\d+\][^\n]*visible=true", dump)
        return int(match.group(1)) if match else self.height

    def nodes(self):
        """The accessibility tree of the screen as dicts with text, class, hint and bounds."""
        self.shell("uiautomator dump /sdcard/kpui-check.xml")
        xml = self.shell("cat /sdcard/kpui-check.xml")
        self.shell("rm -f /sdcard/kpui-check.xml")
        start = xml.find("<?xml")
        if start < 0:
            return []
        result = []
        for node in ET.fromstring(xml[start:]).iter("node"):
            if node.get("package") != PACKAGE:
                continue
            l, t, r, b = (int(v) for v in re.findall(r"\d+", node.get("bounds", "[0,0][0,0]")))
            result.append({"text": node.get("text", ""), "class": node.get("class", ""),
                           "hint": node.get("hint", ""), "bounds": (l, t, r, b),
                           "selected": node.get("selected") == "true", "checked": node.get("checked") == "true"})
        return result

    def tap_node(self, node):
        l, t, r, b = node["bounds"]
        self.shell(f"input tap {(l + r) // 2} {(t + b) // 2}")

    def drag(self, distance, millis=600):
        """Scrolls the page by about `distance` pixels (positive: further down) without a fling."""
        x = self.width // 4
        y = self.height // 2 + distance // 2
        self.shell(f"input swipe {x} {y} {x} {y - distance} {millis}")

    def frames(self):
        """When each frame drawn since the last `reset_frames` was meant to show, in ms."""
        out = self.shell(f"dumpsys gfxinfo {PACKAGE} framestats")
        times = []
        for line in out.splitlines():
            cells = line.strip().split(",")
            # Rows of ---PROFILEDATA---: Flags,FrameTimelineVsyncId,IntendedVsync,...
            if len(cells) > 3 and cells[0].isdigit() and cells[2].isdigit():
                times.append(int(cells[2]) / 1e6)
        return sorted(times)

    def reset_frames(self):
        self.shell(f"dumpsys gfxinfo {PACKAGE} reset")

    def swipe_up(self):
        x = self.width // 2
        self.shell(f"input swipe {x} {int(self.height * 0.75)} {x} {int(self.height * 0.3)} 200")

    def key(self, name):
        self.shell(f"input keyevent {name}")

    def screenshot(self, name):
        path = os.path.join(self.out_dir, name + ".png")
        with open(path, "wb") as f:
            f.write(self.adb("exec-out", "screencap", "-p", binary=True))
        return path


class Report:
    def __init__(self, out_dir):
        self.lines = []
        self.failed = 0
        self.out_dir = out_dir

    def check(self, name, ok, detail=""):
        line = f"{'PASS' if ok else 'FAIL'}  {name}" + (f"  ({detail})" if detail else "")
        print(line, flush=True)
        self.lines.append(line)
        if not ok:
            self.failed += 1
        return ok

    def note(self, text):
        print("      " + text, flush=True)
        self.lines.append("      " + text)

    def save(self):
        with open(os.path.join(self.out_dir, "report.txt"), "w") as f:
            f.write("\n".join(self.lines) + "\n")


def wait_for(predicate, timeout=5.0, step=0.3):
    end = time.time() + timeout
    while time.time() < end:
        value = predicate()
        if value:
            return value
        time.sleep(step)
    return predicate()


def overlapping(boxes):
    """Pairs of boxes that share more than a pixel."""
    pairs = []
    for i, a in enumerate(boxes):
        for b in boxes[i + 1:]:
            if min(a[2], b[2]) - max(a[0], b[0]) > 1 and min(a[3], b[3]) - max(a[1], b[1]) > 1:
                pairs.append((a, b))
    return pairs


def pick_serial(requested):
    if requested:
        return requested
    if os.environ.get("ANDROID_SERIAL"):
        return os.environ["ANDROID_SERIAL"]
    lines = subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout.splitlines()
    devices = [l.split() for l in lines[1:] if l.strip()]
    unauthorized = [d[0] for d in devices if d[1] == "unauthorized"]
    ready = [d[0] for d in devices if d[1] == "device"]
    if unauthorized:
        sys.exit(f"{unauthorized[0]} is unauthorized: accept the USB debugging prompt on it")
    if len(ready) != 1:
        sys.exit(f"pick a device with --serial or ANDROID_SERIAL; attached: {ready or 'none'}")
    return ready[0]


def build_and_install(phone, debug, report):
    git = lambda *a: subprocess.run(["git", "-C", ROOT, *a], capture_output=True, text=True)
    git("fetch", "-q", "origin")
    # The phone may run the launcher as its daily home screen: a branch that lacks main would
    # take back fixes that are already there.
    if git("merge-base", "--is-ancestor", "origin/main", "HEAD").returncode != 0:
        sys.exit("this checkout does not contain origin/main: merge it first, or pass --no-build")
    variant = "Debug" if debug else "Release"
    print(f"building {variant.lower()} APK ...", flush=True)
    gradle = subprocess.run([os.path.join(ROOT, "gradlew"), "-q", "-p", ROOT,
                             f":examples:android:assemble{variant}"])
    if gradle.returncode != 0:
        sys.exit("build failed")
    apk = os.path.join(ROOT, "examples/android/build/outputs/apk", variant.lower(),
                       f"android-{variant.lower()}.apk")
    output = phone.adb("install", "-r", apk)
    if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in output:
        # The installed app was signed with another machine's key. Uninstalling would get past
        # this and lose the home screen, the settings and the roles, so say what to do instead.
        sys.exit("the installed app is signed with another key. Build with the key that signed it:\n"
                 "  KPUI_DEV_KEYSTORE=/path/to/that.keystore (docs/UPDATES-ROADMAP.md, R0).\n"
                 "Do not uninstall: that loses the launcher's layout, the settings and the roles.")
    if "INSTALL_FAILED_VERSION_DOWNGRADE" in output:
        # The versionCode follows kpui.version: this checkout is older than what is installed.
        sys.exit("the installed app is a newer version than this checkout (kpui.version in\n"
                 "gradle.properties). Build a current branch; do not uninstall.")
    report.check("install -r", "Success" in output, output.strip().splitlines()[-1])


def check_launcher(phone, report):
    is_home = PACKAGE in phone.shell("cmd role get-role-holders android.app.role.HOME")
    if is_home:
        phone.key("HOME")
    else:
        report.note("kpui is not the home app here; starting the launcher activity directly")
        phone.shell(f"am start -n {LAUNCHER}")
    # Right after an install the process is gone and another launcher may show for a moment.
    top = wait_for(lambda: phone.top_activity() == LAUNCHER and LAUNCHER, timeout=8)
    if not report.check("launcher comes up", top == LAUNCHER, phone.top_activity()):
        return
    time.sleep(1)
    phone.screenshot("01-home")

    phone.swipe_up()
    field = wait_for(lambda: next((n for n in phone.nodes() if n["class"].endswith("EditText")
                                   and n["hint"] == "Search apps"), None))
    apps = [n for n in phone.nodes() if n["class"].endswith("Button") and n["text"]]
    phone.screenshot("02-drawer")
    if not report.check("swipe up opens the drawer", field is not None and len(apps) >= 4,
                        f"{len(apps)} apps"):
        phone.key("HOME")
        return
    clash = overlapping([a["bounds"] for a in apps])
    report.check("drawer icons do not overlap", not clash, str(clash[:2]) if clash else "")

    phone.ensure_ours("search field")
    phone.tap_node(field)
    report.check("first tap on search opens the keyboard", wait_for(phone.keyboard_shown))
    phone.key("BACK")
    report.check("back closes the keyboard", wait_for(lambda: not phone.keyboard_shown()))
    field = next((n for n in phone.nodes() if n["hint"] == "Search apps"), None)
    if report.check("drawer stays open after the keyboard closes", field is not None):
        phone.ensure_ours("search field, second tap")
        phone.tap_node(field)
        report.check("second tap on search opens the keyboard again (#114)",
                     wait_for(phone.keyboard_shown))

        # "a" matches many apps everywhere, so the results need more than one row.
        phone.shell("input text a")
        time.sleep(1.2)
        nodes = phone.nodes()
        field = next((n for n in nodes if n["hint"] == "Search apps"), None)
        hits = [n["bounds"] for n in nodes if n["class"].endswith("Button") and n["text"]]
        phone.screenshot("03-search")
        # The field stands at the top or, by the launcher's settings, over the keyboard; the
        # results have what is left between the status bar and the keyboard.
        top_limit = phone.status_bar_bottom()
        bottom_limit = phone.keyboard_top()
        if field and field["bounds"][1] < phone.height // 4:
            top_limit = field["bounds"][3]
        elif field:
            bottom_limit = field["bounds"][1]
        report.check("search shows results", len(hits) > 0, f"{len(hits)} buttons")
        clash = overlapping(hits)
        report.check("results do not overlap (#113)", not clash, str(clash[:2]) if clash else "")
        cut = [b for b in hits if b[1] < top_limit or b[3] > bottom_limit]
        report.check("results are in the room the search field and the keyboard leave (#115)", not cut,
                     f"room from {top_limit} to {bottom_limit}"
                     + (f", outside: {cut[:2]}" if cut else ""))
    # Back out: keyboard, then the drawer; Home must be the launcher again.
    phone.key("BACK")
    time.sleep(0.5)
    phone.key("BACK" if not is_home else "HOME")
    time.sleep(1)


def scroll_to(phone, text, kind="Button", swipes=14):
    """Scrolls the page until an element with this text sits in the upper middle of the screen."""
    top, bottom = phone.height // 5, phone.height * 3 // 5
    for _ in range(swipes):
        phone.ensure_ours(f"looking for '{text}'")
        node = next((n for n in phone.nodes() if n["text"] == text
                     and n["class"].endswith(kind)), None)
        if node is None:
            phone.drag(phone.height // 3)
        elif node["bounds"][1] < top or node["bounds"][3] > bottom:
            phone.drag(node["bounds"][1] - phone.height * 2 // 5)
        else:
            return node
        time.sleep(0.8)
    return None


def labelled(node, text):
    """Whether the node says `text`; menu entries add their shortcut ("Rename F2")."""
    return node["text"] == text or node["text"].startswith(text + " ")


def shown(phone, text):
    return any(labelled(n, text) for n in phone.nodes())


def check_goes_out(phone, report, what, close, reopen, tries=5):
    """A popover left open for a while and then closed fades out over several frames.

    A phone draws no frames while nothing moves, and the time since the popover was last
    painted used to count as its way out: closed after a second, it vanished in one frame.

    Menus go out in 100 ms, dialogs in 150 ms (docs/LOOK.md): 12 and 18 frames at 120 Hz, 6 and
    9 at 60 Hz. An emulator on a busy computer drops some and draws three or four. What vanishes
    at once draws one or two, every time (measured with the system's animations turned off), so
    one try that shows the way out is enough, and only a popover that never does fails.
    """
    seen = []
    fades = False
    for attempt in range(tries):
        if attempt:
            phone.ensure_ours(f"{what}, opening it again")
            reopen()
        time.sleep(2.0)
        phone.ensure_ours(f"{what}, before closing it")
        phone.reset_frames()
        close()
        time.sleep(1.0)
        times = phone.frames()
        span = times[-1] - times[0] if times else 0.0
        seen.append(f"{len(times)} frames over {span:.0f} ms")
        fades = len(times) >= 4 and span >= 50
        if fades:
            break
    report.check(f"{what} closed after resting fades out over several frames", fades, ", ".join(seen))


def check_popups(phone, report):
    """Menus, submenus and dialogs of the component gallery, driven by touch."""
    component = ACTIVITY_PREFIX + "MainActivity"
    phone.shell(f"am start -n {component}")
    if not report.check("gallery comes up for the popover checks",
                        wait_for(lambda: phone.top_activity() == component, timeout=6),
                        phone.top_activity()):
        return
    time.sleep(1.0)
    # The gallery keeps its scroll position: fling back to the top, then look downwards.
    for _ in range(4):
        phone.ensure_ours("gallery, scrolling to the top")
        x = phone.width // 4
        phone.shell(f"input swipe {x} {phone.height // 4} {x} {phone.height * 3 // 4} 120")
        time.sleep(0.4)
    time.sleep(0.8)
    menu = scroll_to(phone, "Menu")
    heading = next((n for n in phone.nodes() if n["text"] == "Overlays"), None)
    if not report.check("the gallery's overlay buttons are found", menu is not None
                        and heading is not None):
        phone.key("BACK")
        return

    # A menu closed by a press outside it, on the section's heading.
    phone.tap_node(menu)
    if report.check("tapping Menu opens the menu", wait_for(lambda: shown(phone, "Rename"))):
        phone.screenshot("05-menu")
        check_goes_out(phone, report, "menu", lambda: phone.tap_node(heading), lambda: phone.tap_node(menu))
        report.check("the menu is gone afterwards", not shown(phone, "Rename"))

    # A tap on an entry with a submenu: the submenu used to close in the frame that opened it,
    # since the lifted finger left the pointer nowhere.
    phone.ensure_ours("menu, second time")
    phone.tap_node(menu)
    entry = wait_for(lambda: next((n for n in phone.nodes() if labelled(n, "Move to")), None))
    if report.check("the menu shows the entry 'Move to'", entry is not None):
        phone.ensure_ours("submenu entry")
        phone.tap_node(entry)
        time.sleep(1.0)
        inbox = next((n for n in phone.nodes() if labelled(n, "Inbox")), None)
        phone.screenshot("06-submenu")
        if report.check("a tapped submenu stays open after the finger lifts", inbox is not None):
            phone.ensure_ours("submenu item")
            phone.tap_node(inbox)
            report.check("its item can be chosen",
                         wait_for(lambda: shown(phone, "Move to Inbox"), timeout=3)
                         and not shown(phone, "Rename"))
        elif shown(phone, "Rename"):
            phone.tap_node(heading)
            time.sleep(0.5)

    # A dialog closed by a press on its scrim, above it.
    phone.ensure_ours("dialog button")
    dialog = next((n for n in phone.nodes() if n["text"] == "Dialog"), None)
    if dialog is not None:
        phone.tap_node(dialog)
    if report.check("tapping Dialog opens the dialog",
                    dialog is not None and wait_for(lambda: shown(phone, "Discard the draft?"))):
        phone.screenshot("07-dialog")
        top = phone.status_bar_bottom() + phone.height // 20
        check_goes_out(phone, report, "dialog",
                       lambda: phone.shell(f"input tap {phone.width // 2} {top}"),
                       lambda: phone.tap_node(dialog))
        report.check("the dialog is gone afterwards", not shown(phone, "Discard the draft?"))
    phone.key("BACK")
    time.sleep(0.5)


def check_activities(phone, report):
    crashes_before = phone.shell("logcat -d -b crash").count("FATAL EXCEPTION")
    for name in ACTIVITIES:
        component = ACTIVITY_PREFIX + name
        phone.shell(f"am start -n {component}")
        top = wait_for(lambda: phone.top_activity() == component, timeout=6)
        time.sleep(1.5)  # long enough for a crash in the first frames
        still = phone.top_activity() == component
        crashes = phone.shell("logcat -d -b crash").count("FATAL EXCEPTION")
        crash = crashes > crashes_before
        crashes_before = crashes
        report.check(f"{name} starts and stays up", bool(top) and still and not crash,
                     phone.top_activity() if not still else "")
        if name == "MainActivity":
            phone.screenshot("04-gallery")  # the component gallery shows no private data
        phone.key("BACK")
        time.sleep(0.5)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--serial", help="adb serial (default: ANDROID_SERIAL or the only device)")
    parser.add_argument("--no-build", action="store_true", help="check the installed APK")
    parser.add_argument("--debug", action="store_true", help="build and install the debug APK")
    parser.add_argument("--skip-activities", action="store_true",
                        help="leave out starting every activity")
    parser.add_argument("--only", action="append", choices=["launcher", "popups", "activities"],
                        help="run only these groups of checks (repeatable)")
    args = parser.parse_args()

    serial = pick_serial(args.serial)
    stamp = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    out_dir = os.path.join(ROOT, "examples/android/build/phone-check", stamp)
    os.makedirs(out_dir, exist_ok=True)
    phone = Phone(serial, out_dir)
    report = Report(out_dir)
    print(f"device {serial}, {phone.width}x{phone.height}; output in {out_dir}", flush=True)

    if not args.no_build:
        build_and_install(phone, args.debug, report)
    phone.shell("logcat -c -b crash")
    stay_on = phone.shell("settings get global stay_on_while_plugged_in").strip()
    phone.shell("svc power stayon usb")
    try:
        groups = args.only or ["launcher", "popups"] + ([] if args.skip_activities else ["activities"])
        if "launcher" in groups:
            check_launcher(phone, report)
        if "popups" in groups:
            check_popups(phone, report)
        if "activities" in groups:
            check_activities(phone, report)
        crash = phone.shell("logcat -d -b crash")
        report.check("no crash in the log", PACKAGE not in crash,
                     crash.strip().splitlines()[0] if PACKAGE in crash else "")
    except Aborted as e:
        report.check("run finished", False, str(e))
    finally:
        phone.shell(f"settings put global stay_on_while_plugged_in {stay_on or 0}")
        if PACKAGE in phone.shell("cmd role get-role-holders android.app.role.HOME"):
            phone.key("HOME")
        report.save()
    print(f"\n{report.failed} failed; screenshots and report in {out_dir}")
    sys.exit(min(report.failed, 100))


if __name__ == "__main__":
    main()
