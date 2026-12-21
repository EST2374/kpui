package dev.kpui.benchmarks

import dev.kpui.Camera
import dev.kpui.CastShadows
import dev.kpui.Color
import dev.kpui.Element
import dev.kpui.Fog
import dev.kpui.Lighting
import dev.kpui.Mesh
import dev.kpui.Point3D
import dev.kpui.PointLight
import dev.kpui.Transform3D
import dev.kpui.View
import dev.kpui.bg
import dev.kpui.borderB
import dev.kpui.borderColor
import dev.kpui.canvas
import dev.kpui.child
import dev.kpui.col
import dev.kpui.div
import dev.kpui.flex1
import dev.kpui.flexNone
import dev.kpui.fontFamily
import dev.kpui.gap
import dev.kpui.h
import dev.kpui.itemsCenter
import dev.kpui.list
import dev.kpui.overflowYScroll
import dev.kpui.px
import dev.kpui.py
import dev.kpui.rgb
import dev.kpui.row
import dev.kpui.semibold
import dev.kpui.sizeFull
import dev.kpui.text
import dev.kpui.textColor
import dev.kpui.textSize
import dev.kpui.uniformList
import dev.kpui.w

// The views the scenarios draw. They use kpui-core only, so the numbers describe the frame
// pipeline and not the component set, and they hold no randomness: every run draws the same.

/** Height of a [RowView] in logical pixels. */
const val ROW_HEIGHT = 28

/** Height of the bar above the rows of [BigListView] in logical pixels. */
const val LIST_HEADER_HEIGHT = 36

/** Height of one line of [EditorView] in logical pixels. */
const val LINE_HEIGHT = 16

private val Ink = rgb(0x1F2328)
private val Muted = rgb(0x656D76)
private val Hairline = rgb(0xD0D7DE)
private val Hover = rgb(0xEAEEF2)

/**
 * One row of [BigListView]. It is a view of its own so that a scenario can change the state of
 * a single leaf, which is what per-view caching (M1) is measured against.
 */
class RowView(private val index: Int) : View() {
    /** Shown in the row; assigning it is the "small change". */
    var revision by state(0)

    override fun render(): Element = div {
        row(); itemsCenter(); gap(12.px); h(ROW_HEIGHT.px); px(12.px)
        hover { bg(Hover) }
        text("#$index") { w(64.px); color(Muted) }
        text("Row $index of the list") { flex1() }
        text("rev $revision") { color(Muted) }
    }
}

/**
 * A list of [count] rows. By default a plain, non-virtualised one: every row is part of the
 * tree. With [virtualised] the same rows are in a `uniformList`, which builds only those in
 * view, the twin of Compose's `LazyColumn` (benchmarks/compose).
 */
class BigListView(count: Int, private val virtualised: Boolean = false) : View() {
    val rows: List<RowView> = List(count) { RowView(it) }

    override fun render(): Element = div {
        col(); sizeFull(); bg(Color.White); textColor(Ink); textSize(13.px)
        div {
            row(); itemsCenter(); flexNone(); h(LIST_HEADER_HEIGHT.px); px(12.px)
            borderB(1.px); borderColor(Hairline)
            text("${rows.size} rows") { semibold() }
        }
        val source = rows
        if (virtualised) {
            uniformList(count = source.size, itemHeight = ROW_HEIGHT.px, block = { flex1() }) { index -> child(source[index]) }
        } else {
            div {
                flex1(); overflowYScroll()
                for (item in source) child(item)
            }
        }
    }
}

/** One post of [FeedView]: who wrote it and what, a body of one to five lines at the feed's width. */
class FeedPost(val author: String, val body: String)

/**
 * Builds post [index] of the feed. Like [codeLine] it depends only on its argument, so every run
 * and platform draws the same, and it is made when its row is built instead of kept for 100 000.
 */
fun feedPost(index: Int): FeedPost {
    var seed = index * 1_103_515_245 + 12_345
    fun next(bound: Int): Int {
        seed = seed * 1_103_515_245 + 12_345
        return ((seed ushr 16) and 0x7FFF) % bound
    }

    val author = Names[next(Names.size)] + " " + Names[next(Names.size)]
    // From a few words to five lines: lengths a feed or a chat has.
    val words = 3 + next(4) * next(16)
    val body = StringBuilder()
    for (i in 0 until words) {
        if (i > 0) body.append(' ')
        body.append(Names[next(Names.size)])
    }
    return FeedPost(author, body.toString())
}

/**
 * A feed of [count] posts whose heights differ, in a `list`: rows are measured as they come into
 * view (roadmap V2). Each post is its author and a wrapped body, with a hover style.
 */
class FeedView(private val count: Int) : View() {
    override fun render(): Element = div {
        sizeFull(); bg(Color.White); textColor(Ink); textSize(13.px)
        list(count = count, estimatedHeight = 48.px, block = { sizeFull() }) { index ->
            val post = feedPost(index)
            col(); gap(2.px); px(12.px); py(8.px); borderB(1.px); borderColor(Hairline)
            hover { bg(Hover) }
            text(post.author) { semibold() }
            text(post.body)
        }
    }
}

