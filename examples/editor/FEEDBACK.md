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
   offset. *Since then:* the editor keeps it in place itself, with a `Div` over the code whose
   `paint` moves its origin by the list's `ScrollHandle` (`Pinned` in `CodeView.kt`). It works
   because the box is painted again while scrolling; a sticky element would still spare the
   opaque background, the order of the children and the hit tests by hand.
4. **The scroll width comes from the rows built.** With `itemsStart()` the list is as wide as
   the widest row in view, so the horizontal range changes while scrolling down. An editor
   knows its longest line; *would help:* a content width that the caller can give a
   `uniformList`. *Since then:* scrolled sideways, the editor gives new rows the width
   that was there, or short lines further down scrolled the code back (`widthOfRows`).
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

## Stage E1 (editing)

8. **A `Canvas` could not measure text.** Carets and selections have to sit where the
   characters are, and `PaintScope` could draw a text but not say how wide it is.
   *Done:* `PaintScope.layout(content)` gives the layout without drawing it; the editor draws
   each line's carets, selections and matches on a `Canvas` behind the line's texts with it.
   A view's `render` still cannot measure (point 2).
9. **A `ScrollHandle` on a `uniformList` showed the old rows.** Keeping the caret in view with
   `scrollTo` moved the list, but the rows it showed were those of the old place, until the
   next input asked for a frame: the offset is applied while the list is painted, after it
   chose its rows. *Done:* the list asks for the frame that builds the right rows itself.
10. **Rows as wide as their text.** With `itemsStart()` (point 3) each row is as wide as its
    text, so the colour of the caret's line stopped where the line did. `minW(full)` on the
    row makes it at least as wide as the list; found by trying.
11. **The window reads a row's texts as one.** The tests find a token by its text, and
    `find { }` gives the whole line: neighbouring texts are one "line of text" to it. Right
    for "what does the user read", but a test that wants a piece's place has to work out the
    column itself (`EditingTest.pointIn`).
12. **The soft keyboard does not know about code.** `Window.acceptsMultiLineText` asks whether
    the focused element is a `TextInput` with several lines; the code area is a `Div` with
    `onTextInput`, so a phone's keyboard would offer "done" instead of a line break, and it
    would autocorrect. That is why the phone keeps the code read-only until EM1; *would help:*
    a way for any element to say what kind of text it takes (several lines, no correction),
    which EM1's input connection needs anyway.
13. **No blinking caret.** A text input blinks its caret with the window's clock; a canvas
    that draws its own caret has no such help, so the editor's caret stands still. *Would
    help:* a blink phase from the window (or `animate` that repeats) that an element can read
    while painting.
14. **The find bar wants focus back.** A popover that `takesFocus` gives focus back when it
    closes, which is what made the find bar a popover; a `Div` cannot ask for focus from code
    (`Window.focus` takes an `ElementId`, which a view does not know), so a bar laid out in the
    page could not have done it. *Done in kpui:* `FocusHandle` and `trackFocus` (point 58).

## Stage E2 (IDE shell, part 1)

15. **`launch` in a view's `init` takes the dispatcher of that moment.** `IdeView` listed its
    folder from `init`; the view was made before the window that installs the UI dispatcher,
    so the coroutine went to whatever `Kpui.uiDispatcher` was then (in tests, the clock of the
    test before) and the tree stayed empty. Workaround: start the work on the first `render`.
    *Would help:* `launch` taking the dispatcher when the coroutine starts, or an `onAttach`
    for views.
16. **Ids are matched across the whole frame.** The tree's rows and the tabs both used the
    file's path as `id`, and `click(path)` found two elements. Not wrong, but the tabs now use
    `"tab:" + path`; a lookup inside a subtree (`find(in = "tabs") { }`) would have been tidier.
17. **A builder on `ParentElement` that calls the plain one recurses.** Inside
    `fun ParentElement.tree(...) = add(tree(...))` the call resolves to the extension itself,
    with `this` as the receiver, and overflows the stack. The
    components call a private `buildTree` from both. Easy to miss; a lint or a note in
    "Blocks and chains" would help.
