package dev.kpui

import kotlin.math.abs
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Lottie (K17): reading, the time of a frame, easing, and how `lottie` plays an animation. What
 * the frames look like is held against Skia's own Lottie player in `LottieSkottieTest`.
 */
class LottieTest {
    /** A square that moves from x 10 to x 90 in frames 0 to 30, eased, at [fps]. */
    private fun mover(fps: Int = 30, end: Int = 30, extra: String = "") = """
        {"v":"5.7.4","fr":$fps,"ip":0,"op":$end,"w":100,"h":50,"layers":[
          {"ty":4,"ind":1,"ip":0,"op":$end,"st":0,"ks":{
             "p":{"a":1,"k":[{"t":0,"s":[10,25],"o":{"x":[0.42],"y":[0]},"i":{"x":[0.58],"y":[1]}},{"t":30,"s":[90,25]}]},
             "a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
           "shapes":[{"ty":"gr","it":[
             {"ty":"rc","d":1,"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[10,10]},"r":{"a":0,"k":0}},
             {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}},
             {"ty":"tr","p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}]}]}
          $extra]}
    """.trimIndent()

    private fun vectors(animation: Lottie, frame: Float, w: Float = 100f, h: Float = 50f): List<DrawOp.Vector> {
        val scene = Scene()
        animation.paint(scene, frame, 0f, 0f, w, h)
        return scene.ops.filterIsInstance<DrawOp.Vector>()
    }

    // The middle of the square: its curves' points, averaged (the start comes again at the end).
    private fun middleX(op: DrawOp.Vector): Float {
        var sum = 0f
        var n = 0
        for (i in 2 until op.path.coordinateCount step 2) { sum += op.path.coordinate(i); n++ }
        return op.x + sum / n
    }

    @Test
    fun itReadsTheStageTheRateAndTheLength() {
        val animation = Lottie.parse(mover())
        assertEquals(100, animation.width)
        assertEquals(50, animation.height)
        assertEquals(30f, animation.frameRate)
        assertEquals(1000L, animation.durationMillis)
        assertEquals(Lottie.parse(mover()).toString(), Lottie.read(mover().encodeToByteArray()).toString())
    }

    @Test
    fun aKeyframeIsEasedAsItsHandlesSay() {
        val animation = Lottie.parse(mover())
        assertEquals(10f, middleX(vectors(animation, 0f).single()), 0.01f)
        assertEquals(50f, middleX(vectors(animation, 15f).single()), 0.01f, "halfway, as the easing is even")
        // Ease in and out: a sixth of the time gets less than a sixth of the way.
        val early = middleX(vectors(animation, 5f).single())
        assertTrue(early < 10f + 80f / 6f && early > 10f, "slow at first: $early")
        assertEquals(90f, middleX(vectors(animation, 29.999f).single()), 0.05f)
    }

    @Test
    fun aLayerWhoseShapesRestKeepsItsPathsAndMovesThem() {
        val animation = Lottie.parse(mover())
        val early = vectors(animation, 5f).single()
        val late = vectors(animation, 20f).single()
        assertSame(early.path, late.path)
        assertTrue(late.x > early.x + 10f)
        assertEquals(middleX(vectors(Lottie.parse(mover()), 20f).single()), middleX(late), 0.001f)
        // Another size is another path, and does not cost the first one its own.
        assertNotSame(early.path, vectors(animation, 5f, 200f, 100f).single().path)
        assertSame(early.path, vectors(animation, 6f).single().path)
    }

    @Test
    fun aPropertyRestsBetweenKeyframesOfTheSameValue() {
        fun key(time: Float, start: Float?, hold: Boolean = false, end: Float? = null, bend: FloatArray? = null) = LottieKey(
            time, start?.let { floatArrayOf(it, 0f) }, end?.let { floatArrayOf(it, 0f) }, hold,
            FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0), bend, bend,
        )
        fun rests(vararg keys: LottieKey) = LottieTimes().also { it.add(LottieProp(floatArrayOf(0f, 0f), arrayOf(*keys))) }.rests()
        fun LottieRests.at(vararg frames: Float) = frames.map { at(it) }

