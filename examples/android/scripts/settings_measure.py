#!/usr/bin/env python3
"""SE0 of docs/SETTINGS-ROADMAP.md: measures on a phone what kpui Settings counts on.

Two parts, the first one only reads:

1. **Pages.** For every page of Android's settings that kpui Settings opens (the rows that jump,
   the panels, the pages where an access is granted), which activity answers: AOSP's, Google's,
   Samsung's, or none. Asked with `cmd package query-activities`, so nothing opens on the phone.
   The current value of every settings key kpui reads or writes is noted as well.
2. **Writes** (`--write`). Each key kpui writes is set once from the shell to another value,
   read back, and checked against what the system shows (the brightness the display uses, the
   location service, battery saver, the night mode, the screen's rotation). Then the old value
   is put back and read again, and so is what the system changed along with it (`ALONG`).
   The shell may write any key, so this measures whether the system
   *follows* a key, not whether an app may write it. Writes change the phone: every key is asked
   for first unless `--yes`; the old values are put back even when the run is stopped with Ctrl-C.

The report lands in `examples/android/build/settings-measure/<time>/report.md`, as tables to copy
into the roadmap's SE0 section.

    python3 examples/android/scripts/settings_measure.py --serial emulator-5562
    python3 examples/android/scripts/settings_measure.py --serial R3CX80FJNNJ --write

A phone must be named with `--serial` whenever more than one is attached, so that a run meant for
an emulator never touches someone's phone. Python standard library only; needs `adb` on the path.
"""

import argparse
import datetime
import os
import re
import subprocess
import sys
import time

PACKAGE = "dev.kpui.examples.gallery"
OWN = "package:" + PACKAGE

