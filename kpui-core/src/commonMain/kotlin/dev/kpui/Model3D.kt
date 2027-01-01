package dev.kpui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// ---------------------------------------------------------------------------------------------
// Models with moving parts (K17): what a 3D program exports, drawn by Scene3D.kt. Gltf.kt reads
// them.
// ---------------------------------------------------------------------------------------------

/** A model file that cannot be read: what is wrong with it, in words for the one who made it. */
class ModelFormatException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/**
 * A 3D model as an artist made it in Blender or another 3D program: meshes on a tree of named
 * nodes, the skeletons that bend them, and its [animations]. Read one from a glTF 2.0 file with
 * [Model3D.gltf], once, and keep it; a [ModelPose] says how it stands at a moment, and
 * [Scene3DScope.model] draws that:
 *
 * ```
 * val fox = Model3D.gltf(bytes)
 * val pose = fox.pose()
 * canvas {
 *     pose.animate(fox.animations[0], frameTimeNanos / 1e9f)
 *     scene3d(camera) { model(pose, castsShadow = true) }
 *     nextFrame()
 * }
 * ```
 *
 * kpui draws a model in its materials' base colours, with their pictures, times its vertices'
 * own, and lights it per vertex ([Lighting]). A material that is not matt, or that has relief or
 * glowing parts, gives its mesh a [Finish] and is lit at each pixel. Low-poly models in plain
 * colours come out as they were made.
 */
