package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.weather.WeatherWidgetKind
import dev.kpui.examples.apps.weather.WeatherWidget
import dev.kpui.examples.apps.weather.WeatherWidgetSettings
import dev.kpui.examples.apps.weather.WeatherWidgetLook
import dev.kpui.examples.apps.weather.OpenMeteo
import dev.kpui.examples.apps.weather.Place
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.Activity
import dev.kpui.examples.apps.weather.SceneEffect
import dev.kpui.examples.apps.weather.ScenePerson
import dev.kpui.examples.apps.weather.WeatherKind
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherPlatform
import dev.kpui.examples.apps.weather.WeatherScreen
import dev.kpui.examples.apps.weather.WeatherService
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.apps.weather.PrecipitationUnit
import dev.kpui.examples.apps.weather.TemperatureUnit
import dev.kpui.examples.apps.weather.WeatherUnits
import dev.kpui.examples.apps.weather.WindUnit
import dev.kpui.examples.apps.weather.degrees
import dev.kpui.examples.apps.weather.GeoSphereWarnings
import dev.kpui.examples.apps.weather.SampleWarnings
import dev.kpui.examples.apps.weather.WarningKind
import dev.kpui.examples.apps.weather.WarningLevel
import dev.kpui.examples.apps.weather.WarningService
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W5 of APPS-ROADMAP.md: the weather, its places, its search and what it keeps offline. */
class WeatherTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private var now = SampleDates.DEC_6_2026_NOON

    // The samples' day is a Sunday, when the scene's people have the day off; the next is a working day.
    private val MONDAY_NOON = SampleDates.DEC_6_2026_NOON + 86_400_000L
    private val service = SampleWeather { now }
    private val vienna = SampleWeather.PLACES[0]
    private val lisbon = SampleWeather.PLACES[4]
    private val graz = SampleWeather.PLACES[1]
    private val warnings = SampleWarnings { now }

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    /** Opens the app; with [location] it can ask for the phone's place, which the made-up user answers so. */
    private fun open(
        settings: SettingsStore = SettingsStore.inMemory(),
        location: PermissionState? = null,
        platform: WeatherPlatform = WeatherPlatform { Place("Graz", "Styria, Austria", 47.07, 15.44) },
        warningService: WarningService = WarningService.None,
        service: WeatherService = this.service,
    ): Pair<HeadlessWindow, WeatherModel> {
        lateinit var window: HeadlessWindow
        val asker = if (location == null) null else object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }
        val model = WeatherModel(service, settings, platform, asker, clock = { now }, warningService = warningService)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { WeatherView(model, animate = false) }
        var answer = location
        window.answerRequests = { request ->
            if (request is PermissionRequest) {
                // The dialog: a request that asks is granted.
                if (request.ask) answer = PermissionState.Granted
                PermissionAnswer(request.permissions.associateWith { answer ?: PermissionState.Granted })
            } else {
                request.fallback
            }
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    @Test
    fun theWidgetsShowTheWeatherOfThePlaceTheAppShows() {
        val (window, model) = open()
        model.add(SampleWeather.PLACES[0])
        window.advance(0)
        val place = model.place!!
        val forecast = model.forecasts.getValue(place.id)
        val temperature = degrees(forecast.now.temperature)
        fun widget(kind: WeatherWidgetKind, w: Int, h: Int, drawClock: Boolean = true): HeadlessWindow {
            val shown = HeadlessWindow(w, h) { WeatherWidget(place, forecast, kind, now, drawClock) }
            shown.renderFrame()
            return shown
        }
        val big = widget(WeatherWidgetKind.Forecast, 350, 170)
        assertTrue(big.shows(temperature) && big.shows(place.name) && big.shows(forecast.now.kind.label))
        assertTrue(big.shows(forecast.weekday(forecast.days[1])), "the next days")
        val spoken = big.semantics().let { it.node(it.roots.single())!!.label!! }
        assertTrue(spoken.startsWith("${place.name}, $temperature, ${forecast.now.kind.label}, "), spoken)
        assertTrue(". ${forecast.weekday(forecast.days[1])}, ${forecast.days[1].kind.label}, " in spoken, spoken)
        big.dispose()
        val small = widget(WeatherWidgetKind.Small, 165, 165)
        assertTrue(small.shows(temperature) && small.shows(place.name))
        assertFalse(small.shows(forecast.weekday(forecast.days[1])), "only the basics")
        small.dispose()
        val strip = widget(WeatherWidgetKind.Strip, 125, 60)
        assertTrue(strip.shows(temperature) && strip.shows(place.name), "one row, two cells")
        assertFalse(strip.shows(forecast.now.kind.label), "no room for the sky's name")
        strip.dispose()
        val clock = widget(WeatherWidgetKind.Clock, 350, 150)
        assertTrue(clock.shows(forecast.clock(now)) && clock.shows(temperature))
        clock.dispose()
        val system = widget(WeatherWidgetKind.Clock, 350, 150, drawClock = false)
        assertFalse(system.shows(forecast.clock(now)), "the home screen's own clock goes there")
        system.dispose()
        val empty = HeadlessWindow(165, 165) { WeatherWidget(null, null, WeatherWidgetKind.Small, now) }
        empty.renderFrame()
        // Lines are found one by one; on the small widget the hint takes two.
        assertTrue(empty.shows("Open Weather"))
        empty.dispose()
    }

    @Test
    fun aWidgetCanBeTransparentWithDarkType() {
        val (window, model) = open()
        model.add(SampleWeather.PLACES[0])
        window.advance(0)
        val place = model.place!!
        val forecast = model.forecasts.getValue(place.id)
        var chosen: WeatherWidgetLook? = null
        val settings = HeadlessWindow(390, 800) {
            WeatherWidgetSettings(WeatherWidgetKind.Forecast, place, forecast, now, WeatherWidgetLook()) { chosen = it }
        }
        settings.renderFrame()
        assertTrue(settings.shows(degrees(forecast.now.temperature)), "a preview")
        settings.clickText("Transparent")
        settings.clickText("Dark, for a bright wallpaper")
        settings.clickText("Done")
        assertEquals(WeatherWidgetLook(sky = false, dark = true), chosen)
        settings.dispose()
        // Kept as a line, and read back; a line it does not know is the default.
        assertEquals(chosen, WeatherWidgetLook.read(chosen!!.line()))
        assertEquals(WeatherWidgetLook(), WeatherWidgetLook.read(null))
        assertEquals(WeatherWidgetLook(), WeatherWidgetLook.read("whatever"))
    }

    @Test
    fun theScenesPersonFollowsTheDay() {
        fun at(h: Int, m: Int = 0, weekend: Boolean = false) = Activity.at(h * 60 + m, weekend)

        assertEquals(Activity.Sleep, at(3))
        assertEquals(Activity.WakeUp, at(6, 45))
        assertEquals(Activity.Breakfast, at(7, 30))
        assertEquals(Activity.ToWork, at(8, 10))
        assertEquals(Activity.Work, at(13))
        assertEquals(Activity.Home, at(17, 20))
        assertEquals(Activity.Sport, at(18, 30))
        assertEquals(Activity.Read, at(21))
        assertEquals(Activity.Sleep, at(23, 30), "and round again")

        // At the weekend nobody goes to work: a longer night, then out into the forest.
        assertEquals(Activity.Sleep, at(7, 30, weekend = true))
        assertEquals(Activity.WakeUp, at(8, 10, weekend = true))
        assertEquals(Activity.Breakfast, at(9, 30, weekend = true))
        assertEquals(Activity.Outing, at(10, weekend = true))
        assertEquals(Activity.Outing, at(13, weekend = true))
        assertEquals(Activity.Read, at(18, 30, weekend = true))
        assertEquals(Activity.Sleep, at(23, 30, weekend = true))
        for (minute in 0 until 24 * 60) {
            val day = Activity.at(minute, weekend = true)
            assertTrue(day != Activity.ToWork && day != Activity.Work && day != Activity.Home, "at minute $minute: $day")
        }
    }

    @Test
    fun theWeekendIsTheDayOfThePlace() {
        val vienna = OpenMeteo.read(SampleWeather.forecastText(vienna, now), fetched = now)
        val hour = 3_600_000L
        assertTrue(vienna.weekendAt(SampleDates.DEC_6_2026_NOON), "a Sunday")
        assertTrue(vienna.weekendAt(SampleDates.DEC_6_2026_NOON - 86_400_000L), "a Saturday")
        assertFalse(vienna.weekendAt(MONDAY_NOON))
        assertFalse(vienna.weekendAt(SampleDates.DEC_6_2026_NOON - 2 * 86_400_000L), "a Friday")
        // Half past eleven on Sunday night in Vienna, and half past twelve, which is Monday
        // there and still Sunday in Greenwich.
        assertTrue(vienna.weekendAt(SampleDates.DEC_6_2026_NOON + 10 * hour + hour / 2))
        assertFalse(vienna.weekendAt(SampleDates.DEC_6_2026_NOON + 11 * hour + hour / 2))
    }

    /** On Sunday afternoon two of them walk through the forest, in every weather (build/weather/weekend). */
    @Test
    @OptIn(InternalKpuiApi::class)
    fun atTheWeekendTheyWalkInTheForest() {
        val (window, model) = open()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val folder = java.io.File("build/weather/weekend").also { it.mkdirs() }
        fun picture(name: String): ByteArray {
            window.renderFrame()
            val picture = window.renderPng()
            java.io.File(folder, "$name.png").writeBytes(picture)
            return picture
        }
        fun green(): Int = window.window.scene.ops.filterIsInstance<DrawOp.Triangles>().sumOf { op ->
            (0 until op.count * 3).sumOf { k -> Color(op.colors[k]).let { maxOf(0, it.green - maxOf(it.red, it.blue)) } }
        }
        for (hour in listOf(-2, 1, 2)) {
            now = SampleDates.DEC_6_2026_NOON + hour * 3_600_000L
            model.refresh()
            window.advance(60_000)
            val pictures = ScenePerson.entries.map { person ->
                model.usePerson(person)
                picture("at${13 + hour}-${person.name.lowercase()}").contentHashCode()
            }
            assertEquals(pictures.size, pictures.toSet().size, "at ${13 + hour} o'clock everyone walks with somebody else")
            val triangles = window.window.scene.ops.filterIsInstance<DrawOp.Triangles>().sumOf { it.count }
            assertTrue(triangles > 5_000, "the forest at ${13 + hour} o'clock: $triangles triangles")
        }
        for (effect in SceneEffect.entries) {
            model.sceneEffect = effect
            picture("at15-${effect.name.lowercase()}")
        }
        model.sceneEffect = SceneEffect.Cloudy
        window.renderFrame()
        val overcast = green()
        model.sceneEffect = SceneEffect.Snow
        window.renderFrame()
        assertTrue(green() < overcast * 0.8f, "snow lies in the forest too")
        model.sceneEffect = SceneEffect.Auto
        // The same hour on Monday is at work.
        val sunday = picture("sunday-at15")
        now = MONDAY_NOON + 3 * 3_600_000L
        model.refresh()
        window.advance(60_000)
        assertFalse(sunday.contentEquals(picture("monday-at15")), "Monday afternoon is at work")
    }

    @Test
    @OptIn(InternalKpuiApi::class)
    fun theScenesGroundIsDrawnIn3dAtEveryHour() {
        // Noon in Vienna is one o'clock; these hours are each of the person's activities there.
        val (window, model) = open()
        model.add(vienna)
        window.advance(0)
        val costs = ArrayList<Long>()
        window.window.onFrameStats = { costs.add(it.paintNanos) }
        for (hour in listOf(-10, -6, -5, -4, 0, 4, 5, 8)) {
            now = MONDAY_NOON + hour * 3_600_000L
            model.refresh()
            window.advance(60_000)
            // A few frames, the scene's paint measured once the JIT has warmed up.
            repeat(20) { window.window.refresh(); window.renderFrame() }
            val triangles = window.window.scene.ops.filterIsInstance<DrawOp.Triangles>().sumOf { it.count }
            // Each of the scenes from Blender has a few thousand corners in sight.
            assertTrue(triangles > 5_000, "at ${13 + hour} o'clock: $triangles triangles")
        }
        window.window.onFrameStats = null
        println("WEATHER page paint with the 3D scene, median: ${costs.takeLast(100).sorted()[50] / 1000} µs")
    }

    @Test
    fun everyPlaceHasSomebodyOfItsOwnUntilOneIsPicked() {
        val settings = SettingsStore.inMemory()
        val (window, model) = open(settings)
        model.add(vienna)
        model.add(graz)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(listOf(ScenePerson.Mila, ScenePerson.Noah), listOf(vienna, graz).map { model.personAt(it.id) })
        model.openPlaces()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.scroll(195f, 400f, 0f, 3000f)
        window.renderFrame()
        window.click("person-Emil")
        window.renderFrame()
        assertEquals(ScenePerson.Emil, model.personAt(vienna.id))
        assertEquals(ScenePerson.Emil, model.personAt(graz.id))
        window.screenshot(java.io.File("build/weather/scene-choices.png").also { it.parentFile.mkdirs() })
        // Kept for the next start, and given up again.
        assertEquals(ScenePerson.Emil, WeatherModel(service, settings, clock = { now }).scenePerson)
        window.click("person-none")
        assertNull(model.scenePerson)
        assertNull(WeatherModel(service, settings, clock = { now }).scenePerson)
    }

    @Test
    fun everyoneIsInEveryScene() {
        // Each of the people at each hour is another picture (build/weather/people).
        val (window, model) = open()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val folder = java.io.File("build/weather/people").also { it.mkdirs() }
        for (hour in listOf(-10, -6, -5, 0, 5, 8)) {
            now = MONDAY_NOON + hour * 3_600_000L
            model.refresh()
            window.advance(60_000)
            val pictures = ScenePerson.entries.map { person ->
                model.usePerson(person)
                window.renderFrame()
                val picture = window.renderPng()
                java.io.File(folder, "at${13 + hour}-${person.name.lowercase()}.png").writeBytes(picture)
                picture.contentHashCode()
            }
            assertEquals(pictures.size, pictures.toSet().size, "at ${13 + hour} o'clock everyone looks different")
        }
    }

    /** Snow makes the ground, the bushes and the trees white (build/weather/snow). */
    @Test
    fun snowLiesOnEverythingOutside() {
        val (window, model) = open()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val folder = java.io.File("build/weather/snow").also { it.mkdirs() }
        for (hour in listOf(-5, 0, 5, 8)) {
            now = MONDAY_NOON + hour * 3_600_000L
            model.refresh()
            window.advance(60_000)
            // How much greener than red what the 3D scene draws is, in all.
            fun green(effect: SceneEffect): Int {
                model.sceneEffect = effect
                window.renderFrame()
                window.screenshot(java.io.File(folder, "at${13 + hour}-${effect.name.lowercase()}.png"))
                return window.window.scene.ops.filterIsInstance<DrawOp.Triangles>().sumOf { op ->
                    (0 until op.count * 3).sumOf { k -> Color(op.colors[k]).let { maxOf(0, it.green - maxOf(it.red, it.blue)) } }
                }
            }
            val overcast = green(SceneEffect.Cloudy)
            val snowy = green(SceneEffect.Snow)
            assertTrue(snowy < overcast * 0.8f, "at ${13 + hour} o'clock the green goes from $overcast to $snowy")
        }
    }

    @Test
    fun theSceneMovesWhileItIsSeenAndDrawsNothingOutOfSight() {
        val model = WeatherModel(service, SettingsStore.inMemory(), clock = { now })
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { WeatherView(model) }
        host = window
        model.resume()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        model.sceneEffect = SceneEffect.Cloudy
        // Where the clouds are: the soft shapes of the scene.
        fun clouds(scene: Scene) = scene.ops.filterIsInstance<DrawOp.Shadow>().filter { it.shadow.blur == 30f }.map { it.bounds.x }
        fun ground(scene: Scene) = scene.ops.filterIsInstance<DrawOp.Triangles>().sumOf { it.count }
        val first = clouds(window.renderFrame())
        assertEquals(8, first.size, "a lid of clouds")
        // The scene's time is that of the frames it is painted in: clouds drift on with them.
        repeat(24) { window.advance(1000L / 24); window.renderFrame() }
        val later = window.renderFrame()
        val drifted = clouds(later).zip(first).map { (now, before) -> now - before }
        assertTrue(drifted.all { it > 2.5f && it < 7.5f }, "3 to 7 px in a second: $drifted")
        assertTrue(ground(later) > 300)
        // Scrolled away, it is left out of the frame: no sky, no ground, nothing to draw.
        window.window.scroll(195f, 400f, 0f, 3000f)
        window.advance(100)
        val away = window.renderFrame()
        assertEquals(0, ground(away))
        assertEquals(emptyList(), clouds(away))
        // And back in sight it goes on from where it was, not from where the time has gone.
        window.advance(60_000)
        window.window.scroll(195f, 400f, 0f, -3000f)
        val back = window.renderFrame()
        assertTrue(ground(back) > 300)
        val since = clouds(back).zip(clouds(later)).map { (now, before) -> now - before }
        assertTrue(since.all { it >= 0f && it < 2f }, "a pause is not caught up: $since")
    }

    @Test
    fun theSceneIsPicturedAtTheHoursOfTheDayInEveryWeather() {
        // Pictures to look at and to compare before and after a change to how the scene is
        // drawn (build/weather/scenes): asleep at three, on the train, at work, out for a run
        // and reading, each in every weather the scene can be set to.
        val (window, model) = open()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val folder = java.io.File("build/weather/scenes")
        folder.mkdirs()
        for (hour in listOf(-10, -5, 0, 5, 8)) {
            now = MONDAY_NOON + hour * 3_600_000L
            model.refresh()
            window.advance(60_000)
            for (effect in SceneEffect.entries) {
                model.sceneEffect = effect
                window.renderFrame()
                val file = java.io.File(folder, "at${13 + hour}-${effect.name.lowercase()}.png")
                window.screenshot(file)
                assertTrue(file.length() > 10_000, "$file is a picture")
            }
        }
        model.sceneEffect = SceneEffect.Auto
    }

    @Test
    fun readsOpenMeteosForecastAndPlaces() {
        val forecast = OpenMeteo.read(SampleWeather.forecastText(vienna, now), fetched = now)
        assertEquals(3600, forecast.offset)
        assertEquals(240, forecast.hours.size)
        assertEquals(10, forecast.days.size)
        assertEquals(24, forecast.nextHours().size)
        // Noon UTC is one o'clock in Vienna, the hour under way first.
        assertEquals(13, forecast.hourOf(forecast.nextHours().first().time))
        assertEquals("Sun", forecast.weekday(forecast.today!!))
        assertEquals("7:25", forecast.clock(forecast.today!!.sunrise))
        TimeStyle.twelveHours = { true }
        try {
            assertEquals("7:25 AM", forecast.clock(forecast.today!!.sunrise), "as the phone's own clock writes it")
        } finally {
            TimeStyle.twelveHours = { false }
        }
        assertTrue(forecast.days.all { it.high >= it.low })

        val places = OpenMeteo.readPlaces(
            """{"results":[{"id":1,"name":"Köln","latitude":50.94,"longitude":6.96,"country":"Deutschland",""" +
                """"admin1":"Nordrhein-Westfalen"},{"name":"Wien","latitude":48.21,"longitude":16.37,"country":"Österreich","admin1":"Wien"}],""" +
                """"generationtime_ms":0.5}""",
        )
        assertEquals(listOf("Köln", "Wien"), places.map { it.name })
        assertEquals("Nordrhein-Westfalen, Deutschland", places[0].region)
        // A state of the town's own name is said once.
        assertEquals("Österreich", places[1].region)
        assertEquals(emptyList(), OpenMeteo.readPlaces("""{"generationtime_ms":0.3}"""))
    }

    @Test
    fun rainInTheNextTwoHoursIsSaidByTheQuarter() {
        fun forecast(vararg rain: Double) =
            OpenMeteo.read(SampleWeather.forecastText(vienna, now, List(16) { rain.getOrElse(it) { 0.0 } }), fetched = now)
        fun line(vararg rain: Double, at: Long = now): String? =
            forecast(*rain).let { f -> f.rainSoon(at).takeIf { it.isNotEmpty() }?.let(f::rainLine) }

        // Noon UTC is one o'clock in Vienna; the service's times are the ends of the quarters.
        assertEquals(now, forecast(0.2).quarters.first().time)
        assertNull(line(), "dry: nothing to say")
        assertNull(line(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.5), "rain after the two hours is the hours' to tell")
        assertEquals("Rain stops around 13:30", line(0.4, 0.2))
        assertEquals("Rain from around 13:45", line(0.0, 0.0, 0.0, 0.3, 0.3))
        assertEquals("Rain stops around 13:15, more from 14:00", line(0.4, 0.0, 0.0, 0.0, 0.6))
        assertEquals("Rain until at least 15:00", line(*DoubleArray(16) { 0.3 }))
        // The quarters go by while the forecast is kept, and one too old says nothing.
        assertEquals("Rain from around 13:45", line(0.4, 0.0, 0.0, 0.3, at = now + 20 * 60_000L))
        assertNull(line(*DoubleArray(16) { 0.3 }, at = now + 200 * 60_000L))
        // Forecasts kept before the app asked for the quarters read as before.
        val old = SampleWeather.forecastText(vienna, now).replace("minutely_15", "left_out")
        assertTrue(OpenMeteo.read(old, fetched = now).quarters.isEmpty())
        assertTrue("minutely_15=precipitation,snowfall" in OpenMeteo.forecastUrl(vienna))
    }

    @Test
    fun rainThatIsLikelyTomorrowSaysSo() {
        val forecast = OpenMeteo.read(SampleWeather.forecastText(vienna, now), fetched = now)
        val hour = 3_600_000L
        // Noon UTC, one o'clock in Vienna, and rain most likely so many hours later.
        fun line(later: Int, chance: Int = 80): String? {
            val hours = forecast.nextHours().mapIndexed { i, it -> it.copy(time = now + i * hour, rain = if (i == later) chance else 10) }
            return forecast.likelyRain(hours, now)
        }
        assertEquals("Rain likely around 18:00", line(5))
        assertEquals("Rain likely around 23:00", line(10))
        assertEquals("Rain likely around 0:00 tomorrow", line(11))
        assertEquals("Rain likely around 11:00 tomorrow", line(22))
        assertNull(line(5, chance = 40), "less likely than not")
        assertNull(forecast.likelyRain(emptyList(), now))
        assertEquals(listOf("today", "tomorrow", "Tuesday"), listOf(0, 24, 48).map { forecast.dayWord(now + it * hour, now) })
        // The page says it under the scene, on the day the user reads it.
        val (window, model) = open()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val shown = model.forecasts.getValue(vienna.id)
        val expected = shown.likelyRain(shown.nextHours(), now)
        assertTrue(window.find { it.text?.contains(expected ?: ". Low ") == true }.isNotEmpty(), "$expected")
    }

    @Test
    fun aLowThatComesTomorrowSaysSo() {
        val (window, model) = open()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val forecast = model.forecasts.getValue(vienna.id)
        val coldest = forecast.nextHours().minBy { it.temperature }
        // Over the hours stands today's low; from noon on, the next hours' comes the morning after.
        assertEquals("tomorrow", forecast.dayWord(coldest.time, now))
        assertTrue(window.shows("Low ${model.units.degrees(coldest.temperature)} tomorrow."))
    }

    @Test
    fun theAgeOfTheForecastGoesOnWhileThePageStaysOpen() {
        val model = WeatherModel(service, SettingsStore.inMemory(), clock = { now })
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { WeatherView(model) }
        host = window
        model.resume()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Updated just now"))
        now += 5 * 60_000L
        window.advance(60_000)
        assertTrue(window.shows("Updated 5 min ago"), "nobody came back to the app or fetched anything")
    }

    @Test
    fun theWordsOfAPageWithoutPlacesStandAboveTheUnits() {
        val (window, model) = open()
        model.openPlaces()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.settle()
        val hint = window.find { it.text == "Find a town by its name to add it." }.single().bounds
        val words = window.find { it.text == "No places yet." }.single().bounds
        val units = window.find { it.text == "Units" }.single().bounds
        // The card begins 16 above its title, and keeps 16 from what is over it.
        assertTrue(hint.y + hint.height + 32f <= units.y, "$hint is over $units")
    }

    @Test
    fun theRainOfTheNextTwoHoursHasACardWhileThereIsSome() {
        val (window, model) = open()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertFalse(window.shows("Next two hours"), "Vienna stays dry")
        // A shower in Lisbon, snow in Graz.
        for ((name, says) in listOf("Lisbon" to "Rain stops around", "Graz" to "Snow stops around")) {
            model.add(SampleWeather.PLACES.first { it.name == name })
            window.advance(Nav.SLIDE_MILLIS.toLong())
            assertTrue(window.scrollUntil("Next two hours"), "$name has the card")
            window.window.scroll(195f, 400f, 0f, 200f)
            window.renderFrame()
            assertTrue(window.find { it.text?.startsWith(says) == true }.isNotEmpty(), "$name: $says")
            java.io.File("build/weather").mkdirs()
            window.screenshot(java.io.File("build/weather/rain-${name.lowercase()}.png"))
            window.toTop()
        }
    }

    @Test
    fun weatherCodesAndDegrees() {
        assertEquals(WeatherKind.Clear, WeatherKind.of(0))
        assertEquals(WeatherKind.Fog, WeatherKind.of(48))
        assertEquals(WeatherKind.Showers, WeatherKind.of(81))
        assertEquals(WeatherKind.Thunder, WeatherKind.of(99))
        assertEquals(WeatherKind.Overcast, WeatherKind.of(42))
        assertFalse(WeatherKind.Overcast.wet)
        assertTrue(WeatherKind.Drizzle.wet)
        assertEquals("−3°", degrees(-2.6))
        assertEquals("0°", degrees(-0.4))
        assertEquals("12°", degrees(11.5))
    }

    @Test
    fun readsGeoSphereWarnings() {
        // An answer as the service gave it for Graz on a calm day (its outline cut short).
        val calm = "{\"type\":\"Feature\",\"geometry\":{\"type\":\"MultiPolygon\",\"coordinates\":[]}," +
            "\"properties\":{\"location\":{\"type\":\"Municipal\",\"properties\":{\"gemeindenr\":60101,\"name\":\"Graz\",\"urlname\":\"graz\"}},\"warnings\":[]}}"
        assertEquals(emptyList(), GeoSphereWarnings.parse(calm))
        val stormy = GeoSphereWarnings.parse(SampleWarnings.text(graz, now))
        assertEquals(listOf(WarningKind.Wind to WarningLevel.Orange, WarningKind.BlackIce to WarningLevel.Yellow), stormy.map { it.kind to it.level })
        val wind = stormy.first()
        assertEquals(now / 3_600_000 * 3_600_000 - 3_600_000, wind.start, "Unix seconds as text")
        assertEquals("Branches may break off and loose objects be blown about.\nDelays in traffic are possible.", wind.impacts)
        // Without `rawinfo`, the times are Vienna's clock; a red heat warning.
        val local = "{\"properties\":{\"warnings\":[{\"properties\":{\"warntypid\":6,\"warnstufeid\":3," +
            "\"begin\":\"06.07.2026 12:00\",\"end\":\"07.07.2026 20:00\",\"text\":\" Heat \\r\\n\\n up to 37 °C \"}}]}}"
        val heat = GeoSphereWarnings.parse(local).single()
        assertEquals(WarningKind.Heat to WarningLevel.Red, heat.kind to heat.level)
        assertEquals(java.time.Instant.parse("2026-07-06T10:00:00Z").toEpochMilli(), heat.start, "summer time in Vienna")
        assertEquals("Heat\nup to 37 °C", heat.text)
        // A place that is no municipality of Austria is an error.
        assertTrue(runCatching { GeoSphereWarnings.parse("{\"type\":\"Error\",\"msg\":\"Could not find municipal for coords.\"}") }.isFailure)
        val geo = GeoSphereWarnings { "" }
        assertTrue(geo.covers(graz) && geo.covers(vienna))
        assertFalse(geo.covers(lisbon) || geo.covers(SampleWeather.PLACES[3]), "Lisbon and Berlin are not asked about")
        assertEquals("https://warnungen.zamg.at/wsapp/api/getWarningsForCoords?lon=15.44&lat=47.07&lang=en", GeoSphereWarnings.url(graz))
    }

    @Test
    fun thePlaceIsAskedAboutToAKilometre() {
        val exact = Place("Home", "", 48.2083537, 16.3725042, here = true)
        // Some 300 m to the north-east, in the same hundredth of a degree.
        val near = Place("Corner", "", 48.2101234, 16.3741234, here = true)
        val south = Place("Farm", "", -33.8567844, -0.0012345)
        val decimals = Regex("""(?:latitude|longitude|lat|lon)=(-?[0-9.E-]+)""")
        for (url in listOf<(Place) -> String>(OpenMeteo::forecastUrl, GeoSphereWarnings::url)) {
            for (place in listOf(exact, near, south)) {
                val said = decimals.findAll(url(place)).map { it.groupValues[1] }.toList()
                assertEquals(2, said.size, "a latitude and a longitude in ${url(place)}")
                assertTrue(said.all { Regex("""-?\d+\.\d{1,2}""").matches(it) }, "$said has two decimals at most")
            }
            assertEquals(url(exact), url(near), "a few hundred metres are not told")
        }
        assertTrue("latitude=48.21&longitude=16.37&" in OpenMeteo.forecastUrl(exact))
        // What the user reads stays, and rounding twice changes nothing.
        assertEquals(Place("Home", "", 48.21, 16.37, here = true), exact.rounded())
        assertEquals(exact.rounded(), exact.rounded().rounded())
    }

    @Test
    fun theServicesAreAskedWithARoundedPlace() {
        val asked = ArrayList<String>()
        val get: suspend (String) -> String = { url ->
            asked += url
            if ("open-meteo" in url) SampleWeather.forecastText(vienna, now) else """{"properties":{"warnings":[]}}"""
        }
        val found = Place("Vienna", "Austria", 48.2083537, 16.3725042)
        val (window, model) = open(
            location = PermissionState.Granted, platform = WeatherPlatform { found },
            service = OpenMeteo(get), warningService = GeoSphereWarnings(get),
        )
        window.settle()
        assertEquals("Vienna", model.here?.name)
        assertEquals(2, asked.size, "the forecast and the warnings: $asked")
        assertTrue(asked.none { "48.208" in it || "16.372" in it }, "$asked")
    }

    @Test
    fun viennasTimeIsThatOfTheZone() {
        val zone = java.time.ZoneId.of("Europe/Vienna")
        // Every quarter of an hour of two years, the four changes of the clock among them.
        var at = java.time.LocalDateTime.of(2026, 1, 1, 0, 0)
        while (at.year < 2028) {
            val date = CalendarDate(at.year, at.monthValue, at.dayOfMonth)
            assertEquals(at.atZone(zone).toInstant().toEpochMilli(), GeoSphereWarnings.viennaMillis(date, at.hour * 60 + at.minute), "$at")
            at = at.plusMinutes(15)
        }
        // A date that is none leaves the warning out.
        val wrong = "{\"properties\":{\"warnings\":[{\"properties\":{\"begin\":\"31.02.2026 12:00\",\"end\":\"07.07.2026 20:00\"}}]}}"
        assertEquals(emptyList(), GeoSphereWarnings.parse(wrong))
    }

    // The scene and the next hours fill a phone's screen; the cards are under them.
    private fun HeadlessWindow.toCards() {
        toTop()
        window.scroll(195f, 400f, 0f, 560f)
        renderFrame()
    }

    // Scrolls the page down in small steps until [text] shows; whether it did.
    private fun HeadlessWindow.scrollUntil(text: String): Boolean {
        repeat(40) {
            if (shows(text)) return true
            window.scroll(195f, 400f, 0f, 60f)
            renderFrame()
        }
        return shows(text)
    }

    private fun HeadlessWindow.toTop() {
        // Past the wheel's latch, so the wheel finds the page under it again.
        advance(1000)
        window.scroll(195f, 400f, 0f, -5000f)
        renderFrame()
    }

    @Test
    fun theChanceOfRainIsOnTheHoursCardHoweverLongItsTitle() {
        // As wide as a small phone, where "Partly cloudy. Low 4°. Rain likely around 1:00 tomorrow."
        // takes two lines: the card was as high as with one, and cut off its last line.
        var twoLines = 0
        for (place in SampleWeather.PLACES) {
            val model = WeatherModel(SampleWeather { now }, clock = { now })
            val window = HeadlessWindow(320, 800, clock = VirtualClock()) { WeatherView(model, animate = false) }
            try {
                model.add(place)
                window.advance(Nav.SLIDE_MILLIS.toLong())
                window.renderFrame()
                // What is found is the title's first line: one that ends within the sentence has a second.
                if (window.find { it.text?.contains(". Low ") == true }.single().text?.trimEnd()?.endsWith(".") == false) twoLines++
                val row = window.boundsOf("hours-row")
                val chances = window.find { it.text?.endsWith("%") == true && it.bounds.y < row.bottom + 40f && it.bounds.x in 0f..320f }
                assertTrue(chances.isNotEmpty(), "${place.name}'s hours have their chance of rain")
                for (chance in chances) assertTrue(chance.bounds.bottom <= row.bottom + 0.5f, "in ${place.name} the chance of rain is on the card: ${chance.bounds} in $row")
            } finally {
                window.dispose()
                model.release()
            }
        }
        assertTrue(twoLines > 0, "a place's title takes two lines")
    }

    @Test
    fun theHoursAndTheDaysHaveRoomForLargerText() {
        // On a phone set to larger text the hours keep their last line, the chance of rain, do
        // not run into each other, and a day of the ten stays on one line. Tall enough for the
        // cards under the hours to be seen too.
        val model = WeatherModel(SampleWeather { now }, clock = { now })
        val window = HeadlessWindow(390, 1900, clock = VirtualClock()) { WeatherView(model, animate = false) }
        // From the hours' last line to the title of the card under them: the room under the
        // line, the space between the cards, and the next card's own.
        fun check(what: String): Float {
            window.advance(0)
            window.renderFrame()
            val chances = window.find { it.text?.endsWith("%") == true && it.text!!.length <= 4 }.take(6)
            val next = window.find { it.text == "10 days" }.single()
            assertEquals(6, chances.size, what)
            for (chance in chances) {
                // The text's baseline and the row's edge are each put on a whole pixel, which with some
                // fonts leaves up to one of the empty part under the digits outside.
                assertEquals(chance.bounds.height, chance.visibleBounds.height, 1.01f, "$what: ${chance.text} is cut off")
                assertTrue(next.bounds.top - chance.bounds.bottom >= 24f + CARD_GAP, "$what: ${chance.text} ends at ${chance.bounds.bottom}, the next card's title begins at ${next.bounds.top}")
            }
            return next.bounds.top
        }
        try {
            model.add(vienna)
            window.advance(Nav.SLIDE_MILLIS.toLong())
            val designed = check("as designed")
            // As linear as Android was, and as Android 14 and later scale `sp`: small text by the
            // whole factor, large text less, a 100 px word not at all.
            val curves = listOf(1.15f, 1.3f, 1.5f, 2f).flatMap { larger ->
                listOf(
                    "text $larger times as large" to FontScale { it * larger },
                    "text $larger times as large below 20 px only" to FontScale { size ->
                        if (size <= 20f) size * larger else size + (100f - size) / 80f * 20f * (larger - 1f)
                    },
                )
            }
            for ((what, curve) in curves) {
                SystemAppearance.fontScale = curve
                window.window.refresh()
                assertTrue(check(what) > designed, "the page makes room")
                // The hours stay apart, and "Today" on one line as the days after it.
                val now = window.find { it.text == "Now" }.single().bounds
                val next = window.find { it.text == "14:00" }.first().bounds
                assertTrue(now.right < next.left, "$what: Now ends at ${now.right}, 14:00 begins at ${next.left}")
                val day = window.find { it.text == "Mon" }.first().bounds.height
                assertEquals(day, window.find { it.text == "Today" }.single().bounds.height, what)
                // A chance of rain is smaller text than the day's name: on one line it is lower.
                val chance = window.find { it.text == "72%" }.first().bounds.height
                assertTrue(chance < day, "$what: a day's chance of rain on one line, $chance high beside $day")
            }
            SystemAppearance.fontScale = FontScale.Unscaled
            window.window.refresh()
            assertEquals(designed, check("as designed again"))
        } finally {
            SystemAppearance.fontScale = FontScale.Unscaled
            window.dispose()
        }
    }

    @Test
    fun theCardsOfThePageAreOneSet() {
        // Tall enough for the whole page: the hours over the scene, the days and the details
        // under it.
        val model = WeatherModel(SampleWeather { now }, clock = { now })
        val window = HeadlessWindow(390, 1900, clock = VirtualClock()) { WeatherView(model, animate = false) }
        try {
            model.add(vienna)
            window.advance(Nav.SLIDE_MILLIS.toLong())
            val picture = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(window.renderPng()))
            fun light(x: Int, y: Int): Int {
                val argb = picture.getRGB(x, y)
                return ((argb shr 16) and 0xFF) + ((argb shr 8) and 0xFF) + (argb and 0xFF)
            }
            // Every card is the same pane of glass, so each has the same fine bright edge, 12 px
            // from the page's: down the page, the stretches where that column is brighter than
            // the pane beside it are the cards' straight left edges, between their round corners.
            val edges = ArrayList<IntRange>()
            var from = -1
            for (y in 0 until picture.height) {
                val edge = light(12, y) - light(15, y) > 12
                if (edge && from < 0) from = y
                if (!edge && from >= 0) {
                    if (y - from >= 16) edges.add(from until y)
                    from = -1
                }
            }
            assertEquals(5, edges.size, "the hours, the days and three rows of details: $edges")
            // Corners of the same size and the same space between the cards.
            val between = edges.zipWithNext { above, below -> below.first - above.last - 1 }
            // To a pixel: where a corner's arc leaves the column is rounded to one.
            assertTrue(between.all { kotlin.math.abs(it - between[0]) <= 1 }, "the same space between all of them: $between of $edges")
            // The gap of cards and, on each side of it, the part of a corner of 20 that leaves the column.
            val gap = CARD_GAP.toInt()
            assertTrue(between[0] in gap + 20..gap + 40, "$gap px and two corners: $between")
            java.io.File("build/weather").mkdirs()
            window.screenshot(java.io.File("build/weather/cards.png"))
        } finally {
            window.dispose()
        }
    }

    @Test
    fun thePagesTypeIsWhiteInLightAndDarkMode() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            val model = WeatherModel(SampleWeather { now }, clock = { now })
            val window = HeadlessWindow(390, 1900, clock = VirtualClock()) {
                WeatherView(model, dev.kpui.examples.apps.weather.weatherThemes(mode), animate = false)
            }
            try {
                model.add(vienna)
                window.advance(Nav.SLIDE_MILLIS.toLong())
                val picture = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(window.renderPng()))
                // The days and the values under them name no colour of their own.
                for (text in listOf("Today", "Mon", "82%")) {
                    val box = window.find { it.text == text }.first().bounds
                    val darkest = (box.left.toInt() until box.right.toInt()).minOf { x ->
                        (box.top.toInt() until box.bottom.toInt()).minOf { y -> java.awt.Color(picture.getRGB(x, y)).green }
                    }
                    assertTrue(darkest > 60, "$text in $mode has type darker than the card: $darkest")
                }
            } finally {
                window.dispose()
            }
        }
    }

    @Test
    fun theQuietTypeOverTheSkyAndOnTheGlassCanBeRead() {
        // Small white type over a sky by day and on a pane over the light meadow: 4.5:1 (WCAG
        // AA), measured in the picture, under every sky the scene can be given.
        val model = WeatherModel(SampleWeather { now }, clock = { now })
        val window = HeadlessWindow(390, 1900, clock = VirtualClock()) { WeatherView(model, animate = false) }
        fun channel(value: Double): Double = (value / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        fun luminance(rgb: DoubleArray) = 0.2126 * channel(rgb[0]) + 0.7152 * channel(rgb[1]) + 0.0722 * channel(rgb[2])
        try {
            model.add(vienna)
            window.advance(Nav.SLIDE_MILLIS.toLong())
            java.io.File("build/weather").mkdirs()
            for (effect in listOf(SceneEffect.Auto, SceneEffect.Clear, SceneEffect.Cloudy, SceneEffect.Rain, SceneEffect.Snow)) {
                model.sceneEffect = effect
                val picture = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(window.renderPng()))
                window.screenshot(java.io.File("build/weather/type-${effect.name.lowercase()}.png"))
                // What the type lies on: the picture just beside its box, left and right of it.
                fun contrast(box: Rect): Double {
                    val ground = DoubleArray(3)
                    var count = 0
                    for (y in box.top.toInt() until box.bottom.toInt()) {
                        for (x in (box.left.toInt() - 6 until box.left.toInt() - 2) + (box.right.toInt() + 2 until box.right.toInt() + 6)) {
                            val color = java.awt.Color(picture.getRGB(x, y))
                            ground[0] += color.red.toDouble(); ground[1] += color.green.toDouble(); ground[2] += color.blue.toDouble()
                            count++
                        }
                    }
                    for (i in 0 until 3) ground[i] /= count
                    val alpha = dev.kpui.examples.apps.weather.GLASS_MUTED.toDouble()
                    val type = DoubleArray(3) { ground[it] + (255.0 - ground[it]) * alpha }
                    return (luminance(type) + 0.05) / (luminance(ground) + 0.05)
                }
                val quiet = mapOf(
                    "when it was updated" to window.find { it.text?.startsWith("Updated") == true }.single(),
                    "what the hours bring" to window.find { it.text?.contains(". Low ") == true }.single(),
                    "an hour" to window.find { it.text?.matches(Regex("\\d\\d:00")) == true }.first(),
                    "a chance of rain" to window.find { it.text?.endsWith("%") == true }.first(),
                    "the days' title" to window.find { it.text == "10 days" }.single(),
                )
                for ((what, found) in quiet) {
                    val ratio = contrast(found.bounds)
                    assertTrue(ratio >= 4.5, "$what (${found.text}) under ${effect.label}: ${"%.2f".format(ratio)}:1")
                }
            }
        } finally {
            window.dispose()
        }
    }

    @Test
    fun theHoursLieOnGlassOverTheSceneWhoseWeatherCanBePicked() {
        val (window, model) = open()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        java.io.File("build/weather").mkdirs()
        window.screenshot(java.io.File("build/weather/scene-auto.png"))
        // On the card a line of what is coming as its title, then each hour with its chance of rain.
        assertTrue(window.find { it.text?.contains(". Low ") == true }.isNotEmpty(), "the summary of the hours")
        assertTrue(window.shows("Now"))
        assertTrue(window.find { it.text?.endsWith("%") == true }.isNotEmpty(), "the chance of rain per hour")
        java.io.File("build/weather").mkdirs()
        // The scene in each weather, then the choice of it at the end of the places.
        for (effect in listOf(SceneEffect.Clear, SceneEffect.Cloudy, SceneEffect.Rain, SceneEffect.HeavyRain)) {
            model.sceneEffect = effect
            window.renderFrame()
            window.screenshot(java.io.File("build/weather/scene-${effect.name.lowercase()}.png"))
        }
        model.sceneEffect = SceneEffect.Auto
        model.openPlaces()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.scroll(195f, 400f, 0f, 3000f)
        window.renderFrame()
        window.click("effect-HeavyRain")
        window.renderFrame()
        assertEquals(SceneEffect.HeavyRain, model.sceneEffect)
    }

    @Test
    fun warningsShowForThePlaceAndAreKeptUntilTheyAreOver() {
        java.io.File("build/weather").mkdirs()
        val settings = SettingsStore.inMemory()
        val (window, model) = open(settings, warningService = warnings)
        model.add(lisbon)
        window.advance(0)
        assertEquals(0, warnings.fetches, "nobody is asked about Lisbon")
        window.toCards()
        assertFalse(window.shows("2 warnings"))
        model.add(graz)
        window.advance(0)
        assertEquals(1, warnings.fetches)
        window.toTop()
        assertTrue(window.shows("Orange wind warning · 1 more"), "the most severe one under the weather now")
        // A tap goes to the card and opens it there; a tap on it closes it again.
        window.click("warning-line")
        repeat(30) { window.advance(16); window.renderFrame() }
        assertTrue(window.shows("What to expect"))
        window.screenshot(java.io.File("build/weather/weather-warning-line-tapped.png"))
        window.click("warning-0")
        window.toTop()
        window.toCards()
        assertTrue(window.shows("2 warnings"))
        // The most severe first, in its colour, and when it holds on Graz's clock.
        assertEquals(listOf(WarningLevel.Orange, WarningLevel.Yellow), model.warningsFor(graz).map { it.level })
        assertTrue(window.shows("Wind · Orange"))
        assertTrue(window.shows("Until 7:00 tomorrow"), "an hour before noon to 18 hours after it, at UTC+1")
        assertTrue(window.shows("From 21:00 today until 13:00 tomorrow"))
        assertFalse(window.shows("What to expect"))
        window.click("warning-0")
        window.renderFrame()
        assertTrue(window.shows("What to expect"))
        window.screenshot(java.io.File("build/weather/weather-warnings-top.png"))
        // Down the open warning, a little at a time, as its length depends on the page above.
        assertTrue(window.scrollUntil("What to do"))
        assertTrue(window.scrollUntil("Sample warnings, made up"), "the source is credited under them")
        window.screenshot(java.io.File("build/weather/weather-warnings.png"))
        host!!.dispose()

        // Offline later the same evening: the kept warnings show without a fetch.
        now += 6 * 3_600_000L
        warnings.offline = true
        service.offline = true
        val (window2, model2) = open(settings, warningService = warnings)
        model2.select(graz)
        window2.advance(0)
        window2.toCards()
        assertTrue(window2.shows("2 warnings"))
        // Once the wind is over, only the black ice is left; after it, nothing.
        now += 13 * 3_600_000L
        model2.resume()
        window2.advance(0)
        assertEquals(listOf(WarningKind.BlackIce), model2.warningsFor(graz).map { it.kind })
        assertTrue(window2.shows("1 warning"))
        now += 6 * 3_600_000L
        model2.resume()
        window2.advance(0)
        assertEquals(emptyList(), model2.warningsFor(graz))
        assertFalse(window2.shows("1 warning"))

        // Removing the place forgets its warnings.
        model2.remove(graz)
        assertNull(settings["warnings-" + graz.id])
    }

    @Test
    fun aPlaceIsFoundByNameAndShown() {
        val (window, model) = open()
        assertTrue(window.shows("Where would you like the weather for?"))
        window.clickText("Find a place")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("place-search")
        window.window.textInput("Gr")
        // The search waits for the typing to stop.
        window.advance(100)
        assertNull(model.results)
        // Three rows stand in for the places until then, each as high as a place's row.
        window.renderFrame()
        val waiting = kotlin.test.assertNotNull(window.window.semantics().find("Searching"), "the placeholder").bounds
        assertEquals(180f, waiting.height, 0.5f)
        window.advance(LOADING_FADE_MILLIS.toLong())
        java.io.File("build/weather").mkdirs()
        window.screenshot(java.io.File("build/weather/search-loading.png"))
        window.advance(WeatherModel.SEARCH_DELAY_MILLIS)
        assertTrue(window.shows("Styria, Austria"))
        window.screenshot(java.io.File("build/weather/search-found.png"))
        assertNull(window.window.semantics().find("Searching"))
        val first = window.find { (it.key as? String)?.startsWith("result-") == true }.first().bounds
        assertEquals(waiting.y, first.y, 0.5f, "the first place comes where its placeholder was")
        assertEquals(60f, first.height, 0.5f)
        window.clickText("Graz")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(WeatherScreen.Home, model.nav.top)
        assertTrue(window.shows("Graz"))
        assertTrue(window.shows("Updated just now"))
        assertTrue(window.shows("Now"), "the next hours, on their card over the scene")
        window.toCards()
        assertTrue(window.shows("Today"))
        assertEquals(1, service.fetches)
    }

    @Test
    fun theWeatherIsKeptAndFetchedWhenOld() {
        val settings = SettingsStore.inMemory()
        val (_, first) = open(settings)
        first.add(vienna)
        first.add(lisbon)
        host!!.advance(0)
        assertEquals(2, service.fetches)
        host!!.dispose()

        // Back ten minutes later without a connection: what was kept shows at once.
        now += 10 * 60_000L
        service.offline = true
        val (window, model) = open(settings)
        assertEquals("Lisbon", model.place?.name)
        assertTrue(window.shows("Lisbon"))
        assertTrue(window.shows("Updated 10 min ago"))
        assertEquals(2, service.fetches)

        // Older than half an hour, it is fetched again; offline, the app says so and keeps it.
        now += 25 * 60_000L
        model.resume()
        window.advance(0)
        assertTrue(model.offline)
        assertTrue(window.shows("Offline · updated 35 min ago"))
        service.offline = false
        window.click("refresh")
        window.advance(0)
        assertFalse(model.offline)
        assertEquals(4, service.fetches)
        assertTrue(window.shows("Updated just now"))
    }

    /** The first place is looked for by its name: what is typed goes into the search without another tap. */
    @Test
    fun findingTheFirstPlaceStartsInTheSearch() {
        val (window, model) = open()
        window.click("find-place")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        window.window.textInput("Vie")
        assertEquals("Vie", model.query)
    }

    @Test
    fun placesAreSwitchedAndRemoved() {
        val (window, model) = open()
        model.add(vienna)
        model.add(lisbon)
        window.advance(0)
        model.step(-1)
        window.advance(0)
        assertEquals("Vienna", model.place?.name)
        window.click("open-places")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Lisbon"))
        val forecast = assertNotNull(model.forecasts[vienna.id])
        window.click("remove-${vienna.id}")
        window.advance(0)
        assertEquals(listOf("Lisbon"), model.places.map { it.name })
        assertEquals("Lisbon", model.place?.name)
        // At once, and back where it was, with its weather and as the place shown.
        assertTrue(window.shows("Vienna removed"))
        val fetches = service.fetches
        window.clickText("Undo")
        window.advance(0)
        assertEquals(listOf("Vienna", "Lisbon"), model.places.map { it.name })
        assertEquals("Vienna", model.place?.name)
        assertEquals(forecast, model.forecasts[vienna.id])
        assertEquals(fetches, service.fetches, "the forecast it had is still good")
        window.click("remove-${vienna.id}")
        window.advance(Said.STAYS_MILLIS)
        assertFalse(window.shows("Vienna removed"))
        assertEquals(listOf("Lisbon"), model.places.map { it.name })
        window.clickText("Lisbon")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(WeatherScreen.Home, model.nav.top)
    }

    @Test
    fun thePhonesPlaceComesFirstOnceAllowed() {
        val (window, model) = open(location = PermissionState.Denied)
        assertNull(model.here)
        assertTrue(window.shows("Use my location"))
        window.clickText("Use my location")
        window.advance(0)
        assertEquals(PermissionState.Granted, model.location)
        val here = assertNotNull(model.here)
        assertTrue(here.here)
        assertEquals(Place.HERE, model.place?.id)
        assertTrue(window.shows("Graz"))
        assertNotNull(model.forecasts[Place.HERE])

        // Allowed already, the next start finds it without a question.
        host!!.dispose()
        val (_, again) = open(location = PermissionState.Granted)
        assertEquals("Graz", again.here?.name)
    }

    @Test
    fun theUnitsAreThoseThePeoplePickedAndStay() {
        val metric = WeatherUnits()
        assertEquals("−3°", metric.degrees(-3.4))
        assertEquals("27 km/h", metric.wind(27.0))
        assertEquals("1.2 mm", metric.precipitation(1.24))
        val us = WeatherUnits(TemperatureUnit.Fahrenheit, WindUnit.MilesPerHour, PrecipitationUnit.Inches)
        assertEquals("32°", us.degrees(0.0))
        assertEquals("−4°", us.degrees(-20.0))
        assertEquals("17 mph", us.wind(27.0))
        assertEquals("0.05 in", us.precipitation(1.24))
        assertEquals("1.00 in", us.precipitation(25.4))
        assertEquals("8 m/s", metric.copy(wind = WindUnit.MetresPerSecond).wind(27.0))
        assertEquals("15 kn", metric.copy(wind = WindUnit.Knots).wind(27.0))
        assertEquals(us, WeatherUnits.read(us.line()))
        assertEquals(metric, WeatherUnits.read(null))
        assertEquals(metric, WeatherUnits.read("Kelvin,Beaufort"))

        val settings = SettingsStore.inMemory()
        val (window, model) = open(settings)
        model.add(vienna)
        window.advance(0)
        val celsius = degrees(model.forecasts.getValue(vienna.id).now.temperature)
        model.openPlaces()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("unit-Fahrenheit")
        window.click("unit-Knots")
        window.advance(0)
        assertEquals(TemperatureUnit.Fahrenheit, model.units.temperature)
        assertEquals(WindUnit.Knots, model.units.wind)
        model.back()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        val forecast = model.forecasts.getValue(vienna.id)
        assertTrue(window.shows(model.units.degrees(forecast.now.temperature)))
        // The details are further down the page: painted, if not on the screen.
        val painted = window.find { it.text != null }.mapNotNull { it.text }
        assertTrue(model.units.wind(forecast.now.wind) in painted, "$painted")
        assertTrue(painted.none { "km/h" in it })

        // The next start keeps them.
        host!!.dispose()
        val (_, again) = open(settings)
        assertEquals(TemperatureUnit.Fahrenheit, again.units.temperature)
        assertEquals(celsius, degrees(forecast.now.temperature), "what is kept stays in °C")
    }

    @Test
    fun aPlaceThatCannotBeFoundSaysSoAndTheButtonStays() {
        var found: Place? = null
        val (window, model) = open(location = PermissionState.Denied, platform = WeatherPlatform { found })
        assertFalse(window.shows("Your place could not be found."))
        window.click("use-location")
        window.advance(0)
        assertTrue(model.locateFailed)
        assertTrue(window.shows("Your place could not be found."))
        // The places offer it too, and stay open to look for one by its name.
        model.openPlaces()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("use-location-row")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(WeatherScreen.Places, model.nav.top)
        assertTrue(window.shows("Your place could not be found."))
        found = Place("Graz", "Styria, Austria", 47.07, 15.44)
        window.click("use-location-row")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertFalse(model.locateFailed)
        assertEquals(WeatherScreen.Home, model.nav.top)
        assertTrue(window.shows("Graz"))
    }

    @Test
    fun withoutAConnectionThePageOffersToTryAgain() {
        service.offline = true
        val (window, model) = open()
        model.add(vienna)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("No connection."))
        service.offline = false
        window.click("try-again")
        window.advance(0)
        assertNotNull(model.forecasts[vienna.id])
        assertFalse(window.shows("Try again"))
    }

    @Test
    fun theSkyReachesBehindTheStatusBarAndTheButtonsFloatOverIt() {
        SystemAppearance.safeArea = Edges(24f, 0f, 48f, 0f)
        try {
            val (window, model) = open()
            model.add(SampleWeather.PLACES[0])
            window.advance(0)
            window.renderFrame()
            val now = window.boundsOf("now")!!
            assertEquals(0f, now.y, "the scene starts at the window's top, under the status bar")
            val refresh = window.boundsOf("refresh")!!
            assertTrue(refresh.y >= 24f, "the buttons are below the status bar: ${refresh.y}")
            val name = window.find { it.text == SampleWeather.PLACES[0].name }.first()
            assertTrue(name.bounds.y >= refresh.y + refresh.height, "the place's name is below the buttons")
        } finally {
            SystemAppearance.safeArea = Edges.Zero
        }
    }

    /** The weather's cards are glass over the sky; a form to write in must not be, or the page shows through its text. */
    @Test
    fun theFeedbackFormIsNotGlass() {
        val (window, model) = open()
        model.add(SampleWeather.PLACES[0])
        window.advance(0)
        window.click("feedback")
        window.settle()
        window.renderFrame()
        val send = window.boundsOf("feedback-send")!!
        val under = window.window.scene.ops.filterIsInstance<DrawOp.Quad>().filter {
            it.bounds.width < 390f && it.bounds.x <= send.x && it.bounds.right >= send.right &&
                it.bounds.y <= send.y && it.bounds.bottom >= send.bottom && it.bounds.height > 200f
        }
        assertTrue(under.any { (it.fill as? Color)?.alpha == 0xFF }, "the form's ground is opaque: ${under.map { it.fill }}")
    }

    /** The parts of one unit are one control: each says whether it is the one picked. */
    @Test
    fun theUnitsAreOneControlEach() {
        val (window, model) = open()
        model.add(SampleWeather.PLACES[0])
        window.advance(0)
        model.openPlaces()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        val celsius = window.boundsOf("unit-Celsius")!!
        val fahrenheit = window.boundsOf("unit-Fahrenheit")!!
        assertEquals(celsius.y, fahrenheit.y, "side by side")
        assertEquals(celsius.right, fahrenheit.x, 0.5f, "with nothing between them")
    }
}
