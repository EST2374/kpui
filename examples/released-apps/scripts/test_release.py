"""Tests of release.py, in throwaway git repositories laid out like this one.

    python3 -B -m unittest discover -s examples/released-apps/scripts -p 'test_*.py'

Standard library only, no network, no Android SDK: what needs those (sign, verify) runs in the
release workflow against the real key.
"""

import contextlib
import io
import json
import os
import subprocess
import sys
import tempfile
import unittest

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import release  # noqa: E402

TEXTS = {"title.txt": "Calculator", "short_description.txt": "Sums, and what they were",
         "full_description.txt": "A calculator that keeps its history."}


class Repository(unittest.TestCase):
    """A git repository with two released apps, the calculator at 0.1.0 tagged and the clock never released."""

    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.root = os.path.join(self.folder.name, "kpui")
        self.remote = os.path.join(self.folder.name, "origin.git")
        config = os.path.join(self.folder.name, "gitconfig")
        open(config, "w").close()
        environment = {"GIT_CONFIG_GLOBAL": config, "GIT_CONFIG_NOSYSTEM": "1",
                       "GIT_AUTHOR_NAME": "Test", "GIT_AUTHOR_EMAIL": "test@example.com",
                       "GIT_COMMITTER_NAME": "Test", "GIT_COMMITTER_EMAIL": "test@example.com",
                       "VISUAL": "", "EDITOR": ""}
        saved = {key: os.environ.get(key) for key in [*environment, "GITHUB_OUTPUT"]}
        self.addCleanup(lambda: [os.environ.pop(k, None) if v is None else os.environ.__setitem__(k, v)
                                 for k, v in saved.items()])
        os.environ.update(environment)
        os.environ.pop("GITHUB_OUTPUT", None)
        module = os.path.join(self.root, "examples", "released-apps")
        for name, value in (("ROOT", self.root), ("MODULE", module)):
            self.addCleanup(setattr, release, name, getattr(release, name))
            setattr(release, name, value)

        os.makedirs(os.path.join(module, "src"))
        os.symlink(os.path.join("examples", "released-apps", "src"), os.path.join(self.root, "src"))
        for app in ("calculator", "clock"):
            self.write(f"src/{app}/version.properties",
                       "# The version of the next or latest release of this app.\nversionName=0.1.0\nversionCode=1000\n")
            self.texts(app, 1000, "The first version.")
        self.git("init", "-q", "-b", "main")
        self.commit("feat(apps): the released apps")
        subprocess.run(["git", "init", "-q", "--bare", self.remote], check=True)
        self.git("remote", "add", "origin", self.remote)
        self.git("tag", "calculator-v0.1.0")
        self.git("push", "-q", "origin", "main", "--tags")

    def git(self, *args):
        return subprocess.run(["git", "-C", self.root, *args], capture_output=True, text=True, check=True).stdout.strip()

    def path(self, name):
        return os.path.join(release.MODULE, name)

    def write(self, name, text):
        os.makedirs(os.path.dirname(self.path(name)), exist_ok=True)
        with open(self.path(name), "w", encoding="utf-8") as file:
            file.write(text)

    def read(self, name):
        with open(self.path(name), encoding="utf-8") as file:
            return file.read()

    def texts(self, app, code, news):
        for locale in release.LOCALES:
            for name, text in TEXTS.items():
                self.write(f"src/{app}/fastlane/metadata/android/{locale}/{name}", text + "\n")
            self.write(f"src/{app}/fastlane/metadata/android/{locale}/changelogs/{code}.txt", news + "\n")

    def commit(self, message, *paths):
        if paths:
            for name, text in paths:
                os.makedirs(os.path.dirname(os.path.join(self.root, name)), exist_ok=True)
                with open(os.path.join(self.root, name), "w", encoding="utf-8") as file:
                    file.write(text)
        self.git("add", "-A")
        self.git("commit", "-q", "-m", message)
        return self.git("rev-parse", "HEAD")

    def raise_version(self, app, version, news="Sums keep their place."):
        release.write_version(app, version)
        self.texts(app, release.version_code(version), news)

    def problems(self, tag):
        return release.problems_of(tag)

    def quietly(self, call, *args, **kwargs):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            result = call(*args, **kwargs)
        return result, out.getvalue()