class Model3D internal constructor(
    /** The name the file gives its scene, or an empty string. */
    val name: String,
    // Parents before their children.
    internal val nodes: Array<ModelNode>,
    internal val skins: Array<ModelSkin>,
    /** The animations of the file, in its order. */
    val animations: List<ModelAnimation>,
    /** The cameras that stand in the file's scene; [ModelPose.camera] looks through one. */
    val cameras: List<ModelCamera> = emptyList(),
    private val sources: List<ModelLight> = emptyList(),
) {
    /** The names of the model's nodes: its parts, the bones of its skeletons, empties. */
    val nodeNames: List<String> = nodes.map { it.name }

    /** How many triangles the model has; all are moved and lit in every frame it is drawn. */
    val triangleCount: Int = nodes.sumOf { node -> if (node.drawn) node.parts.sumOf { it.mesh.triangleCount } else 0 }

    // What each node and each bone moves, as a ball where it is before that moves it; worked out
    // when a pose is first drawn a second time.
    internal val grips: ModelGrips by lazy(LazyThreadSafetyMode.PUBLICATION) { ModelGrips(this) }

    // The model as it stands in the file, for drawing it without a pose and for its size.
    internal val still = ModelPose(this)

    /** The corner with the smallest x, y and z of the box around the model as the file has it. */
    val min: Point3D

    /** The corner with the largest x, y and z of the box around the model as the file has it. */
    val max: Point3D

    init {
        for (animation in animations) animation.owner = this
        val box = FloatArray(6)
        if (still.bounds(box)) {
            min = Point3D(box[0], box[1], box[2])
            max = Point3D(box[3], box[4], box[5])
        } else {
            min = Point3D.Origin
            max = Point3D.Origin
        }
    }

    // The file's lights as a scene takes them, the strongest first; see shine.
    internal val lights: List<ShownLight> = shine()

    /** Whether the file brings lights of its own, which [ModelPose.lighting] lights a scene with. */
    val hasLights: Boolean get() = lights.isNotEmpty()

    /**
     * Turns the lights of the file into those of a scene. A file gives them in lux and candela,
     * from a desk lamp's hundred to the sun's hundred thousand, and leaves it to whoever shows it
     * how much of that is bright; a scene's light goes from black to white. So all of them
     * together are white light where the model is, each with its share. Spots light their own
     * places instead: white is then the brightest of those and the middle.
     */
    private fun shine(): List<ShownLight> {
        if (sources.isEmpty()) return emptyList()
        val x = (min.x + max.x) / 2f
        val y = (min.y + max.y) / 2f
        val z = (min.z + max.z) / 2f
        val radius = length(max.x - min.x, max.y - min.y, max.z - min.z) / 2f
        val place = FloatArray(16)
        // How much of each arrives at the middle, or for a lamp in the middle at what is around it.
        val arrives = sources.map { light ->
            if (light.sun) return@map light.strength
            still.world(light.node, place)
            val dx = place[12] - x
            val dy = place[13] - y
            val dz = place[14] - z
            val nearest = max(radius / 2f, 0.0001f)
            light.strength / max(dx * dx + dy * dy + dz * dz, nearest * nearest)
        }
        // What is shown grows with about the root of the light, and a scene adds up what is shown.
        val together = arrives.fold(0f) { sum, it -> sum + sqrt(it) }
        val white = (if (sources.any { it.angle > 0f }) brightest(Point3D(x, y, z), max(radius / 2f, 0.0001f)) else 0f)
            .let { if (it > 0f) it * it else together * together }
        if (!(white > 0f) || white.isInfinite()) return emptyList()
        return sources.indices.sortedByDescending { arrives[it] }.take(MAX_LIGHTS).mapNotNull { i ->
            val light = sources[i]
            if (light.sun) {
                val share = light.strength / white
                ShownLight(light.node, shownColor(light.red * share, light.green * share, light.blue * share), 0f)
            } else {
                // Light falls with the square of the distance, so what is shown with the distance.
                // A PointLight that ends six times as far away as where its lamp is white fades
                // much like that.
                val reach = min(6f * sqrt(light.strength / white), light.range)
                if (reach > 0f) ShownLight(light.node, shownColor(light.red, light.green, light.blue), reach, light.angle, light.softness) else null
            }
        }
    }

    /**
     * How much light, as it is shown, falls on the brightest of these places: the [middle] and,
     * for each spot, where the line it shines along leaves the model, which for a lamp over a
     * stage is the floor. 0 when none of it falls there. No lamp counts as closer than [nearest].
     */
    private fun brightest(middle: Point3D, nearest: Float): Float {
        // Per light: where it is and which way it shines.
        val stands = FloatArray(sources.size * 6)
        val place = FloatArray(16)
        val spots = ArrayList<Point3D>()
        spots += middle
        sources.forEachIndexed { i, light ->
            still.world(light.node, place)
            val length = length(place[8], place[9], place[10])
            for (k in 0..2) {
                stands[i * 6 + k] = place[12 + k]
                stands[i * 6 + 3 + k] = if (length > 0f) -place[8 + k] / length else 0f
            }
            if (light.angle > 0f && spots.size <= MAX_LIGHTS) lands(stands, i * 6)?.let { spots += it }
        }
        return spots.maxOf { at ->
            var sum = 0f
            sources.forEachIndexed { i, light ->
                if (light.sun) { sum += sqrt(light.strength); return@forEachIndexed }
                val dx = at.x - stands[i * 6]
                val dy = at.y - stands[i * 6 + 1]
                val dz = at.z - stands[i * 6 + 2]
                val away = length(dx, dy, dz)
                val shown = sqrt(light.strength) / max(away, nearest)
                sum += if (light.angle <= 0f || away == 0f) shown else {
                    val half = light.angle * (PI.toFloat() / 360f)
                    val rim = cos(half)
                    val full = cos(half * (1f - light.softness))
                    val here = (dx * stands[i * 6 + 3] + dy * stands[i * 6 + 4] + dz * stands[i * 6 + 5]) / away
                    shown * ((here - rim) / max(full - rim, 0.001f)).coerceIn(0f, 1f)
                }
            }
            sum
        }
    }

    /** Where a line from the first three numbers at [at] of [line] along the next three leaves the model's box, if it meets it. */
    private fun lands(line: FloatArray, at: Int): Point3D? {
        var into = 0f
        var out = Float.MAX_VALUE
        for (k in 0..2) {
            val from = line[at + k]
            val along = line[at + 3 + k]
            val low = if (k == 0) min.x else if (k == 1) min.y else min.z
            val high = if (k == 0) max.x else if (k == 1) max.y else max.z
            if (along == 0f) {
                if (from < low || from > high) return null
                continue
            }
            val a = (low - from) / along
            val b = (high - from) / along
            into = max(into, min(a, b))
            out = min(out, max(a, b))
        }
        if (out < into || out == Float.MAX_VALUE) return null
        return Point3D(line[at] + line[at + 3] * out, line[at + 1] + line[at + 4] * out, line[at + 2] + line[at + 5] * out)
    }

    /** The animation called [name], or `null`: a Blender action keeps its name in the file. */
    fun animation(name: String): ModelAnimation? = animations.firstOrNull { it.name == name }

    /**
     * A pose of this model, at rest as the file has it. Each thing on the screen that moves on
     * its own needs one; they share the model. Making one allocates, moving and drawing it
     * does not.
     */
    fun pose(): ModelPose = ModelPose(this)

    /**
     * This model with other colours: [paint] says for each vertex what its [Color] becomes, given
     * where it is in the model and which way it faces, both as the file has the model at rest.
     * One file is then the red car and the blue one, or the tree in summer and the tree with
     * snow on it:
     *
     * ```
     * val snowy = tree.recolored { _, normal, color -> color.mix(Color.White, normal.y.coerceIn(0f, 1f)) }
     * ```
     *
     * The colours are those a vertex has before the light, its material's among them. A part that
     * carries a picture is drawn with that and stays as it is. The new model shares its nodes'
     * names and movements with this one but has poses and [animations] of its own; make it
     * once and keep it.
     */
    fun recolored(paint: (place: Point3D, normal: Point3D, color: Color) -> Color): Model3D {
        val spot = Transform3D()
        val turn = FloatArray(9)
        val painted = Array(nodes.size) { n ->
            val node = nodes[n]
            node.with(Array(node.parts.size) { p ->
                val part = node.parts[p]
                if (part.mesh.painted) part else {
                    val mesh = Mesh().add(part.mesh)
                    val shown = still.placed(n, p, spot)
                    Mesh.normalMatrix(spot.m, turn)
                    for (v in 0 until mesh.vertexCount) {
                        val at = v * 3
                        val x = shown.normals[at]; val y = shown.normals[at + 1]; val z = shown.normals[at + 2]
                        val nx = turn[0] * x + turn[3] * y + turn[6] * z
                        val ny = turn[1] * x + turn[4] * y + turn[7] * z
                        val nz = turn[2] * x + turn[5] * y + turn[8] * z
                        val length = sqrt(nx * nx + ny * ny + nz * nz)
                        val k = if (length > 0f) 1f / length else 0f
                        val place = spot.apply(Point3D(shown.positions[at], shown.positions[at + 1], shown.positions[at + 2]))
                        mesh.colors[v] = paint(place, Point3D(nx * k, ny * k, nz * k), Color(mesh.colors[v])).argb
                    }
                    part.with(mesh)
                }
            })
        }
        return Model3D(name, painted, skins, animations.map { ModelAnimation(it.name, it.duration, it.channels) }, cameras, sources)
    }

    override fun toString(): String = "Model3D($name, ${nodes.size} nodes, $triangleCount triangles, ${animations.size} animations)"

    companion object {
        /** So many lights of a file count, the strongest: each is worked out for every vertex it reaches. */
        private const val MAX_LIGHTS = 32

        /**
         * Reads a model from the [bytes] of a glTF 2.0 file: a binary `.glb`, which holds
         * everything, or a `.gltf`, whose buffers are in the text itself or in files beside it.
         * [resource] returns the bytes of such a file by the name the model gives it
         * (`"walk.bin"`), or `null` when there is none.
         *
         * Blender writes both (File, Export, glTF 2.0); `.glb` is the one to take. Read are
         * triangle meshes with their normals, the base colour of their materials and their
         * vertex colours, the node tree, skins (up to 32 bones a vertex), morph targets
         * (shape keys), and animations of position, rotation, scale and morph weights, stepped,
         * linear or as cubic splines, and the scene's [cameras] and lights
         * ([ModelPose.lighting]; Blender writes both when "Cameras" and "Punctual Lights" are
         * ticked). Cameras without perspective are left out; meshes packed with Draco or meshopt
         * are refused.
         *
         * A material's picture (its base colour texture) gives each vertex the colour at the
         * place it points to; one that shows more between them, a painted skin, is drawn on
         * the triangles as well. The picture is in the file, or beside it and asked from
         * [resource] like a buffer. PNG, JPEG and WebP are read on every platform; a
         * picture that is missing or cannot be read is left out and the material keeps its colour.
         *
         * @throws ModelFormatException when the file is not glTF 2.0 or is broken
         */
        fun gltf(bytes: ByteArray, resource: ((uri: String) -> ByteArray?)? = null): Model3D = GltfReader(bytes, resource).read()

        /** [gltf] with its own way to [decode] a picture's bytes, for tests on platforms that have none. */
        internal fun gltf(bytes: ByteArray, resource: ((uri: String) -> ByteArray?)?, decode: (ByteArray) -> TexturePixels?): Model3D =
            GltfReader(bytes, resource, decode).read()
    }
}

/**
 * A camera that stands in the scene of a [Model3D]'s file: how the artist framed it. It hangs on
 * a node like the meshes do, so it goes where an animation takes it: [ModelPose.camera] says
 * where it is.
 */
