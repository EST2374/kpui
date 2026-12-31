#!/usr/bin/env python3
"""The steps of a release of the apps (docs/UPDATES-ROADMAP.md, R2; docs/RELEASING.md).

For the maintainer, who decides what goes out:

    release.py bump calculator minor [clock patch ...]  a branch, the next versions and drafts of their changelogs
    release.py pr [--dry-run]                           checks, commits, pushes and opens the pull request

`bump` takes major, minor, patch or a version such as 1.2.0, counted from the app's last release.
It opens the changelogs in $VISUAL or $EDITOR; each starts with a line "[draft] ...", and no
release goes out while one is left. Merging the pull request is the release: the workflow
`apps-tag.yml` makes the tag `<app>-v<version>` and starts `apps-release.yml`, which waits for the
maintainer's approval before it signs.

For the workflows, and to look at any time:

    release.py check launcher-v1.2.0                  the tag fits the version, which grew, and its texts are there
    release.py raised BASE [HEAD] [--check]           the tags of the apps whose version HEAD (or the files) raised over BASE
    release.py previous launcher                      the release an update of the launcher installs over, if any
    release.py tag launcher-v1.2.0 COMMIT             pushes the tag at COMMIT, unless it is there already
    release.py sign launcher in-unsigned.apk out.apk  signs with the release key and verifies the result
    release.py verify launcher out.apk                the APK is that app, in that version, signed with the release key

The key comes from the environment and is never given to Gradle:

    ANDROID_RELEASE_KEYSTORE           the PKCS12 keystore, base64 (or ANDROID_RELEASE_KEYSTORE_FILE, its path)
    ANDROID_RELEASE_KEYSTORE_PASSWORD  its password

Python standard library only; apksigner and aapt2 come from the Android SDK (ANDROID_HOME, or
sdk.dir in local.properties). Its tests are test_release.py beside it.
"""

import argparse
import base64
import json
import os
import re
import shlex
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

# Starts the lines of a changelog that `bump` wrote and nobody has rewritten yet. The text goes
# into the APK ("What's new") and to F-Droid as it is, so `check` refuses a release while one is left.
DRAFT = "[draft]"

# Where an app's own code is, for the draft of its changelog: the folder in examples/apps and the
# start of its Android classes' names. The photos are the gallery there.
CODE_NAMES = {"photos": "gallery"}

# Subjects of commits that say nothing to the people who use the app.
QUIET_COMMITS = re.compile(r"(chore\(release\)|Merge |docs|test|ci|build)\b")


def apps():
    return sorted(d for d in os.listdir(os.path.join(MODULE, "src"))
                  if os.path.isfile(os.path.join(MODULE, "src", d, "version.properties")))


def version_code(version):
    """The rule of R1, the same as in build.gradle.kts."""
    major, minor, patch = (int(part) for part in version.split("."))
    return major * 1_000_000 + minor * 1_000 + patch * 10


def git(*args, check=True):
    return subprocess.run(["git", "-C", ROOT, *args], capture_output=True, text=True, check=check).stdout.strip()


def version_file(app):
    return os.path.join(MODULE, "src", app, "version.properties")


def parse_version(text):
    values = {}
    for line in text.splitlines():
        if "=" in line and not line.startswith("#"):
            key, value = line.strip().split("=", 1)
            values[key] = value
    return values["versionName"], int(values["versionCode"])


def version_of(app, commit=None):
    """[app]'s version in the files, or at [commit]; None where the app has none there."""
    if commit is None:
        with open(version_file(app), encoding="utf-8") as file:
            return parse_version(file.read())
    path = os.path.relpath(version_file(app), ROOT)
    shown = subprocess.run(["git", "-C", ROOT, "show", f"{commit}:{path}"], capture_output=True, text=True)
    return parse_version(shown.stdout) if shown.returncode == 0 else None


