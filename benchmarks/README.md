# Benchmarks

Reproducible numbers for what a frame costs, so that performance claims in the
[roadmap](../docs/ROADMAP.md) are measured. This is milestone M0; the performance milestones
(M1, M2, M5, M6, M9) report these numbers before and after in their pull requests.

```bash
./gradlew :benchmarks:run                          # all scenarios, under half a minute
./gradlew :benchmarks:run -Pscenarios=textHeavy    # a subset, comma-separated
KPUI_RENDERER=gpu ./gradlew :benchmarks:run        # replayed with WebGPU (or -Prenderer=gpu)
./gradlew :benchmarks:runNative                    # on Kotlin/Native, replayed with WebGPU
./gradlew :benchmarks:runNative -Pgc=pmcs          # linked with another collector (or -Pallocator=std)
./gradlew :benchmarks:compose:run                  # the same scenarios written with Compose Desktop
```

The run prints a Markdown table (paste it into the pull request) and writes one JSON file per
scenario plus a picture of each measured view to `benchmarks/build/results/`, or to its `gpu`
folder for the GPU. Run it on a quiet machine, and compare only numbers from the same machine:
medians repeat within about ±10 %.

The module runs on Java 22 or later and is built with JDK 25, as `kpui-wgpu` is (Java's
foreign function interface); Gradle finds the JDK as a toolchain. Its native program (M9) is a
release build for `linuxX64` that draws with `kpui-native`; its results go to
`benchmarks/build/results/native/`, and with `KPUI_RENDERER=cpu` (the CPU reference, slow by
design) to its `cpu` folder. How the two compare, and how to measure them fairly on a laptop
with performance and efficiency cores, is in [docs/PERFORMANCE.md](../docs/PERFORMANCE.md).

## Scenarios

Everything is drawn off-screen. By default `HeadlessWindow` draws, with Skia's CPU rasteriser
replaying the scene. With `KPUI_RENDERER=gpu`, `GpuBenchmarkHost` batches the scene for the
GPU renderer, draws it with WebGPU into a texture as large as the window and waits until the
GPU is done; text is shaped by Skia in both, so only the replay differs. The run fails if there
is no WebGPU adapter, or if the GPU renderer would leave an operation out.

