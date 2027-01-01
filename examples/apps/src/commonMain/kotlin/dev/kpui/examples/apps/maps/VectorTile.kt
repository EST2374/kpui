package dev.kpui.examples.apps.maps

import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.isGzip
import dev.kpui.examples.platform.unpacked

/**
 * A vector tile as tile servers send it (the
 * [Mapbox Vector Tile](https://github.com/mapbox/vector-tile-spec) format, version 2): the
 * shapes of one square of the map, sorted into [layers] by what they are ("water",
 * "transportation", "place"), each shape with what the map's makers know about it (its class,
 * its name). What it looks like is not in it; that is [MapStyle]'s.
 *
 * The format is Protocol Buffers; the few messages it has are read by hand here, which keeps a
 * serialization library out of the apps (FEEDBACK.md).
 */
class VectorTile(val layers: Map<String, VectorLayer>) {
    companion object {
        /**
         * Reads a tile's [bytes], gzipped or not (servers send either); only the layers [wanted]
         * names when it is given, the others are skipped unread. Throws
         * [IllegalArgumentException] for bytes that are no tile.
         */
        fun decode(bytes: ByteArray, wanted: Set<String>? = null): VectorTile {
            val plain = if (isGzip(bytes)) {
                try {
                    unpacked(bytes)
                } catch (e: IOException) {
                    throw IllegalArgumentException("Not a gzipped tile", e)
                }
            } else {
                bytes
            }
            try {
                val layers = LinkedHashMap<String, VectorLayer>()
                val reader = ProtoReader(plain, 0, plain.size)
                while (reader.more()) {
                    val tag = reader.varint().toInt()
                    if (tag ushr 3 == 3 && tag and 7 == 2) {
                        val length = reader.varint().toInt()
                        val layer = layer(ProtoReader(plain, reader.position, reader.position + length), wanted)
                        reader.position += length
                        if (layer != null) layers[layer.name] = layer
                    } else {
                        reader.skip(tag and 7)
                    }
                }
                return VectorTile(layers)
            } catch (e: IndexOutOfBoundsException) {
                throw IllegalArgumentException("A tile that ends early", e)
            }
        }

        private fun layer(reader: ProtoReader, wanted: Set<String>?): VectorLayer? {
            var name = ""
            var extent = 4096
            val keys = ArrayList<String>()
            val values = ArrayList<Any?>()
            // Where each feature's bytes are; they are read once the layer's name says it is wanted.
            val features = ArrayList<Long>()
            while (reader.more()) {
                val tag = reader.varint().toInt()
                when (tag) {
                    (1 shl 3) or 2 -> name = reader.string()
                    (2 shl 3) or 2 -> {
                        val length = reader.varint().toInt()
                        features.add((reader.position.toLong() shl 32) or length.toLong())
                        reader.position += length
                    }
                    (3 shl 3) or 2 -> keys.add(reader.string())
                    (4 shl 3) or 2 -> {
                        val length = reader.varint().toInt()
                        values.add(value(ProtoReader(reader.bytes, reader.position, reader.position + length)))
                        reader.position += length
                    }
                    (5 shl 3) or 0 -> extent = reader.varint().toInt()
                    else -> reader.skip(tag and 7)
                }
            }
            if (wanted != null && name !in wanted) return null
            val layer = VectorLayer(name, extent, keys.toTypedArray(), values.toTypedArray())
            val read = ArrayList<VectorFeature>(features.size)
            for (at in features) {
                val start = (at ushr 32).toInt()
                feature(ProtoReader(reader.bytes, start, start + at.toInt()), layer)?.let(read::add)
            }
            layer.features = read
            return layer
        }

        private fun value(reader: ProtoReader): Any? {
            var value: Any? = null
            while (reader.more()) {
                val tag = reader.varint().toInt()
                when (tag) {
                    (1 shl 3) or 2 -> value = reader.string()
                    (2 shl 3) or 5 -> value = Float.fromBits(reader.fixed32()).toDouble()
                    (3 shl 3) or 1 -> value = Double.fromBits(reader.fixed64())
                    (4 shl 3) or 0, (5 shl 3) or 0 -> value = reader.varint().toDouble()
                    (6 shl 3) or 0 -> value = unzig(reader.varint()).toDouble()
                    (7 shl 3) or 0 -> value = reader.varint() != 0L
                    else -> reader.skip(tag and 7)
                }
            }
            return value
        }

        private fun feature(reader: ProtoReader, layer: VectorLayer): VectorFeature? {
            var type = 0
            var tags = EMPTY
            var geometry = EMPTY
            while (reader.more()) {
                val tag = reader.varint().toInt()
                when (tag) {
                    (2 shl 3) or 2 -> tags = reader.packed()
                    (3 shl 3) or 0 -> type = reader.varint().toInt()
                    (4 shl 3) or 2 -> geometry = reader.packed()
                    else -> reader.skip(tag and 7)
                }
            }
            if (type !in VectorFeature.POINT..VectorFeature.POLYGON || geometry.isEmpty()) return null
            return VectorFeature(layer, type, tags, geometry)
        }

        internal fun unzig(value: Long): Long = (value ushr 1) xor -(value and 1)

        private val EMPTY = IntArray(0)
    }
}