def write_version(app, name):
    """Sets both lines of src/<app>/version.properties and keeps everything else in it."""
    path = version_file(app)
    with open(path, encoding="utf-8") as file:
        lines = file.read().splitlines()
    values = {"versionName": name, "versionCode": str(version_code(name))}
    lines = [f"{line.split('=', 1)[0]}={values[line.split('=', 1)[0]]}" if line.split("=", 1)[0] in values else line
             for line in lines]
    with open(path, "w", encoding="utf-8") as file:
        file.write("\n".join(lines) + "\n")


def listing(app, locale):
    return os.path.join(MODULE, "src", app, "fastlane", "metadata", "android", locale)


def changelog(app, locale, code):
    return os.path.join(listing(app, locale), "changelogs", f"{code}.txt")


def parse_tag(tag):
    match = re.fullmatch(r"([a-z]+)-v(\d+\.\d+\.\d+)", tag)
    if not match:
        sys.exit(f"{tag} is not a tag of an app's release (<app>-v<major>.<minor>.<patch>)")
    return match.groups()


def released_versions(app):
    """The versions of [app] that have a tag, which is what a release starts from."""
    found = (re.fullmatch(rf"{app}-v(\d+\.\d+\.\d+)", tag) for tag in git("tag", "--list", f"{app}-v*").split())
    return [match.group(1) for match in found if match]


def last_release(app, below=None):
    """The newest tagged version of [app], or the newest below the versionCode [below]."""
    versions = [v for v in released_versions(app) if below is None or version_code(v) < below]
    return max(versions, key=version_code) if versions else None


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
            if any(line.startswith(DRAFT) for line in text.splitlines()):
                problems.append(f"{shown} is still a draft: rewrite it and delete the lines that start with {DRAFT}")
            elif not text:
                problems.append(f"{shown} is empty")
            elif len(text) > limit:
                problems.append(f"{shown} has {len(text)} characters, {limit} are shown")
    return problems


def problems_of(tag):
    """Everything that stands in the way of releasing [tag] from the files as they are."""
    app, version = parse_tag(tag)
    if app not in apps():
        return [f"{app} is not a released app; those are {', '.join(apps())}"]
    name, code = version_of(app)
    problems = []
    if name != version:
        problems.append(f"the tag says {version}, src/{app}/version.properties {name}")
    _, minor, patch = (int(part) for part in name.split("."))
    if minor >= 1000 or patch >= 100:
        problems.append(f"{name} does not fit a versionCode: minor goes up to 999, patch to 99")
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
    return problems


def output(**values):
    """Hands [values] to the next steps of a GitHub Actions job."""
    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
            out.writelines(f"{key}={value}\n" for key, value in values.items())


def check(tag):
    problems = problems_of(tag)
    if problems:
        sys.exit("\n".join(problems))
    app, _ = parse_tag(tag)
    name, code = version_of(app)
    print(f"{app} {name} ({code})")
    output(app=app, version=name, code=code)


def raised(base, head=None):
    """The tags of the apps whose versionCode is higher at [head] (or in the files) than at [base].

    An app that [base] does not have is left out: adding an app releases nothing. Its first
    release is started by hand (docs/RELEASING.md).
    """
    tags = []
    for app in apps() if head is None else apps_at(head):
        before, after = version_of(app, base), version_of(app, head)
        if before and after and after[1] > before[1]:
            tags.append(f"{app}-v{after[0]}")
    return tags


def apps_at(commit):
    listed = git("ls-tree", "--name-only", f"{commit}:{os.path.relpath(os.path.join(MODULE, 'src'), ROOT)}", check=False)
    return [app for app in listed.split() if version_of(app, commit)]


def raised_command(base, head=None, checked=False):
    tags = raised(base, head)
    problems = [f"{tag}: {problem}" for tag in tags for problem in problems_of(tag)] if checked else []
    for tag in tags:
        print(tag)
    output(tags=" ".join(tags), apps=json.dumps([parse_tag(tag)[0] for tag in tags]))
    if problems:
        sys.exit("\n".join(problems))


def previous(app):
    """Prints the release an update of [app] in its current version installs over, or nothing."""
    version = last_release(app, below=version_of(app)[1])
    if version:
        print(version)
    output(version=version or "")


