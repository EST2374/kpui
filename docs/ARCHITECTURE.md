# Architecture

kpui follows GPUI's design: application state lives in long-lived entities, the UI is a tree of
throwaway elements that a view rebuilds whenever it changes, and drawing goes through a display
list that a platform backend replays. This document explains how the pieces fit, in the order a
frame uses them.

## The three layers

```
 Entity / View          long-lived: your state, observers, coroutines          Entity.kt
        │ render()
 Element tree           per render: Div, Text, Img, Icon, Canvas, ...           Element.kt, Elements.kt
        │ layout() + paint()
 Scene                  per frame: flat list of DrawOps                         Scene.kt
        │ SceneRenderer
 Platform               Skia (desktop), android.graphics (Android)              desktopMain, androidMain
```

`Window` (Window.kt) drives all of it and is platform-independent. A `WindowHost` connects it to
a platform: it supplies the `TextSystem`, schedules frames, and exposes cursor, clipboard and
soft-keyboard control. The hosts are `DesktopWindow` (AWT frame + Skiko `SkiaLayer`),
`KpuiView` (an Android `View`) and `HeadlessWindow` (in-memory rendering for tests and CI).

## State

`Entity` is the base for anything stateful. `state(initial)` returns a property delegate whose
setter calls `notify()`. That runs the entity's observers, gives the entity a new `version` and
asks the windows that show it for a frame. Frames are only produced when something asked for
one, so an idle UI costs nothing.

`View` adds `render(): Element`. Views embed other views with `child(view)`, which keeps the
child's state alive for as long as the parent holds the instance.

A window renders a view again when one of these changed since it last did:

- the view itself (`notify()`, so any assignment to one of its `state` properties);
- another entity whose `state` the view read while it rendered or painted. The delegate's
  getter records such reads, so a view that shows a model follows it without subscribing;
- a view embedded in it, however deep. A change therefore renders the view and its ancestors,
  and none of their other descendants.

`render` is thus expected to be a function of `state` properties. Data it reads that is not one
(a field a parent assigns, a list changed in place) needs a `notify()` on the view that draws
it. A view that draws things nobody can watch sets `cacheable = false`: it renders in every
frame, and every `notify()` anywhere asks its window for one.

`globalState` is the same delegate without an owner; `SystemAppearance` and `ThemeManager` use
it. Assigning it calls `Kpui.invalidate()`, which renders every view of every window again.
`Window.refresh()` does the same for one window.

## A frame, step by step

`Window.draw(width, height, scale)`:

