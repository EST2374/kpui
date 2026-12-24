package dev.kpui

import kotlin.math.abs
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The text layers of a Lottie (K17): where their letters stand and what moves them. What they
 * look like is held against Skia's own Lottie player in `LottieSkottieTest`; what that does not
 * know, tracking, an animator's skew and anchor and the height of an alignment, is only here.
 *
 * The letters are boxes: 40 wide and 70 tall in the 50 that each takes, at size 100. A text here
 * has size 10, so its letters are 5 apart.
 */
class LottieTextTest {
    private val letters = "ABC".map { ch ->
        """{"ch":"$ch","style":"Bold","w":50,"fFamily":"Boxes","data":{"shapes":[{"ty":"gr","it":[{"ty":"sh","ks":{"a":0,"k":
            {"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"v":[[0,0],[40,0],[40,-70],[0,-70]],"c":true}}}]}]}}"""
    } + """{"ch":" ","style":"Bold","w":50,"fFamily":"Boxes","data":{}}"""

    private fun document(text: String, more: String = "") =
        """{"s":10,"f":"Boxes-Bold","t":"$text","j":0,"tr":0,"lh":12,"ls":0,"fc":[0,0,0]$more}"""

    private fun layer(documents: String, animators: String = "", more: String = """"g":1,"a":{"a":0,"k":[0,0]}""", extra: String = "") =
        """{"ty":5,"ind":1,"ip":0,"op":30,"st":0,"ks":{"p":{"a":0,"k":[50,50]}},"t":{"d":{"k":[$documents]},"m":{$more},"a":[$animators]}$extra}"""

    private fun says(text: String, more: String = "", animators: String = "") = layer("""{"t":0,"s":${document(text, more)}}""", animators)

    private fun animation(layers: String): Lottie = Lottie.parse(
        """{"fr":30,"ip":0,"op":30,"w":100,"h":100,"layers":[$layers],"chars":[${letters.joinToString(",")}],
            "fonts":{"list":[{"fName":"Boxes-Bold","fFamily":"Boxes","fStyle":"Bold","ascent":80}]}}""",
    )

    private fun ops(layers: String, frame: Float = 0f, text: TextLayoutCache? = null): List<DrawOp> {
        val scene = Scene()
        animation(layers).paint(scene, frame, 0f, 0f, 100f, 100f, text)
        return scene.ops
    }

    /** The boxes of the letters drawn, as left, top, right and bottom. */
    private fun boxes(layers: String, frame: Float = 0f): List<List<Float>> = ops(layers, frame).filterIsInstance<DrawOp.Vector>().flatMap { op ->
        // A start point and four curves for each letter.
        (0 until op.path.coordinateCount step 26).map { at ->
            val xs = (at until at + 26 step 2).map { op.path.coordinate(it) }
            val ys = (at until at + 26 step 2).map { op.path.coordinate(it + 1) }
            listOf(xs.min(), ys.min(), xs.max(), ys.max()).map { round(it * 100) / 100f }
        }
    }

    private fun lefts(layers: String, frame: Float = 0f) = boxes(layers, frame).map { it[0] }

    @Test
    fun lettersAreDrawnWithTheShapesOfTheFile() {
        assertEquals(listOf(listOf(50f, 43f, 54f, 50f), listOf(55f, 43f, 59f, 50f)), boxes(says("AB")))
        assertEquals(1, ops(says("AB")).filterIsInstance<DrawOp.Vector>().size, "one paint for letters of one colour")
        assertEquals(listOf(50f, 60f), lefts(says("A B")))
    }

    @Test
    fun linesAreSetFromTheLeftTheRightAndTheMiddle() {
        assertEquals(listOf(50f, 55f, 50f), lefts(says("AB\\rC")))
        assertEquals(listOf(40f, 45f, 45f), lefts(says("AB\\rC", ""","j":1""")))
        assertEquals(listOf(45f, 50f, 47.5f), lefts(says("AB\\rC", ""","j":2""")))
        assertEquals(listOf(43f, 55f), boxes(says("A\\rC")).map { it[1] })
    }