def tag(name, commit):
    """Pushes the tag [name] at [commit]. Running it again is harmless; a tag elsewhere stops it."""
    problems = problems_of(name)
    if problems:
        sys.exit("\n".join(problems))
    commit = git("rev-parse", f"{commit}^{{commit}}")
    remote = dict(reversed(line.split()) for line in git("ls-remote", "--tags", "origin", name, f"{name}^{{}}").splitlines())
    # An annotated tag names its own object, and with ^{} the commit it stands on.
    found = remote.get(f"refs/tags/{name}^{{}}") or remote.get(f"refs/tags/{name}")
    if found and found != commit:
        sys.exit(f"{name} is there already, on {found[:12]}, not on {commit[:12]}. A released version is never "
                 "made again: raise the version instead.")
    if found:
        print(f"{name} is there already, on {commit[:12]}")
        return
    git("push", "origin", f"{commit}:refs/tags/{name}")
    print(f"{name} pushed, on {commit[:12]}")


# --- Preparing a release ----------------------------------------------------------------------


def bumped(version, how):
    if re.fullmatch(r"\d+\.\d+\.\d+", how):
        return how
    major, minor, patch = (int(part) for part in version.split("."))
    if how == "major":
        return f"{major + 1}.0.0"
    if how == "minor":
        return f"{major}.{minor + 1}.0"
    if how == "patch":
        return f"{major}.{minor}.{patch + 1}"
    sys.exit(f"{how} is neither major, minor, patch nor a version such as 1.2.0")


def code_paths(app):
    """Pathspecs of what [app] is made of beside the framework, for the draft of its changelog."""
    name = CODE_NAMES.get(app, app)
    return [os.path.relpath(os.path.join(MODULE, "src", app), ROOT),
            f":(glob)examples/apps/src/*/kotlin/dev/kpui/examples/apps/{name}/**",
            f":(glob)examples/android/src/main/kotlin/dev/kpui/examples/android/{name.capitalize()}*.kt"]


def news(app, since):
    """The subjects of the commits that changed [app] since the tag of [since], as lines of a list."""
    commits = git("log", "--no-merges", "--format=%s", f"{app}-v{since}..HEAD", "--", *code_paths(app))
    lines = []
    for subject in commits.splitlines():
        if QUIET_COMMITS.match(subject):
            continue
        # "fix(apps): keep the history" says "Keep the history" to the people who use the app.
        text = re.sub(r"^[a-z]+(\([^)]*\))?!?:\s*", "", subject)
        line = f"- {text[:1].upper()}{text[1:]}"
        if line not in lines:
            lines.append(line)
    return lines


def draft(app, version, since, locale):
    """The changelog `bump` starts from: what to write, and the subjects of the app's commits."""
    if locale == "de-DE":
        head = (f"{DRAFT} Was {app} {version} Neues bringt, für die Leute, die die App benutzen, auf Deutsch und in "
                f"höchstens {CHANGELOG_LIMIT} Zeichen. Danach jede Zeile mit {DRAFT} löschen.")
    else:
        head = (f"{DRAFT} What is new in {app} {version}, for the people who use the app, in at most "
                f"{CHANGELOG_LIMIT} characters. Then delete every line that starts with {DRAFT}.")
    german = locale == "de-DE"
    lines = [head]
    commits = news(app, since) if since else []
    if not since:
        lines.append(f"{DRAFT} " + ("Die erste Veröffentlichung." if german else "Its first release."))
    elif commits:
        lines.append(f"{DRAFT} " + (f"Die Commits seit {app}-v{since}, zum Übersetzen:" if german
                                    else f"The commits since {app}-v{since}, to start from:"))
        lines += commits
    else:
        lines.append(f"{DRAFT} " + (f"Kein Commit seit {app}-v{since} hat den Code der App selbst geändert, "
                                    "vielleicht den von kpui." if german else
                                    f"No commit since {app}-v{since} touched the app's own code; the framework's may have."))
    return "\n".join(lines) + "\n"


def branch_name(planned):
    return "chore/release-" + "-".join(f"{app}-{version}" for app, version in planned)