class Versions(Repository):
    def test_the_rule_of_r1(self):
        self.assertEqual(release.version_code("1.2.3"), 1_002_030)
        self.assertEqual(release.version_code("0.1.0"), 1000)

    def test_bumped(self):
        self.assertEqual(release.bumped("1.2.3", "patch"), "1.2.4")
        self.assertEqual(release.bumped("1.2.3", "minor"), "1.3.0")
        self.assertEqual(release.bumped("1.2.3", "major"), "2.0.0")
        self.assertEqual(release.bumped("1.2.3", "1.5.0"), "1.5.0")
        with self.assertRaises(SystemExit):
            release.bumped("1.2.3", "bigger")

    def test_writing_a_version_keeps_the_comments(self):
        release.write_version("calculator", "1.2.3")
        self.assertEqual(self.read("src/calculator/version.properties"),
                         "# The version of the next or latest release of this app.\nversionName=1.2.3\nversionCode=1002030\n")
        self.assertEqual(release.version_of("calculator"), ("1.2.3", 1_002_030))

    def test_the_version_at_a_commit(self):
        release.write_version("calculator", "0.2.0")
        self.assertEqual(release.version_of("calculator", "HEAD"), ("0.1.0", 1000))
        self.assertIsNone(release.version_of("notes", "HEAD"))

    def test_previous(self):
        self.assertIsNone(release.last_release("calculator", below=1000))
        release.write_version("calculator", "0.2.0")
        self.assertEqual(self.quietly(release.previous, "calculator")[1], "0.1.0\n")
        self.assertEqual(self.quietly(release.previous, "clock")[1], "")


class Check(Repository):
    def test_a_released_version_checks(self):
        self.assertEqual(self.problems("calculator-v0.1.0"), [])

    def test_the_next_version_with_its_texts(self):
        self.raise_version("calculator", "0.2.0")
        self.assertEqual(self.problems("calculator-v0.2.0"), [])

    def test_the_tag_must_be_the_version(self):
        self.assertIn("the tag says 0.3.0, src/calculator/version.properties 0.1.0", self.problems("calculator-v0.3.0"))

    def test_never_below_a_release(self):
        self.git("tag", "calculator-v0.5.0")
        self.raise_version("calculator", "0.2.0")
        self.assertTrue(any("0.5.0 is out already" in p for p in self.problems("calculator-v0.2.0")))

    def test_a_draft_is_not_released(self):
        self.raise_version("calculator", "0.2.0", f"{release.DRAFT} What is new\n- Keeps the history")
        problems = self.problems("calculator-v0.2.0")
        self.assertEqual(len(problems), 2, problems)
        self.assertTrue(all("is still a draft" in p for p in problems))

    def test_texts_too_long_or_missing(self):
        self.raise_version("calculator", "0.2.0", "x" * 501)
        os.remove(self.path("src/calculator/fastlane/metadata/android/de-DE/title.txt"))
        problems = self.problems("calculator-v0.2.0")
        self.assertTrue(any("has 501 characters, 500 are shown" in p for p in problems))
        self.assertTrue(any("de-DE/title.txt is missing" in p for p in problems))

    def test_a_version_that_does_not_fit(self):
        self.raise_version("calculator", "0.1000.0")
        self.assertTrue(any("does not fit a versionCode" in p for p in self.problems("calculator-v0.1000.0")))

    def test_not_a_tag(self):
        with self.assertRaises(SystemExit):
            release.parse_tag("calculator-1.0")
        self.assertTrue(self.problems("weather-v1.0.0")[0].startswith("weather is not a released app"))

    def test_check_writes_the_outputs_of_the_job(self):
        out = os.path.join(self.folder.name, "output")
        os.environ["GITHUB_OUTPUT"] = out
        self.quietly(release.check, "calculator-v0.1.0")
        with open(out) as file:
            self.assertEqual(file.read(), "app=calculator\nversion=0.1.0\ncode=1000\n")