18. **Keeping a row of a `uniformList` in view needs arithmetic.** The tree moves its
    selection with the keys and has to scroll it into view: a `ScrollHandle` and
    `index * rowHeight` against the viewport, from `event.bounds`. A `revealItem(index)` on
    `uniformList`, as `ListHandle` has for `list`, would do it (point 5).

## Stage E2 (IDE shell, part 2)

19. **No way to hear about a press or focus inside a subtree.** An editor group becomes the
    active one when the user clicks into it, but the code view consumes its presses, and
    `onFocusChange` fires only on the element that takes the focus. Workaround: the code view
    calls an `onFocus` of its own, which the IDE sets per editor. *Would help:* a focus-within
    handler (`onFocusWithin`), or press handlers that see the event before the inner elements
    do (a capture phase).
20. **`Placement` has no "to the right, centred".** The tool stripe's tooltips sit to the
    right of a 28 px button; `RightStart` puts their top at its top, a little high.
21. **The command palette is for actions only.** Go-to-file is the same box with a field and a
    list of entries, but its entries are files, not `Action`s, so it is built again in the
    editor (`IdeView.goToFile`), Up/Down and all. *Would help:* a `quickPick` in the components
    that the palette is one use of: entries of any kind, a fuzzy filter or the caller's own,
    marks on the matched letters.

## Stage E3 (language support, part 1)

22. **A popover at a place inside a scrolled element.** The hover card belongs under a word of
    the code; `popover(at = ...)` takes a point in window coordinates, so the view works it out
    from the last event's bounds, the scroll offset, the gutter and the line's layout. Text
    inputs anchor theirs with `Popover.anchorAt`, which is internal. *Would help:* a public
    anchor given as a rectangle that is asked for when the popover is painted.
23. **Leaving for the popover counts as leaving.** The card should stay while the pointer moves
    from the word onto it, but the code's `onHover(false)` comes as soon as the pointer is over
    the card. Workaround: hiding after a short delay unless the card's own `onHover` says the
    pointer is in it. `popoverOnHover` does this right for a whole element; *would help:* the
    same for a popover opened from code.
24. **Resting the pointer is a timer per move.** Hover starts a coroutine with `delay` on every
    move to a new word and cancels the last. *Would help:* an event for a pointer that rested
    some milliseconds at a point.
25. **A text in a block cannot have an id.** `text("1 error") { id("errors") }` is refused by
    the DSL scoping, since `id` resolves to the `Div` around it; the tests find the status by
    its text instead.


## Stage E3 (language support, part 2)

26. **A list whose selection moves while the focus stays elsewhere.** The completion list
    belongs to the code: typing goes on into it while Up, Down, Enter and Escape move in the
    list. The menus, the command palette and go-to-file move real focus between their rows, so
    none of them fits; `CodeView.onKey` takes those keys itself while the list is open and the
    list is drawn by hand. *Would help:* a list (the `quickPick` of point 21) with a selected
    index that its owner controls, and a way to let it take some keys of the focused element.
27. **A field cannot start with its text selected.** The rename field opens with the old name;
    IntelliJ selects it, so typing replaces it. `TextInput` has no select-all that code can
    call, so the caret starts at the end. *Would help:* `selectAll()` on a text input, or a
    `selectOnFocus()` style.
    *Done in kpui:* `TextInput.selectAllOnFocus()`: the text is selected whenever the field
    takes focus by a key or from code, and a press that brings the focus puts the caret where
    it pressed. The rename field and Go to Line (point 56) use it.
28. **A split pane fixes the first pane, never the second.** The tool window under the editors
    should keep its height when the window grows, as IntelliJ's does, but `splitPane` sizes
    the first pane and gives the rest to the second. The tool window has a divider of its own,
    a dozen lines after `Panes.kt`. *Would help:* a parameter for which side keeps its size.
29. **A tree row is one plain label.** A problem shows its severity in colour, its message and
    its place; `tree` draws the label as one text and `row` only adds after it, so the rows
    have an empty label and draw everything in `row`. *Would help:* a `row` that replaces the
    label.

