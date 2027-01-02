package dev.kpui

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalKpuiApi::class)
class SettingsTest {
    private lateinit var settingsBefore: SettingsHost
    private lateinit var secretsBefore: SecretsHost
    private val host = MemorySettingsHost()

    @BeforeTest
    fun setUp() {
        settingsBefore = Kpui.settingsHost
        secretsBefore = Kpui.secrets.host
        Kpui.settingsHost = host
    }

    @AfterTest
    fun tearDown() {
        Kpui.settingsHost = settingsBefore
        Kpui.secrets.host = secretsBefore
    }

    @Test
    fun valuesAreWrittenToTheHostByStore() {
        Kpui.settings["sort"] = "newest"
        Kpui.settings("notes")["pinned"] = "a"

        assertEquals(mapOf("sort" to "newest"), host.read(SettingsStore.DEFAULT))
        assertEquals(mapOf("pinned" to "a"), host.read("notes"))
        assertSame(Kpui.settings("notes"), Kpui.settings("notes"))

        Kpui.settings["sort"] = null
        assertNull(Kpui.settings["sort"])
        assertTrue(host.read(SettingsStore.DEFAULT).isEmpty())
    }

    // What a further process of an Android app does when the main one announces a change.
    @Test
    fun aStoreTakesOverWhatAnotherProcessWrote() {
        val store = Kpui.settings("camera")
        val heard = ArrayList<String?>()
        store.observe("grid") { heard += it }

        // Not read yet: nothing to correct, and nothing to tell.
        host.write("camera", "grid", "false")
        store.refresh()
        assertEquals(emptyList<String?>(), heard)
        assertEquals("false", store["grid"])

        host.write("camera", "grid", "true")
        assertEquals("false", store["grid"], "a store reads its host once")
        store.refresh()
        assertEquals("true", store["grid"])
        store.refresh()
        assertEquals(listOf<String?>("true"), heard, "told once for one change")

        host.write("camera", "grid", null)
        store.refresh()
        assertNull(store["grid"])
        assertEquals(listOf("true", null), heard)
    }

    // The main process saves for another one at once and tells its screens later, on their thread.
    @Test
    fun aValuePutForAnotherProcessIsToldAsItIsByThen() {
        val store = Kpui.settings("camera")
        val heard = ArrayList<String?>()
        store.observe("grid") { heard += it }

        assertTrue(store.put("grid", "true"))
        assertFalse(store.put("grid", "true"))
        assertEquals("true", host.read("camera")["grid"])
        assertEquals(emptyList<String?>(), heard)

        store["grid"] = "false"
        store.tell("grid")
        assertEquals(listOf<String?>("false", "false"), heard, "never the value that was replaced")
    }

    @Test
    fun aStoreReadsWhatTheHostKeptBefore() {
        host.write("phone", "page", "2")
        // A new host drops the stores made for the old one.
        Kpui.settingsHost = host

        assertEquals(2, Kpui.settings("phone").int("page"))
        assertEquals(setOf("page"), Kpui.settings("phone").keys)
        assertTrue("page" in Kpui.settings("phone"))
    }

    @Test
    fun typedValuesReadBackAndWrongOnesAreNull() {
        val settings = SettingsStore.inMemory()
        settings["columns"] = 4
        settings["since"] = 1_700_000_000_000L
        settings["scale"] = 1.5f
        settings["ratio"] = 0.25
        settings["degrees"] = true
        settings["name"] = "x"

        assertEquals(4, settings.int("columns"))
        assertEquals(1_700_000_000_000L, settings.long("since"))
        assertEquals(1.5f, settings.float("scale"))
        assertEquals(0.25, settings.double("ratio"))
        assertEquals(true, settings.boolean("degrees"))
        assertNull(settings.int("name"))
        assertNull(settings.boolean("name"))
        assertNull(settings.int("missing"))

        settings.remove("columns")
        assertFalse("columns" in settings)
    }

    @Test
    fun linesKeepBreaksBackslashesAndEmptyEntries() {
        val settings = SettingsStore.inMemory()
        val lines = listOf("12+2 = 14", "", "two\nlines", "back\\slash", "\\n")
        settings.setLines("history", lines)

        assertEquals(lines, settings.lines("history"))
        // Lists written by the examples' own store (plain lines) read the same.
        assertEquals(listOf("a", "b"), SettingsStore.inMemory(mapOf("pins" to "a\nb")).lines("pins"))

        settings.setLines("history", emptyList())
        assertNull(settings["history"])
        assertEquals(emptyList(), settings.lines("history"))
    }

    private class Grid : Entity() {
        var columns by saved("grid.columns", 3)
        var title by saved("grid.title", "Photos")
        var sort by saved("grid.sort", Sort.Newest, encode = { it.name }, decode = { name -> Sort.entries.find { it.name == name } })
    }

    private enum class Sort { Newest, Oldest }

    @Test
    fun savedPropertiesReadTheStoreAndWriteChanges() {
        Kpui.settings["grid.columns"] = 5
        Kpui.settings["grid.sort"] = "nonsense"
        val grid = Grid()
        var changes = 0
        grid.observe { changes++ }

        assertEquals(5, grid.columns)
        assertEquals("Photos", grid.title)
        assertEquals(Sort.Newest, grid.sort, "a value decode cannot read counts as none")

        grid.columns = 5
        assertEquals(0, changes, "the same value is no change")
        grid.columns = 2
        grid.sort = Sort.Oldest
        assertEquals(2, changes)
        assertEquals("2", Kpui.settings["grid.columns"])
        assertEquals("Oldest", Kpui.settings["grid.sort"])

        // What the next start finds.
        val next = Grid()
        assertEquals(2, next.columns)
        assertEquals(Sort.Oldest, next.sort)
    }

