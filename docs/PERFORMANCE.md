# Performance

What a frame costs on the JVM and on Kotlin/Native, measured with the scenarios of
[benchmarks/README.md](../benchmarks/README.md) (roadmap M0), how that compares with Compose
Desktop drawing the same views (P1), and what was learnt making the native build keep up (M9). Start-up and memory are in the roadmap (M6, part 5) and repeated below. The latest measurement of all of it,
with the state before it run beside it, is the first section after "How to measure".

## How to measure

```bash
./gradlew :benchmarks:run                          # JVM, Skia's CPU rasteriser replays
KPUI_RENDERER=gpu ./gradlew :benchmarks:run        # JVM, WebGPU replays
./gradlew :benchmarks:runNative                    # Kotlin/Native, WebGPU replays
./gradlew :benchmarks:runNative -Pgc=pmcs          # linked with another collector
./gradlew :benchmarks:run :benchmarks:compose:run   # JVM, the same views in Compose Desktop beside kpui's
```

All three run the same scenarios from `commonMain`. The JVM with WebGPU and the native program
draw with the same pipelines (`kpui-gpu` batches, wgpu-native draws), so the fair comparison is
between those two; on the JVM text is shaped by Skia, natively by HarfBuzz, as in their windows.

**On a laptop with performance and efficiency cores, pin the runs to the performance cores.**
The machine below is a Core Ultra 7 155H: six performance cores (CPUs 0–11 with their second
threads), eight efficiency cores (12–19) and two low-power ones (20–21). Unpinned, the
scheduler puts the UI thread on either kind, and the same program measures 3.1 ms of layout in
one run and 4.1 ms in the next. Pinned, runs repeat within a few percent:

```bash
taskset -c 0-11 ./gradlew --no-daemon :benchmarks:runNative
KPUI_RENDERER=gpu taskset -c 0-11 ./gradlew --no-daemon :benchmarks:run
```

`--no-daemon` matters for the JVM: the benchmark's JVM is forked by Gradle and inherits its
affinity, which a daemon started earlier does not have. Compare numbers from one sitting only;
the power profile (and whether the machine runs on battery) moves all of them.

## The state on 2026-12-31, against 2026-12-11

Everything below was measured again on 2026-12-31 at `1ea9898fa`, on the laptop of the other
sections (Core Ultra 7 155H, Intel Arc graphics through Vulkan, Linux 7.4), in its power-saver
profile on mains, pinned to the performance cores and without a Gradle daemon, with OpenJDK
25.0.5 and Kotlin/Native 2.4.20. The tables further down are the measurements of their own days
and stay as they were: numbers of two sittings do not compare, as the first table shows.

**The machine was slower that evening, by what Compose tells.** The Compose twin has not changed
since 2026-11-28 (Compose Desktop 1.12.2, the same views), and yet it took a quarter to a half
longer than in the table of that day: 252 ms instead of 188 for a steady frame of the tree of
10 000 rows. So only the ratio to Compose says something about kpui here. Each number is the mean
of the second and third of three runs (the first ran beside another build and was left out); the
two runs differed by under 10 % except where a range is given.

| Scenario | kpui frame | Compose frame | kpui latency | Compose latency | kpui alloc | Compose alloc |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `bigList` / `firstFrame` | 389 | 3 708 | – | – | 99.1 MB | 979 MB |
| `bigList` / `steady` | 4.1–4.7 | 252 | 4.1–4.7 | 252 | 1.9 kB | 9.7 kB |
| `smallChange` / `frame` | 1.14 | 259 | 1.15 | 261 | 4.4 kB | 8.1 kB |
| `bigList` / `firstFrameLazy` | 4.2 | 71 | – | – | 284 kB | 1.07 MB |
| `bigList` / `steadyLazy` | 1.32 | 2.5–2.9 | 1.35 | 4.7–5.3 | 14 kB | 12 kB |
| `smallChange` / `frameLazy` | 0.94 | 1.13 | 0.95 | 1.18 | 4.4 kB | 8.8 kB |
| `textHeavy` / `scroll` | 41.2 | 43.2 | 41.3 | 49.3 | 39 kB | 14 kB |
| `feed` / `scroll` | 2.3 | 2.6 | 2.3 | 3.6 | 12 kB | 8.6 kB |
| `feed` / `jump` | 3.6 | 18.3 | 3.6 | 106 | 189 kB | 935 kB |

Against Compose kpui stands where it stood or better: a steady frame of the whole tree takes a
sixtieth of Compose's time (a thirty-seventh in November, before a frame visited only what
changed), scrolling the lazy list half of it (two thirds), and the text-heavy editor is still a
tie in time in which Compose allocates a third of what kpui does.