    @Test
    fun trackingStandsBetweenLettersAndNotAfterTheLast() {
        assertEquals(listOf(50f, 57f, 64f), lefts(says("ABC", ""","tr":200""")))
        assertEquals(listOf(31f, 38f, 45f), lefts(says("ABC", ""","tr":200,"j":1""")))
        // An animator's is in pixels: half before a letter and half after it, inside the line.
        val tracking = """{"a":{"t":{"a":0,"k":4}}}"""
        assertEquals(listOf(50f, 59f, 68f), lefts(says("ABC", animators = tracking)))
        assertEquals(listOf(27f, 36f, 45f), lefts(says("ABC", ""","j":1""", tracking)))
    }

    @Test
    fun textInABoxIsWrappedAtItsSpaces() {
        fun wrapped(text: String, width: Int) = boxes(says(text, ""","sz":[$width,60],"ps":[10,-20]""")).map { it[0] to it[3] }
        // The first line stands an ascent below the box's top, 80 hundredths of the size.
        assertEquals(listOf(60f to 38f, 65f to 38f, 60f to 50f, 65f to 50f), wrapped("AB CA", 18))
        assertEquals(listOf(60f to 38f, 65f to 38f, 60f to 50f), wrapped("ABC", 11), "a word longer than the box is broken")
        assertEquals(4, wrapped("AB CA", 60).count { it.second == 38f })
    }

    @Test
    fun whatItSaysChangesAtOnceAtAKeyframe() {
        val text = layer("""{"t":0,"s":${document("A")}},{"t":10,"s":${document("ABC")}},{"t":20,"s":${document("")}}""")
        assertEquals(listOf(1, 1, 3, 0), listOf(0f, 9.9f, 10f, 25f).map { boxes(text, it).size })
    }

    @Test
    fun aStrokeLiesUnderTheFillUnlessTheFileSaysOver() {
        fun colors(over: Boolean) = ops(says("A", ""","sc":[1,0,0],"sw":2,"of":$over""")).filterIsInstance<DrawOp.Vector>().map { it.fill }
        val red = Color(0xFFFF0000.toInt())
        assertEquals(listOf<Color?>(red, Color.Black), colors(false))
        assertEquals(listOf<Color?>(Color.Black, red), colors(true))
    }

    /** [text] along a straight line of 40 to the point ([x], [y]), with [how] it stands there. */
    private fun along(text: String, how: String = "", x: Int = 40, y: Int = 0, more: String = "", mask: Int = 0): String {
        val line = """{"mode":"n","pt":{"a":0,"k":{"i":[[0,0],[0,0]],"o":[[0,0],[0,0]],"v":[[0,0],[$x,$y]],"c":false}},"o":{"a":0,"k":100}}"""
        return layer(
            """{"t":0,"s":${document(text, more)}}""", more = """"g":1,"a":{"a":0,"k":[0,0]}},"p":{"m":$mask$how""",
            extra = ""","masksProperties":[$line]""",
        )
    }

    private fun still(name: String, value: Int) = ""","$name":{"a":0,"k":$value}"""

    @Test
    fun textStandsAlongAPathBetweenItsMargins() {
        assertEquals(listOf(50f, 55f), lefts(along("AB")))
        assertEquals(listOf(53f, 58f), lefts(along("AB", still("f", 3) + still("l", -4))))
        assertEquals(listOf(76f, 81f), lefts(along("AB", still("f", 3) + still("l", -4), more = ""","j":1""")))
        assertEquals(listOf(65f, 70f), lefts(along("AB", more = ""","j":2""")))
        // Beyond the end of an open path it goes on straight.
        assertEquals(listOf(48f, 88f), lefts(along("A", still("f", -2))) + lefts(along("A", still("f", 38))))
        assertEquals(boxes(says("AB")), boxes(along("AB", mask = 3)), "without the mask it names, it stands as it would")
    }

    @Test
    fun textAlongAPathIsSpreadOverAllOfItIfTheFileSaysSo() {
        assertEquals(listOf(50f, 67.5f, 85f), lefts(along("ABC", still("a", 1))))
        assertEquals(listOf(52f, 67f, 82f), lefts(along("ABC", still("a", 1) + still("f", 2) + still("l", -3), more = ""","j":2""")))
    }

    @Test
    fun lettersTurnWithThePathUnlessTheFileKeepsThemUpright() {
        // Down the page: a letter's top is to the right, its middle, 2.5 along, on the line.
        assertEquals(listOf(listOf(50f, 50f, 57f, 54f)), boxes(along("A", x = 0, y = 40)))
        assertEquals(listOf(listOf(47.5f, 45.5f, 51.5f, 52.5f)), boxes(along("A", still("p", 0), x = 0, y = 40)))
        // Backwards it begins at the other end, upside down.
        assertEquals(listOf(listOf(86f, 50f, 90f, 57f)), boxes(along("A", still("r", 1))))
    }

