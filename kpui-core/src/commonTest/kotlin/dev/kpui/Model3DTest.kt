package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Models from glTF files (K17): the container and its buffers, meshes and their colours, the
 * node tree, animations, skins and morph targets, and how a pose is drawn. The files are
 * written here, number by number, so that each test says what it reads.
 */
class Model3DTest {
    /** Writes a glTF file: accessors go in one by one, the rest of the JSON as text. */
    private class File {
        private var data = ByteArray(0)
        private val views = ArrayList<String>()
        private val accessors = ArrayList<String>()

        private fun view(bytes: ByteArray): Int {
            // Views start on multiples of four, as floats must.
            val start = (data.size + 3) and 3.inv()
            data = data.copyOf(start) + bytes
            views.add("""{"buffer":0,"byteOffset":$start,"byteLength":${bytes.size}}""")
            return views.size - 1
        }

        /** An accessor of floats of [type]; returns its index. */
        fun floats(type: String, vararg values: Float): Int {
            val bytes = ByteArray(values.size * 4)
            for ((i, value) in values.withIndex()) {
                val bits = value.toRawBits()
                for (k in 0 until 4) bytes[i * 4 + k] = (bits ushr (8 * k)).toByte()
            }
            accessors.add("""{"bufferView":${view(bytes)},"componentType":5126,"count":${values.size / width(type)},"type":"$type"}""")
            return accessors.size - 1
        }

        /** An accessor of whole numbers of [component] (5121 bytes, 5123 shorts, 5125 ints). */
        fun ints(component: Int, type: String, vararg values: Int, normalized: Boolean = false): Int {
            val size = when (component) { 5120, 5121 -> 1; 5122, 5123 -> 2; else -> 4 }
            val bytes = ByteArray(values.size * size)
            for ((i, value) in values.withIndex()) for (k in 0 until size) bytes[i * size + k] = (value ushr (8 * k)).toByte()
            accessors.add(
                """{"bufferView":${view(bytes)},"componentType":$component,"count":${values.size / width(type)},"type":"$type","normalized":$normalized}""",
            )
            return accessors.size - 1
        }

        /** An accessor written out by hand, for the odd ones. */
        fun accessor(json: String): Int {
            accessors.add(json)
            return accessors.size - 1
        }

        fun bytes(bytes: ByteArray): Int = view(bytes)

        val binary: ByteArray get() = data

        fun json(rest: String, buffer: String = """{"byteLength":${data.size}}"""): String =
            """{"asset":{"version":"2.0"},"buffers":[$buffer],"bufferViews":[${views.joinToString(",")}],""" +
                """"accessors":[${accessors.joinToString(",")}],$rest}"""

        /** The file as a .glb. */
        fun glb(rest: String): ByteArray {
            var json = json(rest).encodeToByteArray()
            while (json.size % 4 != 0) json += ' '.code.toByte()
            val bin = data.copyOf((data.size + 3) and 3.inv())
            val out = ArrayList<Byte>()
            fun int(value: Int) { for (k in 0 until 4) out.add((value ushr (8 * k)).toByte()) }
            int(0x46546C67); int(2); int(12 + 8 + json.size + 8 + bin.size)
            int(json.size); int(0x4E4F534A); out.addAll(json.asList())
            int(bin.size); int(0x004E4942); out.addAll(bin.asList())
            return out.toByteArray()
        }