**Old against new, in one sitting.** To tell what the code changed from what the evening
changed, the state of 2026-12-11 (`84ced04b6`, the commit of the editor's tables below) was built
beside today's and the two were run in turn: three runs each of the native benchmark program, two
each on the JVM. Medians in milliseconds a frame; the last column is new over old.

| Scenario | Native, 12-11 | Native, 12-31 | | JVM Skia, 12-11 | JVM Skia, 12-31 | |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `bigList` / first frame | 347 | 346 | 1.00 | 385 | 391 | 1.01 |
| `bigList` / steady | 3.85 | 4.31 | 1.12 | 3.55 | 4.12 | 1.16 |
| `bigList` / first frame, lazy | 1.69 | 1.24 | 0.73 | 4.05 | 4.42 | 1.09 |
| `bigList` / steady, lazy | 0.72 | 0.81 | 1.13 | 1.22 | 1.32 | 1.08 |
| `smallChange` | 0.93 | 0.87 | 0.94 | 1.10 | 1.17 | 1.06 |
| `textHeavy` / scroll | 6.61 | 5.92 | 0.90 | 40.3 | 40.4 | 1.00 |
| `editorScroll` / open | 4.02 | 5.98 | **1.49** | 10.6 | 16.1 | **1.52** |
| `editorScroll` / scroll | 1.47 | 1.63 | 1.11 | 2.85 | 3.06 | 1.07 |
| `editorScroll` / jump | 2.74 | 3.54 | 1.29 | 4.19 | 4.57 | 1.09 |
| `editorType` / type | 2.70 | 3.62 | **1.34** | 4.33 | 4.74 | 1.09 |
| `editorType` / caret | 2.52 | 3.11 | 1.23 | 3.66 | 4.02 | 1.10 |
| `editorProblems` / scroll | 1.50 | 1.65 | 1.10 | 2.67 | 2.88 | 1.08 |
| `editorProblems` / type | 3.20 | 3.34 | 1.04 | 4.12 | 7.75 | **1.88** |
| `editorSemantic` / scroll | 1.48 | 1.44 | 0.97 | 2.62 | 2.84 | 1.08 |
| `editorSemantic` / type | 3.59 | 4.59 | 1.28 | 5.08 | 8.78 | **1.73** |
| `ideSwitch` / tabs | 3.28 | 3.89 | 1.19 | 4.73 | 5.70 | 1.21 |
| `ideSwitch` / goToFile | 3.90 | 4.21 | 1.08 | 7.52 | 7.93 | 1.05 |

- **The framework's own scenarios hold.** First frames, the changed row and the text-heavy view
  cost what they cost three weeks before, natively a tenth less where text is drawn. Scrolling
  the list of 10 000 rows costs an eighth more on both; nobody has looked for the reason.
- **The editor's frames got heavier while it grew.** Opening the file takes half as long again
  on both runtimes, a typed character a third more natively. Two scenarios nearly doubled on the
  JVM with Skia's CPU rasteriser and not natively, typing with problems or a language server's
  colours shown: the time is in the replay, so more is painted per key there than before. Since
  2026-12-22 the runner also drives the editor's own coroutines (`b0cf74725`), which the old
  state's scenarios did not; part of these two may be work that was always there and not
  measured. Every frame is still far inside a refresh of 120 Hz. Finding what was added per key
  is open.

**Start-up and memory**, the same two states in turn, seven warm starts each, the median and the
range of the wall time until the program ended after its first frame (`--startup`), and the peak
resident memory by then:

| Program | 12-11 | 12-31 | Peak, 12-11 | Peak, 12-31 |
| --- | ---: | ---: | ---: | ---: |
| Gallery, native, WebGPU | 216 ms (210–240) | 247 ms (229–332) | 100 MB | 105 MB |
| Gallery, JVM, Skia | 1 299 ms (1 249–1 579) | 1 772 ms (1 722–1 796) | 224 MB | 235 MB |
| Gallery, JVM, WebGPU | 1 628 ms (1 532–1 759) | 2 011 ms (1 959–2 053) | 241 MB | 267 MB |
| Editor, native, 12-line C file | 217 ms (205–233) | 280 ms (271–343) | 101 MB | 133 MB |
| Editor, native, Kotlin file of 100 000 lines (3.2 MB) | 235 ms (228–253) | 296 ms (272–317) | 117 MB | 143 MB |
| Editor, JVM, Skia, the C file | 1 540 ms (1 512–1 562) | 1 812 ms (1 793–1 872) | 211 MB | 225 MB |
| Editor, JVM, Skia, the Kotlin file | 1 569 ms (1 560–1 673) | 1 902 ms (1 832–1 948) | 235 MB | 231 MB |

The old state starts as the tables below say it did (216 and 217 ms natively), so here the
evening changed nothing and the difference is the programs'. They grew: the native gallery is
6.2 MB (3.0 MB when it was first measured), the native editor 19.2 MB with its symbols (5 MB),
and the desktop example, whose `--startup` is the "Gallery, JVM" of these tables, has become the
program that starts every example app: its class path went from 14 jars and 22 MB to 73 jars and
82 MB, with the messenger's libraries among them, and it loads 3 860 classes until the first
frame where it loaded 3 540. That is where its 470 ms went, not into the gallery's views. A
gallery of its own with only kpui on its class path, or the cache of loaded classes that the
editor's `bin/kpui-editor` already has (below), would give them back. The native editor holds
32 MB more at its first frame; nobody has looked at what.

**The web gallery's download**, built as the site publishes it
(`:examples:web:wasmJsBrowserDistribution -Pkpui.webFonts=site`), in bytes as built and
compressed with `gzip -9`, beside the table of "The web gallery" below:

| Part | Size then | gzip then | Size, 12-31 | gzip, 12-31 |
| --- | ---: | ---: | ---: | ---: |
| kpui and the gallery (WebAssembly) | 545 KB | 205 KB | 1.21 MB | 431 KB |
| HarfBuzz (WebAssembly) | 444 KB | 179 KB | 444 KB | 179 KB |
| JavaScript | 107 KB | 38 KB | 123 KB | 42 KB |
| **Code** | **1.10 MB** | **422 KB** | **1.78 MB** | **654 KB** |
| Fonts (Noto Sans in four faces, Hebrew, Arabic, and since then three small subsets for the symbols, CJK and emoji the gallery shows) | 2.77 MB | 1.39 MB | 2.80 MB | 1.41 MB |
| **With fonts** | **3.87 MB** | **1.81 MB** | **4.58 MB** | **2.06 MB** |

The gallery's own module has more than doubled, with the 3D section, the animated pictures and
the components that came since; the fonts are still two thirds of what a visitor fetches. Time
to the first frame and the frame's cost in a browser were not measured again.

**On the phone.** A Galaxy S24 Ultra (SM-S928B, Android 17, One UI 9, 120 Hz) with the release
build of the same commit, charging over USB, on 2026-12-31:

| What | Measured | How |
| --- | --- | --- |
| An app's screen opens, in the running process | 40–63 ms, the median of five for each of 17 apps (calculator 45, clock 41, notes 41, calendar 51, weather 63) | `am start -W`, `TotalTime`; each app's five within 23 ms |
| Isle starts cold (a package of its own) | 537 ms (532–750) | `am start -S -W`, five times |
| Swiping the launcher's pages | median 5 ms, 90th percentile 6, 99th 14–15, 1.8 % of frames late | `dumpsys gfxinfo`, 900 frames, twice |
| Opening and closing the drawer | median 6 ms, 90th 13–14, 99th 15–16, 13 % late | 265 frames, twice |
| Scrolling the settings, the component gallery | median 7 and 6 ms, 99th 9 and 10, under 0.5 % late | 1 700 frames each, twice |
| At rest on the home screen, a minute | 50 ms of processor time, 1 frame | `/proc/<pid>/stat` |
| Screen off, three minutes | 80 ms of processor time, no frame | the same |
| Memory of the process with all apps | 164–264 MB (PSS), by what was open before | `dumpsys meminfo` |
| Memory of the keyboard, of Isle | 39–71 MB, 71 MB | the same |
| The weather's scene, as it was set, half a minute | 24 frames a second, median 10 ms, 99th percentile 14, none late; 24 % of one core | `dumpsys gfxinfo`, `/proc/<pid>/stat` |
| Isle at rest, twice half a minute | 20–25 frames a second with the display at 60 Hz, median 12–13 ms; 27–32 % of one core, and 14 % for SurfaceFlinger | the same |

A cold start of the package with all apps was not measured: it holds the phone's home, phone and
SMS roles and its alarms, and stopping it by force for a number would take those from the phone
in daily use. The battery was not measured either, as the phone was charging; the processor time
at rest is all that can be said. The launcher's pages turn faster than in its roadmap's table of
2026-12-04 (median 8 ms, 99th percentile 23); the drawer has the same median and 99th percentile
and more frames counted late (13 % against 9 %); whether the two days counted late frames alike was not checked.

## kpui against Compose

`benchmarks/compose` draws the views of the scenarios with Compose Desktop 1.12.2 (foundation
only), off-screen in an `ImageComposeScene`, which like kpui's `HeadlessWindow` draws with Skia's
CPU rasteriser on the calling thread; both use Skiko 0.150.2, the same fonts and the same window
sizes, and the list draws pixel for pixel the same picture. What differs in how the two are
driven is in [benchmarks/README.md](../benchmarks/README.md) ("The Compose twin"). Each list
scenario runs twice: with the tree kpui's scenario has (a plain scrolling column, every row in
it) and with the rows virtualised, `uniformList` in kpui and `LazyColumn` in Compose, which is
what either would be written with.