class ModelCamera internal constructor(
    /** What the camera is called in the 3D program. */
    val name: String,
    /** The angle from the top of its picture to the bottom, in degrees. */
    val fieldOfView: Float,
    /** The width of its picture over the height, or 0 when the file does not say. */
    val aspect: Float,
    internal val near: Float,
    internal val far: Float,
    internal val node: Int,
) {
    override fun toString(): String = "ModelCamera($name, $fieldOfView°)"
}

/**
 * A light as the file has it: a [sun], in lux, or a lamp, in candela; its colour's largest part is
 * 1. A lamp with an [angle] shines in a cone that wide, in degrees, and fades towards its rim
 * over the [softness] of the way there.
 */
internal class ModelLight(
    val node: Int, val sun: Boolean, val red: Float, val green: Float, val blue: Float, val strength: Float, val range: Float,
    val angle: Float = 0f, val softness: Float = 0f,
)

/** A light as a scene takes it: a sun when [reach] is 0, else a lamp that reaches so far, in the file's units. */
internal class ShownLight(val node: Int, val color: Color, val reach: Float, val angle: Float = 0f, val softness: Float = 0f)

/** One animation of a [Model3D]: its [name] in the file and how long it runs, in seconds. */
class ModelAnimation internal constructor(
    val name: String,
    val duration: Float,
    internal val channels: Array<ModelChannel>,
) {
    internal var owner: Model3D? = null

    /**
     * Whether this animation and [other], of the same model, move a node in common. Blender
     * writes one animation for each object's action: where none of them share a node they are
     * the parts of one scene and belong together, each `animate`d in turn on the same pose;
     * where they do (a walk and a jump of one figure) they are for playing one at a time.
     */
    fun sharesNodesWith(other: ModelAnimation): Boolean = channels.any { mine -> other.channels.any { it.node == mine.node } }

    override fun toString(): String = "ModelAnimation($name, $duration s)"
}

/**
 * How a [Model3D] stands at a moment: where each of its nodes is, and with that the shape of the
 * meshes its skeletons bend. It starts at [rest]; [animate] moves it to a time of an animation,
 * and [Scene3DScope.model] draws it. A pose is kept and changed in place: moving it writes
 * into arrays it has, and what did not change since the last frame is not worked out again.
 * Neither is a pose of which nothing moved by a quarter of a pixel of the screen since it was
 * last worked out, as in most frames of somebody who breathes in their sleep: it is drawn as it
 * was until what it moved adds up to that.
 *
 * Two animations at once are a mix: `pose.rest().animate(walk, t).animate(wave, t, weight =
 * 0.5f)` walks and half waves; a weight that goes from 0 to 1 over a few frames fades from one
 * to the other.
 */