class Raised(Repository):
    def test_only_the_apps_that_went_up(self):
        base = self.git("rev-parse", "HEAD")
        self.raise_version("calculator", "0.2.0")
        self.write("src/notes/version.properties", "versionName=0.1.0\nversionCode=1000\n")
        self.assertEqual(release.raised(base), ["calculator-v0.2.0"])
        head = self.commit("chore(release): calculator 0.2.0")
        # An app that is new is not released by adding it, the notes here.
        self.assertEqual(release.raised(base, head), ["calculator-v0.2.0"])
        self.assertEqual(release.raised(head, head), [])

    def test_going_down_is_not_a_release(self):
        release.write_version("calculator", "0.2.0")
        base = self.commit("chore(release): calculator 0.2.0")
        release.write_version("calculator", "0.1.5")
        self.assertEqual(release.raised(base), [])

    def test_the_outputs_for_the_upgrade_check(self):
        base = self.git("rev-parse", "HEAD")
        self.raise_version("calculator", "0.2.0")
        self.raise_version("clock", "0.2.0")
        out = os.path.join(self.folder.name, "output")
        os.environ["GITHUB_OUTPUT"] = out
        _, printed = self.quietly(release.raised_command, base, None, True)
        self.assertEqual(printed, "calculator-v0.2.0\nclock-v0.2.0\n")
        with open(out) as file:
            values = dict(line.rstrip("\n").split("=", 1) for line in file)
        self.assertEqual(json.loads(values["apps"]), ["calculator", "clock"])
        self.assertEqual(values["tags"], "calculator-v0.2.0 clock-v0.2.0")

    def test_checked_it_stops_on_a_draft(self):
        base = self.git("rev-parse", "HEAD")
        self.raise_version("calculator", "0.2.0", f"{release.DRAFT} write this")
        with self.assertRaises(SystemExit) as stopped:
            self.quietly(release.raised_command, base, None, True)
        self.assertIn("calculator-v0.2.0:", str(stopped.exception.code))


class Bump(Repository):
    def test_a_branch_the_version_and_a_draft_from_the_commits(self):
        self.commit("fix(apps): the calculator keeps its history",
                    ("examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/calculator/History.kt", "// kept\n"))
        self.commit("feat(apps): clock alarms snooze",
                    ("examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/clock/Snooze.kt", "// snooze\n"))
        self.commit("test(apps): more calculator tests",
                    ("examples/apps/src/commonTest/kotlin/dev/kpui/examples/apps/calculator/HistoryTest.kt", "// t\n"))
        # What is merged, which is where the branch starts.
        self.git("push", "-q", "origin", "main")
        problems, printed = self.quietly(release.bump, ["calculator", "minor"], edit=False)

        self.assertEqual(self.git("branch", "--show-current"), "chore/release-calculator-0.2.0")
        self.assertEqual(release.version_of("calculator"), ("0.2.0", 2000))
        news = self.read("src/calculator/fastlane/metadata/android/en-US/changelogs/2000.txt")
        self.assertTrue(news.startswith(release.DRAFT))
        self.assertIn("\n- The calculator keeps its history\n", news)
        self.assertNotIn("snooze", news)
        self.assertNotIn("more calculator tests", news)
        self.assertIn("auf Deutsch", self.read("src/calculator/fastlane/metadata/android/de-DE/changelogs/2000.txt"))
        # Until the drafts are rewritten.
        self.assertEqual(len(problems), 2)
        self.assertIn(" pr", printed)

    def test_running_it_again_keeps_what_was_written(self):
        self.quietly(release.bump, ["calculator", "patch"], edit=False)
        self.write("src/calculator/fastlane/metadata/android/en-US/changelogs/1010.txt", "Mine.\n")
        self.quietly(release.bump, ["calculator", "patch"], edit=False, branch=False)
        self.assertEqual(release.version_of("calculator"), ("0.1.1", 1010))
        self.assertEqual(self.read("src/calculator/fastlane/metadata/android/en-US/changelogs/1010.txt"), "Mine.\n")

    def test_several_apps(self):
        self.git("tag", "clock-v0.1.0")
        self.quietly(release.bump, ["calculator", "patch", "clock", "1.0.0"], edit=False)
        self.assertEqual(self.git("branch", "--show-current"), "chore/release-calculator-0.1.1-clock-1.0.0")
        self.assertEqual(release.version_of("clock"), ("1.0.0", 1_000_000))

    def test_a_first_release_has_nothing_to_count_from(self):
        with self.assertRaises(SystemExit) as stopped:
            self.quietly(release.bump, ["clock", "minor"], edit=False)
        self.assertIn("has not been released yet", str(stopped.exception.code))
        self.assertEqual(self.git("branch", "--show-current"), "main")

    def test_not_below_the_release(self):
        with self.assertRaises(SystemExit):
            self.quietly(release.bump, ["calculator", "0.0.9"], edit=False)

    def test_pairs(self):
        with self.assertRaises(SystemExit):
            self.quietly(release.bump, ["calculator"], edit=False)

    def test_off_main_it_stays_on_the_branch(self):
        self.git("switch", "-q", "-c", "feat/something")
        self.quietly(release.bump, ["calculator", "patch"], edit=False)
        self.assertEqual(self.git("branch", "--show-current"), "feat/something")