        val moving = LottieRests.MOVING
        // Moves from 10 to 20, waits until 30, jumps there and stays.
        val some = rests(key(10f, 1f), key(20f, 2f), key(25f, 2f, hold = true), key(30f, 5f))
        val (before, first, on, waiting, held) = some.at(9.9f, 10f, 15f, 20f, 25f)
        assertEquals(listOf(moving, moving), listOf(first, on))
        val after = some.at(30f)
        assertEquals(after, some.at(1000f))
        assertTrue(listOf(before, waiting, held, after).all { it != moving })
        assertEquals(4, setOf(before, waiting, held, after).size, "each rest is one of its own")
        // The old form of the file, in which each keyframe says where it ends.
        assertEquals(moving, rests(key(0f, 1f, end = 2f), key(10f, null)).at(5f))
        assertTrue(rests(key(0f, 1f, end = 1f), key(10f, null)).at(5f) != moving)
        // From a place back to the same place, but around a curve.
        assertEquals(moving, rests(key(0f, 1f, bend = floatArrayOf(9f, 9f)), key(10f, 1f)).at(5f))
        // Nothing moves, and a damaged file, of which nothing is sure.
        assertEquals(LottieTimes().rests().at(0f), LottieTimes().rests().at(1e9f))
        assertEquals(moving, rests(key(10f, 1f), key(0f, 1f), key(5f, 1f)).at(100f))
        assertEquals(moving, rests(key(0f, null), key(10f, 1f), key(20f, 1f)).at(100f))
    }

    @Test
    fun easingIsCssCubicBezier() {
        assertEquals(0.5f, cubicEase(0.42f, 0f, 0.58f, 1f, 0.5f), 1e-4f)
        // ease-in-out at a quarter: 0.129 by the browsers' tables.
        assertEquals(0.1291f, cubicEase(0.42f, 0f, 0.58f, 1f, 0.25f), 2e-3f)
        assertEquals(0.3f, cubicEase(0f, 0f, 1f, 1f, 0.3f), 1e-6f, "linear")
        // A handle above 1 overshoots.
        assertTrue(cubicEase(0.3f, 1.6f, 0.7f, 1f, 0.6f) > 1f)
    }

    @Test
    fun itIsDrawnAsLargeAsFitsInTheMiddleOfItsBox() {
        val animation = Lottie.parse(mover())
        // A box twice as wide and four times as high: twice as large, moved down to the middle.
        val square = vectors(animation, 15f, 200f, 200f).single()
        assertEquals(100f, middleX(square), 0.01f)
        var top = Float.MAX_VALUE
        for (i in 1 until square.path.coordinateCount step 2) top = minOf(top, square.y + square.path.coordinate(i))
        assertEquals(50f + 25f * 2f - 10f, top, 0.01f)
    }

    @Test
    fun nothingIsDrawnOutsideItsStage() {
        val animation = Lottie.parse(mover())
        val scene = Scene()
        animation.paint(scene, 15f, 10f, 20f, 200f, 200f)
        // A stage of 100 by 50, as wide as the box and in its middle.
        assertEquals(listOf(Rect(10f, 70f, 200f, 100f)), scene.ops.filterIsInstance<DrawOp.PushClip>().map { it.bounds })
    }

    @Test
    fun itKnowsWhichFrameIsShownWhen() {
        val animation = Lottie.parse(mover())
        assertEquals(0f, animation.frameAt(0))
        assertEquals(15f, animation.frameAt(500), 1e-3f)
        assertEquals(15f, animation.frameAt(1500), 1e-3f, "for ever: round again")
        assertTrue(animation.frameAt(1500, loops = 1) > 29.99f, "once: it stays on its last frame")
        assertTrue(animation.isOver(1000, loops = 1))
        assertTrue(!animation.isOver(1_000_000, loops = 0))
    }

    @Test
    fun layersAreDrawnBottomFirstAndOnlyBetweenTheirFrames() {
        val background = """,{"ty":1,"ind":2,"ip":0,"op":30,"st":0,"sc":"#204060","sw":100,"sh":50,"ks":{}},
            {"ty":1,"ind":3,"ip":10,"op":20,"st":0,"sc":"#ffffff","sw":10,"sh":10,"ks":{}}"""
        val animation = Lottie.parse(mover(extra = background))
        val early = vectors(animation, 5f)
        assertEquals(listOf(0xFF204060.toInt(), 0xFFFF0000.toInt()), early.map { it.fill?.argb }, "the solid under the square")
        assertEquals(3, vectors(animation, 15f).size, "the small solid only in frames 10 to 20")
    }

    private class Player(val animation: Lottie) : View() {
        var playing by state(true)
        override fun render(): Element = div { size(200.px); lottie(animation, playing) { id("player"); onClick { } } }
    }

    private class TimedHost(inner: FakeHost = FakeHost()) : WindowHost by inner {
        var frameAfter = -1L
        override fun requestFrameAfter(delayMillis: Long) { frameAfter = delayMillis }
    }

    @Test
    fun lottiePlaysAtTheFilesOwnRateAndStopsWhenStopped() {
        val animation = Lottie.parse(mover(fps = 25))
        val host = TimedHost()
        val view = Player(animation)
        val window = Window(host, view)
        var now = 2_000_000_000L
        fun frame() {
            window.testNanos = now
            window.draw(200f, 200f, timeNanos = now)
        }

        frame()
        assertEquals(36L, host.frameAfter, "25 frames a second: the next in 40 ms, or the refresh just before")
        assertEquals(100f, window.boundsOf("player").width, "as large as its stage")
        now += 36_000_000L
        frame()
        assertEquals(40L, host.frameAfter, "that refresh showed the second frame: the next one is the third")
        val before = middleX(window.scene.ops.filterIsInstance<DrawOp.Vector>().single())

        view.playing = false
        host.frameAfter = -1L
        frame()
        now += 500_000_000L
        frame()
        assertEquals(-1L, host.frameAfter, "stopped, it asks for nothing")
        assertEquals(before, middleX(window.scene.ops.filterIsInstance<DrawOp.Vector>().single()), "and stays where it was")
    }

    /** How many frames a window with [fps] frames a second of Lottie draws in a second on a screen of [refresh] Hz. */
    private fun framesDrawn(fps: Int, refresh: Int): Int {
        val host = TimedHost()
        val window = Window(host, Player(Lottie.parse(mover(fps = fps))))
        var due = 0L
        var drawn = 0
        for (tick in 0 until refresh) {
            val now = 1_000_000_000L + tick * 1_000_000_000L / refresh
            if (now < due) continue
            host.frameAfter = -1L
            window.testNanos = now
            window.draw(200f, 200f, timeNanos = now)
            drawn++
            due = if (host.frameAfter >= 0L) now + host.frameAfter * 1_000_000L else Long.MAX_VALUE
        }
        return drawn
    }

    @Test
    fun aFrameOfTheFileIsDrawnOnceWhateverTheScreensRate() {
        for (refresh in listOf(60, 120, 144, 240)) for (fps in listOf(24, 25, 30, 60)) {
            assertTrue(framesDrawn(fps, refresh) in fps - 1..fps + 1, "$fps a second at $refresh Hz: ${framesDrawn(fps, refresh)}")
        }
        // More frames than the screen shows: as many as it does, and it does not stop.
        assertTrue(framesDrawn(240, 144) in 100..144, "240 a second: ${framesDrawn(240, 144)}")
    }

    @Test
    fun aFrameForSomethingElseShowsTheAnimationAsItWasPainted() {
        val window = Window(TimedHost(), Player(Lottie.parse(mover(fps = 25))))
        fun middle(millis: Long): Float {
            window.testNanos = (1000L + millis) * 1_000_000L
            window.draw(200f, 200f, timeNanos = window.testNanos)
            return middleX(window.scene.ops.filterIsInstance<DrawOp.Vector>().single())
        }
        val first = middle(0)
        assertEquals(first, middle(16))
        assertTrue(middle(40) > first)
    }

    @Test
    fun whatIsNoLottieIsRefusedInWords() {
        fun refused(json: String, word: String) {
            val message = assertFailsWith<IllegalArgumentException> { Lottie.parse(json) }.message!!
            assertTrue("Lottie" in message && word in message, message)
        }
        refused("[1, 2]", "JSON object")
        refused("{\"w\": 10", "JSON")
        refused("""{"w":10,"h":10,"fr":30,"ip":0,"op":10}""", "layers")
        refused("""{"w":10,"h":10,"fr":30,"ip":10,"op":5,"layers":[]}""", "before")
        refused("""{"w":10,"h":10,"fr":0,"ip":0,"op":5,"layers":[]}""", "frame rate")
        refused(
            """{"w":10,"h":10,"fr":30,"ip":0,"op":5,"assets":[{"id":"a","layers":[{"ty":0,"refId":"a"}]}],"layers":[{"ty":0,"refId":"a"}]}""",
            "holds itself",
        )
    }

    @Test
    fun aCurvesHandleWithANumberMissingIsDrawn() {
        // "to" and "ti" bend the way between two keys and have an x and a y. A file with one
        // of them cut down to a number, or to none, ended the frame that painted it.
        fun moved(handles: String): Float {
            val json = mover().replace("\"s\":[10,25],", "\"s\":[10,25],$handles,")
            return middleX(vectors(Lottie.parse(json), 15f).single())
        }
        assertEquals(50f, moved("\"to\":[0,0],\"ti\":[0,0]"), 0.01f, "no handles: straight there")
        for (handles in listOf("\"to\":[5],\"ti\":[-5,0]", "\"to\":[5,0],\"ti\":[-5]", "\"to\":[5],\"ti\":[]", "\"to\":[],\"ti\":[5]")) {
            val x = moved(handles)
            assertTrue(x > 10f && x < 90f, "$handles: $x")
        }
    }

    @Test
    fun aKeyframeWithoutANumberIsOneThatDoesNotSayItsValue() {
        // One keyframe, the first of two, the last of two, and an end that is empty.
        val empties = listOf(
            """[{"t":0,"s":[]}]""", """[{"t":0,"s":[],"e":[]},{"t":30,"s":[]}]""",
            """[{"t":0,"s":[]},{"t":30,"s":[50]}]""", """[{"t":0,"s":[50]},{"t":30,"s":[]}]""", """[{"t":0,"s":[50],"e":[]},{"t":30}]""",
        )
        for (empty in empties) {
            val v = """{"a":1,"k":$empty}"""
            val transform = """"a":$v,"p":$v,"s":$v,"r":$v,"o":$v,"sk":$v,"sa":$v"""
            val shapes = listOf(
                """{"ty":"rc","p":$v,"s":$v,"r":$v}""", """{"ty":"el","p":$v,"s":$v}""",
                """{"ty":"sr","sy":1,"p":$v,"r":$v,"pt":$v,"ir":$v,"is":$v,"or":$v,"os":$v}""",
                """{"ty":"rc","p":{"k":[50,50]},"s":{"k":[40,40]},"r":{"k":0}}""",
                """{"ty":"tm","s":$v,"e":$v,"o":$v}""", """{"ty":"fl","c":$v,"o":$v}""", black,
                """{"ty":"st","c":$v,"o":{"k":100},"w":$v,"d":[{"n":"d","v":$v},{"n":"o","v":$v}]}""",
                """{"ty":"gf","t":1,"o":$v,"s":$v,"e":$v,"g":{"p":2,"k":$v}}""",
                """{"ty":"rp","c":$v,"o":$v,"tr":{$transform,"so":$v,"eo":$v}}""",
            )
            val effects = listOf(20, 21, 23, 25, 29).joinToString(",") { type -> """{"ty":$type,"en":1,"ef":[${List(7) { """{"v":$v}""" }.joinToString(",")}]}""" }
            val styles = (0..7).joinToString(",") { """{"ty":$it,"c":$v,"o":$v,"so":$v,"s":$v,"a":$v,"d":$v,"ch":$v,"sr":$v}""" }
            val mask = """{"mode":"a","pt":{"k":{"v":[[0,0],[90,0],[90,90]],"c":true}},"o":$v,"f":$v,"x":$v}"""
            val layers = shapes.map { """{"ty":4,"ip":0,"op":30,"st":0,"ks":{},"shapes":[{"ty":"rc","p":{"k":[50,50]},"s":{"k":[40,40]},"r":{"k":0}},$it,$black]}""" } +
                listOf(""""ks":{$transform}""", """"ks":{},"ef":[$effects]""", """"ks":{},"sy":[$styles]""", """"ks":{},"masksProperties":[$mask]""")
                    .map { """{"ty":4,"ip":0,"op":30,"st":0,$it,"shapes":[${shapes[3]},$black]}""" } +
                """{"ty":0,"ip":0,"op":30,"st":0,"refId":"in","tm":$v,"w":100,"h":100,"ks":{}}"""
            for (layer in layers) {
                val animation = Lottie.parse(
                    """{"fr":30,"ip":0,"op":30,"w":100,"h":100,"assets":[{"id":"in","layers":[${square(black)}]}],"layers":[$layer]}""",
                )
                // What is broken is told when it is read; painting throws nothing.
                for (frame in listOf(0f, 12f, 29.9f)) animation.paint(Scene(), frame, 0f, 0f, 100f, 100f)
            }
        }
        // Without its own value a keyframe has the property's first one, or what the property is by itself.
        fun shown(keys: String) = ops(square(black).replace("\"ks\":{}", "\"ks\":{\"o\":{\"a\":1,\"k\":$keys}}")).count { it is DrawOp.Vector }
        assertEquals(1, shown("""[{"t":0,"s":[]}]"""), "a layer's opacity is 100")
        assertEquals(0, shown("""[{"t":0,"s":[0]},{"t":30,"s":[]}]"""))
    }

    @Test
    fun aPathMayHaveNoPointsForAWhile() {
        // Unlike a number that is missing, that says something: nothing is there.
        val path = """{"ty":"sh","ks":{"a":1,"k":[{"t":0,"h":1,"s":[{"v":[],"i":[],"o":[],"c":true}]},{"t":15,"s":[{"v":[[0,0],[9,0],[9,9]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"c":true}]}]}}"""
        val layer = """{"ty":4,"ip":0,"op":30,"st":0,"ks":{},"shapes":[$path,$black]}"""
        val animation = Lottie.parse("""{"fr":30,"ip":0,"op":30,"w":100,"h":100,"layers":[$layer]}""")
        assertEquals(0, vectors(animation, 5f, h = 100f).size)
        assertEquals(1, vectors(animation, 20f, h = 100f).size)
    }

    @Test
    fun aDamagedFileIsRefusedOrDrawnAndNothingElse() {
        val whole = mover(extra = "," + square(black, extra = styled("""{"ty":1,"c":{"k":[0,0,0]},"o":{"k":[50]},"s":{"k":[4]},"d":{"k":[3]}}""")))
            .replace("\"ks\":{}", """"ks":{"o":{"a":1,"k":[{"t":0,"s":[50]},{"t":30,"s":[90]}]}}""")
        val random = kotlin.random.Random(31)
        var refused = 0
        var drawn = 0
        repeat(1500) { round ->
            val chars = whole.toCharArray()
            repeat(1 + round % 3) { chars[random.nextInt(chars.size)] = "{}[],:\"-e.905"[random.nextInt(13)] }
            // A list that loses what is in it, which single signs seldom do.
            val lists = Regex("\\[[-0-9.,]*]").findAll(whole).toList()
            val damaged = if (round % 3 == 0) whole.replaceRange(lists[random.nextInt(lists.size)].range, "[]") else chars.concatToString()
            val animation = try {
                Lottie.parse(damaged)
            } catch (_: IllegalArgumentException) {
                refused++
                return@repeat
            }
            for (frame in listOf(0f, 7f, 29f)) animation.paint(Scene(), frame, 0f, 0f, 100f, 50f)
            drawn++
        }
        assertTrue(refused > 200 && drawn > 200, "$refused refused, $drawn drawn")
    }

    @Test
    fun whatIsNotDrawnYetIsReadAndLeftOut() {
        // An image that is not in the file, a text that says nothing and a merge: read, and nothing drawn for them.
        val extra = """,{"ty":2,"ind":5,"ip":0,"op":30,"st":0,"refId":"img","ks":{}},
            {"ty":5,"ind":6,"ip":0,"op":30,"st":0,"ks":{},"t":{}}"""
        val animation = Lottie.parse(mover(extra = extra))
        assertEquals(1, vectors(animation, 3f).size)
    }

    @Test
    fun aFileThatAsksForMoreThanIsEverSeenStillGivesItsPicture() {
        val square = """{"ty":4,"ip":0,"op":30,"st":0,"ks":{},"shapes":[
            {"ty":"rc","p":{"k":[50,50]},"s":{"k":[10,10]},"r":{"k":0}},{"ty":"fl","c":{"k":[1,0,0,1]},"o":{"k":100}}]}"""
        fun uses(id: String) = """{"ty":0,"ip":0,"op":30,"st":0,"refId":"$id","ks":{},"w":100,"h":100}"""
        fun file(assets: String, layers: String) = """{"fr":30,"ip":0,"op":30,"w":100,"h":100,"assets":[$assets],"layers":[$layers]}"""
        fun paths(json: String): Int {
            val scene = Scene()
            Lottie.parse(json).paint(scene, 0f, 0f, 0f, 100f, 100f)
            return scene.ops.count { it is DrawOp.Vector }
        }
        // A precomposition used a hundred times is drawn a hundred times, as before.
        assertEquals(100, paths(file("""{"id":"one","layers":[$square]}""", List(100) { uses("one") }.joinToString(","))))
        // Thirty precompositions that each use the next one twice: a thousand million squares,
        // from a file of thirty lines. The picture came never; now it ends where enough is drawn.
        val doubling = (0 until 30).joinToString(",") { """{"id":"c$it","layers":[${uses("c${it + 1}")},${uses("c${it + 1}")}]}""" } +
            "," + """{"id":"c30","layers":[$square]}"""
        assertTrue(paths(file(doubling, uses("c0"))) in 1..100_000)
        // Three repeaters in a row repeat each other: a thousand copies of a thousand of a thousand.
        val repeater = """{"ty":"rp","c":{"k":1000},"o":{"k":0},"tr":{"p":{"k":[0.01,0]},"a":{"k":[0,0]},"s":{"k":[100,100]},"r":{"k":0},"so":{"k":100},"eo":{"k":100}}}"""
        val repeated = """{"ty":4,"ip":0,"op":30,"st":0,"ks":{},"shapes":[
            {"ty":"rc","p":{"k":[50,50]},"s":{"k":[10,10]},"r":{"k":0}},{"ty":"fl","c":{"k":[1,0,0,1]},"o":{"k":100}},$repeater,$repeater,$repeater]}"""
        assertTrue(paths(file("", repeated)) in 1..100_000)
        // And the same as a matte, which is collected on a way of its own.
        val matted = """{"ty":4,"ip":0,"op":30,"st":0,"ks":{},"tt":1,"shapes":[
            {"ty":"rc","p":{"k":[50,50]},"s":{"k":[80,80]},"r":{"k":0}},{"ty":"fl","c":{"k":[0,0,1,1]},"o":{"k":100}}]}"""
        assertTrue(paths(file(doubling, """${uses("c0").dropLast(1)},"td":1},$matted""")) <= 100_000)
    }

    @Test
    fun aFileGetsOnlySoManyLayersOfTheScene() {
        class Layers(json: String) : SceneVisitor by Nothing {
            var opened = 0
            var deepest = 0
            var soft = 0
            private var open = 0

            init { Scene().also { Lottie.parse(json).paint(it, 0f, 0f, 0f, 100f, 100f) }.replay(this) }

            private fun push() {
                opened++
                open++
                deepest = maxOf(deepest, open)
            }

            override fun pushLayer(opacity: Float) = push()
            override fun pushLayer(opacity: Float, blend: BlendMode) = push()
            override fun popLayer() { open-- }
            override fun path(path: Path, x: Float, y: Float, paint: PathPaint) {
                soft += paint.clips.count { it.isSoft } + if (path.blur > 0f) 1 else 0
            }
            override fun vector(path: Path, x: Float, y: Float, scaleX: Float, scaleY: Float, fill: Color, stroke: Color, strokeWidth: Float) {
                if (path.blur > 0f) soft++
            }
        }
        val shapes = """"shapes":[{"ty":"rc","p":{"k":[50,50]},"s":{"k":[10,10]},"r":{"k":0}},{"ty":"fl","c":{"k":[1,0,0,1]},"o":{"k":100}}]"""
        fun square(extra: String = "") = """{"ty":4,"ip":0,"op":30,"st":0,"ks":{"o":{"k":50}}$extra,$shapes}"""
        fun file(assets: String, layers: String) = """{"fr":30,"ip":0,"op":30,"w":100,"h":100,"assets":[$assets],"layers":[$layers]}"""
        fun uses(id: String) = """{"ty":0,"ip":0,"op":30,"st":0,"refId":"$id","ks":{"o":{"k":50}},"w":100,"h":100}"""

        // Three hundred see-through layers side by side, more than any animation has, all come.
        assertEquals(300, Layers(file("", List(300) { square() }.joinToString(","))).opened)
        // Ten thousand do not: each is a picture as large as the animation. What is in them counts too.
        val opened = Layers(file("", List(10_000) { square() }.joinToString(","))).opened
        assertTrue(opened in 450..500, "$opened layers")
        // Nor thirty in each other, which are in memory all at once.
        val nested = (0 until 30).joinToString(",") { """{"id":"c$it","layers":[${square()},${uses("c${it + 1}")}]}""" } +
            "," + """{"id":"c30","layers":[${square()}]}"""
        assertEquals(16, Layers(file(nested, uses("c0"))).deepest)
        // A soft edge is a picture too, on a shape and on what cuts one.
        val feathered = ""","masksProperties":[{"mode":"a","o":{"k":100},"f":{"k":[9,9]},
            "pt":{"k":{"c":true,"v":[[0,0],[99,0],[99,99]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}}]"""
        val blurred = ""","ef":[{"ty":29,"ef":[{"v":{"k":9}},{"v":{"k":1}},{"v":{"k":0}}]}]"""
        for (extra in listOf(feathered, blurred)) {
            val many = Layers(file("", List(10_000) { square(extra) }.joinToString(",")))
            assertTrue(many.soft in 1..500, "${many.soft} soft edges")
            assertTrue(many.opened + many.soft <= 500, "${many.opened} layers and ${many.soft} soft edges")
        }
    }

    /** The paths that [layers] fill, with their paints. */
    private fun painted(layers: String, frame: Float = 0f): List<Pair<Path, PathPaint>> {
        val scene = Scene()
        Lottie.parse("""{"fr":30,"ip":0,"op":30,"w":100,"h":100,"layers":[$layers]}""").paint(scene, frame, 0f, 0f, 100f, 100f)
        val out = ArrayList<Pair<Path, PathPaint>>()
        scene.replay(object : SceneVisitor by Nothing {
            override fun path(path: Path, x: Float, y: Float, paint: PathPaint) { out.add(path to paint) }
        })
        return out
    }

    /** A visitor that draws nothing, for one that looks at one kind of operation only. */
    internal object Nothing : SceneVisitor {
        override fun quad(
            x: Float, y: Float, width: Float, height: Float, topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            fill: Fill?, borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float, borderColor: Color,
        ) {}
        override fun shadow(
            x: Float, y: Float, width: Float, height: Float, topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            shadow: BoxShadow,
        ) {}
        override fun text(layout: TextLayout, x: Float, y: Float) {}
        override fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) {}
        override fun picture(
            image: Image, x: Float, y: Float, width: Float, height: Float,
            sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        ) {}
        override fun vector(
            path: Path, x: Float, y: Float, scaleX: Float, scaleY: Float, fill: Color, stroke: Color, strokeWidth: Float,
        ) {}
        override fun pushClip(
            x: Float, y: Float, width: Float, height: Float, topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        ) {}
        override fun popClip() {}
        override fun pushLayer(opacity: Float) {}
        override fun popLayer() {}
        override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) {}
    }

    private fun square(paint: String, extra: String = "", ind: Int = 1) = """
        {"ty":4,"ind":$ind,"ip":0,"op":30,"st":0,"ks":{}$extra,"shapes":[
          {"ty":"rc","p":{"k":[50,50]},"s":{"k":[40,40]},"r":{"k":0}},$paint]}"""

    private val black = """{"ty":"fl","c":{"k":[0,0,0,1]},"o":{"k":100}}"""

    /** The layers that [layers] push, by opacity and blend mode. */
    private fun pushed(layers: String, assets: String = ""): List<Pair<Float, BlendMode>> {
        val scene = Scene()
        Lottie.parse("""{"fr":30,"ip":0,"op":30,"w":100,"h":100,"assets":[$assets],"layers":[$layers]}""")
            .paint(scene, 0f, 0f, 0f, 100f, 100f)
        return scene.ops.filterIsInstance<DrawOp.PushLayer>().map { it.opacity to it.blend }
    }

    @Test
    fun aLayerMixesWithThoseBelowItInAGroupOfTheirOwn() {
        assertEquals(emptyList(), pushed(square(black)))
        assertEquals(
            listOf(1f to BlendMode.Normal, 1f to BlendMode.Multiply),
            pushed(square(black, extra = ""","bm":1""") + "," + square(black, ind = 2)),
        )
        // "Hard mix" is not known, so the layer lies over the others.
        assertEquals(emptyList(), pushed(square(black, extra = ""","bm":17""")))
    }

    @Test
    fun aPrecompositionKeepsTheMixingToItself() {
        val inside = """{"id":"in","layers":[${square(black, extra = ""","bm":16""")}]}"""
        val layer = """{"ty":0,"ind":1,"refId":"in","w":100,"h":100,"ip":0,"op":30,"st":0,"ks":{}}"""
        assertEquals(listOf(1f to BlendMode.Normal, 1f to BlendMode.Add), pushed(layer, inside))
    }

    private fun effect(type: Int, vararg values: String, on: Int = 1) =
        """{"ty":$type,"en":$on,"ef":[${values.joinToString(",") { """{"v":{"a":0,"k":$it}}""" }}]}"""

    @Test
    fun anEffectGivesALayerOtherColours() {
        fun color(vararg effects: String, paint: String = black): Color? {
            val scene = Scene()
            val layer = square(paint, extra = ""","ef":[${effects.joinToString(",")}]""")
            Lottie.parse("""{"fr":30,"ip":0,"op":30,"w":100,"h":100,"layers":[$layer]}""").paint(scene, 0f, 0f, 0f, 100f, 100f)
            return scene.ops.filterIsInstance<DrawOp.Vector>().single().fill
        }
        val fill = effect(21, "0", "0", "[1,0,0,1]", "0", "0", "0", "0.5")
        val tint = effect(20, "[0,0,1,1]", "[1,1,1,1]", "100")
        val white = """{"ty":"fl","c":{"k":[1,1,1,1]},"o":{"k":100}}"""
        assertEquals(rgba(0xFF000080), color(fill))
        assertEquals(rgb(0x0000FF), color(tint))
        assertEquals(rgb(0xFFFFFF), color(tint, paint = white))
        val tritone = effect(23, "[1,0,0]", "[0,1,0]", "[0,0,1]", "0")
        assertEquals(listOf(rgb(0x0000FF), rgb(0xFF0000)), listOf(color(tritone), color(tritone, paint = white)))
        // The first in the list comes first: the tint sees a red one, a fifth as bright as white.
        assertEquals(rgba(0x3636FF80), color(fill, tint))
        assertEquals(rgb(0x000000), color(effect(20, "[0,0,1,1]", "[1,1,1,1]", "100", on = 0)), "switched off")
        assertEquals(rgb(0x000000), color(effect(29, "4")), "a blur leaves colours alone")
        assertEquals(rgb(0x000000), color(effect(21, "0")), "nor does one without its values")
    }

    /** What [layer] writes at [size] times its own size. */
    private fun ops(layer: String, size: Float = 1f): List<DrawOp> {
        val scene = Scene()
        Lottie.parse("""{"fr":30,"ip":0,"op":30,"w":100,"h":100,"layers":[$layer]}""").paint(scene, 0f, 0f, 0f, 100f * size, 100f * size)
        return scene.ops
    }

    private fun left(path: Path): Float = (0 until path.coordinateCount step 2).minOf { path.coordinate(it) }
    private fun top(path: Path): Float = (1 until path.coordinateCount step 2).minOf { path.coordinate(it) }

    @Test
    fun aShadowLiesUnderItsLayerSoftAndSeeThroughAsAWhole() {
        fun shadow(only: Int = 0, on: Int = 1, opacity: Int = 51) =
            ""","ef":[${effect(25, "[1,0,0,1]", "$opacity", "90", "10", "5", "$only", on = on)}]"""
        // Ten to the right (its direction is clockwise from straight up), at a fifth of its opacity.
        val all = ops(square(black, extra = shadow()), size = 2f)
        assertEquals(listOf(0.2f), all.filterIsInstance<DrawOp.PushLayer>().map { it.opacity })
        val (under, over) = all.filterIsInstance<DrawOp.Vector>()
        assertEquals(listOf<Color?>(rgb(0xFF0000), Color.Black), listOf(under.fill, over.fill))
        assertEquals(80f, left(under.path), 0.01f)
        assertEquals(60f, top(under.path), 0.01f)
        assertEquals(60f, left(over.path), 0.01f)
        assertEquals(6f, under.path.blur, 0.01f)
        assertEquals(0f, over.path.blur)
        assertEquals(listOf<Color?>(rgb(0xFF0000)), ops(square(black, extra = shadow(only = 1))).filterIsInstance<DrawOp.Vector>().map { it.fill })
        assertEquals(1, ops(square(black, extra = shadow(on = 0))).filterIsInstance<DrawOp.Vector>().size)
        assertEquals(1, ops(square(black, extra = shadow(opacity = 0))).filterIsInstance<DrawOp.Vector>().size)
        assertEquals(0, ops(square(black, extra = shadow(opacity = 255))).filterIsInstance<DrawOp.PushLayer>().size)
    }

    private fun styled(vararg styles: String) = ""","sy":[${styles.joinToString(",")}]"""

    @Test
    fun theStylesOfALayerLieUnderAndOverItInTheirOrder() {
        val red = """"c":{"k":[1,0,0,1]},"o":{"k":100}"""
        val shadow = """{"ty":1,$red,"a":{"k":180},"d":{"k":7},"s":{"k":10}}"""
        val glow = """{"ty":3,$red,"s":{"k":20},"ch":{"k":25}}"""
        val stroke = """{"ty":0,"c":{"k":[0,0,1,1]},"s":{"k":5}}"""
        val all = ops(square(black, extra = styled(stroke, glow, shadow)))
        assertEquals(0, all.count { it is DrawOp.PushLayer })
        val drawn = all.filterIsInstance<DrawOp.Vector>()
        assertEquals(listOf<Color?>(rgb(0xFF0000), rgb(0xFF0000), rgb(0x0000FF), Color.Black), drawn.map { it.fill })
        // The light comes from the left, so the shadow falls to the right. A quarter of the glow is the shape grown.
        for ((at, place) in listOf(37f, 25f, 25f, 30f).withIndex()) assertEquals(place, left(drawn[at].path), 0.02f, "$at")
        for ((at, blur) in listOf(6f, 9f, 0f, 0f).withIndex()) assertEquals(blur, drawn[at].path.blur, 0.01f, "$at")
        // In the page's pixels, whatever the layer's own size is.
        val large = square(black, extra = styled(stroke)).replace(""""ks":{}""", """"ks":{"s":{"k":[200,200]}}""")
        assertEquals(60f - 5f, left(ops(large).filterIsInstance<DrawOp.Vector>().first().path), 0.02f)
        assertEquals(1, ops(square(black, extra = styled("""{"ty":5,$red}""", """{"ty":1}"""))).filterIsInstance<DrawOp.Vector>().size)
    }

    @Test
    fun aStyleInsideALayerIsCutOutOfItsColourAndThenByIt() {
        val glow = """{"ty":4,"c":{"k":[1,0,0,1]},"o":{"k":50},"s":{"k":10}"""
        fun layers(style: String, more: String = "") = ops(square(black, extra = styled(style) + more)).filterIsInstance<DrawOp.PushLayer>()
        val edge = layers("$glow}")
        assertEquals(listOf(BlendMode.Normal, BlendMode.Cut, BlendMode.Mask), edge.map { it.blend })
        assertEquals(listOf(0.5f, 1f, 1f), edge.map { it.opacity })
        assertEquals(listOf(BlendMode.Normal, BlendMode.Mask, BlendMode.Mask), layers("$glow,\"sr\":{\"k\":2}}").map { it.blend })
        // Its shadow has nothing inside.
        val shadow = ""","ef":[${effect(25, "[0,0,0,1]", "255", "90", "10", "5", "1")}]"""
        assertEquals(edge.size, layers("$glow}", shadow).size)
        val colors = ops(square(black, extra = styled("""{"ty":7,"c":{"k":[1,1,1,1]},"so":{"k":100}}"""))).filterIsInstance<DrawOp.Vector>()
        assertEquals(listOf<Color?>(Color.White), colors.map { it.fill })
    }

    @Test
    fun aBlurIsMeasuredWhereAfterEffectsMeasuresIt() {
        fun blur(layer: String, size: Float = 1f) = ops(layer, size).filterIsInstance<DrawOp.Vector>().single().path.blur
        fun soft(vararg values: String) = ""","ef":[${effect(29, *values)}]"""
        assertEquals(6f, blur(square(black, extra = soft("10", "1"))), 0.01f)
        assertEquals(12f, blur(square(black, extra = soft("10", "1")), size = 2f), 0.01f)
        // A shape is blurred as it stands on the stage, a solid layer before it is sized.
        val half = """"ks":{"s":{"k":[50,50]}}"""
        assertEquals(6f, blur(square(black, extra = soft("10", "1")).replace(""""ks":{}""", half)), 0.01f)
        assertEquals(3f, blur("""{"ty":1,"ind":1,"ip":0,"op":30,"st":0,$half,"sw":40,"sh":40,"sc":"#000000"${soft("10", "1")}}"""), 0.01f)
        // Two after each other are one, as wide as the way across both.
        val twice = ""","ef":[${effect(29, "30", "1")},${effect(29, "40", "1")}]"""
        assertEquals(30f, blur(square(black, extra = twice)), 0.01f)
    }

    @Test
    fun aBlurInOneDirectionIsDrawnAsAPicture() {
        val smear = ""","ef":[${effect(29, "10", "2")}]"""
        fun made(layer: String) = ops(layer)
        fun layers(ops: List<DrawOp>) = ops.filterIsInstance<DrawOp.PushLayer>().map { it.blend }
        val plain = made(square(black, extra = smear))
        val picture = plain.filterIsInstance<DrawOp.Picture>().single()
        assertEquals(emptyList(), layers(plain))
        assertEquals(0, plain.count { it is DrawOp.Vector })
        // As high as the shape is, but for a clear line above and below, and wider on both sides.
        assertTrue(picture.bounds.height <= 42f && picture.bounds.width > 40f + 2 * 3f * 2, "${picture.bounds}")
        val mask = ""","masksProperties":[{"mode":"a","inv":false,"o":{"k":100},
            "pt":{"k":{"v":[[40,40],[60,40],[60,60]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"c":true}}}]"""
        assertEquals(emptyList(), layers(made(square(black, extra = smear + mask))), "its mask is in the picture")
        val gradient = """{"ty":"gf","o":{"k":100},"t":1,"s":{"k":[30,0]},"e":{"k":[70,0]},"g":{"p":2,"k":{"k":[0,1,0,0, 1,0,0,1]}}}"""
        assertEquals(listOf(BlendMode.Normal, BlendMode.Mask), layers(made(square(gradient, extra = smear))), "a gradient keeps its colours in place")
        // What a matte cuts is not smeared with the layer, and no path cuts a picture.
        val matted = made(square(black, ""","td":1""") + "," + square(black, ""","tt":1$smear""", ind = 2))
        assertEquals(listOf(BlendMode.Normal, BlendMode.Mask), layers(matted))
        // As a matte it cuts as it is drawn, too.
        val matte = made(square(black, ""","td":1$smear""") + "," + square(black, ""","tt":1""", ind = 2))
        assertEquals(1, matte.count { it is DrawOp.Picture })
    }

    @Test
    fun aMaskFadesOutAndIsWiderOrNarrowerThanItsPath() {
        fun masked(more: String, paint: String = black, mode: String = "a") = square(
            paint,
            ""","masksProperties":[{"mode":"$mode","inv":false,"o":{"k":100},$more,
                "pt":{"k":{"v":[[40,40],[60,40],[60,60],[40,60]],"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"c":true}}}]""",
        )
        fun shape(more: String) = painted(masked(more)).single().second.clips.single().shapes.single()
        assertEquals(7.6f, shape(""""f":{"k":[10,10]}""").blur, 0.01f)
        assertEquals(3.8f, shape(""""f":{"k":[0,10]}""").blur, 0.01f)
        assertEquals(0f, shape(""""f":{"k":[0,0]}""").blur)
        val wider = shape(""""x":{"k":6}""")
        assertEquals(34f, left(wider), 0.05f)
        assertEquals(34f, top(wider), 0.05f)
        assertEquals(1, (0 until wider.verbCount).count { wider.verb(it) == Path.Verb.Move })
        val narrower = shape(""""x":{"k":-6}""")
        assertEquals(46f, left(narrower), 0.05f)
        assertEquals(46f, top(narrower), 0.05f)
        assertEquals(emptyList(), painted(masked(""""x":{"k":-11}""")).flatMap { it.second.clips.single().shapes }.filter { it.verbCount > 0 }, "nothing is left of it")
        // Of two shapes the lower one would shine through at a soft edge if each were cut alone.
        val two = """$black,{"ty":"fl","c":{"k":[1,0,0,1]},"o":{"k":100}}"""
        fun layers(layer: String) = ops(layer).filterIsInstance<DrawOp.PushLayer>().map { it.blend }
        assertEquals(emptyList(), layers(masked(""""x":{"k":0}""", two)))
        assertEquals(listOf(BlendMode.Normal, BlendMode.Mask), layers(masked(""""f":{"k":[9,9]}""", two)))
        assertEquals(emptyList(), layers(masked(""""f":{"k":[9,9]}""")))
    }

    @Test
    fun anEffectOfAPrecompositionReachesWhatIsInItAndNothingAfter() {
        val fill = ""","ef":[${effect(21, "0", "0", "[1,0,0,1]", "0", "0", "0", "1")}]"""
        val scene = Scene()
        Lottie.parse(
            """{"fr":30,"ip":0,"op":30,"w":100,"h":100,"assets":[{"id":"in","layers":[${square(black)}]}],"layers":[
                ${square(black, ind = 2)},{"ty":0,"ind":1,"refId":"in","w":100,"h":100,"ip":0,"op":30,"st":0,"ks":{}$fill}]}""",
        ).paint(scene, 0f, 0f, 0f, 100f, 100f)
        assertEquals(listOf<Color?>(rgb(0xFF0000), Color.Black), scene.ops.filterIsInstance<DrawOp.Vector>().map { it.fill })
    }

    @Test
    fun aGradientTakesStopsOfItsColoursAndOfItsOpacity() {
        // Red to blue with a hard edge in the middle, faded towards the end.
        val gradient = """{"ty":"gf","o":{"k":100},"t":1,"s":{"k":[30,0]},"e":{"k":[70,0]},
            "g":{"p":4,"k":{"k":[0,1,0,0, 0.5,1,0,0, 0.5,0,0,1, 1,0,0,1, 0,1, 1,0]}}}"""
        val paint = painted(square(gradient)).single().second.gradient!!
        assertEquals(rgb(0xFF0000), paint.colorAt(0f))
        assertEquals(listOf(0f, 0.5f, 0.5f, 1f), paint.stops.map { it.position })
        assertEquals(rgba(0xFF000080), paint.stops[1].color)
        assertEquals(rgba(0x0000FF80), paint.stops[2].color)
        assertEquals(0, paint.colorAt(1f).alpha)
        assertEquals(30f, paint.tx)
        assertEquals(40f, paint.a)
    }

    @Test
    fun aMatteThatIsNoPlainShapeCutsAsItIsDrawn() {
        fun gradient(opacity: String) = """{"ty":"gf","o":{"k":100},"t":1,"s":{"k":[30,0]},"e":{"k":[70,0]},
            "g":{"p":2,"k":{"k":[0,1,0,0, 1,0,0,1$opacity]}}}"""
        val fading = gradient(", 0,1, 1,0")
        fun cuts(matte: String, type: Int, extra: String = "") =
            pushed(square(matte, ""","td":1$extra""") + "," + square(black, ""","tt":$type""", ind = 2)).map { it.second }
        assertEquals(emptyList(), cuts(black, 1), "one colour cuts as a path")
        assertEquals(emptyList(), cuts(gradient(""), 1), "and so does a gradient that is nowhere see-through")
        val modes = listOf(BlendMode.Mask, BlendMode.Cut, BlendMode.MaskByBrightness, BlendMode.CutByBrightness)
        for ((i, mode) in modes.withIndex()) assertEquals(listOf(BlendMode.Normal, mode), cuts(fading, i + 1))
        assertEquals(listOf(BlendMode.Normal, BlendMode.MaskByBrightness), cuts(gradient(""), 3))
        // Two that are each other's matte: it ends.
        assertTrue(cuts(fading, 1, ""","tt":1,"tp":2""").size < 40)
    }

    @Test
    fun aMatteKeepsItsOwnColoursUnderTheEffectsOfWhatItCuts() {
        val gradient = """{"ty":"gf","o":{"k":100},"t":1,"s":{"k":[30,0]},"e":{"k":[70,0]},"g":{"p":2,"k":{"k":[0,1,1,1, 1,0,0,0]}}}"""
        val fill = ""","ef":[${effect(21, "0", "0", "[1,0,0,1]", "0", "0", "0", "1")}]"""
        val inner = square(gradient, ""","td":1""") + "," + square(black, ""","tt":3""", ind = 2)
        val scene = Scene()
        Lottie.parse(
            """{"fr":30,"ip":0,"op":30,"w":100,"h":100,"assets":[{"id":"in","layers":[$inner]}],"layers":[
                {"ty":0,"ind":1,"refId":"in","w":100,"h":100,"ip":0,"op":30,"st":0,"ks":{}$fill}]}""",
        ).paint(scene, 0f, 0f, 0f, 100f, 100f)
        val colors = ArrayList<Color>()
        scene.replay(object : SceneVisitor by Nothing {
            override fun vector(path: Path, x: Float, y: Float, scaleX: Float, scaleY: Float, fill: Color, stroke: Color, strokeWidth: Float) { colors.add(fill) }
            override fun path(path: Path, x: Float, y: Float, paint: PathPaint) { colors.add(paint.gradient!!.stops[0].color) }
        })
        assertEquals(listOf(rgb(0xFF0000), Color.White), colors)
    }

    /** What [shapes] draw as plain fills and strokes. */
    private fun drawn(shapes: String, frame: Float = 0f): List<DrawOp.Vector> = vectors(
        Lottie.parse("""{"fr":30,"ip":0,"op":30,"w":100,"h":100,"layers":[{"ty":4,"ind":1,"ip":0,"op":30,"st":0,"ks":{},"shapes":[$shapes]}]}"""),
        frame, 100f, 100f,
    )

    private fun box(x: Int, y: Int, w: Int, h: Int) = """{"ty":"rc","p":{"k":[$x,$y]},"s":{"k":[$w,$h]},"r":{"k":0}}"""

    @Test
    fun aFillGoesByTheRuleTheFileNames() {
        val rings = box(50, 50, 80, 80) + "," + box(50, 50, 40, 40)
        fun rule(r: String) = drawn("""$rings,{"ty":"fl","c":{"k":[0,0,0,1]},"o":{"k":100}$r}""").single().path.isEvenOdd
        assertEquals(listOf(false, false, true), listOf(rule(""), rule(""","r":1"""), rule(""","r":2""")))
    }

    @Test
    fun mergedPathsAreOneShapeForWhatIsBelowThem() {
        val two = box(30, 50, 40, 40) + "," + box(50, 50, 40, 40)
        fun shapes(mode: Int, below: String = black) = drawn("""$two,{"ty":"mm","mm":$mode},$below""").single().path
        fun contours(path: Path) = (0 until path.verbCount).count { path.verb(it) == Path.Verb.Move }
        fun left(path: Path) = (0 until path.coordinateCount step 2).minOf { path.coordinate(it) }
        fun right(path: Path) = (0 until path.coordinateCount step 2).maxOf { path.coordinate(it) }
        assertEquals(2, contours(shapes(1)), "laid over each other only")
        assertEquals(listOf(10f, 70f), shapes(2).let { listOf(left(it), right(it)) })
        assertEquals(1, contours(shapes(2)))
        assertEquals(listOf(10f, 30f), shapes(3).let { listOf(left(it), right(it)) })
        assertEquals(listOf(30f, 50f), shapes(4).let { listOf(left(it), right(it)) })
        assertEquals(2, contours(shapes(5)))
        // What is above the merge is drawn as it was, and a trim below it follows the one outline.
        val above = drawn("""$two,$black,{"ty":"mm","mm":4},$black""")
        assertEquals(listOf(2, 1), above.map { contours(it.path) }.sortedDescending())
        val line = """{"ty":"tm","s":{"k":0},"e":{"k":50},"o":{"k":0},"m":1},{"ty":"st","c":{"k":[0,0,0,1]},"o":{"k":100},"w":{"k":2},"lc":2,"lj":2}"""
        val half = shapes(2, line)
        assertEquals(1, contours(half))
        // Half of the outline of 60 by 40 is as long as one long and one short side.
        assertEquals(100f, length(half), 0.5f)
        assertEquals(emptyList(), drawn("""${box(20, 50, 20, 20)},${box(70, 50, 20, 20)},{"ty":"mm","mm":4},$black"""), "nothing in common")
    }

    private fun length(path: Path): Float {
        // Straight lines only: from each curve's end to the next.
        var total = 0f
        var x = path.coordinate(0)
        var y = path.coordinate(1)
        for (i in 6 until path.coordinateCount step 6) {
            total += kotlin.math.abs(path.coordinate(i) - x) + kotlin.math.abs(path.coordinate(i + 1) - y)
            x = path.coordinate(i)
            y = path.coordinate(i + 1)
        }
        return total
    }

    @Test
    fun masksBecomeClipsThatCombineExactly() {
        fun mask(mode: String, o: Int = 100, inv: Boolean = false) = """{"mode":"$mode","inv":$inv,"o":{"k":$o},
            "pt":{"k":{"v":[[0,0],[9,0],[9,9]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"c":true}}}"""
        fun clips(vararg masks: String) =
            painted(square(black, ""","masksProperties":[${masks.joinToString()}]""")).map { it.second.clips.map { c -> c.shapes.size to c.holes.size } }
        assertEquals(listOf(listOf(1 to 0)), clips(mask("a")))
        assertEquals(listOf(listOf(0 to 1)), clips(mask("s")))
        assertEquals(listOf(listOf(2 to 0)), clips(mask("a"), mask("a")))
        // What is taken away and then added again shows: (a or c) and (not b or c).
        assertEquals(listOf(listOf(2 to 0, 1 to 1)), clips(mask("a"), mask("s"), mask("a")))
        assertEquals(emptyList(), clips(mask("a", o = 0)), "a mask without opacity shows nothing")
        assertEquals(emptyList(), clips(mask("n")), "a mask that is off cuts nothing, and the square is a plain path")
    }

    @Test
    fun aMatteIsNotDrawnItselfAndCutsTheLayerBelowIt() {
        val matte = square(black, ""","td":1""")
        val cut = painted(matte + "," + square(black, ""","tt":1""", ind = 2)).single().second
        assertEquals(1, cut.clips.single().shapes.size)
        assertEquals(1, painted(matte + "," + square(black, ""","tt":2""", ind = 2)).single().second.clips.single().holes.size)
        assertEquals(0, painted(matte + "," + square(black, ""","tt":3""", ind = 2)).size, "black lets nothing through by brightness")
    }

    /** The outline of a stroke [width] wide along straight lines through [xy], as the box around it. */
    private fun outline(xy: FloatArray, closed: Boolean, width: Float, end: StrokeEnd, corner: StrokeCorner, limit: Float = 4f): List<Float> {
        val points = ArrayList<Float>(listOf(xy[0], xy[1]))
        val n = xy.size / 2
        for (k in 1 until if (closed) n + 1 else n) repeat(3) { points.add(xy[2 * (k % n)]); points.add(xy[2 * (k % n) + 1]) }
        val path = Path()
        strokeOutline(listOf(Contour(points.toFloatArray(), closed)), width, end, corner, limit, path)
        val xs = (0 until path.coordinateCount step 2).map { path.coordinate(it) }
        val ys = (0 until path.coordinateCount step 2).map { path.coordinate(it + 1) }
        return listOf(xs.min(), ys.min(), xs.max(), ys.max()).map { round(it * 100) / 100f }
    }

    @Test
    fun aStrokesOutlineHasTheEndsAndCornersAskedFor() {
        val line = floatArrayOf(10f, 10f, 30f, 10f)
        assertEquals(listOf(10f, 6f, 30f, 14f), outline(line, false, 8f, StrokeEnd.Butt, StrokeCorner.Miter))
        assertEquals(listOf(6f, 6f, 34f, 14f), outline(line, false, 8f, StrokeEnd.Square, StrokeCorner.Miter))
        assertEquals(34f, outline(line, false, 8f, StrokeEnd.Round, StrokeCorner.Miter)[2], 0.05f)
        val right = floatArrayOf(10f, 10f, 30f, 10f, 30f, 30f)
        assertEquals(34f, outline(right, false, 8f, StrokeEnd.Butt, StrokeCorner.Miter)[2])
        assertEquals(listOf(6f, 6f, 34f, 34f), outline(floatArrayOf(10f, 10f, 30f, 10f, 30f, 30f, 10f, 30f), true, 8f, StrokeEnd.Butt, StrokeCorner.Miter))
        // A point too sharp for the limit is cut off.
        val sharp = floatArrayOf(10f, 10f, 40f, 11f, 10f, 12f)
        assertTrue(outline(sharp, false, 4f, StrokeEnd.Butt, StrokeCorner.Miter)[2] < 41f)
        assertTrue(outline(sharp, false, 4f, StrokeEnd.Butt, StrokeCorner.Miter, limit = 100f)[2] > 90f)
    }

    private fun assertEquals(expected: Float, actual: Float, within: Float, message: String? = null) =
        assertTrue(abs(expected - actual) <= within, (message?.let { "$it: " } ?: "") + "$actual, not $expected")
}
