package dev.kpui.examples.android

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import dev.kpui.Image
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.maps.Compass
import dev.kpui.examples.apps.maps.DarkMap
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.JourneyGlance
import dev.kpui.examples.apps.maps.MapFix
import dev.kpui.examples.apps.maps.MapsPlatform
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.TilePicture

/**
 * The maps app on Android (APPS-ROADMAP.md, W8): OpenStreetMap as vector tiles from OpenFreeMap,
 * drawn here in the app's own look and kept in the app's cache directory, Nominatim's search, the phone's place from Android's own `LocationManager`
 * (no Google services), and `geo:` links from other apps. Android may empty the cache
 * directory when the phone runs short of space; the tiles then come from the server again.
 */
class MapsActivity : Activity() {
    private lateinit var view: KpuiView
    private val model by lazy { MapsHolder.attach(this) }

    /** Asks the user through this activity; the model, which may be older, reaches it by [MapsHolder]. */
    internal val asker = AndroidAsker(this) { view }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { MapsView(model) }
        // A link is shown once: after the activity was made anew, the map is where it was left.
        if (savedInstanceState == null) intent?.dataString?.let(model::open)
        val store = MapsHolder.store(this)
        Thread({ store.trim() }, "kpui-maps-trim").start()
    }

    // Another app sent another place while this one was open.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let(model::open)
    }

    override fun onResume() {
        super.onResume()
        JourneyNotes.seen = true
        JourneyNotes.looked(this)
        model.resume()
    }

    // Nobody looks: the phone is not asked where it is, but for a journey ([JourneyKeeper]).
    override fun onPause() {
        JourneyNotes.seen = false
        model.pause()
        super.onPause()
    }

    override fun onDestroy() {
        MapsHolder.detach(this, isFinishing)
        super.onDestroy()
    }
}

/**
 * Where the phone is, from the providers Android has without Google's services: the fused one
 * where the phone has it (Android 12), else GPS and the network side by side. With only the
 * rough location allowed, Android blurs what they say by itself. It may outlive the [activity]
 * that shows the map ([MapsHolder]).
 */