class PullRequest(Repository):
    def test_what_it_would_do(self):
        self.quietly(release.bump, ["calculator", "minor"], edit=False)
        self.texts("calculator", 2000, "Sums keep their place.")
        _, printed = self.quietly(release.pr, dry_run=True)
        lines = printed.splitlines()
        self.assertTrue(lines[0].endswith("add -- examples/released-apps/src/calculator/version.properties "
                                          "examples/released-apps/src/calculator/fastlane"), lines[0])
        self.assertIn("commit -m 'chore(release): calculator 0.2.0'", lines[1])
        self.assertTrue(lines[2].endswith("push -u origin chore/release-calculator-0.2.0"))
        self.assertTrue(lines[3].startswith("gh pr create --base main --head chore/release-calculator-0.2.0"))
        body = self.read("build/release-pr.md")
        self.assertIn("calculator 0.2.0 (`calculator-v0.2.0`)", body)
        self.assertIn("Sums keep their place.", body)
        # Nothing was committed.
        self.assertEqual(self.git("log", "-1", "--format=%s"), "feat(apps): the released apps")

    def test_not_with_a_draft(self):
        self.quietly(release.bump, ["calculator", "minor"], edit=False)
        with self.assertRaises(SystemExit) as stopped:
            self.quietly(release.pr, dry_run=True)
        self.assertIn("still a draft", str(stopped.exception.code))

    def test_not_without_a_raised_version(self):
        with self.assertRaises(SystemExit) as stopped:
            self.quietly(release.pr, dry_run=True)
        self.assertIn("start with bump", str(stopped.exception.code))

    def test_not_from_main(self):
        self.raise_version("calculator", "0.2.0")
        with self.assertRaises(SystemExit) as stopped:
            self.quietly(release.pr, dry_run=True)
        self.assertIn("switch to a branch", str(stopped.exception.code))

    def test_committed_already_it_only_pushes(self):
        self.quietly(release.bump, ["calculator", "minor"], edit=False)
        self.texts("calculator", 2000, "Sums keep their place.")
        self.commit("chore(release): calculator 0.2.0")
        _, printed = self.quietly(release.pr, dry_run=True)
        self.assertNotIn(" commit ", printed)
        self.assertIn("push -u origin", printed)


class Tag(Repository):
    def remote_tag(self, name):
        return subprocess.run(["git", "-C", self.remote, "rev-parse", "-q", "--verify", f"refs/tags/{name}^{{commit}}"],
                              capture_output=True, text=True).stdout.strip()

    def test_pushes_the_tag_once(self):
        self.raise_version("calculator", "0.2.0")
        head = self.commit("chore(release): calculator 0.2.0")
        _, printed = self.quietly(release.tag, "calculator-v0.2.0", "HEAD")
        self.assertIn("pushed", printed)
        self.assertEqual(self.remote_tag("calculator-v0.2.0"), head)
        # A run again, as after a failed start of the release, changes nothing.
        _, printed = self.quietly(release.tag, "calculator-v0.2.0", head)
        self.assertIn("there already", printed)

    def test_an_annotated_tag_on_the_commit_is_taken(self):
        self.git("tag", "-a", "-m", "first", "clock-v0.1.0")
        self.git("push", "-q", "origin", "clock-v0.1.0")
        _, printed = self.quietly(release.tag, "clock-v0.1.0", "HEAD")
        self.assertIn("there already", printed)

    def test_never_moves_a_tag(self):
        self.raise_version("calculator", "0.2.0")
        self.commit("chore(release): calculator 0.2.0")
        self.quietly(release.tag, "calculator-v0.2.0", "HEAD")
        self.texts("calculator", 2000, "Other words.")
        self.commit("fix: other words")
        with self.assertRaises(SystemExit) as stopped:
            self.quietly(release.tag, "calculator-v0.2.0", "HEAD")
        self.assertIn("is there already", str(stopped.exception.code))

    def test_not_when_the_check_fails(self):
        self.raise_version("calculator", "0.2.0", f"{release.DRAFT} draft")
        self.commit("chore(release): calculator 0.2.0")
        with self.assertRaises(SystemExit):
            self.quietly(release.tag, "calculator-v0.2.0", "HEAD")
        self.assertEqual(self.remote_tag("calculator-v0.2.0"), "")


class CommandLine(Repository):
    def test_check(self):
        _, printed = self.quietly(release.main, ["check", "calculator-v0.1.0"])
        self.assertEqual(printed, "calculator 0.1.0 (1000)\n")

    def test_raised(self):
        base = self.git("rev-parse", "HEAD")
        self.raise_version("clock", "0.1.1")
        _, printed = self.quietly(release.main, ["raised", base, "--check"])
        self.assertEqual(printed, "clock-v0.1.1\n")


if __name__ == "__main__":
    unittest.main()