class ModelPose internal constructor(
    /** The model this is a pose of. */
    val model: Model3D,
) {
    private val nodes = model.nodes

    // Per node: translation, rotation (x, y, z, w) and scale now, and as last worked out.
    private val local = FloatArray(nodes.size * TRS)
    private val applied = FloatArray(nodes.size * TRS)
    // Per node: its place in the model, a 4x4 matrix in columns.
    private var world = FloatArray(nodes.size * 16)
    private val morph = Array(nodes.size) { nodes[it].weights.copyOf() }
    private val appliedMorph = Array(nodes.size) { FloatArray(nodes[it].weights.size) }
    // Per skin: each joint's place times its inverse bind matrix.
    private var palettes = Array(model.skins.size) { FloatArray(16 * model.skins[it].joints.size) }
    // The same two for how it is to stand next, while it is found out whether that shows.
    private var nextWorld = FloatArray(0)
    private var nextPalettes = palettes
    // Per node and part: a mesh of this pose's own where bones or morph targets shape it.
    private val shaped: Array<Array<Mesh?>> = Array(nodes.size) { n ->
        val node = nodes[n]
        Array(node.parts.size) { p ->
            val part = node.parts[p]
            if ((part.joints != null && node.skin >= 0) || part.targets != null) Mesh().add(part.mesh) else null
        }
    }
    private val places = Array(nodes.size) { if (nodes[it].parts.isNotEmpty()) Transform3D() else null }
    private val matrix = FloatArray(16)
    private val sample = FloatArray(max(4, nodes.maxOfOrNull { it.weights.size } ?: 0))
    private var worked = false

    init {
        rest()
    }

    /** Puts every node back where the file has it; returns the pose. */
    fun rest(): ModelPose = apply {
        for (i in nodes.indices) {
            nodes[i].rest.copyInto(local, i * TRS)
            nodes[i].weights.copyInto(morph[i])
        }
    }

    /**
     * Moves the nodes that [animation] moves to where they are [seconds] into it; the others
     * stay. With [loop] it starts again at its end, without it it stops there. A [weight]
     * below 1 goes only that part of the way from where the nodes are now, which mixes
     * animations (see [ModelPose]). Returns the pose.
     */
    fun animate(animation: ModelAnimation, seconds: Float, loop: Boolean = true, weight: Float = 1f): ModelPose = apply {
        require(animation.owner === model) { "The animation ${animation.name} belongs to another model" }
        if (weight <= 0f || seconds.isNaN()) return@apply
        val length = animation.duration
        val t = when {
            length <= 0f -> 0f
            loop -> { val r = seconds % length; if (r < 0f) r + length else r }
            seconds < 0f -> 0f
            seconds > length -> length
            else -> seconds
        }
        val w = min(1f, weight)
        val out = sample
        for (channel in animation.channels) {
            if (!channel.sample(t, out)) continue
            val at = channel.node * TRS
            when (channel.path) {
                ModelChannel.TRANSLATION -> for (k in 0 until 3) local[at + k] += (out[k] - local[at + k]) * w
                ModelChannel.SCALE -> for (k in 0 until 3) local[at + 7 + k] += (out[k] - local[at + 7 + k]) * w
                ModelChannel.ROTATION ->
                    if (w >= 1f) {
                        for (k in 0 until 4) local[at + 3 + k] = out[k]
                    } else {
                        slerp(local, at + 3, out, 0, w, local, at + 3)
                    }
                else -> {
                    val weights = morph[channel.node]
                    for (k in 0 until min(weights.size, channel.width)) weights[k] += (out[k] - weights[k]) * w
                }
            }
        }
    }

    /**
     * Writes where the node called [name] is in the model into [into], and says whether there
     * is such a node: to put something of one's own where a part of the model is (a hat on
     * the head's bone), `mesh(hat, place.set(whereTheModelIs).multiply(headPlace))`.
     */
    fun nodeTransform(name: String, into: Transform3D): Boolean {
        val index = nodes.indexOfFirst { it.name == name }
        if (index < 0) return false
        update()
        world.copyInto(into.m, 0, index * 16, index * 16 + 16)
        return true
    }

    /**
     * What [camera], one of the model's [cameras][Model3D.cameras], sees in this pose. [placed]
     * is the transform the model is drawn with, if there is one: the camera stands in the model
     * and moves along.
     *
     * A canvas wider than the camera's picture shows more at its sides. Give the canvas's width
     * over its height as [aspect] and one that is narrower shows more above and below, where it
     * would cut off the sides of what the artist framed.
     *
     * ```
     * canvas({ sizeFull() }) {
     *     scene3d(pose.camera(room.cameras[0], aspect = width / height), pose.lighting()) { model(pose) }
     * }
     * ```
     */
    fun camera(camera: ModelCamera, placed: Transform3D? = null, aspect: Float = 0f): Camera {
        require(camera in model.cameras) { "The camera ${camera.name} belongs to another model" }
        update()
        val place = placeOf(camera.node, placed)
        val eye = Point3D(place[12], place[13], place[14])
        var angle = camera.fieldOfView
        if (aspect > 0f && camera.aspect > aspect) {
            angle = max(angle, min(MAX_ANGLE, 2f * atan(tan(angle * HALF_RADIANS) * camera.aspect / aspect) / (2f * HALF_RADIANS)))
        }
        // It looks along its own -z, with y up. Its node's size does not count, the drawing's does.
        val size = sizeIn(placed)
        val near = max(camera.near * size, SMALLEST_NEAR)
        val ahead = length(place[8], place[9], place[10]).let { if (it > 0f) 1f / it else 0f }
        return Camera(
            eye, Point3D(eye.x - place[8] * ahead, eye.y - place[9] * ahead, eye.z - place[10] * ahead), angle,
            near, max(camera.far * size, near * 2f), Point3D(place[4], place[5], place[6]),
        )
    }

    /**
     * The light the file brings, as it shines in this pose: its suns and lamps in place of those
     * of [base], which gives the rest, the dim light everywhere, the fog, how the shadows look.
     * Without lights in the file ([Model3D.hasLights]) it is [base]. [placed] is the transform
     * the model is drawn with, if there is one; the lights move along.
     *
     * A file's lights have no upper end, a scene's do: together they are as bright as white light
     * at the middle of the model, each with its share; with spots, which are [SpotLight]s here,
     * where the most light falls, the middle or the end of a spot's cone. The strongest of its
     * suns casts the shadows, or in a scene with lamps alone the strongest lamp, as if it were far
     * away. Blender leaves area lights out of the file.
     */
    fun lighting(base: Lighting = Lighting.Default, placed: Transform3D? = null): Lighting {
        val lights = model.lights
        if (lights.isEmpty()) return base
        update()
        val x = (model.min.x + model.max.x) / 2f
        val y = (model.min.y + model.max.y) / 2f
        val z = (model.min.z + model.max.z) / 2f
        val middle = Point3D(x, y, z).let { if (placed == null) it else placed.apply(it) }
        val size = sizeIn(placed)
        val main = lights.firstOrNull { it.reach == 0f }
        var direction = Point3D(0f, 1f, 0f)
        val lamps = ArrayList<PointLight>(lights.size)
        for (light in lights) {
            val place = placeOf(light.node, placed)
            if (light.reach > 0f) {
                val at = Point3D(place[12], place[13], place[14])
                if (main == null && lamps.isEmpty()) direction = Point3D(at.x - middle.x, at.y - middle.y, at.z - middle.z)
                lamps += if (light.angle > 0f) {
                    // A spot shines along its own -z, as a sun does.
                    val ahead = Point3D(at.x - place[8], at.y - place[9], at.z - place[10])
                    SpotLight(at, ahead, light.color, light.reach * size, light.angle, light.softness)
                } else {
                    PointLight(at, light.color, light.reach * size)
                }
                continue
            }
            // A sun shines along its own -z, so from its z.
            val from = Point3D(place[8], place[9], place[10])
            if (light === main) {
                direction = from
            } else {
                // A scene has one sun. A lamp from so far away that its light comes from one side
                // everywhere, and reaching so far that it does not fade on the way, is another.
                val length = from.length
                if (length == 0f) continue
                val away = FAR_AWAY * size * max(1f, length(model.max.x - x, model.max.y - y, model.max.z - z)) / length
                lamps += PointLight(
                    Point3D(middle.x + from.x * away, middle.y + from.y * away, middle.z + from.z * away), light.color, away * length * FAR_AWAY,
                )
            }
        }
        return Lighting(direction, main?.color ?: Color.Black, base.ambient, lamps, base.fog, base.shadows, base.surroundings, base.finishes)
    }

    /** Where node [node] is, in the scene the model is drawn into by [placed]; one array, written anew each time. */
    private fun placeOf(node: Int, placed: Transform3D?): FloatArray {
        if (placed == null) world.copyInto(matrix, 0, node * 16, node * 16 + 16) else multiply(placed.m, 0, world, node * 16, matrix, 0)
        return matrix
    }

    /** How long one of the model's units is in the scene. */
    private fun sizeIn(placed: Transform3D?): Float {
        val m = placed?.m ?: return 1f
        return max(length(m[0], m[1], m[2]), max(length(m[4], m[5], m[6]), length(m[8], m[9], m[10])))
    }

    /** Writes where node [node] is in the model into [into]. */
    internal fun world(node: Int, into: FloatArray) {
        update()
        world.copyInto(into, 0, node * 16, node * 16 + 16)
    }

    /** The mesh of part [part] of node [node] as this pose draws it; for tests. */
    internal fun mesh(node: Int, part: Int): Mesh {
        update()
        return shaped[node][part] ?: nodes[node].parts[part].mesh
    }

    /** The mesh of part [part] of node [node] as this pose has it, and in [spot] where that is in the model. */
    internal fun placed(node: Int, part: Int, spot: Transform3D): Mesh {
        val mesh = mesh(node, part)
        // Bones put it where it is; anything else hangs on its node.
        if (nodes[node].parts[part].joints != null && nodes[node].skin >= 0) spot.reset() else world.copyInto(spot.m, 0, node * 16, node * 16 + 16)
        return mesh
    }

    /** Works out the nodes' places and the shaped meshes, if anything moved since the last time. */
    internal fun update() {
        if (worked && unchanged()) return
        place(world, palettes)
        shape()
    }

    // Works out where the nodes are and what the bones do, into [world] and [palettes].
    private fun place(world: FloatArray, palettes: Array<FloatArray>) {
        val m = matrix
        for (i in nodes.indices) {
            compose(local, i * TRS, m)
            val parent = nodes[i].parent
            if (parent < 0) m.copyInto(world, i * 16) else multiply(world, parent * 16, m, 0, world, i * 16)
        }
        for (s in palettes.indices) {
            val skin = model.skins[s]
            val palette = palettes[s]
            for (j in skin.joints.indices) multiply(world, skin.joints[j] * 16, skin.inverseBind, j * 16, palette, j * 16)
        }
    }

    // Shapes the meshes as [world] and [palettes] say.
    private fun shape() {
        local.copyInto(applied)
        for (i in nodes.indices) morph[i].copyInto(appliedMorph[i])
        for (n in nodes.indices) {
            val meshes = shaped[n]
            for (p in meshes.indices) shape(n, nodes[n].parts[p], meshes[p] ?: continue)
        }
        worked = true
    }

    /**
     * [update] for drawing the pose into [scope] at [transform], which may leave it as it was
     * last worked out where nobody can see the difference.
     */
    private fun updateFor(scope: Scene3DScope, transform: Transform3D?) {
        if (!worked || model.grips.morphed) return update()
        if (unchanged()) return
        if (nextWorld.isEmpty()) {
            nextWorld = FloatArray(world.size)
            nextPalettes = Array(palettes.size) { FloatArray(palettes[it].size) }
        }
        place(nextWorld, nextPalettes)
        if (!showsMove(scope, transform)) return
        val world = world; val palettes = palettes
        this.world = nextWorld; this.palettes = nextPalettes
        nextWorld = world; nextPalettes = palettes
        shape()
    }

    // Whether anything is seen to move in [scope] when the pose goes on to what comes next.
    private fun showsMove(scope: Scene3DScope, transform: Transform3D?): Boolean {
        val size = if (transform == null) 1f else stretch(transform.m, 0)
        val grips = model.grips
        for (n in nodes.indices) {
            if (grips.nodes[n * 4 + 3] >= 0f && showsMove(scope, transform, size, world, nextWorld, n * 16, grips.nodes, n * 4)) return true
        }
        for (s in palettes.indices) {
            val now = palettes[s]
            val next = nextPalettes[s]
            val balls = grips.bones[s]
            for (j in 0 until balls.size / 4) {
                if (balls[j * 4 + 3] >= 0f && showsMove(scope, transform, size, now, next, j * 16, balls, j * 4)) return true
            }
        }
        return false
    }

    // Whether that is so for the ball at [b] in [balls], which the matrix at [at] in [now] moves
    // now and the one in [next] is to. Its middle goes a way, and what is around that at most as
    // much further as the ball is large times what the difference of the two makes of a length.
    // A vertex between several bones goes no further than the one that would take it furthest.
    private fun showsMove(
        scope: Scene3DScope, transform: Transform3D?, size: Float, now: FloatArray, next: FloatArray, at: Int, balls: FloatArray, b: Int,
    ): Boolean {
        val d = matrix
        var same = true
        for (i in 0 until 16) {
            d[i] = next[at + i] - now[at + i]
            if (d[i] != 0f) same = false
        }
        if (same) return false
        val x = balls[b]; val y = balls[b + 1]; val z = balls[b + 2]; val radius = balls[b + 3]
        val dx = d[0] * x + d[4] * y + d[8] * z + d[12]
        val dy = d[1] * x + d[5] * y + d[9] * z + d[13]
        val dz = d[2] * x + d[6] * y + d[10] * z + d[14]
        val way = sqrt(dx * dx + dy * dy + dz * dz) + radius * stretch(d, 0)
        return scope.shows(
            way * size, transform,
            now[at] * x + now[at + 4] * y + now[at + 8] * z + now[at + 12],
            now[at + 1] * x + now[at + 5] * y + now[at + 9] * z + now[at + 13],
            now[at + 2] * x + now[at + 6] * y + now[at + 10] * z + now[at + 14],
            radius * stretch(now, at) * size,
        )
    }

    private fun unchanged(): Boolean {
        for (i in local.indices) if (local[i] != applied[i]) return false
        for (n in morph.indices) {
            val now = morph[n]
            val before = appliedMorph[n]
            for (k in now.indices) if (now[k] != before[k]) return false
        }
        return true
    }

    /** Writes the vertices of [part] of node [n], moved by its morph targets and bones, into [out]. */
    private fun shape(n: Int, part: ModelPart, out: Mesh) {
        val source = part.mesh
        val from = source.positions
        val fromNormals = source.normals
        val to = out.positions
        val toNormals = out.normals
        val targets = part.targets
        val targetNormals = part.targetNormals
        val weights = morph[n]
        val joints = part.joints
        val influence = part.weights
        val skin = nodes[n].skin
        val palette = if (joints != null && influence != null && skin >= 0) palettes[skin] else null
        val own = n * 16
        val bones = if (palette != null) part.bones else 0
        for (v in 0 until source.vertexCount) {
            val at = v * 3
            var x = from[at]; var y = from[at + 1]; var z = from[at + 2]
            var nx = fromNormals[at]; var ny = fromNormals[at + 1]; var nz = fromNormals[at + 2]
            if (targets != null) {
                for (k in 0 until min(targets.size, weights.size)) {
                    val w = weights[k]
                    if (w == 0f) continue
                    val delta = targets[k]
                    x += delta[at] * w; y += delta[at + 1] * w; z += delta[at + 2] * w
                    val turn = targetNormals?.get(k) ?: continue
                    nx += turn[at] * w; ny += turn[at + 1] * w; nz += turn[at + 2] * w
                }
            }
            if (palette != null) {
                // The bones' matrices mixed by their weights; only the three rows that move a point.
                var a0 = 0f; var a1 = 0f; var a2 = 0f
                var a4 = 0f; var a5 = 0f; var a6 = 0f
                var a8 = 0f; var a9 = 0f; var a10 = 0f
                var a12 = 0f; var a13 = 0f; var a14 = 0f
                var total = 0f
                for (k in v * bones until v * bones + bones) {
                    val w = influence!![k]
                    if (w == 0f) continue
                    val j = joints!![k] * 16
                    a0 += palette[j] * w; a1 += palette[j + 1] * w; a2 += palette[j + 2] * w
                    a4 += palette[j + 4] * w; a5 += palette[j + 5] * w; a6 += palette[j + 6] * w
                    a8 += palette[j + 8] * w; a9 += palette[j + 9] * w; a10 += palette[j + 10] * w
                    a12 += palette[j + 12] * w; a13 += palette[j + 13] * w; a14 += palette[j + 14] * w
                    total += w
                }
                if (total == 0f) {
                    // No bone holds this vertex: it stays on its node.
                    a0 = world[own]; a1 = world[own + 1]; a2 = world[own + 2]
                    a4 = world[own + 4]; a5 = world[own + 5]; a6 = world[own + 6]
                    a8 = world[own + 8]; a9 = world[own + 9]; a10 = world[own + 10]
                    a12 = world[own + 12]; a13 = world[own + 13]; a14 = world[own + 14]
                }
                val px = x; val py = y; val pz = z
                x = a0 * px + a4 * py + a8 * pz + a12
                y = a1 * px + a5 * py + a9 * pz + a13
                z = a2 * px + a6 * py + a10 * pz + a14
                val qx = nx; val qy = ny; val qz = nz
                nx = a0 * qx + a4 * qy + a8 * qz
                ny = a1 * qx + a5 * qy + a9 * qz
                nz = a2 * qx + a6 * qy + a10 * qz
            }
            to[at] = x; to[at + 1] = y; to[at + 2] = z
            // The lighting counts on normals of length 1.
            val l = nx * nx + ny * ny + nz * nz
            if (l > 0f) {
                val k = 1f / sqrt(l)
                toNormals[at] = nx * k; toNormals[at + 1] = ny * k; toNormals[at + 2] = nz * k
            }
        }
        out.moved()
    }

    /** Draws the pose into [scope]; see [Scene3DScope.model]. */
    internal fun draw(scope: Scene3DScope, transform: Transform3D?, lit: Boolean, layer: Int, castsShadow: Boolean) {
        updateFor(scope, transform)
        for (n in nodes.indices) {
            val node = nodes[n]
            if (!node.drawn || node.parts.isEmpty()) continue
            val place = places[n]!!
            if (transform == null) place.reset() else place.set(transform)
            place.multiply(world, n * 16)
            for (p in node.parts.indices) {
                val part = node.parts[p]
                val own = shaped[n][p]
                if (own != null && part.joints != null && node.skin >= 0) {
                    // Its bones already put it where it is in the model.
                    scope.mesh(own, transform, lit && part.lit, layer, castsShadow)
                } else {
                    scope.mesh(own ?: part.mesh, place, lit && part.lit, layer, castsShadow)
                }
            }
        }
    }

    /**
     * Writes the box around the model as it stands into the first six numbers of [box]: the
     * corner with the smallest x, y and z, then the one with the largest. `false`, and [box] as
     * it was, when the model draws nothing. It looks at every vertex: a camera that must see all
     * of an animation asks at some moments of it once, not in every frame.
     */
    fun bounds(box: FloatArray): Boolean {
        require(box.size >= 6) { "A box takes 6 numbers, not ${box.size}" }
        update()
        var any = false
        for (n in nodes.indices) {
            val node = nodes[n]
            if (!node.drawn) continue
            for (p in node.parts.indices) {
                val part = node.parts[p]
                val own = shaped[n][p]
                val bent = own != null && part.joints != null && node.skin >= 0
                val mesh = own ?: part.mesh
                val at = n * 16
                for (v in 0 until mesh.vertexCount) {
                    var x = mesh.positions[v * 3]; var y = mesh.positions[v * 3 + 1]; var z = mesh.positions[v * 3 + 2]
                    if (!bent) {
                        val px = x; val py = y; val pz = z
                        x = world[at] * px + world[at + 4] * py + world[at + 8] * pz + world[at + 12]
                        y = world[at + 1] * px + world[at + 5] * py + world[at + 9] * pz + world[at + 13]
                        z = world[at + 2] * px + world[at + 6] * py + world[at + 10] * pz + world[at + 14]
                    }
                    if (!any) {
                        box[0] = x; box[1] = y; box[2] = z; box[3] = x; box[4] = y; box[5] = z
                        any = true
                    } else {
                        if (x < box[0]) box[0] = x else if (x > box[3]) box[3] = x
                        if (y < box[1]) box[1] = y else if (y > box[4]) box[4] = y
                        if (z < box[2]) box[2] = z else if (z > box[5]) box[5] = z
                    }
                }
            }
        }
        return any
    }

    internal companion object {
        /** Numbers per node: a translation, a rotation as a quaternion (x, y, z, w) and a scale. */
        const val TRS = 10

        /** Half a degree in radians: half of an angle given in degrees. */
        private const val HALF_RADIANS = 0.008726646f

        /** The widest a camera gets to show all of what was framed on a narrow canvas, in degrees. */
        private const val MAX_ANGLE = 150f
        private const val SMALLEST_NEAR = 1e-5f

        /** How many times the model's size away a second sun is put, as a lamp. */
        private const val FAR_AWAY = 1000f
    }
}

