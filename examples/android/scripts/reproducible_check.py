#!/usr/bin/env python3
"""Whether two builds of the same commit give the same release APKs (docs/UPDATES-ROADMAP.md, R2).

F-Droid builds an app from its source and ships the project's own signed APK only when the two
match, so anything a build writes that depends on the machine, the path or the clock breaks
updates for everyone who switches between F-Droid and the project's repository. This builds the
committed HEAD twice, here and in a fresh worktree under a temporary path, both without Gradle's
build cache, and compares the APKs entry by entry (the signature aside, which depends on the
key): the development APK and those of the released apps, or one of them.

    python3 examples/android/scripts/reproducible_check.py
    python3 examples/android/scripts/reproducible_check.py --app clock --out clock.apk   # one released app, kept as clock.apk
    python3 examples/android/scripts/reproducible_check.py --keep   # keep the second worktree

Uncommitted changes are not in the second build, so commit first. Python standard library only.
"""

import argparse
import hashlib
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", ".."))
RELEASED = "examples/released-apps"
DEVELOPMENT_APK = "examples/android/build/outputs/apk/release/android-release.apk"

# What signing writes: it depends on the key, not on the build.
SIGNATURE_FILES = ("META-INF/MANIFEST.MF", ".SF", ".RSA", ".DSA", ".EC")


def is_signature(name):
    return name.startswith("META-INF/") and (name == SIGNATURE_FILES[0] or name.endswith(SIGNATURE_FILES[1:]))


def released_apps():
    """The flavors of examples/released-apps: each has its version in its folder."""
    sources = os.path.join(ROOT, RELEASED, "src")
    return sorted(d for d in os.listdir(sources) if os.path.isfile(os.path.join(sources, d, "version.properties")))


def targets(app):
    """The Gradle task and the APK of [app], or of everything where it is `None`."""
    released = {f":examples:released-apps:assemble{name.capitalize()}Release":
                f"{RELEASED}/build/outputs/apk/{name}/release/released-apps-{name}-release-unsigned.apk"
                for name in (released_apps() if app is None else [app])}
    return released if app else {":examples:android:assembleRelease": DEVELOPMENT_APK, **released}


def build(project, tasks):
    print(f"building in {project} ...", flush=True)
    result = subprocess.run([os.path.join(project, "gradlew"), "-q", "-p", project, "--no-build-cache", *tasks])
    if result.returncode != 0:
        sys.exit(f"the build in {project} failed")


def entries(apk):
    with zipfile.ZipFile(apk) as z:
        return [(i.filename, hashlib.sha256(z.read(i)).hexdigest(), i.compress_type)
                for i in z.infolist() if not is_signature(i.filename)]


def compare(a, b):
    """The differences between the two APKs' entries, in order, names and contents."""
    left, right = entries(a), entries(b)
    if left == right:
        return []
    problems = []
    names_left, names_right = [e[0] for e in left], [e[0] for e in right]
    for name in sorted(set(names_left) ^ set(names_right)):
        problems.append(f"only in the {'first' if name in names_left else 'second'} build: {name}")
    by_name = {e[0]: e for e in right}
    for entry in left:
        other = by_name.get(entry[0])
        if other is not None and other != entry:
            problems.append(f"differs: {entry[0]}")
    if not problems and names_left != names_right:
        problems.append("the same entries in another order")
    return problems


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--keep", action="store_true", help="keep the second worktree")
    parser.add_argument("--app", choices=released_apps(), help="only this released app")
    parser.add_argument("--out", help="where to copy the APK of --app when both builds agree")
    args = parser.parse_args()
    if args.out and not args.app:
        parser.error("--out needs --app")
    apks = targets(args.app)

    status = subprocess.run(["git", "-C", ROOT, "status", "--porcelain", "--untracked-files=no"],
                            capture_output=True, text=True).stdout
    if status.strip():
        print("note: uncommitted changes are in the first build only:\n" + status, flush=True)

    second = os.path.join(tempfile.mkdtemp(prefix="kpui-reproducible-"), "kpui")
    subprocess.run(["git", "-C", ROOT, "worktree", "add", "--detach", "-q", second, "HEAD"], check=True)
    try:
        local = os.path.join(ROOT, "local.properties")
        if os.path.isfile(local):
            shutil.copy(local, second)
        build(ROOT, apks)
        build(second, apks)
        failed = False
        for apk in apks.values():
            first_apk, second_apk = os.path.join(ROOT, apk), os.path.join(second, apk)
            name = os.path.basename(apk)
            problems = compare(first_apk, second_apk)
            with open(first_apk, "rb") as f1, open(second_apk, "rb") as f2:
                same_bytes = f1.read() == f2.read()
            # An unsigned APK has no signature to blame: F-Droid compares every byte.
            if not problems and not same_bytes and apk.endswith("-unsigned.apk"):
                problems = ["the entries are the same, their order, alignment or headers are not"]
            if problems:
                failed = True
                print(f"{name}: NOT reproducible")
                for problem in problems:
                    print("  " + problem)
            else:
                print(f"{name}: every entry is the same" + (", and so is the whole file" if same_bytes else ""))
        if failed:
            print("Unpack both APKs and diff the entries named above to see what a build wrote.")
            sys.exit(1)
        if args.out:
            shutil.copy(os.path.join(ROOT, *apks.values()), args.out)
    finally:
        if args.keep:
            print(f"second worktree kept at {second}")
        else:
            subprocess.run(["git", "-C", ROOT, "worktree", "remove", "--force", second])
            shutil.rmtree(os.path.dirname(second), ignore_errors=True)


if __name__ == "__main__":
    main()
