package dev.kpui.examples.apps.native

import dev.kpui.Kpui
import dev.kpui.examples.apps.weather.GeoSphereWarnings
import dev.kpui.examples.apps.weather.OpenMeteo
import dev.kpui.examples.apps.weather.SampleWarnings
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WEATHER_AGENT
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.platform.httpGet
import dev.kpui.examples.platform.systemClock
import dev.kpui.native.application

/**
 * The weather app: Open-Meteo's forecasts and GeoSphere's warnings, or made-up ones with `--sample`.
 * It asks nothing of a server until the user has picked a place, and keeps the last forecast, which it
 * shows without a connection. Its places are kept with the JVM app's. The rain radar still needs the JVM.
 */
fun weather(args: Array<String>) {
    prepare()
    val get: suspend (String) -> String = { httpGet(it, WEATHER_AGENT).textOrThrow() }
    val model = if ("--sample" in args) {
        WeatherModel(SampleWeather(systemClock::now), warningService = SampleWarnings(systemClock::now))
    } else {
        WeatherModel(OpenMeteo(get), Kpui.settings("weather"), warningService = GeoSphereWarnings(get))
    }
    application {
        window(title = "Weather", width = 420, height = 820) { WeatherView(model) }.onClosed = model::release
        model.resume()
    }
}
