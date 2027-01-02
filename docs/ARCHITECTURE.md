# Architecture

kpui follows GPUI's design: application state lives in long-lived entities, the UI is a tree of
cheap elements that a view rebuilds whenever its state changes, and drawing goes through a
display list that a platform backend replays. This document explains how the pieces fit, in the order a
frame uses them.

## The three layers

![Entity or View, render() into an element tree, layout() and paint() into a Scene, a SceneRenderer onto the platform](images/diagrams/frame-layers.svg)

<details>
<summary>The same as text</summary>

```
 Entity / View          long-lived: your state, observers, coroutines          Entity.kt
        │ render()
 Element tree           per render: Div, Text, Img, Icon, Canvas, ...           Element.kt, Elements.kt
        │ layout() + paint()
 Scene                  per frame: draw operations in flat arrays               Scene.kt
        │ SceneRenderer
 Platform               Skia (desktop), android.graphics (Android), WebGPU      desktopMain, androidMain, kpui-gpu
```

</details>

The picture is drawn by `docs/diagrams/diagrams.py` (`python3 docs/diagrams/diagrams.py`);
change it there and in the text above together.

`Window` (Window.kt) drives all of it and is platform-independent. A `WindowHost` connects it to
a platform: it supplies the `TextSystem`, schedules frames, and exposes cursor, clipboard and
soft-keyboard control. The hosts are `DesktopWindow` (AWT frame + Skiko `SkiaLayer`),
`KpuiView` (an Android `View`), `SdlWindow` (an SDL3 window on the Kotlin/Native desktop, in
`kpui-native`) and `HeadlessWindow` (in-memory rendering for tests and CI, on the JVM and
natively). A host also provides `Kpui.uiDispatcher`, the thread `Entity.launch` runs on:
`Dispatchers.Main` on the JVM and Android, the SDL event loop natively.

## State

`Entity` is the base for anything stateful. `state(initial)` returns a property delegate whose
setter calls `notify()`. That runs the entity's observers, gives the entity a new `version` and
asks the windows that show it for a frame. Frames are only produced when something asked for
one, so an idle UI costs nothing.