    @Test
    fun anEntityForgetsASubscriptionThatWasCancelled() {
        val watched = Grid()
        val entity = Entity()
        var ended = 0
        val early = entity.own { ended++ }
        entity.own(watched.observe { })
        early.cancel()
        assertEquals(1, ended)
        entity.release()
        assertEquals(1, ended, "it was not there any more to be ended with the entity")
        // One that nobody cancelled ends with the entity, once.
        val late = Entity()
        late.own { ended++ }
        late.release()
        late.release()
        assertEquals(2, ended)
    }

    @Test
    fun aValueWrittenWhileItIsReadFirstIsNotLost() {
        val store = SettingsStore.inMemory(mapOf("size" to "1"))
        val entity = object : Entity() {
            var size by saved("size", 0, store, encode = Int::toString, decode = { text ->
                // Somebody else is quicker than the reading.
                if (text == "1") store["size"] = "2"
                text.toIntOrNull()
            })
        }
        assertEquals(2, entity.size)
        store["size"] = "3"
        assertEquals(3, entity.size)
    }

    @Test
    fun savedPropertiesReadLazily() {
        val grid = Grid()
        Kpui.settings["grid.title"] = "Albums"
        assertEquals("Albums", grid.title, "an entity made before the value was there still finds it")
    }

    @Test
    fun aStoreTellsItsObserversOfTheirKeyOnly() {
        val store = Kpui.settings
        val heard = ArrayList<String?>()
        val subscription = store.observe("units") { heard.add(it) }

        store["units"] = "metric"
        store["units"] = "metric"
        store["other"] = "x"
        store["units"] = "imperial"
        store.remove("units")
        assertEquals(listOf("metric", "imperial", null), heard, "each change once, the others' keys not")

        subscription.cancel()
        store["units"] = "metric"
        assertEquals(3, heard.size, "nothing after the subscription ended")
    }

    @Test
    fun anObserverMayWriteTheStore() {
        val store = Kpui.settings
        // Keeps a second key in step: a write from inside an observer runs the observers again.
        store.observe("theme") { store["theme.changed"] = (it != null).toString() }
        val heard = ArrayList<String?>()
        store.observe("theme.changed") { heard.add(it) }
        store["theme"] = "dark"
        assertEquals("true", store["theme.changed"])
        assertEquals(listOf<String?>("true"), heard)
    }

    @Test
    fun savedPropertiesFollowWhatOthersWrite() {
        val shown = Grid()
        val settingsScreen = Grid()
        assertEquals(3, shown.columns)
        assertEquals(Sort.Newest, shown.sort)
        var changes = 0
        shown.observe { changes++ }

        // The settings screen changes the value; the screen that shows it takes it over.
        settingsScreen.columns = 4
        assertEquals(4, shown.columns)
        assertEquals(1, changes)
        Kpui.settings["grid.sort"] = "Oldest"
        assertEquals(Sort.Oldest, shown.sort, "and from the store itself")
        Kpui.settings["grid.sort"] = "nonsense"
        assertEquals(Sort.Newest, shown.sort, "a value decode cannot read counts as none")
        Kpui.settings.remove("grid.columns")
        assertEquals(3, shown.columns, "a removed key gives the initial value again")
        assertEquals(4, changes)

        // Its own assignment is no change to follow.
        shown.columns = 6
        assertEquals(5, changes)

        // A released entity stops following.
        shown.release()
        settingsScreen.columns = 2
        assertEquals(6, shown.columns)
        assertEquals(5, changes)
    }

    @Test
    fun aViewThatShowsASavedValueIsDrawnAgainWhenItChanges() {
        val shown = Grid()
        val view = object : View() {
            var renders = 0

            override fun render(): Element {
                renders++
                return div { text("${shown.columns} columns") }
            }
        }
        val window = Window(FakeHost(), view)
        window.draw(200f, 200f)
        window.draw(200f, 200f)
        assertEquals(1, view.renders)
        Kpui.settings["grid.columns"] = 5
        window.draw(200f, 200f)
        assertEquals(2, view.renders, "the store's change reaches the view")
        assertTrue(window.find { it.text == "5 columns" }.isNotEmpty())
    }

    @Test
    fun secretsGoToTheHost() {
        val secrets = MemorySecrets()
        Kpui.secrets.host = secrets

        assertTrue(Kpui.secrets.available)
        assertNull(now { Kpui.secrets.read("token") })
        now { Kpui.secrets.write("token", "s3cret") }
        assertEquals("s3cret", now { Kpui.secrets.read("token") })
        assertEquals(mapOf("token" to "s3cret"), secrets.saved)
        now { Kpui.secrets.delete("token") }
        assertNull(now { Kpui.secrets.read("token") })
    }

    @Test
    fun withoutAPlaceForSecretsNothingIsKept() {
        Kpui.secrets.host = Secrets.None

        assertFalse(Kpui.secrets.available)
        assertNull(now { Kpui.secrets.read("token") })
        assertFailsWith<SecretsUnavailableException> { now { Kpui.secrets.write("token", "x") } }
    }

    /** Runs [block], which must not suspend (the memory hosts do not), and returns its result. */
    private fun <T> now(block: suspend () -> T): T {
        var result: Result<T>? = null
        block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
        return result!!.getOrThrow()
    }
}
