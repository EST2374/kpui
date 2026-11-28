# Contributing to kpui

Thanks for looking into kpui. It is an early project, so issues that describe a problem or a
missing piece are as welcome as pull requests.

## Before you start

- For anything larger than a bug fix, open an issue first, or pick a milestone from
  [docs/ROADMAP.md](docs/ROADMAP.md) and say in its issue that you are working on it. Each
  milestone has a design, acceptance criteria and rules; one milestone per pull request.
- [AGENTS.md](AGENTS.md) is the briefing for every contributor, human or coding agent: the
  commands, the layout of the repository, the conventions and the toolchain facts that are easy
  to get wrong. Read [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) before you change the frame
  pipeline, layout or input dispatch.

## Building

You need JDK 25 (the WebGPU backend, the benchmarks and the desktop example build with it; the
libraries target 17) and, for the Android example, an Android SDK in `ANDROID_HOME` or in
`local.properties` as `sdk.dir=...`. The Kotlin/Native parts need the system packages listed in
AGENTS.md (FreeType, HarfBuzz, fontconfig, ICU, libpng and SDL3 3.4). Always use `./gradlew`.

```bash
./gradlew verify
```

runs everything CI runs: the tests, the gallery screenshots, the Android build and the native
builds.

## Pull requests

- Branch from `main` as `<type>/<short-name>`, with `feat`, `fix`, `chore`, `docs`, `refactor`
  or `test` as the type, and write commit messages as
  [Conventional Commits](https://www.conventionalcommits.org/) (`fix(core): ...`).
- Add or extend a test for every change in behaviour (`LayoutTest`, `WindowTest`,
  `ComponentsTest`, see AGENTS.md).
- For anything that can change pixels, render the screenshots and look at them, and attach them
  to the pull request. Say plainly what you did not check.
- Fill in the pull request template. New dependencies need a reason in the description.
- Keep a pull request to one concern.

## Licence

kpui is licensed under the [Apache License, Version 2.0](LICENSE). Unless you state otherwise,
any contribution you submit for inclusion is licensed under the same terms, without additional
conditions.
