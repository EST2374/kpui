#!/usr/bin/env python3
"""Whether two builds of the same commit give the same release APK (docs/UPDATES-ROADMAP.md, R2).

F-Droid builds an app from its source and ships the project's own signed APK only when the two
match, so anything a build writes that depends on the machine, the path or the clock breaks
updates for everyone who switches between F-Droid and the project's repository. This builds the
committed HEAD twice, here and in a fresh worktree under a temporary path, both without Gradle's
build cache, and compares the APKs entry by entry (the signature aside, which depends on the
key):

    python3 examples/android/scripts/reproducible_check.py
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
APK = "examples/android/build/outputs/apk/release/android-release.apk"

# What signing writes: it depends on the key, not on the build.
SIGNATURE_FILES = ("META-INF/MANIFEST.MF", ".SF", ".RSA", ".DSA", ".EC")


def is_signature(name):
    return name.startswith("META-INF/") and (name == SIGNATURE_FILES[0] or name.endswith(SIGNATURE_FILES[1:]))


def build(project):
    print(f"building the release APK in {project} ...", flush=True)
    result = subprocess.run([os.path.join(project, "gradlew"), "-q", "-p", project, "--no-build-cache",
                             ":examples:android:assembleRelease"])
    if result.returncode != 0:
        sys.exit(f"the build in {project} failed")
    return os.path.join(project, APK)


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
    args = parser.parse_args()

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
        first_apk = build(ROOT)
        second_apk = build(second)
        problems = compare(first_apk, second_apk)
        if problems:
            print("NOT reproducible:")
            for problem in problems:
                print("  " + problem)
            print("Unpack both APKs and diff the entries named above to see what a build wrote.")
            sys.exit(1)
        with open(first_apk, "rb") as f1, open(second_apk, "rb") as f2:
            same_bytes = f1.read() == f2.read()
        print("reproducible: every entry is the same" + (", and so is the signed APK" if same_bytes else ""))
    finally:
        if args.keep:
            print(f"second worktree kept at {second}")
        else:
            subprocess.run(["git", "-C", ROOT, "worktree", "remove", "--force", second])
            shutil.rmtree(os.path.dirname(second), ignore_errors=True)


if __name__ == "__main__":
    main()
