package dev.kpui

// No host yet on the native desktop (files and libsecret are left for later): settings stay in
// memory, and there is no place for secrets.

@ExperimentalKpuiApi
internal actual fun platformSettingsHost(): SettingsHost? = null

@ExperimentalKpuiApi
internal actual fun platformSecretsHost(): SecretsHost? = null
