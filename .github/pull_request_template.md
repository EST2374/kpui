Closes #

## What and why

<!-- What does this change do, and what problem does it solve? -->

## How it was verified

- [ ] `./gradlew :kpui-core:desktopTest :kpui-components:desktopTest`
- [ ] `./gradlew :examples:desktop:screenshots` and looked at the PNGs
- [ ] `./gradlew :examples:android:assembleDebug`
- [ ] Ran on an Android emulator or device (only needed for Android-facing changes)
- [ ] Public API changed: `./gradlew updateKotlinAbi` and a line under "Unreleased" in `CHANGELOG.md`
- [ ] `./gradlew verify` (everything CI runs)

<!-- Add screenshots for visible changes. Say plainly what was not checked. -->

## Notes for the reviewer

<!-- Trade-offs, follow-ups, anything surprising. -->