| Scenario | What is drawn | What is measured |
| --- | --- | --- |
| `bigList` | 10 000 rows, each a `View` with three texts and a hover style, in a plain scroll container: nothing is virtualised, every row is part of the tree. 800 × 600. | `firstFrame`: the first frame of a new window (every text is shaped). `steady`: scrolling by one row per frame with the pointer resting on the list, so the hover style moves along. Its time varies more between runs than the others (about ±20 %): it is spent fetching 10 000 rows from memory, and where they lie differs from run to run. |
| `smallChange` | The same list. | One `state` assignment in one visible row view, then the frame it causes. |
| `bigList` and `smallChange`, `…Lazy` | The same rows in a `uniformList`, which builds only the rows in view: the twin of Compose's `LazyColumn` (see below). | As above. |
| `textHeavy` | An editor-like view: a `uniformList` of 200 visible lines × 120 columns of monospace text split into coloured tokens, with a line-number gutter. 1040 × 3200. | Scrolling by one line per frame. |
| `editorScroll` | The editor of track E (`examples/editor`, stage E0) showing a Kotlin file of 100 000 lines: a rope, a tokenizer that works line by line, and a `uniformList` of the lines in view. 1000 × 800. It replaces the synthetic `textHeavy` as the reference for frame cost on real code; `textHeavy` stays for the comparison with Compose. | `open`: a new window showing the file, with building its rope as the input. `scroll`: one line per frame. `jump`: a page per frame, so every frame builds and tokenizes a screenful of lines it has not seen. |
| `editorType` | The same editor and file, edited in its middle (stage E1): each keystroke is a command of the document, an edit of the rope that the highlighter follows from the changed line on, and the code view rendering the lines in view again. 1000 × 800. | `type`: a character per frame, a line break every 30. `caret`: the caret moves a line per frame. |
| `editorTypePhone` | The same editor and file at a phone's size (412 × 892, a Galaxy S24 Ultra), focused by a finger so that the extra keys of stage EM1 show. | `type`: a soft keyboard composing a word a letter per frame and committing it with a space, through the window's input-method calls. `delete`: its backspace (`deleteSurroundingText`) a character per frame. After each call the text around the caret and the caret's place are read, as Android's input connection does; that is part of the input's time. |
| `editorProblems` | The same editor and file with a language server's problems marked (stage E3): one every 50 lines, errors and warnings in turn, each a wavy line and a coloured line number. 1000 × 800. | `scroll`: a line per frame. `type`: a character per frame, after which the problems are placed on their lines again. |
| `editorSemantic` | The same editor and file with a language server's colouring (stage E3, part 2): two tokens on every line, a property and a parameter, laid over the tokenizer's tokens of each line in view. 1000 × 800. | `scroll`: a line per frame. `type`: a character per frame, after which the colouring is moved along with the edit, as it is until the server answers again. |
| `ideSwitch` | The editor's IDE shell (stage E2) on a project of 40 folders of 50 files, listed from memory, with 8 files of 2000 lines open in tabs. 1000 × 800. | `tabs`: the next tab comes to the front per frame, another editor's lines are built. `goToFile`: a new query for go-to-file per frame, a fuzzy match over all 2000 paths and its list of results. |
| `feed` | 100 000 posts of one to five wrapped lines (an author and a body, with a hover style and a hairline) in a `list`, which measures rows as they come into view (roadmap V2). 800 × 600. | `scroll`: scrolling by 40 px per frame under a resting pointer. `jump`: scrolling by 20 000 px per frame, so that every frame builds and measures posts it has not seen. The Compose twin is a `LazyColumn`. |
| `scene3d` | 3D in a canvas (roadmap K16): a ring of 22 spheres and a floor, about 5000 triangles, lit by the sun, a lamp and fog, drawn as one triangles operation. 800 × 600. | `turn`: the ring turns a degree per frame, so every triangle is moved, lit, sorted and projected again. K16's budget for its paint is 1 ms. On this laptop it takes about 0.2 ms, on the JVM and on Kotlin/Native alike. On a Galaxy S24 Ultra the same ring was timed inside the gallery's canvas while a slider turned it. It took 0.5–0.7 ms at first and settled at 0.88 ms (median) once the phone had lowered its clock. `shadows`: the same, every sphere casting its shadow with a soft rim on the floor (drawn in a layer); on this laptop the paint rises from about 0.17 to 0.41 ms (0.29 without the rims), and Skia's raster replay from 2.1 to 4.1 ms, most of it the layer and the rims' blending. |
| `idle` | The list again. | 1 000 chances to draw with nothing changing. It must draw no frame; the run fails otherwise. |

## Columns

- **frame**: the whole frame, `Window.draw` plus replaying the scene (median and 95th percentile).
- **latency**: input to pixels, the median of handling the input that caused the frame (the
  scroll event, or the state assignment a handler would make) plus the frame. `n/a` for first
  frames, which no input causes. Off-screen there is no display to wait for: a window adds the
  time until its next refresh, up to one frame interval, to this.
- **render / layout / paint**: the phases inside `Window.draw`, from `Window.onFrameStats`.
  `render` is the time inside `View.render()`; `layout` is resolving styles, building layout
  nodes, measuring text and flexbox; `paint` is emitting draw operations and hitboxes.
- **replay**: what the frame took beyond `Window.draw` on the calling thread, i.e. the
  renderer. For the GPU: batching, uploading, recording and submitting the draw calls.
- **gpu wait**: how long the frame then waited for the GPU to finish; 0 with Skia. A window
  does not wait (it presents the frame and goes on), so this is latency, not work of the UI
  thread. The frame column includes it.
- **alloc/frame**: bytes the UI thread allocated during the frame (JVM heap only; native Skia
  memory is not counted). `n/a` on Kotlin/Native, whose runtime counts no allocated bytes.
