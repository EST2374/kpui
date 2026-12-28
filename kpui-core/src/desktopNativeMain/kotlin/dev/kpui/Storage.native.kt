package dev.kpui

// Nothing kept without being told where: the program installs hosts (kpui-native's
// dev.kpui.native.NativeStorage.install), and until then settings stay in memory and there is
// no place for secrets.

@ExperimentalKpuiApi
internal actual fun platformSettingsHost(): SettingsHost? = null

@ExperimentalKpuiApi
internal actual fun platformSecretsHost(): SecretsHost? = null