/**
 * Draws [pose] of a model, placed by [transform] (none: where the file has it, with its y axis
 * up and one unit a metre, as glTF says). [lit], [layer] and [castsShadow] are those of [mesh];
 * parts whose material says it is not shaded (an emission in Blender) show their own colour
 * either way. Each of the model's parts is a mesh of the scene, so what stands still between
 * two frames is not worked out again.
 */
fun Scene3DScope.model(pose: ModelPose, transform: Transform3D? = null, lit: Boolean = true, layer: Int = 0, castsShadow: Boolean = false) {
    pose.draw(this, transform, lit, layer, castsShadow)
}

/** Draws [model] as it stands in its file, without a pose of one's own; see the other [model]. */
fun Scene3DScope.model(model: Model3D, transform: Transform3D? = null, lit: Boolean = true, layer: Int = 0, castsShadow: Boolean = false) {
    model.still.draw(this, transform, lit, layer, castsShadow)
}

// ---------------------------------------------------------------------------------------------
// What a model is made of
// ---------------------------------------------------------------------------------------------

internal class ModelNode(
    val name: String,
    /** The node this one hangs on, which comes before it, or -1. */
    val parent: Int,
    /** Where it is on its parent in the file: [ModelPose.TRS] numbers. */
    val rest: FloatArray,
    val parts: Array<ModelPart>,
    /** The skin that bends its parts, or -1. */
    val skin: Int,
    /** How much of each morph target shows in the file. */
    val weights: FloatArray,
    /** Whether it belongs to the scene the file shows. */
    val drawn: Boolean,
) {
    fun with(parts: Array<ModelPart>) = ModelNode(name, parent, rest, parts, skin, weights, drawn)
}