Measured on 2026-11-28 on the laptop described above, in its low-power profile, pinned to the
performance cores, OpenJDK 25.0.5, a 2 GB heap for both; each number is the mean of the medians
of two runs, in milliseconds. *Latency* is input to pixels: handling the scroll event or the
state assignment, plus the frame it causes.

| Scenario | kpui frame | Compose frame | kpui latency | Compose latency | kpui alloc | Compose alloc |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `bigList` / `firstFrame` | 363 | 2 959 | – | – | 89.7 MB | 979 MB |
| `bigList` / `steady` | 5.05 | 188 | 5.09 | 188 | 2.1 kB | 9.7 kB |
| `smallChange` / `frame` | 3.69 | 168 | 3.70 | 169 | 4.4 kB | 8.1 kB |
| `bigList` / `firstFrameLazy` | 3.23 | 48.1 | – | – | 255 kB | 1.07 MB |
| `bigList` / `steadyLazy` | 1.21 | 1.92 | 1.22 | 3.55 | 14 kB | 12 kB |
| `smallChange` / `frameLazy` | 0.93 | 1.10 | 0.93 | 1.14 | 5.8 kB | 8.8 kB |
| `textHeavy` / `scroll` | 39.1 | 40.2 | 39.1 | 44.3 | 44 kB | 13 kB |