def bump(pairs, edit=True, branch=True):
    if not pairs or len(pairs) % 2:
        sys.exit("bump takes an app and what to raise, once or more: bump calculator minor clock patch")
    if git("remote", check=False):
        # The tags say what is released; the branch starts from what is merged.
        git("fetch", "-q", "--tags", "origin", check=False)
    planned = []
    for app, how in zip(pairs[::2], pairs[1::2]):
        if app not in apps():
            sys.exit(f"{app} is not a released app; those are {', '.join(apps())}")
        since = last_release(app)
        if since is None and not re.fullmatch(r"\d+\.\d+\.\d+", how):
            name, _ = version_of(app)
            sys.exit(f"{app} has not been released yet, so there is nothing to count from. Its first release is "
                     f"{name} as it is (docs/RELEASING.md, \"The first release of an app\"), or give the version: "
                     f"bump {app} 1.0.0")
        version = bumped(since or "0.0.0", how)
        if since and version_code(version) <= version_code(since):
            sys.exit(f"{app} {since} is out already; {version} is not above it")
        planned.append((app, version, since))

    if branch and git("branch", "--show-current") == "main":
        start = "origin/main" if git("rev-parse", "-q", "--verify", "origin/main", check=False) else "main"
        name = branch_name([(app, version) for app, version, _ in planned])
        git("switch", "-c", name, "--no-track", start)
        print(f"on the branch {name}, from {start}")

    written = []
    for app, version, since in planned:
        write_version(app, version)
        code = version_code(version)
        for locale in LOCALES:
            path = changelog(app, locale, code)
            if not os.path.isfile(path):
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, "w", encoding="utf-8") as file:
                    file.write(draft(app, version, since, locale))
            written.append(path)
        print(f"{app} {version} ({code})")

    editor = os.environ.get("VISUAL") or os.environ.get("EDITOR")
    if edit and editor and sys.stdin.isatty():
        subprocess.run([*shlex.split(editor), *written])
    else:
        print("the changelogs to write:", *(os.path.relpath(path) for path in written), sep="\n  ")

    problems = [f"{app}-v{version}: {problem}" for app, version, _ in planned for problem in problems_of(f"{app}-v{version}")]
    if problems:
        print("\nbefore the pull request:", *problems, sep="\n  ")
    print(f"\nthen: python3 {os.path.relpath(__file__)} pr")
    return problems


def pr_body(tags):
    lines = ["## What and why", ""]
    lines.append("Releases " + ", ".join(f"{app} {version} (`{app}-v{version}`)" for app, version in map(parse_tag, tags)) + ".")
    lines += ["", "Once this is merged, \"Apps tag\" makes the tags and starts \"Apps release\", which builds, checks "
              "the update on an emulator and then waits for the maintainer's approval before it signs (docs/RELEASING.md).", ""]
    for app, version in map(parse_tag, tags):
        with open(changelog(app, "en-US", version_code(version)), encoding="utf-8") as file:
            lines += [f"### What is new in {app} {version}", "", file.read().strip(), ""]
    lines += ["## How it was verified", ""]
    lines += [f"- [x] `release.py check {tag}`" for tag in tags]
    lines += ["- CI checks the same and installs each new build over its last release on an emulator "
              "(`apps-release-check`, `apps-upgrade`).", ""]
    return "\n".join(lines)


