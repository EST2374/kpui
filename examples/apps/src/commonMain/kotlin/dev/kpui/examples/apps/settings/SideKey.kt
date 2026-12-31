package dev.kpui.examples.apps.settings

import dev.kpui.SettingsStore

/**
 * What kpui's launcher opens when the side key, pressed twice, starts it as an app. Samsung lets
 * that key open any app, but offers one entry per package, and all of kpui is one package: its
 * entry is the launcher. So the launcher opens what is chosen here, kpui Camera unless the user
 * chose otherwise (Settings, "Lock screen and biometrics").
 */
enum class SideKeyApp(val title: String) {
    Camera("kpui Camera"),
    Phone("kpui Phone"),
    Notes("kpui Notes"),
    Clock("kpui Clock"),
    Calculator("kpui Calculator"),
}

/** Where the choice is kept: the settings app writes it, the launcher reads it. */
object SideKey {
    const val STORE = "sidekey"
    private const val OPENS = "opens"

    fun opens(store: SettingsStore): SideKeyApp =
        store[OPENS]?.let { name -> SideKeyApp.entries.firstOrNull { it.name == name } } ?: SideKeyApp.Camera

    fun set(store: SettingsStore, app: SideKeyApp) {
        store[OPENS] = app.name
    }
}
