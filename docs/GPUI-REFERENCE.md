# GPUI as a reference

kpui is modelled on GPUI. Since late 2026 GPUI has its own repository,
[zed-industries/gpui](https://github.com/zed-industries/gpui) (Apache-2.0, guides at
[gpui.rs/docs](https://gpui.rs/docs/)). Before, it lived in `crates/gpui` of the Zed editor.
It now runs on macOS, Windows, Linux, in the browser and, experimentally, on iOS. Many of kpui's open
items already have an answer there that a production editor depends on. This page says where to look
before designing one of them. It was written against GPUI 0.3.0 (commit `92da699`, 2026-12-09);
paths are relative to the repository's `crates/` folder.

Read GPUI for its decisions and the traps it names, not to copy it. Its code is Rust built on
Taffy, cosmic-text and wgpu; kpui's rules (no allocation in hot paths, common code first, one
import) still decide the shape of a kpui feature.

```bash
git clone --depth 1 https://github.com/zed-industries/gpui.git ../gpui
```

## Where kpui's open items meet GPUI

| kpui item | Where GPUI answers it | Worth taking from it |
| --- | --- | --- |
| Gestures after I4; launcher H4, H6 (back gesture, drags) | `gpui/src/gestures.rs` | A drag that an element claims before the touch turns into a tap, long press or scroll (`TouchDragEvent`; kpui's `onDrag` and `onDragAfterLongPress`, #572). The edge swipe for back as a phased event that the innermost element claims (`BackGestureEvent`). Platform tuning in one struct (`GestureTuning`). Fling deceleration transcribed from Android's `OverScroller` spline, where kpui uses an exponential decay. Bounce and edge glow belong to the scroll container, not the recogniser. |
| Launcher H12 (motion); springs in general | `gpui/src/spring.rs`, `gpui/src/elements/animation.rs` | Springs that keep their velocity when the target changes; animation phases beyond 0..1 for animations in several stages. |
| Text input in the browser (done 2026-12-19: `TextMirror` in `kpui-web`) | `gpui_platform_web/src/ime_mirror.rs` | kpui's `BrowserWindow` kept its hidden textarea empty, so a phone keyboard saw no text around the caret for autocorrect, suggestions or backspace. GPUI mirrors a window of the document around the selection into the textarea. It writes to it at most once per turn of the event loop, because every write restarts the input method. The module comment explains how big that window is and why. kpui does the same and writes only when the field's text is not the textarea's; what the keyboard did is read from the textarea's text, not from the events. |
| A WebGL fallback (done 2026-12-19: `WebGlRenderer`, instances in textures as here; since 2026-12-29 native programs without Vulkan too) | `gpui_renderer_wgpu/src/shaders_webgl.wgsl`, `wgpu_context.rs` | WebGL2 has no storage buffers, so the instance data goes into a texture and the shader reads it texel by texel. The backend is chosen at start-up from the downlevel capabilities. |
| Emoji and missing glyphs in the browser (done 2026-12-20: `BrowserFonts` in `kpui-web`) | `gpui_platform_web/src/canvas_fallback.rs`, `canvas_text.rs`, `glyph_cache.rs` | Which graphemes may fall back to the browser's own fonts through a 2D canvas, and the limits of that check. kpui falls back for every character no registered face has, a glyph per grapheme cluster, and keeps colour where the canvas drew colour; a canvas cannot say whether the browser has a character, so one it lacks is drawn as the browser draws it. |
| iOS (known gap) | `gpui_platform_ios`, `gpui_platform_apple` | UIKit lifecycle, native text input, safe-area and keyboard insets, raw touches into the common recogniser, with the Metal renderer shared with macOS. |
| Grid layout (done, L1: `grid`, `gridCols`, `colSpan`, ... in `Styled.kt`) | `gpui/src/taffy.rs`, `gpui/src/style.rs` (`GridTemplate`, `GridPlacement`), `gpui/examples/grid_layout.rs` | The subset of CSS grid that GPUI exposes as styling calls. |
| Layout by the space a parent gives | `gpui/src/elements/container_query.rs` | Contents built after layout from the assigned size; they cannot influence that size. Compare with D2 (window size as state). |
| Accessibility on Windows and macOS (M8) | AccessKit; `docs/src/app/accessibility.md`, `gpui/examples/a11y.rs` | One tree for UI Automation, NSAccessibility and AT-SPI. A text input exposes its text runs and selection as synthetic children (`Element::a11y_synthetic_children`). Ids must stay stable across a change of label or value. |
| Tab order | `gpui/src/tab_stop.rs` | Focusable elements are appended every frame and sorted only when Tab is pressed. |
| The editor (E0, E1) and long lists | `sum_tree`, `gpui/src/elements/list.rs`, `uniform_list.rs`, `gpui/examples/input.rs` | The B-tree with summaries behind Zed's buffer, and lists of rows with any height. |
| Debugging tools (D5) | `gpui/src/inspector.rs`, `debug_overlay.rs`, `profiler.rs` | What GPUI shows next to what kpui's inspector shows. |

## GPUI's traps, and kpui's answer to each

GPUI's [AGENTS.md](https://github.com/zed-industries/gpui/blob/main/AGENTS.md) lists traps that its
past changes fell into. These apply to kpui as well:

- **What a cached view inherits must be part of its reuse key.** GPUI's example is opacity
  inherited from an ancestor. kpui draws opacity as a `pushLayer`/`popLayer` pair around the
  view's operations. A cached picture therefore holds no opacity from outside, and the
  `ViewCache` records the inherited text style and `Inherited` values it rendered with. Anything
  inherited that is added later needs the same treatment.
- **Ranges into recorded frame data.** GPUI keeps the buffers that cached views point into
  append-only. kpui instead moves the parts after a repainted view and keeps the shifts in
  `PictureMap` (`ViewCache.kt`). Code that records ranges into a picture must go through it.
- **Never update the app from an OS callback.** Win32 and AppKit re-enter while the framework is
  updating. That matters for kpui's Windows and macOS hosts (M5b, M6 part 6): defer to the UI
  dispatcher.
- **Tests use the scheduler's clock, never wall-clock time.** In kpui that is `VirtualClock`.