/** One mesh of a node, in one material. */
internal class ModelPart(
    val mesh: Mesh,
    val lit: Boolean,
    /** Per vertex [bones] joints of the node's skin, and how much each holds it; or none. */
    val joints: IntArray?,
    val weights: FloatArray?,
    /** Per morph target what it adds to each vertex's position, and to its normal if it says. */
    val targets: Array<FloatArray>?,
    val targetNormals: Array<FloatArray?>?,
) {
    /** How many places for a joint each vertex has: as many as hold the one with the most. */
    val bones: Int get() = if (joints == null || mesh.vertexCount == 0) 0 else joints.size / mesh.vertexCount

    fun with(mesh: Mesh) = ModelPart(mesh, lit, joints, weights, targets, targetNormals)
}

/**
 * What each node of [model] and each bone of its skins moves, as the balls around those
 * vertices before anything moves them: four numbers each, the middle and the radius, which is
 * negative where there are none.
 */
internal class ModelGrips(model: Model3D) {
    val nodes = FloatArray(model.nodes.size * 4)
    val bones = Array(model.skins.size) { FloatArray(model.skins[it].joints.size * 4) }

    /** Whether morph targets move vertices too, of which the balls know nothing. */
    val morphed = model.nodes.any { node -> node.parts.any { it.targets != null } }

