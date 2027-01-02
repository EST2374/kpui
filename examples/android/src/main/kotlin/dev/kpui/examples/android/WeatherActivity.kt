package dev.kpui.examples.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.maps.UrlHttp
import dev.kpui.examples.apps.weather.DwdRadar
import dev.kpui.examples.apps.weather.GeoSphereRadar
import dev.kpui.examples.apps.weather.GeoSphereWarnings
import dev.kpui.examples.apps.weather.OpenMeteo
import dev.kpui.examples.apps.weather.Place
import dev.kpui.examples.apps.weather.RadarModel
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherPlatform
import dev.kpui.examples.apps.weather.WeatherView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume

/**
 * The weather of APPS-ROADMAP.md (W5), from Open-Meteo: no account, no key, and no Google
 * services, so the phone's place comes from Android's own `LocationManager` (the coarse
 * location, from the network) and its name from `Geocoder`.
 */
class WeatherActivity : Activity() {
    private lateinit var view: KpuiView
    private var notifications: AccessModel? = null
    private val model by lazy {
        WeatherModel(
            weatherService(),
            Kpui.settings("weather"),
            AndroidLocation(applicationContext),
            AndroidAsker(this) { view },
            warningService = weatherWarnings(),
            // The map under the rain is the maps app's, from the same tiles on the disk.
            radar = RadarModel(
                listOf(
                    DwdRadar({ weatherGet(it, RADAR_TIMEOUT_MILLIS) }, System::currentTimeMillis),
                    GeoSphereRadar({ weatherBytes(it, 15_000) }),
                ),
                tiles = RadarModel.ground(UrlHttp(), MapsHolder.store(this), ::drawTile),
            ),
            planner = WeatherLooks.planner(applicationContext),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Before Android 13 every app may show notifications; from then on the app asks when the
        // user turns one of the weather's on.
        if (Build.VERSION.SDK_INT >= 33) {
            notifications = AccessModel(Need(listOf(Manifest.permission.POST_NOTIFICATIONS)), AndroidAsker(this) { view })
        }
        view = setKpuiContent { WeatherView(model, notifications = notifications) }
        // The screens come back after Android dropped the activity in the background.
        view.keepState("screens", model.stateSaver())
        // Not when Android brings the activity back with the intent it once started with.
        if (savedInstanceState == null) show(intent)
    }

    // A notification was tapped while the app was open somewhere.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent)
    }

    private fun show(intent: Intent?) {
        if (intent?.getBooleanExtra(WeatherLooks.SHOW_WEATHER, false) == true) model.showWeather()
    }

    // Each time it comes to the front: the user may have allowed the location in the settings
    // meanwhile, and a forecast older than half an hour is fetched again.
    override fun onResume() {
        super.onResume()
        model.resume()
        notifications?.check()
        // An update of the app can take the planned looks away.
        WeatherLooks.plan(this, anew = false)
    }

    // What the app fetched shows on the home screen's widgets as it goes.
    override fun onPause() {
        super.onPause()
        model.pause()
        WeatherWidgets.updateAll(this)
    }

    override fun onDestroy() {
        if (isFinishing) model.release()
        notifications?.release()
        super.onDestroy()
    }

}

/**
 * Where the phone is, from the providers Android has without Google's services: the last
 * position known when it is under an hour old, else a new one from the network (Android 11
 * and later), waiting at most [TIMEOUT_MILLIS].
 */
private class AndroidLocation(private val context: Context) : WeatherPlatform {
    private val manager = context.getSystemService(LocationManager::class.java)

    @Suppress("MissingPermission")
    override suspend fun locate(): Place? {
        val manager = manager ?: return null
        val providers = manager.getProviders(true)
        val known = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        val location = if (known != null && System.currentTimeMillis() - known.time < 3_600_000L) {
            known
        } else {
            current(manager, providers) ?: known
        } ?: return null
        return name(location)
    }

    @Suppress("MissingPermission")
    private suspend fun current(manager: LocationManager, providers: List<String>): Location? {
        if (Build.VERSION.SDK_INT < 30) return null
        val provider = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { it in providers } ?: return null
        return withTimeoutOrNull(TIMEOUT_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                val cancel = android.os.CancellationSignal()
                continuation.invokeOnCancellation { cancel.cancel() }
                manager.getCurrentLocation(provider, cancel, context.mainExecutor) { continuation.resume(it) }
            }
        }
    }

    // The town's name from Android's geocoder, which needs the network; a position does without.
    // The maps may have been allowed the exact place, and the permission is the whole app's. The
    // weather needs a kilometre only, so the place is rounded before anybody is asked about it.
    private suspend fun name(location: Location): Place = withContext(Dispatchers.IO) {
        val near = Place("", "", location.latitude, location.longitude, here = true).rounded()
        val address = runCatching {
            @Suppress("DEPRECATION")
            Geocoder(context, Locale.getDefault()).getFromLocation(near.latitude, near.longitude, 1)?.firstOrNull()
        }.getOrNull()
        val name = address?.locality ?: address?.subAdminArea ?: address?.adminArea ?: "My location"
        val region = listOfNotNull(address?.adminArea, address?.countryName).filter { it != name }.joinToString(", ")
        near.copy(name = name, region = region)
    }

    companion object {
        const val TIMEOUT_MILLIS = 15_000L
    }
}

/** The weather's service as the app and its widgets use it: Open-Meteo in the phone's language. */
internal fun weatherService(): OpenMeteo = OpenMeteo(::weatherGet, Locale.getDefault().language)

/** The warnings beside the forecast: GeoSphere Austria's, for places in Austria. */
internal fun weatherWarnings(): GeoSphereWarnings = GeoSphereWarnings(::weatherGet)

/** Germany's radar answers with a megabyte of text. */
private const val RADAR_TIMEOUT_MILLIS = 30_000

private suspend fun weatherGet(url: String): String = weatherGet(url, 15_000)

private suspend fun weatherGet(url: String, readMillis: Int): String = weatherBytes(url, readMillis).toString(Charsets.UTF_8)

private suspend fun weatherBytes(url: String, readMillis: Int): ByteArray = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = readMillis
        connection.setRequestProperty("User-Agent", "kpui-weather-example")
        val code = connection.responseCode
        if (code !in 200..299) throw java.io.IOException("HTTP $code")
        connection.inputStream.use { it.readBytes() }
    } finally {
        connection.disconnect()
    }
}