What the numbers say:

- **A tree with every row in it is where kpui's design shows most.** kpui keeps the views that
  did not change and leaves what is outside the clip out of the scene; it still walks the
  10 000 kept views, so a frame takes 4–5 ms instead of the 1 ms of the virtualised list. In
  Compose the rows outside the viewport cost 170–210 ms per frame (the two runs of `steady`
  measured 211 and 166), against 2 ms for the same picture from a `LazyColumn`.
  Building the 10 000 rows allocates 979 MB in Compose, so the first frame runs 21 collections
  that stop it for 2.3 s of its 3 s; kpui allocates 90 MB and collects nothing. Nobody writes a
  list like this in Compose, but the same holds for any large tree that is not a lazy list: a
  form, a document, a canvas of many nodes.
- **Virtualised, the two are close.** Scrolling, kpui's frame takes two thirds of Compose's
  time and its latency a third (a `LazyColumn` composes the row that comes into view while it
  handles the scroll, before the frame); a small change takes 15 % less time. The first frame
  of a new window differs most: Compose takes 48 ms (37 ms after 30 warm-up windows instead of
  two, so it is not the JIT), kpui 3.2 ms. Where Compose's fixed cost per window goes was not
  investigated.
- **Where Compose does better: allocation in the editor.** `textHeavy` is a tie in time,
  because Skia's CPU rasteriser drawing 2 900 texts into a 1040 × 3200 picture is 97 % of
  kpui's frame (its `replay`) and evidently most of Compose's; Compose then needs 4 ms more
  latency for the line it composes while scrolling. But Compose allocates 13 kB per frame there against kpui's 44 kB,
  and slightly less in `steadyLazy`.
  Since 2026-12-26 kpui allocates about a fifth less in the scrolling scenarios: every text was
  laid out twice, a list made the two boxes for its rows out of sight again with every row, and
  a resting pointer cost a list and a set a frame. Bytes do not depend on the machine, so these
  are from one machine before and after, the middle one of three runs each:
  `textHeavy` / `scroll` 47.8 kB to 39.4 kB, `bigList` / `steadyLazy` 15.8 kB to 13.5 kB,
  `feed` / `scroll` 15.8 kB to 12.4 kB, `bigList` / `steady` 2.2 kB to 1.9 kB, `smallChange`
  5.5 kB to 4.7 kB, the first frame of 10 000 rows 105 MB to 101 MB. (The table above is
  older and from the laptop; the code grew since, hence 47.8 kB where it says 44.) Of the
  39 kB the editor still allocates, 12 kB are a rectangle and a point for each of the 210
  rows painted, which the API of an element is made of, and most of the rest is the new line:
  a dozen `Text` elements with a `Style` (256 bytes), a layout node and a layout each, where
  Compose reuses the nodes of the line that left. Frame times were not measured again.
- **Not measured.** Drawing on the GPU (a Compose window draws with Skia's GPU back end, kpui
  with Skia or with WebGPU, which takes `textHeavy` from 40 ms to 7 ms); latency in a real window,
  where both wait for the display's next refresh and Compose animates wheel scrolling over
  several frames; Android; start-up and memory of a whole application; and Compose code
  optimised beyond the plain version (stable lambdas, `graphicsLayer`, an `AnnotatedString` per
  editor line instead of a text per token).

The full tables, with `n/a` where Compose reports no phases, come from the two commands above;
`:benchmarks:compose:run` prints the side-by-side table when kpui's results are there.

## Native against the JVM

Measured on 2026-11-27 on that laptop (integrated Intel Arc GPU, Vulkan), on battery in its
power-saving profile, pinned to the performance cores; each number is the mean of the medians
of two runs, in milliseconds per frame. Kotlin/Native 2.4.20 (release build, default collector
and allocator), OpenJDK 25.0.5.

| Scenario | JVM, Skia | JVM, WebGPU | Native, WebGPU | Native against JVM, WebGPU |
| --- | ---: | ---: | ---: | ---: |
| `bigList` / first frame | 383.6 | 356.8 | 317.5 | 0.89× |
| `bigList` / steady | 6.8 | 9.4 | 6.1 | 0.65× |
| `smallChange` | 4.2 | 5.2 | 5.9 | 1.12× |
| `textHeavy` / scroll | 42.3 | 7.3 | 7.2 | 0.99× |
| `idle` | no frame | no frame | no frame | – |

With the same renderer, the native build is within 1.2× of the JVM build in every scenario,
and faster in three of four. Against the JVM's default renderer it is 6 times faster where
there is much text to draw (`textHeavy`) and 1.4 times slower in `smallChange`, the scenario
in which the UI work, not drawing, is the frame. That frame, phase by phase:

| `smallChange` | layout | paint | replay | GPU wait |
| --- | ---: | ---: | ---: | ---: |
| JVM, Skia | 1.71 | 1.23 | 1.21 | – |
| JVM, WebGPU | 2.16 | 1.27 | 0.88 | 0.76 |
| Native, WebGPU | 2.89 | 1.54 | 0.67 | 0.76 |

Laying out and painting the list costs natively about 1.3 times what it costs on the JVM;
batching and submitting for the GPU costs less. Why, and what was done about it, is below.

What the changes of M9 did, frame medians before (`main`) and after, same sitting:

| Scenario | Native | JVM, WebGPU | JVM, Skia |
| --- | --- | --- | --- |
| `bigList` / first frame | 316.3 → 317.5 | 357.7 → 356.8 | 394.8 → 383.6 |
| `bigList` / steady | 6.8 → 6.1 | 9.6 → 9.4 | 7.5 → 6.8 |
| `smallChange` | 6.6 → 5.9 | 5.5 → 5.2 | 4.5 → 4.2 |
| `textHeavy` / scroll | 7.5 → 7.2 | 7.4 → 7.3 | 41.6 → 42.3 |

The changes are in common code, so the JVM gets them too; differences below a few percent are
noise. Start-up and memory, from M6 (warm starts, median of five):

| Gallery | Start to first frame | Peak resident memory |
| --- | --- | --- |
| Native, WebGPU | 198 ms | 97 MB |
| JVM, Skia | 1123 ms | 211 MB |
| JVM, WebGPU (`KPUI_RENDERER=gpu`) | 1409 ms | 232 MB |

## The editor, native and on the JVM (E4)

The editor of track E as a Kotlin/Native program (`examples/editor/native`) against the JVM
program (`examples/editor/desktop`), on the machine above. Start-up: from starting the program
to the end of the first frame with the file it was given read, coloured and painted, which is
where both end with `--startup`; wall time measured from outside, warm starts, median of six,
with the language server switched off (`--lsp=.kt=kotlin:/nonexistent`) so that only the
editor is measured. Memory is the peak resident set (`VmHWM`) at that frame.

| Editor | 12-line C file | Peak memory | 100 000-line Kotlin file (4.4 MB) | Peak memory |
| --- | --- | --- | --- | --- |
| Native, WebGPU | 216 ms | 98 MB | 243 ms | 115 MB |
| JVM, Skia | 1604 ms | 209 MB | 1652 ms | 243 MB |
| JVM, WebGPU (`KPUI_RENDERER=gpu`) | 1889 ms | 220 MB | 1992 ms | 249 MB |

```bash
./gradlew :examples:editor:native:linkReleaseExecutableLinuxX64 :examples:editor:desktop:installDist
examples/editor/native/build/bin/linuxX64/releaseExecutable/kpui-editor.kexe File.kt --startup
examples/editor/desktop/build/install/desktop/bin/desktop File.kt --startup
```

(The native program needs `LD_LIBRARY_PATH` naming `build/wgpu-native/*/lib` and
`build/accesskit/*/lib` when run from the build; the JVM program needs Java 22 or later.)
The release program is 5 MB, with its symbols.

`bin/kpui-editor` in the same folder starts the JVM program with an AOT cache of Java 25: the
classes that the first run loaded and linked, about 40 MB beside the program. On another machine
than the table's (4 virtual cores, a virtual display, drawn without a graphics card), median of
seven, `--startup`:

| Started with | 12-line C file | Peak memory | 99 000-line Kotlin file (2.3 MB) | Peak memory |
| --- | --- | --- | --- | --- |
| `bin/desktop` | 1118 ms | 209 MB | 1111 ms | 222 MB |
| `bin/kpui-editor`, second run on | 652 ms | 175 MB | 669 ms | 190 MB |

A class archive (`-XX:+AutoCreateSharedArchive`), which Java 19 has already, got it to 740 ms and
191 MB. Java makes the cache when a window is closed that was opened without an option
(`--startup` only reads it).

Frames of the editor's scenarios (`-Pscenarios=editorScroll,editorType,editorProblems,editorSemantic,ideSwitch`),
median frame in milliseconds, pinned to the performance cores and run without a daemon, the
better of two runs each: other builds ran on the machine at the same time, which moved single
runs by up to half.

| Scenario | Native | JVM, WebGPU | JVM, Skia |
| --- | --- | --- | --- |
| `editorScroll` / open | 6.9 | 16.7 | 16.1 |
| `editorScroll` / scroll | 1.2 | 1.8 | 3.8 |
| `editorScroll` / jump | 2.7 | 3.2 | 4.9 |
| `editorType` / type | 2.7 | 2.6 | 6.4 |
| `editorType` / caret | 2.1 | 2.1 | 4.9 |
| `editorProblems` / scroll | 1.2 | 1.7 | 3.0 |
| `editorProblems` / type | 2.7 | 3.6 | 5.1 |
| `editorSemantic` / scroll | 1.3 | 1.5 | 2.9 |
| `editorSemantic` / type | 3.7 | 4.2 | 6.7 |
| `ideSwitch` / tabs | 3.1 | 3.8 | 7.1 |
| `ideSwitch` / goToFile | 4.4 | 4.5 | 8.3 |