/**
 * 3D in a canvas (K16): a ring of 22 lit spheres, about 5000 triangles in one mesh, on a floor,
 * with a lamp and fog, turned by [angle] degrees. Assigning [angle] renders the view again
 * and the canvas transforms, lights, culls and sorts every triangle anew.
 */
class Scene3DView : View() {
    var angle by state(0f)

    /** Whether the spheres cast their shadows on the floor. */
    var shadows by state(false)
    private val turn = Transform3D()

    override fun render(): Element {
        val degrees = angle
        val cast = shadows
        return div {
            sizeFull(); bg(rgb(0xDDE8F3))
            canvas({ sizeFull() }) {
                scene3d(CAMERA, LIGHTING) {
                    ground(FLOOR)
                    mesh(RING, turn.reset().rotateY(degrees), castsShadow = cast)
                }
            }
        }
    }

    companion object {
        /** Triangles in the ring of spheres. */
        val triangles: Int get() = RING.triangleCount

        private val CAMERA = Camera(Point3D(0f, 4f, 9f), target = Point3D(0f, 0.5f, 0f), fieldOfView = 45f)
        private val LIGHTING = Lighting(
            points = listOf(PointLight(Point3D(0f, 2f, 0f), rgb(0xFFC27A), range = 5f)),
            fog = Fog(rgb(0xDDE8F3), 8f, 16f),
            shadows = CastShadows(softness = 0.3f),
        )
        private val FLOOR = Mesh.plane(20f, 20f, rgb(0x9CC484), segments = 10)
        private val RING = Mesh().apply {
            val sphere = Mesh.sphere(0.45f, rgb(0x3B7DD8), segments = 16, rings = 8)
            val place = Transform3D()
            for (i in 0 until 22) {
                place.reset().rotateY(i * 360f / 22f).translate(3f, 0.45f + (i % 3) * 0.3f, 0f)
                add(sphere.recolor(if (i % 2 == 0) rgb(0x3B7DD8) else rgb(0xD9603B)), place)
            }
        }
    }
}

/** A coloured run of characters within a line, as a syntax highlighter would produce. */
class Token(val text: String, val color: Color)

/**
 * An editor-like view: a virtualised list of [LINE_HEIGHT]-tall lines in a monospace font, each
 * split into coloured tokens, with a line-number gutter. Scrolling it by one line makes one new
 * line of text enter the viewport per frame.
 */
class EditorView(lineCount: Int, columns: Int) : View() {
    private val lines: List<List<Token>> = List(lineCount) { codeLine(it, columns) }

    override fun render(): Element = div {
        sizeFull(); bg(Color.White); textColor(Ink); textSize(13.px); fontFamily("monospace")
        val source = lines
        uniformList(count = source.size, itemHeight = LINE_HEIGHT.px, block = { sizeFull() }) { index ->
            row(); itemsCenter()
            text((index + 1).toString().padStart(5)) { w(56.px); flexNone(); color(Muted) }
            for (token in source[index]) text(token.text) { flexNone(); color(token.color) }
        }
    }
}

private val Keyword = rgb(0xCF222E)
private val Name = rgb(0x1F2328)
private val Call = rgb(0x8250DF)
private val Literal = rgb(0x0A3069)
private val Number = rgb(0x0550AE)
private val Comment = rgb(0x6E7781)

private val Keywords = listOf("val", "var", "fun", "if", "else", "when", "for", "while", "return", "class")
private val Names = listOf(
    "window", "layout", "scene", "element", "origin", "bounds", "style", "index", "offset", "result",
    "children", "hitbox", "frame", "cache", "width", "height", "state", "render", "paint", "measure",
)

/**
 * Builds line [line] of a made-up source file, exactly [columns] characters wide. The content
 * depends only on the arguments (a linear congruential generator seeded with the line number),
 * so it is the same in every run and on every platform.
 */
fun codeLine(line: Int, columns: Int): List<Token> {
    var seed = line * 1_103_515_245 + 12_345
    fun next(bound: Int): Int {
        seed = seed * 1_103_515_245 + 12_345
        return ((seed ushr 16) and 0x7FFF) % bound
    }

    val tokens = ArrayList<Token>()
    var used = 0
    fun add(text: String, color: Color) {
        val room = columns - used
        if (room <= 0 || text.isEmpty()) return
        val clipped = if (text.length > room) text.substring(0, room) else text
        tokens.add(Token(clipped, color))
        used += clipped.length
    }

    add(" ".repeat(4 * next(4)), Name)
    while (used < columns) {
        // Separators lead the token that follows them. Trailing ones would do as well now that
        // the spaces a text ends with take room; the lines stay as they were, so that results
        // compare with earlier ones.
        when (next(6)) {
            0 -> add(" " + Keywords[next(Keywords.size)], Keyword)
            1 -> add(" " + Names[next(Names.size)] + "(", Call)
            2 -> add(" \"" + Names[next(Names.size)] + " " + Names[next(Names.size)] + "\"", Literal)
            3 -> add(" " + next(10_000), Number)
            4 -> add(" // " + Names[next(Names.size)] + " " + Names[next(Names.size)], Comment)
            else -> add(" " + Names[next(Names.size)] + " =", Name)
        }
    }
    return tokens
}
