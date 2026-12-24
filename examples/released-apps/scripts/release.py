#!/usr/bin/env python3
"""The steps of a release of one app (docs/UPDATES-ROADMAP.md, R2; docs/RELEASING.md).

    release.py check launcher-v1.2.0                  the tag fits the version, which grew, and its texts are there
    release.py sign launcher in-unsigned.apk out.apk  signs with the release key and verifies the result
    release.py verify launcher out.apk                the APK is that app, in that version, signed with the release key

`.github/workflows/apps-release.yml` runs them; all of them run on any machine as well. The key
comes from the environment and is never given to Gradle:

    ANDROID_RELEASE_KEYSTORE           the PKCS12 keystore, base64 (or ANDROID_RELEASE_KEYSTORE_FILE, its path)
    ANDROID_RELEASE_KEYSTORE_PASSWORD  its password

Python standard library only; apksigner and aapt2 come from the Android SDK (ANDROID_HOME, or
sdk.dir in local.properties).
"""

import base64
import os
import re
import subprocess
import sys
import tempfile

MODULE = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
ROOT = os.path.abspath(os.path.join(MODULE, "..", ".."))
CERTIFICATE = os.path.join(MODULE, "release-certificate.sha256")
KEY_ALIAS = "kpui-release"
LOCALES = ("en-US", "de-DE")

# F-Droid cuts a changelog after this many characters and a summary after that many.
CHANGELOG_LIMIT = 500
SUMMARY_LIMIT = 80


def apps():
    return sorted(d for d in os.listdir(os.path.join(MODULE, "src"))
                  if os.path.isfile(os.path.join(MODULE, "src", d, "version.properties")))


def version_code(version):
    """The rule of R1, the same as in build.gradle.kts."""
    major, minor, patch = (int(part) for part in version.split("."))
    return major * 1_000_000 + minor * 1_000 + patch * 10


def version_of(app):
    values = {}
    with open(os.path.join(MODULE, "src", app, "version.properties"), encoding="utf-8") as file:
        for line in file:
            if "=" in line and not line.startswith("#"):
                key, value = line.strip().split("=", 1)
                values[key] = value
    return values["versionName"], int(values["versionCode"])


def listing(app, locale):
    return os.path.join(MODULE, "src", app, "fastlane", "metadata", "android", locale)


def parse_tag(tag):
    match = re.fullmatch(r"([a-z]+)-v(\d+\.\d+\.\d+)", tag)
    if not match:
        sys.exit(f"{tag} is not a tag of an app's release (<app>-v<major>.<minor>.<patch>)")
    return match.groups()


def released_versions(app):
    """The versions of [app] that have a tag, which is what a release starts from."""
    result = subprocess.run(["git", "-C", ROOT, "tag", "--list", f"{app}-v*"], capture_output=True, text=True, check=True)
    found = (re.fullmatch(rf"{app}-v(\d+\.\d+\.\d+)", tag) for tag in result.stdout.split())
    return [match.group(1) for match in found if match]


def text_problems(app, code):
    """What is missing or too long in the texts F-Droid and the GitHub Release show."""
    problems = []
    for locale in LOCALES:
        for name, limit in (("title.txt", 50), ("short_description.txt", SUMMARY_LIMIT), ("full_description.txt", 4000),
                            (f"changelogs/{code}.txt", CHANGELOG_LIMIT)):
            path = os.path.join(listing(app, locale), name)
            shown = os.path.relpath(path, ROOT)
            if not os.path.isfile(path):
                problems.append(f"{shown} is missing")
                continue
            with open(path, encoding="utf-8") as file:
                text = file.read().strip()
            if not text:
                problems.append(f"{shown} is empty")
            elif len(text) > limit:
                problems.append(f"{shown} has {len(text)} characters, {limit} are shown")
    return problems


def check(tag):
    app, version = parse_tag(tag)
    if app not in apps():
        sys.exit(f"{app} is not a released app; those are {', '.join(apps())}")
    name, code = version_of(app)
    problems = []
    if name != version:
        problems.append(f"the tag says {version}, src/{app}/version.properties {name}")
    if code != version_code(name):
        problems.append(f"versionCode of {name} is {version_code(name)}, not {code}")
    for earlier in released_versions(app):
        # Android installs an update only over a lower versionCode, and there is no way back.
        if earlier != version and version_code(earlier) >= code:
            problems.append(f"{app} {earlier} is out already, with versionCode {version_code(earlier)}; {name} has {code}")
    problems += text_problems(app, code)
    # F-Droid's main repository looks for the texts there and nowhere else in the source (R10).
    if not os.path.isdir(os.path.join(ROOT, "src", app, "fastlane")):
        problems.append("the link src to examples/released-apps/src is missing: F-Droid would show the app without its texts")
    if problems:
        sys.exit("\n".join(problems))
    print(f"{app} {name} ({code})")
    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
            out.write(f"app={app}\nversion={name}\ncode={code}\n")


