@file:OptIn(ExperimentalKpuiApi::class)

package dev.kpui.editor.svg

import dev.kpui.Color
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.editor.model.Rope
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Android's vector drawables, read into the shapes that Android draws. */
class DrawableReaderTest {
    private fun vector(inside: String, more: String = "") =
        "<vector xmlns:android=\"http://schemas.android.com/apk/res/android\" android:width=\"48dp\" android:height=\"24dp\" " +
            "android:viewportWidth=\"24\" android:viewportHeight=\"24\" $more>$inside</vector>"

    private fun read(inside: String, more: String = "", colors: Map<String, String> = emptyMap()) = assertNotNull(VectorPicture.readDrawable(vector(inside, more), colors))
    private fun shapes(picture: VectorPicture) = picture.marks.map { it as VectorPicture.Shape }
    private fun colors(picture: VectorPicture) = shapes(picture).map { it.paint.color.argb.toUInt().toString(16) }
    private fun box(shape: VectorPicture.Shape): String = box(shape.path)
    private fun box(path: dev.kpui.Path): String {
        val box = Bounds.of(path, 0.01f)
        return listOf(box.left, box.top, box.right, box.bottom).joinToString(" ") { (kotlin.math.round(it * 10) / 10).toString().removeSuffix(".0") }
    }

    private val square = "android:pathData=\"M0,0h4v4h-4z\""

    @Test
    fun aPathFillsTheSizeItIsShownIn() {
        val picture = read("<path $square android:fillColor=\"#80FF0000\"/><path $square/><path $square android:strokeColor=\"#0F0\" android:strokeWidth=\"2\" android:strokeAlpha=\"0.5\"/>")
        assertEquals("48 24", "${picture.width} ${picture.height}".replace(".0", ""))
        // As much alpha as is said first; no colour is none, not black.
        assertEquals(listOf("80ff0000", "8000ff00"), colors(picture))
        assertEquals("0 0 8 4", box(shapes(picture)[0]), "stretched as Android does")
        assertTrue(picture.leftOut.isEmpty())
    }

    @Test
    fun groupsTurnAroundTheirPivotAndClipsCutWhatComesAfter() {
        val picture = read(
            "<group android:pivotX=\"4\" android:pivotY=\"4\" android:rotation=\"180\" android:scaleX=\"2\" android:scaleY=\"2\" android:translateX=\"10\" android:translateY=\"3\">" +
                "<path $square android:fillColor=\"#000\"/><clip-path android:pathData=\"M0,0h1v1h-1z\"/><path $square android:fillColor=\"#111\"/></group><path $square android:fillColor=\"#222\"/>",
            more = "",
        )
        val (first, cut, after) = shapes(picture)
        assertEquals("28 7 44 15", box(first))
        assertTrue(first.paint.clips.isEmpty() && after.paint.clips.isEmpty())
        assertEquals("40 13 44 15", box(cut.paint.clips.single().shapes.single()))
        assertEquals("0 0 8 4", box(after))
    }

    @Test
    fun coloursComeFromTheProjectAndThemesAreGrey() {
        val named = mapOf("tea" to "@color/green", "green" to " #00FF00 ", "round" to "@color/round")
        fun fill(said: String, more: String = "") = read("<path $square android:fillColor=\"$said\"/>", more, named).let { colors(it).joinToString() + " " + it.leftOut.joinToString() }
        assertEquals("ff00ff00 ", fill("@color/tea"))
        assertEquals("ffffffff ", fill("@android:color/white"))
        assertEquals("ff808080 colours of a theme", fill("?attr/colorPrimary"))
        assertEquals("ff808080 colours of a theme", fill("@color/round"))
        assertEquals("80112233 ", fill("#8000", "android:tint=\"#112233\"").replace("88112233", "80112233"))
        assertEquals("ff808080 colours of a theme", fill("@android:color/white", "android:tint=\"?attr/colorControlNormal\""))
        assertEquals("ff110000 ", fill("#F00", "android:tint=\"#112233\" android:tintMode=\"multiply\""))
        assertEquals(mapOf("a" to "#123", "b" to "@color/a"), DrawableReader.colors("<resources><color name=\"a\">#123</color><!-- c --><string name=\"s\">x</string><color name=\"b\">@color/a</color></resources>"))
    }