Natively a frame costs between two fifths of what it costs on the JVM with WebGPU (opening the
file, where the JVM still compiles) and as much (typing); against Skia's CPU replay a third to
a little over half. Start-up is where the native program differs most: it is on screen with the
file before the JVM has loaded its classes, in under half the memory.

## The web gallery

The gallery on the project's site (`/gallery/`, roadmap M10 part 4) is `examples/web` built
with `./gradlew :examples:web:wasmJsBrowserDistribution -Pkpui.webFonts=site`, which the Pages
workflow runs. What a visitor downloads, in bytes as built and compressed with `gzip -9`
(GitHub Pages compresses what it serves; the numbers say how much that can save):

| Part | Size | gzip |
| --- | --- | --- |
| kpui and the gallery (WebAssembly) | 545 KB | 205 KB |
| HarfBuzz (WebAssembly) | 444 KB | 179 KB |
| JavaScript (Kotlin's glue, `bidi-js`, `linebreak`, HarfBuzz's) | 107 KB | 38 KB |
| **Code** | **1.10 MB** | **422 KB** |
| Noto Sans regular, italic, medium, bold | 2.51 MB | 1.28 MB |
| Noto Sans Hebrew and Arabic, regular | 262 KB | 112 KB |
| **With fonts** | **3.87 MB** | **1.81 MB** |

The fonts are most of it. The site's set leaves out CJK (Noto Sans CJK, 20 MB) and colour
emoji (Noto Color Emoji, 10 MB), so the gallery's one line that shows them draws boxes for
those characters; semi-bold is made from medium, as on a desktop without that face. Subsetting
the fonts to the characters the gallery shows would make them much smaller, but every
character a visitor types beyond the subset would draw as a box.

Time to the first frame: from adding a frame with the page (1280 × 800 CSS pixels, scale 1) to
the end of the first frame the window drew, served from this machine (Core Ultra 7 155H, Intel
Arc graphics through Vulkan, Chrome 158 headless with `--enable-unsafe-webgpu
--enable-features=Vulkan --use-angle=vulkan --ignore-gpu-blocklist --enable-gpu`; without
these, or in Chrome for Testing, a headless Chrome gets SwiftShader, so check that
`(await navigator.gpu.requestAdapter()).info` names the real GPU, here `intel` / `xe-lpg`). Cold is a new browser
profile, three runs; warm is the median of seven to nine loads with the files in the
browser's cache, over six runs:

| Gallery | Cold | Warm | Window open (warm) |
| --- | --- | --- | --- |
| Web, WebGPU | 335–467 ms | 160–260 ms | 100–125 ms |
| Web, on the CPU (`?cpu`) | — | 390–450 ms | 90 ms |
| Native, WebGPU (from above) | — | 198 ms | — |

Until the window opens, the page fetches and compiles the two WebAssembly modules and registers
the fonts; the first frame after it shapes every text of the gallery and fills the glyph
atlas. Over a network the download comes on top: 1.8 MB is about a second and a half at
10 Mbit/s. The harness is a page that opens the gallery in an `<iframe>` and waits for
`window.kpuiReady` (set when the window is open) and two animation frames after it. A browser
tab in the background draws about once a second, so measure in a visible or headless one.

What a gallery frame costs, measured as the native program's `--bench` measures it: the
gallery at 1100 × 760 and scale 2, drawn offscreen frame after frame, once with the CPU
reference (what a browser with neither WebGPU nor WebGL 2 shows) and once with WebGPU, both
waiting for the GPU after each frame and submitting a hundred frames per wait. `./gradlew :kpui-web:bench` runs it
in a browser window, Chrome or with `-Pkpui.webBrowser=firefox` the Firefox that `FIREFOX_BIN`
names, and keeps the numbers in `kpui-web/build/results/gallery-bench.json`;
`./gradlew :examples:native:runReleaseExecutableLinuxX64 -PrunArgs=--bench` is the native side.
Chrome for Testing 156, which in a window gets the Intel GPU (`intel` / `xe-lpg`), and Firefox
Nightly 164, whose WebGPU is wgpu, the library under the native program's wgpu-native (it does not name its
adapter to a page). Medians in milliseconds per frame, the range over two to five runs on
2026-12-09, alternating and pinned to the performance cores:

| Gallery frame, 1100 × 760 at 2× | Native | Chrome | Firefox |
| --- | ---: | ---: | ---: |
| WebGPU, waiting for each frame | 2.1–3.0 | 4.2–4.5 | 100 |
| of it `Window.draw` (layout and paint) | – | 0.1 | under 1 |
| of it batching, uploads and submitting | – | 0.6 | 1–2 |
| WebGPU, a hundred frames per wait | 0.85–0.90 | 0.83–0.84 | 1.0–2.2 |
| CPU reference | 410–710 | 540–550 | 510–520 |

