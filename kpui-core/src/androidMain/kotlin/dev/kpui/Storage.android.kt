package dev.kpui

import dev.kpui.android.AndroidSecrets
import dev.kpui.android.AndroidSettingsHost
import dev.kpui.android.KpuiInitProvider

// The application's context arrives before Application.onCreate through KpuiInitProvider, so
// settings and secrets read anywhere (an Application, a receiver without any window) find the
// app's own files. Without it (a plain JVM test of Android code) they stay in memory.

@ExperimentalKpuiApi
internal actual fun platformSettingsHost(): SettingsHost? = KpuiInitProvider.context?.let(::AndroidSettingsHost)

@ExperimentalKpuiApi
internal actual fun platformSecretsHost(): SecretsHost? = KpuiInitProvider.context?.let { AndroidSecrets(it) }
