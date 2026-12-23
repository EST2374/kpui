#!/usr/bin/env python3
"""Types through kpui's keyboard on an emulator, fast and with two fingers, and counts what arrives.

Builds the keyboard's APK and the typing check (`examples/keyboard-check`: a plain Android text
field, one of kpui's (`--kinds kpui`) and an instrumentation that injects touches as a touch
screen's, every finger with its own pointer id), installs both, chooses the keyboard and types a
built-in text of common words into the field at several speeds. For each run it prints how many letters were lost, doubled, changed
or out of order, how many touches landed in a gap between two keys, and how long a letter took
from its touch to the field (median, 95th percentile and the longest, in milliseconds; `space` is
the median for a space, from the moment its finger lifted or the next one came down).

    python3 examples/keyboard-android/scripts/typing_check.py --serial emulator-5560
    python3 examples/keyboard-android/scripts/typing_check.py --serial emulator-5560 --no-build \
        --speeds 60/80,30/50 --sigmas 0,9 --kinds plain,text

A speed is `interval/hold` in milliseconds: from one finger's touch to the next, and how long a
finger stays down (longer than the interval and two fingers overlap). A sigma is how far the
touches scatter around a key's middle, in dp (a thumb typing fast: about 9); they stay within the key's cell (the key and its
half of the gaps), where a keyboard has to type that key. `--keyboard current` types through
whichever keyboard is chosen, to compare with another one.

The serial is required and must be an emulator's unless `--phone` is given: the check types into
its own field only, but it takes the screen and chooses the keyboard. The exit code is 1 when a
run's field differs from what was typed; what arrived and when, touches the system refused, keys
that moved and the system's log lines about input are then kept in
`examples/keyboard-android/build/typing-check/`. Python standard library only; needs `adb` on the
path.
"""

import argparse
import datetime
import os
import re
import statistics
import subprocess
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", ".."))
KEYBOARD = "dev.kpui.keyboard/dev.kpui.examples.keyboard.android.KeyboardService"
CHECK = "dev.kpui.keyboard.check/.TypingCheck"


def adb(serial, *args):
    result = subprocess.run(["adb", "-s", serial, *args], capture_output=True)
    return result.stdout.decode(errors="replace") + result.stderr.decode(errors="replace")


def percentile(values, share):
    ordered = sorted(values)
    return ordered[min(len(ordered) - 1, int(round(share * (len(ordered) - 1))))]


def run(serial, **arguments):
    command = ["shell", "am", "instrument", "-w", "-r"]
    for name, value in arguments.items():
        command += ["-e", name, str(value)]
    output = adb(serial, *command, CHECK)
    result = {}
    name = None
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_RESULT: ") and "=" in line:
            name, value = line[len("INSTRUMENTATION_RESULT: "):].split("=", 1)
            result[name] = value
        elif line.startswith("INSTRUMENTATION_CODE"):
            name = None
        elif name is not None:
            result[name] += "\n" + line
    if not result:
        result["error"] = output
    return result


# What of the system's log says why a touch or a letter did not arrive. Only these: a phone's log
# holds what other apps write there.
LOGGED = re.compile(r"InputDispatcher|InputReader|InputTransport|InputMethodManagerService|InputMethodService|ImeTracker|KpuiKeyboard|ANR in|Watchdog")


