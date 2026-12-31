# Releasing the libraries

The libraries go to Maven Central as `io.github.est2374:kpui-core`, `kpui-components`,
`kpui-gpu`, `kpui-wgpu` and `kpui-native`. A tag `v<version>` starts
[the release workflow](../.github/workflows/release.yml), which checks everything and uploads a
signed deployment to the Central Portal; it is published there by hand.

The workflows name each action by its commit; Dependabot proposes the newer ones once a week. They
build SDL3 from source and stop when its tag is not at the commit in `SDL_COMMIT`. A new version of
SDL3 changes the tag and that commit together, in `ci.yml` and `release.yml`.

## Once: accounts and secrets

1. Sign in at [central.sonatype.com](https://central.sonatype.com) with the GitHub account
   `EST2374`. The namespace `io.github.est2374` is verified with it.
2. Under "Account" → "Generate User Token", make a token. Its two parts are the username and
   password for uploads.
3. Make a GPG key for signing, and publish its public part:

   ```bash
   gpg --quick-generate-key "kpui releases" ed25519 sign never
   gpg --keyserver keyserver.ubuntu.com --send-keys <KEY_ID>
   ```

4. In the repository's settings (Secrets and variables → Actions), add:
   - `MAVEN_CENTRAL_USERNAME` and `MAVEN_CENTRAL_PASSWORD`: the token's two parts;
   - `SIGNING_KEY`: the private key, `gpg --export-secret-keys --armor <KEY_ID>`;
   - `SIGNING_KEY_PASSWORD`: its passphrase.

   Nothing of this goes into the repository or into `gradle.properties`.

## Each release

1. On a branch: set `kpui.version` in `gradle.properties` to the version (`0.1.0`, no
   `-SNAPSHOT`), and move the "Unreleased" part of `CHANGELOG.md` under that version. Merge it.
2. Tag the merge commit and push the tag:

   ```bash
   git tag v0.1.0
   git push origin v0.1.0
   ```

3. The workflow checks that the tag is the version in `gradle.properties` and that its commit is on
   `main`, runs `verify` without a cache of Gradle's from another run, and uploads. In the Central
   Portal under "Deployments", look at the deployment (every module, every target, POMs,
   signatures) and press "Publish". It is on Maven Central within about half an hour.
4. On a branch: set `kpui.version` to the next version with `-SNAPSHOT` (`0.2.0-SNAPSHOT`).

## Before a release, locally

```bash
./gradlew publishAllPublicationsToBuildRepository
```

writes what would be uploaded, without signatures, into `build/repo`. A project elsewhere can
use it with `maven { url = uri("file:///path/to/kpui/build/repo") }` to try the libraries as
users will get them.

# Releasing the apps

The launcher, calculator, clock, photos, calendar, maps and notes (`examples/released-apps`) are
released one by one, each with a version of its own, by a tag such as `launcher-v1.2.0`
([UPDATES-ROADMAP.md](UPDATES-ROADMAP.md) says why). A merged pull request that raises an app's
version makes the tag, and the tag starts [the workflow](../.github/workflows/apps-release.yml),
which builds, checks, signs once the maintainer allows it, and makes the GitHub Release.

## Once: the key

The release key was made on the maintainer's machine (`~/kpui-release.p12`, alias
`kpui-release`) and never goes into a commit, a chat or a cloud session.

1. In the repository's settings, Environments, make `apps-release`. Set the maintainer as
   required reviewer, so that no tag is signed without a click, and allow only the tags
   `launcher-v*`, `calculator-v*`, `clock-v*`, `photos-v*`, `calendar-v*`, `maps-v*` and `notes-v*`.
2. In that environment, not in the repository's own secrets, add:
   - `ANDROID_RELEASE_KEYSTORE`: the output of `base64 -w0 ~/kpui-release.p12`;
   - `ANDROID_RELEASE_KEYSTORE_PASSWORD`: its password.

The certificate's SHA-256 is in `examples/released-apps/release-certificate.sha256`. The workflow
stops when the APK is signed with any other.

## Once: the F-Droid repository's key

The project's own F-Droid repository (`https://est2374.github.io/kpui/fdroid/repo`) signs its list
of apps with a second key. It is another one than the release key because the workflow that
publishes the site uses it many times without anyone looking on. If it leaks, nobody can replace an
app that is installed, which only the release key can, but whoever has it and gets between a phone
and the site could offer another app to someone who installs for the first time. Then make a new one.

1. On the maintainer's machine, make it, with a new password for the password manager:

   ```bash
   keytool -genkeypair -storetype PKCS12 -keystore ~/kpui-fdroid.p12 -alias kpui-fdroid \
     -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=kpui F-Droid repository"
   ```

2. In the repository's settings, Secrets and variables, Actions, add `FDROID_REPO_KEYSTORE` (the
   output of `base64 -w0 ~/kpui-fdroid.p12`) and `FDROID_REPO_KEYSTORE_PASSWORD`.
3. Keep a copy like the release key's. With a new key everyone who added the repository has to
   remove it and add it again.
4. Write the SHA-256 of its certificate into `PROJECT_REPOSITORY_KEY`
   (`examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/installer/Shelf.kt`), which the
   installers check the repository against (R12); until then they install nothing from it:

   ```bash
   keytool -list -v -keystore ~/kpui-fdroid.p12 -alias kpui-fdroid | grep 'SHA256:' | sed 's/.*SHA256: //; s/://g' | tr A-F a-f
   ```

Both must be there before the first app is released: from then on the site is not published
without them.

## Each release of an app