    @Test
    fun aSystemFontsLettersStandAlongAPathOneByOne() {
        assertEquals(3, ops(along("xyz"), text = TextLayoutCache(FakeTextSystem())).count { it is DrawOp.Text })
    }

    private fun selected(moves: String, selector: String) = """{"a":{$moves},"s":{"t":0,"b":1,"sh":1,"r":1,$selector}}"""

    @Test
    fun anAnimatorMovesTheLettersItsSelectorTakesHoldOf() {
        val up = """"p":{"a":0,"k":[0,-10]}"""
        val half = selected(up, """"s":{"a":0,"k":50},"e":{"a":0,"k":100}""")
        assertEquals(listOf(43f, 33f), boxes(says("AB", animators = half)).map { it[1] })
        val byLetter = """{"a":{$up},"s":{"b":1,"sh":1,"r":2,"s":{"a":0,"k":0},"e":{"a":0,"k":1.5}}}"""
        assertEquals(listOf(33f, 38f, 43f), boxes(says("ABC", animators = byLetter)).map { it[1] })
        val words = """{"a":{$up},"s":{"b":3,"sh":1,"r":2,"s":{"a":0,"k":1}}}"""
        assertEquals(listOf(43f, 43f, 33f), boxes(says("AB C", animators = words)).map { it[1] })
        val lines = """{"a":{$up},"s":{"b":4,"sh":1,"r":2,"s":{"a":0,"k":0},"e":{"a":0,"k":1}}}"""
        assertEquals(listOf(33f, 33f, 55f), boxes(says("AB\\rC", animators = lines)).map { it[1] })
        val noSpaces = """{"a":{$up},"s":{"b":2,"sh":1,"r":2,"s":{"a":0,"k":1},"e":{"a":0,"k":2}}}"""
        assertEquals(listOf(43f, 33f), boxes(says("A B", animators = noSpaces)).map { it[1] })
    }

    @Test
    fun aLetterTurnsAndGrowsAroundItsMiddleOnTheBaseline() {
        val twice = """{"a":{"s":{"a":0,"k":[200,200]}}}"""
        // The middle of what it takes, 2.5 of 5, stays at 52.5.
        assertEquals(listOf(47.5f, 36f, 55.5f, 50f), boxes(says("A", animators = twice)).single())
        val text = """{"t":0,"s":${document("A")}}"""
        // Moved to its right edge, and down by the height of capitals.
        assertEquals(listOf(45f, 27.43f, 53f, 41.43f), boxes(layer(text, twice, """"g":1,"a":{"a":0,"k":[100,100]}""")).single())
        val pair = """{"t":0,"s":${document("AB")}}"""
        assertEquals(listOf(45f, 55f), lefts(layer(pair, twice, """"g":2,"a":{"a":0,"k":[0,0]}""")), "a word around its own middle")
    }

    @Test
    fun anAnimatorsAnchorAndSkewMoveALetter() {
        assertEquals(listOf(47f, 47f, 51f, 54f), boxes(says("A", animators = """{"a":{"a":{"a":0,"k":[3,-4]}}}""")).single())
        // Across by as much as it is tall, away from the baseline.
        assertEquals(listOf(50f, 43f, 61f, 50f), boxes(says("A", animators = """{"a":{"sk":{"a":0,"k":45}}}""")).single())
    }

    @Test
    fun aLaterAnimatorBringsBackWhatOneHid() {
        val hide = """{"a":{"o":{"a":0,"k":0}}}"""
        assertEquals(0, boxes(says("A", animators = hide)).size)
        assertEquals(1, boxes(says("A", animators = """$hide,{"a":{"o":{"a":0,"k":100}}}""")).size)
    }

    private fun selector(shape: Int, start: Float = 0f, end: Float = 100f, shuffled: Boolean = false) = LottieSelector(
        LottieProp.constant(start), LottieProp.constant(end), null, null, false, 1, shape, null, null, null, shuffled,
    )

    private fun holds(selector: LottieSelector, total: Int = 4) = (0 until total).map { round(selector.hold(it, total, 0f) * 1000) / 1000f }