    init {
        // The boxes first, for the middles, then how far the vertices are from those.
        val nodeBoxes = FloatArray(model.nodes.size * 6)
        val boneBoxes = Array(model.skins.size) { FloatArray(model.skins[it].joints.size * 6) }
        for (boxes in listOf(nodeBoxes, *boneBoxes)) for (i in boxes.indices) boxes[i] = if (i % 6 < 3) Float.MAX_VALUE else -Float.MAX_VALUE
        each(model) { skin, at, x, y, z ->
            val box = if (skin < 0) nodeBoxes else boneBoxes[skin]
            val b = at * 6
            box[b] = min(box[b], x); box[b + 1] = min(box[b + 1], y); box[b + 2] = min(box[b + 2], z)
            box[b + 3] = max(box[b + 3], x); box[b + 4] = max(box[b + 4], y); box[b + 5] = max(box[b + 5], z)
        }
        fun middles(boxes: FloatArray, balls: FloatArray) {
            for (i in 0 until balls.size / 4) {
                balls[i * 4 + 3] = if (boxes[i * 6] <= boxes[i * 6 + 3]) 0f else -1f
                if (balls[i * 4 + 3] == 0f) for (k in 0 until 3) balls[i * 4 + k] = (boxes[i * 6 + k] + boxes[i * 6 + 3 + k]) / 2f
            }
        }
        middles(nodeBoxes, nodes)
        for (s in bones.indices) middles(boneBoxes[s], bones[s])
        each(model) { skin, at, x, y, z ->
            val balls = if (skin < 0) nodes else bones[skin]
            val dx = x - balls[at * 4]; val dy = y - balls[at * 4 + 1]; val dz = z - balls[at * 4 + 2]
            balls[at * 4 + 3] = max(balls[at * 4 + 3], sqrt(dx * dx + dy * dy + dz * dz))
        }
    }

    // Every vertex of the model with each of what moves it: a bone of a skin, or with -1 for the
    // skin its node.
    private inline fun each(model: Model3D, take: (skin: Int, at: Int, x: Float, y: Float, z: Float) -> Unit) {
        for (n in model.nodes.indices) {
            val node = model.nodes[n]
            if (!node.drawn) continue
            for (part in node.parts) {
                val places = part.mesh.positions
                val joints = part.joints
                val weights = part.weights
                val bent = joints != null && weights != null && node.skin >= 0
                for (v in 0 until part.mesh.vertexCount) {
                    val x = places[v * 3]; val y = places[v * 3 + 1]; val z = places[v * 3 + 2]
                    var held = false
                    if (bent) for (k in v * part.bones until (v + 1) * part.bones) {
                        if (weights!![k] == 0f) continue
                        held = true
                        take(node.skin, joints!![k], x, y, z)
                    }
                    if (!held) take(-1, n, x, y, z)
                }
            }
        }
    }
}

internal class ModelSkin(
    /** The nodes that are its bones. */
    val joints: IntArray,
    /** Per bone, the matrix that takes a vertex from the mesh to the bone as it was bound. */
    val inverseBind: FloatArray,
)

/** The keys of one property of one node. */
internal class ModelChannel(
    val node: Int,
    val path: Int,
    val times: FloatArray,
    val values: FloatArray,
    val interpolation: Int,
    /** Numbers per key: 3, 4 for a rotation, or the count of morph targets. */
    val width: Int,
) {
    /** Writes the value at [t] seconds into [out]; false without keys. */
    fun sample(t: Float, out: FloatArray): Boolean {
        val count = times.size
        if (count == 0) return false
        val cubic = interpolation == CUBIC
        val stride = if (cubic) width * 3 else width
        val value = if (cubic) width else 0
        // The last key at or before t.
        var k = 0
        if (t >= times[count - 1]) {
            k = count - 1
        } else if (t > times[0]) {
            var low = 0
            var high = count - 1
            while (high - low > 1) {
                val middle = (low + high) ushr 1
                if (times[middle] <= t) low = middle else high = middle
            }
            k = low
        }
        if (k == count - 1 || t <= times[0] || interpolation == STEP) {
            for (i in 0 until width) out[i] = values[k * stride + value + i]
            return true
        }
        val span = times[k + 1] - times[k]
        val f = if (span > 0f) (t - times[k]) / span else 0f
        if (cubic) {
            // A Hermite spline through the keys, each with a tangent in and one out.
            val f2 = f * f
            val f3 = f2 * f
            val h00 = 2f * f3 - 3f * f2 + 1f
            val h10 = (f3 - 2f * f2 + f) * span
            val h01 = -2f * f3 + 3f * f2
            val h11 = (f3 - f2) * span
            val a = k * stride
            val b = (k + 1) * stride
            for (i in 0 until width) {
                out[i] = h00 * values[a + width + i] + h10 * values[a + 2 * width + i] +
                    h01 * values[b + width + i] + h11 * values[b + i]
            }
            if (path == ROTATION) normalize4(out)
        } else if (path == ROTATION) {
            slerp(values, k * stride, values, (k + 1) * stride, f, out, 0)
        } else {
            for (i in 0 until width) {
                val from = values[k * stride + i]
                out[i] = from + (values[(k + 1) * stride + i] - from) * f
            }
        }
        return true
    }

    companion object {
        const val TRANSLATION = 0
        const val ROTATION = 1
        const val SCALE = 2
        const val WEIGHTS = 3

        const val LINEAR = 0
        const val STEP = 1
        const val CUBIC = 2
    }
}

// ---------------------------------------------------------------------------------------------
// Quaternions and matrices in arrays
// ---------------------------------------------------------------------------------------------

private fun length(x: Float, y: Float, z: Float): Float = sqrt(x * x + y * y + z * z)

