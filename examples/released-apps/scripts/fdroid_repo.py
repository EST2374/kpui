#!/usr/bin/env python3
"""The project's own F-Droid repository (docs/UPDATES-ROADMAP.md, R3), made anew from what is released.

    fdroid_repo.py download apks/       fetches the released APKs from GitHub Releases (with gh)
    fdroid_repo.py build apks/ site/    writes site/fdroid/repo and the page site/apps/

`pages.yml` runs both each time it publishes the site. Nothing is kept between the runs: the
GitHub Releases say what there is, and the texts come from src/<app>/fastlane. An APK that is not
signed with the release key stops the build, so a release that someone else put on GitHub does not
reach a phone. The index is signed with a key of its own, from the environment:

    FDROID_REPO_KEYSTORE           a PKCS12 keystore with the alias kpui-fdroid, base64
    FDROID_REPO_KEYSTORE_PASSWORD  its password

Needs `fdroid` (pip install --require-hashes -r examples/released-apps/fdroid/requirements.txt), a JDK, and the
Android SDK's build tools.
"""

import base64
import datetime
import hashlib
import html
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

import release

REPOSITORY = "EST2374/kpui"
SITE = "https://est2374.github.io/kpui"
KEY_ALIAS = "kpui-fdroid"

# How many versions of an app stay in the repository. F-Droid installs the newest; the others
# are for someone who has to go back to one after an uninstall.
KEPT_VERSIONS = 5

PAGE = os.path.join(release.MODULE, "fdroid", "page.html")
CATEGORIES = os.path.join(release.MODULE, "fdroid", "categories.txt")


def gh(*arguments):
    return subprocess.run(["gh", *arguments], capture_output=True, text=True, check=True).stdout


def download(folder):
    """The APKs of the newest releases into [folder], with a list of when each came out."""
    os.makedirs(folder, exist_ok=True)
    found = {}
    page = 1
    while True:
        releases = json.loads(gh("api", f"repos/{REPOSITORY}/releases?per_page=100&page={page}"))
        for entry in releases:
            match = re.fullmatch(r"([a-z]+)-v(\d+\.\d+\.\d+)", entry["tag_name"])
            if match and match.group(1) in release.apps() and not entry["draft"] and not entry["prerelease"]:
                found.setdefault(match.group(1), []).append((release.version_code(match.group(2)), entry))
        if len(releases) < 100:
            break
        page += 1
    added = {}
    for app, versions in found.items():
        for code, entry in sorted(versions, key=lambda v: v[0], reverse=True)[:KEPT_VERSIONS]:
            name = f"dev.kpui.{app}_{code}.apk"
            gh("release", "download", entry["tag_name"], "--repo", REPOSITORY, "--pattern", name, "--dir", folder, "--clobber")
            added[name] = entry["published_at"]
            print(f"{name} of {entry['published_at']}")
    with open(os.path.join(folder, "added.json"), "w", encoding="utf-8") as file:
        json.dump(added, file)
    if not added:
        print("No app is released yet.")


def categories():
    """The categories of each app, as a list."""
    with open(CATEGORIES, encoding="utf-8") as file:
        lines = (line.strip().split(" ", 1) for line in file if line.strip() and not line.startswith("#"))
        return {app: names.split(", ") for app, names in lines}


def metadata(app, certificate, codes):
    """The app's F-Droid metadata; JSON is YAML too, which saves a dependency."""
    # The changelogs are shown for the versions named here only.
    builds = [{"versionName": f"{code // 1_000_000}.{code // 1_000 % 1_000}.{code % 1_000 // 10}", "versionCode": code}
              for code in sorted(codes)]
    return json.dumps({
        "Categories": categories()[app],
        "License": "Apache-2.0",
        "AuthorName": "kpui",
        "WebSite": f"{SITE}/apps/",
        "SourceCode": f"https://github.com/{REPOSITORY}",
        "IssueTracker": f"https://github.com/{REPOSITORY}/issues",
        "Changelog": f"https://github.com/{REPOSITORY}/releases",
        "AllowedAPKSigningKeys": certificate,
        "Builds": builds,
        "CurrentVersion": builds[-1]["versionName"],
        "CurrentVersionCode": builds[-1]["versionCode"],
    }, indent=2)


def key_fingerprint(keystore):
    """The SHA-256 of the repository's certificate, by which F-Droid's client knows the repository."""
    der = subprocess.run(["keytool", "-exportcert", "-keystore", keystore, "-storetype", "PKCS12", "-alias", KEY_ALIAS,
                          "-storepass:env", "FDROID_REPO_KEYSTORE_PASSWORD"], capture_output=True)
    if der.returncode != 0:
        sys.exit(f"the repository's keystore cannot be read: {der.stdout.decode(errors='replace')}")
    return hashlib.sha256(der.stdout).hexdigest().upper()


def app_cards(apps):
    cards = []
    for app in apps:
        folder = release.listing(app, "en-US")
        texts = {}
        for name in ("title", "short_description"):
            with open(os.path.join(folder, f"{name}.txt"), encoding="utf-8") as file:
                texts[name] = html.escape(file.read().strip())
        cards.append(f'<li><img src="../fdroid/repo/dev.kpui.{app}/en-US/icon.png" alt="" width="64" height="64">'
                     f"<strong>{texts['title']}</strong><span>{texts['short_description']}</span></li>")
    return "\n".join(cards)