`saved(key, initial)` is the same property kept in the app's settings, so it survives the app's
end ([Settings and secrets](#settings-and-secrets-roadmap-k7)).

`View` adds `render(): Element`. Views embed other views with `child(view)`, which keeps the
child's state alive for as long as the parent holds the instance.

A window renders a view again when one of these changed since it last did:

- the view itself (`notify()`, so any assignment to one of its `state` properties);
- another entity whose `state` the view read while it rendered or painted. The delegate's
  getter records such reads, so a view that shows a model follows it without subscribing;

Nothing else does. A view embedded in it that changes renders on its own: the elements around
it only say "this view goes here", and that is still true. And what only the window knows about
(the pointer hovering, a list scrolling, focus, a running animation) is not visible to `render`
at all; the elements it returned are laid out and painted again as they are, see
[View caching](#view-caching).

`render` is thus expected to be a function of `state` properties. Data it reads that is not one
(a field a parent assigns, a list changed in place, a plain field of a view it embeds) needs a
`notify()` on the view that draws it. A view that draws things nobody can watch sets `cacheable = false`: it renders in every
frame, and every `notify()` anywhere asks its window for one.

### The window's size

`render` may ask how large its window is: `windowSize()` (logical pixels) or
`windowSizeClass()` (`Compact`, `Medium`, `Expanded`, from `Kpui.breakpoints`, Material's 600
and 840 by default). Both read `state` of the window's `WindowInfo`, which the window updates at
the start of every frame, so a view that asks depends on it like on any entity and renders
again when it changes; views that do not ask are reused through a resize. Size and size class
are two entities, because a view depends on whole entities: one that only asks for the class
then renders when a resize crosses a breakpoint, not on every pixel. The update does not ask
for a frame of its own, as the frame it happens in renders those views already. Outside a
frame (a test calling `render()`) the answers are those of a window of no size.

### An element's size

The room one element has is not the window's: the system's bars, a bar of the app and a panel
take from it. `Div.onSizeChange { size -> }` tells it, and code that needs it in `render` keeps
it in a `state`. Compose hands the room to a block that builds the content while it is laid out
(`BoxWithConstraints`); a kpui view renders before layout, so the size comes afterwards and the
frame is drawn again with it, before anybody sees the first attempt, as it is for scrolling
something into view.

While an element with a handler is painted, its size is compared with the one its
`ElementState` says was told last, so that an unchanged frame and one that only moves the
element say nothing and a kept view, which is not painted, costs nothing. The handlers run after
the pass, in the order of painting. If one of them changed something the window shows,
`Window.draw` draws again, at most three times (`MAX_SIZE_REDRAWS`): a size may depend on a size
that depends on a size. What has not come to rest by then goes on in the next frame instead of
hanging this one. The requests for a frame that the handlers' changes make are kept from the
host meanwhile, so a size that came to rest leaves no frame behind (`SizeChangeTest`).

### The room for floating things

What floats over a screen (a snackbar, a floating button, the bar of actions for a selection)
must stay clear of what lies along the window's edges: the system's bars, the on-screen keyboard,
and the app's own bars, a screen's tabs at the foot or a composer above the keyboard. The apps
worked that out with numbers (`bottom(BAR + safeArea.bottom + 16)`), wrong as soon as a bar
changed or the keyboard came. `floating { }` puts a box into the window's room for it instead,
and a bar says `keepClear()`, as Android's `View.setPreferKeepClear` keeps its own floating
windows off part of the screen; `navigationBar`, `navigationRail` and `topBar` say it
themselves.

A floating box is a [popover](#popovers-roadmap-i3) that is always open, with
`Placement.Floating`: deferred while its anchor paints, kept and replayed with its view's cache,
laid out and painted after the tree, with the hitboxes, motion and focus chain popovers have.
Before the overlay pass the floating ones are moved in front of the other popovers, so a dialog
and its scrim lie over a snackbar; they do not count for `hasOpenPopover`, take no focus, and
do not hold Tab. The room is worked out once a frame, and only when something floats, from the
frame's hitbox list: an element that keeps clear registers a hitbox, and that list is right for
views kept from the last frame too, which paint nothing, so a bar in a kept view still counts
without anything kept for it. It is the window less the safe area (which holds the keyboard),
less every visible box that keeps clear and reaches an edge of what is left: wider than tall for
the top and the foot, taller than wide for the sides, gone through again until nothing moves,
so that tabs under a top bar count with it. A bar in the middle of a screen, a hidden one and
one on a screen below the top of a `navHost` change nothing. In that room the box is laid out as
an `absolute()` box in a container of the room's size, so its own insets place it.

Laying the floating boxes out after the tree is what makes it one frame: the bars are where this
frame put them, so the box follows a bar that comes, goes or rides on the keyboard without a
frame in between, and nothing renders again for it (`FloatingTest`, `SnackbarTest`).

### Whether the window is in front

A host tells its window when it gets or loses the system's keyboard focus
(`Window.setWindowActive`: AWT's window focus, SDL's focus events, Android's
`onWindowFocusChanged`, the page's `focus` and `blur`). `Window.isWindowActive` is `true` until
a host says otherwise, so a host that cannot tell, a test's and a window that never has the
focus (an input method's) behave as before. In a window that is not active, a text field with
the focus paints no caret and a terminal the hollow cursor, and neither asks for the frames a
blink needs: a field left focused in a window behind another one cost two frames a second for
as long as its program ran. The change paints the view of the focused element again and nothing
else. A view that looks different behind another window reads `windowActive()` in `render`;
that is a third entity of `WindowInfo`, so only such views render when it changes.

### Passing data to a child view

A constructor argument or a plain field of a child view is read once: when the parent renders
again with other data, the child is reused as it was. The supported way is a keyed child:

```kotlin
override fun render() = div {
    for (message in model.messages) child(message.id, ::MessageRow) { it.message = message }
}
```

`child(key, create, update)` asks the view that is being rendered (or laid out, for the rows of
a `uniformList`) for the view it keeps under `key`, and calls `create` only when there is none
of that type yet. The view keeps it in a map, so the same instance comes back in every render,
with its own state (a row that is expanded stays expanded). `update` runs in every render and
assigns the child's `state` properties; the delegate ignores a value equal to the one it has,
so the child renders again when, and only when, its data differs. That assignment happens in
the middle of the parent's frame, before the child is laid out, so the child renders in that
same frame. The window knows that the child it is updating needs no further frame and does not
ask for one (`Window.notified`), and what the update block reads of the child is not recorded
as an input of the parent.

A keyed view belongs to the view that made it and lives while a window shows it. When the
window drops its cache because a render left the key out (or its `uniformList` row scrolled
away), and no other window shows it, the owner forgets it and calls `release()` on it, which
ends its coroutines; the key makes a new one when it comes back. Releasing the owner releases
the views it made. A child whose state has to outlast being hidden is kept in a field of the
parent and embedded with `child(view)`, as before.

A window is known to every entity it shows and to `Kpui`'s list of windows, both of which
outlive it, so an open window is never collected. Hosts close theirs with `Window.dispose()`.
Android closes none: it takes a `View` out of its window and may put it back later. So
`KpuiView` calls `Window.detach()` there, which gives up those claims but keeps the views, their
state and element state, and `attach()` when it comes back, after which everything renders
again, since nobody told the window what changed. When its activity is destroyed the window is
disposed, and `setKpuiContent` releases the view it had made for the activity.

### The stale-read check

A view that reads something other than `state` in `render` shows out-of-date elements without
an error, as soon as it is reused while that data changes. `Kpui.staleReadCheck` turns that
into a message. While it is set, every window takes, at the end of each frame, the views it
reused in it (neither rendered nor dropped), renders each a second time and compares the new
elements with the kept ones: per element, its kind, what it was built with
(`Element.describe`: text, style, id, refinements such as `hover { }` applied to an empty
style, whether a handler is set) and, for a `Div`, the children `render` gave it. A keyed child
must be the same instance under the same key; a view made in `render` itself (`child(Row())`)
is new every time and only has to be of the same type. An update block that would change a
keyed child's state is a difference too. The first difference is reported once per view, as a
`StaleRead` that names the view, the path to the element (`div > div[1] > text[0]`) and what
changed (`content="3 items" became content="4 items"`).

The second render reads state like the first, takes no new keyed children into the owner and
releases those it had to make. Lambdas cannot be compared, so what a handler or a `Canvas`
does is not checked, only whether there is one. It costs a render of every reused view in every
frame, which is why it is off unless a debug build or a test sets it; the example apps' tests
and `ComponentsTest` run with it.

`globalState` is the same delegate without an owner; `SystemAppearance` and `Kpui.breakpoints`
use it. Assigning it calls `Kpui.invalidate()`, which renders every view of every window again.
`Window.refresh()` does the same for one window.

### Inherited values

Some inputs of `render` belong to a place in the tree rather than to a view: the theme, and in
time a locale or a density. An `Inherited<T>` is such a value, with a default. `render` reads
`key.current`; `provide(key, value) { }` adds a `Div` under which the value is in effect, and
`window[key] = value` gives a window its own. The nearest wins.

The window keeps the values in effect as a chain (`InheritedValues`: one link per `provide`,
pointing to the links further out), in `Window.inherited`. It starts each frame as the window's
own; `provide` extends it while its block runs, so the elements built there read the new value,
and the `Div` it made keeps its link and sets it again whenever it is laid out or painted, so a
`uniformList` building rows, a `Canvas` painting and the views inside see the same. A popover
records the chain where it was added and restores it in the overlay pass, as it does the text
style. Outside a frame `provide` uses a chain of its own, so a test calling `render()` by hand
sees its block's values too.

A view's cache records the chain it rendered under. `keptView` compares it with the chain at
the place the view is shown now, by the values in effect (an outer value hidden by a nearer one
does not count); if one differs, the view renders. That is coarser than tracking which values a
`render` read, and it is enough for what changes as rarely as a theme. A parent that renders
again provides new links with equal values, and the views below it are reused. Windows without
any inherited value compare `null` with `null`.

## A frame, step by step

`Window.draw(width, height, scale)`:

1. **Render.** The root view's `render()` runs and returns a new element tree. Builder functions
   such as `div { }` create the element, run the block (which writes into its `Style` and adds
   children) and append it to the parent. A view whose state did not change does not render:
   the window kept its elements; see [View caching](#view-caching).
2. **Layout request.** `element.layout(cx)` walks the tree. Each `Div` pushes its `ElementId`,
   resolves its effective style (base style plus `hover`/`focus`/`focusVisible`/`active`/disabled refinements
   and `animate` blocks, using interaction state from the previous frame), pushes inherited text
   attributes, and returns a `LayoutNode` holding that style and its children's nodes. Leaves
   such as `Text` return a node with a `MeasureFunction`. An element that is asked again in a
   later frame returns the node it has if that still fits.
3. **Layout.** `Layout.compute` sizes and positions the node tree (see below).
4. **Paint.** `element.paint(origin, cx)` walks the tree again. A `Div` appends its shadows and
   box to the `Scene`, registers a hitbox if it is interactive, pushes a clip and applies its
   scroll offset if it clips or scrolls, paints its children, then draws scrollbars. A
   container that moves or scales what its children paint (a pager's row of pages, a zoom, a
   `translate`) says so through `Div.pushChildTransform` and `Window.pushPaintTransform`, the
   inner transform applied first: paint runs in layout coordinates, and every
   element makes its own box and text painted with the transforms of the containers around it
   (`Window.transformedBounds`, `transformedPointX`), hitboxes included, so what a press grabs
   is what is seen. A view kept in its cache is placed where it paints, so it moves with a
   pager's row; under a scale it paints its elements instead of its kept picture. Open
   popovers are only noted on the way; after the tree the window lays them out and paints them
   on top (see [Popovers](#popovers-roadmap-i3)).
5. **Bookkeeping.** Caches of views that are no longer shown are dropped, hover state is
   recomputed against the new hitboxes, state of elements that were not used for two frames is
   dropped (unless their view was not visited, see [View caching](#view-caching)), the text cache rotates, and another frame is requested if an animation is still
   running.
6. **Scrolling into view.** If something asked to be scrolled into view (see [Input](#input)),
   the scroll containers around it move now that the frame says where everything is, and the
   frame is drawn again from step 1. Only the views of the containers that scrolled do any work
   in that second pass, and the host gets the second scene, so the old position never shows.

The host then hands the `Scene` to its `SceneRenderer`.

`Window.onFrameStats` reports how long steps 1, 2–3 and 4 took, how many views rendered and how
many draw operations the scene has, and of the 3D scenes drawn how long they took and how many
triangles were copied, worked out and sorted. It is opt-in (`@InternalKpuiApi`) and exists for the
harness in `benchmarks/`; while it is unset the window reads no clocks. `HeadlessWindow`
offers `frameRequested` and `renderFrame()` to run such a frame loop by hand.

## View caching

Rendering everything in every frame is simple but makes each change cost as much as the whole
window. So the window keeps, per view, what the three steps produced (`ViewCache`): the element
tree, its layout nodes, the draw operations and the hitboxes. `ViewElement` uses it like this:

- **Layout request.** One of three things happens.
  If the view or state it read changed (see [State](#state)), it renders and gets a new cache.
  If not, but the view is stale (see below), inherits another text style, or has a view inside
  it for which one of these holds, its kept elements are laid out again: `render` does not run.
  Each element returns the node it already has unless something it depends on changed: a `Div`
  whose hover style came or went makes a new node, a `Div` that got another node from a child
  puts it into its own and marks that for layout, a `Text` only looks at the text style it
  inherits. So the work follows the path from the root to what changed.
  Otherwise the kept layout nodes are returned as they are.
- **Layout.** `Layout` remembers on each node the question and the answer of its last final
  pass. A kept node that is asked the same again keeps its whole subtree as it is. The
  measurements a node collects are never dropped during a pass (a container asks the same
  questions several times, and a lost answer is computed again at every level of nesting);
  when a later pass first looks at a node, it drops what the pass before did not use.
- **Paint.** If the kept nodes were not laid out again, the kept draw operations go into the
  scene and the kept hitboxes are registered, moved to where the view is now. Operations of a
  view that lies completely outside the current clip are left out; they would draw nothing.
  If the view got a different size or its elements were laid out again, they paint again.

### Visiting only what changed (roadmap V1)

Without more, a view laid out again because one view inside it changed would still visit every
element and every embedded view, if only to find them unchanged: one changed row of a list of
10 000 cost the whole list. So a change marks the way to it, and a frame visits only what is
marked:

- **Marking.** `Entity.notify` records the entity with each window that shows it, from any
  thread. At the start of a frame (`markChanges`) the window finds the caches affected: the
  view's own, and those that read its `state` (a map from entity to readers, kept with the
  dependencies). `markPath` then marks the way to the root: the elements from the view's
  `ViewElement` up through its parents get `dirtyBelow`, each `Div` notes which child led
  there, and each cache on the way gets `pathDirty`. Stale views (hover, focus, scrolling,
  `invalidate`, `requestAnimationFrame`) mark their way the same way. A mark that meets an
  earlier one stops there. Views that are not cacheable are marked in every frame.
- **Layout.** A cache that is current, not stale and not on a marked way returns its node
  without anything inside it being looked at; it only takes its place in the view around it.
  One on a marked way is laid out *partially* (`Window.partialWalk`): its `Div`s visit only the
  children their marks name, and keep the nodes of the others. A child that got another node is
  not handed to layout as a change of its container: `LayoutEngine.compute` first asks the new
  node every question its container asked the old one (`answersAsBefore`), and only if an
  answer differs are the container and those around it laid out again. A row that changed its
  text but not its size so leaves the list's layout as it was. A cache that is stale or whose
  inherited text style changed is laid out in full, as is one whose elements show a view twice
  (a mark can find only one of the two places).
- **Paint.** Each cache records, per embedded view, where that view's part of its picture lies
  (`PictureMap`: ranges of operations, floats, ints, objects and hitboxes, with the clip and
  origin it was painted with). A cache that was laid out partially, did not move, kept its
  geometry and its clip, paints with `repaintAround`: the marked views paint again where they
  were, and the parts of the old picture between them are copied as they are, hitboxes with
  their parents renumbered. Shifts in the ranges after a view whose part got longer or shorter
  are kept as a short list and worked in once there are many. Views left out as lying outside
  the clip are not recorded: a list scrolled through would otherwise write where each of its
  thousands of rows lies in every frame. Whatever does not fit (a moved view, new geometry, a
  changed view that was out of sight, open popovers in the picture, the inspector) paints as
  before.
- **Bookkeeping.** Caches are dropped when they are replaced or when a full layout of the view
  around them leaves them out, together with what was inside them, instead of by looking at
  every cache in every frame. Element state goes after two frames without use only if its
  view was laid out in full since: the elements of views that were not visited still use it.

What it costs and saves is in [PERFORMANCE.md](PERFORMANCE.md) ("Skipping unchanged views").
The picture of a view that is repainted around a change is still copied, operations and
hitboxes, which is what one changed row of 10 000 costs now; keeping a kept subtree's hitboxes
as one block instead of copying them is the follow-up.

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
None of this is something `render` could have read, which is why a stale view keeps its
elements. A new scale renders everything again, since pixel snapping depends on it. A new
window size does not: layout asks the kept nodes again with the new room, and views whose
`render` looks at the size read it as state (see "The window's size" under [State](#state)).

Elements therefore live from one `render` of their view to the next, and are laid out and
painted any number of times in between. `Element.buildLayout` and `Div.prepare` have to give
the same result when they run again with nothing changed, and should return what they have
(`keptNode`, the same children) so that the layout below is kept too. `uniformList` does this
with its rows: scrolling builds the rows that come into view and keeps the others.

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
scene.

## Identity and element state

Elements do not survive a render, so anything that must (scroll offsets, animation progress,
the caret of a text input) is stored in `ElementState`, looked up by `ElementId`. An id is the chain
of keys from the root: the value given to `id(...)`, or the element's index among its siblings,
with every `View` contributing itself as a key. Positional ids are enough for static layouts;
items of a list that can reorder should get an explicit `id`.

`movableId(...)` is for an element that changes its container, as the parts of a screen do when
another arrangement of it is chosen: its id counts from the view around it and leaves out the
containers between, so its state, the focus and the state of everything in it go along. Such an
`ElementId` still knows its `parent`, which keys and focus go outwards by; two equal ones can
therefore have different elements around them (`ElementId.isPlacedAs`). A cached view inside a
moved element renders again, since its elements hold the old way outwards, and a state holds the
id it was asked for with last, not the one it was made with.

## Virtualised lists

Two elements build only the rows in view. `uniformList` takes one row height, so the rows in
view follow from the scroll offset by division; it is the cheaper one for code lines and
tables. `list` (roadmap V2, `VirtualList.kt`, GPUI's `list`) lets every row have its own
height, for chats, feeds and wrapped text. Its rows are `Div`s keyed with the item's key, so
the element state and keyed child views inside a row follow the item.

`list` keeps its position as an anchor, an item and how far it is scrolled out above the top
edge, not as pixels, in a `ListMemory` in its `ElementState` together with the heights of the
items it has seen, by key. A layout of the list (`prepare`) then:

1. finds the anchor's item again by its key, if the items changed (a feed that got new posts
   above);
2. takes a request of its `ListHandle` (`scrollToItem`, `revealItem`, `scrollToEnd`), or a
   scroll offset that differs from the one the last paint ended with: the wheel, a dragged
   scrollbar or a `ScrollHandle` moved it, and the geometry of that paint says which item and
   offset the new pixels point at;
3. walks down from the anchor until the viewport is full, measuring each row it passes whose
   height is not known for this width: the row is built and asked for its height with
   `Window.measureHeight`, a layout pass of its own that writes no geometry. To be at the end,
   with `stickToBottom()`, `startAtEnd()` or `scrollToEnd()`, it walks up from the last item;
4. builds those rows and two fillers, for the items above and below, that count every item
   outside with the mean height of those measured.

At paint, before the scroll container uses its offset, the list sets the offset from the
anchor's row as it was laid out. What is shown therefore depends only on rows that were laid
out in this frame: rows above that change height, or estimates that turn out wrong, do not move
it. Only the scrollbar is drawn from the estimates, so its thumb can shift while new rows are
measured. After painting, the list records the rows' heights as laid out, the geometry and
where the offset ended up (kept within the range, maybe moved by a `ScrollHandle`), and asks
for another frame if rows are missing at an edge: on the first frame, which guesses the size
from the window's, after a jump into rows never seen, or when the list got a new size.

Both lists lay the rows in view out near the top, wherever they are scrolled to: a million rows
down a `Float`, which layout and painting count in, has no room for parts of a pixel (2^24
pixels are 700,000 rows of 24), so small steps would be lost and the rows would stand unevenly. The
filler above therefore leaves out what is far above, in steps of 65,536 pixels
(`Div.leftOutAbove`), and the one below is taller by as much, so that the content keeps its
height. The scroll offset and its range are kept as `Double`s in the `ElementState`
(`offsetY`, `rangeY`), and `scrollY` is the offset rounded to the `Float` its API has.

`Div.prepare` runs after the element's own text style and inherited values are in place, so a
row measured there sees what it sees when it is laid out with the others. Heights are kept per
width: a new width makes them estimates, and the rows in view are measured again.

## Layout

`Layout.kt` is a flexbox engine written for kpui (GPUI uses Taffy). `Display.Block` stacks
children vertically at full width, or as `alignItems`/`alignSelf` and `justify` place them, so
that `center()` works on a plain box; it has no gaps and neither grows nor shrinks its children.
`Display.Flex` implements rows, columns, wrapping, `grow`,
`shrink`, `basis`, gaps, `justify`, `alignItems`/`alignSelf`, min/max sizes, percentages and
absolute positioning against the padding box. Sizes are border-box.

`layoutNode` either measures a node (results are cached per node and constraint set) or performs
the final layout and writes `x`, `y`, `width`, `height`. Available space is a float: finite to
wrap at, `0` for min-content, infinity for max-content.

A column or a block that takes its width from its content (a dialog, a popover, a box that its
parent does not stretch) knows that width only once every child was asked for its own, and
`minW` may widen it further. The children it then stretches are asked a second time, at the
width they get, and the column's height is made of those answers: a row whose text is `flex1()`
beside a button has no room for the text when asked alone, and would otherwise stay as high as
the text with a letter on each line. Only children whose width changes are asked again, so a
column whose children are all as wide as it costs nothing more. What is still not as in CSS: a
row asked for its content's width gives a `flex1()` child none (CSS counts the child's own
content), so a box that holds nothing wider than such a row needs a width or a `minW`.

A box that runs from the right (`LayoutNode.rtl`, which a `Div` sets when its text direction
is `Rtl`) is laid out from the left and its children are then mirrored inside it,
`x = width - x - childWidth`: in-flow children, a grid's cells and absolute children alike.
Since every position flips, so do the paddings and margins that led to it, and the result is the
mirror image of the box from the left, as Compose's layout direction and Android's start/end
give it. The box's own sides are the mirror image too: `Div` paints borders and corners swapped
(a copy of the style it keeps while the style stays the same), and `Text` takes its right padding
as the one its paragraph starts after. Nothing else in the engine knows about the direction, and
a box from the left costs nothing more. A box that scrolls sideways mirrors within its content,
so it starts scrolled to the left, which is the end of its content there.

Two deliberate simplifications of the CSS rules: a flex item with an explicit size can shrink
to zero (CSS stops at its content size), and containers that scroll along their main axis never
shrink their children.

Margins can be `auto` (roadmap L3), stored as NaN in `Style.margin`. Collecting an item
(`setMargins`) turns them into 0 and a flag per side, so that nothing downstream adds a NaN; the
flags then give the free space of a flex line to the `auto` margins before `justify`, place an
item across its line in place of its alignment (in a flex line it no longer stretches; in a
block it does, up to its maximum, as CSS's `mx-auto` needs), centre a child in its grid cell,
and centre an absolute box of a fixed size between its insets.

`Display.Grid` (roadmap L1) is CSS grid's track sizing and its sparse, row-by-row placement,
written into the same engine rather than taken from Taffy: a binding would need a native
library on every target (the JVM, Android, Kotlin/Native and the browser), and a port would
replace the flexbox code that the caches and the replaced-node check are built around. A grid
places its children first (`placeGridItems`, with a kept array of taken cells), then sizes its
columns from the children's smallest and largest widths (`sizeTracks`: fixed tracks, content
minimums and limits, spans shared equally, `fr` from what is left or, without a width, from
what the content needs), then its rows from the children's heights at those widths, and
positions everything. Columns and rows live on a stack of float arrays like the flex items, so
a grid inside a grid takes its tracks above its parent's and a frame allocates nothing.
Deviations from CSS: an item spanning several tracks shares what it needs equally instead of
first filling the tracks up to their limits; `auto` rows keep their content's height in a
grid taller than its rows (CSS stretches them), since a grid stacks at the top as a block does
and `fr` rows fill; `justify` places the columns where CSS has `justify-content`, and there is
no `align-content`; baseline alignment acts as start; placement is always sparse, never
`dense`, and lines are not named.

`Align.Baseline` (roadmap L2) lines up first baselines in a row. A leaf says where its content
has one through `LayoutNode.baseline` (a `BaselineFunction` of its content size; `text` asks its
`TextLayout.firstBaseline` at that width, which the cache has from measuring); a container has
the baseline of its first in-flow child, which `baselineOf` finds by laying the container out at
the item's size, the same question the final pass asks it again. Unlike CSS, a row takes the
baseline of its first child that has one rather than synthesising one from a first child
without text, so a text input with an icon in front stands on its text. Baselines are rounded to
device pixels (`LayoutEngine.pixel`, which the window sets from its scale), because painting puts
every box on one: text centred half a pixel into a box would otherwise be rounded to a different
pixel row than its neighbours. A replaced child of a kept container is checked by its sizes
(`answersAsBefore`), which say nothing about its baseline, so wherever baselines align it the
container is laid out again (`alignsByBaseline`).

## Text

`TextSystem.layout(text, style, maxWidth, ...)` returns an immutable `TextLayout`. There are two
kinds of text system.

`ShapedTextSystem` (commonMain) is the one kpui is moving to. The desktop uses it, and Android
from version 12 on. It stands on two small platform layers and does the rest itself:

```
FontSystem   font(family, weight, italic) -> FontId, metrics, covers(font, codePoint), fallback,
             emoji
TextShaper   shape(text, range, fonts, size) -> GlyphRuns; lineBreaks(text, range) -> offsets
---------------------------------------------------------------------------------------------
ShapedTextSystem   which font each character comes from, lines, order of right-to-left runs,
                   alignment, maxLines, ellipsis, line heights  -> ShapedTextLayout
ShapedTextLayout   lines of GlyphRuns; carets, hit-testing, caret movement and selections
                   in common code
```

A `GlyphRun` is glyph ids of one font with a position each, plus the offset in the text every
glyph stands for. That is all a renderer needs, and all a caret needs. A text is shaped once
per font and size and kept (`ShapedText`); laying it out at another width, in another colour or
with another alignment only makes lines of the same runs again. On the desktop `SkiaFonts` asks
Skia's font manager and `SkiaTextShaper` is HarfBuzz with ICU, both through Skiko. A platform
that brings these two gets everything else, which is the point for Kotlin/Native (roadmap M6):
there `kpui-native` brings `FreeTypeFonts` (fontconfig and FreeType) and `HarfBuzzShaper`
(HarfBuzz with ICU) through cinterop, the same libraries Skia uses on Linux.

A text can have stretches that look their own way (`Text.span`, to the text system a list of
`StyleRun`s beside the text's `TextStyle`): its own colour, weight, slant, family, underline,
strikethrough or background. Size, line height and alignment stay the whole text's, so a line
is as tall as before. The text is still one paragraph. A stretch in another font is one more
font the paragraph is shaped with: the shaper gets the text once, with the font of every
stretch, and starts a glyph run where the font changes, so words break and wrap as in a text of
one look, and what is kept (`ShapedText`) is keyed by the fonts and where they change, not by
the colours. Where only the colour changes nothing is shaped again and a ligature stays whole;
making lines cuts a run where a look ends (`GlyphRun.slice`), and each piece of a line carries
what to paint it with (`RunPaint`). Backgrounds and the lines under and through are drawn per
line as one box for neighbours with the same look. Carets, selections and hit-testing do not
know about any of it. `AndroidTextShaper` shapes a direction's stretch font by font for this;
the `StaticLayout` text system before Android 12 takes the default of `TextSystem.layout` and
draws such a text in one look.

A stretch can take clicks (`TextSpan.onClick`), which a `Text` cannot do itself: hitboxes
belong to `Div`s, and everything about input (the pointer's shape, focus, Tab, Enter, the
semantics tree) reads the element of a hitbox. So the text keeps one `Div` per such stretch
that is in no layout and paints nothing. The text lays it out beside itself, which gives it an
id among the text's siblings, and registers it as a hitbox for every box the stretch has in
the painted layout: one per line, without the spaces a wrapped line ends with. Several hitboxes
with one id are one element to the window (the last one is where it is), and one thing to
`Window.find`. The text draws the focus ring itself, and the semantics builder adds the
stretches after the text's node. A stretch with a look for hover or press (`TextSpan.hover`,
`active`) gives its `Div` an empty one of each, which is all the window needs to lay that
view out again when the pointer comes, goes or presses; the text then finds that its stretches'
states changed, gives up its kept node and resolves its runs with the other look.

Where text changes direction, one offset can be at two places on screen: in "abc אבג", offset
4 is both after "abc " and before "א" at the far end of the Hebrew word. A `Caret` is an offset
and the side it belongs to (`upstream`: with the text before it). Clicks, typing, Home and the
arrow keys set the side, so the caret stays where the user put it; `moveCaret` walks the places
a caret can stand on a line from left to right, which in a right-to-left run is backwards
through the text. A selection is still a range of the text, so on screen it can be two
stretches (`selectionBoxes`).

A caret stands only between two characters as a reader counts them: "é" written as a letter and
a combining accent, a family of three people and two joiners, a flag of two regional letters
are one place each, whatever the font makes of them (one glyph, or one per code point when it
has none for the whole). `Graphemes` (Unicode's extended grapheme clusters, UAX #29, with the
character data in a table of its own, so that every platform counts alike) says where those
places are; `moveCaret`, clicks, the selection, Delete, word steps, a line that has to be
broken inside a word and the ellipsis all go by it. Backspace alone is finer: it takes a whole
emoji but only the last accent or vowel sign of a letter (`Graphemes.backspace`), as phones do.
A password's dots stand for code points and go one at a time.

Lines are made the way Skia's paragraph module makes them, which the desktop used before:
whole-pixel line heights, the baseline on a whole pixel, spaces at the end of a wrapped line
hanging over, a word that fits on no line broken where the line is full. `SkiaTextTest` holds
the two against each other, in measurements and in pixels.

A paragraph has a direction of its own (`TextStyle.direction`, inherited as `textDirection`):
left to right unless said otherwise, right to left, or `Auto`, which is the direction of the
paragraph's first letter that has one (`startsRightToLeft`, Unicode's rules P2 and P3, for each
paragraph of a text by itself). A shaper is told only that the paragraph starts at the right
(`TextShaper.shape(..., rtl)`) and answers with other levels; everything else is common code
again. A line of such a paragraph is as wide as before but begins at its right end: start is
the right side and end the left, the spaces a wrapped line ends in hang over the left edge, an
ellipsis is the leftmost thing on a line that was cut off, and Home is at the right. The
spaces a line ends in take the paragraph's direction whatever word they follow (Unicode's rule
L1), which a shaper cannot know, since it shapes paragraphs and not lines; so `line()` turns
that piece round (`GlyphRun.atLevel`), in paragraphs from the left too. What is kept
(`ShapedText`) is keyed by the direction as well. A `TextLine` says which way it runs
(`isRtl`); a single-line `TextInput` reads it to hold a short text at its right edge.

On Android the two layers are `AndroidFonts` and `AndroidTextShaper`, on top of
`TextRunShaper` and `Canvas.drawGlyphs`, which exist from Android 12 (API 31). Android differs
from the desktop in two ways, and both stay inside the platform code:

- A `Typeface` falls back to other fonts by itself. So `AndroidFonts` claims to cover every
  character, the shaper is asked with one font, and its runs come back in the font files that
  were really used. Common code chooses no fonts there.
- The system gives the glyphs of a run and the width of each character, but not which glyph
  belongs to which character. `clustersFromAdvances` (commonMain, so it can be tested) matches
  them by position: a glyph belongs to the cluster in whose stretch of the line it starts.

Before Android 12 there is no way to ask for glyphs. There `androidTextSystem()` returns the
other kind of text system: `AndroidTextSystem` wraps `StaticLayout`, and its layouts are opaque.
The scene stores such a layout as one text operation that only Android's renderer can draw.
This is why `TextLayout` is still an interface and the scene still has a text operation.

`TextLayoutCache` keeps layouts that were asked for in the current or previous frame, which
makes rendering a view again affordable: most of its text is the same. A `Text` element keeps
the layouts it measured and painted with for as long as it lives and asks the cache for
nothing in the frames in between. When its view renders again, the old elements hand their
layouts back to the cache first, however long ago they got them.

A `Text` is one style from its first character to its last. What it can mark without becoming
several is what leaves the glyphs alone: `underline(start, end)` and `highlight(start, end,
color)` are boxes painted over and behind the text, found with `selectionBoxes` once per layout
and kept, so a marked text paints as cheaply as any (the underline at the font's own offset and
thickness for a shaped layout). A mnemonic and the letters a search matched are such marks.
Letters in another colour or weight need runs of their own and are not there yet.

`Text` measures at the width layout offers and paints with a layout of exactly the width layout
decided on. Pixel snapping must not feed back into that width: losing a fraction of a pixel
there wraps the last character.

## Input

Hitboxes are registered in paint order with a link to their enclosing hitbox. They are rows in
arrays (`HitboxList`), since every interactive element has one in every frame, visible or not;
an object is made for a hitbox only when an event is delivered to it. For pointer input
the window finds the topmost hitbox under the pointer and walks up that chain; for keys and text
it starts at the focused element. A handler consumes the event unless it calls `propagate()`.
Clicks need press and release on the same element. While a button is held, move and release
events go to the pressed chain, which is what makes dragging a slider outside its bounds work.
`Div.touchOutset` widens the part of a hitbox that is tested, never its box. A point in no box
but in several outsets goes to the nearest one; a box that holds the point wins over an outset
painted above it if it lies beside that element, and loses if it lies behind it (it is an
ancestor, or holds the middle of the element's box). A window without outsets does not pay for it.

A press of the left button moves focus to the focusable element under it, or takes it away; a
touch does so only when the finger lifts, so one that becomes a scroll, or a swipe that ends
beside what it pressed, leaves focus and the soft keyboard alone. Focus that came by click or
tap is not *visible* (`isFocusVisible`, the `focusVisible { }` style, like CSS's
`:focus-visible`): components draw focus rings only after Tab, `focus(id)` or any key. Text sizes go through `SystemAppearance.fontScale` (the system font
size on Android) in the window's text cache; a change lays every text out again.

Scroll containers paint their scrollbars while the pointer is over them, and a press there goes
to the scrollbar before the content: on the thumb it starts a drag that scrolls in proportion,
on the track it scrolls a page towards the press. The geometry comes from one place
(`Scrollbar` in `Element.kt`) for painting and for presses, and only a scrollbar that was painted
takes a press, so a touch on the edge of a list scrolls or taps the list as before.

`Window.scrollIntoView(id, rect)` scrolls the containers around an element, innermost first and
each as little as needed, to show a rectangle of it, or all of it, with a margin of 8 logical
pixels where there is room. It runs after paint with the positions of that frame (step 6 above).
The window asks for it when focus moves by Tab or by `focus(id)`, but not on a press, which would
move the element from under the pointer before the release. A `TextInput` asks for its caret
over the field's height whenever the caret moves by an edit, a selection or an input method's
composition, once it has focus (a tap focuses when the finger lifts); scrolling the field away
with the wheel is left alone until then. When the window gets smaller or
`SystemAppearance.safeArea` grows (the soft keyboard opening on Android), the window calls
`revealFocused()`, which shows the focused element again with what it last asked for, so the
keyboard does not cover the field being typed into. A host calls `revealFocused()` itself only
when the room for the UI shrinks in some other way.

Views scroll from code through a `ScrollHandle`, as in GPUI: the view keeps one in a property
and hands it to a container with `trackScroll(handle)`. While the container paints, after its
scroll range is known, it attaches its `ElementState` to the handle, which then reads the
offsets and the range of that frame and applies what was asked of it (`scrollTo`,
`scrollToBottom`) before the offsets are clamped. So a request from a handler that also adds
content goes to the range that includes it, and one made before the first paint waits for it;
the handle asks for that paint with `invalidate`. `stickToBottom()` is the declarative part:
a container that was at its end in the last paint is put at its new end, which keeps the newest
line of a chat or a log in view as content arrives or the container gets shorter (the soft
keyboard). A new `ElementState` counts as at its end, so such a list opens at the bottom.

Views give focus from code through a `FocusHandle` in the same way: the view keeps one in a
property and hands it to an element with `trackFocus(handle)`, and the element tells the handle
its `ElementId` each time it is painted, once its hitbox is in the frame. `focus()` on an
element of the last frame is `Window.focus(id)`. On one that is not there (a panel the same
handler opens, a file whose view comes with the next frame) the request waits in the handle and
is done while that element is painted, before the popovers of the frame are looked at, so a
popover that closed in the same handler does not take focus back. A request that waits is
dropped if focus went to another element meanwhile (`Window.focusClaims` counts those moves);
a handle that was never painted does not know a window to ask and focuses its element when it
first appears, which is what `autoFocus()` does. As in GPUI, focus belongs to the handle
rather than to a place in the tree: after each frame the window notes the handle of the focused
element, and when that element is gone but the handle was painted under another id (another
key or parent, as the editor's code is once its file is read), focus moves there instead of
being lost. An element without a handle loses focus with its id, as before. A handle only
counts as focused while the element at its id is its own, so two views that show in the same
place do not both say yes.

The system's back action reaches elements through `onBack { }`. Of the elements painted with
one, the last gets it, so a page inside a screen, or a dialog above it, wins over the screen.
Hitbox lists count these elements, cached views' lists included, so after each frame the window
knows without a search whether anything takes back, and tells the host when that changes
(`WindowHost.setHandlesBack`). On Android, `KpuiView` registers an `OnBackInvokedCallback`
exactly while something does: from Android 13 on the system asks before the gesture whether the
app takes it, and animates going home otherwise. Below 13 it takes `KEYCODE_BACK`, also only
then. A view adds the handler only while there is somewhere to go back to
(`if (selected != null) onBack { ... }`). On the desktop the AWT and SDL hosts send the mouse's
back button; the side buttons are no longer reported as left clicks. A plain Escape that no
element used (no handler consumed it, no binding took it) is back as well, everywhere: it closes
the popover on top or goes to the `onBack` painted last, while a field that has a meaning for
Escape catches it first.

A desktop's window that the user closes asks its views first: the host calls
`Window.closeRequested()` and closes only on `true`. Every `onCloseRequest { }` hears of it,
the element painted last first, until one calls `keepOpen()` on the event, to ask about
unsaved work for instance; it closes the window itself with `Window.close()` once that is
settled, which goes to the host (`WindowHost.closeWindow`) and asks nobody. The AWT window
answers through its frame's close operation, so a program's own window listeners still hear
of every request; the SDL window closes on SDL's request only after asking, and SDL no longer
ends the program for the last window's request. Android and the browser never ask: there the
window is not kpui's to close, and back has `onBack`. In a test `window.closeRequested()` is
the user's request, and `HeadlessWindow.isClosed` says whether a view closed the window.

Android 14's predictive back shows the gesture before it completes. There `KpuiView` registers
an `OnBackAnimationCallback` and passes the gesture on as `Window.backStarted`,
`backProgressed` and `backCancelled`; `back` completes it. The window picks the element that
back would go to when the gesture starts and remembers its `ElementId`, since a screen that
follows the finger renders again on every step and so is a new element under the same id; that
element hears the steps through `onBackProgress { }`. While a popover is open that back closes,
the gesture is the popover's and no element hears it. The desktop sends no steps.

Files and folders dragged out of another program, a file manager as a rule, arrive as one more
pointer event: `onFileDrop { it.files }` on the innermost element under the pointer that asks
for them, bubbling like a click, so a handler on a window's root takes what no pane inside it
wants and a modal popover keeps drops from what is behind it. A host calls
`Window.dropFiles(x, y, paths, modifiers, files)` when they are let go: the paths where the
platform tells them, and the files to read. While they hover it calls
`Window.dragFiles(x, y)`, which says whether they would be taken, for the pointer to show, and
`Window.dragFilesExit()` when they leave; the element that would take them has its
`filesOver { }` style meanwhile and hears of it through `onFilesOver { }`. Only that one, not
the elements around it: it answers where the files would go. The AWT window does all of it
through a `DropTarget` and the SDL window sends SDL's drop events (it cannot say no while
hovering, and SDL does not say before the drop whether files or a text are dragged). A browser
tells a page no paths, so its event has only files, those in a dropped folder with them; the
canvas takes every drop, wanted or not, since the browser would leave the page and show the
file. Android sends nothing. The other program has the pointer
while it drags, so `hover { }` follows nothing until the drop, which moves the pointer there
first. A test drags with `window.dragFiles("id")` and drops with
`window.dropFiles("id", "/a/path")`, or `window.dropFiles("id", files = listOf(...))` as a
browser does.

### Turned elements

`rotate(degrees)` paints an element and everything in it turned around the middle of its box,
clockwise, as CSS's `transform: rotate()` does: layout does not know of it, so the element
keeps its room and its neighbours stay where they are. `Div.paint` wraps what it paints in
`Window.pushTurn`/`popTurn`, which is a scene layer with a rotation; the elements without
children (`Text`, `Img`, `Icon`, `Canvas`) do the same through `Element.beginLook`, which also
makes the layer their `opacity` asks for. Everything inside is
written into the scene *upright*, where the layout has it, and the layer turns it; so a cached
view inside a turning element is reused as it is, and turning something costs no render and no
layout, only a paint of the element that turns.

Input follows what is drawn. Hitboxes also keep their upright boxes; `HitboxList` has a table
of *turns* beside them (the hitboxes a turn holds, the turn around it, pivot, cosine and sine,
and the clip that was around it), filled by `beginTurn`/`endTurn`. To find the hitbox under a
pointer, the point is turned back through the turns around each candidate, outermost first,
and cut by each turn's clip on the way; then it is compared with the upright box and clip as
always. A handler of a turned element gets the event with the position turned back the same
way (`Window.place`), and so `localPosition`, wheel deltas, a pinch's pan and a fling's speed
along the element's own axes: a slider turned by a quarter is dragged up and down by code that
only knows left and right. The elements around it get the window's values for the same event.
Lookups (`find`, `boundsOf`, `clickText`), semantics, popover anchors and the areas a host is
told of use the upright box *around* the turned one, in window coordinates.

Inside a turn the window's clip for leaving out what is out of sight is the box around the
outer clip turned back; it errs on the side of painting. A view with a turn in its picture,
and every view around it, is shown whole from its cache or painted anew, never put together
around a changed view inside it (`pictureLoose`): the turns of a hitbox list are kept for the
whole list only.

Renderers differ in how they turn. Skia and Android turn the canvas, so text and edges are as
sharp as upright and nothing is lost. The GPU renderers draw the layer upright into a texture
of the frame's size and put it into the frame turned, filtered between its pixels and cut by
the clip that was around the layer; what the layer had outside the frame before the turn is
not there to be turned in. That is enough for a needle, a chevron or a card that tips; a map
that turns under a fixed window needs a layer larger than the frame, which is open. Platform
views in a turned element are not turned.

### Popovers (roadmap I3)

Menus, tooltips, dialogs and sheets need to be drawn above everything and to get input first,
not cut off by the scroll container their anchor sits in. A `Popover` is an element that its
anchor (the element it is added to) holds like a child, so it lives and dies with the anchor's
view, but it takes no room there: in the anchor's layout it is an absolute box of no size, and
its content (`popover.box`, which the builder's block fills) is not part of that tree at all.
When the anchor paints, the popover only tells the window that it is open, with the anchor's
bounds, the hitbox around it and the clip (`deferPopover`). After the whole tree is painted, the
window goes through those in order (popovers opened inside popovers are added on the way, after
their parents): it lays out the box as the only child of a column the size of the window minus
the safe area and a margin of 8, chooses where it goes (`placePopover`: the preferred side if it
fits, else the other one, else the larger side with the box shrunk to that room; shifted along
the other axis to stay inside), and paints it there. Its draw operations come after the tree's
and its hitboxes last, so they are on top and hit first; no clip of the tree is in effect.

A view whose elements are reused must still show the popover. So a `ViewCache` keeps, next to
its draw operations and hitboxes, what its elements deferred: the anchor relative to the view,
the hitbox to hang from (counted from the view's first) and a clip of its own if there was one.
`replayView` defers them again with the view's position now. The popover's box is laid out and
painted in every frame in which it is open; it is small, and it saves tracking its state twice.

The box's hitbox hangs from the hitbox around the anchor, so focus, keys and actions go on from
an item in a menu to the anchor and its ancestors, as in GPUI. Pointer events do not: a press,
click or wheel stops at the box (or a modal popover's scrim), so a press on a menu's padding does
not reach the button the menu hangs from. Hover goes through, so a tooltip stays while the
pointer is on it.

Popovers are controlled like inputs: `popover(open, onClose)` shows while `open` is true, and the
window calls `onClose` for Escape, a press outside the box (a press on the anchor is the
anchor's, so a toggle button works) and the system's back action, for `dismissible` ones. A
mouse closes them as it presses; a finger when it lifts, so a touch the platform takes back
(`touchCancel`, as Android's back gesture does at the window's edge) closes nothing. After
each frame the window compares the open popovers with those of the frame before: one that
opened with `takesFocus` gets focus on the element in it marked `autoFocus()` (a select's
chosen option), else on its first focusable element (shown only if focus was shown), one that closed gives focus back to where it was when it opened, unless a press outside
closed it. An element in it that took focus while the popover was painted for the first time
(`autoFocus()` does, and a `FocusHandle` that was asked) keeps it, and "where it was" is then
where focus was before that frame. While a modal popover is open, or focus is in one, Tab and `Window.focusNext` stay in
it. A modal popover lays a scrim over the window that takes every press there.
`popoverOnHover(delay)` opens while the pointer rests on its anchor, timed with the frame clock
and `requestFrameAfter`; touch screens have no resting pointer, so it does not show there.
It is the one popover whose caller keeps no state for it: the window decides while the anchor
is painted. A submenu is such a popover, so a menu's entry needs none either, and three things
were added for it. `lingerMillis` keeps it for a while after the pointer left, so that the way
from the entry to something further down in the submenu may cross what lies between.
`Popover.show(window, focus)` and `hide(window)` let a handler open and close it (Right on the
entry, Left inside, a tap): what a key says holds for as long as the pointer rests on what it
was on (`Window.pointerOn`, the innermost element under it), and the pointer has its say again
once it moves on. `show` with `focus` moves focus in as `takesFocus` does, also when the
pointer had opened it already. And a popover placed beside its anchor (`RightStart`,
`LeftStart`) inside another that was placed so goes to the side that one went to, so a
submenu that turned left for lack of room does not have its own submenu fold back over it.

Popovers come in and go out with motion (roadmap I3b, the rules are in [LOOK.md](LOOK.md)).
A `PopoverMotion` says how one moves: it fades, fades while it travels a few pixels out of its
anchor's side (the side `placePopover` chose), or slides its own size from the window's edge.
The window keeps a `PopoverTransition` per popover id from the frame it opens in: one number
from 0 to 1 that moves evenly with time (up over the motion's `inMillis`, down over its
`outMillis`), eased into what shows. One number for both ways is what makes them turn into
each other where they stand, and since leaving is coming in backwards, it speeds up as it
goes. On the way in the overlay pass wraps the box in a layer of that opacity and, after it
painted in place, moves its draw operations (`Scene.translate` on that range): the hitboxes
are where a press is meant for them from the first frame, and the views inside took their
pictures in place. A sheet moves as a whole instead, hitboxes too. The way out cannot paint
elements, since a closed popover builds none: every frame an open popover with a way out is
painted, the window copies its draw operations into the transition (`Scene.assign`, into
arrays it keeps), and once the popover is missing from a frame that copy is appended after
the open popovers, moved and faded, with a quad for a modal one's scrim. It adds no hitboxes,
so nothing in it takes input, focus has returned as for any closed popover, and `Window.find`
skips its operations (`leavingOpsStart`, `leavingOpsEnd`). A popover whose view left the
window in the same frame, or with a native view inside, goes at once. `SystemAppearance.motion`
(the system's wish for less motion, set by the hosts) reduces every motion to a short fade or
to none.

The components in `Popovers.kt` are thin: `menu` (entries, separators, sections, Up and Down
between entries), `contextMenu` (a menu at a point, for `onContextMenu`, which a right press or
Shift+F10 sends), `tooltip`, `dialog` (centred, modal), `sheet` (along the bottom edge, full
width, clear of the navigation bar) and `page` (over the whole window).

### Platform views (roadmap K2)

A `platformView(key) { }` is a `Div` that reserves a box for a native view of the platform:
an Android `View` such as another app's widget, a map or a video. Its children and background
are what shows where the host has no native view (the desktop, tests) and while it is hidden.
After its children it writes a marker into the scene (`Scene.platformView`), an operation that
draws nothing. Because the marker is in the scene, a cached view keeps it, moves it and leaves it
out with the rest of its operations, and the paint order is the scene's order.

After the popovers are painted, the window goes once through the scene (`findPlatformViews`)
and makes a `PlatformViewBox` per marker: the element's box, the part of it the clips leave
(rectangles; rounded corners are ignored), the product of the opacity layers around it, and
whether anything drawn after it overlaps that part. A native view is drawn above the whole
canvas, so nothing kpui paints can be above it; it is hidden instead, while a drawer, a scrim,
a popover or a dragged item covers any of it, and the element's own content shows in its place.
Only what paints counts: a quad without fill or border, glyphs in a transparent colour or
anything in a layer of opacity 0 covers nothing, and boxes that only share an edge do not
overlap. Text is taken as the band from a font size above its baseline to a quarter of one
below. A frame without markers costs one loop over the operations' kinds.

`Window.platformViews` holds the boxes of the last frame, and the host hears of them through
`WindowHost.placePlatformViews` whenever they changed. Input works the way Android's
`onInterceptTouchEvent` does. `Window.platformViewAt(x, y)` names the shown platform view whose
hitbox is topmost at a point (a platform view always has one, so a transparent element above it
that takes presses keeps them). A host whose native view took the press passes its key to
`mouseDown(sharedWith = key)`: the elements around the box see the press, its moves and its
release, so a long press or a swipe can still be theirs, but it moves no focus and makes no
click. An element that makes the press its own calls `holdPress()`, which the window passes on
as `WindowHost.takePlatformPress(key)`; the host cancels the native view's touch.

On Android `KpuiView` is a `ViewGroup`. `addPlatformView(key, view)` adds the native view as a
child; after each frame that moved a box, and in `onLayout` when a child asked for layout, the
child is measured to its box, laid out there, clipped with `clipBounds` to the visible part,
given the opacity as `alpha`, and made invisible when its box is not shown. Placing happens in
`onDraw`, before `dispatchDraw` draws the children, so a native view moves in the same frame
as the canvas around it. `dispatchTouchEvent` hands a touch that starts on a shown box to the
child and to the window; a scroll that the window starts, a held press, or a box that stops
showing cancels the child's part. A child that calls `requestDisallowInterceptTouchEvent`
keeps the rest of the touch, and the window's part of it is cancelled. Screen readers find
the shown native views as children of the view's node.

In the browser it is the other way round: `BrowserWindow.addPlatformView(key, element)` puts the
page's element into a layer *behind* the canvas, and kpui cuts a hole into its picture where the
view is. `SceneBatcher.isBehind` says for which keys, `GpuFrame.DRAW_HOLES` is the draw call, a box
that takes colour and opacity away (`target * (1 - coverage)`). What is painted later draws over the
hole as over anything else, so controls and menus lie on a playing video, clips cut the hole as they
cut a box, and the video's own frames need none of kpui's. In a layer there is no hole, since nothing
of the picture is under it yet: what the view paints itself shows until the layer is gone. The
canvas has an alpha channel for this (WebGL's always, WebGPU's once there is such an element), and is
cleared opaque, so the page shows nowhere else.

### Notifications (roadmap K6)

Notifications belong to the app, not to a window: `Kpui.notifications` posts them from common
code, from any thread, also where no window exists (a `BroadcastReceiver` that stores an
incoming SMS). A `Notification` is a value with an id; posting the id again replaces it. The
`NotificationHost` (experimental) shows it: `AndroidNotifications` on Android,
`FreedesktopNotifications` on a Linux desktop, nothing where no host is set,
`RecordedNotifications` in tests.

What the user does comes back by channel, not by notification: `onResponse(channel) { }`
registers one handler per `NotificationChannel` id. A handler is a function of the running
process, so a reply that starts the process anew cannot reach one a window registered before
the process died. `Notifications` therefore keeps a response until its channel has a handler,
and the docs ask an app to register where its process starts.

On Android, a button is a broadcast to `KpuiNotificationReceiver` (kpui-core's manifest, not
exported), whose intent carries the notification's id, channel, target and the action's id;
a reply's text arrives in it through `RemoteInput`, so that intent is mutable and explicit. A
tap is a pending intent for an activity, which the app chooses per notification
(`AndroidNotifications(open = { notification -> intent })`, the launcher activity by
default), since Android 12 refuses an activity started from a receiver a notification called.
The activity hands the tap on with `AndroidNotifications.handleIntent(intent)`. Channels are
created the first time one of their notifications is built. Android's number for a
notification is the hash of its id (`androidId`), which a foreground service passes to
`startForeground` together with `build(notification)`. Such a notification is the
service's: an app that also posts it with `post` finds that Android keeps it after the
service ends, so the clock (W1) leaves posting it to the service alone.

A timer or a stopwatch needs no running code to show its time: `NotificationStyle.Chronometer(base,
countDown)` asks the system to count from `base` (a moment in the time of
`System.currentTimeMillis`), up or down to it (`setUsesChronometer`, `setChronometerCountDown`).
The app posts it again only when the clock stops or starts.

A conversation with a `key` (`NotificationStyle.Conversation(key = ...)`) is one that Android
knows as a conversation, from version 11 on: the host publishes a long-lived dynamic shortcut
for it (`ShortcutManager.pushDynamicShortcut`, category conversation, with its people and its
`icon`), whose intent is the one a tap opens, and gives the notification its shortcut and
locus id. Android then shows it among the conversations in the shade, and the user can change
it on its own from there, which makes a channel for it under the notification's channel.
Samsung's One UI offers no such controls in the shade, so `Notifications.openSettings(channel,
conversationKey, name)` makes that channel itself (`setConversationId`, as Google's Messages
does) and opens its page (`ACTION_CHANNEL_NOTIFICATION_SETTINGS` with `EXTRA_CONVERSATION_ID`);
an app calls it from a menu in the conversation. Stock Android keeps the importance of the
default SMS and phone apps' channels fixed, so there "Silent" is greyed out and only sound and
vibration change per conversation; One UI lets "Stumm" through. Pictures (`icon`, `NotificationMessage.senderIcon`) travel as bitmaps; one that
lives on the GPU is copied first, since it cannot be sent to the system's process.

A Linux desktop is spoken to over the session's D-Bus (`org.freedesktop.Notifications`).
`BusClient` (`Bus.kt`) is the little of a D-Bus client that this takes, written out in common code:
signing in, messages, calls and signals. So the JVM and the native desktop share one host, with no
library and no `notify-send` between them; a platform brings only a Unix socket (`BusSocket`) and a
thread that waits on it. A program installs it by its name (`DesktopNotifications.install`,
`NativeNotifications.install`), as it does for its settings.

- Posting never waits, also not for a slow desktop. At most one call per notification is under way;
  what is posted meanwhile waits for its answer, the last one only, so a progress that counts to a
  hundred does not send a hundred.
- The desktop knows a notification by a number it gives with the answer. The host keeps it by the
  id, to replace and to close it. When whoever shows notifications ends or another one takes over
  (`NameOwnerChanged`), the numbers are void. While nobody is there, just after signing in for
  one, the latest 32 posts wait.
- `GetCapabilities` decides what is sent: buttons, marks of HTML in the text (which is escaped only
  where they are read), and a field for an answer, KDE's `inline-reply`.
- A click is good only while the program runs, so closing the host takes its notifications away: at the
  end of `application` in a native program, in a shutdown hook on the JVM.
- The bus is read by one thread that sleeps in between. On Kotlin/Native it is a `Worker` and not one of
  kotlinx.coroutines' threads, which wake ten times a second.

### Settings and secrets (roadmap K7)

`Kpui.settings` keeps a few values between runs: strings by key, with typed calls on top
(`int`, `boolean`, `lines`, ...), in stores by name (`Kpui.settings("notes")`). A store reads its
values once, on first use, keeps them in memory and writes each change at once through the
`SettingsHost` (experimental): `AndroidSettingsHost` (one `SharedPreferences` file per store
name, written with `apply`), `FileSettingsHost` on the desktop, on the JVM and in native programs
(a properties file per store, written beside itself and moved into place), `MemorySettingsHost`
elsewhere and in tests.
Settings change by a tap or a key, so writing on every change costs nothing worth batching, and
nothing is lost when the process is killed after it. `Entity.saved(key, initial)` is a `state`
property backed by a store: read lazily (so an entity made before the host was set finds its
value), written when assigned a different value, and tracked for rendering like any `state`.

`Kpui.secrets` keeps what must not be readable by other apps: an access token, a database's
key. Its calls suspend, since a keyring may need the user to unlock it. On Android
(`AndroidSecrets`) each value is encrypted with AES-GCM under a key the Android Keystore makes
and never hands out, with the value's name as associated data, and kept in a private
preferences file. A backup restored onto another phone brings the file but not the key; such a
value reads as none and is removed. On the Linux desktop (`SecretServiceSecrets`) values go to
the Secret Service (GNOME Keyring, KWallet) through `secret-tool`, the value on its input and
never on its command line, so kpui needs no D-Bus library. Where there is no place for
secrets, `available` is false and `write` throws `SecretsUnavailableException`, rather than
quietly keeping a token in plain text.

Android needs no setup: `KpuiInitProvider`, a content provider in kpui-core's manifest that
serves nothing, hands kpui the application's context before `Application.onCreate`, as
AndroidX's start-up library does, so settings and secrets work in a receiver without a window
too. An app with several processes (`android:process`) names the host in `Application.onCreate`
(`Kpui.settingsHost = AndroidSettingsHost(this)`), since Android starts the provider in the main
process only. Two processes must not keep the same `SharedPreferences` (each writes the whole
file from its own copy), so in a further process the host reads and writes through the main one,
over that provider; the main one announces each change with `notifyChange`, and the stores
elsewhere take it over and tell their observers (`SettingsProcesses.kt`).
`KpuiRequestActivity` is `multiprocess`, so it opens in the process that asked, where the waiting
question is. The example apps use this for the camera and the photos: a home screen's process
hardly ever ends, and what a picture app leaves behind there stays; a process of its own is one
Android can end.

A desktop program has no identity the system gives it and names itself once:
`DesktopStorage.install("my-app")` sets both hosts (files in `$XDG_CONFIG_HOME/my-app`,
`~/Library/Application Support` or `%APPDATA%`). So does a page, with
`BrowserStorage.install("my-app")`: settings go into the browser's `localStorage`. Secrets get
no place by that, since what a script can read, any script of the site can. A page that serves
no scripts but its own can ask for one, `BrowserStorage.keepSecrets("my-app")`: `BrowserSecrets`
encrypts each value under a WebCrypto key that the browser hands out to no script, and keeps key
and values in IndexedDB. Nothing readable is in the storage then, and nothing a script sends away
opens what is kept later; clearing the site's data loses all of it.

A native program does the same with kpui-native's `NativeStorage.install("my-app")`. Its
`FileSettingsHost` and `SecretServiceSecrets` keep to the JVM's folder, files and keyring entries,
so a program built both ways under one name finds as one what it kept as the other. The
properties format is written out in common code for that (`PropertiesText`, held against Java's
`Properties` in `DesktopStorageTest`), and `secret-tool` is started rather than libsecret linked:
the program then starts on a machine without the library and is cross-compiled without its
headers. A call to the keyring waits on a thread of its own that ends with it, since
`Dispatchers.IO` would leave a thread that wakes ten times a second. Windows has the files and no
place for secrets yet.

### Actions and key bindings (roadmap A1)

Commands are values, as in GPUI: `object Save : Action`, `data class GoToLine(val line: Int) :
Action`. Elements handle them with `onAction<Save> { }`, which consumes the action unless the
handler calls `propagate()`, and name a key context with `keyContext("Editor")`. A `Keymap`
binds keystrokes, or sequences of them (`"ctrl-k ctrl-s"`), to actions, optionally only inside
a context. The window consults `Kpui.keymap` (an app's defaults, then a user's keymap added
after them) and then its own `Window.keymap`; later bindings override earlier ones.

A key walks the focus path from the focused element outwards (the root element alone without
focus), and each element gets three tries in turn: its `onKey` shortcuts, the bindings whose
context is innermost there (at the outermost element also those without a context), and its
`onKeyDown`. That makes the deepest matching binding win and keeps an element's own keys ahead
of the bindings around it, so a text field inside an editor keeps its `ctrl-a`, while the
editor's bindings come before the editor's own catch-all key handler. A binding's action goes
along the focus path from the focused element; if nobody handles it, the next binding for the
key gets its turn, and after that the element's `onKeyDown`. A key that the focused element
uses by itself goes to no binding: a character or Space without Ctrl, Cmd or Alt in a text
field (the host delivers its text separately, so a binding would act and type), Enter or Space
on something clickable. So a player's `space` binding leaves typing and buttons alone.
`Keymap.unbind` takes keys away
from the bindings before it, in its context and the ones around it. The defaults (Tab, Enter
and Space on something clickable) come last, as before.

A binding's context is a word or a condition on such words, as in GPUI's keymaps:
`Editor && !ReadOnly`, `Editor || Terminal`, `mode == insert` (an element says
`keyContext("mode", "insert")`), `Workspace > Editor` (an editor with a workspace anywhere
around it), with parentheses; `>` binds loosest, then `||`, then `&&`. A condition is asked of
one element of the focus path at a time, and the binding gets its turn at the innermost
element where it holds, so `Editor && ReadOnly` wants one element that says both. Two things
differ from asking each element by itself, and follow what Zed changed GPUI to after keymaps
tripped over it: `!X` (and `a != b`, which is `!(a == b)`) says that X holds nowhere on the
focus path, or `!Terminal` would hold at the window around a focused terminal; and `>` means
anywhere around, not the next element out. A condition that only says "not" holds at the
innermost element with any key context, and at the outermost element when there is none, where
bindings without a context are. Conditions are read when the binding is made
(`KeyContextCondition`), so a keymap with a slip fails where it is written.

A binding that only starts with the key typed holds it: the window keeps the keys of a sequence
in progress and asks the host for a frame in a second (`KEY_SEQUENCE_TIMEOUT_MILLIS`, GPUI's
value). The next key either completes a binding, continues one, or ends the sequence; when time
runs out first, the frame before which the window checks hands the keys to a binding of exactly
those keys, if there is one, or delivers them as single keys from where the first one stopped.
Moving focus drops a sequence. Outside text fields a sequence of plain keys (`"g g"`) works,
but the host still delivers each key's character as text, as for any key.

`Window.dispatch(action)` sends an action without a key, for menus, a command palette and
tests. `availableActions()` lists the action types the focus path handles, innermost first,
`isActionAvailable(action)` says whether one would be taken, and `keyBindingsFor(action)` the
keys that would send it with the current focus, for a menu to show. All answer as of the last
painted frame, from the hitboxes, which `keyContext` and `onAction` make their element register.
`onKey("escape") { }` stays as the shortcut for a key that belongs to one element alone.

Menus and the command palette (roadmap A2) are popovers, and a popover takes focus when it
opens, so an action sent from the focused element would go to the menu and its anchor, which
for a menu bar is not the editor the command is for. They send it from
`Window.focusBehindPopovers` instead, with the overloads of `dispatch`, `isActionAvailable`
and `keyBindingsFor` that take the element to start from: following each open popover that
holds focus back to where focus was when it opened, which is where it returns when it closes.
That works because a press on a menu bar's title does not move focus (`Div.keepFocus()`, also
for toolbars) and so does not close the open menu as a press outside would, which would keep
focus from returning. A menu decides which entries are greyed out and which keys it shows when
it is built, that is when it opens; `Kpui.currentWindow()` gives components the window they
are built for. The palette needs action values, not the types `availableActions()` lists (an
`object`'s instance cannot be found from its class in common code), so it offers the actions
bound in the keymaps plus a list the app passes for those without a key, filtered by
`isActionAvailable` and a fuzzy match on `Action.label` (the name in words, `GoToLine` as
"Go to line"). `Keystroke.label()` writes keys for people (`Ctrl+Shift+P`, or `⇧⌘P` with
`mac = true`); native menu bars are left to M5b.

A menu bar is not in the focus path of the editor beside it, so neither `onKey` nor a key
context reaches it. `Div.onAccessKey("alt-f") { }` does: when the walk along the focus path
ended with nobody taking the key, the window looks through the hitboxes of the last frame for
an element that asked for it, enabled and, while a modal popover is open, inside that popover.
A key that types into the focused field never gets that far. A menu bar asks for F10 and for
Alt with each menu's mnemonic; inside an open menu the mnemonics are plain letters, which the
menu's box takes in its `onKeyDown` before any binding without a context has its turn (those
are asked at the outermost element). A mnemonic is given beside the label (`item("Rename",
mnemonic = 'n')`), not written into it with an ampersand: labels are shown as they are, and
the letter is a `Text.underline(start, end)` on one character.

Touch gestures are told apart in common code (roadmap I4, `Touch.kt`). A host reports each
finger with `Window.touchDown/touchMove/touchUp/touchCancel(pointerId, x, y, timeMillis)`, and
`TouchRecognizer` turns one finger into the pointer calls above, marked `PointerKind.Touch`: a
drag past the slop (`TouchSettings`, which the host fills with its platform's values) becomes
scrolling if `Window.canScroll` says something under the finger can move in the dominant
direction, otherwise it stays a drag. A lift after a scroll flings: the speed comes from a least
squares fit of the last 100 ms of moves, and the fling decays exponentially, one step before
each frame in `Window.draw`, which asks the host for the next frame itself. A drag's lift gets
the same speed, within the fling's limits, as `MouseEvent.velocityX/velocityY` of its
`mouseUp`, so an element that follows the finger (a drawer, a sheet, a card swiped away)
decides by speed as well as distance; a tap, a mouse and a finger that stopped before lifting
give 0. The element hands that speed to `animate` with a `Spring`, which goes on with it: a
critically damped spring, solved exactly for the time since the last frame (`SpringGlide`), so
the way does not depend on the frame rate. Such a spring still passes its target when the
finger was faster than its pace times the distance left; it then takes the pace at which it
comes in without. `Window.animate` counts from the frame before the one in which the finger let
go (`movingSince`), or the value would stand still for a frame. Sheets, drawers, pagers and
standing sheets step a `SpringGlide` of their own. A finger that stays
on an element with `onLongPress` fires it when the window draws after the long press time
(the host's `requestFrameAfter`, no thread); the press is held then, so it drags and its lift
makes no click, and the window plays `Haptic.LongPress` through the host
(`Window.performHaptic`, K4; `View.performHapticFeedback` on Android, nothing elsewhere). Two taps close in time and place give the second its `clickCount` of 2 and
`onDoubleTap`; a second finger over an element with `onPinch` starts a pinch (`PinchEvent`,
steps of zoom, pan and turn) and ends the first finger's press. A finger that comes down on an
element with `onTouch` is that element's alone (K15): it gets the finger's every step as a
`TouchEvent` at once, several fingers at a time, and the gestures never see it, so a soft
keyboard's next key can go down before the last is up. Android's `KpuiView` only translates
`MotionEvent`s, their batched history included; the native SDL host does not send fingers yet.
Text entry goes through a `BaseInputConnection` that forwards committed text and emulates
composing text with backspaces.

A press, a finger's or the mouse's, becomes a drag for an element with `onDrag` once it has
moved past the slop. The window asks for that once a press, in `mouseMove`: the innermost
pressed element whose `DragAxis` fits the direction gets the press for good (`claimPress`: no
scroll, no click) and a `DragEvent` for its start, every step and its end, a cancelled one
included. The other elements that had the press hear `onPressCancel`, as when a list scrolls, so
a pager around it does not take the release for a flick, and a finger's drag leaves focus where
it is. `canScroll` walks the same elements, so an element that drags wins over the lists
around it and a list over the draggable panel it is in. One panel turns that round: a
`standingSheet` that can still rise takes a finger moving up before the list in it scrolls
(`Div.dragsBeforeScroll`, asked only when a list would otherwise scroll). An `onMouseDown` further in that
consumed the press keeps it from the elements around, as a slider in a draggable page does with
the mouse. For a finger the slider is an element with a horizontal `onDrag` instead: it leaves the
press alone until it knows whether the finger scrolls the page.
The pager is such an element too: its pages are dragged with `onDrag(DragAxis.Horizontal)`, and
its `onMouseDown` only stops pages on their way and lets the press pass, so the way up and down
stays with what is around it. A gesture made of `onMouseMove` that has claimed the press can
give it to a drag around it later (`Window.handPressOver`, internal): a zoomed photo does at
its edge, and the pager's drag begins where the finger is then.
`onDragAfterLongPress` is the same drag begun by the long press's time instead of the slop: it
stands where `onLongPress` would, so a list scrolls until the finger has rested; a mouse, which
has no long press, begins it like any drag.

A `TextInput` reads `MouseEvent.pointer` to treat a finger as Android's fields do (roadmap I5):
a press does nothing until it lifts without having moved past the slop (a tap, which places the
caret), and `onLongPress`/`onDoubleTap` select a word. What a finger's selection shows lives in
the field's `ElementState` (`touch`, `toolbar`, the dragged handle) and as children of the
field: popovers for the handles, the magnifier and the toolbar, which `prepare` adds or removes
and keeps while they show. Their anchor is known only once the field's text has painted (the
caret's place after scrolling), so a `Popover` can take `anchorAt`, asked when it is painted,
after the content that painted before it. A handle's drag works from where the finger took it
and the caret's place in the text then, not from the handle's moving box, and holds the press so
it never scrolls what is below. The handles and the toolbar `keepFocus()`, so the field keeps the
keyboard.

A `TextInput` edits through the same handlers a view can set on any `Div` (`onKeyDown`,
`onFocusChange`, the mouse handlers), and on a `Div` a second call replaces the first. So that a
view's `onKeyDown` on a field does not take the field's keyboard away, `TextInput` overrides
`onKeyDown` and `onFocusChange`: the caller's handler is kept beside the field's own. A key
goes to the caller first and is its own unless it calls `propagate()`; what it passes on is
handled by the field, and what the field does not use either goes on to the elements around.
The caller's focus handler runs after the field's. The pointer handlers are not doubled: a
view that sets `onMouseDown` on a field still replaces the field's.

A field can open with its text selected, so that typing replaces it (`selectAllOnFocus()`,
for a rename field or "go to line"). The field selects when the window tells it that it took
focus, unless a press is down on it (`Window.isActive`): the window moves focus before it hands
a mouse's press to the field and before it hands over a finger's lift, and both then place the
caret, or keep the word a long press chose. A handler may put other text into the field in the
same breath as it focuses it; the element that hears of the focus still holds the old text, so
it also notes the wish in its `ElementState` (`selectAll`), and the next `prepare` selects all of
the text it has then. Any move of the caret before that drops the note.

Text that is selected but not edited (`readOnlyText`, `selectableText`) is the same element with
`isReadOnly`, not an element of its own, so mouse, keys, handles and toolbar stay one piece of
code. It sets no `onTextInput`/`onComposition`, which is what hosts look at to open a soft
keyboard; it is focusable, since keys and the selection belong to the focused element, but
`moveFocus` passes it by. A tap on it ends its selection and propagates, so a row or a button
around it still gets its click.

### Semantics (roadmap M8)

What a screen reader is told comes from the last painted frame, built only when a host asks
(`Window.semantics()`, or `onSemanticsChanged` while a screen reader is on), so a window without
one pays nothing. The nodes are the elements that have semantics (`role`, `label`, `valueText`,
`checked`, `onAccessibilityAction`, kept in one object per element that has any) or take input,
and were painted: each has a hitbox, which gives its exact bounds and a stable `ElementId` also
for views that were only reused or painted around (V1), with nothing cached anew. Their texts
are found by walking the elements, which a reused view keeps: a role that is read as one thing
(button, checkbox, slider and the like) takes the texts inside it as its label, a group (no role,
scroll view, menu, dialog) gets them as text nodes of their own, in tree order between its other
children. What takes input inside a button is not part of its label: it becomes a node right
after it and beside it, not in it, because a browser hides whatever is inside a button. One
without words takes the button's if it shows a state (a row's switch), else it is left out (a
checkbox's box). A clickable element without a role that has no words, only controls, is a
group. A loose text has no hitbox; its bounds come from layout, from the nearest node down,
which is exact because every scroll container is a node itself. Open popovers come last, as
nodes at the top.

What lies behind the topmost modal popover, and the siblings before an element with
`Div.modal()`, is walked but not in the tree: it keeps its ids for when the popover has closed,
so that a live region there does not speak as if it were new.

Node ids are small integers that stay with their `ElementId` while it is in the tree or covered
that way, which a host uses as virtual view ids. After a frame, `onSemanticsChanged` hears which nodes changed and
whether nodes came, went or moved; a frame that changed nothing is not reported. Actions come
back through `performAccessibilityAction` (the click handler for `Default`, a scroll by most of
what a container shows for `ScrollForward`, an open popover's `onClose` for `Dismiss`),
`focusAccessibilityNode`, `setTextFromAccessibility` and `showAccessibilityNode`, which scrolls
the containers around a node, and the one around a loose text, until it is in view.

On Android, `KpuiAccessibility` is the view's `AccessibilityNodeProvider`, with the nodes as
virtual views (Android widget class names by role, so that TalkBack says "button", "check box",
"seek bar"). The view itself is not focusable for a screen reader, or TalkBack would stop on it
and read the whole window as one; it still takes keyboard focus. A slider steps with the scroll
actions, as Android's `SeekBar` does. Exploring by touch goes through `dispatchHoverEvent`,
which picks the smallest node under the finger.

On the native desktop (Linux), `NativeAccessibility` hands the tree to AccessKit's Unix adapter,
which speaks AT-SPI: node ids are the semantics ids, under a window node 0 whose transform
scales logical pixels to SDL's window coordinates. AccessKit asks and answers on a thread of its
own, so the C side of `accesskit.def` queues what it hears (a screen reader came or went, an
action) and wakes the event loop with an event of kpui's; the loop takes the queue on the UI
thread. AccessKit is loaded with `dlopen` and only its handful of functions are bound, so a
program that does not ship the library runs as before. A change of structure sends the whole
tree, which AccessKit compares with the last one itself; other frames send the nodes that
changed. A slider's number (`rangeValue`) becomes AT-SPI's Value interface; setting it moves the
slider one step towards the number, since kpui's sliders know their steps.

In the browser, `BrowserSemantics` (kpui-web) lays the tree over the canvas as `<div>`s with
ARIA roles and states, one per node, nested as the nodes are and placed where each is drawn, so
that exploring by touch finds them; they take no pointer events, so the mouse and fingers still
reach the canvas. A page cannot tell whether a screen reader runs, so the layer holds only a
button for screen readers ("Turn on screen reader support") until one presses it, as Flutter's
pages do; from then on each frame's changes are applied after the frame, outside the window's
drawing, since moving the page's focus runs the window's focus handling. A screen reader's
press is a `click` on an element (`performAccessibilityAction`), its focus a `focus` on one
(`focusAccessibilityNode`), and keys sent to a focused element go to the window as the canvas's
do. The page's focus follows the window's onto the node's element, so Tab is read; a focused
text field keeps the hidden textarea, which then carries the field's name.

A text field also tells where its caret and selection are and where each character lies
(`SemanticsNode.text`, a `SemanticsText` taken from the field's layout, relative to its hitbox so
that a reused view that moved stays right). For AT-SPI's Text interface AccessKit wants the
text as runs, child nodes of the field: `AccessKitTextRuns` cuts the text into characters
(code points; a caret step can pass several) and those into runs of at most 255, since AccessKit keeps word
starts in bytes; a run's id is the field's id with the run's number in the upper 32 bits, so
it cannot meet a semantics id. Each run carries its characters' UTF-8 lengths, positions,
widths and word starts, left to right; the field's selection points into the runs and comes back
from a screen reader the same way (`setTextSelectionFromAccessibility`). On Android the same
selection becomes the node's text selection and `ACTION_SET_SELECTION`.

A text can have lines (`SemanticsText.lineStarts`, each line with its own box). An element that
draws its own text, as the editor's code view does, gives it with `accessibilityText`: a
function called only when the tree is built, with the element's size, that returns the text, its
selection and the caret's positions, relative to the element. It need not be the whole document,
only what a screen reader should read now (the editor gives the lines in view and the caret's);
`onAccessibilitySelect` and `onAccessibilitySetText` take offsets into that text back. AccessKit
gets a run per line at least (so a run's characters lie on one line, and its line break ends it)
and the role `MultilineTextInput`; AWT gets `MULTI_LINE` and lines through
`AccessibleExtendedText`. A focused `List`, `Tree` or `TabList` passes the node's focus to its
selected row that is not focusable itself, as ARIA's active descendant does: the keys go to the
list, the screen reader reads the row.

The JVM window speaks AWT's accessibility API, which the platform's bridge (Java Access Bridge,
macOS's, Linux's ATK wrapper) turns into UIA, NSAccessibility or AT-SPI. The surface component
returns the window's context (`DesktopSurface.accessibleContext`; Skiko's layer passes the
question on to its canvas, which has the focus), and `AwtAccessibility` makes every node a
context below it, kept per node id so that a bridge's cached objects stay valid; each reads its
node anew from the last frame on every call. Nothing is built until a bridge asks for the
window's children; from then on a frame's `SemanticsUpdate` becomes property-change events:
names, descriptions (a value in words), numbers, states, children that came or went, a text
field's edits, caret and selection, and focus as the window's active descendant. Bridges call
from threads of their own, so every call runs on the UI thread. Edits are told as Swing's text
components tell them, by the offset where the texts begin to differ, the only form the ATK
wrapper takes. On Linux surrogates go out as U+FFFD, since the ATK wrapper passes Java's
modified UTF-8 on to D-Bus, which aborts the program on it.

### Input methods (roadmap M7)

An input method (IME) turns keys into text in steps: kana into kanji, pinyin into a character,
a dead key and a letter into an accented one. What it composes belongs to it until it commits;
then it is typed text. Hosts pass both on to the window, which hands them to the focused
element:

- `Window.setComposition(text, cursor)` shows what is composed, `commitComposition(text)` ends
  the composition and inserts the text, `cancelComposition()` ends it with nothing. An element
  receives them through `onComposition` as a `CompositionEvent`; one with `onTextInput` only
  gets the committed text.
- `TextInput` shows the composition in place of its selection, underlined, with the input
  method's caret in it, and keeps it out of its value: `onChange` sees committed text, as if it
  had been typed, and never the kana before it. Keys that reach it while it composes do not
  edit.
- Android's keyboards compose every word, Latin ones too, until a space or a suggestion
  commits it. So whatever reacts to typing (a search that filters, a completion list that opens
  at the first letter of a name) must react to compositions as well, and whatever replaces the
  word being composed ends the composition first (`endComposition`), or the keyboard puts its
  word back over the replacement. The editor's code view does both.
- Input methods end their compositions themselves, except when focus moves on or a click lands
  in the field that composes. Then the window does it (`endComposition`): it inserts what was
  composed, as browsers and native fields do, and has the host's input method forget it
  (`WindowHost.resetInputMethod`). Some input methods commit it all the same (every AWT one
  does when told to end), so the window drops the next text if it is exactly that one, unless a
  key or a new composition comes first.
- The candidate window goes next to `Window.imeCursorRect`, the focused element's caret in
  window coordinates. An element gives it relative to itself (`caretBounds { }`), so a cached
  view that has moved since it painted still answers right. Hosts ask after a frame.
- Android's input methods also read the text around the caret and edit it, besides composing:
  for suggestions, corrections, gesture typing and capital letters at the start of sentences.
  `Window.imeText` is the focused text input as they see it (`ImeText`: the text with the
  composition in place, the selection, the composition's range, in UTF-16 offsets), and
  `setImeSelection`, `setCompositionRange` (composing a word of the text again, to offer others
  for it), `deleteSurroundingText` and `finishComposition` are their edits. A composition over
  existing text is that text selected and composed in its place, so the value only changes
  when it is committed. An empty commit deletes the selection under it ("composing the word
  away"). An element says what it holds with `imeEditable(ImeEditable)`, as `TextInput` does;
  one with `onComposition` or `onTextInput` alone gets compositions, and Backspace and Delete
  keys for what is deleted. Its `textKind` (`TextKind.Line`, `Prose` or `Code`) chooses the
  keyboard: code gets neither corrections nor capital letters, and Enter a line break. A long
  text is handed over as a slice around the caret (`ImeText.offset` says where it starts), as
  the editor's code view does with a file of 100 000 lines; the window's calls keep offsets
  into the whole text.
- A press on an element that keeps focus (`keepFocus()`: a send button, a toolbar) ends the
  composition first, so that its handler finds the word in the field's value: soft keyboards
  compose every word while it is typed.

The hosts:

- **JVM desktop.** `AwtInputMethod` is the `InputMethodListener` and `InputMethodRequests` of the
  surface's component. AWT lets an input method compose in a component ("on the spot") only if
  the component returns such requests from `getInputMethodRequests`; otherwise the input method
  composes in a little window of its own. Skiko's canvas, which has the focus, asks its
  `SkiaLayer`, so `SkiaDesktopSurface` overrides that; the WebGPU canvas does the same
  (`DesktopSurface.inputMethodRequests`). AWT asks `getTextLocation` where the candidate
  window goes.
- **Kotlin/Native (SDL3).** With the hint `SDL_IME_IMPLEMENTED_UI=composition`, SDL sends
  `SDL_EVENT_TEXT_EDITING` while an input method composes instead of letting it draw the
  composition; the commit comes as `SDL_EVENT_TEXT_INPUT`. SDL counts the caret in characters,
  not in UTF-16 units. After each frame the caret goes to `SDL_SetTextInputArea`, and a reset is
  `SDL_ClearComposition`.
- **Android.** `KpuiInputConnection` is the `InputConnection` of `KpuiView` and only
  translates: `setComposingText`, `commitText`, `finishComposingText`, `setComposingRegion`,
  `setSelection`, `deleteSurroundingText` and `replaceText` go to the window's calls above,
  `getTextBeforeCursor`, `getTextAfterCursor`, `getSelectedText`, `getSurroundingText`,
  `getExtractedText` and `getCursorCapsMode` read `imeText`, and `requestCursorUpdates` gets
  a `CursorAnchorInfo` from `imeCursorRect`. The field is a normal text field
  (`TYPE_CLASS_TEXT` with `AUTO_CORRECT`, which keyboards want before they correct a single
  line, and `MULTI_LINE` and `CAP_SENTENCES` in a text area), so keyboards offer suggestions
  and every language. Code is `MULTI_LINE` with the variation `WEB_EDIT_TEXT` and without
  `AUTO_CORRECT`: keyboards still compose and suggest, swipe and switch language, but replace
  no word on Space and start no line with a capital. Keyboards differ in how they use it: Samsung's composes every word and
  commits it on Space; current Gboard commits each letter at once and replaces words later
  (`replaceText`, `deleteSurroundingText`), and composes only for languages such as Japanese. Keyboards keep their own copy of the text and must hear of
  every change: after its own calls, a touch or a key the connection calls `updateSelection`;
  text that changed in a frame was replaced by the app (a composer cleared after sending), and
  the keyboard starts over (`restartInput`), as after `EditText.setText`. A reset is a restart
  too, and every restart makes a new connection, so calls that reach an older one are ignored.
- **JVM reconversion.** `AwtInputMethod` answers `getCommittedText`, `getSelectedText` and
  `getInsertPositionOffset` from `imeText`, without the composition.

**Checking it by hand.** The tests send the events input methods send; whether a real one
composes in place and puts its candidates next to the caret needs a person:

1. Install an input method with a Japanese or Chinese engine: on Linux IBus with Anthy or Mozc,
   or Fcitx 5 with Mozc or Pinyin; on Windows the Microsoft IME; on macOS Kotoeri.
2. Start the gallery: `./gradlew :examples:desktop:run`, the same with `KPUI_RENDERER=gpu`, and
   `./gradlew :examples:native:runReleaseExecutableLinuxX64`. On Linux the JVM's window speaks
   XIM, so start it with `XMODIFIERS=@im=ibus` (or `@im=fcitx`); SDL finds IBus and Fcitx by
   itself.
3. Click the name field, switch to Japanese and type `nihongo`: "にほんご" appears in the field,
   underlined, and the greeting below it does not change yet.
4. Press Space: the candidate window opens under the field's caret. Enter commits "日本語", and
   the greeting shows it.
5. Type `toukyou` and click into the to-do field: "とうきょう" stays in the name field, once, and
   the to-do field starts empty. The same with Tab instead of the click.
6. Type `kana` and press Escape (or Backspace until it is empty): nothing is inserted.
7. With Pinyin, type `nihao` and pick 你好 with Space or 1.

On Android (Samsung Keyboard on a phone, Gboard on the emulator), in the component gallery
(`dev.kpui.examples.android.MainActivity`) and in kpui Notes:

1. Type a sentence word by word: the word being typed is underlined, the suggestion strip
   follows it, and a suggestion tapped replaces it. A text area starts the sentence with a
   capital letter.
2. Type `teh ` (or a word misspelt in German): Space corrects it; Backspace right after it
   offers the word as typed again.
3. Swipe a word, then another: each appears, with a space between them.
4. Tap into the middle of a word, then Backspace: the letter before the caret goes, and the
   keyboard offers words for the one under the caret.
5. In Notes, type a word in a checklist item and tap its tick without typing Space: the word
   stays in the item.
6. Switch the keyboard to Japanese (Gboard: add the language), type `nihongo`, pick 日本語 from
   the candidates: it is inserted once, and the field showed にほんご underlined before.

Editing code on a phone (roadmap EM1), in the editor (`dev.kpui.examples.android.EditorActivity`,
"Open" picks a file through the system's picker; a copy of a `.kt` file in Downloads will do):

1. Tap into the code: the caret goes there with a handle under it, the keyboard opens, and the
   row of extra keys sits on top of it. Tap the caret again: Paste and Select all appear.
2. Type `val x = foo(`: no word is replaced on Space, the line starts small, and `(` gets its
   `)`. Swipe a word: it is typed as it was swiped.
3. Long-press a word: it is selected with two handles and Cut, Copy, Paste; a name also gets
   Rename and Go to declaration. Drag a handle over the next line; the selection follows it.
4. Tap Ctrl in the extra keys (it turns blue), then `a` on the keyboard: everything is
   selected, nothing typed, and Ctrl is off again. Tab, Esc, the arrows, undo and redo do what
   they say.
5. Pinch: the font grows and shrinks, and the line under the fingers stays there.
6. Connect a Bluetooth keyboard: Ctrl+Z, Ctrl+Shift+Z, Ctrl+F, the arrows with Shift, Home and
   End work as on the desktop. Ctrl+S saves; "Save" in the bar does the same, and the file in
   Downloads changed.
7. Switch the keyboard to Japanese and type `nihongo` in a comment: にほんご is underlined
   while composing, and 日本語 is inserted once.

## Scene and renderers

A scene holds a small set of operations: quad, shadow, glyphs, text, picture, vector,
triangles, clip push/pop, layer push/pop and the marker of a platform view, which
draws nothing. A layer is a group drawn as one: faded (`opacity`), at another size around a
point (a popover growing into place), turned around a point (`rotate`, below) or mixed with what
the layer around it holds so far (`BlendMode`). `scene.text(layout, x, y)` writes a shaped layout as one
glyphs operation per run, plus quads for underline and strikethrough; only a layout of a
platform's own kind (Android before version 12) becomes a text operation.

Operations are not objects. Elements write them with `scene.quad(...)`, `scene.text(...)` and
so on into arrays the scene keeps from frame to frame: a byte per
operation for its kind, floats for geometry, ints for colours, and an object array for what is
not a number (glyph runs, paths, images, gradients). A cached view keeps its part of the
scene in the same form, moves it in place and appends it with four array copies. A renderer
implements `SceneVisitor` and gets each operation as plain numbers from `Scene.replay`, which
allocates nothing. `DrawOp` is the same set as objects, for tests and tools (`Scene.ops`).
Adding a primitive means adding it to `Scene`, `SceneVisitor`, `DrawOp` and both renderers;
the GPU renderer below is such a third renderer, which gets text as glyph ids and positions and
turns glyphs into pixels itself, without touching elements or layout.

A glyphs operation keeps two points: the corner of the text it belongs to, which elements put
on a device pixel, and the offset of the run from it. A renderer gets their sum. They are kept
apart because a baseline can lie exactly half a device pixel below the corner (15 px at a scale
of 1.5), where the last bit of the sum decides which row the glyphs are rounded to. A cached
view that moves has to arrive at the same bits as one painted in the new place, and it can
promise that for a coordinate on a pixel only.

### What stands still around what moves

A canvas that moves by itself makes a frame of the whole window each time. The view caches keep
that cheap up to the scene; what draws the scene still went through all of it. `SceneParts`
(commonMain) compares each scene with the one before and finds the operations at its start and
at its end that stay the same from frame to frame: the front and the back, around the middle
that changes. It is not told by the views, so what it takes for unchanged is unchanged whatever
painted it; triangles, whose arrays are filled again in place, count as such by their edition. The parts
are cut outside of any opacity layer, and the clips open at a cut are closed before it and
opened again after it, so that each part can be drawn into something of its own.

`AndroidSceneRenderer.renderWindow` keeps the front and the back in a `RenderNode` with a
compositing layer each, a picture on the GPU that the system lays over the window without
drawing what is in it again, and records the middle alone. A part must hold some ten lines of
text to be worth a picture as large as the window, and must have stood still for three frames,
more each time it turned out not to; frames more than 150 ms apart (a blinking caret) are drawn
as before. The pictures go when the window is no longer shown.

In a page that scrolls there is no front and no back to speak of: everything is somewhere else
in each frame, and on a phone half of the main thread's work was to hand the system the same
cards, texts and shadows again a few pixels further up. So the middle has pieces (`ScenePieces`):
operations are lined up with those of the frame before, from the start and from the end, and
neighbours that all moved by the same are a piece, if they close the clips and layers they open.
A `PieceDrawer` records a piece when it is new and moves the record after that; Android's has a
`RenderNode` without a layer for each, so nothing is kept but the operations. A piece stays as it
is while all of it goes on moving together. Where something within it changes, it is given up,
and the stretches on either side become pieces of their own, so that beside a scene that moves
24 times a second in a page scrolled at 120 the pieces soon end where the scene begins. In the
weather, some 360 of 390 operations of most frames of a scroll come out of records. Android 11
and earlier go without: their texts are drawn as `StaticLayout`s, which leave out lines beside
the clip while they are recorded.

### How often the screen refreshes

`PaintScope.nextFrame(afterMillis)` leaves out frames, but the screen does not know: Android
has a view as large as the window refresh 60 times a second or as fast as the screen can,
depending on the phone, however seldom it draws. So the window says after each frame how far apart the next ones come (`paceNanos`):
the shortest time a canvas asks for, and 0 as soon as anything else moves or changed.
`KpuiView` makes a rate of that (`steadyFrameRate`) and hands it to
`View.setRequestedFrameRate` (Android 15 and later), as a video player does with its film's.
Only rates that go evenly into 60 are asked for, 30 and 20 above all; 24 would need a faster
screen than 60 Hz to look even, and is left to the system. Android drops the wish a tenth of a
second after the last frame that had it, so an animation that begins without a touch may run
that long at the lower rate; a touch makes the screen fast at once.

Some phones pass over a view's wish (Samsung's One UI 9 does). So a view that fills its window
and holds no Android view asks a second way (`CalmScreen`, Android 12 and later): once only slow
canvases have moved for a second, the window's `preferredRefreshRate` becomes the slowest rate
from 30 Hz up that shows each of their pictures equally long and that the screen reaches without
going dark: 30 Hz for 30 pictures a second, 48 Hz for 24. The system takes that literally, so the
wish goes as soon as a finger comes down, a second frame in a row is drawn for something else, or
the window loses the focus. An app that sets a rate for its window itself keeps it. While the
screen really is that slow, a canvas is woken half a refresh before its time, not the usual 4 ms:
with those a phone on its battery drew one picture in nine too few, since a timer that comes too
late for a refresh waits 33 ms for the next.

### Fewer frames to save power

On the desktop an app can ask for the opposite: `Window.maxFrameRate` is the most frames a
second the window draws while something in it keeps moving, 0 for as many as the screen shows.
The editor sets 30 while the system's power profile is "power saver", as its settings say: a
text that scrolls at 120 frames a second costs four times the frames of one at 30, and each
costs the CPU and the GPU work.

What is limited are frames that follow one another. The window keeps when the next one may
start (`frameDueNanos`), a step of `1 / maxFrameRate` after the last; a frame that comes within
a step of its time keeps the steps, so that a timer which fires a millisecond late does not
slow the rate, and one that comes later starts them anew. So the first frame after a pause is
never held back. Nor is the frame after a key, typed text, or a button pressed or let go
(`showAtOnce`): what the user does shows as soon as without a limit, also in the middle of an
animation. Moving the pointer, the wheel and a key that is held do not count as that.

The window cannot hold a frame back itself, since it is the host that draws. A host asks
`Window.frameWaitNanos()` when it is about to draw for a request and waits that long: the AWT
window with a Swing timer (`HeldFrames`, which lets a frame through at once when input ended
the wait), the SDL window in its loop (`SdlWindow.drawIfWanted`). The frames a host draws for
its own reasons, a window that is resized or uncovered, are not held. Android and the browser
draw in the screen's own step and do not follow the limit.

### 3D in a canvas (roadmap K16)

`PaintScope.scene3d(camera, lighting) { mesh(m, transform) }` draws meshes without a 3D API,
so that every renderer can: common code (`Scene3D.kt`, `Mesh.kt`) does the 3D work, and the
scene gets 2D triangles. Per frame it moves each mesh's vertices into the camera's view, drops
triangles that face away or lie beyond the far plane, and lights only the vertices the rest
use, there (Lambert per vertex: a sun, ambient light, point lights fading with distance, then
fog by distance). About half of a closed mesh's vertices sit only on faces turned away. It
then cuts the triangles that cross the near plane into one or two, sorts all of them back to
front by the depth of their middles, projects them and writes one `Scene.triangles`
operation, clipped to the canvas. The sort is by radix over a key of the layer and the depth
cut to 16 bits, three passes, or two over longer digits from 1,024 triangles on; it keeps the
order of triangles at the same depth. Every
array is kept in the `ElementState` of what holds the canvas (its parent, or the view whose
root it is), so a steady scene allocates nothing.
5000 triangles cost about 0.2 ms on the desktop and 0.9 ms on a phone (the `scene3d`
benchmark).

Most of that is the light, and most of a scene stands still from one frame to the next: the
house while the person in it moves. So each call of `mesh`, `ground` and `softShadow` keeps
what it added (its vertices moved and lit, its triangles kept and cut, by their place in the
frame's arrays), keyed by its place among the frame's calls, the mesh (by identity and an
edition that every change of shape or colour moves on), the transform's sixteen numbers and
its other arguments. A frame whose camera and light work out to the same numbers as the last
one's copies a call that matches instead of working it out again; any other frame drops all
that was kept. The lamps are no part of the frame's numbers but of each call's: only those
that reach the ball around the mesh, which are also the only ones its vertices are lit by.
So a fire that flickers has the few things about it lit again and not the whole scene. The
shadow a mesh casts is kept as a call of its own (`castShadow`): no lamp changes it, and a
scene can cast it with a simpler mesh, or in coarser steps, than the mesh it belongs to. The
same ball (`Mesh.measure`, found once per shape) tells whether any of a mesh can be on the
canvas at all; one that cannot is skipped before its vertices are moved. A call is kept only
once it came twice the same, or at once if it rested before it changed, so a mesh that moves every
frame costs no copying. In the weather's scene this halved the 3D part of a frame while the person
moves (about 175 µs to 87 µs on the laptop); leaving the sort out where the renderer has a
depth buffer would have saved a tenth, and on the GPU only. On Android's runtime, `coerceIn` and the private functions of a companion object
are calls, so the per-vertex loops clamp by hand and use functions at the top of the file.

Projecting, sorting and writing depend on every triangle, but what stood still comes out of
them as it did before. So from the third frame on that copies the same calls, the scene has
the sorted triangles of all of those as they were written, with their sort keys. It projects
and sorts the triangles of the other calls alone, finds the place of each among the kept ones
and copies the stretches between them (`merge`). That gives, bit for bit, what sorting all of
them gives, which holds only while the frame spans the same distances, as the keys and the
depths are relative to those: a figure that comes nearer than everything else is sorted with
the rest as before. A frame of the weather's person at the desk, 320 of 13,300 triangles in
motion, paints in less than half the time (0.72 ms to 0.29 ms on the JVM).

What counts to the still ones is dear to change, as that sorts all of the scene once: a mesh that
moved is put in with the moving ones for its next 40 frames, though it is copied, and only then
joins them. Somebody who breathes moves in some frames and not in others, and would have the
room sorted anew each time.

For that is how a figure from a file moves (`ModelPose.updateFor`): a pose of which nothing would
move by a quarter of a pixel of the screen since it was last worked out is left as it was. Its
meshes are then the ones of the frame before, and are copied. Whether something would move is asked
of the bones, not of the vertices: a bone's old and new matrix say how far the middle of the ball
around what it holds goes (`ModelGrips`) and how much further its rim may, and a vertex
between bones goes no further than the one that takes it furthest. The difference is always to what
is on the screen, so slow movements add up instead of being lost. Of the frames of a sleeper in the
weather's bedroom nineteen of twenty have nothing to do.

Copying the kept ones was then half of what such a frame cost, and the renderer took them all
in once more. But what is drawn before the first triangle that moves, and after the last one,
is the same in every frame. So the two ends of each row (`TriangleRow`: the ground, the
shadows, the rest) go to the scene as operations of their own, out of arrays that stay as they
are, and only what is between them is written again. Where the moving part begins changes with
every step of a figure; an end gives way to it with a little to spare and takes back what stayed
free after some seconds, so that its arrays are filled again a few times and then not any more
(`StillTriangles.lengthOf`). Such an operation carries an edition (`SceneVisitor.triangles`),
which says that the same arrays hold what they did: Android's renderer records them once, in a
render node, and `SceneParts` counts them to what stands still around the moving part of a
window. What does move carries an edition too, another one in each frame of the scene: in a page
that scrolls at 120 frames a second the window draws a scene that moves 24 times a second five
times over, only elsewhere, and Android's renderer records its triangles when they come again.
A canvas is as large in all of those frames, to the last digit (`Canvas.paint`): the edges of its
box are put on pixels one by one, so that their distance differs by a rounding error from place to
place, and a scene on a canvas of another size is worked out anew from the start. A window with a
depth buffer gets one operation as before, since depths are compared
within one, and so does a scene with pictures or finishes. In the weather's office, 7,600 of
32,000 triangles are written in a frame, and its 3D takes 0.28 ms instead of 0.62. What stands
still between two things that move lies apart too, the train's carriage between the town and the
verge: a run of 256 triangles or more into which nothing came in two frames
(`TriangleRow.liesApart`), at most four of them, as each is an operation.

The triangles operation keeps those arrays rather than copies, which is safe because only a
new paint of the same canvas changes them.

Sorting whole triangles instead of a depth buffer is what makes it fit every renderer, and
it is right for scenes of a few thousand triangles whose parts do not cut through each other.
Two things it cannot sort are handled by layers: a floor (`ground`) and what lies flat on it
(`softShadow`) go under everything else, and a decal such as a window on a wall goes in a layer
above it. What neither helps with, a model from a file whose parts lie close together, asks for
`mendOverlaps` (`OverlapOrder`, after the sort and before the writing). It fills each layer's
triangles into a grid of at most 80,000 points, which holds the nearest triangle at each point
and the one drawn last. Where the two differ, the nearest gets a place right after the other,
between the sorted ones; only the points under what was moved are looked at again, for at most
seven more rounds, and in each the step behind the other is half as long, so that what moved
first stays over what moves later behind the same one. Of two triangles that each ask to be
over the other, which cut through each other or need a third to go between, the one that is
nearer in more points has it. The points of a row lie a golden section further across than those
of the row above: a thin upright gap, which a square grid misses as a whole, meets some of
them (that alone took the wrong part of a bottle's picture from 0.29 % to 0.18 %). A scene that
mends is sorted whole every frame, as what stood still may have to go elsewhere (no `merge`), and a
host whose renderer has a depth buffer (`WindowHost.hasDepthBuffer`) skips all of it.
Triangles are drawn without anti-aliasing, so that the triangles of a mesh meet
without seams: Skia and Android with `drawVertices`, the GPU renderer with a pipeline of its
own (below). For the GPU renderer the triangles also carry their depths (below).

That leaves steps along every slanted outline, which `smoothEdges` hides. After a mesh's
triangles, `addBand` goes over its edges (`Mesh.edges()`, the ones the soft shadows' rims use)
and takes those between a triangle that shows and one that does not, or with nothing on the
other side: the outline as the camera sees it. Along each it adds two triangles, a pixel of the
screen wide (so `begin` knows the window's scale), whose outer corners have the inner ones'
colour, picture and finish and no opacity. They are ordinary triangles of the scene from there
on, so kept calls, the sort and every renderer take them as they are. They sort at the distance
of the triangle they lie along and not at their own, which would bring the rim of a bottle's
neck out in front of its cap, and `mendOverlaps` leaves them where they are. An edge of a
triangle cut at the near plane gets none. The band lies outside the mesh and not half on it,
which makes the mesh half a pixel larger all round: pulling the outline in by as much would open
a light seam wherever two meshes touch. Two thirds of the triangles of the train's town were
bands, nearly all along walls and roofs that run with the canvas' rows and columns and have no
steps to hide. So such an edge gets none while its mesh is four pixels or more further in each
frame (`isSwift`), unless the mesh is thin there, and gets it back in the frame in which it stops.

The depth of a corner is one over its distance, which is what changes evenly across a
triangle on the screen, scaled between the nearest and the furthest vertex of the frame, and
each level of the sort has a band of depths of its own, the highest level nearest, with a gap
between bands: a decal in a higher layer stays over the wall it lies on, as in the sort.
`Scene.triangles` keeps them as a third array (`depths`); renderers without a depth buffer
never look at them. The shadows cast lie flat in their layer and get none.

`mesh(m, t, tint = c)` multiplies the mesh's colours by `c` where its vertices are lit, so a thing
that fades is one mesh. The tint is part of what tells whether a call can be copied from the last
frame: a mesh that fades is worked out again, its shadow is not.

A mesh that casts a shadow (`mesh(m, t, castsShadow = true)`, its look in
`Lighting.shadows`) goes through the same steps a second time, but each of its points first
slides along the sunlight onto the ground plane, and the result is coloured with the shadows'
colour, not lit. Laid flat, the faces turned to the sun face up and the others down, so the
camera's back-face test keeps one set, which for a closed mesh without dents covers its
outline once. Where outlines still overlap (a dented mesh, two shadows that meet) the overlap
must not be darker, so the shadows are drawn opaque inside a layer that has the shadows'
opacity: the scene gets three triangle operations, the ground (and lower layers), the
shadows between `pushLayer` and `popLayer`, and the rest. The sort makes room for them with
a level between the ground's and the soft shadows', layers being odd levels. Fog fades a
shadow's colour towards the fog's, so that through the layer it fades with the ground under
it. In the `scene3d` benchmark the ring's shadows cost the paint 0.1 ms more on the desktop;
the layer costs Skia's raster replay more than that. A renderer makes a picture off screen for
the layer, as large as the clip lets it be, so the scene is clipped to where the shadows lie
first: a fifth of a phone's window for an island's instead of all of it.

Their rims are soft without blurring anything (`CastShadows.softness`). A mesh's edges,
between triangles and welded across sharp corners where each face has vertices of its own,
are found once per shape (`Mesh.edges`, kept until the mesh changes). Per frame the faces
turned to the sun are marked, and each edge between such a face and one turned away is a
piece of the outline the sun sees, laid on the ground like the shadow. Along it goes a band
from opaque to clear, outwards, as wide as `softness` times the height of its ends, so a rim
is sharp where a thing touches the ground; where the outline turns outwards a fan joins two
bands. The bands go into the shadows' layer with the rest: over a shadow they change
nothing, beyond it they fade. A blurred layer would do the same in every renderer at a
higher cost, and none has one. The rims of the ring in the benchmark add 0.1 ms to the
paint.

### Models from files (roadmap K17)

`Model3D.gltf(bytes)` reads what 3D tools write, glTF 2.0 as `.glb` or as `.gltf` with its
buffers (`Gltf.kt`, in common code and without a dependency: the format is JSON plus arrays of
numbers). What it keeps is small (`Model3D.kt`): the nodes in an order that has every parent
before its children, each with its place at rest as translation, rotation and scale; per node
the meshes it shows, one per material, in K16's form with the material's colour times the
vertex's own in every vertex; skins; and animations as channels of key times and values.
Colours are moved from glTF's linear light to sRGB once, when the file is read. A material
that is unlit or glows is drawn in its own colour (`lit = false`). Back faces are added only
to an open mesh whose material says it has two sides: Blender marks every material so unless
told otherwise, and doubling a closed figure would double its cost and spoil its shadow.

A `ModelPose` is one figure made from a model, and several can share one. Its numbers are ten
per node (translation, a rotation as a quaternion, scale) plus the morph weights:
`rest()` copies the file's, `animate(animation, seconds, loop, weight)` samples the channels
into them, and a `weight` below one goes part of the way from what the pose held, which
blends two animations and lays one that moves few bones (a wave) over one that moves all (a
walk). Nothing else happens until the pose is drawn or asked: then, if a number changed, the
nodes' matrices are worked out down the tree, and every mesh with a skin or morph targets is
shaped again into a mesh of the pose's own, on the CPU (targets first, then the bones of each
vertex from a palette of joint matrix times inverse bind matrix, normals by the same
matrix and brought back to length). A file lists a vertex's bones in fours, as many as it needs;
the reader leaves out those that hold it by nothing, so a mesh costs what its busiest vertex does. That is the only way every renderer can draw it, and for
figures of a few thousand vertices it is cheap: the gallery's (760 vertices, 13 bones) costs
about half a millisecond a frame on the desktop with its light and shadow. The shaped mesh says `moved()`, which moves its
edition on for K16's cache but keeps its edges, since bending moves none and finding them
allocates. A pose in the same numbers as last frame shapes nothing, so its calls are copied
by the cache like any standing mesh's.

`Scene3DScope.model(pose, transform)` is then a `mesh` call per part, with the node's matrix
after the caller's (a skinned part takes only the caller's: its bones place it). The reader
checks what it reads (lengths, indices within their arrays, counts that fit the file) and
says what is wrong in a `ModelFormatException`; a model comes from an artist, a download or a
user's folder.

A file's cameras and lights hang on nodes like its meshes, so a pose says where they are:
`pose.camera(camera, placed)` is an ordinary `Camera` made from the node's matrix, and
`pose.lighting(base, placed)` an ordinary `Lighting`; the scene knows nothing of files. The
numbers of the lights are the difficult part. glTF has them in lux and candela, physically right
and without an upper end, and expects an exposure from whoever shows them. `Model3D` finds one
while the model is made: what each light gives at the middle of the model at rest is worked
out, and white is where they are together. Shown brightness goes with about the root of the
light, so a lamp's falls with the distance and not its square, which is close to how a
`PointLight` fades when its range is six times the distance at which the lamp alone is white.
Of several suns the strongest is the scene's; the others are lamps a thousand sizes away.
With spots the middle says little, for their cones may all miss it and light a place each. White
is then the brightest of the middle and of where each spot's line leaves the model's box, which
for a lamp over a stage is the floor.

A `SpotLight` is a lamp whose light is multiplied by its share of the cone: with the cosine `c`
between its direction and the ray, `clamp(c * s + t + 1, 0, 1)`, where `s` and `t` make that 1 where
the soft rim begins and 0 where it ends. Both are 0 for a lamp that shines all around, so no
renderer asks which it is. glTF squares that share, in linear light; what is multiplied here is
shown brightness, about the root of it, so it is not squared. A mesh wholly outside the cone does
not count the lamp among those that reach it.

A material's picture (its base colour texture) is used twice. While the file is read it is
looked up once per vertex, where the vertex's coordinates point (after the sampler's wrapping
and `KHR_texture_transform`), in linear light, and multiplied into the vertex's colour with the
material's and the vertex's own. glTF cuts a mesh along the seams of its coordinates, so a
vertex has one place in the picture and the lookup is exact at
every corner; between corners the renderers interpolate as they do any colour. The picture's
bytes go through `decodeImage`, and `imagePixels` hands the colours back from what each
platform keeps (a Skia image, a `Bitmap`, premultiplied bytes); tests pass a decoder of their
own, since the common tests also run where nothing decodes.

For a sheet of colour fields that is all there is to see. The reader compares the picture with
what the corners say at the middle of every triangle and its sides (`finer`), and where they
differ the mesh carries the picture as well (its `picture`, internal: a `TrianglePicture`, each
vertex's place in it and its colour without it). `scene3d` then works out a second colour per
vertex, the light without the picture's colour, and hands the scene both, with the picture and
the places per triangle (`Scene.triangles` with `TrianglePictures`). Skia and Android draw runs of
triangles with the same picture with one `drawVertices` that multiplies the two, the GPU
renderers with a pipeline of its own (below); a renderer that does not know pictures overrides
nothing and draws the first colours, a blurred likeness. The kept calls and the kept order hold for pictures as for the
rest, and a scene without any pays for none of it. Three things follow from drawing it in 2D.
`drawVertices` lays a picture on evenly across a triangle, without the perspective, so a mesh's
large triangles are cut until no side is longer than a sixth of the mesh (`Pieces`; both
triangles at a side cut it at the same vertex, so that no gap opens), except where bones or
morph targets hold the mesh. Light above white cannot brighten a picture, since a vertex colour
ends at 1. And fog tints a picture with its colour rather than covering it. What the material makes of
the picture's alpha (nothing, a cutoff, blending) is settled in the pixels once.

`Mesh.picture(image, width, height)` puts any image on a rectangle the same way, cut into 4 by 4
squares for the perspective's sake. Nothing reads the image's pixels there, so where no picture
can be drawn on triangles (Android before 10) it is one colour, which the caller names.

### Finishes: light at each pixel (roadmap K17)

A highlight is smaller than a triangle, and what metal shows is a picture of what is around it,
so neither can be blended from corner to corner. A mesh that is shiny, uneven or glows in parts
has a `Finish` (`Finish.kt`; `Gltf.kt` makes one of a material that is not matt), and for its
triangles `scene3d` hands the scene, beside the two colours above, what a renderer needs to light
them itself (`TrianglePictures`): where each corner is and the way it faces, as the camera sees
them, its colour without light, and once per operation the light (`FinishLight`, 16 rows of four
floats, ready for a shader). All of it is kept, copied and sorted with the triangles. A renderer
that does not look at it draws the colours lit at the vertices, which are always there; an even
glow is in them.

Skia has no shader for a triangle, only `drawVertices` with one colour and one place in a picture
per corner. `FinishShader.kt` holds a program in its shading language that makes do with the
place: each triangle gets a cell of a grid, so the place says which triangle a pixel is in and,
by its share of the corners, where. What the program needs to know about the corners it reads
from a picture of half floats, eleven texels a triangle (`FinishCorners`), written anew when the
triangles are. Knowing the corners in space it blends them with their distances, so the pictures
of a finish lie on a large triangle in perspective, which a plain picture does not. The desktop
(`SkiaTriangles`) and Android from 13 (`RuntimeShader`, on hardware canvases) run the same
program. Triangles are drawn from back to front, so meshes with different finishes take turns; what
differs between finishes without pictures is in the corners' picture too, and all of them are
one draw call.

The light is that of glTF's materials (GGX, Smith, Schlick) with one compromise: `scene3d` lights
colours as they are shown, not as linear light, and a mesh must not change its brightness when it
gets a finish. So the matt part keeps that sum, and shine, reflection and glow are added in
linear light, with a square and a root for the curve. What a surface mirrors is not the scene but
three colours (`Surroundings`), blended the wider the rougher it is; the way the picture of a
normal map lies on a triangle is worked out from its places, so files need no tangents.

### Animated pictures (roadmap K17)

`AnimatedImage.gif(bytes)` reads an animated GIF in common code (`AnimatedImage.kt`), so that a
file plays the same everywhere: Skia and Android have decoders for it, the native desktop and
the browser's renderers have none that give frames. Reading finds the frames and their times
and checks the file; a frame's pixels are worked out when it is first shown, on top of the
frame before it as the format wants (a frame is often only the rectangle that changed), and
handed to the platform once as an `Image` (`imageOfPixels`). That picture is kept and shown
every time the frame comes round. One picture per frame, for good, is a rule and not only a
saving: the GPU renderers keep each `Image` they were given in their atlas, so a new one per
frame would fill it. It is also why a file's pixels are limited (`AnimatedImage.MAX_BYTES`,
past which every second, third... frame is left out and the others shown longer).

`img(animation)` is an `AnimatedImg`. It keeps the time it started in its `ElementState`, shows
`frameAt` of the time since, and asks the window for a frame when that frame's time is up
(`requestFrameAfter`), so between two frames of a slow animation nothing is drawn at all; one
that has played as often as its file says asks for nothing more.

A picture by request plays when its element says so: `img(request) { play() }`. The request's
still picture (its first frame, decoded at the size of the box) comes first, then
`ImageRequest.loadAnimation` reads the file for its frames; `FileImage` and `ContentImage` look at
its first bytes before, so that a photo of several megabytes is not read twice. `ImageLoader`
runs both in one queue but keeps them apart: a picture stays until `maxBytes` pushes it out
(never while a window shows it), an animation as long as an element shows it, since its frames can take as much as all the kept
pictures together and would push out a whole grid of them. Playing is asked for, not assumed,
because the same request serves a grid's cell, where twenty moving pictures would be a
nuisance and a cost, and the viewer.

An animated WebP (`AnimatedImage.webp`, `AnimatedWebp.kt`) goes the same way with one step
handed to the platform. Its container is read in common code: the canvas, the loop count, and
per frame (`ANMF`) its rectangle, its time, whether it is blended over the picture before or
replaces it, and whether its rectangle is cleared after it. A frame's pixels are a WebP image of
their own, VP8 (lossy, with an `ALPH` chunk for alpha) or VP8L (lossless); each frame is wrapped
as a still file and decoded by `decodeStillPixels`: Skia or Android where there is one of them,
else kpui's own reader (`Webp.kt`, with `WebpLossy.kt` and `WebpLossless.kt` for the two codecs),
which also stands behind `decodeImage` there. Its arithmetic is libwebp's to the bit, so
`WebpTest` holds a sum over the pixels against that of libwebp's decoder. The frames are composed premultiplied, since soft
edges blend: an `imageOfPixels` that wants straight colours (Android's) works them back. All
readers sit behind `AnimationFrames`, which is all `AnimatedImage` needs.

An animated PNG (`AnimatedImage.png`, `AnimatedPng.kt`) is read the same way: a frame (`fcTL`
and the `IDAT` or `fdAT` chunks after it) is a PNG without its header, so it gets the file's
header with its own size, the palette and the colour space, and goes to `decodeStillPixels`.
Every platform decodes PNG, so this one plays in the browser and on the native desktop too.
What the two formats share, laying one decoded rectangle over the last and clearing it or taking
it back afterwards, is in `LaidFrames`.

A Lottie file (`Lottie.kt`) is vectors, not frames, so it is drawn anew in every frame it
moves. `Lottie.parse` reads the JSON (the small reader glTF uses) into layers, shape items and
properties, each fixed or a list of keyframes. Painting a frame evaluates every property at
that frame (CSS's `cubic-bezier` for the easing, a position along its curve by length), and
works the shapes out as cubic curves already in the box's pixels: Lottie's groups, parents and
precompositions are transforms that the scene does not have. The order of a shape layer's items
is the format's own: a fill or stroke paints the shapes listed above it, a trim cuts them (also
those in groups above, which their own paints then draw cut), a repeater makes copies of all
above it; the first item and the first layer are on top. Each paint becomes one `vector` call,
or one `path` call where it has a gradient or is cut.

`Scene.path` fills a path with a `PathPaint`: a colour or a gradient placed anywhere across it,
and a list of clips, each "inside any of these shapes" or "outside all of those", all of which
must let a point through. Lottie's masks (added, subtracted, intersected, one after the other)
and mattes (a layer's shapes, or their inverse) come down to such a list, so there is no stack
of clips to push and pop, and an operation can be moved or left out by itself. Skia and Android
clip and shade natively and keep the native objects with the paint; the GPU renderer multiplies
the masks of the path and its clips on the CPU as the atlas makes the tile (`MaskPainter`), and
puts a gradient into the tile's colours. Strokes stay out of it: `strokeOutline` turns one with
dashes, flat or square ends, mitred or bevelled corners, a gradient or a clip into a path to fill.

A path can have a soft edge (`Path.blurred`), like its fill rule a property of the path, so it
holds wherever the path is drawn: filled, stroked, or as a shape or hole of a clip. Skia and
Android blur the fill with a mask filter; neither has a soft clip, so there one is worked out in
a layer the size of the path (`softClip`). The GPU renderer blurs the mask on the CPU before it
goes into the atlas (`MaskBlur`, which text shadows use too): the shaders know nothing of it. Its
price is a new tile whenever the path changes or moves by a part of a pixel.

What no path can cut (an image, a font's letters) and what has to be cut as a whole is drawn
into a layer, and a second layer with `BlendMode.Mask` over it keeps of it what that one covers.
A matte that is more in one place than in another cannot be paths either: an image, a font's
letters, a gradient, a layer with a shadow or a matte of its own. It is drawn as it is into that
second layer, which `BlendMode` has four of: by opacity or by brightness, and each the other way
round (`Cut`, `CutByBrightness`). Mattes of plain shapes stay paths, which are sharper and need no
layer. The brightness is that of the finished layer, so shapes over each other count as they look.

Merged paths (`PathMerge.kt`) are worked out on the outlines, not left to a renderer's path
operations, because a stroke, a trim or a matte below them needs the merged outline, and because
FreeType and the browser's rasteriser have none. The curves are cut into straight pieces on a
grid of whole numbers, where on which side of a line a point lies is exact, and the pieces where
they meet; one stays if the result's inside is on one side of it and not on the other, which
counting the lines on the way out of it tells for each shape. Every piece knows its part of its
curve, so what comes out are curves again, and as few as went in. Two circles take about 0.1 ms on the
desktop. A fill's rule is the path's own (`Path.evenOdd`), which each renderer passes on.

A layer with a blend mode is a scene layer with that mode, and its composition is a layer around
all of its own, so a mode mixes within the animation or the precomposition it is in, as in After
Effects, and never with the page below. Files without a blend mode have neither.

The effects that change colours (`LottieEffect`: Fill, Tint, Tritone) are worked out on the
colours of the paints before they reach the scene, also those of a precomposition's layers, so no
renderer knows of them.

Blurs, shadows and a mask's feather come down to soft paths as well: no renderer reads a finished
picture back to blur it. Every shape under a Gaussian Blur gets a softer edge, a Drop Shadow is
the layer's shapes drawn first in one colour, moved and softer, in a layer with the shadow's
opacity, and a feathered mask is a soft clip. For one shape that is the blur of the picture; for
several it is so close to it that `LottieSkottieTest` finds no pixel far off. The one place where it
does show is a feathered mask over shapes that lie on each other: cut one by one, the lower would
shine through along the edge. So those are drawn into a layer that is cut as a whole, as is an
image or a font's text under any mask. A blur is measured where After Effects measures it: for
shapes and text on the stage, for everything else in the layer's own coordinates.

An image under effects is a changed copy of itself (`LottiePicture.kt`), worked out from its pixels
in common code, so again no renderer knows of it: other colours, blurred, or for a shadow its
shape in one colour. A blur leaves nothing fine, so the copy has one and a half to three pixels to
the blur's sigma (from one on where that would be very many) and is drawn larger, which keeps the
cost the same however wide the blur is. It is worked out from the image at that size, halved as
often as it takes, and those sizes are kept: a blur that moves does not read the large image again.
Its width is rounded to steps of two to three hundredths, so one that moves in a loop comes back to
the same copies, of which the image keeps a million pixels (`KEPT_PIXELS`). What a new copy costs
counts against what a picture may cost (`MAX_WORK`).

A Gaussian Blur can go level or upright only, which no soft path does. All blurs a layer is under
are one Gaussian, so the painter keeps them as that (`Softness`): as wide as it is to all sides, and
along one line (`Smear`) as much wider as it is there. Without a smear everything is as above. With
one, an image's copy is blurred more one way than the other, and a shape becomes a picture too
(`LottieSmear.kt`): how much of each cell its path and its own masks cover, filled in common code
in rows that run along the smear, then blurred. Cells are long where the smear leaves nothing fine
and a pixel high across it, so a shape as large as the stage takes one to a few milliseconds on the
desktop. A smear that is aslant is worked out as if it were not and drawn in a turned layer, a
gradient is cut by the smeared shape, and what lies outside the smear, a matte say, cuts the picture
in a layer as it cuts an image. The picture is kept with the shape's paint while that rests.

Layer styles (`LottieStyle`) are made of what the layer shows with its effects, each of the layer
alone and not of the other styles, in the page's lengths. A drop shadow and an outer glow are the
layer in one colour beneath it, as the effect's shadow is. A stroke is that too, not blurred but
grown: `Softness.grows` says by how much, and everything the layer holds grows by it on its own, a
path by the outline of a stroke as wide on each side, a mask and the box of a composition with it, a
hole the other way, an image by the distance of each pixel to the nearest covered one, a font's
letters as copies in rings around their place. The spread of a shadow grows it as well before the
rest of its size blurs it, as in Photoshop; Skottie makes the blur steeper instead. A shadow or a
glow inside a layer is its colour everywhere, in a layer of the scene that is cut by the blurred
layer and then by the layer itself.

What a frame has in common with the one before is not worked out again either. `LottieRests` knows
from the keyframes when nothing in a layer's shapes changes, and as long as that lasts and the layer
is turned, sized and coloured as before, its paths are the ones already made, drawn somewhere else
if the layer moved. Renderers keep what they make of a path, so they save work too. Clips lie where
they are: under a mask or a matte the paths are kept only while the layer stands still, and so are
the clips a layer's own masks come to. **Whoever adds a property that decides how a shape or a mask
looks adds it to `LottieTimes` too**; `LottieKeptTest` compares every frame of the samples with a
freshly read file's.

A text layer (`LottieText.kt`) is worked out in two steps. Where its letters stand without any
animator is kept with the text; for a frame each animator says how much it takes hold of each
letter, by its selector, and the letters get a transform and colours of their own from that. A
letter whose shape is in the file is then a path like all others, so masks and mattes cut it and
text can be a matte itself; letters of the same paint that follow each other are one path. A
layer's text can stand along the path of one of its masks (`LottieTextPath`): how far a letter's
middle is from the start of the text is how far it is along the path, which is measured once a
frame, and the transform there comes before the animators' own. One
that is not in the file is laid out by the window's text system, at its own size and not at the
one the user reads at (`TextLayoutCache.layoutAtOwnSize`), and turned by a layer.

`lottie(animation)` is a `LottiePlayer` that keeps its start time as `AnimatedImg` does and
asks for the file's next frame as `PaintScope.nextFrame(afterMillis)` does, so a
30-frames-a-second animation costs 30 frames a second on a screen of any rate. A frame of the
test files costs 10 to 40 µs on the desktop's JVM.
`LottieSkottieTest` holds kpui's frames against Skia's Skottie, pixel by pixel.

## The GPU renderer (roadmap M5)

Two modules. `kpui-gpu` holds what a GPU renderer does before it talks to a graphics API: none
of it needs one, so it is common code, tested on any machine. `kpui-wgpu` draws what it makes
with WebGPU.

![Scene into SceneBatcher into GpuFrame, drawn by WgpuRenderer or, in the tests, CpuRenderer; the batcher fills a GlyphAtlas and an ImageStore](images/diagrams/gpu-renderer.svg)

<details>
<summary>The same as text</summary>

```
Scene ─► SceneBatcher ─► GpuFrame: commands + instance buffers ─► WgpuRenderer (kpui-wgpu)
              │                                                └─► CpuRenderer (tests)
              ├─► GlyphAtlas ◄─ GlyphRasterizer, PathRasterizer (Skia's on the desktop)
              └─► ImageStore ◄─ the pixels of an Image (skiaImageStore on the desktop)
```

</details>

The picture is drawn by `docs/diagrams/diagrams.py` (`python3 docs/diagrams/diagrams.py`);
change it there and in the text above together.

- **Instances.** Four kinds of boxes, each a fixed number of floats in device pixels, in groups of four
  as a GPU buffer of `vec4`s wants them: quads (rounded box, a border width per side, a colour
  or a gradient of up to four stops), shadows (rounded box, blur, and the box that casts it,
  where the shadow is left out), glyphs (a tile of the atlas, texel for pixel) and images
  (a rounded box, the part of the image it shows, an opacity). `QuadInstance`,
  `ShadowInstance`, `GlyphInstance` and `ImageInstance` name the offsets. A fifth kind,
  triangles (`TriangleInstance`, three corners with a colour each), is drawn as the triangle
  it is rather than as a box: the vertex shader takes the corners from the instance and the
  last three of its six vertices fall onto the first. The triangles of one scene operation
  follow each other and so become one draw call. With depths (`TriangleInstance.DEPTHS`) they
  are `DRAW_DEPTH_TRIANGLES`, and the batcher puts the operation's number where a texture
  would be, so that two such operations never share a call: each is drawn in a render pass of
  its own onto the same target, with a `depth32float` buffer cleared to the furthest and
  compared `less-equal`, so of two triangles as near the later wins, as in the sort. Breaking
  the pass costs less than giving every pipeline a depth attachment and clearing the buffer
  with a draw. WebGL 2's canvas has no depth buffer (asking for one costs every page), so
  there the triangles go into a texture of the frame's size with a 24-bit depth buffer of its
  own, cleared for each operation, and that texture is laid onto the target as a layer of
  full opacity is.
- **Triangles with a picture** are a kind of their own (`PictureTriangleInstance`: a triangle,
  whose colours are the light, and the place in the picture of each corner), so that scenes
  without pictures carry nothing more. A model whose materials have different pictures is
  several commands of one operation, which must share one depth buffer: a depth command goes
  on with the buffer of the one before when both are of the same operation
  (`GpuFrame.sharesDepth`). Within an operation, opaque triangles with depths may be drawn in
  any order, and the batcher does so once the operation has eight commands, or a model whose
  sorted triangles alternate between two pictures would be a draw call per triangle. A pixel
  where the picture shows nothing writes no depth.
- **Pictures on triangles are kept in halves.** Seen from afar, many of a picture's pixels fall
  on one of the screen's, and picking four of them flickers as the model turns. `ImageStore.sizes`
  puts the picture and its halves down to one pixel side by side into one texture, half as large
  again as the picture; the batcher picks the size for each triangle from the areas it covers in
  the picture and on the screen, which is exact, since a triangle's picture lies on it evenly.
  A picture larger than 4096 pixels a side starts at its half. The first frame pays for the
  halves: some 100 ms on the JVM for one of 2048 by 2048.
- **Triangles with a finish** (`FinishTriangleInstance`) carry their corners in space and are lit in
  the fragment shader, which is `FinishShader`'s program again in WGSL and GLSL and line for line
  `FinishPixel` on the CPU. A shader of a triangle's own needs no detour through a picture of the
  corners: what is blended is divided by the distance and multiplied by it again. The lights
  stand among the instances, behind the triangles, and each triangle knows where its own is, so
  a scene with many finishes stays one draw call and no backend has another buffer to bind. For the
  same reason the up to four pictures of a finish lie in one texture (`ImageStore.sheet`), each with
  its halves; where they do not fit into 4096 pixels a side together, they begin at half their
  size.
- **Batching.** An instance joins the last draw command of its kind and texture if nothing
  drawn after that command overlaps it: drawing it earlier changes nothing then. Where
  commands are is kept as up to eight boxes each, not one, or a heading's text would reach
  across the window and keep everything below from joining it. The gallery's 192 operations
  become 26 draw calls; the editor of the benchmarks, some 19 000 glyphs, two. Text runs,
  paths and images outside the frame or their clip are left out before anything of them is
  looked up or drawn into the atlas: the first frame of a list of 10 000 rows has 30 000 text
  runs, of which a few dozen show.
- **Clips** go with every instance (a box and its corner radii) instead of being a scissor
  per draw call, so they never end a batch, and rounded clips cost nothing extra. Nested clips
  are intersected on the CPU; a corner of the result is rounded if a clip it comes from is
  rounded there.
- **Opacity layers** need a texture of their own only if something in them overlaps something
  else in them; otherwise each instance takes the opacity, which gives the same pixels. A
  disabled button (text on a box) is a layer; two boxes side by side are not.
- **Layers at another size or turned** always have a texture: the layer's picture is drawn
  upright and laid into the frame through the inverse of its scale and rotation, with a
  filter between its four nearest pixels. Each layer's instance is four vectors: opacity,
  scale and the point it turns around; cosine and sine; and the clip that was around the
  layer with its corner radii, which cuts the picture in the frame, since inside a turned
  layer clips lie as the layer does and begin anew (`GpuFrame.layerInstance`).
- **Layers with a blend mode** read what is under them, which a pass cannot do with the texture
  it draws into. So the layer and the one around it are mixed into a third texture, which then
  takes the outer one's place (`Shaders.BLEND_FRAGMENT`, the formulas in `BlendPixel`). A window's
  own surface cannot be read at all: a blend mode counts only within another layer, and is
  `Normal` without one.
- **Glyph atlas.** Pages of 1024 × 1024, one byte per pixel, four for colour glyphs, packed
  along a skyline. A glyph is drawn at one of four positions between two pixels and in one of
  eight brightness steps of its colour: Skia corrects a mask for how light the text is, and so
  the mask depends on it. When the pages are full, the one used longest ago is emptied, unless
  it was used in the last 60 frames.
- **A text's soft shadow is a blurred glyph in the atlas.** The pipelines cannot blur, so the
  atlas does once, on the CPU: the glyph's coverage with room for the blur around it, blurred
  with a Gaussian of half the blur (weighed out exactly below a sigma of two pixels, three
  running averages above, which cost the same however wide), kept by glyph, size and blur to
  half a pixel. The batcher then draws one glyph instance per glyph in the shadow's colour.
  Neighbouring glyphs' hazes are laid over each other where Skia, which blurs the line as one
  shape, adds them up: a few steps lighter where many meet. A tile grows with the glyph and
  with three times the blur, so past 384 pixels a side the batcher falls back on
  `SceneVisitor.glyphShadow`'s copies of the sharp glyph, which do under text that large.
- **Paths are masks in the atlas**, not triangles: a `PathRasterizer` (Skia's on the desktop)
  draws a path filled or stroked, at its scale and at a quarter of a pixel, into a mask, and
  the mask is drawn like a glyph of the path's colour. A path is known by its identity and its
  `Path.revision`, which every change to it counts up, so a path that changes is drawn anew.
  Masks are on pages of their own, emptied after three frames without use rather than 60: a
  canvas that animates makes new ones in every frame, and they should not push glyphs out. A
  mask larger than a page is cut into tiles. An icon next to a label then takes a draw call of
  its own, as the two are on different pages.
- **Lines are not** (`PaintScope.line`, `Scene.line`): rain is a few hundred of them, each another
  in every frame, and so many masks to draw and upload. A level or upright line is a box with
  round corners. A slanted one is triangles: its body, and around it a rim one device pixel wide
  in which the colour fades out, so that a pixel gets as much of the colour as the line covers
  of it. One thinner than a pixel is paler by as much instead.
- **Images** are numbered by an `ImageStore`, which reads their pixels once, premultiplied;
  one draw command holds the pictures of one image. The pipeline samples bilinearly, by hand
  from four texels, and only inside the part of the image shown, as Skia's strict drawing
  does: enlarged, the edge of the part does not take colour from beyond it. Images larger
  than 8192 pixels a side, WebGPU's guaranteed limit, are left out and counted as skipped.
  What a frame no longer draws stays while such images fit into 32 MB together, then the
  longest unused goes, and its number to another image; `ImageTextures` has a renderer give up
  the texture in time.
- **`CpuRenderer`** runs the pipelines pixel by pixel with the math the shaders will have:
  signed distances for boxes and clips, Evan Wallace's error-function blur for shadows (the
  method GPUI uses, no second pass). `kpui-gpu`'s tests hold it against the Skia renderer
  for each kind of operation at the scales 1, 1.5 and 2 and for the whole gallery: on average
  within 0.3 of 255 per channel. The largest differences are at small rounded corners, where
  Skia draws an arc as a chain of straight pieces and the distance field follows the arc.

### kpui-wgpu

WebGPU through [wgpu-native](https://github.com/gfx-rs/wgpu-native) (Vulkan, Metal, D3D12
behind one C API), reached with Java's foreign function interface. The module is built with
JDK 25 and needs Java 22 or later to run; the rest of kpui stays on 17.

- **Bindings** (`Ffi.kt`) are written by hand from the `webgpu.h` of the pinned release
  (v29.0.1.1): each struct as a `CStruct`, which lays its fields out as a C compiler does, and
  each function as a method handle. The header changes between releases; moving to another
  one means comparing the structs anew. The root project downloads the release archive for the
  machine it runs on and checks it against GitHub's checksum (`fetchWgpuNative` in
  `gradle/wgpu-native.gradle.kts`), once for kpui-wgpu and kpui-native.
- **`WgpuContext`** opens the instance, an adapter and a device; errors the device reports are
  collected from a callback and thrown after each frame.
- **`WgpuRenderer`** draws a `GpuFrame` into a texture. The instances of each kind go into a
  storage buffer as they are; a draw command is one draw call of six vertices per instance,
  whose fragment shader is the CPU reference's math (`Shaders.WGSL` in `kpui-gpu`). Atlas
  pages are textures, updated where they changed; an image becomes a texture the first time a
  frame draws it, and stays one while the renderer lives. A layer is drawn into a texture of
  its own and then onto what is below it with its opacity.
- **`OffscreenTarget`** is a texture to draw into without a window, and the way back to the
  CPU for tests.

The GPU's pixels are the CPU reference's within 2 of 255 (`WgpuRendererTest`), and those are
Skia's within the thresholds above. The text-heavy benchmark scene, 19 000 glyphs at a scale of
2, takes 7.6 ms on the GPU (an integrated Intel Arc, Vulkan), batching and waiting for the GPU
included, and 119 ms with Skia's CPU rasteriser. The benchmarks replay with either
(`KPUI_RENDERER=gpu ./gradlew :benchmarks:run`): see their README for the columns and the
roadmap (M5) for the numbers.

**Windows.** `DesktopWindow` draws through a `DesktopSurface`: an AWT component that shows the
frames and takes the input. Skia's (`SkiaDesktopSurface`, Skiko's layer) is the default.
Skiko shows a frame in step with the screen and waits for that on the event thread. For a window
that nobody sees, a Wayland desktop gives no such step, and Xwayland lets a frame go after a
second; nothing says that the window is unseen. So `UnseenWindow` takes it from two frames that
waited that long: from then on frames are few and do not wait (Skiko's `renderImmediately`),
but for a rare pair that tries, until its second is quick or focus or the pointer comes. The
first of the pair says nothing: a frame waits for the one before it to be shown, not for itself.
Another module brings its own with a `DesktopSurfaceFactory`, found by `ServiceLoader` and
picked by name with `KPUI_RENDERER` (or the property `kpui.renderer`); one that cannot draw
here returns `null`, and the window draws with Skia after saying why. `kpui-wgpu`'s, `gpu`,
puts a WebGPU surface on the native window of an AWT `Canvas`, presents in step with the
display and draws on the UI thread. On Linux that is the canvas's X11 window, drawn into
through an X11 connection of the surface's own; on Windows it is the canvas's `HWND`, a child
window that AWT's toolkit thread owns, with the program's module handle as its `HINSTANCE`
(roadmap M5b). AWT does not publish the native window behind a component, so it is read from
AWT's internals (`XBaseWindow.getWindow`, `WComponentPeer.getHWnd`), which takes
`--add-opens=java.desktop/java.awt=ALL-UNNAMED` and
`--add-exports=java.desktop/sun.awt.X11=ALL-UNNAMED` on Linux,
`--add-exports=java.desktop/sun.awt.windows=ALL-UNNAMED` on Windows. The JVM warns about an
export of a package its OS lacks, so the examples' builds pass only the one of the OS they run
on. The atlas of a window and its device outlive frames; one device serves all
windows. wgpu picks the graphics API; `KPUI_WGPU_BACKEND` (`vulkan`, `dx12`, `metal`, `gl`)
restricts it to one, through wgpu-native's `WGPUInstanceExtras`, which is how D3D12 is drawn
with on a Windows machine that also has Vulkan.

**Scale on the desktop.** A surface draws at `desktopScale(component)`, which is AWT's scale
for the component's screen unless one of two things says otherwise: `KPUI_SCALE` (or
`kpui.scale`), or a Wayland compositor that leaves XWayland windows unscaled. AWT has no
Wayland backend and reports 1 there, so `WaylandOutputs.kt` asks the compositor over its
socket for each output's mode and logical size (`zxdg_output_v1`), once per process, and a
screen whose size in pixels is an output's mode takes that output's scale. Where the compositor
scales XWayland itself, XWayland's screens are as large as the logical size, match no mode,
and keep AWT's 1. When kpui's scale differs from AWT's, `DesktopWindow` divides AWT's event
positions by the difference and multiplies the sizes it gives AWT (window, input method,
accessibility) by it.

Still to come: a surface for macOS (a `CAMetalLayer`), deferred to roadmap M5b, and letting go of images a window no longer shows.

### On Kotlin/Native

`kpui-native` draws with the same renderer: `WgpuContext`, `WgpuRenderer` and
`OffscreenTarget` there are kpui-wgpu's, written against cinterop's bindings of the same header
(`wgpu.def`) instead of hand-made ones. wgpu answers requests through callbacks that take a
`WGPUStringView` by value, which Kotlin/Native callbacks cannot; small C functions in `wgpu.def`
make those requests and wait for the answers. `SdlWindow` puts a surface on the SDL window's
Wayland surface or X11 window (`WgpuWindowSurface`), shown before the first frame because a
Wayland surface takes no picture before it is a window.

On Linux machines without a usable Vulkan, OpenGL ES 3.0 draws the window (`GlesWindowSurface`). The
renderer is the browser's for WebGL 2, which is the same API: `GlRenderer` in `kpui-gpu` holds
all of it, uploads, layers, drop shadows, 3D and draw calls, and asks a `GlDevice` for each step;
`kpui-web` answers with JavaScript's calls and `kpui-native` with the functions of `gles.def`,
looked up through SDL at run time, so that nothing links libGLESv2. `openDrawnWindow` chooses for
the first window and the others follow: WebGPU, unless wgpu found only a software adapter or
OpenGL ES itself, whose storage buffers the vertex stage of Mali's drivers cannot read; then OpenGL
ES; then WebGPU in software; then the CPU. SDL has to know before it makes a window that OpenGL
will draw into it, so a first window that goes to OpenGL ES is made twice, before it is shown or
given a role; a hidden window tells beforehand what OpenGL ES is worth here. Every window has a
context of its own, made with its first frame, when its size is known, and current before each.
Without either API, with SDL's offscreen driver or with `KPUI_RENDERER=cpu` a window draws with the CPU
reference, through an SDL texture; `KPUI_RENDERER=gles` asks for OpenGL ES.

### In the browser

`kpui-web`'s `WebGpuRenderer` is the same renderer against the browser's WebGPU, whose
language WGSL the shaders already are. Its objects stay JavaScript objects (`JsAny`) reached
through small `js()` functions (`WebGpu.kt`). Kotlin/Wasm keeps arrays in the GC heap, which
JavaScript cannot see, so a frame's instances and the atlas's changed rectangles are stored
into scoped linear memory and handed to `writeBuffer`/`writeTexture` as a view of
`wasmMemory`'s buffer, one call per upload. `BrowserWindow` hosts a `Window` on a `<canvas>`:
`requestAnimationFrame` paces frames, the canvas's CSS size is the logical size and
`devicePixelRatio` the scale, and text arrives through a hidden `<textarea>` at the caret,
which carries input methods' compositions and a phone's keyboard. The textarea holds the
focused field's text around the selection (`TextMirror`): a browser gives a page no interface
to its keyboard as Android's `InputConnection` is, only a field that the keyboard reads and
edits. So the mirror writes the field's text there when it differs (never while the browser
composes, since a write restarts the input method), and reads back what the keyboard did as
the difference between the text the textarea held and the text it holds, which it does to
the field through the calls Android's keyboards use (`textInput`, `setComposition`,
`setCompositionRange`, `deleteSurroundingText`, `setImeSelection`).

A browser opens the keyboard for every tap while a text field has the page's focus, and does
not say when the user closes it. So the page watches its visible height (`SoftKeyboard`): a
keyboard that closed, or its Done in a field of one line, leaves the field, and a finger gives
the textarea the focus only by tapping the field.

A page has only the fonts it brings, so a character none of them has (an emoji a person
types, another script) falls back to the browser's own fonts (`BrowserFonts`): a face that
the browser resolves for the style, whose glyphs are grapheme clusters, measured and drawn by
a 2D canvas. Everything above the font system (runs, lines, carets) treats it as any face.

Without WebGPU it draws with WebGL 2 (`WebGlRenderer`, a `GlDevice` for `kpui-gpu`'s `GlRenderer`): the same frames, atlas uploads and
draw calls, with the shaders written again in GLSL ES 3.00 (`GlslShaders.kt`, function for
function; a change to `Shaders.WGSL` is a change there too, and `RenderersTest` holds both
against `CpuRenderer`). WebGL 2 has no storage buffers, so each kind of instance is a texture
of four floats a texel that the shaders read with `texelFetch`, and no first instance, which
comes as a uniform. Its rows count from the bottom: clip space is the same, and the shaders
turn `gl_FragCoord` around. A lost context costs every texture and program; the window keeps
running and builds them again in the first frame after the context is back. Without WebGL 2
either, it draws with the CPU reference into a 2D canvas.

## What a frame allocates

On Kotlin/Native every allocation costs more than on the JVM, and a frame that makes and drops
thousands of objects is the workload its collector is worst at (see the roadmap). So the parts
of a frame that run for everything on screen are written to reuse memory:

- A view that does not render makes no elements, styles or closures; see above.
- The scene and the hitboxes are rows in arrays that are cleared and filled again.
- Layout works in a `LayoutEngine` that the window keeps. A length that is not known is NaN
  instead of a boxed `null`, a size is two floats packed into a `Long`, and the flex items and
  lines of a container live on stacks that it takes from and gives back to.
- `Text` paints from the layout it kept, with a few float operations. A text is laid out
  once: measured without a width and then given the room it asked for, as most are, it keeps
  that layout, which is line for line the one at the width it got (`TextLayout.staysAt`; not
  for lines the width places, centred ones or those from the right, nor for an ellipsis).
- A list keeps the two boxes that stand for its rows out of sight and gives them another
  height, instead of making them again with every row that scrolls in.
- The hitboxes under the pointer are compared with those of the frame before as they are; a
  list and a set of them are made only in the frame in which they changed.

What still allocates in a steady frame is what is new in it: the elements of a row that
scrolls into a `uniformList`, each with its `Style` and its layout node, a restyled `Div`'s
copy of its style, and a rectangle and a point per painted `Div` (`paintedBounds` and the
origin its children are painted from: both are objects in the API of an element).
`./gradlew :benchmarks:run` reports the bytes per frame, and `BenchmarksTest` fails if
the steady scenarios start allocating like they used to.

## Blocks and chains

There are two ways to write the same tree, and they can be mixed:

```kotlin
div { row(); gap(8.px); text("Name") { bold() }; button("Save") { onClick { save() } } }

div().row().gap(8.px).child(text("Name").bold()).child(button("Save").onClick { save() })
```

Three things make the second one work, and none of them is a second API:

- **Every call returns what it was called on.** The styling functions are
  `fun <S : Styled> S.gap(value: Px): S`, so a chain keeps its type; the functions of `Div`
  (`onClick`, `hover`, `id`, ...) return the `Div`. In a block the result goes unused.
- **Every builder exists with and without a receiver.** `ParentElement.text(...)` is the one a
  block finds; it makes the element and adds it to the element the block belongs to, through
  `ParentElement.add`. Plain `text(...)` only makes it, and is what is found where no block
  is around: at the root of `render()` and in a chain there. `child(...)` and `children(...)`
  call `add` and return the parent.
- **An element has one parent.** Inside a block the builders of a chain are the adding ones, so
  in `div { card().child(button("Save")) }` the button is first added to the outer `div`.
  `add` moves an element that already has a parent, as `appendChild` does in the DOM, so
  `child` takes the button out again and nothing is in the tree twice. That is the only cost
  of a chain in a block, and it is paid when a view renders, not per frame.

Which builder a call finds depends on the implicit receivers around it, and `@KpuiDsl` keeps
the outer ones out of reach: `Styled` and `ParentElement` carry the marker, so in a nested
block only the nearest element is a receiver, and `text(...)` inside `hover { }` fails to
compile rather than adding to the element around it. The lambdas that the framework calls
later, such as the rows of `uniformList`, have a `Div` receiver, which hides the outer ones
in the same way.

`View` carries no marker, since a view's own members would then be out of reach in its blocks:
`div { onClick { count++ } }` reads `count` through the view, an outer receiver of the block.
The price is a trap. A view declared as `object : View()` inside a block sees the block's
element in its `render` as well, and as the nearest receiver with a marker it is reachable, so
`div { }` there is that element's adding builder: the view's root becomes a child of the outer
element too, an element in two trees. `add` moves an element that has a parent, so a view's
root is the one element that can be in two trees, and the window refuses it: a root that
`render` returns with a parent fails with an error that names the cause, rather than being
drawn twice.
Views are classes, as everywhere in these docs; an object made in a function outside any block
works as well.

A chain has no `if`, which a block simply writes. `applyIf(condition) { }` runs its block on
the element when the condition holds and returns the element either way, and
`applyNotNull(value) { }` does so with a value that may be missing; GPUI's `when` and
`when_some`, under names Kotlin leaves free. Both are on `Styled`, so they keep the chain's
type and work in `hover { }` and in theme rules:
`div().row().applyIf(selected) { bg(accent) }.applyNotNull(badge) { text(it) }`. The block
is the element's own, so a builder in it adds to the element.

Whole numbers are steps of a spacing scale: `gap(2)` is twice `theme.metrics.spacingUnit`, 8 px
by default, while `gap(8.px)` is 8 px with any theme. A number with a fraction is a part of a
step, `gap(1.5f)` 6 px, for what lies between two (Tailwind's `1.5`, `2.5`). These overloads
are in `kpui-components` (`Spacing.kt`), where the theme is; kpui-core only knows lengths.

## Components and theming

`kpui-components` contains no special machinery: components are functions that assemble `Div`s.
Like the builders of kpui-core, each comes twice: the plain function makes the element, and the
one on `ParentElement` adds it. They are in the package `dev.kpui` too, so that one
`import dev.kpui.*` brings a view file the whole DSL, core and components: the styling
functions are top-level extensions, one import each otherwise (about 55 in a view of the
example apps). A package may span several modules in Kotlin, on every target; the hosts keep
packages of their own (`dev.kpui.desktop`, `dev.kpui.android`, `dev.kpui.native`).
The Qt-like theming is an ordering convention inside each component:

1. base look from `theme.palette` and `theme.metrics`
2. `theme.styles.apply(this, "selector")`, the style-sheet rules
3. the caller's block

Because later style calls overwrite earlier ones and `hover`/`focus` blocks accumulate, each
layer overrides the previous one.

`theme` is the theme in effect where the elements are built, an [inherited value](#inherited-values).
A `Themes` entity holds a light and a dark theme and the mode that picks one; its properties are
`state`, so a view that read `theme` renders when they change and others do not. `ThemeManager`
is the process-wide `Themes` that every window starts with. `window.themes = Themes(...)` gives
one window its own; `themed(theme) { }` and `themed(themes) { }` add a `Div` with its own, for
part of a window, and give its text the theme's colour, which text otherwise inherits from the
box around it; and `surface(themes) { }` is the root of an app that brings its look along,
which is how the chat and the camera keep theirs in one process. `themes()` in `render`
returns the pair in effect, for a settings page to switch.

What `surface` knows about the look behind the system bars (dark or light, the window colour)
goes to the window being drawn (`reportContentBehindBars`), not to process-wide state: two
windows or activities with different themes would otherwise overwrite each other's in every
frame, each write rendering every view of both again.

### Skins

`kpui-skin` lets a file decide how an app's screen looks and is arranged, while the app runs
(`docs/SKINS.md`). Four parts, each of which knows only the one before it:

- **The contract** (`SkinContract`): the names of what an app shows, its slots, and its own look as a
  manifest. An app writes one as an object.
- **The manifest** (`SkinManifest`, `SkinReader`): data classes and the JSON they are read from, with
  kotlinx.serialization. Reading is where types, names and ranges are checked; a part that is wrong is
  left out with an issue, and what is left out is the app's own (`ResolvedSkin`).
- **The engine** (`skinned`): turns an arrangement into the usual elements, each slot connected to the
  app by `bind`. A slot has a `movableId`, so with another arrangement it is the same element in
  another box and keeps its `ElementState`. `SkinHost` holds the choice in a `state` of its own, and
  `SkinThemes` makes it a theme, so a switch is one assignment and an ordinary new render. A `Page` is the
  components' `underTop` with its bars at either end and where the skin has them: the engine adds up their
  heights and hands them to the part that scrolls (`SlotLook.inset`). A part that is ordered by numbers, as the
  launcher's pages are, has to know its box before anything is laid out: `Rooms` works the boxes out of the
  arrangement (`SlotLook.box`, `BoundScreen.boxOf`), and `WallpaperTest` compares them with the real layout.
- **The validator** (`SkinValidator`) uses the engine itself: it lays the screen out in a `Window` whose
  host shows nothing and asks it for the boxes of the slots. So what was measured is what is drawn, however
  an arrangement is nested. Its text system knows no fonts, or a skin would pass on one machine and fail
  on the next. What is behind a text is a list of colours: one of a fill, and of a picture (`SkinPicture`) the
  brightest and the darkest of each part of it.

A skin with pictures is a ZIP file (`SkinPackage`), which comes from a stranger. `SkinZip` reads its directory itself,
in the common code, so that every platform refuses the same files, and before anything is unpacked: sizes that add up to
too much, entries that share bytes, names that lead elsewhere. Unpacking is each system's own (`Inflater`, zlib,
`DecompressionStream`), into an array of the size the directory says and no larger. How many pixels a picture has is read
from its first bytes, before a decoder sees it. `SkinHost` keeps the file through `SkinFiles`, which an app gives it.

### Behind the system's bars

On a phone the window reaches behind the status bar and the navigation bar, and
`SystemAppearance.safeArea` says how far they cover it. `surface` pads its content by it. What
is behind the bars then is the business of the paint, not of each app:

- A box whose side ends where a bar begins fills on behind the bar with its background, its
  shadow and its clip (`Window.intoBars`, called by `Div.paint`): an app's header colours the
  status bar and its tabs the place of the three buttons. The box that is laid out and pressed
  stays as it is. A side with a border or a round corner, a line thinner than 8 pixels and
  what a clip keeps out of the bar do not.
- What scrolls (`overflowYScroll`, `list`, `uniformList`) and ends at the bar at the foot is
  drawn on behind it and fades there into the colour under it: from 16 pixels above the bar to
  that colour alone where the buttons' signs begin, a good quarter into the bar, so that no
  line is left to read between the signs (with gestures, where the bar has no buttons, it does
  not fade); it scrolls as if it ended at the bar, so its last item comes
  clear of the buttons. The clip that is known inside ends a
  quarter of a pixel above the window's edge, which is how `intoBars` and `replayView` tell
  scrolled rows: they fill no bar, and their pictures move without a new paint. The keyboard
  is part of the safe area, and nothing is drawn behind it.
- What scrolls and ends above a bar of the app's own, tabs or the field for a message, is cut
  there; with `fadeFoot()` it fades into the colour behind it over its last 24 pixels
  (`Window.fadeAtFoot`), or over as many as are still to come where that is less.
- A kept picture is no longer right when its view moves along a bar outside of a scroll
  container, or when the window's size or the bars change; both paint it again
  (`movedAlongBars`, `barsMoved`).
- The Android host turns off the system's scrim behind the buttons and gives each bar light or
  dark signs by the colour the scene has there (`Scene.colorAt`), after every frame. Where that
  does not say, over a picture, a map or a 3D scene, it looks at the window's pixels behind the
  bar (`BarPixels`, with `PixelCopy` at an eighth of the size). A look costs the graphics chip a
  copy, so `BarGlances` spaces them: 100 ms after something begins to move, then as often while
  the colour changes, ever more seldom up to 1.6 s while it does not, never without frames, and
  always once after the last one. Until the first look the signs stay as they are
  (`SeenGround`), and on a colour of middling brightness they stay too, so that they do not
  flicker.
- `surface` says what the page's theme is (`reportPageBehindBars`), which counts where nothing
  else is known. A view that knows better, as the weather does of its sky and the launcher of its
  wallpaper, calls `reportContentBehindBars`, for both bars or for each by itself
  (`darkBehindButtons`); it is the last word where the scene does not tell, and no pixels are
  looked at.

A window that is not the activity's own, as a status bar of kpui's own, has no bars
(`KpuiView.isOverlay`, `Window.hasSystemBars`).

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

## Testing through a window

Tests drive a `HeadlessWindow` (or, in common tests, a `Window` with a fake host) the way a user
would, and find what to act on by what the last frame shows, not by coordinates (`Lookup.kt`):

- `find { }` lists `Found` items: first the elements that take input, from the window's
  hitboxes in paint order (popovers after the tree), each with its `ElementId`, its bounds and
  the part of them the clips leave visible; then the lines of text, from the scene's glyph runs
  (runs that continue each other on one baseline make one line) and platform text layouts, with
  the clips of the scene applied. The text box is the line's advance and its font size, close
  to the letters; that is what a click needs.
- `boundsOf(key)` and `click(key)` look for the visible element with that `id(key)` (a sibling
  index does not count), `clickText(text)` and `hoverText(text)` for the visible line that reads
  exactly that. None or several is an exception that lists what there is: a test should fail
  with a hint, not click somewhere.
- `HeadlessWindow`'s versions draw the pending frame first and the frame the input asked for
  after, as a screen does between events; focus that returns from a closed menu arrives in it.

Time is the other thing a test has to control. `HeadlessWindow.advance` moves the frame clock
(animations, the caret, a tooltip's delay). Coroutines run on `Kpui.uiDispatcher`, which is
the platform's UI thread and follows the wall clock. A `VirtualClock` is a dispatcher whose
`delay` and `withTimeout` wait for `advance` instead: given one, a headless window installs it
as the UI dispatcher, runs what is ready before every frame and moves it with `advance`. It
implements kotlinx.coroutines' `Delay`, which that library marks internal; that is also how
kotlinx-coroutines-test takes over time, and it spares the library a dependency on a test
artifact.

A model often exists before its window, and launches at once. An entity therefore looks up
`Kpui.uiDispatcher` at each `launch` instead of keeping the first it saw, and `kpuiTest { }`
installs the clock before anything is made; windows made inside take it (`VirtualClock.current`),
and what was there before comes back at the end.

`HeadlessWindow.settle()` draws frames 16 ms apart, moving frame clock and coroutines together,
until no frame is asked for and no coroutine works. It leaves out the pixels of the frames on
the way. A `delay` is not skipped (a ticker would never end) unless it is no longer than a frame,
which is how a model moves something step by step, and what moves without an end is an
error after ten seconds of window time. For work on other dispatchers it uses
`VirtualClock.awaitBackground()`, which has to find that work by itself, since
`withContext(Dispatchers.IO)` tells the dispatcher it leaves nothing:

- The clock remembers the jobs dispatched on it. `withContext` makes a child job that is also the
  scope of its coroutine, so its context names the dispatcher; a child on another one is work
  elsewhere. A child that waits for a coroutine of this clock in turn is left out, as only
  `advance` moves that on.
- The work's job ends a moment before its coroutine is dispatched back here (longer for an
  exception, whose stack trace is put together in between). So a job seen to have work elsewhere
  counts as away until it is dispatched, ends, or 200 ms have passed, and each coroutine is
  looked at right after its turn, before quick work can be over.
- Waiting blocks the thread, which the browser cannot do; `settle()` there ends with the motion.

## The inspector (roadmap D5)

`window.inspecting = true`, or the action `ToggleInspector` bound to a key
(`Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)`; the window takes it when no element
does), draws a debug overlay on top of the frame, after the popovers (`Inspector.kt`):

- an outline and a tag for the innermost box under the pointer: its kind and id
  (`div #send`, `text "Send"`) and its size;
- a panel in the corner away from the pointer with a timeline of the last 90 frames (render,
  layout and paint stacked, a line at 16.7 ms), the times of the last frame, and the views the
  last frame that did any work rendered or laid out again, each with the reason the window
  decided on: new, its own state, an entity it read (named), an inherited value, a refresh;
  for a view laid out again, hover/focus/scrolling/time in it, a view inside it, or the text
  style around it;
- under the times, when a canvas draws in 3D, what its scenes cost in the last frame that drew
  any: their time, their triangles, and how many of those were worked out and sorted again. A
  mesh that moves, or is made anew in every frame, shows there as triangles worked out;
- the box under the pointer once more, with its `ElementId` and the view it belongs to.

The overlay is elements like any other, laid out and painted by the window into the scene, but
without handlers, so it takes no input and the window below works as usual.

While it is off, the window holds no `Inspector`, and the few places that would feed one
(`keptView` and `reuseView` when they decide, `Div` and `Text` when they paint, the pointer
moving) only find that out; the M0 benchmarks show no difference. While it is on, the frames
are timed as with `onFrameStats`, the pointer moving draws a frame, and views do not replay what
they painted: the boxes are recorded as they are painted, so every view paints in every frame.
Paint times in the timeline are therefore those of a full paint.
