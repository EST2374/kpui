#!/usr/bin/env python3
"""Installs this checkout's build of a released app over its last release and looks what is left.

For the checklist before a tag (docs/RELEASING.md, R6 of docs/UPDATES-ROADMAP.md). On an emulator
it installs the previous release, fills it with data through its UI, installs the new build over
it with `adb install -r` and checks that the data, the granted permission, the home role and the alarms are
still there, that nothing crashed and that "What's new" shows until it is closed.

    upgrade_check.py clock                                   the last release from GitHub, and a new build
    upgrade_check.py clock --old a.apk --new b.apk           two APKs, signed or not
    upgrade_check.py clock launcher --serial emulator-5554   several apps, on this emulator

It removes the app first, so it refuses to run on a phone. Neither the release key nor a signed
build is needed: both APKs are signed afresh with a key made for the run, which leaves their
code as it is. Screenshots and a report land in
`examples/released-apps/build/upgrade-check/<time>/<app>/`; the exit code is the number of
failed checks.

Python standard library only; needs a JDK, `adb` on the path and the Android SDK's build tools.
"""

import argparse
import datetime
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

# The scripts import one another; their folders stay without a __pycache__ in the repository.
sys.dont_write_bytecode = True

import release  # noqa: E402

sys.path.insert(0, os.path.join(release.ROOT, "examples", "android", "scripts"))
import phone_check  # noqa: E402  (its folder has to be on the path first)

DOWNLOADS = "https://github.com/EST2374/kpui/releases/download"
ACTIVITIES = {"launcher": "LauncherActivity", "calculator": "CalculatorActivity",
              "clock": "ClockActivity", "photos": "GalleryActivity", "calendar": "CalendarActivity",
              "maps": "MapsActivity", "notes": "NotesActivity"}

# An emulator without KVM needs most of it, a fast one goes on as soon as the screen is there.
PATIENCE = 90


class Missing(Exception):
    """What the script looked for never came up."""


class App:
    """One app on the emulator: how it is started and what is on its screen."""

    def __init__(self, name, phone, report):
        self.name = name
        self.package = f"dev.kpui.{name}"
        self.phone = phone
        self.report = report

    def shell(self, command):
        return self.phone.shell(command)

    def start(self):
        """Brings the app to the front. A busy emulator loses a start now and then, so it asks again."""
        def shown():
            self.shell(f"am start -W -n {self.package}/dev.kpui.examples.android.{ACTIVITIES[self.name]}")
            activities = self.shell("dumpsys activity activities")
            return re.search(rf"ResumedActivity[:=] ?ActivityRecord\{{\S+ \S+ {re.escape(self.package)}/", activities)

        if not phone_check.wait_for(shown, timeout=PATIENCE, step=2):
            self.phone.screenshot("missing")
            raise Missing(f"{self.package} did not come to the front")

    def stop(self):
        self.shell(f"am force-stop {self.package}")

    def find(self, text):
        return next((n for n in self.phone.nodes() if n["text"] == text), None)

    def wait(self, text):
        """The element that says `text`, once it is there."""
        node = phone_check.wait_for(lambda: self.find(text), timeout=PATIENCE, step=1)
        if node is None:
            self.phone.screenshot("missing")
            raise Missing(f"'{text}' did not come up")
        return node

    def tap(self, text):
        self.phone.tap_node(self.wait(text))
        time.sleep(1)

    def screenshot(self, name):
        self.phone.screenshot(name)

    def version_code(self):
        found = re.search(r"versionCode=(\d+)", self.shell(f"dumpsys package {self.package}"))
        return int(found.group(1)) if found else None

    def crashes(self):
        log = self.phone.adb("logcat", "-b", "crash", "-d")
        return re.findall(rf"Process: {re.escape(self.package)}\b.*", log)


# --- What each app is filled with, and what has to be left of it ------------------------------
#
# `fill` runs in the old version. `untouched` runs after the update before anything opened the app,
# `check` with the new version on screen.