/**
 * One layer of a [VectorTile]: its [features], whose coordinates run from 0 to [extent] across
 * the tile (and a little beyond, where a shape is cut with room to spare).
 */
class VectorLayer internal constructor(
    val name: String,
    val extent: Int,
    private val keys: Array<String>,
    private val values: Array<Any?>,
) {
    var features: List<VectorFeature> = emptyList()
        internal set

    /** The number [VectorFeature.value] takes for the property [name]; -1 when no feature of the layer has it. */
    fun key(name: String): Int = keys.indexOf(name)

    internal fun valueAt(index: Int): Any? = values.getOrNull(index)
}

/**
 * A point, a line or an area of a [VectorLayer], with its properties and its [geometry] as the
 * tile holds it: the format's drawing commands, which [walk] reads out.
 */
class VectorFeature internal constructor(
    private val layer: VectorLayer,
    /** [POINT], [LINE] or [POLYGON]. */
    val type: Int,
    private val tags: IntArray,
    private val geometry: IntArray,
) {
    /** The property whose key is [key] (from [VectorLayer.key]): a `String`, a `Double` or a `Boolean`; `null` without it. */
    fun value(key: Int): Any? {
        if (key < 0) return null
        var i = 0
        while (i + 1 < tags.size) {
            if (tags[i] == key) return layer.valueAt(tags[i + 1])
            i += 2
        }
        return null
    }

    /** The property [name] as text; `null` when it is missing or no text. */
    fun text(name: String): String? = value(layer.key(name)) as? String

    /** The property [name] as a number; `null` when it is missing or no number. */
    fun number(name: String): Double? = value(layer.key(name)) as? Double

    /**
     * Reads the geometry out: [move] starts a point, a line or a ring at tile coordinates,
     * [line] continues it and [close] ends a ring where it began.
     */
    inline fun walk(move: (x: Int, y: Int) -> Unit, line: (x: Int, y: Int) -> Unit, close: () -> Unit) {
        val commands = commands()
        var x = 0
        var y = 0
        var i = 0
        while (i < commands.size) {
            val command = commands[i] and 7
            var count = commands[i] ushr 3
            i++
            when (command) {
                MOVE_TO, LINE_TO -> {
                    while (count > 0 && i + 1 < commands.size) {
                        x += (commands[i] ushr 1) xor -(commands[i] and 1)
                        y += (commands[i + 1] ushr 1) xor -(commands[i + 1] and 1)
                        i += 2
                        count--
                        if (command == MOVE_TO) move(x, y) else line(x, y)
                    }
                }
                CLOSE -> close()
                else -> return
            }
        }
    }

    @PublishedApi
    internal fun commands(): IntArray = geometry

    companion object {
        const val POINT = 1
        const val LINE = 2
        const val POLYGON = 3

        @PublishedApi
        internal const val MOVE_TO = 1

        @PublishedApi
        internal const val LINE_TO = 2

        @PublishedApi
        internal const val CLOSE = 7
    }
}