## Stage E4 (native, part 1)

30. **Files and processes are written again for each platform.** The model reaches files
    through `ProjectFs` and servers through `LspTransport`, so that common code stays free of
    them; natively both are POSIX by hand (`opendir`, `inotify`, `posix_spawn`, pipes, a thread
    per pipe), about 400 lines that `java.nio` and `ProcessBuilder` give on the JVM. That is not
    kpui's job, and kotlinx-io would cover reading and writing but neither listing, watching nor
    processes. It is noted because every kpui app with files meets it on the native desktop.
31. **`posix_spawn` cannot set the working directory.** A language server runs in the
    project's folder; glibc has `posix_spawn_file_actions_addchdir_np` since 2.29, but
    Kotlin/Native's sysroot is older and its bindings lack it. Workaround: `/bin/sh -c 'cd --
    "$0" && exec "$@"'` with the folder and the command as arguments, never as shell code.
32. **Which getters of a view are state is only in the source.** The start-up probe waits for
    the file to be painted. `IdeView.editorOf(path)` reads a plain map, so a view that asked
    it would never render again; `activeEditor` reads a state counter and does. Both look the
    same from outside. *Would help:* KDoc saying when a getter is observed, or D1's stale-read
    check telling about a read in `render` that nothing will invalidate.
33. **"After the first frame" and "how much memory" are written by every example.** The
    gallery's `FirstFrameProbe` is in `examples/gallery`, which the editor does not depend on,
    so the editor has its own `OpenedProbe`; each program reads `/proc/self/status` itself.
    *Would help:* a callback after the next frame on `Window` (`afterNextFrame { }`), and the
    hosts' start-up and memory report behind one flag.

## Stage E4 (screen readers, part 2)

34. **An element that draws its own text was a button of its numbers.** The code view paints
    lines itself (gutter, highlights, the caret) and takes keys as a focusable `div`, so M8's
    tree made it a `Button` named after all the texts inside it: "1 # kpui 2". Text fields had
    caret and characters for a screen reader, but only `TextInput` could give them, and in one
    line. kpui now has `accessibilityText { }` for such elements, with lines, and
    `onAccessibilitySelect`/`onAccessibilitySetText` for what a screen reader sends back.
    What it should give is a choice: the whole document every frame is too much for 100 000
    lines, so the editor gives the lines in view and the caret's, and maps offsets.
35. **Lists say nothing about their rows.** `tree` was a `List` of `MenuItem`s whose names began
    with the arrow ("▾ src"), and the tab bar a `List` of `Tab`s with no word of which one is
    open. There was no way to say selected, expanded or a level, and keyboard focus stays on the
    list, so a screen reader heard the list and never the row. Now `selected`, `expanded` and
    `level` exist, and a focused list hands the screen reader's focus to its selected row.
    *Would help:* nothing more; noted because every custom list met it.
