# Releasing

The libraries go to Maven Central as `io.github.est2374:kpui-core`, `kpui-components`,
`kpui-gpu`, `kpui-wgpu` and `kpui-native`. A tag `v<version>` starts
[the release workflow](../.github/workflows/release.yml), which checks everything and uploads a
signed deployment to the Central Portal; it is published there by hand.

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

3. The workflow runs `verify`, checks that the tag is the version in `gradle.properties`, and
   uploads. In the Central Portal under "Deployments", look at the deployment (every module,
   every target, POMs, signatures) and press "Publish". It is on Maven Central within about
   half an hour.
4. On a branch: set `kpui.version` to the next version with `-SNAPSHOT` (`0.2.0-SNAPSHOT`).

## Before a release, locally

```bash
./gradlew publishAllPublicationsToBuildRepository
```

writes what would be uploaded, without signatures, into `build/repo`. A project elsewhere can
use it with `maven { url = uri("file:///path/to/kpui/build/repo") }` to try the libraries as
users will get them.
