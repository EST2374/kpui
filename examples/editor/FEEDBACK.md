# Feedback from building the editor

Notes taken while an AI agent (Claude) built `examples/editor`, the code editor of roadmap
track E, in the way of `examples/apps/FEEDBACK.md`: what was hard, what had to be worked around,
and what would have helped. When a framework change resolves a point, mark it *Done* here.

## Stage E0 (viewer)

1. **No styled runs inside one text.** A highlighted line needs several colours, and `Text`
   has one style. Workaround: one `Text` per token, with the spaces after a token in the same
   text, in a row (`CodeView.addPieces`); `Tokens.add` merges neighbours of the same kind so a
   line is a handful of elements. *Would help:* a text of spans (`text { span("val") { color(...) } }`
   or an annotated string) shaped as one paragraph, which E1 needs anyway for a caret that
   moves across tokens and for selections.
2. **A view cannot measure text.** The gutter must be as wide as the largest line number, and
   `render` has no way to ask the text system how wide a digit of the monospace font is.
   Workaround: 0.62 em per digit, which fits the usual monospace fonts. *Would help:* a
   measuring call from `render` (the window's `TextSystem` for a style), or a `minW` in
   characters (`ch` units).
3. **No fixed column in a two-way scroller.** Long lines scroll sideways (`overflowXScroll()` on
   the `uniformList`, plus `itemsStart()` so rows are as wide as their text; found by trying),
   and the gutter scrolls away with them, where an IDE keeps it in place. *Would help:* a
   sticky element (CSS `position: sticky; left: 0`), or two scroll containers that share an
   offset.
4. **The scroll width comes from the rows built.** With `itemsStart()` the list is as wide as
   the widest row in view, so the horizontal range changes while scrolling down. An editor
   knows its longest line; *would help:* a content width that the caller can give a
   `uniformList`.
5. **`uniformList` has no handle.** `list` has `ListHandle` (`scrollToItem`, `revealItem`);
   `uniformList` has nothing, so "go to line" (E1) has no way in, short of `Window.scroll`
   with pixel amounts as the tests do. *Would help:* the same `ListHandle` for `uniformList`.
6. **`HeadlessWindow.shows` matches substrings.** Asking whether line "1" is shown matches
   every number with a 1 in it; the tests use `find { it.text == "1" }` instead. Not wrong, but
   a `showsExactly` (or a note in the KDoc) would have saved a failed run.
7. **The safe area showed only on the phone.** `EditorView` started with a plain `Div` as its
   root, which the desktop tests and pictures accept, and on Android its bar lay under the
   status bar. `surface()` keeps out of the system bars; nothing told the view it was missing.
   A test can set `SystemAppearance.safeArea` by hand, but nothing hints at it. *Would help:* a
   `HeadlessWindow` with a safe area (`safeArea = Edges(top = 24f)`) for phone
   pictures, or a stale-read-like check that warns when a window's root ignores a non-zero safe
   area.