# The pages AndroidPhoneSettings opens, in its order (SettingsActivity.kt: pages(), unlock(),
# openChannel()). Each row lists what is tried, first to last; `data` is the intent's URI.
PAGES = [
    ("Wi-Fi", [("android.settings.panel.action.WIFI", None), ("android.settings.WIFI_SETTINGS", None)]),
    ("Bluetooth", [("android.settings.BLUETOOTH_SETTINGS", None)]),
    ("Mobile data", [("android.settings.panel.action.INTERNET_CONNECTIVITY", None),
                     ("android.settings.DATA_ROAMING_SETTINGS", None), ("android.settings.WIRELESS_SETTINGS", None)]),
    ("Airplane mode", [("android.settings.AIRPLANE_MODE_SETTINGS", None), ("android.settings.WIRELESS_SETTINGS", None)]),
    ("NFC", [("android.settings.panel.action.NFC", None), ("android.settings.NFC_SETTINGS", None)]),
    ("Location", [("android.settings.LOCATION_SOURCE_SETTINGS", None)]),
    ("SIM cards", [("android.settings.MANAGE_ALL_SIM_PROFILES_SETTINGS", None),
                   ("android.settings.NETWORK_OPERATOR_SETTINGS", None), ("android.settings.WIRELESS_SETTINGS", None)]),
    ("Volume", [("android.settings.panel.action.VOLUME", None), ("android.settings.SOUND_SETTINGS", None)]),
    ("Sound and vibration", [("android.settings.SOUND_SETTINGS", None)]),
    ("Do not disturb", [("android.settings.ZEN_MODE_SETTINGS", None),
                        ("android.settings.ZEN_MODE_PRIORITY_SETTINGS", None), ("android.settings.SOUND_SETTINGS", None)]),
    ("Brightness", [("android.settings.DISPLAY_SETTINGS", None)]),
    ("Dark mode", [("android.settings.DARK_THEME_SETTINGS", None), ("android.settings.DISPLAY_SETTINGS", None)]),
    ("Battery", [("android.intent.action.POWER_USAGE_SUMMARY", None), ("android.settings.BATTERY_SAVER_SETTINGS", None)]),
    ("Storage", [("android.settings.INTERNAL_STORAGE_SETTINGS", None)]),
    ("Language", [("android.settings.LOCALE_SETTINGS", None)]),
    ("Keyboard", [("android.settings.INPUT_METHOD_SETTINGS", None)]),
    ("Date and time", [("android.settings.DATE_SETTINGS", None)]),
    ("Accessibility", [("android.settings.ACCESSIBILITY_SETTINGS", None)]),
    ("About phone", [("android.settings.DEVICE_INFO_SETTINGS", None)]),
    ("Software update", [("android.settings.SYSTEM_UPDATE_SETTINGS", None), ("android.settings.DEVICE_INFO_SETTINGS", None)]),
    ("Lock screen and biometrics", [("android.settings.SECURITY_SETTINGS", None)]),
    ("Privacy", [("android.settings.PRIVACY_SETTINGS", None), ("android.settings.SECURITY_SETTINGS", None)]),
    ("Accounts", [("android.settings.SYNC_SETTINGS", None)]),
    ("Default apps", [("android.settings.MANAGE_DEFAULT_APPS_SETTINGS", None)]),
    ("Notifications", [("android.settings.APP_NOTIFICATION_SETTINGS", None),
                       ("android.settings.APPLICATION_DETAILS_SETTINGS", OWN)]),
    ("A kind of notification", [("android.settings.CHANNEL_NOTIFICATION_SETTINGS", None)]),
    ("Permissions, an app's page", [("android.settings.APPLICATION_DETAILS_SETTINGS", OWN)]),
    ("All apps", [("android.settings.MANAGE_APPLICATIONS_SETTINGS", None), ("android.settings.APPLICATION_SETTINGS", None)]),
    ("All settings", [("android.settings.SETTINGS", None)]),
    ("Access: modify system settings", [("android.settings.action.MANAGE_WRITE_SETTINGS", OWN)]),
    ("Access: Do not disturb", [("android.settings.NOTIFICATION_POLICY_ACCESS_DETAIL_SETTINGS", OWN),
                                ("android.settings.NOTIFICATION_POLICY_ACCESS_SETTINGS", None)]),
    ("Access: usage", [("android.settings.USAGE_ACCESS_SETTINGS", OWN), ("android.settings.USAGE_ACCESS_SETTINGS", None)]),
    ("Access: all files", [("android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION", OWN),
                           ("android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION", None)]),
]


def observe_brightness(adb):
    m = re.search(r"Display Brightness=([0-9.]+)", adb.shell("dumpsys display"))
    return m and m.group(1)


def observe_rotation(adb):
    m = re.search(r"mUserRotationMode=(\w+)", adb.shell("dumpsys window"))
    return m and m.group(1)


def observe_font_scale(adb):
    m = re.search(r"mGlobalConfiguration=\{([0-9.]+) ", adb.shell("dumpsys window"))
    return m and m.group(1)


def observe_timeout(adb):
    m = re.search(r"mScreenOffTimeoutSetting=(\d+)", adb.shell("dumpsys power"))
    return m and m.group(1)


def observe_saver(adb):
    m = re.search(r"mSettingBatterySaverEnabled=(\w+)", adb.shell("dumpsys power"))
    return m and m.group(1)


def observe_location(adb):
    return adb.shell("cmd location is-location-enabled").strip()


def observe_night(adb):
    return adb.shell("cmd uimode night").strip()


def flip(old, on="1", off="0"):
    return off if old == on else on