1. **Render.** The root view's `render()` runs and returns a new element tree. Builder functions
   such as `div { }` create the element, run the block (which writes into its `Style` and adds
   children) and append it to the parent. A view that did not change does not render; see
   [View caching](#view-caching).
2. **Layout request.** `element.layout(cx)` walks the tree. Each `Div` pushes its `ElementId`,
   resolves its effective style (base style plus `hover`/`focus`/`active`/disabled refinements
   and `animate` blocks, using interaction state from the previous frame), pushes inherited text
   attributes, and returns a `LayoutNode` holding that style and its children's nodes. Leaves
   such as `Text` return a node with a `MeasureFunction`.
3. **Layout.** `Layout.compute` sizes and positions the node tree (see below).
4. **Paint.** `element.paint(origin, cx)` walks the tree again. A `Div` appends its shadows and
   box to the `Scene`, registers a hitbox if it is interactive, pushes a clip and applies its
   scroll offset if it clips or scrolls, paints its children, then draws scrollbars.
5. **Bookkeeping.** Caches of views that are no longer shown are dropped, hover state is
   recomputed against the new hitboxes, state of elements that were not rendered for two frames
   is dropped, the text cache rotates, and another frame is requested if an animation is still
   running.

The host then hands the `Scene` to its `SceneRenderer`.

`Window.onFrameStats` reports how long steps 1, 2–3 and 4 took, how many views rendered and how
many draw operations the scene has. It is opt-in (`@InternalKpuiApi`) and exists for the
harness in `benchmarks/`; while it is unset the window reads no clocks. `HeadlessWindow`
offers `frameRequested` and `renderFrame()` to run such a frame loop by hand.

## View caching

Rendering everything in every frame is simple but makes each change cost as much as the whole
window. So the window keeps, per view, what the three steps produced (`ViewCache`): the element
tree, its layout nodes, the draw operations and the hitboxes. `ViewElement` uses it like this:

- **Layout request.** If the view is clean (see [State](#state)) and inherits the same text
  style as before, the kept layout nodes are returned and `render` does not run. Otherwise the
  view renders and gets a new cache.
- **Layout.** `Layout` remembers on each node the question and the answer of its last final
  pass. A kept node that is asked the same again keeps its whole subtree as it is. The
  measurements a node collects are never dropped during a pass (a container asks the same
  questions several times, and a lost answer is computed again at every level of nesting);
  when a later pass first looks at a node, it drops what the pass before did not use.
- **Paint.** If the kept nodes were not laid out again, the kept draw operations go into the
  scene and the kept hitboxes are registered, moved to where the view is now. Operations of a
  view that lies completely outside the current clip are left out; they would draw nothing.
  If the view got a different size, the kept elements paint again, still without rendering.

A view that is painted while views inside it are left out keeps a picture with holes. That
picture is only right where it was taken: once the view moves or the clip changes, other parts
may be the visible ones. Such a cache is marked partial and remembers the extent of what it
lacks. It is reused in place, and left out as a whole when even that extent is outside the
clip; anywhere else its elements paint again, and each view inside is looked at on its own.

What a clean view shows must not depend on anything but what was checked, so everything else
that elements look at marks the view stale when it changes: hover, pressed and focus state of
its elements, their scroll offsets, running animations, and timers such as the caret's blink
(`requestAnimationFrame` and `requestFrameAfter` do it for the view that calls them). Elements
that keep data of their own in `ElementState` call `Window.invalidate(id)` after changing it.
A new window size or scale renders everything again, since elements may use either.

Two details keep a moved view identical to a painted one. Elements snap their edges to device
pixels one by one, so kept operations are only moved by whole device pixels; a view that moved
by a fraction is painted again. And `Window.snap` rounds an edge that lies exactly between two
pixels up, with a small bias, so that the rounding error of a coordinate does not decide which
way it goes: without it the same box could be a pixel taller at one scroll position than at
another.

Handlers of a kept view run against elements of an earlier frame. They get the element's
current position from the event (`event.bounds`), not from what the element saw when it
painted.

Culling knows the extent of text only vertically (a layout does not say how wide the box is
that its lines are aligned in), so cached views in a horizontal scroller are all kept in the
scene. The text cache keeps layouts for two frames only; a view that renders after a long time
shapes its text again.

## Identity and element state

Elements do not survive a frame, so anything that must (scroll offsets, animation progress, the
caret of a text input) is stored in `ElementState`, looked up by `ElementId`. An id is the chain
of keys from the root: the value given to `id(...)`, or the element's index among its siblings,
with every `View` contributing itself as a key. Positional ids are enough for static layouts;
items of a list that can reorder should get an explicit `id`.

## Layout

`Layout.kt` is a flexbox engine written for kpui (GPUI uses Taffy). `Display.Block` stacks
children vertically at full width; `Display.Flex` implements rows, columns, wrapping, `grow`,
`shrink`, `basis`, gaps, `justify`, `alignItems`/`alignSelf`, min/max sizes, percentages and
absolute positioning against the padding box. Sizes are border-box.

`layoutNode` either measures a node (results are cached per node and constraint set) or performs
the final layout and writes `x`, `y`, `width`, `height`. Available space is a float: finite to
wrap at, `0` for min-content, infinity for max-content.

Two deliberate simplifications of the CSS rules: a flex item with an explicit size can shrink
to zero (CSS stops at its content size), and containers that scroll along their main axis never
shrink their children.

## Text

`TextSystem.layout(text, style, maxWidth, ...)` returns an immutable `TextLayout`; the scene
stores it and the renderer draws it. Desktop uses Skia's paragraph API, Android `StaticLayout`.
`TextLayoutCache` keeps layouts that were used in the current or previous frame, which makes
rebuilding the tree every frame affordable.

`Text` measures at the width layout offers and paints with a layout of exactly the width layout
decided on. Pixel snapping must not feed back into that width: losing a fraction of a pixel
there wraps the last character.

## Input

Hitboxes are registered in paint order with a link to their enclosing hitbox. For pointer input
the window finds the topmost hitbox under the pointer and walks up that chain; for keys and text
it starts at the focused element. A handler consumes the event unless it calls `propagate()`.
Clicks need press and release on the same element. While a button is held, move and release
events go to the pressed chain, which is what makes dragging a slider outside its bounds work.

On Android, `KpuiView` turns touches into the same calls: a drag past the touch slop becomes
scrolling if `Window.canScroll` says something under the finger can move in the dominant
direction, otherwise it stays a drag. Text entry goes through a `BaseInputConnection` that
forwards committed text and emulates composing text with backspaces.

## Scene and renderers

`DrawOp` is a small sealed set: `Quad`, `Shadow`, `Text`, `Picture`, `Vector`, clip push/pop and
opacity-layer push/pop. A renderer is one function over that list. Adding a primitive means
adding it to `DrawOp` and to both renderers; replacing Skia with a custom GPU renderer means
writing a third `SceneRenderer` and a `TextSystem`, without touching elements or layout.

## Components and theming

`kpui-components` contains no special machinery: components are functions that assemble `Div`s.
The Qt-like theming is an ordering convention inside each component:

1. base look from `theme.palette` and `theme.metrics`
2. `theme.styles.apply(this, "selector")`, the style-sheet rules
3. the caller's block

Because later style calls overwrite earlier ones and `hover`/`focus` blocks accumulate, each
layer overrides the previous one.

## Threading

Everything runs on the platform's UI thread (the AWT event thread, Android's main thread).
`notify()`, `Kpui.invalidate()` and `Window.refresh()`, and therefore `state` assignments, are
safe from other threads: they only replace a version or set a flag, and hosts marshal the frame
request. Reading and building UI is single-threaded by design; `Window.invalidate(id)` belongs
to it. State read on another thread while a view renders is not counted as read by that view.

A window and its views belong to the thread that draws it, but different windows may be drawn
on different threads, as headless windows in tests or on a server are. Each window records the
reads of its own thread, and the lists that several windows change (the open windows, the
windows an entity is shown in) are replaced under a lock. Models may be shared between such
windows; views may not.