A page does not wait for its frames: it submits and returns to the event loop, so the row
that counts for a visitor is a hundred frames per wait, and there Chrome draws the gallery as
fast as the native program, in under a millisecond, and Firefox in one to two. Waiting for
each frame costs Chrome about 3.5 ms more, a round trip through its GPU process that the
native program's `wgpuDevicePoll` does not make. Firefox answers `onSubmittedWorkDone` only
every 100 ms, whatever the GPU did, so its waited frame shows that interval and its hundred
frames per wait are only as exact as it (its clock for pages also counts whole
milliseconds). The kpui host never waits for the GPU, only the tests' read-back does.
The work on the page's thread is small: `Window.draw` reuses the unchanged views of the
gallery, so a frame is mostly batching and handing instances and atlas pages to WebGPU.
The CPU reference costs about 1.3 times the native one (the native run varies between two
levels, likely the cores it lands on): WebAssembly runs the same Kotlin a little slower than
Kotlin/Native's release build. A page drawn on the CPU redraws the whole window in half a
second, so hovering and typing lag there; it is a fallback that shows the gallery, not one to
work in. An earlier sitting with other builds running (load around 11) gave Chrome 4.1–7.4 ms
waiting for each frame and 540–1090 ms on the CPU.

Since 2026-12-19 a browser without WebGPU draws with WebGL 2 before it falls back to the CPU,
and the bench measures it as a third run (`webgl` in the JSON; a frame is waited for by reading
one pixel back). It has not run on a GPU yet. Without one (four cores in a container, Chrome 158
headless, where WebGL 2 and WebGPU both run on SwiftShader, `-Pkpui.webBench=headless`), on
2026-12-19, medians in milliseconds per frame:

| Gallery frame, 1100 × 760 at 2×, no GPU | WebGL 2 | WebGPU | CPU reference |
| --- | ---: | ---: | ---: |
| Waiting for each frame | 207 | 423 | 314 |
| of it `Window.draw` (layout and paint) | 0.2 | 0.2 | – |
| of it batching, uploads and the draw calls | 0.7 | 0.7 | – |
| A hundred frames per wait | 156 | 444 | – |

So the page's own work is the same with both APIs, and where the browser draws WebGL in
software, WebGL 2 still costs half to two thirds of the reference, which runs on one thread.

## Garbage collection

Kotlin/Native 2.4 links one of four collectors (`-Pgc=`): concurrent mark and sweep (`cms`,
the default), parallel mark with concurrent sweep (`pmcs`), stop-the-world mark and sweep
(`stwms`) and none (`noop`). The allocator is chosen when linking too (`-Pallocator=`): the
runtime's own (`custom`, the default) or the C library's `malloc` (`std`). The `gc pauses`
column counts the collections that ended during the measured frames and how long they stopped
the program, from the runtime's statistics (`kotlin.native.runtime.GC.lastGCInfo`).

Pinned as above, in the same sitting as the numbers before, three runs each:

| Linked with | `bigList` first frames (7 of them) | collections in them, pauses in all | steady frames, all scenarios |
| --- | ---: | ---: | --- |
| `cms`, `custom` (default) | 310–317 ms each | 35, 0.3 ms | no collection |
| `pmcs`, `custom` | 312–315 ms | 42, 237–246 ms | no collection, frames as with `cms` |
| `stwms`, `custom` | 301–308 ms | 42, 265–268 ms | no collection, frames as with `cms` |
| `cms`, `std` | 500–503 ms | 35, 0.2 ms | 3 to 4 times slower: `smallChange` 25 ms |

- **The default is the right choice.** Its collections stop the program for about 10 µs each;
  marking runs on its own thread. `pmcs` and `stwms` stop it for about 6 ms per collection,
  which a first frame that builds 10 000 rows meets several times.
- **Steady frames do not collect at all**, with any collector: since M2 they allocate a few
  kilobytes, and the native heap does not fill up with that in a minute. The roadmap's worry,
  that allocation would dominate a native frame, holds for first frames only (below).
- **`malloc` is much slower**, both to allocate and for walking what it allocated; there is
  nothing to win by trading the runtime's allocator for it.

## Where the native frame goes

There is no `perf` on the machine the numbers come from, so the profiles were taken by stopping
the release program under `gdb` every 20 ms and counting the functions on the UI thread's stack
(a few hundred samples per profile, enough to rank, not to measure). The frames that differ
most between the two runtimes are those that walk a list of 10 000 kept rows: `smallChange`,
where one row renders and the list around it is laid out again, and the first frame.

**Steady frames: the walk over kept views.** A frame of `smallChange` asks each of the 10 000
row views whether it can be reused, adds it to the list's cache, lays the list out (a flexbox
pass over 10 000 items, each answered from its node's cache) and appends each row's kept
hitboxes. On the JVM the JIT inlines the small functions and collection calls that make up
this walk; Kotlin/Native compiles them ahead of time and leaves many of them calls. What the
profile found, and what changed (each measured against the program before it, pinned):