class Calculator:
    def fill(self, app):
        app.wait("7")
        for key in ("7", "×", "8", "="):
            app.tap(key)

    def untouched(self, app):
        pass

    def check(self, app):
        app.tap("History")
        entry = phone_check.wait_for(lambda: app.find("7×8 = 56"), timeout=PATIENCE, step=1)
        app.report.check("the calculation is in the history", entry is not None)
        app.tap("History")


class Clock:
    def fill(self, app):
        app.tap("Add")
        app.tap("Save")
        app.wait("Add")
        self.shown = self.times(app)
        app.report.check("the old version arms its alarm", self.armed(app) and bool(self.shown), str(self.shown))

    @staticmethod
    def times(app):
        """The alarms in the list: "7:00 AM Tomorrow", without the day, which midnight changes."""
        found = (re.match(r"\d{1,2}:\d{2}( [AP]M)?", n["text"]) for n in app.phone.nodes())
        return [match.group() for match in found if match]

    @staticmethod
    def armed(app):
        """Whether the system has an alarm of the app now; its statistics name past ones too."""
        return re.search(rf"Alarm\{{\S+ type 0 .*{re.escape(app.package)}\}}", app.shell("dumpsys alarm")) is not None

    def untouched(self, app):
        # Nobody opens the clock after an update that ran at night.
        armed = phone_check.wait_for(lambda: self.armed(app), timeout=PATIENCE, step=2)
        app.report.check("the alarm is armed before anyone opens the app", armed)

    def check(self, app):
        app.wait("Add")
        now = self.times(app)
        app.report.check("the alarm is in the list", now == self.shown, str(now))


class Launcher:
    HOME = "android.app.role.HOME"

    def fill(self, app):
        app.shell(f"cmd role add-role-holder --user 0 {self.HOME} {app.package}")
        app.phone.key("HOME")
        self.open_settings(app)
        app.tap("Centred")
        app.tap("Close")
        app.tap("Done")
        time.sleep(3)
        self.icons = self.home(app)
        app.screenshot("old-home")

    @staticmethod
    def open_settings(app):
        phone_check.wait_for(lambda: Launcher.home(app), timeout=PATIENCE, step=1)
        x, y = app.phone.width // 2, app.phone.height * 2 // 5
        app.shell(f"input swipe {x} {y} {x} {y} 1500")
        app.tap("Settings")
        app.wait("Centred")

    @staticmethod
    def home(app):
        """The icons on the page and in the dock, without the clock, which goes on."""
        return sorted(n["text"] for n in app.phone.nodes()
                      if n["class"].endswith("Button") and n["text"] and not re.search(r"\d", n["text"]))

    def untouched(self, app):
        # What the Home key starts; "cmd role" can name the holder on newer versions only.
        home = app.shell("cmd package resolve-activity --brief -a android.intent.action.MAIN"
                         " -c android.intent.category.HOME").strip().splitlines()[-1]
        app.report.check("it is still the home app", home.startswith(app.package + "/"), home)
        app.phone.key("HOME")

    def check(self, app):
        icons = phone_check.wait_for(lambda: self.home(app) == self.icons and self.icons, timeout=PATIENCE, step=2)
        app.report.check("the home screen is as it was", bool(icons), f"{len(self.icons)} icons")
        self.open_settings(app)
        app.report.check("the clock is still centred", app.wait("Centred")["selected"])