def pr(dry_run=False):
    if git("remote", check=False):
        git("fetch", "-q", "--tags", "origin", check=False)
    base = "origin/main" if git("rev-parse", "-q", "--verify", "origin/main", check=False) else "main"
    tags = raised(git("merge-base", base, "HEAD"))
    if not tags:
        sys.exit(f"no app's version is above {base}: start with bump")
    problems = [f"{tag}: {problem}" for tag in tags for problem in problems_of(tag)]
    if problems:
        sys.exit("\n".join(problems))
    branch = git("branch", "--show-current")
    if branch in ("main", ""):
        sys.exit("a release goes through a pull request: switch to a branch first (bump makes one)")

    title = "chore(release): " + ", ".join(" ".join(parse_tag(tag)) for tag in tags)
    body = os.path.join(MODULE, "build", "release-pr.md")
    os.makedirs(os.path.dirname(body), exist_ok=True)
    with open(body, "w", encoding="utf-8") as file:
        file.write(pr_body(tags))
    paths = [os.path.relpath(p, ROOT) for app, _ in map(parse_tag, tags)
             for p in (version_file(app), os.path.join(MODULE, "src", app, "fastlane"))]
    steps = [["git", "-C", ROOT, "add", "--", *paths]]
    if git("status", "--porcelain", "--", *paths):
        steps.append(["git", "-C", ROOT, "commit", "-m", title, "--", *paths])
    steps.append(["git", "-C", ROOT, "push", "-u", "origin", branch])
    exists = not dry_run and subprocess.run(["gh", "pr", "view", branch, "--json", "url"], cwd=ROOT,
                                            capture_output=True).returncode == 0
    if not exists:
        steps.append(["gh", "pr", "create", "--base", "main", "--head", branch, "--title", title, "--body-file", body])
    for step in steps:
        print(shlex.join(step))
        if not dry_run:
            subprocess.run(step, cwd=ROOT, check=True)
    if dry_run:
        print(f"(nothing done; the text of the pull request is in {os.path.relpath(body)})")


# --- Signing ----------------------------------------------------------------------------------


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
    found, output_ = certificates(apk)
    expected = certificate or pinned_certificate()
    if found != {expected}:
        problems.append(f"{apk} is signed with {', '.join(sorted(found)) or 'nothing'}, not with the release key ({expected})")
    # v3 is what lets the key be replaced one day without breaking updates.
    for scheme in ("v2", "v3"):
        if not re.search(rf"Verified using {scheme} scheme .*: true", output_):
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


def main(argv=None):
    parser = argparse.ArgumentParser(prog="release.py", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True, metavar="command")
    command = commands.add_parser("bump", help="a branch, the next versions and drafts of their changelogs")
    command.add_argument("pairs", nargs="+", metavar="app how", help="an app and major, minor, patch or a version")
    command.add_argument("--no-edit", action="store_true", help="write the drafts without opening an editor")
    command.add_argument("--no-branch", action="store_true", help="stay on the branch that is checked out")
    command = commands.add_parser("pr", help="checks, commits, pushes and opens the pull request")
    command.add_argument("--dry-run", action="store_true", help="only say what it would do")
    commands.add_parser("check", help="the tag fits the version and its texts").add_argument("tag")
    command = commands.add_parser("raised", help="the tags of the apps whose version went up")
    command.add_argument("base")
    command.add_argument("head", nargs="?", help="a commit; without it the files as they are")
    command.add_argument("--check", action="store_true", help="and check each, as its release will")
    commands.add_parser("previous", help="the release an update installs over").add_argument("app")
    command = commands.add_parser("tag", help="pushes the tag of a release")
    command.add_argument("tag")
    command.add_argument("commit")
    command = commands.add_parser("sign", help="signs with the release key")
    for name in ("app", "unsigned", "signed"):
        command.add_argument(name)
    command = commands.add_parser("verify", help="the APK is the app, signed with the release key")
    command.add_argument("app")
    command.add_argument("apk")
    args = parser.parse_args(argv)
    try:
        run(args)
    except subprocess.CalledProcessError as failed:
        # A git that refuses (a switch over changed files, a push without access) says why itself.
        sys.exit(f"{shlex.join(failed.cmd)} failed:\n{failed.stderr or failed.stdout or ''}".rstrip())


def run(args):
    if args.command == "bump":
        sys.exit(1 if bump(args.pairs, edit=not args.no_edit, branch=not args.no_branch) else 0)
    elif args.command == "pr":
        pr(args.dry_run)
    elif args.command == "check":
        check(args.tag)
    elif args.command == "raised":
        raised_command(args.base, args.head, args.check)
    elif args.command == "previous":
        previous(args.app)
    elif args.command == "tag":
        tag(args.tag, args.commit)
    elif args.command == "sign":
        sign(args.app, args.unsigned, args.signed)
    elif args.command == "verify":
        verify(args.app, args.apk)


if __name__ == "__main__":
    main()