    @Test
    fun theShapesOfASelectorSayHowItsHoldComesAndGoes() {
        assertEquals(listOf(0f, 0.5f, 1f, 0f), holds(selector(1, 37.5f, 75f)))
        assertEquals(listOf(0.125f, 0.375f, 0.625f, 0.875f), holds(selector(2)))
        assertEquals(listOf(0.875f, 0.625f, 0.375f, 0.125f), holds(selector(3)))
        assertEquals(listOf(0.25f, 0.75f, 0.75f, 0.25f), holds(selector(4)))
        assertEquals(listOf(0.661f, 0.968f, 0.968f, 0.661f), holds(selector(5)))
        assertEquals(listOf(0.146f, 0.854f, 0.854f, 0.146f), holds(selector(6)))
        // Ends that lie the wrong way round are swapped.
        assertEquals(listOf(0f, 1f, 1f, 0f), holds(selector(1, 75f, 25f)))
        assertEquals(listOf(0f, 0f, 1f, 1f), holds(selector(2, 50f, 50f)))
    }

    @Test
    fun aShuffledSelectorTakesEveryLetterOnceInTheSameOrderEachTime() {
        val order = holds(selector(2, shuffled = true), 20)
        assertEquals(holds(selector(2), 20), order.sorted())
        assertTrue(order != order.sorted())
        assertEquals(order, holds(selector(2, shuffled = true), 20))
    }

    @Test
    fun lettersWithoutShapesComeFromTheTextSystemAtTheirOwnSize() {
        val system = TextLayoutCache(FakeTextSystem())
        system.changeFontScale { it * 2f }
        val text = ops(says("xyz", ""","j":2"""), text = system).filterIsInstance<DrawOp.Text>().single()
        // Whole, 0.6 of the size for each letter, with its baseline at 50, whatever size the user reads at.
        assertEquals("xyz", text.layout.text)
        assertEquals(18f, text.layout.width, 0.01f)
        assertEquals(41f, text.x, 0.01f)
        assertEquals(50f - text.layout.firstBaseline, text.y, 0.01f)
        // Letters that move by themselves are laid out one by one; a line with some shapes is mixed.
        val apart = ops(says("xyz", animators = """{"a":{"p":{"a":0,"k":[0,5]}}}"""), text = system)
        assertEquals(listOf(50f, 56f, 62f), apart.filterIsInstance<DrawOp.Text>().map { it.x })
        val mixed = ops(says("AxB"), text = system)
        assertEquals(listOf(2, 1), listOf(mixed.count { it is DrawOp.Vector }, mixed.count { it is DrawOp.Text }))
        assertEquals(0, ops(says("xyz")).count { it is DrawOp.Text }, "without a text system there is nothing to draw them with")
    }

    @Test
    fun aMaskCutsWhatNoPathCutsAsALayer() {
        val mask = ""","masksProperties":[{"mode":"a","inv":false,"o":{"a":0,"k":100},"pt":{"a":0,"k":{"v":[[0,0],[9,0],[9,9]],
            "i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"c":true}}}]"""
        val system = TextLayoutCache(FakeTextSystem())
        fun layers(text: String): List<BlendMode> {
            val scene = Scene()
            animation(layer("""{"t":0,"s":${document(text)}}""", extra = mask)).paint(scene, 0f, 0f, 0f, 100f, 100f, system)
            return scene.ops.filterIsInstance<DrawOp.PushLayer>().map { it.blend }
        }
        assertEquals(listOf(BlendMode.Normal, BlendMode.Mask), layers("xyz"))
        assertEquals(emptyList(), layers("AB"), "letters with shapes are cut one by one")
    }

    @Test
    fun aTextCutsTheLayerBelowItAsAMatte() {
        val below = """{"ty":1,"ind":2,"ip":0,"op":30,"st":0,"sw":100,"sh":100,"sc":"#ff0000","ks":{},"tt":1}"""
        val scene = Scene()
        animation(layer("""{"t":0,"s":${document("AB")}}""", extra = ""","td":1""") + "," + below).paint(scene, 0f, 0f, 0f, 100f, 100f)
        val paints = ArrayList<PathPaint>()
        scene.replay(object : SceneVisitor by LottieTest.Nothing {
            override fun path(path: Path, x: Float, y: Float, paint: PathPaint) { paints.add(paint) }
        })
        assertEquals(1, paints.single().clips.single().shapes.size)
    }

    private fun assertEquals(expected: Float, actual: Float, within: Float) =
        assertTrue(abs(expected - actual) <= within, "$actual, not $expected")
}