# The keys kpui Settings reads or writes: namespace, key, its tier in the roadmap (B1 = an app
# with "Modify system settings", B2 = WRITE_SECURE_SETTINGS from a computer, read = read only),
# what to write in place of the old value, and how to see whether the system follows.
KEYS = [
    ("system", "screen_brightness", "B1", lambda old: str(40 if int(old or 0) > 100 else 200), observe_brightness),
    ("system", "screen_brightness_mode", "B1", lambda old: flip(old), None),
    ("system", "screen_off_timeout", "B1", lambda old: "60000" if old != "60000" else "30000", observe_timeout),
    ("system", "accelerometer_rotation", "B1", lambda old: flip(old), observe_rotation),
    ("system", "font_scale", "B1", lambda old: "1.15" if old != "1.15" else "1.0", observe_font_scale),
    ("system", "time_12_24", "B1", lambda old: "12" if old == "24" else "24", None),
    ("secure", "location_mode", "B2", lambda old: "0" if old != "0" else "3", observe_location),
    ("global", "low_power", "B2", lambda old: flip(old), observe_saver),
    ("global", "auto_time", "B2", lambda old: flip(old), None),
    ("global", "auto_time_zone", "B2", lambda old: flip(old), None),
    ("secure", "ui_night_mode", "SE5", lambda old: "1" if old == "2" else "2", observe_night),
    ("global", "airplane_mode_on", "read", None, None),
    ("global", "bluetooth_on", "read", None, None),
    ("global", "zen_mode", "read", None, None),
]


# What the system changes by itself when a key is written, and does not take back with it: a
# brightness set in adaptive mode moves the adaptive curve, and battery saver leaves a mark.
ALONG = {
    "screen_brightness": [("system", "screen_auto_brightness_adj")],
    "low_power": [("global", "low_power_sticky")],
}


class Adb:
    def __init__(self, serial):
        self.serial = serial

    def run(self, *args):
        # `adb shell` reads its standard input, and would swallow the answers to the questions.
        return subprocess.run(["adb", "-s", self.serial, *args], stdin=subprocess.DEVNULL,
                              capture_output=True, text=True, timeout=60).stdout

    def shell(self, command):
        return self.run("shell", command)

    def prop(self, name):
        return self.shell("getprop " + name).strip()

    def get(self, namespace, key):
        value = self.shell(f"settings get {namespace} {key}").strip()
        return None if value == "null" else value

    def put(self, namespace, key, value):
        if value is None:
            self.shell(f"settings delete {namespace} {key}")
        else:
            self.shell(f"settings put {namespace} {key} {value}")


def pick_serial(asked):
    lines = subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout.splitlines()[1:]
    serials = [line.split()[0] for line in lines if line.strip().endswith("device")]
    if asked:
        if asked not in serials:
            sys.exit(f"{asked} is not attached (attached: {', '.join(serials) or 'none'})")
        return asked
    if len(serials) != 1:
        sys.exit("name the phone with --serial: " + (", ".join(serials) or "none attached"))
    return serials[0]


def who(component):
    package = component.split("/")[0]
    if package.startswith(("com.samsung.", "com.sec.")):
        return "Samsung"
    if package.startswith("com.google."):
        return "Google"
    # Samsung's settings app keeps AOSP's package name, so this says which app, not whose.
    if package == "com.android.settings":
        return "Settings app"
    return package


def answering(adb, action, data):
    command = f"cmd package query-activities --brief -a {action}"
    if data:
        command += f" -d {data}"
    found = re.findall(r"^\s*([\w.]+/[\w.$]+)\s*$", adb.shell(command), re.M)
    return found[0] if found else None


def measure_pages(adb):
    rows = []
    for name, tries in PAGES:
        opened = None
        missed = []
        for action, data in tries:
            component = answering(adb, action, data)
            if component:
                opened = (action, data, component)
                break
            missed.append(action.rsplit(".", 1)[-1])
        if opened:
            action, data, component = opened
            short = action.rsplit(".", 1)[-1] + (" + package" if data else "")
            rows.append((name, short, f"{who(component)}: `{component}`", ", ".join(missed)))
        else:
            rows.append((name, "none", "**nothing answers**", ", ".join(missed)))
    return rows


def ask(question):
    try:
        return input(question + " [y/N] ").strip().lower() in ("y", "yes", "j", "ja")
    except EOFError:
        return False