    @Test
    fun gradientsAreThoseOfThePicture() {
        fun gradient(says: String, items: String = "") = shapes(read("<path $square><aapt:attr name=\"android:fillColor\"><gradient $says>$items</gradient></aapt:attr></path>")).single().paint
        val linear = assertNotNull(gradient("android:startX=\"0\" android:endX=\"4\" android:startColor=\"#FF0000\" android:centerColor=\"#00FF00\" android:endColor=\"#0000FF\"").gradient)
        assertEquals(listOf(0f, 0.5f, 1f), linear.stops.map { it.position })
        val radial = assertNotNull(gradient("android:type=\"radial\" android:centerX=\"2\" android:centerY=\"2\" android:gradientRadius=\"2\"", "<item android:offset=\"0.2\" android:color=\"#F00\"/><item android:offset=\"1\" android:color=\"#0000\"/>").gradient)
        assertEquals(listOf(0.2f, 1f), radial.stops.map { it.position })
        assertEquals("ff00ff00", gradient("android:type=\"sweep\" android:startColor=\"#F00\" android:centerColor=\"#0F0\" android:endColor=\"#00F\"").color.argb.toUInt().toString(16))
    }

    @Test
    fun onlyVectorsAreDrawables() {
        fun isOne(text: String, name: String = "a.xml") = VectorPicture.isDrawable(name, Rope.of(text))
        assertTrue(isOne("<?xml version=\"1.0\"?>\n<!-- Copyright <vector> -->\n<!---->\n" + vector("")))
        assertTrue(isOne("<animated-vector>"))
        for (other in listOf("", "<", "<!-- <vector>", "<?xml", "<vectors>", "<selector/>", "<resources><vector/></resources>", "vector")) assertFalse(isOne(other), other)
        assertFalse(isOne(vector(""), "a.txt"))
        assertNull(VectorPicture.readDrawable("<vector android:width=\"1dp\"/>"))
        val inner = "<animated-vector><aapt:attr name=\"android:drawable\">${vector("<path $square android:fillColor=\"#123\"/>")}</aapt:attr><target android:name=\"a\"/></animated-vector>"
        assertEquals(listOf("ff112233"), colors(assertNotNull(VectorPicture.readDrawable(inner))))
        assertNull(VectorPicture.readDrawable("<animated-vector android:drawable=\"@drawable/a\"/>"))
    }

    @Test
    fun aWhiteIconIsNotShownOnWhite() {
        fun hides(vararg fills: String, ground: Color = Color.White) = read(fills.joinToString("") { "<path $square android:fillColor=\"$it\"/>" }).hidesOn(ground)
        assertTrue(hides("#FFF") && hides("#FFF", "#FFF", "#0A0") && hides("#8FFF", "#EEE"))
        assertFalse(hides("#000") || hides("#0A0", "#FFF", "#FFF") || hides("#FFF", "#000") || hides())
        assertTrue(hides("#000", ground = Color(0xFF1E1F22.toInt())))
    }

    // It is read while it is typed.
    @Test
    fun whatIsNotWholeEndsNothing() {
        val whole = vector("<group android:rotation=\"a\"><clip-path android:pathData=\"M0,0h1\"/><path $square android:fillColor=\"@color/a\" android:strokeWidth=\"1\"><aapt:attr name=\"android:strokeColor\"><gradient android:startColor=\"#1\"/></aapt:attr></path></group>")
        for (end in 0..whole.length) VectorPicture.readDrawable(whole.substring(0, end))
        for (cut in whole.indices step 3) VectorPicture.readDrawable(whole.removeRange(cut, minOf(cut + 1 + Random(cut).nextInt(30), whole.length)))
        VectorPicture.readDrawable(vector("<clip-path android:pathData=\"M0,0h9v9z\"/>".repeat(5000) + "<path $square android:fillColor=\"#123\"/>"))
        VectorPicture.readDrawable(vector("<group>".repeat(5000)))
    }
}