private fun normalize4(q: FloatArray) {
    val l = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
    if (l > 0f) {
        val k = 1f / l
        q[0] *= k; q[1] *= k; q[2] *= k; q[3] *= k
    } else {
        q[0] = 0f; q[1] = 0f; q[2] = 0f; q[3] = 1f
    }
}

/**
 * The rotation the part [t] of the way from the quaternion at [ao] of [a] to the one at [bo] of
 * [b], the short way round and at an even speed, into [out] at [oo] (which may be [a]'s).
 */
private fun slerp(a: FloatArray, ao: Int, b: FloatArray, bo: Int, t: Float, out: FloatArray, oo: Int) {
    val ax = a[ao]; val ay = a[ao + 1]; val az = a[ao + 2]; val aw = a[ao + 3]
    var bx = b[bo]; var by = b[bo + 1]; var bz = b[bo + 2]; var bw = b[bo + 3]
    var dot = ax * bx + ay * by + az * bz + aw * bw
    if (dot < 0f) {
        // The same turn the other way round the sphere: take the short one.
        dot = -dot; bx = -bx; by = -by; bz = -bz; bw = -bw
    }
    val fa: Float
    val fb: Float
    if (dot > 0.9995f) {
        // Nearly the same: a straight mix is as good and does not divide by nothing.
        fa = 1f - t
        fb = t
    } else {
        val angle = acos(dot)
        val over = 1f / sin(angle)
        fa = sin((1f - t) * angle) * over
        fb = sin(t * angle) * over
    }
    val x = ax * fa + bx * fb
    val y = ay * fa + by * fb
    val z = az * fa + bz * fb
    val w = aw * fa + bw * fb
    val l = sqrt(x * x + y * y + z * z + w * w)
    val k = if (l > 0f) 1f / l else 0f
    out[oo] = x * k; out[oo + 1] = y * k; out[oo + 2] = z * k; out[oo + 3] = if (l > 0f) w * k else 1f
}

/** The matrix of the translation, rotation and scale at [at] of [trs], into [into]. */
private fun compose(trs: FloatArray, at: Int, into: FloatArray) {
    val x = trs[at + 3]; val y = trs[at + 4]; val z = trs[at + 5]; val w = trs[at + 6]
    val sx = trs[at + 7]; val sy = trs[at + 8]; val sz = trs[at + 9]
    val xx = x * x; val yy = y * y; val zz = z * z
    val xy = x * y; val xz = x * z; val yz = y * z
    val wx = w * x; val wy = w * y; val wz = w * z
    into[0] = (1f - 2f * (yy + zz)) * sx
    into[1] = 2f * (xy + wz) * sx
    into[2] = 2f * (xz - wy) * sx
    into[3] = 0f
    into[4] = 2f * (xy - wz) * sy
    into[5] = (1f - 2f * (xx + zz)) * sy
    into[6] = 2f * (yz + wx) * sy
    into[7] = 0f
    into[8] = 2f * (xz + wy) * sz
    into[9] = 2f * (yz - wx) * sz
    into[10] = (1f - 2f * (xx + yy)) * sz
    into[11] = 0f
    into[12] = trs[at]; into[13] = trs[at + 1]; into[14] = trs[at + 2]
    into[15] = 1f
}

/** The matrix at [ao] of [a] times the one at [bo] of [b], into [out] at [oo]; [out] is neither. */
private fun multiply(a: FloatArray, ao: Int, b: FloatArray, bo: Int, out: FloatArray, oo: Int) {
    for (c in 0 until 4) {
        val b0 = b[bo + c * 4]; val b1 = b[bo + c * 4 + 1]; val b2 = b[bo + c * 4 + 2]; val b3 = b[bo + c * 4 + 3]
        for (r in 0 until 4) {
            out[oo + c * 4 + r] = a[ao + r] * b0 + a[ao + 4 + r] * b1 + a[ao + 8 + r] * b2 + a[ao + 12 + r] * b3
        }
    }
}

/**
 * Takes the 4x4 matrix [m] apart into a translation, a rotation and a scale at [at] of [trs],
 * as far as it is made of those; a matrix that also shears loses the shear.
 */
internal fun decompose(m: FloatArray, trs: FloatArray, at: Int) {
    trs[at] = m[12]; trs[at + 1] = m[13]; trs[at + 2] = m[14]
    var sx = sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
    val sy = sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6])
    val sz = sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10])
    // A mirror is a negative scale along one axis; x is as good as any.
    val determinant = m[0] * (m[5] * m[10] - m[9] * m[6]) - m[4] * (m[1] * m[10] - m[9] * m[2]) + m[8] * (m[1] * m[6] - m[5] * m[2])
    if (determinant < 0f) sx = -sx
    trs[at + 7] = sx; trs[at + 8] = sy; trs[at + 9] = sz
    val kx = if (sx != 0f) 1f / sx else 0f
    val ky = if (sy != 0f) 1f / sy else 0f
    val kz = if (sz != 0f) 1f / sz else 0f
    val r00 = m[0] * kx; val r10 = m[1] * kx; val r20 = m[2] * kx
    val r01 = m[4] * ky; val r11 = m[5] * ky; val r21 = m[6] * ky
    val r02 = m[8] * kz; val r12 = m[9] * kz; val r22 = m[10] * kz
    val trace = r00 + r11 + r22
    val x: Float
    val y: Float
    val z: Float
    val w: Float
    if (trace > 0f) {
        val s = sqrt(trace + 1f) * 2f
        w = s / 4f; x = (r21 - r12) / s; y = (r02 - r20) / s; z = (r10 - r01) / s
    } else if (r00 > r11 && r00 > r22) {
        val s = sqrt(1f + r00 - r11 - r22) * 2f
        w = (r21 - r12) / s; x = s / 4f; y = (r01 + r10) / s; z = (r02 + r20) / s
    } else if (r11 > r22) {
        val s = sqrt(1f + r11 - r00 - r22) * 2f
        w = (r02 - r20) / s; x = (r01 + r10) / s; y = s / 4f; z = (r12 + r21) / s
    } else {
        val s = sqrt(1f + r22 - r00 - r11) * 2f
        w = (r10 - r01) / s; x = (r02 + r20) / s; y = (r12 + r21) / s; z = s / 4f
    }
    val l = sqrt(x * x + y * y + z * z + w * w)
    if (l > 0f && abs(l - 1f) < 0.5f) {
        trs[at + 3] = x / l; trs[at + 4] = y / l; trs[at + 5] = z / l; trs[at + 6] = w / l
    } else {
        trs[at + 3] = 0f; trs[at + 4] = 0f; trs[at + 5] = 0f; trs[at + 6] = 1f
    }
}