class Photos:
    PICTURE = "/storage/emulated/0/Pictures/kpui-upgrade.png"

    def fill(self, app):
        app.phone.adb("push", os.path.join(release.listing("photos", "en-US"), "images", "icon.png"), self.PICTURE)
        # A pushed file stays "pending" and hidden until it is scanned.
        app.shell(f"content call --uri content://media/ --method scan_file --arg {self.PICTURE}")
        for permission in ("READ_EXTERNAL_STORAGE", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"):
            # Which of them there are depends on the Android version; the others fail.
            app.shell(f"pm grant {app.package} android.permission.{permission}")
        app.stop()
        app.start()
        app.wait("Today")

    def untouched(self, app):
        pass

    def check(self, app):
        found = phone_check.wait_for(lambda: app.find("Today"), timeout=PATIENCE, step=1)
        app.report.check("the photos are there without asking for access again", found is not None)


class Calendar:
    def fill(self, app):
        for permission in ("READ_CALENDAR", "WRITE_CALENDAR"):
            app.shell(f"pm grant {app.package} android.permission.{permission}")
        app.stop()
        app.start()
        app.tap("Week")

    def untouched(self, app):
        pass

    def check(self, app):
        # The events are Android's; the page the calendar was left on is its own.
        # The week's number is headed "Week" too, so look for the tab: the one that can be selected.
        week = phone_check.wait_for(lambda: any(n["text"] == "Week" and n["selected"] for n in app.phone.nodes()),
                                    timeout=PATIENCE, step=1)
        app.report.check("it opens on the week, without asking for access again", bool(week) and app.find("Allow") is None)


class Maps:
    SWITCH = "Suggest places while typing"

    def suggests(self, app):
        """Whether the switch in the settings is on; its label is beside it as a text of its own."""
        app.tap("Map settings")
        app.wait(self.SWITCH)
        return next(((n["checked"], n) for n in app.phone.nodes()
                     if n["text"] == self.SWITCH and n["class"].endswith("Switch")), (None, None))

    def fill(self, app):
        on, switch = self.suggests(app)
        app.report.check("places are suggested until it is turned off", on is True)
        app.phone.tap_node(switch)
        time.sleep(1)
        app.tap("Back")

    def untouched(self, app):
        pass

    def check(self, app):
        on, _ = self.suggests(app)
        app.report.check("no places are suggested, as set before", on is False)
        app.tap("Back")


class Notes:
    TEXT = "Buymilk"

    def fill(self, app):
        app.tap("New note")
        app.shell(f"input text {self.TEXT}")
        time.sleep(1)
        app.tap("Back")
        app.report.check("the note is in the list", self.listed(app))

    def listed(self, app):
        return phone_check.wait_for(lambda: any(self.TEXT in n["text"] for n in app.phone.nodes()), timeout=PATIENCE, step=1)

    def untouched(self, app):
        pass

    def check(self, app):
        app.report.check("the note is still there", self.listed(app))


CHECKS = {"calculator": Calculator, "calendar": Calendar, "clock": Clock, "launcher": Launcher, "maps": Maps,
          "notes": Notes, "photos": Photos}


# --- The two APKs -----------------------------------------------------------------------------


def last_release(app, folder):
    """The newest release below this checkout's version, from GitHub."""
    subprocess.run(["git", "-C", release.ROOT, "fetch", "-q", "--tags", "origin"], check=True)
    _, code = release.version_of(app)
    path = os.path.join(folder, "old.apk")
    # A tag whose release run failed has no APK; the one before it is what people have.
    while version := release.last_release(app, below=code):
        name = f"dev.kpui.{app}_{release.version_code(version)}.apk"
        print(f"downloading {app} {version} ...", flush=True)
        try:
            urllib.request.urlretrieve(f"{DOWNLOADS}/{app}-v{version}/{name}", path)
            return path
        except urllib.error.HTTPError as error:
            if error.code != 404:
                raise
            print(f"{app}-v{version} has no APK", flush=True)
            code = release.version_code(version)
    sys.exit(f"{app} has no release below this checkout's version; give an APK with --old")


def new_build(app):
    print(f"building {app} ...", flush=True)
    subprocess.run([os.path.join(release.ROOT, "gradlew"), "-q", "-p", release.ROOT,
                    f":examples:released-apps:assemble{app.capitalize()}Release"], check=True)
    folder = os.path.join(release.MODULE, "build", "outputs", "apk", app, "release")
    return os.path.join(folder, next(f for f in os.listdir(folder) if f.endswith(".apk")))


def throwaway_key(folder):
    keystore = os.path.join(folder, "upgrade-check.p12")
    subprocess.run(["keytool", "-genkeypair", "-storetype", "PKCS12", "-keystore", keystore, "-alias", "check",
                    "-storepass", "upgrade-check", "-keyalg", "RSA", "-keysize", "2048", "-validity", "30",
                    "-dname", "CN=upgrade check"], check=True, capture_output=True)
    return keystore


def signed(apk, keystore, out):
    result = subprocess.run([release.build_tool("apksigner"), "sign", "--ks", keystore,
                             "--ks-pass", "pass:upgrade-check", "--out", out, apk], capture_output=True, text=True)
    if result.returncode != 0:
        sys.exit(f"{apk} cannot be signed: {result.stderr}")
    return out


# --- The run ----------------------------------------------------------------------------------


def install(app, apk, *flags):
    output = app.phone.adb("install", *flags, apk).strip()
    return "Success" in output, output.splitlines()[-1] if output else "no answer from adb"


def news_is_told_once(app):
    """"What's new" after the update (R5), closed for good by its button."""
    if app.name == "launcher":
        # Its settings are open, the only place where the launcher says it.
        again = lambda: (app.stop(), app.phone.key("HOME"), Launcher.open_settings(app))
    else:
        again = lambda: (app.stop(), app.start(), time.sleep(3))
    app.wait("What's new")
    app.screenshot("whats-new")
    app.tap("Close what's new")
    closed = phone_check.wait_for(lambda: not app.find("What's new"), timeout=PATIENCE, step=1)
    again()
    app.report.check("\"What's new\" shows after the update and stays closed", closed and not app.find("What's new"))


def run(app, old, new):
    report = app.report
    checks = CHECKS[app.name]()
    app.phone.adb("uninstall", app.package)
    app.phone.adb("logcat", "-b", "crash", "-c")
    if not report.check("the old version installs", *install(app, old)):
        return
    before = app.version_code()
    app.start()
    checks.fill(app)
    app.screenshot("old")
    report.check("a fresh install has no \"What's new\"", app.find("What's new") is None)

    if not report.check("the new version installs over it", *install(app, new, "-r")):
        return
    after = app.version_code()
    # The same version again proves nothing: Android installs it, and "What's new" stays away.
    report.check("the version went up", before is not None and after is not None and after > before, f"{before} to {after}")
    checks.untouched(app)
    app.start()
    checks.check(app)
    news_is_told_once(app)
    crashes = app.crashes()
    report.check("nothing crashed", not crashes, "; ".join(crashes))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("apps", nargs="+", choices=sorted(CHECKS), metavar="app", help=", ".join(sorted(CHECKS)))
    parser.add_argument("--old", help="the APK to start from, instead of the last release")
    parser.add_argument("--new", help="the APK to install over it, instead of a build of this checkout")
    parser.add_argument("--serial", help="the emulator, when more than one device is attached")
    args = parser.parse_args()
    if (args.old or args.new) and len(args.apps) > 1:
        parser.error("--old and --new are the APKs of one app")

    serial = phone_check.pick_serial(args.serial)
    kernel = subprocess.run(["adb", "-s", serial, "shell", "getprop ro.kernel.qemu; getprop ro.boot.qemu"],
                            capture_output=True, text=True).stdout.split()
    if "1" not in kernel:
        sys.exit(f"{serial} is not an emulator. This check removes the app and its data first.")

    # "System UI isn't responding" would lie over the app when the emulator is slow; the crashes of
    # the app are read from the log.
    subprocess.run(["adb", "-s", serial, "shell", "settings put global hide_error_dialogs 1"])

    started = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    failed = 0
    with tempfile.TemporaryDirectory() as folder:
        keystore = throwaway_key(folder)
        for name in args.apps:
            old = signed(args.old or last_release(name, folder), keystore, os.path.join(folder, f"{name}-old.apk"))
            new = signed(args.new or new_build(name), keystore, os.path.join(folder, f"{name}-new.apk"))
            out = os.path.join(release.MODULE, "build", "upgrade-check", started, name)
            os.makedirs(out)
            print(f"--- {name}", flush=True)
            report = phone_check.Report(out)
            app = App(name, phone_check.Phone(serial, out), report)
            # The helpers there look at one package only.
            phone_check.PACKAGE = app.package
            try:
                run(app, old, new)
            except Missing as missing:
                report.check("the check ran to its end", False, str(missing))
            finally:
                app.phone.adb("uninstall", app.package)
            report.save()
            print(f"screenshots and report: {os.path.relpath(out, release.ROOT)}")
            failed += report.failed
    sys.exit(failed)


if __name__ == "__main__":
    main()