- **gc pauses**: collections that ended during the measured frames and how many milliseconds
  they stopped the program in all, e.g. `2 / 0.31`. On the JVM from the collectors that pause
  (G1's young and full collections, in whole milliseconds); on Kotlin/Native from the
  runtime's statistics of its last collection, read after every frame.
- **draw ops**, **views**: size of the scene and number of views whose `render()` ran.

Reading the phases costs two clock reads per rendered view, 20 000 in the first frame of the
list scenarios. That time is part of `render` and `frame`.

Since M1 an unchanged view is reused instead of rendered, and `draw ops` counts only what is
inside the clip: reused views outside it are left out of the scene. Since M2 a view renders
only when its state changed, so `views` is 0 for frames that scroll or move a hover style, and
1 in `smallChange`.

`alloc/frame` is the number the allocation work (M2) is measured by, and unlike the times it
is the same on every run and machine. The tests check it for the two scrolling scenarios with
small numbers of rows (`steadyFramesAllocateLittle`).

What the first frame allocates can change the times of the frames after it. If it is more than
the collector's young generation holds, the collector runs during that frame and copies the
rows to other places in another order, and the list scenarios, which spend their time fetching
rows from memory, get slower by up to a factor of two. To tell this from a frame that really
costs more, run the scenario again with a young generation that holds the first frame:
`JAVA_TOOL_OPTIONS=-Xmn1200m ./gradlew :benchmarks:run -Pscenarios=smallChange --no-daemon`.

## The Compose twin

`benchmarks/compose` is a separate module that draws the same views with Compose Desktop
(`foundation` only, no Material), so that "faster than Compose" is measured (roadmap P1). It is
the only module that depends on Compose, and `verify` does not build it.

```bash
./gradlew :benchmarks:run :benchmarks:compose:run   # kpui first: the twin prints both side by side
./gradlew :benchmarks:compose:test                  # the twin's own checks
```

Its scenes are `ImageComposeScene`s: Compose's off-screen window, which composes, lays out and
draws into a Skia raster surface on the calling thread, as `HeadlessWindow` does. Same window
sizes, texts, fonts and colours; the pictures it writes to `benchmarks/build/results/compose/`
match kpui's (the list pixel for pixel; in the editor kpui gives a token of only spaces no width,
so its lines start without indentation). Where the two differ:

- Compose does not report its phases, so render, layout, paint and draw ops are `n/a`; `views`
  counts how often the composable of a row or a line ran.
- The first frame includes `setContent`, where Compose builds its tree, as kpui's includes
  rendering every view.
- Scrolling goes through the scroll state (`dispatchRawDelta`) instead of a wheel event,
  because Compose animates wheel scrolling on the desktop over several frames. It leaves out a
  hit test kpui does. A `LazyColumn` lays out the new line during that call, so in `textHeavy`
  part of Compose's work is in `latency` and not in `frame`.
- A state written outside a composition reaches Compose when the snapshot sends its apply
  notifications, which a window's dispatcher does after each event; that is part of the input.
- The measurements ending in `Lazy` put the rows in a `LazyColumn`, as a Compose developer
  would write them; kpui's runner puts them in a `uniformList` for those.

## Layout of the module

`commonMain` holds the views (`Views.kt`), the runner with the scenarios (`Runner.kt`) and the
report (`Report.kt`); it talks to the platform through `BenchmarkHost`. `desktopMain` implements
that host and `main`, and `GpuBenchmarkHost` (`GpuHost.kt`). `linuxMain` does the same for
Kotlin/Native (`NativeHost.kt`, `Main.kt`): WebGPU through `kpui-native`, text from HarfBuzz
and FreeType, as in a native window. The tests run every scenario with small numbers, on the GPU too
where there is an adapter, on the JVM and on Kotlin/Native (`NativeBenchmarksTest`), and are
part of `./gradlew verify`; the full runs are not. Two tests
measure the GPU renderer on the editor of `textHeavy` at a scale of 2: `BatchingCostTest`
(batching allocates nothing in a frame like the one before) and `ReplayCostTest` (the GPU at
least twice as fast as Skia).