// Protocol Buffers' wire format, as far as a tile uses it.
private class ProtoReader(val bytes: ByteArray, var position: Int, val end: Int) {
    fun more(): Boolean = position < end

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val b = bytes[position++].toInt()
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            require(shift < 70) { "A number that does not end" }
        }
    }

    fun fixed32(): Int {
        val value = (bytes[position].toInt() and 0xff) or ((bytes[position + 1].toInt() and 0xff) shl 8) or
            ((bytes[position + 2].toInt() and 0xff) shl 16) or ((bytes[position + 3].toInt() and 0xff) shl 24)
        position += 4
        return value
    }

    fun fixed64(): Long {
        val low = fixed32().toLong() and 0xffffffffL
        val high = fixed32().toLong()
        return (high shl 32) or low
    }

    fun string(): String {
        val length = varint().toInt()
        if (length < 0 || position + length > end) throw IndexOutOfBoundsException()
        val text = bytes.decodeToString(position, position + length)
        position += length
        return text
    }

    fun packed(): IntArray {
        val length = varint().toInt()
        val to = position + length
        if (length < 0 || to > end) throw IndexOutOfBoundsException()
        // Most numbers are one byte; the array is cut to what was read.
        var numbers = IntArray(length)
        var count = 0
        while (position < to) numbers[count++] = varint().toInt()
        if (count != numbers.size) numbers = numbers.copyOf(count)
        return numbers
    }

    fun skip(wire: Int) {
        when (wire) {
            0 -> varint()
            1 -> position += 8
            2 -> {
                val length = varint().toInt()
                if (length < 0) throw IndexOutOfBoundsException()
                position += length
            }
            5 -> position += 4
            else -> throw IllegalArgumentException("Not a tile")
        }
        if (position > end) throw IndexOutOfBoundsException()
    }
}

/**
 * Writes a [VectorTile]'s bytes: the made-up island of the sample is sent as the real tiles
 * are, so that the sample and the tests draw their map the way a real one is drawn.
 */
class VectorTileWriter {
    private val out = ProtoWriter()

    /** Adds a layer called [name], its coordinates from 0 to [extent]; [content] adds its features. */
    fun layer(name: String, extent: Int = 4096, content: LayerWriter.() -> Unit) {
        val layer = LayerWriter()
        layer.content()
        val body = ProtoWriter()
        body.string(1, name)
        for (feature in layer.features) body.bytes(2, feature)
        for (key in layer.keys.keys) body.string(3, key)
        for (value in layer.values.keys) {
            val written = ProtoWriter()
            when (value) {
                is String -> written.string(1, value)
                is Boolean -> written.varint(7, if (value) 1 else 0)
                is Double -> written.double(3, value)
                else -> written.varint(6, zig((value as Number).toLong()))
            }
            body.bytes(4, written.toByteArray())
        }
        body.varint(5, extent.toLong())
        body.varint(15, 2)
        out.bytes(3, body.toByteArray())
    }

    /** The tile's bytes, not gzipped. */
    fun toByteArray(): ByteArray = out.toByteArray()

    /** The features of one layer. */
    class LayerWriter internal constructor() {
        internal val keys = LinkedHashMap<String, Int>()
        internal val values = LinkedHashMap<Any, Int>()
        internal val features = ArrayList<ByteArray>()

        /** A point at [x], [y] with [properties] (texts, whole numbers, decimals or booleans). */
        fun point(x: Int, y: Int, properties: Map<String, Any> = emptyMap()) {
            feature(VectorFeature.POINT, properties, intArrayOf(command(VectorFeature.MOVE_TO, 1), zig(x), zig(y)))
        }

        /** A line through [points], x and y in turn. */
        fun line(points: IntArray, properties: Map<String, Any> = emptyMap()) {
            if (points.size < 4) return
            feature(VectorFeature.LINE, properties, path(points, close = false).numbers)
        }

