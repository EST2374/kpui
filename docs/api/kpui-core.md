# Module kpui-core

The framework: entities and views with their state, elements and their styling, flexbox layout,
input dispatch, the scene a frame paints into, text shaping and layout, and the hosts that put
a window on the screen (an AWT window on the JVM, `KpuiView` on Android, `HeadlessWindow` for
tests).

# Package dev.kpui

Everything an app uses: `View`, `Entity`, `state`, the elements (`div`, `text`, `img`, `icon`,
`canvas`, `uniformList`, `list`, `textInput`) and the styling functions on `Styled`.

# Package dev.kpui.desktop

The JVM desktop host: `application`, `window`, Skia's fonts, shaper and renderer, and
`HeadlessWindow`, which draws frames without a screen for tests and screenshots.

# Package dev.kpui.android

The Android host: `setKpuiContent` for an `Activity`, `KpuiView`, Android's fonts and shaper
and a renderer on `android.graphics`.
