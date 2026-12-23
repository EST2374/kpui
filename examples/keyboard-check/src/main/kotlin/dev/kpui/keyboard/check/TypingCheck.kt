package dev.kpui.keyboard.check

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Random

/**
 * Types a text into a field of this app through the keyboard that is chosen on the device,
 * with fingers that overlap as a fast typist's do, and reports what arrived: how many letters
 * were lost, doubled or out of order, and how long a key took from its touch to the field.
 *
 * It finds the keys by their names in the keyboard's accessibility tree, once; the touches are
 * then injected as a touch screen's (`UiAutomation.injectInputEvent`), every finger with its own
 * pointer id, without accessibility, so the keyboard works as it does in use. Arguments
 * (`am instrument -e name value`):
 *
 * - `text`: `de`, `en` (texts of common words, built in), `auto` (by the keys found; default) or
 *   `lines` (the same words with Enter after every third, for a field of several lines; capitals
 *   a keyboard puts at a line's start are not counted as differences)
 * - `kind`: the field, see [FieldActivity.inputTypeOf] (default `text`), or `kpui` for a text field
 *   of kpui's ([KpuiFieldActivity]) that is tapped, `kpui-auto` for one that takes the focus by
 *   itself before its window has it
 * - `interval`: milliseconds from one finger's touch to the next (default 60)
 * - `hold`: milliseconds a finger stays down; more than `interval` and two overlap (default 80)
 * - `sigma`: how far from a key's middle the touches scatter, in dp, as the standard deviation of
 *   a bell curve cut off at the key's cell, its half of the gaps included (default 0: the middle)
 * - `seed`: of the scatter (default 1); `count`: how many characters of the text (default all)
 * - `wiggle`: pixels a finger moves while it is down (default 2, as no finger keeps still)
 * - `idle`: seconds to leave the field open instead, for typing by hand (`adb shell input tap`);
 *   the result is what the field holds then
 */
class TypingCheck : Instrumentation() {
    private var arguments = Bundle()