        /**
         * An area with the outline [ring], x and y in turn, the last point not repeated, less
         * its [holes]. The format wants outer rings clockwise on the screen and holes the
         * other way round; rings are turned when they are not.
         */
        fun polygon(ring: IntArray, properties: Map<String, Any> = emptyMap(), holes: List<IntArray> = emptyList()) {
            if (ring.size < 6) return
            var commands = path(turned(ring, clockwise = true), close = true)
            // Each ring starts where the one before ended: a tile's coordinates are steps.
            var lastX = commands.lastX
            var lastY = commands.lastY
            var all = commands.numbers
            for (hole in holes) {
                if (hole.size < 6) continue
                commands = path(turned(hole, clockwise = false), close = true, fromX = lastX, fromY = lastY)
                lastX = commands.lastX
                lastY = commands.lastY
                all += commands.numbers
            }
            feature(VectorFeature.POLYGON, properties, all)
        }

        private fun turned(ring: IntArray, clockwise: Boolean): IntArray {
            var area = 0L
            val n = ring.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                area += ring[i * 2].toLong() * ring[j * 2 + 1] - ring[j * 2].toLong() * ring[i * 2 + 1]
            }
            // With y downwards a positive area is a clockwise ring.
            return if ((area >= 0) == clockwise) ring else IntArray(ring.size) { ring[(n - 1 - it / 2) * 2 + it % 2] }
        }

        private class Commands(val numbers: IntArray, val lastX: Int, val lastY: Int)

        private fun path(points: IntArray, close: Boolean, fromX: Int = 0, fromY: Int = 0): Commands {
            val n = points.size / 2
            val commands = IntArray(2 + n * 2 + if (close) 1 else 0)
            var at = 0
            commands[at++] = command(VectorFeature.MOVE_TO, 1)
            commands[at++] = zig(points[0] - fromX)
            commands[at++] = zig(points[1] - fromY)
            commands[at++] = command(VectorFeature.LINE_TO, n - 1)
            for (i in 1 until n) {
                commands[at++] = zig(points[i * 2] - points[i * 2 - 2])
                commands[at++] = zig(points[i * 2 + 1] - points[i * 2 - 1])
            }
            if (close) commands[at] = command(VectorFeature.CLOSE, 1)
            return Commands(commands, points[n * 2 - 2], points[n * 2 - 1])
        }

        private fun feature(type: Int, properties: Map<String, Any>, geometry: IntArray) {
            val tags = IntArray(properties.size * 2)
            var at = 0
            for ((key, value) in properties) {
                tags[at++] = keys.getOrPut(key) { keys.size }
                val kept: Any = if (value is Float) value.toDouble() else value
                tags[at++] = values.getOrPut(kept) { values.size }
            }
            val written = ProtoWriter()
            written.packed(2, tags)
            written.varint(3, type.toLong())
            written.packed(4, geometry)
            features.add(written.toByteArray())
        }

        private fun command(id: Int, count: Int) = (count shl 3) or id

        private fun zig(value: Int) = (value shl 1) xor (value shr 31)
    }

    private companion object {
        fun zig(value: Long) = (value shl 1) xor (value shr 63)
    }
}

private class ProtoWriter {
    private var out = ByteArray(64)
    private var size = 0

    private fun put(byte: Int) {
        if (size == out.size) out = out.copyOf(size * 2)
        out[size++] = byte.toByte()
    }

    fun raw(value: Long) {
        var rest = value
        while (rest and 0x7fL.inv() != 0L) {
            put(((rest and 0x7f) or 0x80).toInt())
            rest = rest ushr 7
        }
        put(rest.toInt())
    }

    fun varint(field: Int, value: Long) {
        raw(((field shl 3) or 0).toLong())
        raw(value)
    }

    fun double(field: Int, value: Double) {
        raw(((field shl 3) or 1).toLong())
        val bits = value.toRawBits()
        for (i in 0 until 8) put((bits ushr (8 * i)).toInt() and 0xff)
    }

    fun bytes(field: Int, value: ByteArray) {
        raw(((field shl 3) or 2).toLong())
        raw(value.size.toLong())
        if (size + value.size > out.size) out = out.copyOf(maxOf(out.size * 2, size + value.size))
        value.copyInto(out, size)
        size += value.size
    }

    fun string(field: Int, value: String) = bytes(field, value.encodeToByteArray())

    fun packed(field: Int, values: IntArray) {
        val inner = ProtoWriter()
        for (value in values) inner.raw(value.toLong() and 0xffffffffL)
        bytes(field, inner.toByteArray())
    }

    fun toByteArray(): ByteArray = out.copyOf(size)
}
