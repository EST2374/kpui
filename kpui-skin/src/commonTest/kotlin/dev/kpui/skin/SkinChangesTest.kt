package dev.kpui.skin

import dev.kpui.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What a user changes about a skin: what is worn of it, what is kept, and what an update of the skin leaves. */
class SkinChangesTest {
    private val settings = SettingsStore.inMemory()

    private fun host() = SkinHost(CallContract, listOf(PAPER), settings)

    private fun file(text: String) = PickedFile("mine.json", null) { text.encodeToByteArray() }

    private fun skin(version: Int, tokens: String, rest: String = "") = manifest(
        """"version": $version, "tokens": { $tokens }$rest""", """"format": 1, "app": "call", "contract": 2, "id": "mine", "name": "Mine"""",
    )

    private fun SkinHost.adjusting(): SkinAdjustment {
        open()
        adjust()
        return assertNotNull(adjustment)
    }

    private fun SkinHost.color(name: String) = current.manifest.tokens.light[name]

    @Test
    fun aChangeIsWornAtOnceAndAfterTheNextStart() {
        val host = host()
        host.choose(host.skins.last())
        val work = host.adjusting()
        assertEquals(listOf("window", "paper", "text", "accent"), work.colors(dark = false).keys.toList())
        assertEquals(work.colors(dark = false), work.colors(dark = true), "it has one set of colours")
        work.setColor("paper", rgb(0xE8F4E0), dark = true)
        work.setSize("round", 10f)
        work.setCorners(CornerStyle.Leaf)
        work.setFont(SkinFont.Serif)
        fun check(host: SkinHost) {
            assertEquals(rgb(0xE8F4E0), host.color("paper"))
            assertEquals(10f, host.current.wear(CallContract.light).look("sheet").radius)
            assertEquals(CornerStyle.Leaf, host.current.wear(CallContract.dark).theme.metrics.cornerStyle)
            assertEquals("serif", host.current.wear(CallContract.dark).theme.metrics.fontFamily)
            assertEquals("mono", host.current.manifest.styles["name"]?.font?.key, "what has a font of its own keeps it")
            assertSame(host.current, host.current, "the same object as long as nothing changes")
            assertSame(host.current, host.skins.last())
        }
        check(host)
        check(host())

        work.reset()
        assertEquals(rgb(0xFFFAF0), host.color("paper"))
        assertEquals("{}", settings["skin-changes"]?.trim())
        work.undoReset()
        check(host)
        host.back()
        assertTrue(host.isOpen && host.adjustment == null)
        host.back()
        assertFalse(host.isOpen)
    }

    @Test
    fun theAppIsNeverUnreadableAndTheNearestThatCanBeReadIsFound() {
        val host = host()
        host.choose(host.skins.last())
        val work = host.adjusting()
        work.setColor("paper", rgb(0xF0F0F0))
        // Dark text on a dark sheet: seen in the picture, not in the app.
        work.setColor("paper", rgb(0x30303A))
        assertTrue(work.isHardToRead && !work.isTooTight)
        assertEquals(rgb(0x30303A), work.shown.manifest.tokens.light["paper"])
        assertEquals(rgb(0xF0F0F0), host.color("paper"))
        assertEquals(rgb(0xF0F0F0), host().color("paper"))

        work.mend()
        assertFalse(work.isHardToRead)
        val mended = assertNotNull(host.color("paper"))
        assertTrue(mended.tone > 50f && SkinValidator(CallContract).check(host.current).isClean, "$mended")
        assertEquals(work.shown.manifest, host.current.manifest)

        // One that no lightness helps: everything goes back as far as it has to.
        work.setColor("text", Color.White)
        work.setColor("window", rgb(0x777777))
        assertTrue(work.isHardToRead)
        work.mend()
        assertFalse(work.isHardToRead)
        assertTrue(SkinValidator(CallContract).check(host.current).isClean)
    }

    @Test
    fun twoColoursThatOnlyGoTogetherAreWornOnceBothAreThere() {
        val host = host()
        host.choose(host.skins.last())
        val work = host.adjusting()
        work.setColor("accent", rgb(0xF0E0D0))
        assertTrue(work.isHardToRead)
        work.setColor("window", rgb(0x14100C))
        // The accent is light now, but the text on the window still dark.
        assertEquals(rgb(0xE88A5C), host.color("window"))
        work.setColor("text", rgb(0xF4ECE4))
        work.setColor("paper", rgb(0x241C14))
        assertTrue(work.isHardToRead, "the style of the status has a colour without a name")
        work.setColor("paper", rgb(0xFFFAF0))
        work.setColor("text", rgb(0x241A12))
        work.setColor("window", rgb(0xE88A5C))
        work.setColor("accent", rgb(0x241A12))
        assertFalse(work.isHardToRead)
    }

    @Test
    fun whatHasNoRoomIsNotWornEither() {
        val host = host()
        host.choose(host.skins.last())
        val work = host.adjusting()
        val range = work.rangeOf("edge")
        assertEquals(12f..36f, range)
        assertEquals(0f..16f, work.rangeOf("round"))
        work.setSize("edge", 200f)
        assertTrue(work.isTooTight && !work.isHardToRead)
        assertEquals(24f, host.current.manifest.tokens.sizes["edge"])
        work.mend()
        assertFalse(work.isTooTight)
        assertTrue(host.current.manifest.tokens.sizes.getValue("edge") in 24f..199f)
        // A number that no manifest may have is no better for being the user's.
        work.setSize("round", 90f)
        assertTrue(work.isTooTight)
    }

