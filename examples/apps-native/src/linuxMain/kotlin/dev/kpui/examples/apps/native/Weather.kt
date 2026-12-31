package dev.kpui.examples.apps.native

import dev.kpui.Image
import dev.kpui.Kpui
import dev.kpui.examples.apps.maps.MapDefaults
import dev.kpui.examples.apps.maps.MapHttp
import dev.kpui.examples.apps.maps.TilePainter
import dev.kpui.examples.apps.maps.TilePicture
import dev.kpui.examples.apps.maps.TileStore
import dev.kpui.examples.apps.weather.DwdRadar
import dev.kpui.examples.apps.weather.GeoSphereRadar
import dev.kpui.examples.apps.weather.GeoSphereWarnings
import dev.kpui.examples.apps.weather.OpenMeteo
import dev.kpui.examples.apps.weather.RadarModel
import dev.kpui.examples.apps.weather.SampleRadar
import dev.kpui.examples.apps.weather.SampleWarnings
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WEATHER_AGENT
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.examples.platform.httpGet
import dev.kpui.examples.platform.systemClock
import dev.kpui.native.application
import kotlinx.cinterop.toKString
import platform.posix.getenv

/**
 * The weather app: Open-Meteo's forecasts, GeoSphere's warnings and the rain radar on OpenFreeMap's
 * map, or made-up ones with `--sample`. It asks nothing of a server until the user has picked a place
 * (of the radar's and the map's until its page is opened), and keeps the last forecast, which it
 * shows without a connection. Its places are kept with the JVM app's.
 */
fun weather(args: Array<String>) {
    prepare()
    val get: suspend (String) -> String = { httpGet(it, WEATHER_AGENT).textOrThrow() }
    val model = if ("--sample" in args) {
        WeatherModel(SampleWeather(systemClock::now), warningService = SampleWarnings(systemClock::now), radar = RadarModel(SampleRadar(systemClock::now)))
    } else {
        val radar = RadarModel(
            listOf(DwdRadar(get, systemClock::now), GeoSphereRadar(::fetchBytes)),
            tiles = RadarModel.ground(MapHttp { url, headers -> httpGet(url, MapDefaults.USER_AGENT, headers) }, mapStore(), ::drawTile),
        )
        WeatherModel(OpenMeteo(get), Kpui.settings("weather"), warningService = GeoSphereWarnings(get), radar = radar)
    }
    application {
        window(title = "Weather", width = 420, height = 820) { WeatherView(model) }.onClosed = model::release
        model.resume()
    }
}

private suspend fun fetchBytes(url: String): ByteArray {
    val answer = httpGet(url, WEATHER_AGENT)
    if (answer.status !in 200..299) throw IOException("HTTP ${answer.status}")
    return answer.body
}

/** Where the JVM's maps and weather keep their tiles; `null` for a user without a home. */
private fun mapStore(): TileStore? = getenv("HOME")?.toKString()?.takeIf { it.isNotEmpty() }?.let { TileStore(PosixFolder("$it/.cache/kpui-maps/tiles")) }

/** Draws one tile of the map; called off the UI thread, several at a time. */
internal fun drawTile(picture: TilePicture): Image = Image(picture.pixels, picture.pixels, TilePainter().paint(picture))
