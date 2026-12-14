package dev.kpui

// Nothing kept without being told where: the app installs hosts (on the JVM desktop
// dev.kpui.desktop.DesktopStorage.install), and until then settings stay in memory and there is
// no place for secrets.

@ExperimentalKpuiApi
internal actual fun platformSettingsHost(): SettingsHost? = null

@ExperimentalKpuiApi
internal actual fun platformSecretsHost(): SecretsHost? = null
