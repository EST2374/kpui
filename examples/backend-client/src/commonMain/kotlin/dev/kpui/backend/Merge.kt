package dev.kpui.backend

/**
 * The hybrid logical clock of the contract's `FieldClock`: values such as
 * `1766102400000-0000-<device id>`, which order as strings. [tick] gives a value larger than any
 * this device made or [observe]d, so that a field changed here after seeing another device's
 * change wins over it even when this device's clock runs late.
 */
class FieldClocks(private val deviceId: () -> String, private val now: () -> Long = System::currentTimeMillis) {
    private var millis = 0L
    private var counter = 0

    /** A new value, larger than every one before. */
    @Synchronized
    fun tick(): String {
        val wall = now()
        if (wall > millis) {
            millis = wall
            counter = 0
        } else {
            counter++
            if (counter > 9999) { millis++; counter = 0 }
        }
        return format(millis, counter, deviceId())
    }

    /** Takes in a value another device made, so that later [tick]s are larger. */
    @Synchronized
    fun observe(value: String) {
        val parts = value.split('-', limit = 3)
        val m = parts.getOrNull(0)?.toLongOrNull() ?: return
        val c = parts.getOrNull(1)?.toIntOrNull() ?: 0
        if (m > millis || (m == millis && c > counter)) {
            millis = m
            counter = c
        }
    }

    /** Takes in every value of a payload's `field_clock`. */
    fun observe(payload: Map<String, Any?>?) {
        payload?.obj(FIELD_CLOCK)?.values?.forEach { if (it is String) observe(it) }
    }

    companion object {
        /** The payload's field that holds the clocks. */
        const val FIELD_CLOCK = "field_clock"

        internal fun format(millis: Long, counter: Int, device: String) =
            "${millis.toString().padStart(13, '0')}-${counter.toString().padStart(4, '0')}-$device"

        /**
         * Merges two versions of a payload field by field, as the contract's merge rules say:
         * every field except [except] and the clocks takes the side whose clock is larger (a field
         * without one loses); the clocks of the result are the larger of each.
         */
        fun merge(local: Map<String, Any?>, remote: Map<String, Any?>, except: Set<String> = emptySet()): MutableMap<String, Any?> {
            val lc = local.obj(FIELD_CLOCK).orEmpty()
            val rc = remote.obj(FIELD_CLOCK).orEmpty()
            val out = LinkedHashMap<String, Any?>()
            for (key in (remote.keys + local.keys)) {
                if (key == FIELD_CLOCK || key in except) continue
                val l = lc[key] as? String
                val r = rc[key] as? String
                out[key] = when {
                    key !in local -> remote[key]
                    key !in remote -> local[key]
                    l != null && (r == null || l > r) -> local[key]
                    else -> remote[key]
                }
            }
            val clocks = LinkedHashMap<String, Any?>()
            for (key in rc.keys + lc.keys) {
                val l = lc[key] as? String
                val r = rc[key] as? String
                clocks[key] = if (l != null && (r == null || l > r)) l else r
            }
            out[FIELD_CLOCK] = clocks
            return out
        }
    }
}

/**
 * A three-way merge of lines, as the contract asks for a note's body: the changes from [base] to
 * [local] and from [base] to [remote] are put together where they touch different lines. Where
 * both changed the same lines differently the result is `null`, and the caller keeps both.
 */
object LineMerge {
    fun merge(base: String, local: String, remote: String): String? {
        if (local == remote) return local
        if (local == base) return remote
        if (remote == base) return local
        val b = base.split('\n')
        val l = local.split('\n')
        val r = remote.split('\n')
        val lh = hunks(b, l)
        val rh = hunks(b, r)
        val out = ArrayList<String>()
        var pos = 0 // the next line of base not yet written
        var i = 0
        var j = 0
        while (i < lh.size || j < rh.size) {
            val a = lh.getOrNull(i)
            val c = rh.getOrNull(j)
            // Hunks that overlap (or touch at one insertion point) go together only when they
            // are the same change; otherwise the one that starts first is written.
            val next: Hunk
            if (a != null && c != null && overlaps(a, c)) {
                if (a != c) return null
                next = a; i++; j++
            } else if (c == null || (a != null && a.start <= c.start)) {
                next = a!!; i++
            } else {
                next = c; j++
            }
            out.addAll(b.subList(pos, next.start))
            out.addAll(next.lines)
            pos = next.end
        }
        out.addAll(b.subList(pos, b.size))
        return out.joinToString("\n")
    }

    // Lines base[start, end) replaced by [lines].
    private data class Hunk(val start: Int, val end: Int, val lines: List<String>)

    private fun overlaps(a: Hunk, b: Hunk): Boolean =
        a.start < b.end && b.start < a.end || a.start == b.start || (a.start == a.end && a.start == b.end) || (b.start == b.end && b.start == a.end)

    // The changes from [base] to [other], from their longest common subsequence.
    private fun hunks(base: List<String>, other: List<String>): List<Hunk> {
        val n = base.size
        val m = other.size
        // Lines alike at both ends need no table, which keeps a long note with a small change cheap.
        var head = 0
        while (head < n && head < m && base[head] == other[head]) head++
        var tail = 0
        while (tail < n - head && tail < m - head && base[n - 1 - tail] == other[m - 1 - tail]) tail++
        val bn = n - head - tail
        val on = m - head - tail
        if (bn == 0 && on == 0) return emptyList()
        if (bn.toLong() * on > 4_000_000L) {
            // Too large to compare line by line: one change over the whole middle.
            return listOf(Hunk(head, n - tail, other.subList(head, m - tail)))
        }
        val lcs = Array(bn + 1) { IntArray(on + 1) }
        for (x in bn - 1 downTo 0) for (y in on - 1 downTo 0) {
            lcs[x][y] = if (base[head + x] == other[head + y]) lcs[x + 1][y + 1] + 1 else maxOf(lcs[x + 1][y], lcs[x][y + 1])
        }
        val out = ArrayList<Hunk>()
        var x = 0
        var y = 0
        var start = -1
        var from = 0
        while (x < bn || y < on) {
            if (x < bn && y < on && base[head + x] == other[head + y]) {
                if (start >= 0) { out.add(Hunk(head + start, head + x, other.subList(head + from, head + y))); start = -1 }
                x++; y++
            } else {
                if (start < 0) { start = x; from = y }
                if (y < on && (x == bn || lcs[x][y + 1] >= lcs[x + 1][y])) y++ else x++
            }
        }
        if (start >= 0) out.add(Hunk(head + start, head + x, other.subList(head + from, head + y)))
        return out
    }
}
