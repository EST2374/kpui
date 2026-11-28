# Performance

What a frame costs on the JVM and on Kotlin/Native, measured with the scenarios of
[benchmarks/README.md](../benchmarks/README.md) (roadmap M0), and what was learnt making the native
build keep up (M9). Start-up and memory are in the roadmap (M6, part 5) and repeated below.

## How to measure

```bash
./gradlew :benchmarks:run                          # JVM, Skia's CPU rasteriser replays
KPUI_RENDERER=gpu ./gradlew :benchmarks:run        # JVM, WebGPU replays
./gradlew :benchmarks:runNative                    # Kotlin/Native, WebGPU replays
./gradlew :benchmarks:runNative -Pgc=pmcs          # linked with another collector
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

## Follow-ups

- **Skip kept children that did not change.** Today a container lays out and paints every
  child view in every frame it is laid out, changed or not (the "unit of rendering" row of the
  roadmap's status table). Visiting only the views that changed would make `smallChange` cost
  what one row costs, on both runtimes; it is the change that would close the native gap
  rather than narrow it.
- **Hitboxes of a kept view in fewer objects.** A row view keeps its hitbox in six arrays of
  one entry each, and appending them is a sixth of a `smallChange` frame natively.
- **Allocated bytes on Kotlin/Native.** The runtime counts none, so `alloc/frame` is `n/a`
  natively and `steadyFramesAllocateLittle` guards the JVM only.