def build_tool(name):
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    local = os.path.join(ROOT, "local.properties")
    if not sdk and os.path.isfile(local):
        with open(local, encoding="utf-8") as file:
            sdk = next((line.split("=", 1)[1].strip() for line in file if line.startswith("sdk.dir=")), None)
    if not sdk:
        sys.exit("no Android SDK: set ANDROID_HOME, or sdk.dir in local.properties")
    tools = os.path.join(sdk, "build-tools")
    numbered = [v for v in os.listdir(tools) if re.fullmatch(r"\d+(\.\d+)*", v)]
    newest = max(numbered, key=lambda v: [int(part) for part in v.split(".")])
    return os.path.join(tools, newest, name)


def pinned_certificate():
    with open(CERTIFICATE, encoding="utf-8") as file:
        return file.read().strip()


def certificates(apk):
    """The SHA-256 of the certificates that signed [apk]; stops where the signature is not valid."""
    result = subprocess.run([build_tool("apksigner"), "verify", "--verbose", "--print-certs", apk], capture_output=True, text=True)
    if result.returncode != 0:
        sys.exit(f"{apk}: {result.stdout}{result.stderr}")
    return set(re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})", result.stdout)), result.stdout


def verify(app, apk, certificate=None):
    """Stops unless [apk] is [app] in its current version, signed with the release key alone."""
    badging = subprocess.run([build_tool("aapt2"), "dump", "badging", apk], capture_output=True, text=True, check=True).stdout
    package = re.search(r"package: name='([^']*)' versionCode='([^']*)' versionName='([^']*)'", badging).groups()
    name, code = version_of(app)
    problems = []
    if package != (f"dev.kpui.{app}", str(code), name):
        problems.append(f"{apk} is {' '.join(package)}, not dev.kpui.{app} {code} {name}")
    if "application-debuggable" in badging:
        problems.append(f"{apk} is debuggable")
    found, output = certificates(apk)
    expected = certificate or pinned_certificate()
    if found != {expected}:
        problems.append(f"{apk} is signed with {', '.join(sorted(found)) or 'nothing'}, not with the release key ({expected})")
    # v3 is what lets the key be replaced one day without breaking updates.
    for scheme in ("v2", "v3"):
        if not re.search(rf"Verified using {scheme} scheme .*: true", output):
            problems.append(f"{apk} has no signature of scheme {scheme}")
    if problems:
        sys.exit("\n".join(problems))
    print(f"{apk}: dev.kpui.{app} {name} ({code}), signed with the release key")


def sign(app, unsigned, signed):
    if not os.environ.get("ANDROID_RELEASE_KEYSTORE_PASSWORD"):
        sys.exit("ANDROID_RELEASE_KEYSTORE_PASSWORD is not set")
    with tempfile.TemporaryDirectory() as folder:
        keystore = os.environ.get("ANDROID_RELEASE_KEYSTORE_FILE")
        if not keystore:
            encoded = os.environ.get("ANDROID_RELEASE_KEYSTORE") or sys.exit("ANDROID_RELEASE_KEYSTORE is not set")
            keystore = os.path.join(folder, "release.p12")
            with open(os.open(keystore, os.O_WRONLY | os.O_CREAT, 0o600), "wb") as file:
                file.write(base64.b64decode(encoded))
        # No v1: every phone the apps run on (Android 7) reads v2. The alignment stays as the
        # build left it, so that F-Droid's own build matches once the signature is copied over.
        subprocess.run([build_tool("apksigner"), "sign", "--ks", os.path.expanduser(keystore), "--ks-type", "PKCS12",
                        "--ks-key-alias", KEY_ALIAS, "--ks-pass", "env:ANDROID_RELEASE_KEYSTORE_PASSWORD",
                        "--v1-signing-enabled", "false", "--v2-signing-enabled", "true", "--v3-signing-enabled", "true",
                        "--alignment-preserved", "true", "--out", signed, unsigned], check=True)
    # apksigner writes this for incremental installs with adb; nobody downloads it.
    if os.path.exists(signed + ".idsig"):
        os.remove(signed + ".idsig")
    verify(app, signed)


def main():
    commands = {"check": (check, 1), "sign": (sign, 3), "verify": (verify, 2)}
    if len(sys.argv) < 2 or sys.argv[1] not in commands or len(sys.argv) != 2 + commands[sys.argv[1]][1]:
        sys.exit(__doc__)
    commands[sys.argv[1]][0](*sys.argv[2:])


if __name__ == "__main__":
    main()
