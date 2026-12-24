# API stability

kpui is published to Maven Central as `io.github.est2374:kpui-*` (see [RELEASING.md](RELEASING.md)).
Before 1.0 the rules are these.

## What is stable

What applications write against in `kpui-core` and `kpui-components`: views, entities and
`state`, elements and the styling DSL, layout, input events and handlers, text input,
scrolling, lists, popovers, actions and keymaps, themes, inherited values, the components, and
testing through a window (`HeadlessWindow`, finding elements, the virtual clock).

Within a minor version (0.1.x) it does not change in a way that breaks code that compiles
against it. A minor version (0.2.0) may change it; every such change is in
[CHANGELOG.md](../CHANGELOG.md), and where it can be done, the old form stays deprecated for
one minor version first.

## What is experimental

- In `kpui-core`, what is marked `@ExperimentalKpuiApi`: what a platform host or a renderer
  implements (`WindowHost`, `Scene`, `SceneRenderer`, `TextSystem`, `FontSystem`, `TextShaper`
  and the types they pass) and the inspector. Using it warns until you opt in:

  ```kotlin
  kotlin {
      sourceSets.all { languageSettings.optIn("dev.kpui.ExperimentalKpuiApi") }
  }
  ```

  It may change in any minor version, with a note in the changelog.
- `kpui-gpu`, `kpui-wgpu`, `kpui-native` and `kpui-web` as a whole. The GPU renderer runs on
  Linux, on Windows and in the browser, the Kotlin/Native host on Linux and, built there, on
  Windows; their API still follows what macOS will need (roadmap M5b, M6). `kpui-web` is not on
  Maven Central yet.
- What is marked `@InternalKpuiApi` is for kpui's own tooling and not for applications at all;
  using it is an error until you opt in.

## How changes are kept track of

Each published module keeps its public API in `api/` (the JVM API as `*.api`, the Kotlin/Native
and common API as `*.klib.api`), written by Kotlin's ABI validation. `./gradlew verify` checks
the code against them, so a pull request that changes the public API changes these files too,
where review sees it. After a deliberate change:

```bash
./gradlew updateKotlinAbi
```

and add a line to the "Unreleased" part of the changelog.