    override fun onCreate(arguments: Bundle?) {
        if (arguments != null) this.arguments = arguments
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            run(result)
        } catch (failure: Throwable) {
            result.putString("error", Log.getStackTraceString(failure))
        }
        finish(Activity.RESULT_OK, result)
    }

    private fun argument(name: String, fallback: String): String = arguments.getString(name) ?: fallback

    private class KeyBox(val label: String, val bounds: Rect)

    private class Tap(val char: Char, val x: Float, val y: Float, val inGap: Boolean) {
        var down = 0L
        var up = 0L
    }

    private fun run(result: Bundle) {
        val kind = argument("kind", "text")
        val interval = argument("interval", "60").toLong()
        val hold = argument("hold", "80").toLong()
        val sigma = argument("sigma", "0").toFloat()
        val seed = argument("seed", "1").toLong()
        val wiggle = argument("wiggle", "2").toFloat()

        val kpui = kind == "kpui" || kind == KpuiFieldActivity.AUTO_FOCUS
        val intent = Intent(targetContext, if (kpui) KpuiFieldActivity::class.java else FieldActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(FieldActivity.KIND, kind)
        val activity = startActivitySync(intent)
        val field = activity as CheckedField
        result.putString("keyboard", Settings.Secure.getString(targetContext.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD))

        if (kind == "kpui") {
            // kpui's field gets its focus from a tap, near the top of the window.
            SystemClock.sleep(800)
            val density = targetContext.resources.displayMetrics.density
            val finger = Finger(0, Tap(' ', 80 * density, 120 * density, false), 80 * density, 120 * density)
            val now = SystemClock.uptimeMillis()
            send(uiAutomation, now, now, MotionEvent.ACTION_DOWN, listOf(finger))
            send(uiAutomation, now, now + 40, MotionEvent.ACTION_UP, listOf(finger))
        }
        val shownBy = SystemClock.uptimeMillis() + 8000
        while (!keyboardShown(activity)) {
            check(SystemClock.uptimeMillis() < shownBy) { "no keyboard came up within 8 s" }
            SystemClock.sleep(50)
        }
        // The keyboard's own start: its animation, and its word list, loaded with the first field.
        SystemClock.sleep(1500)

        val idle = argument("idle", "0").toLong()
        if (idle > 0) {
            // The field stays open for someone to type into by hand, and says what it holds then.
            SystemClock.sleep(idle * 1000)
            var held = ""
            runOnMainSync { held = field.typed }
            result.putString("received", held)
            activity.finish()
            return
        }

        val keys = readKeys()
        check(keys.size >= 20) { "found only ${keys.size} keys in the keyboard's window: ${keys.joinToString { it.label }}" }
        val german = keys.any { it.label.equals("ü", ignoreCase = true) }
        val lines = argument("text", "auto") == "lines"
        val text = when (argument("text", "auto")) {
            "de" -> GERMAN
            "en" -> ENGLISH
            else -> if (german) GERMAN else ENGLISH
        }.let { words ->
            // Enter after every third word, in place of its space.
            if (!lines) words else words.split(' ').chunked(3).joinToString("\n") { it.joinToString(" ") }
        }.let { it.take(argument("count", it.length.toString()).toInt()) }.let {
            // kpui's field holds a word once it is kept, not while it is composed: a last space keeps it.
            if (kpui) it.trimEnd() + " " else it
        }

        // Without accessibility from here on: a keyboard does more per key while a service listens.
        val automation = getUiAutomation(UiAutomation.FLAG_DONT_USE_ACCESSIBILITY)
        SystemClock.sleep(500)

        val density = targetContext.resources.displayMetrics.density
        val taps = plan(text, keys, sigma * density, Random(seed))
        result.putInt("inGaps", taps.count { it.inGap })
        type(automation, taps, interval, hold, wiggle)
        result.putInt("refused", refused)

        // Whatever is still on its way: the last keys, when the keyboard or the field is behind,
        // and a keyboard's late corrections. Done once nothing has changed for a second.
        val giveUp = SystemClock.uptimeMillis() + 30_000
        var seen = -1
        while (SystemClock.uptimeMillis() < giveUp) {
            val now = synchronized(field.changes) { field.changes.size }
            if (now == seen) break
            seen = now
            SystemClock.sleep(1000)
        }
        var received = ""
        runOnMainSync { received = field.typed }
        val changes = synchronized(field.changes) { field.changes.map { it.copyOf() } }

        // A keyboard starts a line with a capital where the field asks for it.
        if (lines) received = received.lowercase()
        result.putString("expected", text)
        result.putString("received", received)
        result.putInt("typed", text.length)
        val edits = Edits.between(text, received)
        result.putInt("lost", edits.lost)
        result.putInt("extra", edits.extra)
        result.putInt("wrong", edits.wrong)
        result.putInt("swapped", edits.swapped)
        result.putString("differences", edits.described)
        if (received.equals(text, ignoreCase = true)) {
            // Key n has arrived once the field is n letters long.
            val letters = ArrayList<Long>()
            val spaces = ArrayList<Long>()
            var change = 0
            taps.forEachIndexed { index, tap ->
                while (change < changes.size && changes[change][1] < index + 1) change++
                if (change == changes.size) return@forEachIndexed
                val arrived = changes[change][0]
                // A space is written as its finger lifts, or as the next one comes down; Enter too.
                if (tap.char == ' ' || tap.char == '\n') spaces.add(arrived - minOf(tap.up, taps.getOrNull(index + 1)?.down ?: tap.up)) else letters.add(arrived - tap.down)
            }
            result.putString("letterMillis", letters.joinToString(","))
            result.putString("spaceMillis", spaces.joinToString(","))
        }
        // When something is missing, whether the first or the last of it, and how the field got it.
        if (taps.isNotEmpty() && changes.isNotEmpty()) {
            result.putString("arrivals", changes.joinToString(" ") { "${it[0] - taps.first().down}:${it[1]}" })
        }
        if (received != text) {
            // Keys that are elsewhere by now were missed by the touches, not lost by the keyboard.
            val now = readKeys().associate { it.label to it.bounds }
            val moved = keys.filter { key -> now[key.label] != key.bounds }
            result.putString("moved", moved.joinToString("; ") { "${it.label} ${it.bounds.toShortString()} -> ${now[it.label]?.toShortString()}" })
        }
        activity.finish()
    }

    private fun keyboardShown(activity: Activity): Boolean {
        var shown = false
        runOnMainSync { shown = activity.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }
        return shown
    }

    /** The keys of the keyboard's window, by the names it gives them to screen readers. */
    private fun readKeys(): List<KeyBox> {
        val automation = uiAutomation
        val info = automation.serviceInfo
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = info
        val keys = ArrayList<KeyBox>()
        val until = SystemClock.uptimeMillis() + 15_000
        while (keys.size < 20 && SystemClock.uptimeMillis() < until) {
            keys.clear()
            val window = automation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            window?.root?.let { collect(it, keys) }
            if (keys.size < 20) SystemClock.sleep(200)
        }
        return keys
    }

    private fun collect(node: AccessibilityNodeInfo, into: MutableList<KeyBox>) {
        val label = (node.text ?: node.contentDescription)?.toString()
        if (!label.isNullOrEmpty() && node.childCount == 0) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) into.add(KeyBox(label, bounds))
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, into) }
    }

    /**
     * Where each character's finger lands: in the middle of its key, or scattered around it
     * within the key's cell (the key and its half of the gaps to its neighbours), where a
     * keyboard without dead places still types that key.
     */
    private fun plan(text: String, keys: List<KeyBox>, sigma: Float, random: Random): List<Tap> {
        val letters = keys.filter { it.label.length == 1 }
        // The gaps between the keys, from two that are neighbours: side by side, and one above the other.
        val rowOf = letters.groupBy { it.bounds.top }
        val row = rowOf.values.maxBy { it.size }.sortedBy { it.bounds.left }
        val gapX = (row[1].bounds.left - row[0].bounds.right).coerceAtLeast(0)
        val tops = rowOf.keys.sorted()
        val gapY = if (tops.size > 1) (tops[1] - rowOf.getValue(tops[0])[0].bounds.bottom).coerceAtLeast(0) else 0
        return text.map { char ->
            val name = when (char) {
                ' ' -> "space"
                '\n' -> "enter"
                else -> char.toString()
            }
            val key = keys.firstOrNull { it.label.equals(name, ignoreCase = true) }
                ?: error("the keyboard has no key for '$name': ${keys.joinToString(" ") { it.label }}")
            val box = key.bounds
            val cell = Rect(box.left - gapX / 2, box.top - gapY / 2, box.right + gapX / 2, box.bottom + gapY / 2)
            var x = box.exactCenterX()
            var y = box.exactCenterY()
            if (sigma > 0f) {
                do {
                    x = box.exactCenterX() + (random.nextGaussian() * sigma).toFloat()
                    y = box.exactCenterY() + (random.nextGaussian() * sigma).toFloat()
                } while (x <= cell.left || x >= cell.right - 1 || y <= cell.top || y >= cell.bottom - 1)
            }
            Tap(char, x, y, inGap = !box.contains(x.toInt(), y.toInt()))
        }
    }

    // Touches the system did not take: the keyboard never saw them.
    private var refused = 0

    private class Finger(val id: Int, val tap: Tap, var x: Float, var y: Float)

    /** Sends the touches: finger n comes down [interval] after finger n - 1 and stays for [hold]. */
    private fun type(automation: UiAutomation, taps: List<Tap>, interval: Long, hold: Long, wiggle: Float) {
        // What happens when, in order; of two things at once, the finger that lifts is first.
        class Step(val at: Long, val tap: Tap, val phase: Int)
        val steps = ArrayList<Step>()
        taps.forEachIndexed { index, tap ->
            val down = index * interval
            steps.add(Step(down, tap, DOWN))
            if (wiggle != 0f && hold >= 16) steps.add(Step(down + hold / 2, tap, MOVE))
            steps.add(Step(down + hold, tap, UP))
        }
        steps.sortWith(compareBy<Step> { it.at }.thenBy { it.phase })
        val fingers = ArrayList<Finger>()
        val start = SystemClock.uptimeMillis() + 100
        var downTime = 0L
        for (step in steps) {
            val due = start + step.at
            while (true) {
                val left = due - SystemClock.uptimeMillis()
                if (left <= 0) break
                if (left > 2) SystemClock.sleep(left - 2)
            }
            val now = SystemClock.uptimeMillis()
            when (step.phase) {
                DOWN -> {
                    val id = (0..fingers.size).first { free -> fingers.none { it.id == free } }
                    val finger = Finger(id, step.tap, step.tap.x, step.tap.y)
                    fingers.add(finger)
                    fingers.sortBy { it.id }
                    if (fingers.size == 1) downTime = now
                    val action = if (fingers.size == 1) MotionEvent.ACTION_DOWN
                    else MotionEvent.ACTION_POINTER_DOWN or (fingers.indexOf(finger) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    send(automation, downTime, now, action, fingers)
                    step.tap.down = now
                }
                MOVE -> {
                    val finger = fingers.first { it.tap === step.tap }
                    finger.x += wiggle
                    finger.y += wiggle / 2
                    send(automation, downTime, now, MotionEvent.ACTION_MOVE, fingers)
                }
                else -> {
                    val finger = fingers.first { it.tap === step.tap }
                    val action = if (fingers.size == 1) MotionEvent.ACTION_UP
                    else MotionEvent.ACTION_POINTER_UP or (fingers.indexOf(finger) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    send(automation, downTime, now, action, fingers)
                    fingers.remove(finger)
                    step.tap.up = now
                }
            }
        }
    }

    private fun send(automation: UiAutomation, downTime: Long, time: Long, action: Int, fingers: List<Finger>) {
        val properties = Array(fingers.size) { index ->
            MotionEvent.PointerProperties().apply { id = fingers[index].id; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val coords = Array(fingers.size) { index ->
            MotionEvent.PointerCoords().apply { x = fingers[index].x; y = fingers[index].y; pressure = 1f; size = 1f }
        }
        val event = MotionEvent.obtain(
            downTime, time, action, fingers.size, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        if (!automation.injectInputEvent(event, false)) refused++
        event.recycle()
    }

    /** How [received] differs from [expected]: the fewest letters lost, added, changed or swapped. */
    private class Edits(val lost: Int, val extra: Int, val wrong: Int, val swapped: Int, val described: String) {
        companion object {
            fun between(expected: String, received: String): Edits {
                val n = expected.length
                val m = received.length
                val cost = Array(n + 1) { IntArray(m + 1) }
                for (i in 0..n) cost[i][0] = i
                for (j in 0..m) cost[0][j] = j
                for (i in 1..n) for (j in 1..m) {
                    var best = minOf(cost[i - 1][j] + 1, cost[i][j - 1] + 1, cost[i - 1][j - 1] + if (expected[i - 1] == received[j - 1]) 0 else 1)
                    if (i > 1 && j > 1 && expected[i - 1] == received[j - 2] && expected[i - 2] == received[j - 1]) best = minOf(best, cost[i - 2][j - 2] + 1)
                    cost[i][j] = best
                }
                var lost = 0; var extra = 0; var wrong = 0; var swapped = 0
                val described = ArrayList<String>()
                var i = n
                var j = m
                fun around(at: Int) = expected.substring((at - 6).coerceAtLeast(0), (at + 6).coerceAtMost(n))
                while (i > 0 || j > 0) {
                    when {
                        i > 0 && j > 0 && expected[i - 1] == received[j - 1] && cost[i][j] == cost[i - 1][j - 1] -> { i--; j-- }
                        i > 1 && j > 1 && expected[i - 1] == received[j - 2] && expected[i - 2] == received[j - 1] && cost[i][j] == cost[i - 2][j - 2] + 1 -> {
                            swapped++; described.add("swapped '${expected.substring(i - 2, i)}' in '${around(i - 1)}'"); i -= 2; j -= 2
                        }
                        i > 0 && j > 0 && cost[i][j] == cost[i - 1][j - 1] + 1 -> {
                            wrong++; described.add("'${received[j - 1]}' for '${expected[i - 1]}' in '${around(i - 1)}'"); i--; j--
                        }
                        i > 0 && cost[i][j] == cost[i - 1][j] + 1 -> {
                            lost++; described.add("lost '${expected[i - 1]}' in '${around(i - 1)}'"); i--
                        }
                        else -> {
                            extra++; described.add("extra '${received[j - 1]}' near '${around(i)}'"); j--
                        }
                    }
                }
                return Edits(lost, extra, wrong, swapped, described.reversed().joinToString("; "))
            }
        }
    }

    private companion object {
        const val UP = 0
        const val MOVE = 1
        const val DOWN = 2

        // Common words only, in small letters, so that a keyboard that corrects leaves them alone.
        const val GERMAN = "das ist ein test für die tastatur wir schreiben heute sehr schnell mit zwei fingern auf dem telefon " +
            "und zählen danach ob jeder buchstabe angekommen ist die sonne scheint über der stadt und viele menschen gehen zur " +
            "arbeit oder fahren mit dem zug nach hause am morgen kochen wir zusammen und reden über den tag später lesen die " +
            "kinder noch ein buch bevor alle müde ins bett gehen"
        const val ENGLISH = "the quick brown fox jumps over the lazy dog and then runs back home before the rain starts we type this " +
            "text with two fingers as fast as people do on a phone and count the letters that arrive every word here is common " +
            "so that nothing gets changed on the way to the field after dinner the children read a book and then everyone goes " +
            "to bed because tomorrow is another long day at work"
    }
}