        private fun width(type: String) = when (type) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; else -> 16 }
    }

    // A triangle in the plane z = 0, facing +z, with corners at the origin, (1, 0, 0) and (0, 1, 0).
    private fun File.triangle(): String {
        val positions = floats("VEC3", 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        val normals = floats("VEC3", 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
        return """"POSITION":$positions,"NORMAL":$normals"""
    }

    private fun assertNear(expected: Float, actual: Float, what: String = "", tolerance: Float = 0.001f) {
        assertTrue(abs(expected - actual) <= tolerance, "$what: expected $expected, got $actual")
    }

    private fun assertPoint(x: Float, y: Float, z: Float, actual: Point3D, what: String = "") {
        assertTrue(abs(x - actual.x) <= 0.001f && abs(y - actual.y) <= 0.001f && abs(z - actual.z) <= 0.001f, "$what: expected ($x, $y, $z), got $actual")
    }

    /** Where the origin of the node called [name] is in [pose]. */
    private fun ModelPose.origin(name: String): Point3D {
        val place = Transform3D()
        assertTrue(nodeTransform(name, place), "a node called $name")
        return place.apply(Point3D.Origin)
    }

    // -----------------------------------------------------------------------------------------
    // The file
    // -----------------------------------------------------------------------------------------

    @Test
    fun aBinaryFileBecomesAModel() {
        val file = File()
        val attributes = file.triangle()
        val model = Model3D.gltf(
            file.glb(
                """"scene":0,"scenes":[{"name":"Yard","nodes":[0]}],"nodes":[{"name":"Sail","mesh":0,"translation":[0,2,0]}],""" +
                    """"meshes":[{"primitives":[{"attributes":{$attributes},"material":0}]}],""" +
                    """"materials":[{"pbrMetallicRoughness":{"baseColorFactor":[1,0.5,0,1]}}]""",
            ),
        )
        assertEquals("Yard", model.name)
        assertEquals(listOf("Sail"), model.nodeNames)
        assertEquals(1, model.triangleCount)
        assertPoint(0f, 2f, 0f, model.min, "the smallest corner, where the node puts the mesh")
        assertPoint(1f, 3f, 0f, model.max)
        val mesh = model.pose().mesh(0, 0)
        assertEquals(3, mesh.vertexCount)
        assertPoint(1f, 0f, 0f, mesh.position(1))
        assertPoint(0f, 0f, 1f, mesh.normal(1))
        // glTF's colours are in linear light: half the light is 188 of 255 on a screen.
        assertEquals(rgb(0xFFBC00), mesh.color(0))
    }

    @Test
    fun aTextFileTakesItsBuffersFromItselfOrFromBeside() {
        val file = File()
        val attributes = file.triangle()
        val rest = """"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes}}]}]"""
        val inside = file.json(rest, """{"byteLength":${file.binary.size},"uri":"data:application/octet-stream;base64,${Base64.encode(file.binary)}"}""")
        assertEquals(1, Model3D.gltf(inside.encodeToByteArray()).triangleCount)

        val beside = file.json(rest, """{"byteLength":${file.binary.size},"uri":"my%20sail.bin"}""").encodeToByteArray()
        var asked: String? = null
        val model = Model3D.gltf(beside) { uri -> asked = uri; file.binary }
        assertEquals("my sail.bin", asked, "the file's name, as a name and not as a URI")
        assertEquals(1, model.triangleCount)
        val error = assertFailsWith<ModelFormatException> { Model3D.gltf(beside) }
        assertTrue("my%20sail.bin" in error.message!! && "resource" in error.message!!, error.message)
    }

    @Test
    fun whatIsNotGltfIsRefusedInWords() {
        fun refused(bytes: ByteArray, vararg words: String) {
            val error = assertFailsWith<ModelFormatException> { Model3D.gltf(bytes) }
            for (word in words) assertTrue(word in error.message!!, "\"$word\" in: ${error.message}")
        }
        refused("solid cube".encodeToByteArray(), "JSON")
        refused(ByteArray(0), "JSON")
        refused("""{"asset":{"version":"1.0"}}""".encodeToByteArray(), "glTF 1.0")
        refused("""{"asset":{"version":"2.0"},"extensionsRequired":["KHR_draco_mesh_compression"]}""".encodeToByteArray(), "Draco")
        refused("""{"asset":{"version":"2.0"},"extensionsRequired":["EXT_meshopt_compression"]}""".encodeToByteArray(), "meshopt")
        // A binary file cut off, and one whose chunk claims more than there is.
        val file = File()
        val attributes = file.triangle()
        val whole = file.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes}}]}]""")
        refused(whole.copyOf(16), "header")
        refused(whole.copyOf(whole.size - 40), "past")
        // An accessor that reaches past its data, and an index past the vertices.
        val short = File()
        val positions = short.floats("VEC3", 0f, 0f, 0f, 1f, 0f, 0f)
        refused(
            short.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":$positions}}]}]""")
                .let { it.decodeToString().replace(""""count":2""", """"count":9""").encodeToByteArray() },
            "past",
        )
        val wild = File()
        val corners = wild.triangle()
        val indices = wild.ints(5123, "SCALAR", 0, 1, 7)
        refused(wild.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$corners},"indices":$indices}]}]"""), "vertex 7")
        // Nodes that hang on each other.
        refused("""{"asset":{"version":"2.0"},"nodes":[{"children":[1]},{"children":[0]}]}""".encodeToByteArray(), "ring")
    }

    @Test
    fun jsonIsReadAsItIsWritten() {
        val value = JsonText(""" {"a": [1, -2.5e2, true, false, null], "b": {"c": "x\"y\\z\n\u00e9"}, "d": []} """).read() as Map<*, *>
        assertEquals(listOf(1.0, -250.0, true, false, null), value["a"])
        assertEquals("x\"y\\z\né", (value["b"] as Map<*, *>)["c"])
        assertEquals(emptyList<Any?>(), value["d"])
        for (broken in listOf("{", "[1,]", "{\"a\" 1}", "\"open", "tru", "{} x", "[" .repeat(100))) {
            assertFailsWith<ModelFormatException>(broken) { JsonText(broken).read() }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Meshes
    // -----------------------------------------------------------------------------------------

    @Test
    fun verticesTakeTheirColourFromTheMaterialTimesTheirOwn() {
        val file = File()
        val attributes = file.triangle()
        val colors = file.ints(5121, "VEC4", 255, 0, 0, 255, 0, 255, 0, 128, 255, 255, 255, 0, normalized = true)
        fun mesh(material: String) = Model3D.gltf(
            file.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes,"COLOR_0":$colors},"material":0}]}],"materials":[$material]"""),
        ).pose().mesh(0, 0)

        val opaque = mesh("""{"pbrMetallicRoughness":{"baseColorFactor":[1,1,0,0.5]}}""")
        assertEquals(Color(0xFFFF0000.toInt()), opaque.color(0), "red of the vertex, the material takes no red away")
        assertEquals(Color(0xFFFFFF00.toInt()), opaque.color(2), "white times yellow; opaque whatever the alphas say")
        val blended = mesh("""{"alphaMode":"BLEND","pbrMetallicRoughness":{"baseColorFactor":[1,1,1,0.5]}}""")
        assertEquals(128, blended.color(0).alpha)
        assertEquals(64, blended.color(1).alpha)
        val masked = mesh("""{"alphaMode":"MASK","alphaCutoff":0.4}""")
        assertEquals(listOf(255, 255, 0), (0 until 3).map { masked.color(it).alpha })
    }

    @Test
    fun whatGlowsOrIsUnlitShowsItsOwnColour() {
        val file = File()
        val attributes = file.triangle()
        fun model(material: String) = Model3D.gltf(
            file.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes},"material":0}]}],"materials":[$material]"""),
        )
        assertTrue(model("{}").nodes[0].parts[0].lit)
        assertFalse(model("""{"extensions":{"KHR_materials_unlit":{}}}""").nodes[0].parts[0].lit)
        val lamp = model("""{"pbrMetallicRoughness":{"baseColorFactor":[0,0,0,1]},"emissiveFactor":[1,1,0]}""")
        assertFalse(lamp.nodes[0].parts[0].lit)
        assertEquals(rgb(0xFFFF00), lamp.pose().mesh(0, 0).color(0))
        assertTrue(model("""{"emissiveFactor":[0.1,0.1,0.1]}""").nodes[0].parts[0].lit, "a faint glow is left out")
    }

    @Test
    fun aMeshWithoutNormalsIsFlat() {
        val file = File()
        // Two triangles that share an edge and stand at a right angle to each other.
        val positions = file.floats("VEC3", 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, -1f)
        val indices = file.ints(5121, "SCALAR", 0, 1, 2, 0, 2, 3)
        val mesh = Model3D.gltf(
            file.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":$positions},"indices":$indices}]}]"""),
        ).pose().mesh(0, 0)
        assertEquals(6, mesh.vertexCount, "each triangle has corners of its own")
        for (corner in 0 until 3) assertPoint(0f, 0f, 1f, mesh.normal(mesh.corner(0, corner)))
        for (corner in 0 until 3) assertPoint(-1f, 0f, 0f, mesh.normal(mesh.corner(1, corner)))
    }

    @Test
    fun stripsAndFansBecomeTriangles() {
        val file = File()
        val positions = file.floats("VEC3", 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 1f, 1f, 0f)
        val normals = file.floats("VEC3", 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
        fun corners(mode: Int): List<Int> {
            val mesh = Model3D.gltf(
                file.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":$positions,"NORMAL":$normals},"mode":$mode}]}]"""),
            ).pose().mesh(0, 0)
            return (0 until mesh.triangleCount).flatMap { t -> (0 until 3).map { mesh.corner(t, it) } }
        }
        assertEquals(listOf(0, 1, 2), corners(4), "plain triangles; a corner left over is dropped")
        assertEquals(listOf(0, 1, 2, 1, 3, 2), corners(5), "a strip turns every second one round")
        assertEquals(listOf(1, 2, 0, 2, 3, 0), corners(6), "a fan about the first vertex")
        // Points and lines are not meshes.
        assertEquals(0, Model3D.gltf(file.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":$positions},"mode":1}]}]""")).triangleCount)
    }

    @Test
    fun packedAndSparseNumbersAreRead() {
        val file = File()
        // Positions as shorts, a tenth of a unit each by the node's scale, and normals as bytes.
        val positions = file.ints(5122, "VEC3", 0, 0, 0, 10, 0, 0, 0, -10, 0)
        val normals = file.ints(5120, "VEC3", 0, 0, 127, 0, 0, 127, 0, 0, 127, normalized = true)
        val packed = Model3D.gltf(file.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":$positions,"NORMAL":$normals}}]}]""")).pose().mesh(0, 0)
        assertPoint(0f, -10f, 0f, packed.position(2))
        assertPoint(0f, 0f, 1f, packed.normal(0))

        // Three vertices at the origin, of which a sparse part moves the second and the third.
        val sparse = File()
        val places = sparse.bytes(byteArrayOf(1, 2))
        val values = sparse.bytes(File().also { it.floats("VEC3", 1f, 0f, 0f, 0f, 1f, 0f) }.binary)
        val moved = sparse.accessor(
            """{"componentType":5126,"count":3,"type":"VEC3","sparse":{"count":2,"indices":{"bufferView":$places,"componentType":5121},"values":{"bufferView":$values}}}""",
        )
        val mesh = Model3D.gltf(sparse.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":$moved}}]}]""")).pose().mesh(0, 0)
        assertPoint(0f, 0f, 0f, mesh.position(0))
        assertPoint(1f, 0f, 0f, mesh.position(1))
        assertPoint(0f, 1f, 0f, mesh.position(2))
    }

    @Test
    fun aFileThatAsksForMoreThanItHasDataForIsRefused() {
        fun refused(json: String) {
            val message = assertFailsWith<ModelFormatException> { Model3D.gltf(json.encodeToByteArray()) }.message!!
            assertTrue("more memory than the file has data for" in message, message)
        }
        fun zeros(count: Int, type: String = "VEC3") = """{"componentType":5126,"count":$count,"type":"$type"}"""
        fun file(accessors: String, primitive: String, more: String = "") =
            """{"asset":{"version":"2.0"},"accessors":[$accessors],"meshes":[{"primitives":[$primitive]}]$more}"""
        // An accessor without a buffer view is all zeros, and nothing says how many are meant: 72 MB here.
        refused(file(zeros(6_000_000), """{"attributes":{"POSITION":0}}"""))
        refused(file(zeros(49_999_999), """{"attributes":{"POSITION":0}}"""))
        // Neither do many small ones together: 100,000 vertices are few, two hundred times they are not.
        val few = zeros(100_000)
        refused(file(few, """{"attributes":{"POSITION":0,"NORMAL":0},"targets":[${List(200) { "{\"POSITION\":0}" }.joinToString(",")}]}"""))
        refused(file(few, """{"attributes":{"POSITION":0,"NORMAL":0},"targets":[${List(200) { "{}" }.joinToString(",")}]}"""))
        refused(file(few, List(200) { """{"attributes":{"POSITION":0,"NORMAL":0}}""" }.joinToString(",")))
        refused(file(few, """{"attributes":{"POSITION":0,"NORMAL":0}}""", ""","nodes":[{}],"animations":[{"channels":[${
            List(200) { """{"sampler":0,"target":{"node":0,"path":"translation"}}""" }.joinToString(",")
        }],"samplers":[{"input":1,"output":0}]}]""").replace(few, few + "," + zeros(100_000, "SCALAR")))
        // A few of them are a model like any other.
        val model = Model3D.gltf(file(zeros(300), """{"attributes":{"POSITION":0,"NORMAL":0},"targets":[{},{"POSITION":0}]}""", ""","nodes":[{"mesh":0}]""").encodeToByteArray())
        assertEquals(100, model.triangleCount)
    }

    @Test
    fun partsThatShareTheirDataAreCountedAgainstIt() {
        // One accessor of real data that many morph targets name: 30,000 vertices, 360 kB.
        val file = File()
        val positions = file.floats("VEC3", *FloatArray(90_000))
        fun sharing(targets: Int) = file.json(
            """"meshes":[{"primitives":[{"attributes":{"POSITION":$positions,"NORMAL":$positions},"targets":[${List(targets) { "{\"POSITION\":$positions}" }.joinToString(",")}]}]}]""",
            """{"uri":"data:application/octet-stream;base64,${Base64.encode(file.binary)}","byteLength":${file.binary.size}}""",
        ).encodeToByteArray()
        Model3D.gltf(sharing(20))
        val message = assertFailsWith<ModelFormatException> { Model3D.gltf(sharing(500)) }.message!!
        assertTrue("more memory than the file has data for" in message, message)
    }

    @Test
    fun aChunkThatSaysItIsLargerThanTheFileIsRefused() {
        val file = File()
        val whole = file.glb(""""meshes":[{"primitives":[{"attributes":{${file.triangle()}}}]}]""")
        for (i in 0 until 4) whole[12 + i] = (0x7FFFFFF0 ushr (8 * i)).toByte()
        val message = assertFailsWith<ModelFormatException> { Model3D.gltf(whole) }.message!!
        assertTrue("a chunk of it reaches past its end" in message, message)
    }

    @Test
    fun aSheetWithTwoSidesGetsBacksAndAClosedShapeNone() {
        val file = File()
        val attributes = file.triangle()
        val sheet = Model3D.gltf(
            file.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes},"material":0}]}],"materials":[{"doubleSided":true}]"""),
        ).pose().mesh(0, 0)
        assertEquals(2, sheet.triangleCount)
        assertPoint(0f, 0f, -1f, sheet.normal(sheet.corner(1, 0)), "the back faces the other way")
        assertEquals(listOf(3, 5, 4), (0 until 3).map { sheet.corner(1, it) }, "and goes round the other way")

        // A tetrahedron: closed, so nobody sees its inside.
        val solid = File()
        val positions = solid.floats("VEC3", 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val indices = solid.ints(5121, "SCALAR", 0, 2, 1, 0, 1, 3, 0, 3, 2, 1, 2, 3)
        val closed = Model3D.gltf(
            solid.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":$positions},"indices":$indices,"material":0}]}],"materials":[{"doubleSided":true}]"""),
        )
        assertEquals(4, closed.triangleCount)
    }

    // -----------------------------------------------------------------------------------------
    // Nodes and animations
    // -----------------------------------------------------------------------------------------

    @Test
    fun nodesStandOnTheirParentsInWhateverOrderTheFileHasThem() {
        // The child comes first in the file; its parent turns it a quarter about z and is a matrix.
        val half = sqrt(0.5f)
        val model = Model3D.gltf(
            """{"asset":{"version":"2.0"},"scenes":[{"nodes":[2]}],"nodes":[
                {"name":"hand","translation":[1,0,0]},
                {"name":"arm","children":[0],"rotation":[0,0,$half,$half],"translation":[0,1,0],"scale":[2,2,2]},
                {"name":"body","children":[1],"matrix":[1,0,0,0, 0,1,0,0, 0,0,1,0, 5,0,0,1]},
                {"name":"spare"}
            ]}""".encodeToByteArray(),
        )
        assertEquals(listOf("body", "arm", "hand", "spare"), model.nodeNames, "parents first")
        val pose = model.pose()
        assertPoint(5f, 1f, 0f, pose.origin("arm"))
        assertPoint(5f, 3f, 0f, pose.origin("hand"), "one to the arm's right is two up, turned and scaled")
        assertFalse(pose.nodeTransform("nose", Transform3D()))
        assertFalse(model.nodes[3].drawn, "a node outside the scene is not drawn")
    }

    @Test
    fun aPoseTellsItsRoomAndAnimationsWhatTheyShare() {
        val file = File()
        val attributes = file.triangle()
        val times = file.floats("SCALAR", 0f, 1f)
        val places = file.floats("VEC3", 0f, 0f, 0f, 3f, 0f, 5f)
        fun animation(name: String, node: Int) =
            """{"name":"$name","channels":[{"sampler":0,"target":{"node":$node,"path":"translation"}}],"samplers":[{"input":$times,"output":$places}]}"""
        val model = Model3D.gltf(
            file.glb(
                """"nodes":[{"mesh":0},{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes}}]}],"animations":[""" +
                    animation("walk", 0) + "," + animation("run", 0) + "," + animation("door", 1) + "]",
            ),
        )
        val pose = model.pose()
        val box = FloatArray(6)
        assertTrue(pose.bounds(box))
        assertEquals(listOf(model.min.x, model.min.y, model.min.z, model.max.x, model.max.y, model.max.z), box.toList())
        // One of the two triangles moves and the other stays: the room of both.
        assertTrue(pose.animate(model.animation("walk")!!, 1f, loop = false).bounds(box))
        assertEquals(listOf(model.min.x, model.min.y, model.min.z, model.max.x + 3f, model.max.y, model.max.z + 5f), box.toList())
        assertFailsWith<IllegalArgumentException> { pose.bounds(FloatArray(3)) }

        val (walk, run, door) = model.animations
        assertTrue(walk.sharesNodesWith(run))
        assertFalse(walk.sharesNodesWith(door))
        assertFalse(door.sharesNodesWith(run))
    }

    // A node "box" whose animations move it: "slide" straight, "jump" in steps, "glide" on a
    // spline, and "turn" a quarter about z.
    private fun moving(): Model3D {
        val file = File()
        val times = file.floats("SCALAR", 0f, 1f, 2f)
        val places = file.floats("VEC3", 0f, 0f, 0f, 2f, 0f, 0f, 2f, 4f, 0f)
        // A spline's keys come with a tangent before and after each; flat ones here.
        val spline = file.floats("VEC3", 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 2f, 4f, 0f, 0f, 0f, 0f)
        val half = sqrt(0.5f)
        val ends = file.floats("SCALAR", 0f, 2f)
        val turns = file.floats("VEC4", 0f, 0f, 0f, 1f, 0f, 0f, half, half)
        fun animation(name: String, input: Int, output: Int, path: String, how: String) =
            """{"name":"$name","channels":[{"sampler":0,"target":{"node":0,"path":"$path"}}],"samplers":[{"input":$input,"output":$output,"interpolation":"$how"}]}"""
        return Model3D.gltf(
            file.glb(
                """"nodes":[{"name":"box","translation":[0,0,9]}],"animations":[""" +
                    animation("slide", times, places, "translation", "LINEAR") + "," +
                    animation("jump", times, places, "translation", "STEP") + "," +
                    animation("glide", times, spline, "translation", "CUBICSPLINE") + "," +
                    animation("turn", ends, turns, "rotation", "LINEAR") + "]",
            ),
        )
    }

    @Test
    fun anAnimationMovesItsNodesBetweenItsKeys() {
        val model = moving()
        assertEquals(listOf("slide", "jump", "glide", "turn"), model.animations.map { it.name })
        assertEquals(2f, model.animation("slide")!!.duration)
        assertNull(model.animation("fly"))
        val pose = model.pose()
        assertPoint(0f, 0f, 9f, pose.origin("box"), "at rest, where the file has it")

        val slide = model.animation("slide")!!
        assertPoint(1f, 0f, 0f, pose.animate(slide, 0.5f).origin("box"))
        assertPoint(2f, 2f, 0f, pose.animate(slide, 1.5f).origin("box"))
        assertPoint(1f, 0f, 0f, pose.animate(slide, 2.5f).origin("box"), "it starts again at its end")
        assertPoint(2f, 2f, 0f, pose.animate(slide, -0.5f).origin("box"), "and before its start it is near its end")
        assertPoint(2f, 4f, 0f, pose.animate(slide, 2.5f, loop = false).origin("box"), "or stops there")
        assertPoint(0f, 0f, 0f, pose.animate(slide, -1f, loop = false).origin("box"))

        val jump = model.animation("jump")!!
        assertPoint(0f, 0f, 0f, pose.animate(jump, 0.99f).origin("box"))
        assertPoint(2f, 0f, 0f, pose.animate(jump, 1f).origin("box"))

        val glide = model.animation("glide")!!
        assertPoint(1f, 0f, 0f, pose.animate(glide, 0.5f).origin("box"))
        assertPoint(0.3125f, 0f, 0f, pose.animate(glide, 0.25f).origin("box"), "slow away from a key with a flat tangent")

        pose.rest()
        assertPoint(0f, 0f, 9f, pose.origin("box"))
    }

    @Test
    fun rotationsGoTheShortWayAtAnEvenSpeed() {
        val model = moving()
        val pose = model.pose()
        val place = Transform3D()
        pose.animate(model.animation("turn")!!, 1f)
        assertTrue(pose.nodeTransform("box", place))
        // Half of a quarter turn about z: x goes to the diagonal.
        val x = place.apply(Point3D(1f, 0f, 0f)) - place.apply(Point3D.Origin)
        assertPoint(sqrt(0.5f), sqrt(0.5f), 0f, x)
    }

    @Test
    fun aWeightGoesPartOfTheWayAndMixesAnimations() {
        val model = moving()
        val pose = model.pose()
        val slide = model.animation("slide")!!
        // Half of the way from rest (z = 9) to the slide's place at one second.
        assertPoint(1f, 0f, 4.5f, pose.rest().animate(slide, 1f, weight = 0.5f).origin("box"))
        assertPoint(0f, 0f, 9f, pose.rest().animate(slide, 1f, weight = 0f).origin("box"))
        // An animation of another model is refused.
        assertFailsWith<IllegalArgumentException> { moving().pose().animate(slide, 0f) }
    }

    // -----------------------------------------------------------------------------------------
    // Skins and morph targets
    // -----------------------------------------------------------------------------------------

    // A sheet from y = 0 to y = 2 with two bones: "low" at the origin and "high" one up on it.
    // The bottom vertices hang on low, the top ones on high, the middle ones on both.
    private fun bending(): Model3D = Model3D.gltf(bendingFile())

    private fun bendingFile(): ByteArray {
        val file = File()
        val positions = file.floats("VEC3", 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 1f, 1f, 0f, 0f, 2f, 0f, 1f, 2f, 0f)
        val normals = file.floats("VEC3", 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
        val joints = file.ints(5121, "VEC4", 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0)
        // Not adding up to 1 in the middle: the reader sees to that.
        val weights = file.floats("VEC4", 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 2f, 2f, 0f, 0f, 2f, 2f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f)
        val indices = file.ints(5123, "SCALAR", 0, 1, 3, 0, 3, 2, 2, 3, 5, 2, 5, 4)
        val bind = file.floats("MAT4", 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, -1f, 0f, 1f)
        val times = file.floats("SCALAR", 0f, 1f)
        val half = sqrt(0.5f)
        val turns = file.floats("VEC4", 0f, 0f, 0f, 1f, 0f, 0f, half, half)
        return file.glb(
            """"scenes":[{"nodes":[0,2]}],"nodes":[{"name":"low","children":[1]},{"name":"high","translation":[0,1,0]},""" +
                // The mesh's own node is somewhere else, which a skin takes no notice of.
                """{"name":"sheet","mesh":0,"skin":0,"translation":[40,0,0]}],""" +
                """"meshes":[{"primitives":[{"attributes":{"POSITION":$positions,"NORMAL":$normals,"JOINTS_0":$joints,"WEIGHTS_0":$weights},"indices":$indices}]}],""" +
                """"skins":[{"joints":[0,1],"inverseBindMatrices":$bind}],""" +
                """"animations":[{"name":"bend","channels":[{"sampler":0,"target":{"node":1,"path":"rotation"}}],"samplers":[{"input":$times,"output":$turns}]}]""",
        )
    }

    @Test
    fun bonesBendTheMeshTheyHold() {
        val model = bending()
        val pose = model.pose()
        val sheet = model.nodeNames.indexOf("sheet")
        var mesh = pose.mesh(sheet, 0)
        assertPoint(1f, 2f, 0f, mesh.position(5), "at rest, as it was bound")
        assertPoint(0f, 0f, 0f, model.min)
        assertPoint(1f, 2f, 0f, model.max, "where its bones put it, not its node")

        // The upper bone turns a quarter about z, at (0, 1, 0).
        pose.animate(model.animation("bend")!!, 1f, loop = false)
        mesh = pose.mesh(sheet, 0)
        assertPoint(1f, 0f, 0f, mesh.position(1), "what the lower bone holds stays")
        assertPoint(-1f, 2f, 0f, mesh.position(5), "what the upper bone holds turns with it")
        assertPoint(-1f, 1f, 0f, mesh.position(4))
        assertPoint(0.5f, 1.5f, 0f, mesh.position(3), "between the two, half of each")
        assertPoint(0f, 0f, 1f, mesh.normal(5), "a turn about z leaves a normal along z alone")
        // The model itself is as it was: a second pose is at rest.
        assertPoint(1f, 2f, 0f, model.pose().mesh(sheet, 0).position(5))
    }

    /** A face or a hand hangs on more bones than fit into one list of four. */
    @Test
    fun aVertexHangsOnMoreThanFourBones() {
        val file = File()
        val attributes = file.triangle()
        // All six hold the first vertex alike, the sixth alone the second, and the third by a third.
        val first = file.ints(5121, "VEC4", 0, 1, 2, 3, 0, 0, 0, 0, 2, 0, 0, 0)
        val second = file.ints(5121, "VEC4", 4, 5, 0, 0, 0, 5, 0, 0, 0, 0, 5, 0)
        val byFirst = file.floats("VEC4", 1f, 1f, 1f, 1f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f)
        val bySecond = file.floats("VEC4", 1f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f)
        fun model(more: String): Model3D = Model3D.gltf(
            file.glb(
                // Bound at the origin, each bone now stands as far along x as its number says.
                """"nodes":[${(0..5).joinToString(",") { """{"translation":[$it,0,0]}""" }},{"name":"skin","mesh":0,"skin":0}],""" +
                    """"meshes":[{"primitives":[{"attributes":{$attributes,"JOINTS_0":$first,"WEIGHTS_0":$byFirst$more}}]}],""" +
                    """"skins":[{"joints":[0,1,2,3,4,5]}]""",
            ),
        )
        val model = model(""","JOINTS_1":$second,"WEIGHTS_1":$bySecond""")
        val still = model("")
        val skin = model.nodeNames.indexOf("skin")
        val mesh = model.pose().mesh(skin, 0)
        val flat = still.pose().mesh(skin, 0)
        assertNear(2.5f, mesh.position(0).x, "the middle of all six")
        assertNear(1f + 5f, mesh.position(1).x, "the sixth alone, from the second list")
        assertNear((2f * 2f + 5f) / 3f, mesh.position(2).x, "two thirds and one third")
        assertNear(1.5f, flat.position(0).x, "without the second list the middle of four")
        // A second list that says nothing of its weights is as good as none.
        assertNear(1.5f, model(""","JOINTS_1":$second""").pose().mesh(skin, 0).position(0).x)
    }

    @Test
    fun morphTargetsMoveVerticesByTheirWeights() {
        val file = File()
        val attributes = file.triangle()
        val up = file.floats("VEC3", 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
        val wide = file.floats("VEC3", 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f, 0f)
        val times = file.floats("SCALAR", 0f, 1f)
        val weights = file.floats("SCALAR", 0f, 0f, 1f, 0.5f)
        val model = Model3D.gltf(
            file.glb(
                """"nodes":[{"name":"face","mesh":0}],""" +
                    """"meshes":[{"weights":[0.5,0],"primitives":[{"attributes":{$attributes},"targets":[{"POSITION":$up},{"POSITION":$wide}]}]}],""" +
                    """"animations":[{"name":"smile","channels":[{"sampler":0,"target":{"node":0,"path":"weights"}}],"samplers":[{"input":$times,"output":$weights}]}]""",
            ),
        )
        val pose = model.pose()
        assertPoint(1f, 0f, 0.5f, pose.mesh(0, 0).position(1), "at rest, half of the first target")
        pose.animate(model.animation("smile")!!, 1f, loop = false)
        assertPoint(2f, 0f, 1f, pose.mesh(0, 0).position(1), "all of the first and half of the second")
        pose.animate(model.animation("smile")!!, 0.5f)
        assertPoint(1.5f, 0f, 0.5f, pose.mesh(0, 0).position(1))
    }

    @Test
    fun aDamagedFileIsRefusedOrReadAndNothingElse() {
        // A file comes from an artist, a download or a folder. This one, with a skin and an
        // animation, is damaged in thousands of ways: bytes anywhere, digits and signs of its
        // JSON, its end cut off. Whatever is not refused in words must be a model that can be
        // posed; any other exception fails the test.
        val whole = bendingFile()
        val json = 20 + ((whole[12].toInt() and 0xFF) or ((whole[13].toInt() and 0xFF) shl 8))
        val random = kotlin.random.Random(17)
        var refused = 0
        var read = 0
        repeat(3000) { round ->
            val copy = whole.copyOf()
            when (round % 4) {
                0 -> repeat(1 + random.nextInt(4)) { copy[random.nextInt(copy.size)] = random.nextInt(256).toByte() }
                1 -> repeat(1 + random.nextInt(3)) {
                    var at = random.nextInt(json)
                    while (copy[at].toInt().toChar() !in '0'..'9') at = random.nextInt(json)
                    copy[at] = ('0' + random.nextInt(10)).code.toByte()
                }
                2 -> copy[random.nextInt(json)] = "{}[],:\"-e.9"[random.nextInt(11)].code.toByte()
                else -> {}
            }
            val damaged = if (round % 4 == 3) copy.copyOf(random.nextInt(copy.size)) else copy
            try {
                val model = Model3D.gltf(damaged)
                val pose = model.pose()
                for (animation in model.animations) pose.rest().animate(animation, animation.duration * 0.37f)
                for (node in model.nodeNames.indices) pose.nodeTransform(model.nodeNames[node], Transform3D())
                model.min
                read++
            } catch (e: ModelFormatException) {
                refused++
            }
        }
        assertTrue(refused > 1000 && read > 100, "$refused refused, $read read")
    }

    // -----------------------------------------------------------------------------------------
    // Pictures
    // -----------------------------------------------------------------------------------------

    // A picture as these tests write it, so that they run where no PNG is decoded: its width,
    // its height, then four bytes a pixel, alpha first.
    private fun picture(width: Int, vararg argb: Long): ByteArray {
        val bytes = ByteArray(2 + argb.size * 4)
        bytes[0] = width.toByte()
        bytes[1] = (argb.size / width).toByte()
        for ((i, pixel) in argb.withIndex()) for (k in 0 until 4) bytes[2 + i * 4 + k] = (pixel ushr (24 - 8 * k)).toByte()
        return bytes
    }

    private var decoded = 0

    private fun decode(bytes: ByteArray): TexturePixels? {
        decoded++
        if (bytes.size < 2) return null
        val width = bytes[0].toInt()
        val height = bytes[1].toInt()
        if (width <= 0 || height <= 0 || bytes.size != 2 + width * height * 4) return null
        return TexturePixels(width, height, IntArray(width * height) { i ->
            var pixel = 0
            for (k in 0 until 4) pixel = (pixel shl 8) or (bytes[2 + i * 4 + k].toInt() and 0xFF)
            pixel
        })
    }

    // Four fields: red and green above, blue and nothing below.
    private val fields = picture(2, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0x00FFFFFF)

    /**
     * The colours of a triangle whose corners point at ([uvs], two numbers each) in [fields],
     * with what a material and a sampler say; [more] is further attributes.
     */
    private fun painted(
        vararg uvs: Float,
        material: String = "",
        texture: String = "",
        sampler: String = """{"magFilter":9728}""",
        more: File.() -> String = { "" },
    ): List<Int> {
        val file = File()
        val attributes = file.triangle()
        val places = file.floats("VEC2", *uvs)
        val extra = file.more()
        val image = file.bytes(fields)
        val model = Model3D.gltf(
            file.glb(
                """"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes,"TEXCOORD_0":$places$extra},"material":0}]}],""" +
                    """"materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0$texture}}$material}],""" +
                    """"textures":[{"source":0,"sampler":0}],"samplers":[$sampler],"images":[{"bufferView":$image,"mimeType":"image/png"}]""",
            ),
            null, ::decode,
        )
        val mesh = model.pose().mesh(0, 0)
        return (0 until 3).map { mesh.color(it).argb }
    }

    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val blue = 0xFF0000FF.toInt()

    @Test
    fun aVertexTakesItsColourFromThePictureWhereItPoints() {
        // The picture's first row is its top: v counts downwards.
        assertEquals(listOf(red, green, blue), painted(0.25f, 0.25f, 0.75f, 0.25f, 0.25f, 0.75f))
        // Times the material's colour, and times the vertex's own.
        assertEquals(
            listOf(red, green, 0xFF000000.toInt()),
            painted(0.25f, 0.25f, 0.75f, 0.25f, 0.25f, 0.75f, texture = """},"baseColorFactor":[1,1,0,1],"x":{"y":0"""),
        )
        assertEquals(
            listOf(red, 0xFF000000.toInt(), blue),
            painted(0.25f, 0.25f, 0.75f, 0.25f, 0.25f, 0.75f) {
                ""","COLOR_0":${ints(5121, "VEC3", 255, 0, 255, 255, 0, 255, 255, 0, 255, normalized = true)}"""
            },
        )
    }

    @Test
    fun betweenPixelsAPictureIsMixedUnlessItsSamplerSaysNearest() {
        // On the line between red and green, half of each, in light and not in stored values.
        val mixed = painted(0.5f, 0.25f, 0.5f, 0.25f, 0.25f, 0.25f, sampler = "{}")
        assertEquals(listOf(0xFFBCBC00.toInt(), 0xFFBCBC00.toInt(), red), mixed)
        // A clear pixel takes no part in the colour, only in the alpha.
        val beside = painted(0.25f, 0.99f, 0.5f, 0.75f, 0.25f, 0.75f, sampler = """{"wrapS":33071,"wrapT":33071}""", material = ""","alphaMode":"BLEND"""")
        assertEquals(blue, beside[0] or 0xFF000000.toInt(), "nothing of the clear field's white")
        assertEquals(0xFF0000FF.toInt(), beside[1] or 0xFF000000.toInt())
        assertEquals(128, beside[1] ushr 24, "half there")
        // Nearest takes the pixel the place lies in.
        assertEquals(listOf(red, green, red), painted(0.49f, 0.25f, 0.51f, 0.25f, 0.01f, 0.49f))
    }

    @Test
    fun pastItsEdgeAPictureRepeatsIsMirroredOrHeld() {
        // To the right of the picture, to its left, and far to the left and below it.
        val places = floatArrayOf(1.25f, 0.25f, -0.25f, 0.25f, -2.25f, 1.25f)
        assertEquals(listOf(red, green, green), painted(*places), "repeated, as when a sampler says nothing")
        assertEquals(listOf(green, red, blue), painted(*places, sampler = """{"magFilter":9728,"wrapS":33071,"wrapT":33071}"""), "held at the edge")
        assertEquals(listOf(green, red, blue), painted(*places, sampler = """{"magFilter":9728,"wrapS":33648,"wrapT":33648}"""), "mirrored")
        // Each direction by itself: mirrored across, repeated down.
        assertEquals(listOf(green, red, red), painted(*places, sampler = """{"magFilter":9728,"wrapS":33648}"""))
    }

    @Test
    fun aTextureCanBeMovedScaledAndTurned() {
        fun transformed(transform: String) =
            painted(0.25f, 0.25f, 0.75f, 0.25f, 0.25f, 0.75f, texture = ""","extensions":{"KHR_texture_transform":{$transform}}""")
        val black = 0xFF000000.toInt() // the clear field, on a material that is opaque
        assertEquals(listOf(green, red, black), transformed(""""offset":[0.5,0]"""), "half a picture to the right")
        assertEquals(listOf(red, red, red), transformed(""""scale":[0.5,0.5]"""), "all within the first field")
        // A quarter turn, the way Blender writes one: (u, v) becomes (v, -u).
        assertEquals(listOf(blue, red, black), transformed(""""rotation":${PI / 2}"""))
        // Scaled first, then turned, then moved.
        assertEquals(listOf(green, green, green), transformed(""""scale":[0.5,0.5],"rotation":${PI / 2},"offset":[0.5,0.5]"""))
    }

    @Test
    fun aTextureGoesByTheSetOfCoordinatesItNames() {
        val second = painted(0.25f, 0.25f, 0.25f, 0.25f, 0.25f, 0.25f, texture = ""","texCoord":1""") {
            ""","TEXCOORD_1":${floats("VEC2", 0.75f, 0.25f, 0.75f, 0.25f, 0.25f, 0.75f)}"""
        }
        assertEquals(listOf(green, green, blue), second)
        // A mesh without that set keeps the material's colour.
        assertEquals(listOf(-1, -1, -1), painted(0.25f, 0.25f, 0.25f, 0.25f, 0.25f, 0.25f, texture = ""","texCoord":1"""))
    }

    @Test
    fun whatIsClearInAPictureIsClearWhereTheMaterialSaysSo() {
        val places = floatArrayOf(0.25f, 0.25f, 0.75f, 0.75f, 0.75f, 0.75f)
        assertEquals(listOf(255, 255, 255), painted(*places).map { it ushr 24 }, "an opaque material stays opaque")
        assertEquals(listOf(255, 0, 0), painted(*places, material = ""","alphaMode":"BLEND"""").map { it ushr 24 })
        assertEquals(listOf(255, 0, 0), painted(*places, material = ""","alphaMode":"MASK"""").map { it ushr 24 })
    }

    @Test
    fun aPictureComesFromTheFileFromItsTextOrFromBeside() {
        val file = File()
        val attributes = file.triangle()
        val places = file.floats("VEC2", 0.75f, 0.25f, 0.75f, 0.25f, 0.75f, 0.25f)
        fun rest(images: String) =
            """"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes,"TEXCOORD_0":$places},"material":0},""" +
                """{"attributes":{$attributes,"TEXCOORD_0":$places},"material":1}]}],""" +
                """"materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}},{"pbrMetallicRoughness":{"baseColorTexture":{"index":1}}}],""" +
                """"textures":[{"source":0},{"source":0}],"images":[$images]"""
        fun colour(model: Model3D) = model.pose().mesh(0, 1).color(0).argb

        decoded = 0
        val inside = file.json(rest("""{"uri":"data:image/png;base64,${Base64.encode(fields)}"}"""), """{"byteLength":${file.binary.size},"uri":"data:application/octet-stream;base64,${Base64.encode(file.binary)}"}""")
        assertEquals(green, colour(Model3D.gltf(inside.encodeToByteArray(), null, ::decode)))
        assertEquals(1, decoded, "a picture that two materials use is read once")

        val beside = file.json(rest("""{"uri":"colour%20sheet.png"}"""), """{"byteLength":${file.binary.size},"uri":"data:application/octet-stream;base64,${Base64.encode(file.binary)}"}""").encodeToByteArray()
        var asked: String? = null
        assertEquals(green, colour(Model3D.gltf(beside, { uri -> asked = uri; fields }, ::decode)))
        assertEquals("colour sheet.png", asked)
        // A picture that is not there, or that nothing here can read, is left out: the model
        // is its shapes in its materials' colours.
        assertEquals(-1, colour(Model3D.gltf(beside, { null }, ::decode)))
        assertEquals(-1, colour(Model3D.gltf(beside, { byteArrayOf(1, 2, 3) }, ::decode)))
        assertEquals(-1, colour(Model3D.gltf(beside, null, ::decode)))
    }

    @Test
    fun aFlatMeshKeepsItsPictureAndSoDoesTheBackOfASheet() {
        val file = File()
        val positions = file.floats("VEC3", 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, -1f)
        val places = file.floats("VEC2", 0.25f, 0.25f, 0.75f, 0.25f, 0.25f, 0.75f, 0.75f, 0.25f)
        val indices = file.ints(5121, "SCALAR", 0, 1, 2, 0, 2, 3)
        val image = file.bytes(fields)
        val mesh = Model3D.gltf(
            file.glb(
                """"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":$positions,"TEXCOORD_0":$places},"indices":$indices,"material":0}]}],""" +
                    """"materials":[{"doubleSided":true,"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],""" +
                    """"textures":[{"source":0,"sampler":0}],"samplers":[{"magFilter":9728}],"images":[{"bufferView":$image}]""",
            ),
            null, ::decode,
        ).pose().mesh(0, 0)
        // Corners of their own for each triangle, then what halved their sides, and as many backs.
        val back = mesh.vertexCount / 2
        assertTrue(back > 6)
        assertEquals(listOf(red, green, blue, red, blue, green), (0 until 6).map { mesh.color(it).argb })
        assertEquals(listOf(red, green, blue, red, blue, green), (back until back + 6).map { mesh.color(it).argb })
        // The back shows the same place of the picture as the front.
        assertNotNull(mesh.picture)
        for (i in 0 until back * 2) assertEquals(mesh.places[i], mesh.places[back * 2 + i])
    }

    /** A square of two triangles that shows [picture] from ([u0], [v0]) to ([u1], [v1]). */
    private fun square(picture: ByteArray, u0: Float, v0: Float, u1: Float, v1: Float, texture: String = "", sampler: String = "{}", material: String = ""): Mesh {
        val file = File()
        val positions = file.floats("VEC3", 0f, 0f, 0f, 1f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f)
        val normals = file.floats("VEC3", 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
        val places = file.floats("VEC2", u0, v1, u1, v1, u1, v0, u0, v0)
        val indices = file.ints(5121, "SCALAR", 0, 1, 2, 0, 2, 3)
        val image = file.bytes(picture)
        return Model3D.gltf(
            file.glb(
                """"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":$positions,"NORMAL":$normals,"TEXCOORD_0":$places},"indices":$indices,"material":0}]}],""" +
                    """"materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0$texture},"baseColorFactor":[1,0,1,0.5]}$material}],""" +
                    """"textures":[{"source":0,"sampler":0}],"samplers":[$sampler],"images":[{"bufferView":$image}]""",
            ),
            null, ::decode,
        ).pose().mesh(0, 0)
    }

    @Test
    fun aMaterialThatIsNotMattGivesItsMeshAFinish() {
        val file = File()
        val attributes = file.triangle()
        fun finish(material: String) = Model3D.gltf(
            file.glb(""""nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes},"material":0}]}],"materials":[$material]"""),
        ).pose().mesh(0, 0).finish
        assertNull(finish("{}"))
        assertNull(finish("""{"pbrMetallicRoughness":{"metallicFactor":0,"roughnessFactor":0.8}}"""), "matt: its vertices show it all")
        assertNull(finish("""{"pbrMetallicRoughness":{},"extensions":{"KHR_materials_unlit":{}}}"""))
        // Metal is what a file means that says nothing about it.
        assertEquals(1f, finish("""{"pbrMetallicRoughness":{}}""")!!.metallic)
        val lacquer = finish("""{"pbrMetallicRoughness":{"metallicFactor":0,"roughnessFactor":0.2},"emissiveFactor":[0.2,0,0]}""")!!
        assertEquals(0f, lacquer.metallic)
        assertEquals(0.2f, lacquer.roughness)
        assertTrue(lacquer.glow.red > 100 && lacquer.glow.green == 0, "a faint glow: ${lacquer.glow}")
        assertFalse(lacquer.hasPictures)
    }

    @Test
    fun thePicturesOfAFinishLieWhereTheColoursDo() {
        val all = ""","normalTexture":{"index":0,"scale":0.5},"occlusionTexture":{"index":0},"emissiveTexture":{"index":0},"emissiveFactor":[1,1,1],""" +
            """"extensions":{"KHR_materials_emissive_strength":{"emissiveStrength":4}}"""
        val mesh = square(fields, 0f, 0f, 1f, 1f, material = all)
        val finish = mesh.finish!!
        assertNotNull(mesh.picture)
        assertEquals(0.5f, finish.normalScale)
        assertNear(2f, finish.glowStrength)
        assertNotNull(finish.normalPicture)
        assertTrue(finish.glowPicture === finish.normalPicture, "one file, one picture")
        assertNotNull(finish.roughMetalPicture)
        // One that lies elsewhere on the mesh is left out, as a mesh has one place a vertex.
        val apart = square(fields, 0f, 0f, 1f, 1f, material = ""","normalTexture":{"index":0,"texCoord":1}""")
        assertNull(apart.finish!!.normalPicture)
        // Without a picture for its colour the mesh still says where the others lie.
        val own = Model3D.gltf(relief(), null, ::decode).pose().mesh(0, 0)
        assertNull(own.picture)
        assertNotNull(own.finish!!.normalPicture)
        assertEquals(listOf(0f, 0f, 1f, 0f, 0f, 1f), own.places.take(6))
        // Changed by hand, it no longer knows where, and keeps the rest.
        own.recolor(Color.White)
        assertFalse(own.finish!!.hasPictures)
        assertEquals(0.3f, own.finish!!.roughness)
    }

    private fun relief(): ByteArray {
        val file = File()
        val attributes = file.triangle()
        val places = file.floats("VEC2", 0f, 0f, 1f, 0f, 0f, 1f)
        val image = file.bytes(fields)
        return file.glb(
            """"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes,"TEXCOORD_0":$places},"material":0}]}],""" +
                """"materials":[{"pbrMetallicRoughness":{"metallicFactor":0,"roughnessFactor":0.3},"normalTexture":{"index":0}}],""" +
                """"textures":[{"source":0}],"images":[{"bufferView":$image}]""",
        )
    }

    @Test
    fun aLargePictureIsHalvedUntilItFits() {
        val pixels = TexturePixels(4, 2, IntArray(8) { if (it % 2 == 0) 0xFF000000.toInt() else 0xFF0000FF.toInt() })
        val half = pixels.atMost(2)
        assertEquals(listOf(2, 1), listOf(half.width, half.height))
        assertEquals(List(2) { 0xFF000080.toInt() }, half.argb.toList())
        assertTrue(pixels.atMost(4) === pixels)
        assertEquals(1, pixels.atMost(1).argb.size)
    }

    @Test
    fun aMeshCarriesAPictureOnlyWhereItsVerticesDoNotSayItAll() {
        // Every corner in one field of a colour sheet: the vertices have it all.
        val plain = square(fields, 0.1f, 0.1f, 0.2f, 0.2f, sampler = """{"magFilter":9728}""")
        assertNull(plain.picture)
        assertEquals(4, plain.vertexCount)
        // Across the fields they do not.
        val painted = square(fields, 0f, 0f, 1f, 1f, texture = ""","extensions":{"KHR_texture_transform":{"offset":[0.5,0.25],"scale":[2,1]}}""", sampler = """{"magFilter":9728,"wrapS":33071,"wrapT":33648}""")
        val picture = painted.picture!!
        assertEquals(PictureRepeat.Clamp, picture.repeatX)
        assertEquals(PictureRepeat.Mirror, picture.repeatY)
        assertFalse(picture.smooth)
        assertEquals(listOf(0.5f, 1.25f, 2.5f, 1.25f), painted.places.take(4), "moved and scaled as the material says")
        // The material's colour without the picture's; opaque, as the material does not blend.
        assertTrue(painted.plain.take(painted.vertexCount).all { it == 0xFFFF00FF.toInt() })
        assertEquals(0x80FF00FF.toInt(), square(fields, 0f, 0f, 1f, 1f, material = ""","alphaMode":"BLEND"""").plain[0])
        // Changed by hand, the mesh is what its colours say.
        painted.recolor(Color.White)
        assertNull(painted.picture)
    }

    @Test
    fun aLargeTriangleWithAPictureIsCutIntoSmallOnesWithoutGaps() {
        val mesh = square(fields, 0f, 0f, 1f, 1f)
        assertTrue(mesh.triangleCount in 33..200, "${mesh.triangleCount}")
        var area = 0f
        for (t in 0 until mesh.triangleCount) {
            val (a, b, c) = (0 until 3).map { mesh.position(mesh.corner(t, it)) }
            for (side in listOf(b - a, c - b, a - c)) assertTrue(side.length <= 1.4143f / 6f)
            val across = (b - a) cross (c - a)
            assertTrue(across.z > 0f, "it faces the way it did")
            area += across.z / 2f
        }
        assertNear(1f, area, "as large as before")
        // Only the square's own outline is open.
        val edges = mesh.edges()
        for (e in 0 until mesh.edgeCount) {
            if (edges[e * 4 + 3] >= 0) continue
            val a = mesh.position(mesh.weldVertex(edges[e * 4])); val b = mesh.position(mesh.weldVertex(edges[e * 4 + 1]))
            assertTrue((a.x == b.x && (a.x == 0f || a.x == 1f)) || (a.y == b.y && (a.y == 0f || a.y == 1f)), "a gap from $a to $b")
        }
        for (v in 0 until mesh.vertexCount) {
            val p = mesh.position(v)
            assertNear(p.x, mesh.places[v * 2])
            assertNear(1f - p.y, mesh.places[v * 2 + 1])
        }
    }

    @Test
    fun aDamagedFileWithAPictureIsRefusedOrReadAndNothingElse() {
        val file = File()
        val attributes = file.triangle()
        val places = file.floats("VEC2", 0.25f, 0.25f, 7.75f, -3.25f, 0.25f, 0.75f)
        val image = file.bytes(fields)
        val whole = file.glb(
            """"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes,"TEXCOORD_0":$places},"material":0}]}],""" +
                """"materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0,"texCoord":0,""" +
                """"extensions":{"KHR_texture_transform":{"offset":[0.5,0.25],"scale":[2,3],"rotation":0.5}}}}}],""" +
                """"textures":[{"source":0,"sampler":0}],"samplers":[{"wrapS":33648,"wrapT":33071}],"images":[{"bufferView":$image}]""",
        )
        val json = 20 + ((whole[12].toInt() and 0xFF) or ((whole[13].toInt() and 0xFF) shl 8))
        val random = kotlin.random.Random(23)
        var refused = 0
        var read = 0
        repeat(2000) { round ->
            val copy = whole.copyOf()
            when (round % 3) {
                0 -> repeat(1 + random.nextInt(4)) { copy[random.nextInt(copy.size)] = random.nextInt(256).toByte() }
                1 -> repeat(1 + random.nextInt(3)) {
                    var at = random.nextInt(json)
                    while (copy[at].toInt().toChar() !in '0'..'9') at = random.nextInt(json)
                    copy[at] = ('0' + random.nextInt(10)).code.toByte()
                }
                else -> copy[random.nextInt(json)] = "{}[],:\"-e.9"[random.nextInt(11)].code.toByte()
            }
            try {
                val model = Model3D.gltf(copy, null, ::decode)
                model.pose().update()
                model.min
                read++
            } catch (e: ModelFormatException) {
                refused++
            }
        }
        assertTrue(refused > 300 && read > 300, "$refused refused, $read read")
    }

    // -----------------------------------------------------------------------------------------
    // Drawing
    // -----------------------------------------------------------------------------------------

    private class Stage(val draw: Scene3DScope.() -> Unit) : View() {
        var frame by state(0)
        var scope: Scene3DScope? = null

        override fun render(): Element = div {
            size(100.px)
            canvas({ size(100.px) }) {
                frame.let { }
                // Ten in front of the origin: at z = 0 a unit is five pixels.
                scene3d(Camera(Point3D(0f, 0f, 10f), fieldOfView = 90f)) {
                    scope = this
                    draw()
                }
            }
        }
    }

    @Test
    fun aPoseIsDrawnWhereItsNodesAndItsPlaceSay() {
        val file = File()
        val attributes = file.triangle()
        val model = Model3D.gltf(
            file.glb(""""nodes":[{"mesh":0,"translation":[2,0,0]}],"meshes":[{"primitives":[{"attributes":{$attributes}}]}]"""),
        )
        val place = Transform3D().translate(0f, 4f, 0f)
        val stage = Stage { model(model, place) }
        val window = Window(FakeHost(), stage)
        window.draw(100f, 100f)
        val drawn = window.scene.ops.filterIsInstance<DrawOp.Triangles>().single()
        assertEquals(1, drawn.count)
        // The corner at the mesh's origin: two right by its node, four up by the place.
        assertNear(60f, drawn.xy[0], "x")
        assertNear(30f, drawn.xy[1], "y")
    }

    @Test
    fun aPoseThatStandsStillIsNotWorkedOutAgain() {
        val model = bending()
        val pose = model.pose()
        val bend = model.animation("bend")!!
        var seconds = 0.25f
        val stage = Stage {
            pose.rest().animate(bend, seconds)
            model(pose)
        }
        val window = Window(FakeHost(), stage)
        fun frame(): Int {
            stage.frame++
            window.draw(100f, 100f)
            return stage.scope!!.copiedCalls
        }
        frame()
        val edition = pose.mesh(2, 0).edition
        frame()
        assertEquals(1, frame(), "the scene copies the sheet's call from the frame before")
        assertEquals(edition, pose.mesh(2, 0).edition, "and the pose did not bend it again")
        seconds = 0.5f
        assertEquals(0, frame(), "moved on, it is bent and lit again")
        assertTrue(pose.mesh(2, 0).edition != edition)
        val drawn = window.scene.ops.filterIsInstance<DrawOp.Triangles>().single()
        assertEquals(4, drawn.count)
    }

    /**
     * What moves by less than a quarter of a pixel stays as it was drawn until it adds up to
     * that, so a slow movement is never seen further from its place, and costs nothing between.
     */
    @Test
    fun aPoseThatMovesTooLittleToBeSeenIsDrawnAsItWas() {
        val bent = bending()
        val bend = bent.animation("bend")!!
        val file = File()
        val attributes = file.triangle()
        val times = file.floats("SCALAR", 0f, 1f)
        val places = file.floats("VEC3", 0f, 0f, 0f, 3f, 0f, 5f)
        val stiff = Model3D.gltf(
            file.glb(
                """"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{$attributes}}]}],"animations":[""" +
                    """{"channels":[{"sampler":0,"target":{"node":0,"path":"translation"}}],"samplers":[{"input":$times,"output":$places}]}]""",
            ),
        )
        for ((model, animation) in listOf(bent to bend, stiff to stiff.animations[0])) for (size in listOf(1f, 0.1f)) {
            val pose = model.pose()
            val place = Transform3D().scale(size)
            var seconds = 0.1f
            val stage = Stage { model(pose.rest().animate(animation, seconds), place) }
            val window = Window(FakeHost(), stage)
            var stood = 0
            var furthest = 0f
            for (frame in 0 until 200) {
                seconds += 0.002f
                stage.frame++
                window.draw(100f, 100f)
                if (stage.scope!!.copiedCalls > 0) stood++
                val now = Stage { model(model.pose().animate(animation, seconds), place) }
                val fresh = Window(FakeHost(), now)
                fresh.draw(100f, 100f)
                val a = window.scene.ops.filterIsInstance<DrawOp.Triangles>().single()
                val b = fresh.scene.ops.filterIsInstance<DrawOp.Triangles>().single()
                assertEquals(b.count, a.count)
                for (i in 0 until b.count * 6) furthest = maxOf(furthest, abs(a.xy[i] - b.xy[i]))
                fresh.dispose()
            }
            val what = "${model.animations[0].name} at $size: $stood of 200 frames stood, $furthest pixels off"
            assertTrue(furthest in 0.02f..0.25f, what)
            // The smaller it is on the screen, the longer nobody sees it move.
            assertTrue(if (size == 1f) stood in 100..195 else stood in 180..199, what)
        }
    }

    /** Another colour is asked for with the place and the direction a vertex has in the model. */
    @Test
    fun aModelInOtherColoursIsAModelOfItsOwn() {
        val file = File()
        val attributes = file.triangle()
        val turned = sqrt(0.5f)
        // Turned a quarter about x, so that it faces down, stretched, and moved up.
        val flat = Model3D.gltf(
            file.glb(
                """"nodes":[{"mesh":0,"translation":[0,5,0],"rotation":[$turned,0,0,$turned],"scale":[2,1,3]}],""" +
                    """"meshes":[{"primitives":[{"attributes":{$attributes},"material":0}]}],"materials":[{"pbrMetallicRoughness":{"baseColorFactor":[1,0,0,1]}}]""",
            ),
        )
        val seen = ArrayList<Point3D>()
        val before = flat.still.mesh(0, 0).colors.copyOf(3).toList()
        val green = flat.recolored { place, normal, color ->
            assertPoint(0f, -1f, 0f, normal)
            assertEquals(rgb(0xFF0000), color)
            seen.add(place)
            if (place.x > 1f) rgb(0x00FF00) else color
        }
        assertPoint(0f, 5f, 0f, seen[0])
        assertPoint(2f, 5f, 0f, seen[1])
        assertPoint(0f, 5f, 1f, seen[2])
        assertEquals(listOf(rgb(0xFF0000), rgb(0x00FF00), rgb(0xFF0000)).map { it.argb }, green.still.mesh(0, 0).colors.copyOf(3).toList())
        assertEquals(before, flat.still.mesh(0, 0).colors.copyOf(3).toList(), "the first one keeps its own")

        // Bones move the new one as they do the other, each by its own animations.
        val sheet = bending()
        val white = sheet.recolored { place, _, _ -> assertTrue(place.x in 0f..1f, "where the bones put it, not its node"); Color.White }
        assertEquals(sheet.nodeNames, white.nodeNames)
        val one = sheet.pose().animate(sheet.animation("bend")!!, 0.7f).mesh(2, 0)
        val other = white.pose().animate(white.animation("bend")!!, 0.7f).mesh(2, 0)
        assertEquals(one.positions.toList(), other.positions.toList())
        assertTrue(other.colors.copyOf(6).all { it == Color.White.argb })
        assertFailsWith<IllegalArgumentException> { white.pose().animate(sheet.animation("bend")!!, 0f) }
    }

    @Test
    fun aBentMeshKeepsItsEdgesForItsShadow() {
        val model = bending()
        val pose = model.pose()
        val mesh = pose.mesh(2, 0)
        val edges = mesh.edges()
        pose.animate(model.animation("bend")!!, 0.7f)
        assertTrue(edges === pose.mesh(2, 0).edges(), "finding a mesh's edges allocates; bending moves none")
        assertNotNull(edges)
    }

    // -----------------------------------------------------------------------------------------
    // Cameras and lights
    // -----------------------------------------------------------------------------------------

    /**
     * A triangle around the origin (its box from -1 to 1 in x and y) in a scene of [nodes], whose
     * numbers begin at 1, with [cameras] and [lights].
     */
    private fun staged(nodes: String, cameras: String = "", lights: String = "", shown: String = "0,1,2,3", more: String = ""): Model3D {
        val file = File()
        val positions = file.floats("VEC3", -1f, -1f, 0f, 1f, -1f, 0f, 0f, 1f, 0f)
        val moves = if (more.isEmpty()) "" else {
            val times = file.floats("SCALAR", 0f, 1f)
            val places = file.floats("VEC3", 0f, 0f, 5f, 4f, 0f, 5f)
            ""","animations":[{"name":"Drive","samplers":[{"input":$times,"output":$places}],"channels":[{"sampler":0,"target":{"node":$more,"path":"translation"}}]}]"""
        }
        return Model3D.gltf(
            file.glb(
                """"scenes":[{"nodes":[$shown]}],"nodes":[{"mesh":0},$nodes],"meshes":[{"primitives":[{"attributes":{"POSITION":$positions}}]}],""" +
                    """"cameras":[$cameras],"extensions":{"KHR_lights_punctual":{"lights":[$lights]}}$moves""",
            ),
        )
    }

    private fun lightNode(light: Int, more: String = "") = """{"extensions":{"KHR_lights_punctual":{"light":$light}}$more}"""

    @Test
    fun theFilesCamerasAreWhereTheyStand() {
        val lens = """{"type":"perspective","name":"Lens","perspective":{"yfov":0.7853982,"znear":0.1,"zfar":50,"aspectRatio":2}}"""
        val flat = """{"type":"orthographic","orthographic":{"xmag":1,"ymag":1,"znear":0.1,"zfar":10}}"""
        // The second looks along +x: turned by -90 degrees around y.
        val model = staged(
            """{"name":"Front","camera":0,"translation":[0,0,5],"scale":[3,3,3]},""" +
                """{"camera":0,"translation":[-4,1,0],"rotation":[0,-0.70710677,0,0.70710677]},{"name":"Plan","camera":1}""",
            cameras = "$lens,$flat", more = "1",
        )
        assertEquals(listOf("Front", "Lens"), model.cameras.map { it.name }, "one without perspective is left out")
        val (front, side) = model.cameras
        assertNear(45f, front.fieldOfView)
        assertNear(2f, front.aspect)
        val pose = model.pose()
        val camera = pose.camera(front)
        assertPoint(0f, 0f, 5f, camera.position)
        assertTrue(camera.target.z < 5f && camera.target.x == 0f && camera.target.y == 0f, "it looks along its -z: ${camera.target}")
        assertNear(45f, camera.fieldOfView)
        assertNear(0.1f, camera.near, "its node's scale does not count")
        assertNear(50f, camera.far)
        val beside = pose.camera(side)
        assertPoint(-4f, 1f, 0f, beside.position)
        assertNear(1f, beside.target.x - beside.position.x, "it looks along +x")

        // It goes where an animation and the model's own place take it.
        pose.animate(model.animations[0], 0.5f)
        assertPoint(2f, 0f, 5f, pose.camera(front).position, "half of the way")
        val moved = pose.camera(front, Transform3D().translate(0f, 1f, 0f).scale(2f))
        assertPoint(4f, 1f, 10f, moved.position, "with the model")
        assertNear(0.2f, moved.near)

        // On a canvas half as wide as high, what the file frames is cut off at no side.
        val narrow = pose.camera(front, aspect = 0.5f)
        val high = kotlin.math.tan(narrow.fieldOfView * PI.toFloat() / 360f)
        assertNear(4f * kotlin.math.tan(PI.toFloat() / 8f), high, "four times as high")
        assertNear(45f, pose.camera(front, aspect = 3f).fieldOfView, "a wide one shows more at its sides")
        assertFailsWith<IllegalArgumentException> { staged(lightNode(0), lights = "{}", shown = "0").pose().camera(front) }
    }

    @Test
    fun theFilesLightsShineInProportion() {
        // A sun from +z in warm white, a second one a quarter as strong, a lamp beside the model.
        val model = staged(
            lightNode(0) + "," + lightNode(1, ""","rotation":[-0.70710677,0,0,0.70710677]""") + "," + lightNode(2, ""","translation":[3,0,0]"""),
            lights = """{"type":"directional","intensity":2000,"color":[1,0.5,0.5]},{"type":"directional","intensity":500},{"type":"point","intensity":18000,"range":100}""",
        )
        assertTrue(model.hasLights)
        val base = Lighting(ambient = rgb(0x102030), fog = Fog(Color.White, 1f, 2f))
        val light = model.pose().lighting(base)
        assertPoint(0f, 0f, 1f, light.direction)
        // As shown, the sun and the lamp are two parts of five each, the other sun one.
        assertTrue(light.color.red in 105..115 && light.color.green in 75..82, "${light.color}")
        assertEquals(base.ambient, light.ambient)
        assertEquals(base.fog, light.fog)
        assertEquals(2, light.points.size)
        val lamp = light.points[0]
        assertPoint(3f, 0f, 0f, lamp.position)
        // 18000 candela are as bright as the sun's 2000 lux at three units.
        assertNear(7.2f, lamp.range)
        assertEquals(Color.White, lamp.color)
        // The other sun is a lamp from far away, straight up, that does not fade on its way.
        val far = light.points[1]
        assertTrue(far.position.y > 500f && abs(far.position.x) < 1f && abs(far.position.z) < 1f, "${far.position}")
        assertTrue(far.position.length / far.range < 0.01f)
        assertTrue(far.color.red in 50..60, "a quarter of the light shows about half as bright: ${far.color}")

        val placed = model.pose().lighting(base, Transform3D().translate(1f, 0f, 0f).scale(2f))
        assertPoint(7f, 0f, 0f, placed.points[0].position)
        assertNear(14.4f, placed.points[0].range, "a model drawn larger has lamps that reach further")
    }

    @Test
    fun lampsAloneCastTheShadowsToo() {
        val model = staged(
            lightNode(0, ""","translation":[0,4,0]""") + "," + lightNode(1, ""","translation":[2,0,0]"""),
            lights = """{"type":"spot","intensity":160},{"type":"point","intensity":4,"range":0.5}""", shown = "0,1,2",
        )
        val light = model.pose().lighting()
        assertEquals(Color.Black, light.color, "no sun")
        assertPoint(0f, 4f, 0f, light.direction, "away from the strongest lamp fall the shadows")
        assertEquals(2, light.points.size)
        val alone = staged(lightNode(0), lights = """{"type":"directional","intensity":0.01}""", shown = "0,1").pose().lighting()
        assertEquals(Color.White, alone.color, "one sun is white, however weak its number")
        assertNear(0.5f, light.points[1].range, "no further than the file says")
    }

    /** A spot shines along its own -z, in a cone as wide as the file says and as soft at its rim. */
    @Test
    fun theFilesSpotsShineInTheirCones() {
        val model = staged(
            // The first looks straight down, turned by -90 degrees around x.
            lightNode(0, ""","translation":[0,4,0],"rotation":[-0.70710677,0,0,0.70710677]""") + "," +
                lightNode(1, ""","translation":[0,0,3]""") + "," + lightNode(2, ""","translation":[3,0,0]"""),
            lights = """{"type":"spot","intensity":100,"spot":{"outerConeAngle":0.5235988,"innerConeAngle":0.3926991}},""" +
                """{"type":"spot","intensity":50},{"type":"spot","intensity":1,"spot":{"outerConeAngle":0}}""",
        )
        val placed = Transform3D().translate(1f, 0f, 0f).scale(2f)
        val points = model.pose().lighting(placed = placed).points
        val down = points[0] as SpotLight
        assertPoint(1f, 8f, 0f, down.position)
        assertPoint(1f, 7f, 0f, Point3D(down.target.x, down.position.y + (down.target.y - down.position.y) / 2f, down.target.z))
        assertNear(60f, down.angle, "the whole cone, not half of it")
        assertNear(0.25f, down.softness)
        // What the file leaves out is glTF's: 45 degrees to each side, fading from the middle on.
        val ahead = points[1] as SpotLight
        assertNear(90f, ahead.angle)
        assertNear(1f, ahead.softness)
        assertPoint(0f, 0f, -1f, Point3D(0f, 0f, (ahead.target.z - ahead.position.z) / 2f))
        assertFalse(points[2] is SpotLight, "one without a cone is a lamp")
        assertFailsWith<ModelFormatException> {
            staged(lightNode(0), lights = """{"type":"spot","spot":{"outerConeAngle":"wide"}}""", shown = "0,1")
        }
    }

    /** Spots that light a place each are each as bright there as a lamp that has the model to itself. */
    @Test
    fun spotsDoNotShareTheLightOfPlacesTheyDoNotReach() {
        val narrow = ""","spot":{"outerConeAngle":0.1,"innerConeAngle":0.08}}"""
        val down = ""","rotation":[-0.70710677,0,0,0.70710677]"""
        fun ranges(vararg nodes: String): List<Float> {
            val lights = nodes.joinToString(",") { """{"type":"spot","intensity":100$narrow""" }
            val shown = nodes.indices.joinToString(",")
            return staged(nodes.mapIndexed { i, more -> lightNode(i, more) }.joinToString(","), lights = lights, shown = "$shown,${nodes.size}").pose().lighting().points.map { it.range }
        }
        val alone = ranges(""","translation":[0,4,0]$down""").single()
        val apart = ranges(""","translation":[0,4,0]$down""", ""","translation":[0.9,4,0]$down""")
        assertNear(alone, apart[0])
        assertNear(alone, apart[1])
        val same = ranges(""","translation":[0,4,0]$down""", ""","translation":[0,4,0]$down""")
        assertNear(alone / 2f, same[0], "two on one place are half of its light each")
        val missing = ranges(""","translation":[0,4,0]$down""", ""","translation":[50,4,0]$down""")
        assertNear(alone, missing[0], "one that shines past the model takes nothing from the others")
        assertTrue(ranges(""","translation":[50,4,0]$down""").single() > 0f, "one that shines past it alone still shines")
    }

    @Test
    fun aFileWithoutLightsLeavesTheLightAlone() {
        val dark = staged(
            lightNode(0) + "," + lightNode(1) + "," + lightNode(2) + "," + lightNode(3),
            lights = """{"type":"point","intensity":0},{"type":"point","color":[0,0,0]},{"type":"directional","intensity":1e60},{"type":"point"}""",
            shown = "0,1,2,3",
        )
        assertFalse(dark.hasLights, "dark ones, one without end, and one the scene does not show")
        val base = Lighting()
        assertTrue(dark.pose().lighting(base) === base)
        assertTrue(dark.cameras.isEmpty())
        assertFailsWith<ModelFormatException> { staged(lightNode(7), shown = "0,1") }
        assertFailsWith<ModelFormatException> { staged("""{"camera":1}""", shown = "0,1") }
    }

    @Test
    fun anotherPaintKeepsCamerasAndLights() {
        val model = staged(
            lightNode(0) + """,{"camera":0}""",
            cameras = """{"type":"perspective","perspective":{"yfov":0.5,"znear":0.1}}""", lights = """{"type":"directional"}""", shown = "0,1,2",
        )
        val red = model.recolored { _, _, _ -> rgb(0xFF0000) }
        assertTrue(red.hasLights)
        assertPoint(0f, 0f, 0f, red.pose().camera(red.cameras[0]).position)
    }
}
