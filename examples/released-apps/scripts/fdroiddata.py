#!/usr/bin/env python3
"""The recipe of a released app for F-Droid's main repository (docs/UPDATES-ROADMAP.md, R10).

    fdroiddata.py clock-v1.0.0 path/to/fdroiddata    writes metadata/dev.kpui.clock.yml there
    fdroiddata.py clock-v1.0.0                       prints it

It is needed once per app, for the merge request that adds the app: F-Droid builds the tag from
its source, compares the result with the APK of the GitHub Release and ships that one, with the
project's signature. From then on F-Droid's own bot sees new tags and adds each version by itself.
The file is written the way `fdroid rewritemeta` would, which F-Droid's checks ask for.
docs/RELEASING.md has the steps around it.

Python standard library only.
"""

import os
import subprocess
import sys

import fdroid_repo
import release

RECIPE = """\
Categories:
{categories}
License: Apache-2.0
AuthorName: EST2374
AuthorWebSite: https://github.com/EST2374
WebSite: {site}/
SourceCode: {source}
IssueTracker: {source}/issues
Changelog: {source}/releases

AutoName: {title}

RepoType: git
Repo: {source}.git
Binaries: {source}/releases/download/{app}-v%v/dev.kpui.{app}_%c.apk

Builds:
  - versionName: {version}
    versionCode: {code}
    commit: {commit}
    subdir: examples/released-apps
    gradle:
      - {app}
    scandelete:
      - test-assets

AllowedAPKSigningKeys: {certificate}

AutoUpdateMode: Version
UpdateCheckMode: Tags ^{app}-v[0-9]+\\.[0-9]+\\.[0-9]+$
UpdateCheckData: examples/released-apps/src/{app}/version.properties|versionCode=(\\d+)|.|versionName=(.+)
CurrentVersion: {version}
CurrentVersionCode: {code}
"""


def recipe(app, version, commit):
    """The metadata of [app] with [version], built from [commit]."""
    # The name as F-Droid's tools list it; what people see comes from the fastlane texts.
    with open(os.path.join(release.listing(app, "en-US"), "title.txt"), encoding="utf-8") as file:
        title = file.read().strip()
    return RECIPE.format(
        app=app, version=version, code=release.version_code(version), commit=commit, title=title,
        categories="\n".join(f"  - {category}" for category in fdroid_repo.categories()[app]),
        site=fdroid_repo.SITE, source=f"https://github.com/{fdroid_repo.REPOSITORY}",
        certificate=release.pinned_certificate())


def main():
    if len(sys.argv) not in (2, 3):
        sys.exit(__doc__)
    tag = sys.argv[1]
    app, version = release.parse_tag(tag)
    if app not in release.apps():
        sys.exit(f"{app} is not a released app; those are {', '.join(release.apps())}")
    # The hash and not the tag: F-Droid wants what it reviewed to be what it builds.
    commit = subprocess.run(["git", "-C", release.ROOT, "rev-parse", "--verify", "--quiet", f"refs/tags/{tag}^{{commit}}"],
                            capture_output=True, text=True)
    if commit.returncode != 0:
        sys.exit(f"there is no tag {tag} here; `git fetch --tags` brings the released ones")
    text = recipe(app, version, commit.stdout.strip())
    if len(sys.argv) == 2:
        print(text, end="")
        return
    folder = os.path.join(sys.argv[2], "metadata")
    if not os.path.isdir(folder):
        sys.exit(f"{sys.argv[2]} is not a checkout of fdroiddata: it has no metadata folder")
    path = os.path.join(folder, f"dev.kpui.{app}.yml")
    if os.path.exists(path):
        # The bot has added versions to it since.
        sys.exit(f"{path} is there already; F-Droid adds new versions to it by itself")
    with open(path, "w", encoding="utf-8") as file:
        file.write(text)
    print(path)


if __name__ == "__main__":
    main()