    @Test
    fun anUpdateOfTheSkinKeepsThem() = kpuiTest { clock ->
        val host = host()
        fun add(text: String) {
            host.offer(file(text))
            clock.awaitBackground()
            assertTrue(assertNotNull(host.offer).check.isClean, "${host.offer?.check?.issues}")
            host.add()
        }
        add(skin(1, """"colors": { "light": { "window": "#ffffff", "text": "#101010", "accent": "#0b57d0" } }, "sizes": { "round": 8 }""", """, "styles": { "answer": { "radius": "round" } }"""))
        host.adjusting().apply {
            setColor("accent", rgb(0x7A1F5C))
            setSize("round", 14f)
        }
        // The next version has another window, no size of that name any more, and a colour more.
        add(skin(2, """"colors": { "light": { "window": "#fff4e0", "text": "#101010", "accent": "#0b57d0", "edge": "#808080" } }"""))
        assertEquals(2, host.current.manifest.version)
        assertEquals(rgb(0xFFF4E0), host.color("window"), "the designer's")
        assertEquals(rgb(0x7A1F5C), host.color("accent"), "the user's")
        assertEquals(emptyMap(), host.current.manifest.tokens.sizes)

        // On a dark one the colour cannot be read: the skin is worn without it, and it is not forgotten.
        add(skin(3, """"colors": { "light": { "window": "#101418", "text": "#f0f0f0", "accent": "#8ab4f8" } }, "sizes": { "round": 8 }""", """, "styles": { "answer": { "radius": "round" } }"""))
        assertEquals(rgb(0x8AB4F8), host.color("accent"))
        assertEquals(14f, host.current.manifest.tokens.sizes["round"], "what does still fit is there")
        val work = host.adjusting()
        assertTrue(work.isHardToRead)
        work.mend()
        assertTrue(host.color("accent")!!.let { it != rgb(0x8AB4F8) && it != rgb(0x7A1F5C) })
        assertTrue(SkinValidator(CallContract).check(host.current).isClean)

        // With the skin they go, unless it comes back at once.
        val changed = host.current
        host.remove(changed)
        host.undoRemove()
        assertEquals(changed.manifest, host.current.manifest)
        host.remove(changed)
        host.close()
        assertFalse("mine" in settings["skin-changes"].orEmpty())
    }

    @Test
    fun lightAndDarkAreChangedEachForItself() {
        val both = manifest(""""tokens": { "colors": { "light": { "window": "#ffffff", "text": "#101010", "glow": "#806000" }, "dark": { "window": "#101010", "text": "#f0f0f0" } } }, "styles": { "status": { "text": "text" } }""")
        val host = SkinHost(CallContract, listOf(both), settings)
        host.choose(host.skins.last())
        val work = host.adjusting()
        assertTrue(work.hasBothModes)
        assertEquals(rgb(0x806000), work.colors(dark = true)["glow"], "what one set lacks is in the other")
        work.setColor("window", rgb(0x202030), dark = true)
        work.setColor("glow", rgb(0xFFD060), dark = true)
        assertFalse(work.isHardToRead)
        assertEquals(rgb(0xFFFFFF), host.color("window"))
        assertEquals(rgb(0x806000), work.colors(dark = false)["glow"])
        assertEquals(mapOf("window" to rgb(0x202030), "text" to rgb(0xF0F0F0), "glow" to rgb(0xFFD060)), SkinHost(CallContract, listOf(both), settings).current.manifest.tokens.dark)
    }

    @Test
    fun theAppsOwnLookIsNoneToAdjustAndBrokenSettingsChangeNothing() {
        val host = host()
        host.open()
        host.adjust()
        assertNull(host.adjustment)
        for (broken in listOf("", "milk", "[1]", "{\"test\": 3}", """{ "test": { "light": { "paper": "green", "text": 4 }, "sizes": { "edge": "wide" }, "corners": "star" } }""")) {
            settings["skin-changes"] = broken
            val next = host()
            next.choose(next.skins.last())
            assertEquals(rgb(0xFFFAF0), next.color("paper"), broken)
        }
    }

    @Test
    fun aNameIsReadAsWords() {
        assertEquals(listOf("Key corners", "Gap", "On rail", "Text on the accent", "Soft edge"), listOf("keyCorners", "gap", "onRail", "onAccent", "soft-edge").map(::nameOf))
    }

    @Test
    fun hueStrengthAndLightnessGiveTheSameColour() {
        for (color in listOf(rgb(0x000000), rgb(0xFFFFFF), rgb(0x808080), rgb(0xB3261E), rgb(0x1B7A43), rgb(0x0B57D0), rgb(0xFFD060), rgb(0x7A1F5C))) {
            val (hue, strength, light) = color.hsl()
            assertEquals(hex(color), hex(hsla(hue, strength, light)))
        }
    }
}
