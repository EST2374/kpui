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

The checks are regressions found on a Galaxy S24 (issues #113, #114, #115) plus "every activity
starts without crashing". Add a check here whenever a phone-only bug is fixed.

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
              "MessagesActivity", "GalleryActivity", "NotesActivity"]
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
                           "hint": node.get("hint", ""), "bounds": (l, t, r, b)})
        return result

    def tap_node(self, node):
        l, t, r, b = node["bounds"]
        self.shell(f"input tap {(l + r) // 2} {(t + b) // 2}")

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
        top_limit = phone.status_bar_bottom()
        bottom_limit = field["bounds"][1] if field else phone.height
        report.check("search shows results", len(hits) > 0, f"{len(hits)} buttons")
        clash = overlapping(hits)
        report.check("results do not overlap (#113)", not clash, str(clash[:2]) if clash else "")
        cut = [b for b in hits if b[1] < top_limit or b[3] > bottom_limit]
        report.check("results sit between status bar and search field (#115)", not cut,
                     f"status bar ends at {top_limit}, field at {bottom_limit}"
                     + (f", outside: {cut[:2]}" if cut else ""))
    # Back out: keyboard, then the drawer; Home must be the launcher again.
    phone.key("BACK")
    time.sleep(0.5)
    phone.key("BACK" if not is_home else "HOME")
    time.sleep(1)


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
                        help="only the launcher checks")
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
        check_launcher(phone, report)
        if not args.skip_activities:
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