internal class AndroidMaps(private val context: Context, private val activity: () -> Activity?) : MapsPlatform {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)

    // How far magnetic north lies from true north where the phone is, in degrees.
    private var declination = 0f

    override fun follow(onFix: (MapFix) -> Unit): AutoCloseable = listen(UPDATE_MILLIS, UPDATE_METRES, onFix)

    // Whether the phone moved or not: a new place is also what wakes the app to look for delays.
    override fun followUnseen(everyMillis: Long, onFix: (MapFix) -> Unit): AutoCloseable = listen(everyMillis, 0f, onFix)

    // Without a place of its own on the ride the phone may sleep past the exit. This kind of alarm
    // needs no leave from the user, and none of the process's own once the app is gone.
    override fun wakeAt(atMillis: Long, onWake: () -> Unit): AutoCloseable? {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return null
        val listener = AlarmManager.OnAlarmListener { onWake() }
        return try {
            alarms.setExact(AlarmManager.RTC_WAKEUP, atMillis, "kpui-maps-exit", listener, null)
            AutoCloseable { alarms.cancel(listener) }
        } catch (e: RuntimeException) {
            null
        }
    }

    override fun accompany(glance: JourneyGlance?): Boolean = JourneyNotes.show(context, glance)

    // Before Android 13 an app may show notifications until the user forbids it.
    override val accompanyPermission: String?
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null

    @Suppress("MissingPermission")
    private fun listen(everyMillis: Long, metres: Float, onFix: (MapFix) -> Unit): AutoCloseable {
        val listener = object : LocationListener {
            private var best: Location? = null

            override fun onLocationChanged(location: Location) {
                // GPS and the network take turns: a rougher word does not replace a finer one
                // that is still fresh, or the dot would jump between the two.
                val kept = best
                val rougher = kept != null && location.hasAccuracy() && kept.hasAccuracy() && location.accuracy > kept.accuracy * 1.5f
                if (rougher && location.time - kept!!.time < FRESH_MILLIS) return
                best = location
                // The way it is going means something only while it moves faster than a person stands.
                val heading = if (location.hasBearing() && location.hasSpeed() && location.speed >= MOVING) location.bearing else null
                declination = GeomagneticField(location.latitude.toFloat(), location.longitude.toFloat(), location.altitude.toFloat(), location.time).declination
                onFix(
                    MapFix(
                        GeoPoint(location.latitude, location.longitude),
                        if (location.hasAccuracy()) location.accuracy else 0f,
                        heading,
                        if (location.hasSpeed()) location.speed else null,
                    ),
                )
            }

            // Not optional before Android 11.
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

            override fun onProviderEnabled(provider: String) {}

            override fun onProviderDisabled(provider: String) {}
        }
        val enabled = runCatching { manager.getProviders(true) }.getOrDefault(emptyList())
        // What the phone knew last shows at once, when it is not older than a few minutes.
        enabled.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.takeIf { System.currentTimeMillis() - it.time < LAST_KNOWN_MILLIS }
            ?.let(listener::onLocationChanged)
        val providers = if (FUSED in enabled) {
            listOf(FUSED)
        } else {
            enabled.filter { it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }
        }
        for (provider in providers) {
            // A provider the granted permission does not cover refuses; the others still tell.
            runCatching {
                if (Build.VERSION.SDK_INT >= 31 && everyMillis >= SELDOM_MILLIS) {
                    // On a long ride the network's word for it will do, and leaves the GPS off.
                    val request = LocationRequest.Builder(everyMillis).setQuality(LocationRequest.QUALITY_BALANCED_POWER_ACCURACY).build()
                    manager.requestLocationUpdates(provider, request, context.mainExecutor, listener)
                } else {
                    manager.requestLocationUpdates(provider, everyMillis, metres, listener, Looper.getMainLooper())
                }
            }
        }
        return AutoCloseable { runCatching { manager.removeUpdates(listener) } }
    }

    // The phone's attitude as Android works it out from the magnetometer, the accelerometer and
    // the gyroscope; without a gyroscope, from the first two. Ten readings a second are enough
    // for a map, and the readings come on the UI thread as asked for.
    override fun compass(onHeading: (Float, Long) -> Unit): AutoCloseable? {
        val manager = sensors ?: return null
        val sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
            ?: return null
        val matrix = FloatArray(9)
        val vector = FloatArray(4)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                // The fifth value is how far off the direction may be, in radians, where the phone says so.
                if (event.values.size > 4 && event.values[4] > LOST) return
                // Some phones throw at a vector of more than four values.
                System.arraycopy(event.values, 0, vector, 0, 4)
                SensorManager.getRotationMatrixFromVector(matrix, vector)
                val heading = Compass.heading(matrix, activity()?.window?.decorView?.display?.rotation ?: 0) ?: return
                onHeading((heading + declination + 360f) % 360f, event.timestamp / 1_000_000)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (!manager.registerListener(listener, sensor, COMPASS_MICROS)) return null
        return AutoCloseable { manager.unregisterListener(listener) }
    }

    override fun open(link: String): Boolean {
        val activity = activity() ?: return false
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(link))
        return try {
            if (link.startsWith("geo:")) {
                // Any app that shows places, but not this one again.
                val chooser = Intent.createChooser(view, null)
                chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(activity, MapsActivity::class.java)))
                activity.startActivity(chooser)
            } else {
                activity.startActivity(view)
            }
            true
        } catch (e: ActivityNotFoundException) {
            tell(activity, NO_APP)
            false
        }
    }

    // The dark map: each tile decoded and drawn once through the colour matrix, into a bitmap
    // the frames draw as any other.
    override val darkTiles: (ByteArray) -> Image? = { bytes ->
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { light ->
            val dark = Bitmap.createBitmap(light.width, light.height, Bitmap.Config.ARGB_8888)
            Canvas(dark).drawBitmap(light, 0f, 0f, darkPaint)
            light.recycle()
            Image(dark.width, dark.height, dark)
        }
    }

    // The map itself: vector tiles drawn here, a tile at a time (VectorTiles.kt).
    override val drawTiles: (TilePicture) -> Image? = ::drawTile

    private val darkPaint = Paint().apply {
        // Android's matrix has its offsets in 0..255, the shared one in 0..1.
        val matrix = DarkMap.matrix.copyOf()
        for (row in 0 until 4) matrix[row * 5 + 4] *= 255f
        colorFilter = ColorMatrixColorFilter(ColorMatrix(matrix))
    }

    private companion object {
        const val FUSED = "fused"
        const val UPDATE_MILLIS = 2_000L
        const val UPDATE_METRES = 2f
        const val SELDOM_MILLIS = 20_000L
        const val FRESH_MILLIS = 10_000L
        const val LAST_KNOWN_MILLIS = 5 * 60_000L

        const val COMPASS_MICROS = 100_000

        // A sixth of a turn off is no direction any more.
        const val LOST = 1.05f

        // Metres a second: slower than this, a phone's bearing is noise.
        const val MOVING = 0.7f
    }
}