def measure_writes(adb, yes, model):
    rows = []
    for namespace, key, tier, new_value, observe in KEYS:
        if new_value is None:
            continue
        old = adb.get(namespace, key)
        value = new_value(old)
        if not yes and not ask(f"Write {namespace} {key} = {value} on {model} (now {old}), and put {old} back?"):
            rows.append((key, tier, old, value, "skipped", "", ""))
            continue
        before = observe(adb) if observe else None
        along = [(ns, name, adb.get(ns, name)) for ns, name in ALONG.get(key, [])]
        try:
            adb.put(namespace, key, value)
            time.sleep(2)
            read = adb.get(namespace, key)
            after = observe(adb) if observe else None
        finally:
            adb.put(namespace, key, old)
            time.sleep(1)
            for ns, name, was in along:
                if adb.get(ns, name) != was:
                    adb.put(ns, name, was)
        back = adb.get(namespace, key)
        left = [f"{name}: {adb.get(ns, name)}" for ns, name, was in along if adb.get(ns, name) != was]
        kept = "yes" if read == value else f"no ({read})"
        follows = "" if observe is None else (f"{before} → {after}" + (" (no change)" if before == after else ""))
        restored = "yes" if back == old and not left else f"**no ({', '.join([str(back)] + left)})**"
        rows.append((key, tier, old, value, kept, follows, restored))
        print(f"  {namespace} {key}: kept {kept}, system {follows or '-'}, put back {restored}")
    return rows


def table(header, rows):
    lines = ["| " + " | ".join(header) + " |", "|" + "---|" * len(header)]
    lines += ["| " + " | ".join(str(cell if cell is not None else "") for cell in row) + " |" for row in rows]
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--serial", help="the phone or emulator; required when more than one is attached")
    parser.add_argument("--write", action="store_true", help="also write each key once and put it back")
    parser.add_argument("--yes", action="store_true", help="do not ask before each write")
    args = parser.parse_args()
    adb = Adb(pick_serial(args.serial))

    model = f"{adb.prop('ro.product.manufacturer')} {adb.prop('ro.product.model')}"
    oneui = adb.prop("ro.build.version.oneui")
    if oneui.isdigit():
        number = int(oneui)
        oneui = f"One UI {number // 10000}.{number // 100 % 100}"
    android = f"Android {adb.prop('ro.build.version.release')} (SDK {adb.prop('ro.build.version.sdk')})"
    when = datetime.datetime.now()
    print(f"{model}, {android}{', ' + oneui if oneui else ''}")

    report = [f"# kpui Settings measured on {model}", "",
              f"{android}{', ' + oneui if oneui else ''}, {when:%Y-%m-%d %H:%M}.", "",
              "## Pages", "", "Which activity answers each page kpui opens; the first that answers is opened.", ""]
    pages = measure_pages(adb)
    report.append(table(["Row", "Intent", "Activity", "Tried before, none answered"], pages))
    print(f"pages: {sum(1 for row in pages if row[1] != 'none')} of {len(pages)} answered")

    report += ["", "## Keys now", ""]
    report.append(table(["Key", "Tier", "Value"], [(f"{ns} {key}", tier, adb.get(ns, key)) for ns, key, tier, _, _ in KEYS]))

    if args.write:
        print("writes:")
        writes = measure_writes(adb, args.yes, model)
        report += ["", "## Writes", "",
                   "Each written from the shell, read back, compared with what the system shows, and put back.", ""]
        report.append(table(["Key", "Tier", "Old", "Written", "Kept", "System shows", "Put back"], writes))

    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "build", "settings-measure",
                       when.strftime("%Y%m%d-%H%M%S"))
    os.makedirs(out, exist_ok=True)
    path = os.path.normpath(os.path.join(out, "report.md"))
    with open(path, "w") as file:
        file.write("\n".join(report) + "\n")
    print("report: " + path)


if __name__ == "__main__":
    main()
