package dev.kpui.skin

import dev.kpui.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Skins that a user adds from files: what is taken, kept, replaced and removed. */
class SkinFileTest {
    private val settings = SettingsStore.inMemory()
    private val included = manifest(head = """"format": 1, "app": "call", "contract": 2, "id": "included", "name": "Included"""")

    private fun host() = SkinHost(CallContract, listOf(included), settings) { "It is gone." }

    private fun file(text: String, name: String = "mine.json", size: Long? = null) = PickedFile(name, size) { text.encodeToByteArray() }

    private fun skin(id: String = "test", rest: String = "") = manifest(rest, """"format": 1, "app": "call", "contract": 2, "id": "$id", "name": "${id.replaceFirstChar { it.uppercase() }}"""")

    @Test
    fun aCleanSkinIsKeptWholeAndTheNextStartWearsIt() = kpuiTest { clock ->
        val host = host()
        host.offer(file("\uFEFF" + skin(rest = """"author": "Ada", "later": [1, 2.50]""")))
        clock.awaitBackground()
        assertTrue(host.isOpen && host.current.isDefault && host.own.isEmpty(), "only looked at")
        assertEquals("mine.json", assertNotNull(host.offer).file)
        host.add()
        assertEquals("test", host.current.id)
        assertFalse(host.isOpen, "the app is seen in it")

        val next = host()
        assertEquals("Ada", next.current.author)
        assertEquals(listOf("default", "included", "test"), next.skins.map { it.id })
        assertTrue("\"later\":[1,2.50]" in settings["skin-files"].orEmpty(), "what a newer app knows is not lost: ${settings["skin-files"]}")
    }

    @Test
    fun onlyACleanSkinIsTaken() = kpuiTest { clock ->
        val host = host()
        fun offer(file: PickedFile): SkinCheck? {
            host.offer(file)
            clock.awaitBackground()
            host.add()
            assertTrue(host.own.isEmpty())
            return host.offer?.check
        }
        assertEquals("styles.name.size", offer(file(skin(rest = """"styles": { "name": { "size": 900 } }""")))?.errors?.single()?.path)
        assertTrue(offer(file("milk, eggs"))!!.isRefused)
        assertTrue(offer(file(skin().replace("\"contract\": 2", "\"contract\": 3")))!!.needsUpdate)
        assertTrue(offer(file(skin().replace("\"format\": 1", "\"format\": 2")))!!.needsUpdate)
        val other = offer(file(skin().replace("\"app\": \"call\"", "\"app\": \"notes\"")))!!
        assertFalse(other.needsUpdate)
        assertEquals("this skin is for \"notes\" and not for \"call\"", other.errors.single().message)
        host.back()
        assertTrue(host.offer == null && host.isOpen)
        host.back()
        assertFalse(host.isOpen)

        // A film is not read at all; one that hides its size is not taken either.
        offer(PickedFile("film.mp4", 4_000_000_000L) { error("read") })
        assertEquals("film.mp4 is too large for a skin.", host.problem)
        offer(file(" ".repeat(300_000)))
        assertEquals("mine.json is too large for a skin.", host.problem)
        offer(PickedFile("gone.json", null) { error("ENOENT") })
        assertEquals("gone.json could not be read. It is gone.", host.problem)
        // Nobody brings another skin in the place of the app's.
        offer(file(included))
        assertTrue("comes with the app" in host.problem.orEmpty())
        assertNull(host.offer)
    }

    @Test
    fun aNextVersionTakesItsPlaceAndRemovingCanBeUndone() = kpuiTest { clock ->
        val host = host()
        fun add(text: String) {
            host.offer(file(text))
            clock.awaitBackground()
            host.add()
        }
        add(skin("one"))
        add(skin("two"))
        host.offer(file(skin("one", """"version": 2""")))
        clock.awaitBackground()
        assertEquals(1, host.offer?.replaces?.manifest?.version)
        host.add()
        assertEquals(listOf("one" to 2, "two" to 1), host.own.map { it.id to it.manifest.version }, "in its old place")
        // Another window of the app has it too.
        assertEquals(listOf("one", "two"), host().own.map { it.id })

        host.remove(host.current)
        assertTrue(host.current.isDefault)
        assertEquals("one", host.removed?.id)
        host.undoRemove()
        assertEquals("one", host.current.id)
        assertEquals(listOf("one", "two"), host.own.map { it.id })
        host.remove(host.own[1])
        assertEquals("one", host.current.id, "one that is not worn takes nothing with it")
        host.close()
        assertNull(host.removed)
        host.undoRemove()
        assertEquals(1, host.own.size)
        host.remove(host.skins[1])
        assertEquals(3, host.skins.size, "those of the app stay")
    }

    @Test
    fun thereIsAnEndToThemAndWhatIsBrokenInTheSettingsIsNoSkin() = kpuiTest { clock ->
        val host = host()
        repeat(26) {
            host.offer(file(skin("n$it")))
            clock.awaitBackground()
            host.add()
        }
        assertEquals(24, host.own.size)
        assertTrue("room for 24" in host.problem.orEmpty())
        for (broken in listOf("", "{", "{}", "[1, null, [], {}, {\"id\": 5}, {\"id\": \"x\"}]", "[".repeat(50_000), "[abc]")) {
            settings["skin-files"] = broken
            assertEquals(emptyList(), host().own, broken.take(40))
        }
        // An update of the app may bring a skin that the user had as a file.
        settings["skin-files"] = "[$included, ${skin()}, ${skin()}]"
        settings["skin"] = "test"
        assertEquals(listOf("test"), host().own.map { it.id })
        assertEquals("test", host().current.id)
    }
}
