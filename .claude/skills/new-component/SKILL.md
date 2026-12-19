---
name: new-component
description: Add a new component (for example a dropdown, tabs or a tooltip) to kpui-components so that it fits the Qt-like theming layers and the existing API style. Use when asked to create or extend a kpui component.
---

# Add a component to kpui-components

Components live in `kpui-components/src/commonMain/kotlin/dev/kpui/`, in the package `dev.kpui` like the core, so that `import dev.kpui.*` brings them along. They are plain
functions that assemble `Div`s; they need a core change only when they require a new primitive.
Each comes twice: one without a receiver that makes the element, for chains
(`card().child(name(...))`), and one on `ParentElement` that adds it, for blocks.

## Checklist

1. **Signature.** `fun name(state..., enabled: Boolean = true,
   style: Div.() -> Unit = {}, onChange: (T) -> Unit): Div`. Inputs are controlled; the change
   callback is the last parameter so it can be a trailing lambda. Pure actions (like `button`)
   take `block: Div.() -> Unit` last instead and receive `onClick` inside it. Below it, the
   same parameters on `ParentElement`:
   `fun ParentElement.name(...): Div = add(dev.kpui.name(...))`. The qualified name
   is needed: unqualified, `name(...)` would be the extension calling itself.
2. **Read the theme once**: `val current = theme`, then `current.palette` / `current.metrics`.
   Never hard-code a colour that has a palette role.
3. **Build into a local** (`val root = Div(); root.apply { ... }`) to stay clear of `@KpuiDsl`
   scoping errors, then `return root`.
4. **Layering order inside `apply`**: base look, then `current.styles.apply(this, "selector")`
   (plus `"selector.part"` for inner parts and state selectors such as `"switch.on"`), then the
   caller's `style()`/`block()` last.
5. **States**: `hover { }`, `active { }`, `focus { focusRing(palette) }`,
   `whenDisabled { opacity(0.5f) }`, `focusable()`, `enabled(enabled)`. Keyboard: Enter/Space
   activate anything focusable with `onClick`; add `onKeyDown` for arrows where it makes sense
   and call `event.propagate()` for keys you do not handle.
6. **Motion**: use `animate(target) { value -> ... }` for position/colour changes. Anything that
   appears or disappears (a popup, a panel, a banner) comes in and goes out with motion, never
   from one frame to the next; follow `docs/LOOK.md` ("Motion: nothing just pops up") for how
   long and how it moves. A component built on `popover` ends with `.motion(theme.motion.menu)`
   (or `dialog`, `sheet`, `tooltip`; add a line to `Motion` in `Theme.kt` for a new kind).
7. **Document** the selector names in the KDoc of `StyleSheet` and add a typed helper to
   `StyleSheetBuilder` if the component is a main one.
8. **Show it** in `examples/gallery/.../GalleryView.kt`.
9. **Test it** in `kpui-components/src/desktopTest/.../ComponentsTest.kt` with `HeadlessWindow`:
   drive it with `mouseDown`/`mouseUp`/`keyDown` and assert on the view's state. Add it to
   both `Blocks` and `Chained` there, which must render the same pixels.
10. Run the `verify` skill and look at the screenshots.
