package dev.kpui

/**
 * When nothing of what [LottieTimes] was told of changes: the time between two keyframes of the
 * same value, before the first and after the last. What a frame in such a rest gave is what
 * every other frame in it gives, so it can be kept.
 */
internal class LottieRests(private val times: FloatArray, private val moves: BooleanArray) {
    /** The number of the rest that [frame] is in, or [MOVING]. */
    fun at(frame: Float): Int {
        var from = 0
        var to = times.size
        while (from < to) {
            val middle = (from + to) / 2
            if (times[middle] <= frame) from = middle + 1 else to = middle
        }
        return if (moves[from]) MOVING else from
    }

    companion object {
        const val MOVING = -1
    }
}

/** Collects when properties move, for [rests]. Whatever is read to work out what is kept has to be added. */
internal class LottieTimes {
    private val times = ArrayList<Float>()

    // From where to where something moves, two times each.
    private val moving = ArrayList<Float>()
    private var always = false

    fun add(keys: Array<LottieKey>?) {
        if (keys == null || keys.size == 1) return
        for (k in keys.indices) {
            val key = keys[k]
            times.add(key.time)
            if (k == keys.size - 1) return
            val next = keys[k + 1]
            // A damaged file: who knows what is shown when.
            if (key.start == null || !(next.time >= key.time)) {
                always = true
                return
            }
            if (key.hold) continue
            val to = key.end ?: next.start
            val bends = key.spatialOut?.any { it != 0f } == true || key.spatialIn?.any { it != 0f } == true
            if (bends || to != null && !to.contentEquals(key.start)) {
                moving.add(key.time)
                moving.add(next.time)
            }
        }
    }

    fun add(prop: LottieProp?) = add(prop?.keys)

    fun add(transform: LottieTransform?) {
        if (transform == null) return
        add(transform.anchor)
        add(transform.position)
        add(transform.positionX)
        add(transform.positionY)
        add(transform.scale)
        add(transform.rotation)
        add(transform.opacity)
        add(transform.skew)
        add(transform.skewAxis)
    }

    fun add(items: List<LottieItem>) {
        for (item in items) when (item) {
            is LottieGroup -> {
                add(item.transform)
                add(item.items)
            }
            is LottiePath -> add(item.shape.keys)
            is LottieRect -> {
                add(item.position)
                add(item.size)
                add(item.roundness)
            }
            is LottieEllipse -> {
                add(item.position)
                add(item.size)
            }
            is LottieStar -> {
                add(item.position)
                add(item.rotation)
                add(item.points)
                add(item.innerRadius)
                add(item.innerRoundness)
                add(item.outerRadius)
                add(item.outerRoundness)
            }
            is LottiePaint -> {
                add(item.color)
                add(item.opacity)
                item.line?.let { line ->
                    add(line.width)
                    for (dash in line.dashes) add(dash)
                    add(line.dashOffset)
                }
                item.gradient?.let { gradient ->
                    add(gradient.start)
                    add(gradient.end)
                    add(gradient.colors)
                }
            }
            is LottieMerge -> {}
            is LottieTrim -> {
                add(item.start)
                add(item.end)
                add(item.offset)
            }
            is LottieRepeater -> {
                add(item.copies)
                add(item.offset)
                add(item.transform)
                add(item.startOpacity)
                add(item.endOpacity)
            }
        }
    }

    fun add(mask: LottieMask) {
        add(mask.shape.keys)
        add(mask.opacity)
        add(mask.feather)
        add(mask.expansion)
    }

    fun rests(): LottieRests {
        if (always) return LottieRests(FloatArray(0), booleanArrayOf(true))
        val sorted = times.distinct().sorted().toFloatArray()
        // How many begin to move at a time, less those that stop there.
        val begin = IntArray(sorted.size)
        fun indexOf(time: Float): Int {
            var from = 0
            var to = sorted.size - 1
            while (from < to) {
                val middle = (from + to) / 2
                if (sorted[middle] < time) from = middle + 1 else to = middle
            }
            return from
        }
        for (i in moving.indices) begin[indexOf(moving[i])] += if (i % 2 == 0) 1 else -1
        // The first is the time before all keyframes, the others begin with one each.
        val moves = BooleanArray(sorted.size + 1)
        var now = 0
        for (i in sorted.indices) {
            now += begin[i]
            moves[i + 1] = now > 0
        }
        return LottieRests(sorted, moves)
    }
}