def build(folder, site):
    certificate = release.pinned_certificate()
    with open(os.path.join(folder, "added.json"), encoding="utf-8") as file:
        added = json.load(file)
    if not added:
        print("No app is released yet: no repository.")
        return
    if not os.environ.get("FDROID_REPO_KEYSTORE") or not os.environ.get("FDROID_REPO_KEYSTORE_PASSWORD"):
        sys.exit("FDROID_REPO_KEYSTORE and FDROID_REPO_KEYSTORE_PASSWORD are not set")
    released = [app for app in release.apps() if any(name.startswith(f"dev.kpui.{app}_") for name in added)]

    with tempfile.TemporaryDirectory() as work:
        keystore = os.path.join(work, "repo.p12")
        with open(os.open(keystore, os.O_WRONLY | os.O_CREAT, 0o600), "wb") as file:
            file.write(base64.b64decode(os.environ["FDROID_REPO_KEYSTORE"]))
        fingerprint = key_fingerprint(keystore)
        address = f"{SITE}/fdroid/repo"

        repo = os.path.join(work, "repo")
        os.makedirs(repo)
        shutil.copy(os.path.join(release.listing("launcher", "en-US"), "images", "icon.png"), work)
        known = {}
        for name, date in added.items():
            apk = os.path.join(folder, name)
            signers, _ = release.certificates(apk)
            if signers != {certificate}:
                sys.exit(f"{name} is signed with {', '.join(sorted(signers))}, not with the release key")
            shutil.copy(apk, repo)
            millis = int(datetime.datetime.fromisoformat(date.replace("Z", "+00:00")).timestamp() * 1000)
            package = name.rsplit("_", 1)[0]
            known.setdefault(package, {"versions": {}})["versions"][name] = {"file": {"name": f"/{name}"}, "added": millis}
        # fdroid takes an APK's date from the index it wrote before; this one starts empty each
        # time, so it is told the dates of the releases that way.
        with open(os.path.join(repo, "index-v2.json"), "w", encoding="utf-8") as file:
            json.dump({"packages": known}, file)

        for app in released:
            package = os.path.join(work, "metadata", f"dev.kpui.{app}")
            shutil.copytree(os.path.dirname(release.listing(app, "en-US")), package)
            with open(f"{package}.yml", "w", encoding="utf-8") as file:
                file.write(metadata(app, certificate, [int(name[:-len(".apk")].rsplit("_", 1)[1]) for name in added
                                                       if name.startswith(f"dev.kpui.{app}_")]))
        config = os.path.join(work, "config.yml")
        with open(os.open(config, os.O_WRONLY | os.O_CREAT, 0o600), "w", encoding="utf-8") as file:
            json.dump({
                "repo_url": address,
                "repo_name": "kpui apps",
                "repo_description": "The launcher and the apps made with kpui, from the project itself.",
                "repo_icon": "icon.png",
                "archive_older": 0,
                "keystore": "repo.p12",
                "repo_keyalias": KEY_ALIAS,
                "keystorepass": {"env": "FDROID_REPO_KEYSTORE_PASSWORD"},
                "keypass": {"env": "FDROID_REPO_KEYSTORE_PASSWORD"},
                "keydname": "CN=kpui F-Droid repository",
                "apksigner": release.build_tool("apksigner"),
            }, file)
        subprocess.run(["fdroid", "update", "--pretty"], cwd=work, check=True)

        with open(os.path.join(repo, "index-v2.json"), encoding="utf-8") as file:
            index = json.load(file)
        listed = {version["file"]["name"][1:] for package in index["packages"].values() for version in package["versions"].values()}
        # fdroid leaves out what it does not like, with a warning; a release must not go missing.
        if listed != set(added):
            sys.exit(f"the index lacks {', '.join(sorted(set(added) - listed)) or 'nothing'}")

        apps_page = os.path.join(site, "apps")
        os.makedirs(apps_page, exist_ok=True)
        shutil.move(os.path.join(repo, "index.png"), os.path.join(apps_page, "repository.png"))
        # fdroid's own page about the repository; the site's says more.
        for name in ("index.html", "index.css"):
            os.remove(os.path.join(repo, name))
        shutil.rmtree(os.path.join(repo, "status"), ignore_errors=True)
        shutil.copytree(repo, os.path.join(site, "fdroid", "repo"), dirs_exist_ok=True)
        with open(PAGE, encoding="utf-8") as file:
            page = file.read()
        link = f"{address}?fingerprint={fingerprint}"
        for key, value in {"APPS": app_cards(released), "ADDRESS": address, "LINK": link,
                           "OPEN": link.replace("https://", "fdroidrepos://", 1), "CERTIFICATE": certificate,
                           "FINGERPRINT": " ".join(fingerprint[i:i + 4] for i in range(0, 64, 4))}.items():
            page = page.replace(f"{{{{{key}}}}}", value)
        with open(os.path.join(apps_page, "index.html"), "w", encoding="utf-8") as file:
            file.write(page)
    print(f"{len(added)} APKs of {', '.join(released)} in {site}/fdroid/repo")


def main():
    if len(sys.argv) == 3 and sys.argv[1] == "download":
        download(sys.argv[2])
    elif len(sys.argv) == 4 and sys.argv[1] == "build":
        build(sys.argv[2], sys.argv[3])
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
