package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// ---------------------------------------------------------------------------------------------
// Reading glTF 2.0 (K17): the file format 3D programs export, as text with buffers (.gltf) or as
// one binary file (.glb), into a Model3D. The format: https://registry.khronos.org/glTF/specs/2.0/
// ---------------------------------------------------------------------------------------------

/** Reads one glTF file; see [Model3D.gltf] for what of it. */
internal class GltfReader(
    private val bytes: ByteArray,
    private val resource: ((String) -> ByteArray?)?,
    // How a picture's bytes (PNG, JPEG, ...) become colours; `null` for one that cannot be read.
    private val decode: (ByteArray) -> TexturePixels? = ::decodeTexture,
) {
    private lateinit var root: Map<String, Any?>
    private var binary: ByteArray? = null
    private var buffers = arrayOfNulls<ByteArray>(0)

    // The file's pictures by their number, once asked for; one that could not be read stays `null`.
    private val pictures = HashMap<Int, TexturePixels?>()
    private val texel = FloatArray(4)

    // How many bytes of data the file brought so far, how many numbers were made of them, and how
    // many of those numbers there was no data for ([take]).
    private var held = 0L
    private var numbers = 0L
    private var unbacked = 0L

    fun read(): Model3D = try {
        parse()
    } catch (e: ModelFormatException) {
        throw e
    } catch (e: RuntimeException) {
        // A number where a list should be, an index past the end: the file does not keep to
        // the format somewhere the checks below did not think of.
        throw ModelFormatException("The glTF file is broken (${e.message ?: e::class.simpleName})", e)
    }

    private fun parse(): Model3D {
        val text = if (isBinary()) container() else bytes.decodeToString()
        root = obj(JsonText(text).read()) ?: fail("it does not start with a JSON object")
        val version = obj(root["asset"])?.get("version") as? String ?: fail("it does not say which version of glTF it is")
        if (!version.startsWith("2.")) fail("it is glTF $version, and only glTF 2.0 is read")
        for (extension in list(root["extensionsRequired"])) {
            when (extension) {
                "KHR_draco_mesh_compression" -> fail("its meshes are packed with Draco; export it without compression")
                "EXT_meshopt_compression", "KHR_meshopt_compression" -> fail("it is packed with meshopt; export it without compression")
            }
        }
        buffers = arrayOfNulls(list(root["buffers"]).size)

        val materials = list(root["materials"]).map { material(obj(it) ?: emptyMap()) }
        val meshes = list(root["meshes"]).map { mesh(obj(it) ?: emptyMap(), materials) }
        val sources = list(root["nodes"]).map { obj(it) ?: emptyMap() }

        // Each node's parent, and the order that has parents before their children: the
        // file's own may have them anywhere.
        val parents = IntArray(sources.size) { -1 }
        for ((index, node) in sources.withIndex()) {
            for (child in list(node["children"])) {
                val c = index(child, sources.size, "node")
                if (parents[c] != -1 || c == index) fail("node $c hangs on more than one node")
                parents[c] = index
            }
        }
        val scenes = list(root["scenes"])
        val scene = if (scenes.isEmpty()) null else obj(scenes[index(root["scene"] ?: 0.0, scenes.size, "scene")])
        val shown = scene?.let { s -> list(s["nodes"]).map { index(it, sources.size, "node") } }
            ?: sources.indices.filter { parents[it] == -1 }
        val order = ArrayList<Int>(sources.size)
        val drawn = BooleanArray(sources.size)
        val placed = BooleanArray(sources.size)
        fun place(node: Int, show: Boolean, depth: Int) {
            if (placed[node]) return
            if (depth > MAX_DEPTH) fail("its nodes are nested more than $MAX_DEPTH deep")
            placed[node] = true
            drawn[node] = show
            order.add(node)
            for (child in list(sources[node]["children"])) place(index(child, sources.size, "node"), show, depth + 1)
        }
        for (node in shown) if (parents[node] == -1) place(node, true, 0)
        for (node in sources.indices) if (parents[node] == -1) place(node, false, 0)
        // What is left hangs in a ring, on nothing.
        if (order.size != sources.size) fail("its nodes hang on each other in a ring")
        val renumbered = IntArray(sources.size)
        for ((now, before) in order.withIndex()) renumbered[before] = now

        val skins = list(root["skins"]).map { skin(obj(it) ?: emptyMap(), renumbered) }
        val nodes = Array(order.size) { now ->
            val before = order[now]
            val source = sources[before]
            val rest = FloatArray(ModelPose.TRS)
            rest[6] = 1f; rest[7] = 1f; rest[8] = 1f; rest[9] = 1f
            val matrix = source["matrix"]
            if (matrix != null) {
                decompose(numbers(matrix, 16, "a node's matrix"), rest, 0)
            } else {
                source["translation"]?.let { numbers(it, 3, "a node's translation").copyInto(rest, 0) }
                source["rotation"]?.let { numbers(it, 4, "a node's rotation").copyInto(rest, 3) }
                source["scale"]?.let { numbers(it, 3, "a node's scale").copyInto(rest, 7) }
            }
            val mesh = source["mesh"]?.let { meshes[index(it, meshes.size, "mesh")] }
            val skin = source["skin"]?.let { index(it, skins.size, "skin") } ?: -1
            if (mesh != null && skin >= 0) {
                val bones = skins[skin].joints.size
                for (part in mesh.parts) {
                    val joints = part.joints ?: continue
                    for (joint in joints) if (joint >= bones) fail("a vertex is held by bone $joint of a skin with $bones")
                }
            }
            val targets = mesh?.parts?.maxOfOrNull { it.targets?.size ?: 0 } ?: 0
            take(targets.toLong(), "a node's morph weights")
            val weights = FloatArray(targets)
            val given = source["weights"] ?: mesh?.weights
            if (given != null) {
                val values = list(given)
                for (k in 0 until min(targets, values.size)) weights[k] = number(values[k], "a morph weight")
            }
            ModelNode(
                name = source["name"] as? String ?: "",
                parent = if (parents[before] < 0) -1 else renumbered[parents[before]],
                rest = rest,
                parts = mesh?.parts ?: NO_PARTS,
                skin = skin,
                weights = weights,
                drawn = drawn[before],
            )
        }
        val animations = list(root["animations"]).map { animation(obj(it) ?: emptyMap(), renumbered, nodes) }
        val cameras = ArrayList<ModelCamera>()
        val lights = ArrayList<ModelLight>()
        for ((now, before) in order.withIndex()) {
            if (!drawn[before]) continue
            camera(sources[before], now)?.let(cameras::add)
            light(sources[before], now)?.let(lights::add)
        }
        return Model3D(scene?.get("name") as? String ?: "", nodes, skins.toTypedArray(), animations, cameras, lights)
    }

    /** The camera on [node], the model's node number [at]; `null` without one, or for one without perspective. */
    private fun camera(node: Map<String, Any?>, at: Int): ModelCamera? {
        val all = list(root["cameras"])
        val source = obj(all[index(node["camera"] ?: return null, all.size, "camera")]) ?: return null
        val lens = obj(source["perspective"]) ?: return null
        val angle = number(lens["yfov"], "a camera's field of view") * 180f / PI.toFloat()
        val near = number(lens["znear"], "where a camera's view begins")
        val far = lens["zfar"]?.let { number(it, "where a camera's view ends") } ?: ENDLESS
        if (!(angle > 0f && angle < 180f && near > 0f && far > near)) return null
        val aspect = lens["aspectRatio"]?.let { number(it, "the shape of a camera's picture") } ?: 0f
        val name = (node["name"] ?: source["name"]) as? String ?: ""
        return ModelCamera(name, angle, if (aspect > 0f && aspect < ENDLESS) aspect else 0f, near, min(far, ENDLESS), at)
    }

    /** The light on [node], the model's node number [at] (KHR_lights_punctual); `null` without one that shines. */
    private fun light(node: Map<String, Any?>, at: Int): ModelLight? {
        val given = obj(obj(node["extensions"])?.get("KHR_lights_punctual"))?.get("light") ?: return null
        val all = list(obj(obj(root["extensions"])?.get("KHR_lights_punctual"))?.get("lights"))
        val source = obj(all[index(given, all.size, "light")]) ?: return null
        val color = source["color"]?.let { numbers(it, 3, "a light's colour") } ?: floatArrayOf(1f, 1f, 1f)
        val most = max(color[0], max(color[1], color[2]))
        val strength = (source["intensity"]?.let { number(it, "a light's strength") } ?: 1f) * most
        if (!(most > 0f && strength > 0f && strength < Float.POSITIVE_INFINITY)) return null
        val range = source["range"]?.let { number(it, "how far a light reaches") } ?: Float.MAX_VALUE
        var angle = 0f
        var softness = 0f
        val spot = obj(source["spot"])
        if (source["type"] == "spot") {
            // The file has the angles from the middle of the cone to its rim, a scene the whole cone's.
            val rim = (spot?.get("outerConeAngle")?.let { number(it, "how wide a spot opens") } ?: (PI.toFloat() / 4f)).coerceAtMost(PI.toFloat() / 2f)
            val bright = spot?.get("innerConeAngle")?.let { number(it, "how wide a spot is bright") } ?: 0f
            if (rim > 0f) {
                angle = (rim * 360f / PI.toFloat()).coerceAtMost(180f)
                softness = (1f - bright / rim).coerceIn(0f, 1f)
            }
        }
        return ModelLight(at, source["type"] == "directional", color[0] / most, color[1] / most, color[2] / most, strength, range, angle, softness)
    }

    // -----------------------------------------------------------------------------------------
    // The container and the buffers
    // -----------------------------------------------------------------------------------------

    private fun isBinary(): Boolean =
        bytes.size >= 4 && bytes[0] == 'g'.code.toByte() && bytes[1] == 'l'.code.toByte() && bytes[2] == 'T'.code.toByte() && bytes[3] == 'F'.code.toByte()

    /** Takes a .glb apart: returns its JSON and keeps its binary chunk. */
    private fun container(): String {
        if (bytes.size < 20) fail("it ends within its header")
        val version = int32(bytes, 4)
        if (version != 2) fail("it is a binary glTF of version $version, and only version 2 is read")
        val length = min(int32(bytes, 8).toLong() and 0xFFFFFFFFL, bytes.size.toLong()).toInt()
        var json: String? = null
        var at = 12
        while (at + 8 <= length) {
            val size = int32(bytes, at)
            val type = int32(bytes, at + 4)
            val start = at + 8
            if (size < 0 || size > bytes.size - start) fail("a chunk of it reaches past its end")
            when (type) {
                CHUNK_JSON -> if (json == null) json = bytes.decodeToString(start, start + size)
                CHUNK_BINARY -> if (binary == null) {
                    binary = bytes.copyOfRange(start, start + size)
                    held += size
                }
            }
            // Chunks start on multiples of four.
            at = start + ((size + 3) and 3.inv())
        }
        return json ?: fail("it has no JSON chunk")
    }

    private fun buffer(index: Int): ByteArray {
        buffers[index]?.let { return it }
        val source = obj(list(root["buffers"])[index]) ?: fail("buffer $index is not an object")
        val uri = source["uri"] as? String
        val data = when {
            uri == null -> binary ?: fail("buffer $index has no data: it is neither in the file nor named")
            uri.startsWith("data:") -> {
                val comma = uri.indexOf(',')
                if (comma < 0 || !uri.substring(0, comma).endsWith(";base64")) fail("buffer $index is a data URI that is not base64")
                Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(uri.substring(comma + 1))
            }
            else -> resource?.invoke(decodeUri(uri))
                ?: fail("it keeps data in the file \"$uri\" beside it; pass `resource` to hand that file's bytes over, or export a .glb")
        }
        buffers[index] = data
        if (data !== binary) held += data.size
        return data
    }

    /** A relative file name as a URI has it: `%20` for a space. */
    private fun decodeUri(uri: String): String {
        if ('%' !in uri) return uri
        val out = ByteArray(uri.length)
        var size = 0
        var i = 0
        while (i < uri.length) {
            val c = uri[i]
            val code = if (c == '%' && i + 2 < uri.length) uri.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (code != null) {
                out[size++] = code.toByte()
                i += 3
            } else {
                // The rest of a file name is plain; anything else goes through as it is.
                val encoded = c.toString().encodeToByteArray()
                if (size + encoded.size > out.size) return uri
                encoded.copyInto(out, size)
                size += encoded.size
                i++
            }
        }
        return out.decodeToString(0, size)
    }

    // -----------------------------------------------------------------------------------------
    // Accessors: typed views of the buffers
    // -----------------------------------------------------------------------------------------

    /** The numbers of accessor [index] as floats, [width] per element; [what] names it in an error. */
    private fun floats(index: Any?, width: Int, what: String): FloatArray {
        val accessor = accessor(index, what)
        if (accessor.width != width) fail("$what has ${accessor.width} numbers per element instead of $width")
        return floats(accessor, what)
    }

    private fun floats(accessor: Accessor, what: String): FloatArray {
        val view = elements(accessor, what)
        val out = FloatArray(accessor.count * accessor.width)
        if (view != null) {
            val size = componentSize(accessor.type, what)
            val stride = if (view.stride > 0) view.stride else size * accessor.width
            val start = view.offset + accessor.offset
            val data = view.data
            for (i in 0 until accessor.count) {
                val at = start + i * stride
                for (k in 0 until accessor.width) out[i * accessor.width + k] = float(data, at + k * size, accessor.type, accessor.normalized)
            }
        }
        val sparse = accessor.sparse ?: return out
        val count = index(sparse["count"], accessor.count + 1, "$what's sparse count")
        val places = sparseIndices(sparse, count, accessor.count, what)
        val values = obj(sparse["values"]) ?: fail("$what's sparse part has no values")
        val moved = view(index(values["bufferView"], Int.MAX_VALUE, "buffer view"), what)
        val size = componentSize(accessor.type, what)
        val start = moved.offset + offset(values["byteOffset"])
        check(moved, start, count, size * accessor.width, size * accessor.width, what)
        for (i in 0 until count) {
            for (k in 0 until accessor.width) {
                out[places[i] * accessor.width + k] = float(moved.data, start + (i * accessor.width + k) * size, accessor.type, accessor.normalized)
            }
        }
        return out
    }

    /**
     * The buffer view that all of [accessor]'s elements lie in, or `null` for one without: that is
     * made of zeros. Asked for before their memory is taken, so that a count is never believed.
     */
    private fun elements(accessor: Accessor, what: String): View? {
        val view = if (accessor.view >= 0) view(accessor.view, what) else null
        if (view != null) {
            val size = componentSize(accessor.type, what) * accessor.width
            check(view, view.offset + accessor.offset, accessor.count, if (view.stride > 0) view.stride else size, size, what)
        }
        take(accessor.count.toLong() * accessor.width, what, backed = view != null)
        return view
    }

    /**
     * Counts the [count] numbers of [what], which are about to take their memory. Each accessor lies
     * in the file, but any number of meshes and morph targets may name the same one, and one that
     * is all zeros has no data at all: a few hundred bytes could ask for gigabytes. So all numbers
     * of a file together are held against the bytes it brought, with room for a small file whose
     * parts share much.
     */
    private fun take(count: Long, what: String, backed: Boolean = true) {
        numbers += count
        if (!backed) unbacked += count
        if (unbacked > MAX_UNBACKED || numbers > MAX_SHARED + 4 * held) fail("$what would take more memory than the file has data for")
    }

    /** The numbers of accessor [index] as whole numbers: indices of vertices or of bones. */
    private fun ints(index: Any?, width: Int, what: String): IntArray {
        val accessor = accessor(index, what)
        if (accessor.width != width) fail("$what has ${accessor.width} numbers per element instead of $width")
        if (accessor.type == FLOAT) fail("$what is made of fractions instead of whole numbers")
        val view = elements(accessor, what)
        val out = IntArray(accessor.count * width)
        if (view != null) {
            val size = componentSize(accessor.type, what)
            val stride = if (view.stride > 0) view.stride else size * width
            val start = view.offset + accessor.offset
            for (i in 0 until accessor.count) {
                for (k in 0 until width) out[i * width + k] = integer(view.data, start + i * stride + k * size, accessor.type)
            }
        }
        val sparse = accessor.sparse ?: return out
        val count = index(sparse["count"], accessor.count + 1, "$what's sparse count")
        val places = sparseIndices(sparse, count, accessor.count, what)
        val values = obj(sparse["values"]) ?: fail("$what's sparse part has no values")
        val moved = view(index(values["bufferView"], Int.MAX_VALUE, "buffer view"), what)
        val size = componentSize(accessor.type, what)
        val start = moved.offset + offset(values["byteOffset"])
        check(moved, start, count, size * width, size * width, what)
        for (i in 0 until count) {
            for (k in 0 until width) out[places[i] * width + k] = integer(moved.data, start + (i * width + k) * size, accessor.type)
        }
        return out
    }

    private fun sparseIndices(sparse: Map<String, Any?>, count: Int, limit: Int, what: String): IntArray {
        val indices = obj(sparse["indices"]) ?: fail("$what's sparse part has no indices")
        val view = view(index(indices["bufferView"], Int.MAX_VALUE, "buffer view"), what)
        val type = index(indices["componentType"], Int.MAX_VALUE, "component type")
        val size = componentSize(type, what)
        val start = view.offset + offset(indices["byteOffset"])
        check(view, start, count, size, size, what)
        return IntArray(count) { i ->
            val place = integer(view.data, start + i * size, type)
            if (place !in 0 until limit) fail("$what's sparse part names element $place of $limit")
            place
        }
    }

    private class Accessor(val count: Int, val width: Int, val type: Int, val normalized: Boolean, val view: Int, val offset: Int, val sparse: Map<String, Any?>?)

    private class View(val data: ByteArray, val offset: Int, val length: Int, val stride: Int)

    private fun accessor(index: Any?, what: String): Accessor {
        val accessors = list(root["accessors"])
        val source = obj(accessors[index(index, accessors.size, "accessor of $what")]) ?: fail("$what is not an object")
        val width = when (source["type"]) {
            "SCALAR" -> 1
            "VEC2" -> 2
            "VEC3" -> 3
            "VEC4", "MAT2" -> 4
            "MAT3" -> 9
            "MAT4" -> 16
            else -> fail("$what is of the unknown type ${source["type"]}")
        }
        val count = index(source["count"], MAX_ELEMENTS, "$what's count")
        return Accessor(
            count = count,
            width = width,
            type = index(source["componentType"], Int.MAX_VALUE, "component type"),
            normalized = source["normalized"] == true,
            view = source["bufferView"]?.let { index(it, Int.MAX_VALUE, "buffer view") } ?: -1,
            offset = offset(source["byteOffset"]),
            sparse = obj(source["sparse"]),
        )
    }

    private fun view(index: Int, what: String): View {
        val views = list(root["bufferViews"])
        if (index !in views.indices) fail("$what names buffer view $index of ${views.size}")
        val source = obj(views[index]) ?: fail("buffer view $index is not an object")
        val data = buffer(index(source["buffer"], buffers.size, "buffer"))
        val offset = offset(source["byteOffset"])
        val length = index(source["byteLength"], Int.MAX_VALUE, "a buffer view's length")
        if (offset.toLong() + length > data.size) fail("buffer view $index reaches past the end of its buffer")
        return View(data, offset, length, source["byteStride"]?.let { index(it, 256, "a buffer view's stride") } ?: 0)
    }

    /** Fails unless [count] elements of [size] bytes, [stride] apart from [start] on, lie within [view]. */
    private fun check(view: View, start: Int, count: Int, stride: Int, size: Int, what: String) {
        if (count == 0) return
        val end = start.toLong() + (count - 1).toLong() * stride + size
        if (start < view.offset || end > view.offset.toLong() + view.length) fail("$what reaches past the end of its buffer view")
    }

    private fun componentSize(type: Int, what: String): Int = when (type) {
        BYTE, UNSIGNED_BYTE -> 1
        SHORT, UNSIGNED_SHORT -> 2
        UNSIGNED_INT, FLOAT -> 4
        else -> fail("$what is made of the unknown component type $type")
    }

    private fun float(data: ByteArray, at: Int, type: Int, normalized: Boolean): Float = when (type) {
        FLOAT -> Float.fromBits(int32(data, at))
        BYTE -> data[at].toFloat().let { if (normalized) max(it / 127f, -1f) else it }
        UNSIGNED_BYTE -> (data[at].toInt() and 0xFF).toFloat().let { if (normalized) it / 255f else it }
        SHORT -> int16(data, at).toShort().toFloat().let { if (normalized) max(it / 32767f, -1f) else it }
        UNSIGNED_SHORT -> int16(data, at).toFloat().let { if (normalized) it / 65535f else it }
        else -> (int32(data, at).toLong() and 0xFFFFFFFFL).toFloat()
    }

    private fun integer(data: ByteArray, at: Int, type: Int): Int = when (type) {
        BYTE -> data[at].toInt()
        UNSIGNED_BYTE -> data[at].toInt() and 0xFF
        SHORT -> int16(data, at).toShort().toInt()
        UNSIGNED_SHORT -> int16(data, at)
        else -> int32(data, at)
    }

    // -----------------------------------------------------------------------------------------
    // Materials and meshes
    // -----------------------------------------------------------------------------------------

    /** What kpui draws of a material: a colour, in linear light as the file has it, and how. */
    private class Material(
        val red: Float, val green: Float, val blue: Float, val alpha: Float, val blend: Int, val cutoff: Float, val twoSided: Boolean, val lit: Boolean,
        val texture: Texture? = null,
        val finish: Finish? = null,
        // Where the finish's pictures lie on a mesh, for a material without one for its colour.
        val laid: Texture? = texture,
    )

    /**
     * The picture a material takes its colour from. It is looked at once per vertex while the
     * file is read, where the vertex's texture coordinates point: that is exact for what
     * low-poly models use a picture for, a sheet of colour fields that every face points into.
     * Where the vertices do not say what is between them ([finer]), the mesh carries the
     * picture itself as well ([TrianglePicture]), for the renderers that draw it.
     */
    private class Texture(
        val image: Int,
        val pixels: TexturePixels,
        // Which of the mesh's sets of coordinates it goes by (`TEXCOORD_0`, ...).
        val set: Int,
        val wrapS: Int,
        val wrapT: Int,
        // Whether a place between four pixels mixes them, or takes the nearest.
        val smooth: Boolean,
        // KHR_texture_transform: (u, v) becomes (uu * u + uv * v + u0, vu * u + vv * v + v0).
        val uu: Float, val uv: Float, val u0: Float,
        val vu: Float, val vv: Float, val v0: Float,
    ) {
        // The picture as triangles carry it, for each way a material treats its alpha.
        val drawn = HashMap<Any, TrianglePicture>()

        /** Whether [other] lies on a mesh where this does. */
        fun liesAs(other: Texture): Boolean = set == other.set && wrapS == other.wrapS && wrapT == other.wrapT &&
            uu == other.uu && uv == other.uv && u0 == other.u0 && vu == other.vu && vv == other.vv && v0 == other.v0
    }

    /** The texture that [info] (a material's `baseColorTexture`) names, if its picture can be read. */
    private fun texture(info: Map<String, Any?>?): Texture? {
        if (info == null) return null
        val textures = list(root["textures"])
        val source = obj(textures[index(info["index"], textures.size, "texture")]) ?: return null
        // WebP is not in glTF itself; a file that has one names it here, with or without a PNG beside it.
        val image = source["source"] ?: obj(obj(source["extensions"])?.get("EXT_texture_webp"))?.get("source") ?: return null
        val number = index(image, list(root["images"]).size, "image")
        val pixels = picture(number) ?: return null
        val samplers = list(root["samplers"])
        val sampler = source["sampler"]?.let { obj(samplers[index(it, samplers.size, "sampler")]) }
        var set = info["texCoord"]?.let { index(it, MAX_SETS, "set of texture coordinates") } ?: 0
        var uu = 1f; var uv = 0f; var u0 = 0f
        var vu = 0f; var vv = 1f; var v0 = 0f
        obj(obj(info["extensions"])?.get("KHR_texture_transform"))?.let { transform ->
            val offset = transform["offset"]?.let { numbers(it, 2, "a texture's offset") }
            val scale = transform["scale"]?.let { numbers(it, 2, "a texture's scale") }
            val turn = transform["rotation"]?.let { number(it, "a texture's rotation") } ?: 0f
            transform["texCoord"]?.let { set = index(it, MAX_SETS, "set of texture coordinates") }
            // Scaled, then turned, then moved; the turn is the way Blender's exporter and
            // three.js have it, with v pointing down.
            val c = cos(turn)
            val s = sin(turn)
            val sx = scale?.get(0) ?: 1f
            val sy = scale?.get(1) ?: 1f
            uu = c * sx; uv = s * sy; u0 = offset?.get(0) ?: 0f
            vu = -s * sx; vv = c * sy; v0 = offset?.get(1) ?: 0f
        }
        return Texture(
            number, pixels, set,
            wrapS = (sampler?.get("wrapS") as? Double)?.toInt() ?: REPEAT,
            wrapT = (sampler?.get("wrapT") as? Double)?.toInt() ?: REPEAT,
            smooth = (sampler?.get("magFilter") as? Double)?.toInt() != NEAREST,
            uu, uv, u0, vu, vv, v0,
        )
    }

    /**
     * The colours of the file's picture [index], or `null`: a picture that is missing, in a
     * format the platform does not decode, or damaged is left out, and the model keeps its
     * materials' colours. Its shapes are worth showing without it.
     */
    private fun picture(index: Int): TexturePixels? {
        if (pictures.containsKey(index)) return pictures[index]
        val source = obj(list(root["images"])[index])
        val uri = source?.get("uri") as? String
        val data = when {
            source == null -> null
            uri == null -> source["bufferView"]?.let {
                val view = view(index(it, Int.MAX_VALUE, "buffer view"), "the picture $index")
                view.data.copyOfRange(view.offset, view.offset + view.length)
            }
            uri.startsWith("data:") -> {
                val comma = uri.indexOf(',')
                if (comma < 0 || !uri.substring(0, comma).endsWith(";base64")) fail("the picture $index is a data URI that is not base64")
                Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(uri.substring(comma + 1))
            }
            else -> resource?.invoke(decodeUri(uri))
        }
        val pixels = data?.let(decode)?.takeIf { it.width > 0 && it.height > 0 && it.argb.size.toLong() == it.width.toLong() * it.height }
        pictures[index] = pixels
        return pixels
    }

    /** Puts the colour of [texture] at ([u], [v]) into [texel]: red, green, blue in linear light, and alpha. */
    private fun sample(texture: Texture, u: Float, v: Float) {
        val pixels = texture.pixels
        val x = (texture.uu * u + texture.uv * v + texture.u0) * pixels.width
        val y = (texture.vu * u + texture.vv * v + texture.v0) * pixels.height
        texel.fill(0f)
        if (!texture.smooth) {
            add(texture, floor(x).toInt(), floor(y).toInt(), 1f)
        } else {
            // A pixel's colour is at its middle; between four middles the four are mixed.
            val left = floor(x - 0.5f)
            val top = floor(y - 0.5f)
            val fx = x - 0.5f - left
            val fy = y - 0.5f - top
            val column = left.toInt()
            val row = top.toInt()
            add(texture, column, row, (1f - fx) * (1f - fy))
            add(texture, column + 1, row, fx * (1f - fy))
            add(texture, column, row + 1, (1f - fx) * fy)
            add(texture, column + 1, row + 1, fx * fy)
        }
        // Colours were added by their share and their alpha, so that a clear pixel beside a
        // coloured one does not darken it.
        val alpha = texel[3]
        if (alpha > 0f) {
            texel[0] /= alpha; texel[1] /= alpha; texel[2] /= alpha
        }
        // Coordinates that are no numbers, in a damaged file, give no colour at all.
        if (!(alpha >= 0f)) texel.fill(0f)
    }

    private fun add(texture: Texture, column: Int, row: Int, share: Float) {
        val pixels = texture.pixels
        val argb = pixels.argb[wrap(row, pixels.height, texture.wrapT) * pixels.width + wrap(column, pixels.width, texture.wrapS)]
        val weight = share * (argb ushr 24) / 255f
        texel[0] += LINEAR[(argb shr 16) and 0xFF] * weight
        texel[1] += LINEAR[(argb shr 8) and 0xFF] * weight
        texel[2] += LINEAR[argb and 0xFF] * weight
        texel[3] += weight
    }

    /** Where pixel [at] of a picture [size] wide lies once the picture is repeated, mirrored or held at its edge. */
    private fun wrap(at: Int, size: Int, mode: Int): Int = when (mode) {
        CLAMP_TO_EDGE -> at.coerceIn(0, size - 1)
        MIRRORED_REPEAT -> {
            val twice = at.mod(2 * size)
            if (twice < size) twice else 2 * size - 1 - twice
        }
        else -> at.mod(size)
    }

    /**
     * [material]'s picture for triangles to carry. What the material makes of its alpha is
     * settled in its pixels: none of it, a pixel that shows or does not, or as it is.
     */
    private fun drawn(material: Material, texture: Texture): TrianglePicture {
        val key: Any = when (material.blend) { MASK -> material.cutoff / max(material.alpha, 1e-4f); else -> material.blend }
        return texture.drawn.getOrPut(key) {
            val pixels = texture.pixels
            val image = imageOfPixels(pixels.width, pixels.height, IntArray(pixels.argb.size) { i ->
                val argb = pixels.argb[i]
                val alpha = argb ushr 24
                when (material.blend) {
                    OPAQUE -> argb or (0xFF shl 24)
                    MASK -> if (alpha / 255f >= key as Float) argb or (0xFF shl 24) else 0
                    // An image is made of colours with their alpha multiplied in.
                    else -> (alpha shl 24) or ((((argb ushr 16) and 0xFF) * alpha + 127) / 255 shl 16) or
                        ((((argb ushr 8) and 0xFF) * alpha + 127) / 255 shl 8) or (((argb and 0xFF) * alpha + 127) / 255)
                }
            })
            TrianglePicture(image, repeat(texture.wrapS), repeat(texture.wrapT), texture.smooth)
        }
    }

    private fun repeat(mode: Int): PictureRepeat = when (mode) {
        CLAMP_TO_EDGE -> PictureRepeat.Clamp
        MIRRORED_REPEAT -> PictureRepeat.Mirror
        else -> PictureRepeat.Repeat
    }

    /**
     * Whether [texture] shows more on some triangle than its colours at the corners say: they
     * are compared at the middle of each side and of the triangle, where a sheet of colour
     * fields has the corners' own colour and a painted skin does not.
     */
    private fun finer(texture: Texture, places: FloatArray, corners: IntArray): Boolean {
        val seen = FloatArray(4 * 3)
        for (t in 0 until corners.size / 3) {
            for (k in 0 until 3) {
                val v = corners[t * 3 + k]
                sample(texture, places[v * 2], places[v * 2 + 1])
                for (c in 0 until 4) seen[k * 4 + c] = shown(c)
            }
            for (at in SPOTS.indices step 3) {
                val a = SPOTS[at]; val b = SPOTS[at + 1]; val c = SPOTS[at + 2]
                val i = corners[t * 3] * 2; val j = corners[t * 3 + 1] * 2; val k = corners[t * 3 + 2] * 2
                sample(texture, places[i] * a + places[j] * b + places[k] * c, places[i + 1] * a + places[j + 1] * b + places[k + 1] * c)
                for (n in 0 until 4) {
                    if (abs(shown(n) - (seen[n] * a + seen[4 + n] * b + seen[8 + n] * c)) > FINER) return true
                }
            }
        }
        return false
    }

    /** Channel [index] of [texel] as it is shown: a colour in sRGB, the alpha as it is. */
    private fun shown(index: Int): Float = if (index == 3) texel[3] else srgb(texel[index])

    private fun material(source: Map<String, Any?>): Material {
        val pbr = obj(source["pbrMetallicRoughness"])
        val base = pbr?.get("baseColorFactor")?.let { numbers(it, 4, "a base colour") }
        var red = base?.get(0) ?: 1f
        var green = base?.get(1) ?: 1f
        var blue = base?.get(2) ?: 1f
        val extensions = obj(source["extensions"])
        var lit = extensions?.containsKey("KHR_materials_unlit") != true
        // What glows shows its glow unshaded: a lamp, a screen, a window at night. With a picture
        // that says which of its parts do, that is up to its finish.
        val emissive = source["emissiveFactor"]?.let { numbers(it, 3, "an emission") }
        val strength = obj(extensions?.get("KHR_materials_emissive_strength"))?.get("emissiveStrength")?.let { number(it, "an emission's strength") } ?: 1f
        val glowing = if (lit && emissive != null) texture(obj(source["emissiveTexture"])) else null
        if (emissive != null && glowing == null) {
            if (max(emissive[0], max(emissive[1], emissive[2])) * strength >= GLOWS) {
                red = min(1f, red + emissive[0] * strength)
                green = min(1f, green + emissive[1] * strength)
                blue = min(1f, blue + emissive[2] * strength)
                lit = false
            }
        }
        val texture = texture(obj(pbr?.get("baseColorTexture")))
        var laid = texture
        // One place on the mesh serves all of a material's pictures; one that lies otherwise is left out.
        fun fitting(other: Texture?): Texture? {
            if (other == null) return null
            val first = laid ?: other.also { laid = it }
            return other.takeIf { it.liesAs(first) }
        }
        var finish: Finish? = null
        if (lit) {
            val metallic = (pbr?.get("metallicFactor")?.let { number(it, "how metallic a material is") } ?: if (pbr == null) 0f else 1f).coerceIn(0f, 1f)
            val roughness = (pbr?.get("roughnessFactor")?.let { number(it, "how rough a material is") } ?: 1f).coerceIn(0f, 1f)
            val shares = fitting(texture(obj(pbr?.get("metallicRoughnessTexture"))))
            val relief = fitting(texture(obj(source["normalTexture"])))
            val creases = fitting(texture(obj(source["occlusionTexture"])))
            val glow = fitting(glowing)
            // A matt surface without any of these looks the same lit at its vertices, for less.
            if (metallic > MATT_METAL || roughness < MATT || shares != null || relief != null || creases != null || glow != null) {
                val creased = obj(source["occlusionTexture"])?.get("strength")?.let { number(it, "how deep a material's creases are") } ?: 1f
                val light = max(1f, max(emissive?.get(0) ?: 0f, max(emissive?.get(1) ?: 0f, emissive?.get(2) ?: 0f)))
                finish = Finish(
                    metallic, roughness,
                    glow = if (emissive == null) Color.Black else shownColor(emissive[0] / light, emissive[1] / light, emissive[2] / light),
                    // In light as it is shown, as the colour is.
                    glowStrength = sqrt(light * strength),
                    roughMetalPicture = roughMetal(shares, creases, creased),
                    normalPicture = relief?.let { data(it.pixels, it) },
                    normalScale = obj(source["normalTexture"])?.get("scale")?.let { number(it, "how deep a material's relief is") } ?: 1f,
                    glowPicture = glow?.let { data(it.pixels, it) },
                )
            }
        }
        return Material(
            red, green, blue, base?.get(3) ?: 1f,
            blend = when (source["alphaMode"]) { "BLEND" -> BLEND; "MASK" -> MASK; else -> OPAQUE },
            cutoff = source["alphaCutoff"]?.let { number(it, "an alpha cutoff") } ?: 0.5f,
            twoSided = source["doubleSided"] == true,
            lit = lit,
            texture, finish, laid,
        )
    }

    // The pictures of finishes, by what they were made of: materials share them.
    private val finishPictures = HashMap<Any, TrianglePicture>()

    /**
     * What [Finish.roughMetalPicture] takes: [creases]' red, by [strength], beside the green and
     * the blue of [shares], which most files have in one picture already.
     */
    private fun roughMetal(shares: Texture?, creases: Texture?, strength: Float): TrianglePicture? {
        val laid = shares ?: creases ?: return null
        return finishPictures.getOrPut(listOf(shares?.image, creases?.image, strength, laid.wrapS, laid.wrapT, laid.smooth)) {
            val a = shares?.pixels?.atMost(MAX_FINISH_SIDE)
            val b = creases?.pixels?.atMost(MAX_FINISH_SIDE)
            val width = max(a?.width ?: 0, b?.width ?: 0)
            val height = max(a?.height ?: 0, b?.height ?: 0)
            val open = 255f * (1f - strength.coerceIn(0f, 1f))
            carried(width, height, laid) { x, y ->
                val rest = if (a == null) 0xFFFF else a.argb[y * a.height / height * a.width + x * a.width / width] and 0xFFFF
                val red = if (b == null) 255 else (b.argb[y * b.height / height * b.width + x * b.width / width] shr 16) and 0xFF
                (if (b == null) 255 else (open + red.toFloat() * strength.coerceIn(0f, 1f)).toInt()) shl 16 or rest
            }
        }
    }

    /** The colours of [pixels] as they are, on triangles as [laid] lies on them. */
    private fun data(pixels: TexturePixels, laid: Texture): TrianglePicture =
        finishPictures.getOrPut(listOf(laid.image, laid.wrapS, laid.wrapT, laid.smooth)) {
            val small = pixels.atMost(MAX_FINISH_SIDE)
            carried(small.width, small.height, laid) { x, y -> small.argb[y * small.width + x] }
        }

    private inline fun carried(width: Int, height: Int, laid: Texture, pixel: (x: Int, y: Int) -> Int): TrianglePicture {
        val pixels = IntArray(width * height)
        for (y in 0 until height) for (x in 0 until width) pixels[y * width + x] = pixel(x, y) or (0xFF shl 24)
        return TrianglePicture(imageOfPixels(width, height, pixels), repeat(laid.wrapS), repeat(laid.wrapT), laid.smooth)
    }

    private class MeshParts(val parts: Array<ModelPart>, val weights: Any?)

    private fun mesh(source: Map<String, Any?>, materials: List<Material>): MeshParts {
        val name = source["name"] as? String ?: ""
        val parts = ArrayList<ModelPart>()
        for (primitive in list(source["primitives"])) part(obj(primitive) ?: continue, materials, name)?.let { parts.add(it) }
        return MeshParts(parts.toTypedArray(), source["weights"])
    }

    /** One primitive as a part, or `null` when it is points or lines, which kpui's meshes do not have. */
    private fun part(source: Map<String, Any?>, materials: List<Material>, name: String): ModelPart? {
        val mode = source["mode"]?.let { index(it, 7, "a primitive's mode") } ?: TRIANGLES
        if (mode != TRIANGLES && mode != TRIANGLE_STRIP && mode != TRIANGLE_FAN) return null
        val attributes = obj(source["attributes"]) ?: return null
        val what = if (name.isEmpty()) "a mesh" else "the mesh \"$name\""
        var positions = floats(attributes["POSITION"] ?: return null, 3, "the positions of $what")
        var count = positions.size / 3
        var normals = attributes["NORMAL"]?.let { floats(it, 3, "the normals of $what") }
        if (normals != null && normals.size != positions.size) fail("$what has ${normals.size / 3} normals for $count vertices")
        var colors: FloatArray? = null
        var colorWidth = 4
        attributes["COLOR_0"]?.let {
            val accessor = accessor(it, "the colours of $what")
            if (accessor.width != 3 && accessor.width != 4) fail("the colours of $what have ${accessor.width} numbers each")
            if (accessor.count != count) fail("$what has ${accessor.count} colours for $count vertices")
            colorWidth = accessor.width
            colors = floats(accessor, "the colours of $what")
        }
        val material = source["material"]?.let { materials[index(it, materials.size, "material")] } ?: DEFAULT_MATERIAL
        val texture = material.texture
        val laid = material.laid
        var places = laid?.let { attributes["TEXCOORD_${it.set}"] }?.let { floats(it, 2, "the texture coordinates of $what") }
        if (places != null && places.size != count * 2) fail("$what has ${places.size / 2} texture coordinates for $count vertices")
        val hold = hold(attributes, count, what)
        val bones = hold?.perVertex ?: 0
        var joints = hold?.joints
        var weights = hold?.weights
        val morphs = list(source["targets"])
        var targets: Array<FloatArray>? = null
        var targetNormals: Array<FloatArray?>? = null
        if (morphs.isNotEmpty()) {
            targets = Array(morphs.size) { k ->
                val delta = obj(morphs[k])?.get("POSITION")?.let { floats(it, 3, "a morph target of $what") }
                    ?: run { take(count * 3L, "a morph target of $what", backed = false); FloatArray(count * 3) }
                if (delta.size != count * 3) fail("a morph target of $what has ${delta.size / 3} positions for $count vertices")
                delta
            }
            targetNormals = Array(morphs.size) { k ->
                obj(morphs[k])?.get("NORMAL")?.let { floats(it, 3, "a morph target of $what") }?.takeIf { it.size == count * 3 }
            }
        }

        // Its triangles, three corners each, whatever way the file strings them together.
        val listed = source["indices"]?.let { ints(it, 1, "the indices of $what") } ?: IntArray(count) { it }
        for (i in listed) if (i !in 0 until count) fail("$what has a triangle with vertex $i of $count")
        var corners = when (mode) {
            TRIANGLES -> listed.copyOf(listed.size - listed.size % 3)
            TRIANGLE_STRIP -> IntArray(3 * max(0, listed.size - 2)) { k ->
                val i = k / 3
                // Every second triangle of a strip goes round the other way.
                when (k % 3) { 0 -> listed[i]; 1 -> listed[i + 1 + i % 2]; else -> listed[i + 2 - i % 2] }
            }
            else -> IntArray(3 * max(0, listed.size - 2)) { k ->
                val i = k / 3
                when (k % 3) { 0 -> listed[i + 1]; 1 -> listed[i + 2]; else -> listed[0] }
            }
        }

        if (normals == null) {
            // Without normals a mesh is flat-shaded, says glTF: every triangle gets corners
            // of its own, which face the way it does.
            val from = corners
            val each = 6 + (if (colors != null) colorWidth else 0) + (if (places != null) 2 else 0) + 2 * bones +
                3 * ((targets?.size ?: 0) + (targetNormals?.count { it != null } ?: 0))
            take(from.size.toLong() * each, what)
            positions = gather(positions, from, 3)
            colors = colors?.let { gather(it, from, colorWidth) }
            places = places?.let { gather(it, from, 2) }
            joints = joints?.let { gather(it, from, bones) }
            weights = weights?.let { gather(it, from, bones) }
            targets = targets?.let { all -> Array(all.size) { gather(all[it], from, 3) } }
            targetNormals = targetNormals?.let { all -> Array(all.size) { k -> all[k]?.let { gather(it, from, 3) } } }
            count = from.size
            corners = IntArray(count) { it }
            val flat = FloatArray(count * 3)
            for (t in 0 until count / 3) {
                val a = t * 9
                val e1x = positions[a + 3] - positions[a]; val e1y = positions[a + 4] - positions[a + 1]; val e1z = positions[a + 5] - positions[a + 2]
                val e2x = positions[a + 6] - positions[a]; val e2y = positions[a + 7] - positions[a + 1]; val e2z = positions[a + 8] - positions[a + 2]
                val nx = e1y * e2z - e1z * e2y
                val ny = e1z * e2x - e1x * e2z
                val nz = e1x * e2y - e1y * e2x
                for (corner in 0 until 3) {
                    flat[a + corner * 3] = nx; flat[a + corner * 3 + 1] = ny; flat[a + corner * 3 + 2] = nz
                }
            }
            normals = flat
        }

        val finish = material.finish
        val textured = finish != null && finish.hasPictures && places != null
        val carried = texture != null && places != null && (textured || finer(texture, places, corners))
        if (carried && joints == null && targets == null) {
            // A renderer lays a picture onto a triangle as if it stood upright, so on a large
            // one that leans away it would bend at the triangles' sides; small ones hide that.
            val pieces = Pieces(count, corners, positions)
            while (pieces.halve()) Unit
            if (pieces.count > count) {
                positions = pieces.fill(positions, 3)
                normals = pieces.fill(normals, 3)
                places = pieces.fill(places!!, 2)
                colors = colors?.let { pieces.fill(it, colorWidth) }
                corners = pieces.corners
                count = pieces.count
            }
        }

        val mesh = Mesh()
        val tints = colors
        val painted = places.takeIf { texture != null }
        val plain = color(material, 1f, 1f, 1f, 1f)
        val apart = if (carried) IntArray(count) else null
        for (v in 0 until count) {
            val at = v * 3
            val color = if (tints == null && painted == null) {
                plain
            } else {
                // The material's colour times the vertex's own times the picture's, as glTF has it.
                var red = 1f
                var green = 1f
                var blue = 1f
                var alpha = 1f
                if (tints != null) {
                    val c = v * colorWidth
                    red = tints[c]; green = tints[c + 1]; blue = tints[c + 2]
                    if (colorWidth == 4) alpha = tints[c + 3]
                }
                if (apart != null) {
                    // An alpha tested in the picture's own pixels is not in the colour as well.
                    val own = color(material, red, green, blue, alpha).argb
                    apart[v] = if (material.blend == BLEND) own else own or (0xFF shl 24)
                }
                if (painted != null) {
                    sample(texture!!, painted[v * 2], painted[v * 2 + 1])
                    red *= texel[0]; green *= texel[1]; blue *= texel[2]; alpha *= texel[3]
                }
                color(material, red, green, blue, alpha)
            }
            mesh.vertex(positions[at], positions[at + 1], positions[at + 2], normals[at], normals[at + 1], normals[at + 2], color)
        }
        for (t in 0 until corners.size / 3) mesh.triangle(corners[t * 3], corners[t * 3 + 1], corners[t * 3 + 2])

        if (material.twoSided && isOpen(mesh)) {
            // kpui draws fronts only. A sheet that shows both sides (a leaf, a flag, a cape)
            // gets backs of its own; a closed shape never shows its inside and needs none,
            // though Blender marks every material two-sided unless told otherwise.
            for (v in 0 until count) {
                val at = v * 3
                mesh.vertex(positions[at], positions[at + 1], positions[at + 2], -normals[at], -normals[at + 1], -normals[at + 2], mesh.color(v))
            }
            for (t in 0 until corners.size / 3) mesh.triangle(count + corners[t * 3], count + corners[t * 3 + 2], count + corners[t * 3 + 1])
            joints = joints?.let { it + it }
            weights = weights?.let { it + it }
            targets = targets?.let { all -> Array(all.size) { all[it] + all[it] } }
            targetNormals = targetNormals?.let { all -> Array(all.size) { k -> all[k]?.let { it + FloatArray(it.size) { i -> -it[i] } } } }
        }
        mesh.finish = if (textured) finish else finish?.plain()
        if (apart != null || textured) {
            // Where in the picture each vertex lies, with the material's own transform of it.
            val at = FloatArray(count * 2)
            for (v in 0 until count) {
                val u = places!![v * 2]; val w = places[v * 2 + 1]
                at[v * 2] = laid!!.uu * u + laid.uv * w + laid.u0
                at[v * 2 + 1] = laid.vu * u + laid.vv * w + laid.v0
            }
            val twice = mesh.vertexCount > count
            val own = apart ?: IntArray(count) { mesh.color(it).argb }
            mesh.paint(if (apart != null) drawn(material, texture!!) else null, if (twice) at + at else at, if (twice) own + own else own)
        }
        return ModelPart(mesh, material.lit, joints, weights, targets, targetNormals)
    }

    /**
     * A mesh whose long sides are halved, over and over, into vertices of its own: a triangle
     * with a side longer than a [PIECES]th of the mesh's size becomes two, three or four. Both
     * triangles at a side halve it at the same vertex, so no gap opens between them.
     */
    private class Pieces(var count: Int, var corners: IntArray, positions: FloatArray) {
        private val places = FloatList(positions)
        private val limit: Float
        // The two ends of each new vertex, in the order they were made.
        private val ends = ArrayList<Int>()
        private val first = count

        init {
            var size = 0f
            for (axis in 0 until 3) {
                var low = Float.MAX_VALUE
                var high = -Float.MAX_VALUE
                for (i in corners) { low = min(low, positions[i * 3 + axis]); high = max(high, positions[i * 3 + axis]) }
                if (high > low) size += (high - low) * (high - low)
            }
            limit = size / (PIECES * PIECES)
        }

        /** Halves each side that is too long once; answers whether there was one. */
        fun halve(): Boolean {
            if (!(limit > 0f) || corners.size / 3 > MOST_PIECES) return false
            val middles = HashMap<Long, Int>()
            fun middle(a: Int, b: Int): Int {
                val p = places.values
                val dx = p[a * 3] - p[b * 3]; val dy = p[a * 3 + 1] - p[b * 3 + 1]; val dz = p[a * 3 + 2] - p[b * 3 + 2]
                if (!(dx * dx + dy * dy + dz * dz > limit)) return -1
                return middles.getOrPut((min(a, b).toLong() shl 32) or max(a, b).toLong()) {
                    ends.add(a); ends.add(b)
                    for (axis in 0 until 3) places.add((places.values[a * 3 + axis] + places.values[b * 3 + axis]) / 2f)
                    count++
                }
            }
            var out = IntArray(corners.size * 2)
            var size = 0
            fun put(a: Int, b: Int, c: Int) {
                if (size + 3 > out.size) out = out.copyOf(out.size * 2)
                out[size++] = a; out[size++] = b; out[size++] = c
            }
            for (t in 0 until corners.size / 3) {
                var a = corners[t * 3]; var b = corners[t * 3 + 1]; var c = corners[t * 3 + 2]
                var ab = middle(a, b); var bc = middle(b, c); var ca = middle(c, a)
                val halved = (if (ab >= 0) 1 else 0) + (if (bc >= 0) 1 else 0) + (if (ca >= 0) 1 else 0)
                // Turned so that with one side halved it is ab, and with two ca is the whole one.
                while ((halved == 1 && ab < 0) || (halved == 2 && ca >= 0)) {
                    val corner = a; a = b; b = c; c = corner
                    val side = ab; ab = bc; bc = ca; ca = side
                }
                when (halved) {
                    0 -> put(a, b, c)
                    1 -> { put(a, ab, c); put(ab, b, c) }
                    2 -> { put(ab, b, bc); put(a, ab, bc); put(a, bc, c) }
                    else -> { put(a, ab, ca); put(ab, b, bc); put(ca, bc, c); put(ab, bc, ca) }
                }
            }
            val changed = middles.isNotEmpty()
            if (changed) corners = out.copyOf(size)
            return changed
        }

        /** [values], [width] numbers a vertex, with those of the new vertices half way between their ends'. */
        fun fill(values: FloatArray, width: Int): FloatArray {
            val all = values.copyOf(count * width)
            for (v in first until count) {
                val a = ends[(v - first) * 2]; val b = ends[(v - first) * 2 + 1]
                for (k in 0 until width) all[v * width + k] = (all[a * width + k] + all[b * width + k]) / 2f
            }
            return all
        }
    }

    /** Numbers in an array that grows. */
    private class FloatList(start: FloatArray) {
        var values = start.copyOf(start.size * 2 + 16)
            private set
        private var size = start.size

        fun add(value: Float) {
            if (size == values.size) values = values.copyOf(size * 2)
            values[size++] = value
        }
    }

    /** Whether [mesh] has an edge with a triangle on one side only: it is a sheet, not a closed shape. */
    private fun isOpen(mesh: Mesh): Boolean {
        val edges = mesh.edges()
        for (e in 0 until mesh.edgeCount) if (edges[e * 4 + 3] < 0) return true
        return false
    }

    /** The colour of a vertex: the material's times the vertex's own, from linear light to sRGB. */
    private fun color(material: Material, red: Float, green: Float, blue: Float, alpha: Float): Color {
        val a = when (material.blend) {
            BLEND -> material.alpha * alpha
            MASK -> if (material.alpha * alpha >= material.cutoff) 1f else 0f
            else -> 1f
        }
        return Color(
            (channel(a) shl 24) or (channel(srgb(material.red * red)) shl 16) or
                (channel(srgb(material.green * green)) shl 8) or channel(srgb(material.blue * blue)),
        )
    }

    private fun gather(from: FloatArray, order: IntArray, width: Int): FloatArray =
        FloatArray(order.size * width) { from[order[it / width] * width + it % width] }

    private fun gather(from: IntArray, order: IntArray, width: Int): IntArray =
        IntArray(order.size * width) { from[order[it / width] * width + it % width] }

    /** Which bones hold each vertex, [perVertex] places each, and by how much; a free place holds by 0. */
    private class Hold(val perVertex: Int, val joints: IntArray, val weights: FloatArray)

    /**
     * The bones that hold the vertices of a mesh, or `null` where none do. A file lists them in
     * fours, `JOINTS_0` and `WEIGHTS_0`, then `JOINTS_1` and so on: faces and hands often need
     * more than one four. What holds a vertex by nothing is left out, so that a pose goes through
     * as many as the busiest vertex has, be that two or nine.
     */
    private fun hold(attributes: Map<String, Any?>, count: Int, what: String): Hold? {
        val joints = ArrayList<IntArray>()
        val weights = ArrayList<FloatArray>()
        while (joints.size < MOST_FOURS) {
            val four = joints.size
            val bones = ints(attributes["JOINTS_$four"] ?: break, 4, "the bones of $what")
            val by = floats(attributes["WEIGHTS_$four"] ?: break, 4, "the bone weights of $what")
            if (bones.size != count * 4 || by.size != count * 4) break
            joints += bones
            weights += by
        }
        if (joints.isEmpty()) return null
        fun holds(four: Int, at: Int) = weights[four][at] > 0f && joints[four][at] >= 0
        var perVertex = 1
        for (v in 0 until count) {
            var n = 0
            for (four in joints.indices) for (at in v * 4 until v * 4 + 4) if (holds(four, at)) n++
            perVertex = max(perVertex, n)
        }
        val hold = Hold(perVertex, IntArray(count * perVertex), FloatArray(count * perVertex))
        for (v in 0 until count) {
            val start = v * perVertex
            var to = start
            var sum = 0f
            for (four in joints.indices) for (at in v * 4 until v * 4 + 4) {
                if (!holds(four, at)) continue
                hold.joints[to] = joints[four][at]
                hold.weights[to++] = weights[four][at]
                sum += weights[four][at]
            }
            // A vertex's weights add up to 1, or it would shrink towards the origin.
            for (k in start until to) hold.weights[k] /= sum
        }
        return hold
    }

    // -----------------------------------------------------------------------------------------
    // Skins and animations
    // -----------------------------------------------------------------------------------------

    private fun skin(source: Map<String, Any?>, renumbered: IntArray): ModelSkin {
        val joints = list(source["joints"]).map { renumbered[index(it, renumbered.size, "bone")] }.toIntArray()
        val inverse = source["inverseBindMatrices"]?.let { floats(it, 16, "a skin's inverse bind matrices") }
        if (inverse != null && inverse.size < joints.size * 16) fail("a skin has ${inverse.size / 16} inverse bind matrices for ${joints.size} bones")
        // Without them the bones were bound where the mesh's origin is.
        return ModelSkin(joints, inverse ?: FloatArray(joints.size * 16) { if (it % 16 % 5 == 0) 1f else 0f })
    }

    private fun animation(source: Map<String, Any?>, renumbered: IntArray, nodes: Array<ModelNode>): ModelAnimation {
        val name = source["name"] as? String ?: ""
        val what = if (name.isEmpty()) "an animation" else "the animation \"$name\""
        val samplers = list(source["samplers"])
        val channels = ArrayList<ModelChannel>()
        var duration = 0f
        for (entry in list(source["channels"])) {
            val channel = obj(entry) ?: continue
            val target = obj(channel["target"]) ?: continue
            // A channel without a node moves something of an extension kpui does not read.
            val node = renumbered[index(target["node"] ?: continue, renumbered.size, "node")]
            val path = when (target["path"]) {
                "translation" -> ModelChannel.TRANSLATION
                "rotation" -> ModelChannel.ROTATION
                "scale" -> ModelChannel.SCALE
                "weights" -> ModelChannel.WEIGHTS
                else -> continue
            }
            val sampler = obj(samplers[index(channel["sampler"], samplers.size, "sampler")]) ?: continue
            val times = floats(sampler["input"], 1, "the times of $what")
            val output = accessor(sampler["output"], "the keys of $what")
            val values = floats(output, "the keys of $what")
            val interpolation = when (sampler["interpolation"]) {
                "STEP" -> ModelChannel.STEP
                "CUBICSPLINE" -> ModelChannel.CUBIC
                else -> ModelChannel.LINEAR
            }
            if (times.isEmpty()) continue
            val perKey = values.size / times.size / (if (interpolation == ModelChannel.CUBIC) 3 else 1)
            val width = when (path) {
                ModelChannel.ROTATION -> 4
                ModelChannel.WEIGHTS -> perKey
                else -> 3
            }
            if (width == 0 || perKey < width) fail("$what has ${values.size} numbers for ${times.size} keys of $width")
            if (path == ModelChannel.WEIGHTS && width > nodes[node].weights.size) {
                fail("$what moves $width morph targets of a node that has ${nodes[node].weights.size}")
            }
            for (k in 1 until times.size) if (times[k] < times[k - 1]) fail("the times of $what go backwards")
            duration = max(duration, times[times.size - 1])
            channels.add(ModelChannel(node, path, times, values, interpolation, width))
        }
        return ModelAnimation(name, duration, channels.toTypedArray())
    }

    // -----------------------------------------------------------------------------------------
    // Reading what the JSON holds
    // -----------------------------------------------------------------------------------------

    private fun fail(what: String): Nothing = throw ModelFormatException("This glTF file cannot be read: $what")

    @Suppress("UNCHECKED_CAST")
    private fun obj(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>

    private fun list(value: Any?): List<Any?> = value as? List<Any?> ?: emptyList()

    private fun number(value: Any?, what: String): Float = (value as? Double)?.toFloat() ?: fail("$what is not a number")

    private fun numbers(value: Any?, count: Int, what: String): FloatArray {
        val values = list(value)
        if (values.size != count) fail("$what has ${values.size} numbers instead of $count")
        return FloatArray(count) { number(values[it], what) }
    }

    /** [value] as an index below [limit]; [what] names the thing counted. */
    private fun index(value: Any?, limit: Int, what: String): Int {
        val number = value as? Double ?: fail("the number of a $what is missing")
        val index = number.toInt()
        if (index.toDouble() != number || index < 0 || index >= limit) fail("there is no $what ${if (index.toDouble() == number) index.toString() else number.toString()}")
        return index
    }

    private fun offset(value: Any?): Int = if (value == null) 0 else index(value, Int.MAX_VALUE, "byte offset")

    private companion object {
        const val CHUNK_JSON = 0x4E4F534A
        const val CHUNK_BINARY = 0x004E4942

        const val BYTE = 5120
        const val UNSIGNED_BYTE = 5121
        const val SHORT = 5122
        const val UNSIGNED_SHORT = 5123
        const val UNSIGNED_INT = 5125
        const val FLOAT = 5126

        const val TRIANGLES = 4
        const val TRIANGLE_STRIP = 5
        const val TRIANGLE_FAN = 6

        const val OPAQUE = 0
        const val MASK = 1
        const val BLEND = 2

        const val NEAREST = 9728
        const val REPEAT = 10497
        const val CLAMP_TO_EDGE = 33071
        const val MIRRORED_REPEAT = 33648

        // TEXCOORD_0 and TEXCOORD_1 are what files have; a few more cost nothing.
        const val MAX_SETS = 8

        // How many fours of bones a vertex may list: 32 bones are more than any figure needs.
        const val MOST_FOURS = 8

        // A picture's stored value, 0..255, as the share of light it stands for.
        val LINEAR = FloatArray(256) {
            val value = it / 255f
            if (value <= 0.04045f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)
        }

        // How bright an emission has to be for its material to show unshaded.
        const val GLOWS = 0.5f

        // From how rough and up to how metallic a surface shows no shine worth its cost.
        const val MATT = 0.45f
        const val MATT_METAL = 0.05f

        // How wide and high the pictures of a finish are at most: finer than a model of a few
        // hundred points on the screen shows, and three of them beside the one of its colour.
        const val MAX_FINISH_SIDE = 1024

        // More elements than any accessor has, and few enough that its numbers can be counted in an Int.
        const val MAX_ELEMENTS = 50_000_000

        // How many numbers may be zeros that the file has no data for: 64 MB of them, as much as
        // the frames of an animated picture may take.
        const val MAX_UNBACKED = 1L shl 24

        // How many numbers a file may give whatever its size, 128 MB, beside four for each byte it has.
        const val MAX_SHARED = 1L shl 25
        const val MAX_DEPTH = 512

        // Where a camera's view ends that has no end, in the units of its file.
        const val ENDLESS = 1e6f

        val NO_PARTS = arrayOf<ModelPart>()
        // How far (of 1) a picture may be from what its triangle's corners say before the mesh
        // carries it, and where on a triangle that is looked at, as shares of its corners.
        const val FINER = 0.04f
        val SPOTS = floatArrayOf(0.5f, 0.5f, 0f, 0f, 0.5f, 0.5f, 0.5f, 0f, 0.5f, 1f / 3f, 1f / 3f, 1f / 3f)

        // The longest side of a triangle with a picture, as a part of the mesh's size, and from
        // how many triangles on a mesh is left as it is.
        const val PIECES = 6f
        const val MOST_PIECES = 20_000

        val DEFAULT_MATERIAL = Material(1f, 1f, 1f, 1f, OPAQUE, 0.5f, twoSided = false, lit = true)

        fun int16(data: ByteArray, at: Int): Int = (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)

        fun int32(data: ByteArray, at: Int): Int =
            (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8) or
                ((data[at + 2].toInt() and 0xFF) shl 16) or ((data[at + 3].toInt() and 0xFF) shl 24)
    }
}

/** A picture's colours as `0xAARRGGBB`, alpha apart from the colours (not multiplied in), row after row from the top. */
internal class TexturePixels(val width: Int, val height: Int, val argb: IntArray) {
    /** The same halved, four pixels mixed into one, until neither side is longer than [side]. */
    fun atMost(side: Int): TexturePixels {
        var now = this
        while (now.width > side || now.height > side) {
            val from = now
            val w = max(1, from.width / 2)
            val h = max(1, from.height / 2)
            now = TexturePixels(w, h, IntArray(w * h) { i ->
                val x = i % w * 2; val y = i / w * 2
                val x1 = min(x + 1, from.width - 1); val y1 = min(y + 1, from.height - 1)
                val a = from.argb[y * from.width + x]; val b = from.argb[y * from.width + x1]
                val c = from.argb[y1 * from.width + x]; val d = from.argb[y1 * from.width + x1]
                var mixed = 0
                for (shift in 0 until 32 step 8) {
                    mixed = mixed or (((a ushr shift and 0xFF) + (b ushr shift and 0xFF) + (c ushr shift and 0xFF) + (d ushr shift and 0xFF) + 2) / 4 shl shift)
                }
                mixed
            })
        }
        return now
    }
}

/**
 * The colours of the picture file [bytes] as the platform decodes it, or `null` if it does not:
 * PNG, JPEG and WebP everywhere.
 */
internal fun decodeTexture(bytes: ByteArray): TexturePixels? {
    val image = try {
        decodeImage(bytes)
    } catch (e: Exception) {
        return null
    }
    // A model's picture is a colour sheet or a painted skin; one beyond this would take
    // hundreds of megabytes to look at, for a colour per vertex.
    if (image.width.toLong() * image.height > MAX_TEXTURE_PIXELS) return null
    return imagePixels(image)?.let { TexturePixels(image.width, image.height, it) }
}

private const val MAX_TEXTURE_PIXELS = 4096L * 4096L

/**
 * The colours of [image] as `0xAARRGGBB` with alpha apart from the colours, row after row from
 * the top, or `null` if they cannot be read back.
 */
internal expect fun imagePixels(image: Image): IntArray?

/** [rgba], the premultiplied bytes that the native desktop and the browser keep an image in, as [imagePixels] gives colours. */
internal fun pixelsOfRgbaBytes(rgba: ByteArray, count: Int): IntArray? {
    if (rgba.size < count * 4) return null
    return IntArray(count) { i ->
        val a = rgba[i * 4 + 3].toInt() and 0xFF
        var r = rgba[i * 4].toInt() and 0xFF
        var g = rgba[i * 4 + 1].toInt() and 0xFF
        var b = rgba[i * 4 + 2].toInt() and 0xFF
        if (a in 1..254) {
            r = min(255, (r * 255 + a / 2) / a)
            g = min(255, (g * 255 + a / 2) / a)
            b = min(255, (b * 255 + a / 2) / a)
        }
        (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/**
 * JSON as glTF and Lottie use it, read into maps, lists, strings, doubles, booleans and `null`.
 * kpui has no JSON library to lean on, and this much of one is small. [refuse] throws what the
 * format throws for broken JSON, given what is wrong.
 */
internal class JsonText(
    private val text: String,
    private val refuse: (String) -> Nothing = { throw ModelFormatException("This glTF file cannot be read: $it") },
) {
    private var at = 0

    fun read(): Any? {
        // A byte order mark, which some exporters put first.
        if (text.isNotEmpty() && text[0] == '\uFEFF') at = 1
        val value = value(0)
        space()
        if (at != text.length) fail("something follows the end")
        return value
    }

    private fun value(depth: Int): Any? {
        if (depth > MAX_DEPTH) fail("it is nested too deep")
        space()
        if (at >= text.length) fail("it ends early")
        return when (val c = text[at]) {
            '{' -> {
                at++
                val map = LinkedHashMap<String, Any?>()
                space()
                if (peek() == '}') { at++; return map }
                while (true) {
                    space()
                    if (peek() != '"') fail("a name is expected")
                    val key = string()
                    space()
                    if (peek() != ':') fail("a colon is expected")
                    at++
                    map[key] = value(depth + 1)
                    space()
                    when (peek()) {
                        ',' -> at++
                        '}' -> { at++; return map }
                        else -> fail("a comma or the end of an object is expected")
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                map
            }
            '[' -> {
                at++
                val list = ArrayList<Any?>()
                space()
                if (peek() == ']') { at++; return list }
                while (true) {
                    list.add(value(depth + 1))
                    space()
                    when (peek()) {
                        ',' -> at++
                        ']' -> { at++; return list }
                        else -> fail("a comma or the end of a list is expected")
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                list
            }
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> if (c == '-' || c in '0'..'9') number() else fail("unexpected '$c'")
        }
    }

    private fun peek(): Char = if (at < text.length) text[at] else '\u0000'

    private fun space() {
        while (at < text.length) {
            val c = text[at]
            if (c != ' ' && c != '\n' && c != '\r' && c != '\t') return
            at++
        }
    }

    private fun word(word: String, value: Any?): Any? {
        if (!text.startsWith(word, at)) fail("unexpected '${text[at]}'")
        at += word.length
        return value
    }

    private fun number(): Double {
        val start = at
        while (at < text.length) {
            val c = text[at]
            if (c !in '0'..'9' && c != '-' && c != '+' && c != '.' && c != 'e' && c != 'E') break
            at++
        }
        return text.substring(start, at).toDoubleOrNull() ?: fail("'${text.substring(start, at)}' is not a number")
    }

    private fun string(): String {
        at++
        val start = at
        // Most strings have nothing to undo: a piece of the text as it is.
        while (at < text.length && text[at] != '"' && text[at] != '\\') at++
        if (at < text.length && text[at] == '"') return text.substring(start, at++)
        val out = StringBuilder(text.substring(start, at))
        while (at < text.length) {
            val c = text[at++]
            if (c == '"') return out.toString()
            if (c != '\\') {
                out.append(c)
                continue
            }
            if (at >= text.length) break
            when (val escaped = text[at++]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'u' -> {
                    if (at + 4 > text.length) fail("a \\u ends early")
                    out.append((text.substring(at, at + 4).toIntOrNull(16) ?: fail("a \\u is not followed by four hex digits")).toChar())
                    at += 4
                }
                else -> out.append(escaped)
            }
        }
        fail("a string does not end")
    }

    private fun fail(what: String): Nothing = refuse("its JSON is broken near character $at: $what")

    private companion object {
        const val MAX_DEPTH = 64
    }
}

/** The colour that shows [red], [green] and [blue], given in linear light. */
internal fun shownColor(red: Float, green: Float, blue: Float): Color =
    Color((0xFF shl 24) or (channel(srgb(red)) shl 16) or (channel(srgb(green)) shl 8) or channel(srgb(blue)))

private fun srgb(linear: Float): Float = when {
    linear <= 0f -> 0f
    linear >= 1f -> 1f
    linear <= 0.0031308f -> linear * 12.92f
    else -> 1.055f * linear.pow(1f / 2.4f) - 0.055f
}

private fun channel(value: Float): Int = (value * 255f + 0.5f).toInt().coerceIn(0, 255)