| Found | Changed | Effect on `smallChange` |
| --- | --- | --- |
| `ArrayList.add` for each kept row is a chain of calls with a `copyInto` of nothing | `ViewCache.children` is an array with a count | together with the two below, frame 6.2 → 5.9 ms |
| `Window.textStyle` was `textStyles.last()`, a bounds-checked call per row | the top of the stack is kept in a field | |
| `HitboxList.append` made four `copyInto` calls for the one box of a row | one loop over arrays held in locals | |
| `clips.lastOrNull()` per painted row | the top clip is kept in a field | paint about 0.1 ms less |
| `Length.resolve` compared with the `Auto` object, five times per item | the last branch is `else` | |
| `LayoutEngine.item`, a two-line function called six times per item, stayed a call | inlined by Kotlin (`inline`) | layout 3.2 → 2.8 ms |

Tried and dropped, because they made it slower:

- **More inlining by LLVM** (`-Xoverride-konan-properties=llvmInlineThreshold=400` instead of
  100): the program grows by a tenth and `smallChange` takes 8.0 ms instead of 6.4.
- **`===` for enums** in the flexbox loop, to avoid a call to `Enum.equals` that the profile
  showed: layout took 1 ms longer, consistently. Why was not looked into; presumably
  Kotlin/Native compiles `==` with an enum entry into something cheaper than loading the entry
  for `===`.
- **The `malloc` allocator**, see above.

What is left is spread over the walk: after the changes, the flexbox pass (`layoutNode`) has a
quarter of the samples of a `smallChange` frame, appending hitboxes a sixth (each kept row view
holds its one hitbox in six small arrays), and the reuse checks of `ViewElement` most of the
rest. The cure is not a faster walk but no walk: a container whose kept children did not
change should not visit them (see follow-ups).

**First frames: allocation.** The first frame of `bigList` renders 10 001 views. Natively,
`render` takes 40–50 ms of it against 8 ms on the JVM: building the elements is allocation, and
the JVM allocates by bumping a pointer in a thread-local buffer. Layout, which shapes 30 000
texts (HarfBuzz natively, Skia's shaper on the JVM), takes less time natively, so the whole
first frame is still shorter natively.

## Skipping unchanged views (V1)

Before V1 a container that was laid out again visited every child view, changed or not: one
changed row of `smallChange`'s 10 000 cost as much as the whole list. Now a change marks the
way to it, a frame visits only what is marked, and the list's picture is painted around the
row instead of again (ARCHITECTURE.md, "Visiting only what changed"). Pinned to the
performance cores, medians in ms, `main` before and V1 after:

| scenario | JVM frame | JVM layout + paint | native frame | native layout + paint |
| --- | ---: | ---: | ---: | ---: |
| `smallChange / frame` | 5.19 → 1.10 | 3.68 → 0.18 | 6.04 → 0.95 | 4.45 → 0.18 |
| `smallChange / frameLazy` (one row, for comparison) | 0.92 → 0.93 | 0.03 → 0.04 | 0.77 → 0.74 | 0.05 → 0.03 |
| `bigList / steady` | 5.38 → 3.27 | 3.79 → 1.89 | 6.77 → 5.64 | 5.07 → 3.99 |
| `feed / jump` | 3.68 → 3.52 | 1.75 → 1.75 | 1.63 → 1.61 | 0.67 → 0.67 |

The roadmap asked for `smallChange` within twice of one row: per frame it is 1.2 times one row
on the JVM and 1.3 times natively. Within `Window.draw`, what is left is copying: the list's
picture is put together from the old one around the row, and its 10 000 hitboxes are copied into
the window's list and back into the cache, about 0.15 ms on the JVM. Scrolling
`bigList` lays out less (nothing inside the rows is visited) and paints a little more, since
paint now is the first to fetch the rows' caches from memory; views out of sight are not
recorded for painting around them, which would otherwise cost each scrolled frame a write per
row. The other scenarios are unchanged.

## What the benchmarks do not draw with

The benchmarks and the tests draw through `HeadlessWindow`, which keeps one `SkiaSceneRenderer`
for its life. The desktop window made a new one for every frame (found 2026-12-31), with its
paint and every blur and colour filter, so none of what the renderer keeps lived longer than a
frame there. It keeps one now. A frame of 60 cards with shadows allocates 5.7 kB less on the JVM
(2.9 kB instead of 8.6 kB with the test run alone, 9.3 instead of 15.0 kB among the module's other
tests), beside the native objects; the time is the same within what can be told (7.5 against
7.7 ms, medians of 200 frames, each way twice in turn). `SkiaRendererKeptTest` holds the
difference and that both draw the same picture.

## Follow-ups

- **Hitboxes of a kept subtree as one block.** A view that is copied around a change copies
  the hitboxes of everything in it, twice per frame; a hitbox list that can refer to a kept
  view's list instead would make `smallChange` cost what one row costs inside `Window.draw`
  too. It is also where a row view's six arrays of one entry each would go.
- **Latency in a real window.** The harness measures input to pixels off-screen. A window adds
  the wait for the display and, with Compose, wheel animation; measuring that needs the
  platform's event time stamps and the time a frame is presented, in AWT and SDL hosts and in a
  Compose window.
- **Allocated bytes on Kotlin/Native.** The runtime counts none, so `alloc/frame` is `n/a`
  natively and `steadyFramesAllocateLittle` guards the JVM only.