The maintainer decides what goes out and approves the signing; the rest is two commands and the
workflows. Commands for fish as well as bash.

1. Raise the version and write what is new:

   ```bash
   python3 examples/released-apps/scripts/release.py bump calculator minor
   ```

   It takes `major`, `minor`, `patch` or a version such as `1.2.0`, counted from the app's last
   tag, and several apps at once (`bump calculator minor clock patch`). It starts a branch
   `chore/release-calculator-0.2.0` from `origin/main` (off `main` it stays on the branch that is
   checked out), sets `versionName` and `versionCode` in `src/<app>/version.properties`, and
   writes the changelogs of both languages, `fastlane/metadata/android/{en-US,de-DE}/changelogs/<versionCode>.txt`,
   as drafts with the subjects of the commits that changed the app since its last tag. It opens
   them in `$VISUAL` or `$EDITOR`. Rewrite each for the people who use the app, in at most 500
   characters, and delete the lines that start with `[draft]`: no release goes out with one left.
   The text is also what the app shows once after the update.
2. Open the pull request:

   ```bash
   python3 examples/released-apps/scripts/release.py pr
   ```

   It checks every app whose version the branch raises (`release.py check`), commits the version
   and the texts, pushes the branch and opens the pull request; `--dry-run` only prints the
   commands and writes the text into `examples/released-apps/build/release-pr.md`. CI then checks the
   same (`apps-release-check`), builds the APK twice and compares (`android-reproducible`), and
   installs the new build over the last release on an Android emulator and checks what is left:
   the data, the home role, the alarms, the access to the photos, and "What's new"
   (`apps-upgrade`, [the upgrade check](../examples/released-apps/scripts/upgrade_check.py)). A
   change to what an app stores gets its data added to that script's `fill` and `check`.
3. Merge it. ["Apps tag"](../.github/workflows/apps-tag.yml) sees the raised version, makes the tag
   `calculator-v0.2.0` on the merge commit and starts ["Apps release"](../.github/workflows/apps-release.yml)
   on it, which runs the tests, builds the APK twice, compares the two and runs the upgrade check
   again, on the very APK it is about to sign.
4. Approve the job `release` when GitHub asks (Actions, the run, "Review deployments"). Only then
   is the key used, and only on the APK whose SHA-256 the job `build` handed over. The APK is then
   under the repository's Releases, and a few minutes later in the F-Droid repository and on the
   site's page about the apps, `https://est2374.github.io/kpui/apps/`.

An app that syncs and needs something new of kpui-backend waits until that is in a release of the
server: people update their servers themselves, and until then the app only says that the server
needs an update (roadmap R9 in `docs/UPDATES-ROADMAP.md`).

A release that is out cannot be taken back: Android installs no lower version over it. A mistake
is mended with the next one, `bump <app> patch`.

### The first release of an app

No version change marks it, so the tag is made by hand, either way:

- Actions, "Apps tag", "Run workflow" on `main`, with the apps, such as `launcher clock`; or
  `gh workflow run apps-tag.yml -f apps="launcher clock"`. It tags the versions that are on
  `main` and starts their releases as above.
- `git tag launcher-v0.1.0` on a commit of `main`, and `git push origin launcher-v0.1.0`.

Check it first with `python3 examples/released-apps/scripts/release.py check launcher-v0.1.0`.
The front page and the guide (`site/index.html`, `site/guide/index.html`) name the apps that are
out: add the new one there. An app with the `INTERNET` permission also changes the first sentence
of `examples/released-apps/fdroid/page.html`, which says that none has it.

### When a run fails

Every job can be run again ("Re-run failed jobs"): the tag is not made twice and a release that is
out is left as it is, so a run again after the GitHub Release only publishes the site. A run that
did not start, or one that is to begin afresh, is started on its tag:

```bash
gh workflow run apps-release.yml --ref calculator-v0.2.0
```

A failure that needs a change of the code is mended on a branch and released with the next patch
version: the tag stays on its commit, and `check` refuses to make the same version twice. A run
nobody wants (one started twice, say) is turned down at "Review deployments" with "Reject".

A change to the release workflows themselves is tried without signing: Actions, "Apps release",
"Run workflow" on its branch with the name of a tag. It goes as far as the unsigned APK and the
upgrade check, and the job `release` is left out.

## Once per app: F-Droid's main repository

Prepared in R10 of [UPDATES-ROADMAP.md](UPDATES-ROADMAP.md), which has what F-Droid asks for. It
takes apps that were developed in public for six months (from June 2027) and that have a release.
F-Droid's people review the request and may ask questions there.

1. On [gitlab.com/fdroid/fdroiddata](https://gitlab.com/fdroid/fdroiddata), make a fork; clone it
   and start a branch per app, such as `dev.kpui.clock`.
2. Write the app's file for its latest release, with the tags fetched (`git fetch --tags`):

   ```bash
   python3 examples/released-apps/scripts/fdroiddata.py clock-v1.0.0 ../fdroiddata
   ```

3. In `fdroiddata`, check it with the same tools as F-Droid (`pip install --require-hashes -r
   examples/released-apps/fdroid/requirements.txt` in a virtual environment of its own):

   ```bash
   fdroid lint dev.kpui.clock
   fdroid rewritemeta dev.kpui.clock
   fdroid build dev.kpui.clock
   ```

   `rewritemeta` must change nothing, and `build` ends with "compared built binary to supplied
   reference binary successfully".
4. Commit the file, push the branch and open a merge request, one app each, with the template
   it offers filled in. Say in it that AI helped with the implementation.

From then on nothing is to be done there: each new tag is found, built and offered within some days.