36. **The AT-SPI scripts ran one program only.** Both check scripts started the gallery and
    had no way to pass arguments. They now take `KPUI_ARGS` (and on the JVM the program, its
    main class and its window's title), which is how the editor was checked. AccessKit 0.23.2
    keeps a tree item's level and folding but does not pass them to AT-SPI; that waits for a
    newer AccessKit.

## Stage EM1 (touch editing)

37. **Only a text field could talk to a soft keyboard.** Android's keyboards read the words
    before the caret and edit around it; `Window.imeText` and the calls after it knew
    `TextInput` only, so the code view got compositions but keyboards saw an empty field and
    could not correct or delete a word. *Done in kpui:* `Div.imeEditable(ImeEditable)` and
    `TextKind`; `ImeText.offset` lets a file of 100 000 lines give the part around the caret
    instead of all of it for every key.
38. **A popover could hang only from an element or a fixed point.** A selection handle hangs
    from a caret that moves with every scroll, which does not render the view again, so a
    point computed in `render` stays behind. `TextInput` had an internal anchor for it.
    *Done in kpui:* `Popover.anchorIn { bounds -> rect }`, asked each time it is painted.
39. **Touch selection is built into `TextInput`.** Handles, a long press that extends by words,
    dragging a handle with the finger off the caret, the toolbar and when each shows are about
    250 lines in `TextInput`, and the code view has the same again around its own offsets.
    *Would help:* a touch-selection helper that takes the two directions between offsets and
    points (`offsetAt(x, y)`, `caretRect(offset)`) and the selection, and gives handles,
    toolbar and gestures. Only the look is shared now (`textToolbar`).
40. **A toolbar that flips below covers the handles.** `Placement.AboveCenter` goes below the
    anchor when there is no room above, right where the handles hang; the code view makes its
    anchor taller by a handle so the flip clears them. *Would help:* a placement that says how
    much room to keep below the anchor when it flips.
41. **A latched Ctrl has to fight the keyboard's composition.** Soft keyboards compose every
    letter, so Ctrl then `a` arrives as a composition of "a", not a key. The code view takes it
    as Ctrl+A, then has to end the composition so that the keyboard forgets it, without the
    letter landing in the text: it ignores the commit that `endComposition` sends back.
    *Would help:* a way for an element to drop what is composed and reset the keyboard in one
    call (a public `cancelComposition` that also tells the host).

## After E3 (caret and completion on the desktop)

42. **Texts in a row drift.** A `Text` rounds its width up to a whole pixel, so that it never
    wraps at the width it asked for. A line of code is a row of texts, one per token, and each
    of them pushed the rest of the line a fraction of a pixel to the right; the caret and the
    selection come from one layout of the whole line, so after a few brackets they stood almost
    a character to the left of the text. *Done:* `Text.singleLine()`, one line at its exact
    width. Styled runs in one text (point 1) would make the row unnecessary.
43. **A view's coroutines run on the UI thread, parsing included.** The language server's
    connection lives in a scope on `Kpui.uiDispatcher`, so every answer was parsed as JSON there:
    kotlin-lsp answers every letter with a completion list that can be hundreds of kilobytes
    (12 ms for 1500 proposals, warm). The editor now parses large messages and sorts large lists
    on `Dispatchers.Default`. *Would help:* a word in ARCHITECTURE.md about where work that is
    not drawing belongs, next to `Kpui.uiDispatcher`.

## After EM2 (the phone shell)

44. **A drawer was missing, and Android's back swipe takes the left edge.** Popovers had a sheet
    from below but nothing from the side, and with gesture navigation a swipe from the edge
    goes back before the app sees it. *Done:* `Placement.Start` with `drawer`, and
    `systemGestureExclusion()`, which `edgeSwipe` uses for the 200 dp Android allows; Compose
    has the same modifier.
45. **A full-height popover could not be had.** A palette at the top sits below a tenth of the
    window, so a box as tall as the window was cut off at its bottom, and the palette's list
    had a fixed largest height. *Done:* a `Placement.Top` box that is too tall moves up, and the
    palette fills a phone's window. A popover that knows the room it has (a `fill` for the
    area) would make the arithmetic with `SystemAppearance.safeArea` in the editor unnecessary.
46. **`find` sees only elements with handlers.** Checking that the phone has no tool stripe
    needed an id of a button, since a plain `div { id("stripe") }` is not found; the same
    trap as `boundsOf`. A lookup of every element with an id would read
    better in tests.

## After EM3 (offline language support)

47. **A soft keyboard's composition is easy to forget, twice.** The completion list opened on
    typed text only, and Android's keyboards compose every word, so on the phone the list
    never opened until a space; the launcher's search had the same trap with `TextInput`
    (fixed there with `includeComposition()`). In the code view the composed text is in the
    document already, so it only needed the same trigger. *Done:* ARCHITECTURE.md's "Input
    methods" says that anything reacting to typing must react to compositions too, and end the
    composition (`Window.endComposition`) before it replaces the word.
48. **Kotlin's `object` keeps state for all windows.** The cache of other files' names lives
    in the `Words` object, the simplest place; it is fine on one UI thread, but a framework
    place for per-window caches, as `ElementState` is for elements, would be clearer.

