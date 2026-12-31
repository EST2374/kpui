package dev.kpui.examples.apps.native

import dev.kpui.SettingsStore
import dev.kpui.examples.apps.weather.SampleWarnings
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.kpuiTest
import dev.kpui.native.HeadlessWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import platform.posix.mkdir

/** The weather app as a program for Linux has it. */
class WeatherTest {
    // 6 December 2026, noon in Vienna.
    private val now = 1_796_554_800_000L

    @Test
    fun aPlaceIsSearchedAddedAndKeptForWithoutAConnection() = kpuiTest {
        val settings = SettingsStore.inMemory(emptyMap())
        val service = SampleWeather { now }
        val model = WeatherModel(service, settings, clock = { now }, warningService = SampleWarnings { now })
        val host = HeadlessWindow(420, 820, scale = 2f) { WeatherView(model) }
        model.resume()
        host.settle()
        // Nothing is asked before there is a place.
        assertEquals(0, service.fetches)
        picture(host, "weather-first")
        model.search("Graz")
        host.advance(2_000)
        host.settle()
        model.add(model.results.orEmpty().single())
        host.advance(2_000)
        assertTrue(host.shows("Graz"))
        assertEquals(1, service.fetches)
        host.settle()
        picture(host, "weather")
        assertEquals(1, model.warnings.size)
        assertTrue(host.shows("Orange wind warning · 1 more"), "the warning")
        val degrees = model.forecasts.values.single().now.temperature
        model.release()
        host.dispose()

        // The next start, offline, two hours later: the forecast is there, and the app says how old it is.
        service.offline = true
        val later = WeatherModel(service, settings, clock = { now + 2 * 3_600_000 })
        val again = HeadlessWindow(420, 820, scale = 2f) { WeatherView(later) }
        later.resume()
        again.advance(1_000)
        assertTrue(later.offline)
        assertEquals(degrees, later.forecasts.values.single().now.temperature)
        assertTrue(again.shows("Graz"))
        picture(again, "weather-offline")
        later.release()
        again.dispose()
    }

    // For looking at, in examples/apps-native/build/apps/.
    private fun picture(host: HeadlessWindow, name: String) {
        mkdir("build", 0x1FFu)
        mkdir("build/apps", 0x1FFu)
        assertTrue(host.screenshot("build/apps/$name.png"))
    }
}