def keep(serial, since, command, result):
    """Writes down everything known of a run that went wrong, for later; answers the file."""
    folder = os.path.join(ROOT, "examples/keyboard-android/build/typing-check")
    os.makedirs(folder, exist_ok=True)
    path = os.path.join(folder, datetime.datetime.now().strftime("%Y-%m-%d-%H%M%S") + ".txt")
    log = adb(serial, "logcat", "-d", "-v", "threadtime", "-T", since)
    with open(path, "w", encoding="utf-8") as file:
        file.write(command + "\n")
        for name, value in result.items():
            file.write(f"{name}: {value}\n")
        file.write("\n" + "\n".join(line for line in log.splitlines() if LOGGED.search(line)) + "\n")
    return os.path.relpath(path, ROOT)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--serial", required=True, help="the emulator's serial (adb devices)")
    parser.add_argument("--phone", action="store_true", help="allow a serial that is not an emulator's")
    parser.add_argument("--no-build", action="store_true", help="check what is installed")
    parser.add_argument("--variant", default="release", choices=["debug", "release"], help="the keyboard's build")
    parser.add_argument("--keyboard", default=KEYBOARD, help="the input method to choose, or 'current'")
    parser.add_argument("--speeds", default="150/60,80/100,60/80,40/60,30/50")
    parser.add_argument("--sigmas", default="0,9")
    parser.add_argument("--kinds", default="plain,text")
    parser.add_argument("--text", default="auto")
    parser.add_argument("--count", default=None, help="how many characters of the text")
    parser.add_argument("--seed", default="1")
    parser.add_argument("--verbose", action="store_true", help="print what arrived in each run")
    args = parser.parse_args()

    if not args.serial.startswith("emulator-") and not args.phone:
        sys.exit(f"{args.serial} is not an emulator; pass --phone to type on a phone")

    if not args.no_build:
        variant = args.variant.capitalize()
        subprocess.run(["./gradlew", f":examples:keyboard-android:assemble{variant}", ":examples:keyboard-check:assembleDebug", "-q"], cwd=ROOT, check=True)
        apk = os.path.join(ROOT, f"examples/keyboard-android/build/outputs/apk/{args.variant}/keyboard-android-{args.variant}.apk")
        check = os.path.join(ROOT, "examples/keyboard-check/build/outputs/apk/debug/keyboard-check-debug.apk")
        for path in (apk, check):
            out = adb(args.serial, "install", "-r", path)
            if "Success" not in out:
                sys.exit(f"install of {path} failed: {out}")
    if args.keyboard != "current":
        # An install of the chosen keyboard's package puts the system's own back: choose it again.
        adb(args.serial, "shell", "ime", "enable", args.keyboard)
        out = adb(args.serial, "shell", "ime", "set", args.keyboard)
        if "selected" not in out:
            sys.exit(f"could not choose {args.keyboard}: {out}")
    adb(args.serial, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb(args.serial, "shell", "wm", "dismiss-keyguard")

    failed = False
    print(f"{'kind':9}{'speed':>8}{'sigma':>6}{'typed':>6}{'gaps':>5}{'lost':>5}{'extra':>6}{'wrong':>6}{'swap':>5}{'median':>8}{'p95':>6}{'max':>6}{'space':>7}")
    for kind in args.kinds.split(","):
        for speed in args.speeds.split(","):
            interval, hold = speed.split("/")
            for sigma in args.sigmas.split(","):
                extra = {"count": args.count} if args.count else {}
                since = adb(args.serial, "shell", "date", "+%m-%d\\ %H:%M:%S.000").strip()
                command = f"kind={kind} interval={interval} hold={hold} sigma={sigma} seed={args.seed} text={args.text} count={args.count}"
                result = run(args.serial, kind=kind, interval=interval, hold=hold, sigma=sigma, seed=args.seed, text=args.text, **extra)
                if "error" in result:
                    print(f"{kind:9}{speed:>8}{sigma:>6}  failed: {result['error'].strip()}")
                    print(f"    kept in {keep(args.serial, since, command, result)}", flush=True)
                    failed = True
                    continue
                expected = result["expected"]
                differences = [d for d in result["differences"].split("; ") if d]
                # Where a keyboard corrects, it also writes a sentence's or a noun's capital: no slip.
                if kind not in ("plain", "password") and len(expected) == len(result["received"]):
                    capitals = sum(1 for want, got in zip(expected, result["received"]) if got != want and got == want.upper())
                    if expected == result["received"].lower():
                        expected = result["received"]
                        differences = []
                    result["wrong"] = str(max(0, int(result["wrong"]) - capitals))
                millis = [int(v) for v in result.get("letterMillis", "").split(",") if v]
                spaces = [int(v) for v in result.get("spaceMillis", "").split(",") if v]
                timing = f"{statistics.median(millis):>8.0f}{percentile(millis, 0.95):>6}{max(millis):>6}" if millis else f"{'-':>8}{'-':>6}{'-':>6}"
                timing += f"{statistics.median(spaces):>7.0f}" if spaces else f"{'-':>7}"
                print(f"{kind:9}{speed:>8}{sigma:>6}{result['typed']:>6}{result['inGaps']:>5}{result['lost']:>5}{result['extra']:>6}"
                      f"{result['wrong']:>6}{result['swapped']:>5}{timing}", flush=True)
                if expected != result["received"]:
                    failed = True
                    shown = differences if args.verbose else differences[:3]
                    more = len(differences) - len(shown)
                    print("    " + "; ".join(shown) + (f"; and {more} more" if more else ""))
                    print(f"    kept in {keep(args.serial, since, command, result)}", flush=True)
                if args.verbose:
                    print(f"    {result['received']}")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