## After EM4 (remote projects)

49. **No password field.** `TextInput` cannot hide what is typed, so the token of a computer
    shows in the form as it is typed, and an Android keyboard may learn it. *Would help:* a
    `password()` on `TextInput` that draws dots and tells input methods (`TYPE_TEXT_VARIATION_PASSWORD`,
    no suggestions).
    *Done in kpui:* `TextInput.password()` draws a dot per character, refuses copy and cut, and
    gives input methods `TextKind.Password`, which Android's keyboards get as a password field
    without suggestions or personalised learning; the token field uses it.
50. **Code for the JVM on both the desktop and Android had no place.** The socket transport is
    the same on both, but the default hierarchy has no group for them, and with the
    `com.android.kotlin.multiplatform.library` plugin `withAndroidTarget()` does not match;
    `withCompilations { it.platformType == KotlinPlatformType.androidJvm }` does. *Would help:*
    a line about it in AGENTS.md's toolchain facts.
51. **`Kpui.uiDispatcher` in a test field is a stale one.** A `HeadlessWindow` sets it to its
    clock when it is made, so a scope taken from it before (in a field of the test class) runs
    on the previous test's clock. The test sets it to its own clock first. *Would help:* a
    `HeadlessWindow` helper for "a scope on this window's UI thread".
52. **Secrets.** The token is kept in the app's private preferences; K7's secrets would keep it
    in the Android keystore.

## Stage E5, sprint 4 (the popups over the code)

67. **A number given as an id is the same id as a child's place.** `id(1)` and the second
    child without an id are both `parent/1`: `ElementId` compares the key alone. The code
    view gave the element that holds a document's rows the document's number as id, and the
    hover card was its second child, so the window took the focused code for a part of the
    card: when a card or a note closed without a press (Escape, a key, the pointer leaving),
    it "returned" the focus to nowhere, and nothing typed afterwards arrived until a click.
    Found by pressing Escape on a note and typing on. *Done here:* the key is wrapped in a
    class of its own. *Would help:* an id that `id(...)` gave never equal to a sibling index
    (the window already knows which is which, `Found.keyed`), or at least a word in `id`'s
    KDoc that small numbers are taken.
68. **A popover at a point covers its own line when it has no room.** `popover(at = Point)`
    under the last row in view moves up over the row it belongs to, since a point has no
    height to go to the other side of; the completion list hid the line being typed.
    `anchorIn { }` gives a rectangle and is found each time the popover is painted, which
    also makes the popup follow the text when it scrolls or an import arrives above; all of
    the code view's popups hang from it now. *Would help:* `at` taking a rectangle too, or
    the KDoc of `at` naming `anchorIn` for anything that has a height.

## Stage E5 (closer to IntelliJ)

53. **Ctrl+/ never arrived on the JVM.** AWT names a key by its code for letters, digits and
    the named keys, and by its character otherwise; X11 turns Ctrl+/ into a control character,
    so the desktop window dropped the key, and the editor's comment command could not be
    reached. *Done:* the slash keys are named by their code. Keys whose character depends on
    the layout (the slash is Shift+7 on a German keyboard) stay a trap: the editor takes
    Ctrl+Shift+7 as well, as IntelliJ does for national layouts. *Would help:* a word in
    `Keys` on how shortcuts with punctuation arrive on each host.
54. **A palette entry for a command with an argument.** The line commands are one enum in the
    code view; the keymap and the palette want an `Action` each. A `data class` holding the
    enum works, with `name` and `label` overridden, since the keymap and the palette compare
    actions by equality. Not wrong, but nothing says that an action may carry data; a sentence
    in `Action`'s KDoc would have saved looking it up.
55. **A handler sees the frame it was built in.** Go to Line's field submits with Enter, and
    the line to go to was read in the popover's block, so Enter right after typing went to the
    line of the frame before (a test types and presses Enter without a frame between). The
    handler reads the state when it runs instead. Easy to get wrong in every `onSubmit`; the
    KDoc of `onSubmit` could say that its block sees the values of its frame. *Done:* it says so.
56. **A field still cannot start selected (point 27).** Go to Line opens with the caret's
    `line:column` in its field, which IntelliJ selects so that typing replaces it; here typing
    adds to it, and the test selects with Ctrl+A first. *Done in kpui:* `selectAllOnFocus()`
    (point 27); the test types the place right away.
57. **`onKeyDown` on a text field takes its keys away.** Find in Files' field had an
    `onKeyDown` for Down, to go into the list; `TextInput` handles its keys with an
    `onKeyDown` of its own, which the second call replaced, so Backspace and the arrows did
    nothing in the field and typing still worked (that comes through `onTextInput`). Found
    by a test that typed, then deleted. *Would help:* handlers that add to each other, or a
    `TextInput` that keeps its own key handling and passes on what it does not use.
    *Done in kpui:* a `TextInput` keeps its own key and focus handling beside the caller's
    `onKeyDown` and `onFocusChange`: the caller gets a key first, and what it passes on with
    `propagate()` is the field's. Find in Files' field has its handler for Down again, which
    goes into the matches through a `FocusHandle` (point 58).
58. **No way to give the focus to the code.** IntelliJ moves the focus to the editor when a
    match of Find in Files is opened with Enter; here it stays in the list (point 14 again:
    `Window.focus` takes an `ElementId`, which the IDE does not know for its code views), so
    Ctrl+Alt+Left folds the list's row instead of going back. *Would help:* a handle that an
    element can be given and code can focus, as `ScrollHandle` does for scrolling.
    *Done in kpui:* `FocusHandle`, given to an element with `trackFocus(handle)`: `focus()`,
    `blur()`, `isFocused`, `containsFocus`. A request for an element that only shows with the
    next frame waits for it, and focus stays with a handle's element when it moves in the tree
    (the code's list gets another id once its file is read, which lost the focus before). The
    code view has one (`CodeView.focus`): Enter on a row of Find in Files, Usages or Problems
    puts the focus into the code, the focus goes with the file in front while the code has
    it (Back, Forward, a jump to another file), and Find in Files' field takes the focus each
    time it is asked for without being a new element each time.
59. **Punctuation keys change with Shift.** Folding wants Ctrl+Minus and Ctrl+Shift+Minus, the
    font size Alt+Shift+Period; AWT named those keys by their character, so Shift made them `_`
    and `>` on a US keyboard and `:` on a German one. *Done:* minus, equals, plus, period and
    comma are named by their code on the JVM, like the slash (point 53). The native and the
    Android hosts were not checked. *Would help:* one rule for every host: a key is named by
    the key, and Shift is a modifier.
60. **A row of several texts reads as one line to tests.** A folded line is its pieces and a
    `...` placeholder; `clickText("...")` cannot find the placeholder, since the window
    reads the row's texts as one line, and the test clicks at a place computed from the
    advance of a monospace font, as `EditingTest` already does. *Would help:* a lookup for a
    piece of a line, `clickText(line, piece)`.

## After E5 (opening folders and files on the desktop)

61. **A controlled text field keeps its caret where it was.** The path prompt writes into its
    own field: Tab completes a folder's name, Backspace on the slash goes up. The field then
    shows the new text with the caret at its old offset, in the middle of it, and typing goes
    there. Workaround: the field gets a new `id` each time its text is set from code, so it is
    a new element with the caret at the end that takes the focus again (`Workbench.fieldKey`),
    as Find in Files does to be focused. *Would help:* a way to say where the caret goes with
    a value (`textField(value, caret = ...)`, or a handle with `moveCaretToEnd()` and
    `selectAll()`, which points 27 and 56 ask for too).
62. **Without focus, keys go to the first element at the top that takes input.** The window
    shows a `Workbench` that holds the `IdeView`. With a key context and `onAction` on the
    workbench's root, every key of the IDE was dead in a project until something was clicked:
    nothing had the focus, so the key went to the workbench's root alone, and the bindings of
    the IDE's root below it never got their turn. Found by a test that opened the command
    palette after closing the prompt. Workaround: the wrapper takes no input at all, and the
    start screen carries the key context itself. *Would help:* keys without a focus that go
    to every element along the first view chain, or a note at `keyContext` and `onAction`.
63. **A window's title cannot change, and a closing window says nothing.** The title names
    the project, which now changes while the window is open. On the JVM the program reaches
    for `DesktopWindow.frame` (`frame.title`, and a `WindowListener` to write the session down
    before the window goes); the SDL window has neither, so the native program's title stays
    "kpui Editor" and it writes the session after `application` returns. *Would help:*
    `Window.title` as a property the hosts follow, and an `onCloseRequest` that can also keep
    the window open ("save changes?" before closing, which the editor still lacks).
    *Since then:* `Div.onCloseRequest` with `keepOpen()` and `Window.close()` are that, and
    the editor asks before its window goes (`Workbench.closing`). The title is still the
    program's to set, through `DesktopWindow.frame`.
64. **No file drop.** Dropping a folder or a file from the file manager onto the window is
    the other way people open things. Neither desktop host reports drops (GPUI has
    `ExternalPaths` and a `FileDropEvent` per window); not built here. *Would help:* an
    `onFileDrop { paths }` on elements, from AWT's `DropTarget` and SDL's `SDL_EVENT_DROP_FILE`.
    *Since then:* `Div.onFileDrop` is that, and the editor opens what is dropped
    (`Workbench.openDropped`). The handler is on the IDE's root and on the start screen, not
    on the workbench's wrapper, which must take no input (62).
65. **`Window.pickFiles` cannot ask for a folder, and gives no path.** The system's dialog
    was the first idea for Open Folder; `pickFiles` answers with names and bytes (right for a
    chat's attachment), has no folder mode, and an IDE needs the path, to list and to watch.
    So the prompt is the editor's own, on `ProjectFs`. *Would help:* `pickFolder()` and paths
    on `PickedFile` where the platform has them.
66. **`java.nio`'s exceptions say only the path.** `Files.list("/root")` fails with the
    message "/root", which the IDE showed in place of the tree. Not kpui's, but every app
    that shows `failure.message` meets it: `NioProjectFs` now says what it tried and why.

## After E5 (Search Everywhere)

69. **A modifier pressed alone is no event.** IntelliJ opens Search Everywhere on a double
    Shift. A kpui window reports keys with their modifiers (`KeyEvent.modifiers`), never
    Shift going down or up by itself: the AWT host drops `VK_SHIFT`, and a keymap has no way
    to write such a binding. Workaround: the JVM program adds an `AWTEventListener` of its
    own and feeds a small state machine (`DoublePress`); the native program and the browser
    cannot, so there the search opens from the menu, the magnifier and the command palette
    only. *Would help:* a `ModifiersChangedEvent` as GPUI has (`onModifiersChanged { }` on
    elements, sent by every host), and with it a keymap syntax for a double tap
    (`bind("shift shift", SearchEverywhere)`).

## After E5 (files in the project's tree)

70. **A text field cannot start with a part of its text selected.** A rename prompt selects
    the name without its extension, so that typing keeps `.kt`; file managers and IntelliJ do
    it the same way. `selectAllOnFocus()` is all or nothing, and the field's selection is not
    its caller's to set. Workaround: none, the prompt selects the whole name. *Would help:*
    `selectOnFocus(range)`, or a selection next to `value` as Compose's `TextFieldValue` has.

## After the pass for plain interfaces

71. **A dialog is too high when a row in it has a name with `flex1()`.** The settings dialog
    was 516 px high for 290 px of content: its two rows "Font size" and "Tab size" are
    `row { text(name) { flex1() }; button; text; button }`, and the dialog's height came out as
    if each name were broken into one letter a line, although it is then laid out on one. A
    popover's box is as large as its content, so its height seems to be asked for before the
    box has its width. Workaround: `maxLines(1)` on the name. *Would help:* the height of a box
    that is as large as its content measured at the width it gets.
