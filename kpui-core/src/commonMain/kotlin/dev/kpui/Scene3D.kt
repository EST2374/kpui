package dev.kpui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// ---------------------------------------------------------------------------------------------
// 3D in a canvas (K16): PaintScope.scene3d projects meshes into the scene as triangles.
// ---------------------------------------------------------------------------------------------

/**
 * Where a [PaintScope.scene3d] is seen from: a perspective camera at [position] looking at
 * [target], with [up] as the direction that is up on the canvas. [fieldOfView] is the angle
 * from the top of the canvas to its bottom, in degrees. Nothing nearer than [near] or further
 * than [far] is drawn.
 */
class Camera(
    val position: Point3D,
    val target: Point3D = Point3D.Origin,
    val fieldOfView: Float = 45f,
    val near: Float = 0.1f,
    val far: Float = 1000f,
    val up: Point3D = Point3D(0f, 1f, 0f),
) {
    init {
        require(near > 0f && far > near) { "A camera needs 0 < near < far, not $near and $far" }
        require(fieldOfView > 0f && fieldOfView < 180f) { "A field of view between 0° and 180°, not $fieldOfView" }
    }

    /**
     * How many pixels a unit of the scene takes on a canvas [height] px high, [distance] in
     * front of the camera, measured along the way it looks: to make a thing as large as
     * something drawn beside it in 2D, or to turn a drag in pixels into a way in the scene.
     */
    fun pixelsPerUnit(distance: Float, height: Float): Float =
        height / (2f * distance * tan(fieldOfView * PI.toFloat() / 360f))

    companion object {
        /**
         * A camera made from what it should show: the ball of [radius] around [center] fills
         * [into], a part of a canvas [width] × [height] px large (all of it unless said), with
         * the ball's middle in the middle of [into] and its rim at the nearer sides.
         *
         *     canvas({ sizeFull() }) {
         *         scene3d(Camera.framing(Point3D.Origin, 1f, width, height, yaw = 30f, pitch = 20f)) { mesh(house) }
         *     }
         *
         * The camera looks from [yaw] degrees round the upright axis (0 from the front, the
         * side of +z; 90 from the right, +x) and from [pitch] degrees above level ground,
         * between -90 and 90. With [into] away from the canvas's middle it is moved sideways
         * and still looks the same way, so that upright edges stay as upright as before; a
         * ball far from the middle is drawn a little wider than [into] there, as every wide
         * view stretches its sides.
         */
        fun framing(
            center: Point3D,
            radius: Float,
            width: Float,
            height: Float,
            into: Rect = Rect(0f, 0f, width, height),
            yaw: Float = 0f,
            pitch: Float = 0f,
            fieldOfView: Float = 45f,
        ): Camera {
            require(radius > 0f) { "A ball to show needs a radius above 0, not $radius" }
            require(pitch > -90f && pitch < 90f) { "A pitch between -90° and 90°, not $pitch" }
            require(width > 0f && height > 0f && into.width > 0f && into.height > 0f) { "A canvas and a part of it with a size, not $width × $height and $into" }
            // The canvas's height in pixels at a distance of 1, and the ball's radius on it.
            val focal = height / (2f * tan(fieldOfView * PI.toFloat() / 360f))
            val shown = min(into.width, into.height) / 2f
            // Its rim is where the lines of sight touch it, which is nearer than its middle.
            val depth = radius * sqrt(1f + (focal / shown) * (focal / shown))
            val turn = yaw * PI.toFloat() / 180f
            val tilt = pitch * PI.toFloat() / 180f
            // From the ball towards the camera, and the camera's right and up for that.
            val back = Point3D(sin(turn) * cos(tilt), sin(tilt), cos(turn) * cos(tilt))
            val right = Point3D(cos(turn), 0f, -sin(turn))
            val up = back cross right
            // Where the ball's middle should lie, from the canvas's middle, as lengths at its depth.
            val aside = (into.x + into.width / 2f - width / 2f) * depth / focal
            val below = (into.y + into.height / 2f - height / 2f) * depth / focal
            val position = center + back * depth - right * aside + up * below
            return Camera(position, position - back * depth, fieldOfView, near = max(depth - radius, depth / 100f) / 4f, far = depth * 100f)
        }
    }
}

/** A lamp at [position] that lights what is within [range] of it, less with distance. */
open class PointLight(val position: Point3D, val color: Color = Color.White, val range: Float = 10f)

/**
 * A lamp at [position] that shines towards [target] only: a reading lamp, a headlight, a
 * spotlight on a stage. It stands among the [Lighting.points] like any other lamp.
 *
 * [angle] is how wide its cone opens, from one side to the other, in degrees; at 180 it lights
 * everything in front of it. [softness] is how much of the way from the cone's rim to its middle
 * the light fades over: 0 has a sharp rim, 1 is bright in the middle only. How far it reaches is
 * its [range], not where the [target] is.
 *
 * The round spot it throws shows where the light is worked out: at each pixel of what has a
 * [Finish], else at the vertices, so a wall or floor has to be cut finer than the spot is large
 * ([Mesh.plane] takes a number of segments for this).
 */
class SpotLight(
    position: Point3D,
    val target: Point3D,
    color: Color = Color.White,
    range: Float = 10f,
    val angle: Float = 45f,
    val softness: Float = 0.2f,
) : PointLight(position, color, range) {
    init {
        require(angle > 0f && angle <= 180f) { "A spot opens by more than 0° and at most 180°, not $angle" }
        require(softness in 0f..1f) { "A spot's softness is between 0 and 1, not $softness" }
    }
}

/**
 * Air between the camera and what it sees: from [start] away from the camera on, colours fade
 * towards [color], and from [end] on they are [color]. Fog in the colour of the sky behind a
 * scene makes its far parts soft and light, as distance does outdoors.
 */
class Fog(val color: Color, val start: Float, val end: Float)

/**
 * The shadows that meshes cast ([Scene3DScope.mesh] with `castsShadow`): each mesh's outline as
 * the sun sees it, laid flat on the ground, the plane at height [groundY], along the light of
 * [Lighting.direction]. They darken what lies there towards [color], whose alpha is how dark:
 * all of them as one, so that where two overlap, or a mesh's parts do, it is no darker.
 *
 * They fall on that plane only, not on other meshes, and reach past a ground that ends before
 * them. As the sun sinks they grow (to at most [MAX_LENGTH] times the height of what casts
 * them) and fade, and with the sun below the horizon there are none. Fog fades them with the
 * ground under them.
 *
 * [softness] gives them a soft rim that fades outwards, as wide as [softness] times the height
 * of the edge that casts it: sharp where a thing touches the ground and softer the further
 * its shadow falls, as in daylight. 0 leaves the rims sharp. The rim follows the outline the
 * sun sees, edge by edge, each fading outwards: where an edge of that outline lies within the
 * shadow near its border (the eaves of a roof over a wall the sun shines on), a little of its
 * rim reaches past the border, which looks like the dark seam where a wall meets the ground.
 * A mesh's edges are found once, when it is first drawn with a rim after it changed.
 */
class CastShadows(val color: Color = Color(0x4D000000), val groundY: Float = 0f, val softness: Float = 0f) {
    companion object {
        /** How many times longer than its height a shadow gets with the sun low at most. */
        const val MAX_LENGTH = 8f
    }
}

/**
 * How a [PaintScope.scene3d] is lit, per vertex: [ambient] everywhere, a light from far away
 * (the sun or the moon) shining from [direction], so on what faces that way, in [color], and
 * the [points], lamps that light what is near them, all around or in a cone ([SpotLight]).
 * [fog] fades distant colours. A surface
 * gets its own colour times the light that falls on it. [shadows] says how the meshes that
 * cast a shadow darken the ground.
 *
 * Light and fog are worked out at each vertex and blended across the triangles, which is what
 * keeps thousands of triangles within a millisecond. A large face has only its corners to
 * show them: cut it finer where a lamp's spot or the fog should show on it ([Mesh.plane] takes
 * a number of segments for this).
 */
class Lighting(
    val direction: Point3D = Point3D(-0.4f, 1f, 0.6f),
    val color: Color = Color.White,
    val ambient: Color = rgb(0x5C5C5C),
    val points: List<PointLight> = emptyList(),
    val fog: Fog? = null,
    val shadows: CastShadows = CastShadows(),
    /** What the shiny things in the scene ([Finish]) mirror; `null` for a sky and a ground as bright as the light is. */
    val surroundings: Surroundings? = null,
    /** Whether finishes are lit at each pixel; without, they cost and look what a matt mesh does, to spare a battery. */
    val finishes: Boolean = true,
) {
    companion object {
        /** Light from above and in front, a little from the left, over a dim ambient. */
        val Default = Lighting()
    }
}

/**
 * What [PaintScope.scene3d]'s block draws into: meshes, each placed by a transform. Every
 * triangle of the scene is moved into the camera's view, lit, left out if it faces away or
 * lies outside the view, cut where it crosses the near plane, sorted back to front and drawn
 * into the canvas as one [Scene.triangles], clipped to the canvas; with shadows cast, as three:
 * the ground, the shadows in a layer, and the rest.
 *
 * Sorting is by the middle of each triangle and needs no depth buffer, which is what lets
 * every renderer draw it. Large triangles next to small ones can come out in the wrong order:
 * a floor is one, so floors go in with [ground] and lie under everything else. Shadows lie on
 * them: those that meshes cast ([mesh] with `castsShadow`, see [CastShadows]), and over those
 * soft round ones ([softShadow]). What lies on a wall goes into a `layer` above it, and a model
 * whose parts lie close together is drawn right with [mendOverlaps].
 *
 * The triangles also carry their depth ([Scene.triangles]): a renderer with a depth buffer,
 * the GPU renderer, shows the nearest at each pixel, so that meshes that cut through each
 * other (an arm through a sleeve, a chair under a table) meet where they cross there. Layers
 * keep their order on it too: a higher one is drawn over a lower one wherever they are.
 *
 * What a call of [mesh], [ground], [softShadow] or [castShadow] works out (its vertices moved and lit, its
 * triangles kept and cut) is kept until the next frame: when the camera and the light are as
 * they were and the same call comes again in the same place, with the same mesh, unchanged
 * since, and the same transform, it is copied instead. So in a scene where a person moves
 * through a room, only the person costs a frame its light; and once the same calls were copied
 * for a few frames, only the person's triangles are sorted, too. What moved counts to those
 * again once it rested for a second or two, so that somebody who only stirs now and then does
 * not have the whole room sorted each time. Of the lamps
 * ([Lighting.points]) only those count that reach the mesh, so a fire that flickers costs the
 * things about it their light again and leaves the rest as it was. Make meshes once, outside
 * the block: one made anew in every frame is a new mesh and is always worked out again.
 *
 * A mesh that lies wholly outside the view is left out as a whole, before any of its vertices
 * is moved: what is behind the camera costs next to nothing.
 * Of one that moves and reaches in, the triangles beside the canvas are left out before they
 * are lit and sorted, so a long row of houses that goes by costs little more than those in sight;
 * and its edges along the canvas' rows and columns go without the soft band of [smoothEdges]
 * while it is several pixels further in every frame.
 */
class Scene3DScope internal constructor() {
    /** The camera of the scene being drawn. */
    lateinit var camera: Camera
        private set

    /** The lighting of the scene being drawn. */
    lateinit var lighting: Lighting
        private set

    /** The size of the canvas. */
    var width = 0f
        private set
    var height = 0f
        private set

    /**
     * Whether to look for triangles that the sort by their middles gets wrong, and to put them
     * right: a bottle in a ring, a handle on a door, a model from a file whose parts lie close
     * together. It is off at the start of each frame, so set it in the block:
     *
     *     scene3d(camera) { mendOverlaps = true; model(pose) }
     *
     * It works within each layer, on a grid of points one and a half pixels apart or, on a
     * canvas larger than about 400 by 400, more; what shows only between them stays as it is,
     * and so does a triangle that cuts through another, which has no right order. A model of a
     * few thousand triangles costs a desktop about a millisecond for it, one of 15,000 two, and
     * a phone several times that, in every frame in which something moves. A scene that stands
     * still costs nothing, and a renderer with a depth buffer needs none of it, so that there
     * it does nothing. For a wall and the window on it, a `layer` is right everywhere and free.
     */
    var mendOverlaps = false

    /**
     * Whether the outlines of the meshes and grounds drawn from here on are smooth. Triangles
     * are drawn without anti-aliasing, so an edge that is not upright or level shows its steps;
     * with this, each mesh's outline as the camera sees it gets a band one pixel of the screen
     * wide that fades outwards, which makes it look half a pixel larger all round. It is off at
     * the start of each frame, so set it in the block:
     *
     *     scene3d(camera) { smoothEdges = true; model(pose) }
     *
     * Edges inside the outline, where two faces meet or meshes cut through each other, stay as
     * they are, and so do those of a triangle that reaches behind the camera. While a mesh is
     * four pixels or more further across the screen in every frame, its upright and level edges
     * go without the band, which shows on nothing that fast. A mesh that moves
     * costs about half as much again for it, one with many small parts up to twice as much, and
     * one that stands still next to nothing. A mesh's edges are found when it is first drawn so
     * and whenever its shape was changed, which is dear for one built anew in every frame.
     */
    var smoothEdges = false

    // A pixel of the screen at a distance of 1 from the camera.
    private var pixel = 0f

    // Per triangle of the mesh being added, whether it is hidden, shown or cut at the near plane.
    private var shown = ByteArray(0)

    // The camera's view: a rotation (rows of 3) and a move; view space looks along -z.
    private val view = FloatArray(12)
    private var focalX = 1f
    private var focalY = 1f
    private var near = 0.1f
    private var far = 1000f

    // The lights, in view space.
    private val light = FloatArray(3)
    private var lightR = 0f
    private var lightG = 0f
    private var lightB = 0f
    private var ambientR = 0f
    private var ambientG = 0f
    private var ambientB = 0f
    private var points = FloatArray(LAMP * 4)
    private var pointCount = 0
    // Those of [points] that reach the mesh being drawn, and how many.
    private var lamps = FloatArray(LAMP * 4)
    private var lampCount = 0
    private var fogStart = 0f
    private var fogEnd = 0f
    private var fogR = 0f
    private var fogG = 0f
    private var fogB = 0f
    private var hasFog = false

    // The shadows meshes cast: how far a point moves on the ground for each unit it is above
    // it, away from the sun; the ground's height and the shadows' colour; and how strongly
    // their layer lays them on, 0 when there are none this frame.
    private var shadowX = 0f
    private var shadowZ = 0f
    private var shadowY = 0f
    private var shadowR = 0f
    private var shadowG = 0f
    private var shadowB = 0f
    private var shadowOpacity = 0f
    private var shadowSoftness = 0f

    // The soft rims of shadows: per mesh, its points in the world, which of its triangles face
    // the sun, and per place of its outline the way out and the width of the edge that leaves
    // it (stamped with the mesh's turn, so that nothing is cleared); the rim built from them.
    private var world = FloatArray(0)
    private var sunward = BooleanArray(0)
    private var outX = FloatArray(0)
    private var outZ = FloatArray(0)
    private var outStamp = IntArray(0)
    private var stamp = 0
    private val rim = Mesh()
    private var rimEdges = IntArray(0)

    // The ball around the mesh being drawn: its middle in the world and its radius there; one
    // over the length of the vectors that stand on the view's right and top sides.
    private var ballX = 0f
    private var ballY = 0f
    private var ballZ = 0f
    private var ballRadius = 0f
    private var sideX = 1f
    private var sideY = 1f

    // Per mesh: model to view, and its normals' matrix.
    private val modelView = FloatArray(16)
    private val normalsView = FloatArray(9)

    // The vertices of the frame so far, in view space, lit, and where they land on the canvas.
    private var vx = FloatArray(256)
    private var vy = FloatArray(256)
    private var vz = FloatArray(256)
    private var vc = IntArray(256)
    private var px = FloatArray(256)
    private var py = FloatArray(256)
    // One over the distance of each vertex, which is what changes evenly across a triangle on
    // the screen, and its largest and smallest this frame, for the depths the scene gets.
    private var pw = FloatArray(256)
    private var wNear = 0f
    private var wFar = 0f
    // Whether a vertex is used by a triangle that is kept, and so has been lit: about half of
    // a closed mesh's vertices are only on faces turned away, and need neither light nor a
    // place on the canvas.
    private var used = BooleanArray(256)
    private var vertices = 0

    // For the vertices of meshes with a picture on them: their light without the picture's
    // colour, and their place in it. Empty until a scene has such a mesh; the values of the
    // other vertices mean nothing. The picture of the mesh being added, and whether anything
    // in this frame has one.
    private var vl = EMPTY_INTS
    private var vu = EMPTY_FLOATS
    private var vv = EMPTY_FLOATS
    private var picture: TrianglePicture? = null
    private var pictured = false

    // The same for meshes with a finish that is lit at each pixel: the way their vertices face
    // (three floats each, as the camera sees it) and their colour without light and picture.
    private var vn = EMPTY_FLOATS
    private var vo = EMPTY_INTS
    private var finish: Finish? = null
    private var finished = false
    private val finishLight = FinishLight()

    // The mesh's triangles that cross the near plane, to cut once its vertices are lit.
    private var crossings = IntArray(3 * 16)
    private var crossing = 0

    // The triangles: three vertices each, their layer and the depth of their middle.
    private var corners = IntArray(3 * 256)
    private var levels = IntArray(256)
    private var depths = FloatArray(256)
    private var nearest = 0f
    private var furthest = 0f
    // The same for the corners of the triangles left out beside the canvas ([beside]), along z.
    private var besideNear = 0f
    private var besideFar = 0f
    private var triangles = 0
    private var castTriangles = 0

    // Sorting them: a key each (layer, then depth from far to near) and the order, sorted by
    // radix, which a few thousand keys of three bytes are faster with than by comparison.
    private var sortKeys = IntArray(256)
    private var order = IntArray(256)
    private var spare = IntArray(256)
    // Which of the frame's calls each triangle is from.
    private var callOf = IntArray(256)
    private val counts = IntArray(1 shl 12)

    // What the scene gets; kept, see Scene.triangles. With shadows cast, the ground goes
    // first in a row of its own, then the shadows in a layer of theirs, then the rest. Flat on
    // the ground, the shadows have no use for depths.
    private val groundRow = TriangleRow(withDepths = true)
    private val shadowRow = TriangleRow(withDepths = false)
    private val restRow = TriangleRow(withDepths = true)
    // The depth band of each level that has triangles this frame: a higher level is nearer.
    private val bands = IntArray(256)
    private var bandCount = 1

    private val shadowTransform = Transform3D()

    // What each call of the last frames added, by its place among the frame's calls; see the
    // class's KDoc. The frame's camera and light as numbers (what begin works out), and a turn
    // that changes with them, so that every kept call is stale at once.
    private val kept = ArrayList<Kept>()
    private var call = 0
    private val frameKey = FloatArray(12 + 3 + 6 + 6 + 8 + 2)
    private var frameKeyed = false
    private var turn = 0
    // The call being drawn, when it is to be kept once done, and where its vertices and
    // triangles begin.
    private var keeping: Kept? = null
    private var keepVertices = 0
    private var keepTriangles = 0

    /**
     * Draws [mesh], placed by [transform] (none: as it is). [lit] shades it by [lighting];
     * without, it shows its own colours, faded by the fog. A lower [layer] (from -64 to 63) is
     * drawn before every higher one, whatever the distances; within a layer, back to front.
     * With [castsShadow] it also throws its shadow on the ground, as [Lighting.shadows] says;
     * that costs about as much again as the mesh itself, more with a soft rim ([castShadow]
     * says how to spare some of it). The mesh's colours, or its picture's, are multiplied by
     * [tint]: `Color.White.withAlpha(0.5f)` shows it half faded. The shadow does not fade with it.
     */
    fun mesh(
        mesh: Mesh,
        transform: Transform3D? = null,
        lit: Boolean = true,
        layer: Int = 0,
        castsShadow: Boolean = false,
        tint: Color = Color.White,
    ) {
        val model = transform?.m
        val level = levelOf(layer)
        if (tint.argb ushr 24 != 0 && !reuse(mesh, model, lit, level, tint.argb)) {
            if (inView(ballX, ballY, ballZ, ballRadius)) add(mesh, model, lit, level, tint.argb, shadow = false, smooth = smoothEdges)
            kept()
        }
        if (castsShadow) castShadow(mesh, transform)
    }

    /**
     * Only the shadow that [mesh], placed by [transform], casts on the ground, as
     * [Lighting.shadows] says, and nothing of the mesh itself. For a mesh whose shadow need not
     * follow it in every detail, which is most of what a mesh that moves costs: a simpler shape
     * of the same outline can cast it, or the mesh as it stood a moment ago, for a tree that
     * only sways a little. A shadow that comes again as it was is copied, whatever the mesh
     * above it does.
     */
    fun castShadow(mesh: Mesh, transform: Transform3D? = null) {
        if (shadowOpacity <= 0f) return
        val model = transform?.m
        if (reuse(mesh, model, false, CAST_LEVEL, 0)) return
        if (shadowInView()) {
            add(mesh, model, false, CAST_LEVEL, 0, shadow = true)
            if (shadowSoftness > 0f) addRim(mesh, model)
        }
        kept()
    }

    /** Draws [mesh] under everything else in the scene, [GROUND_LAYER]: a floor, a road, a lawn. */
    fun ground(mesh: Mesh, transform: Transform3D? = null, lit: Boolean = true) {
        val model = transform?.m
        val level = levelOf(GROUND_LAYER)
        if (reuse(mesh, model, lit, level, WHITE)) return
        if (inView(ballX, ballY, ballZ, ballRadius)) add(mesh, model, lit, level, WHITE, shadow = false, smooth = smoothEdges)
        kept()
    }

    /**
     * A soft round shadow on the ground under something: a disc at ([x], [y], [z]) of
     * [radius], [color] in its middle and fading to nothing at its rim, stretched to
     * [radiusZ] along z. It lies above the [ground] and below everything else.
     */
    fun softShadow(
        x: Float,
        z: Float,
        radius: Float,
        y: Float = 0f,
        radiusZ: Float = radius,
        color: Color = DEFAULT_SHADOW,
    ) {
        // A hair above the ground, so that it is not cut by the plane it lies on.
        shadowTransform.reset().translate(x, y + 0.001f, z).scale(radius, 1f, radiusZ)
        val level = levelOf(SHADOW_LAYER)
        if (reuse(Mesh.softDisc, shadowTransform.m, false, level, color.argb)) return
        if (inView(ballX, ballY, ballZ, ballRadius)) add(Mesh.softDisc, shadowTransform.m, false, level, color.argb, shadow = false)
        kept()
    }

    /**
     * Where [point] is drawn on the canvas, from its top-left corner, or `null` when it is
     * behind the camera or nearer than its near plane: to put a label or a 2D sun on a 3D
     * place.
     */
    fun project(point: Point3D): Point? {
        val v = view
        val x = v[0] * point.x + v[1] * point.y + v[2] * point.z + v[9]
        val y = v[3] * point.x + v[4] * point.y + v[5] * point.z + v[10]
        val z = v[6] * point.x + v[7] * point.y + v[8] * point.z + v[11]
        if (z > -near) return null
        return Point(width / 2f * (1f + focalX * x / -z), height / 2f * (1f - focalY * y / -z))
    }

    internal fun begin(camera: Camera, lighting: Lighting, width: Float, height: Float, scale: Float = 1f) {
        this.camera = camera
        this.lighting = lighting
        this.width = width
        this.height = height
        mendOverlaps = false
        smoothEdges = false
        vertices = 0
        triangles = 0
        castTriangles = 0
        nearest = Float.MAX_VALUE
        furthest = -Float.MAX_VALUE
        besideNear = -Float.MAX_VALUE
        besideFar = 0f
        near = camera.near
        far = camera.far
        val f = 1f / tan(camera.fieldOfView * PI.toFloat() / 360f)
        focalY = f
        focalX = f * height / width
        pixel = 2f / (f * height * scale)
        sideX = 1f / sqrt(focalX * focalX + 1f)
        sideY = 1f / sqrt(focalY * focalY + 1f)

        // The view: forward from the camera to its target, right and up at right angles.
        val eye = camera.position
        var fx = camera.target.x - eye.x
        var fy = camera.target.y - eye.y
        var fz = camera.target.z - eye.z
        var l = sqrt(fx * fx + fy * fy + fz * fz)
        if (l == 0f) { fz = -1f; l = 1f }
        fx /= l; fy /= l; fz /= l
        val up = camera.up
        var sx = fy * up.z - fz * up.y
        var sy = fz * up.x - fx * up.z
        var sz = fx * up.y - fy * up.x
        l = sqrt(sx * sx + sy * sy + sz * sz)
        if (l == 0f) {
            // Looking straight along up: any right will do.
            sx = 1f; sy = 0f; sz = 0f; l = 1f
        }
        sx /= l; sy /= l; sz /= l
        val ux = sy * fz - sz * fy
        val uy = sz * fx - sx * fz
        val uz = sx * fy - sy * fx
        val v = view
        v[0] = sx; v[1] = sy; v[2] = sz
        v[3] = ux; v[4] = uy; v[5] = uz
        v[6] = -fx; v[7] = -fy; v[8] = -fz
        v[9] = -(sx * eye.x + sy * eye.y + sz * eye.z)
        v[10] = -(ux * eye.x + uy * eye.y + uz * eye.z)
        v[11] = fx * eye.x + fy * eye.y + fz * eye.z

        // The lights, turned into the view once, so that vertices are lit where they are.
        val d = lighting.direction
        val dl = d.length
        val dx = if (dl > 0f) d.x / dl else 0f
        val dy = if (dl > 0f) d.y / dl else 1f
        val dz = if (dl > 0f) d.z / dl else 0f
        light[0] = v[0] * dx + v[1] * dy + v[2] * dz
        light[1] = v[3] * dx + v[4] * dy + v[5] * dz
        light[2] = v[6] * dx + v[7] * dy + v[8] * dz
        // Shadows go away from the sun, longer as it sinks, and fade before it sets.
        val shadows = lighting.shadows
        shadowOpacity = 0f
        if (dy > 0f && shadows.color.alpha > 0) {
            var sx = dx / dy
            var sz = dz / dy
            val length = sqrt(sx * sx + sz * sz)
            if (length > CastShadows.MAX_LENGTH) {
                sx *= CastShadows.MAX_LENGTH / length
                sz *= CastShadows.MAX_LENGTH / length
            }
            shadowX = sx
            shadowZ = sz
            shadowY = shadows.groundY
            shadowR = shadows.color.red / 255f
            shadowG = shadows.color.green / 255f
            shadowB = shadows.color.blue / 255f
            shadowOpacity = shadows.color.alpha / 255f * min(1f, dy / SHADOW_FADE_RISE)
            shadowSoftness = max(0f, shadows.softness)
        }
        lightR = lighting.color.red / 255f
        lightG = lighting.color.green / 255f
        lightB = lighting.color.blue / 255f
        ambientR = lighting.ambient.red / 255f
        ambientG = lighting.ambient.green / 255f
        ambientB = lighting.ambient.blue / 255f
        val lit = lighting.points
        pointCount = lit.size
        if (points.size < LAMP * pointCount) {
            points = FloatArray(LAMP * pointCount)
            lamps = FloatArray(LAMP * pointCount)
        }
        for (i in 0 until pointCount) {
            val p = lit[i]
            val at = LAMP * i
            val q = p.position
            points[at] = v[0] * q.x + v[1] * q.y + v[2] * q.z + v[9]
            points[at + 1] = v[3] * q.x + v[4] * q.y + v[5] * q.z + v[10]
            points[at + 2] = v[6] * q.x + v[7] * q.y + v[8] * q.z + v[11]
            points[at + 3] = p.color.red / 255f
            points[at + 4] = p.color.green / 255f
            points[at + 5] = p.color.blue / 255f
            points[at + 6] = max(p.range, 0.0001f)
            points.fill(0f, at + 7, at + LAMP)
            if (p is SpotLight) aim(p, at)
        }
        val fog = lighting.fog
        hasFog = fog != null
        if (fog != null) {
            fogStart = fog.start
            fogEnd = max(fog.end, fog.start + 0.0001f)
            fogR = fog.color.red / 255f
            fogG = fog.color.green / 255f
            fogB = fog.color.blue / 255f
        }
        lightFinishes(lighting)
        call = 0
        copiedCalls = 0
        keptTriangles = 0
        if (!sameFrameKey()) turn++
    }

    /**
     * Writes the cone of [spot] behind its lamp at [at] in [points]: the way it shines, and two
     * numbers that make of the cosine of an angle to that way how much of the light goes there,
     * `cosine * the first + 1 + the second`, between 0 and 1. A lamp that shines all
     * around has zeros there, so whoever works out the light needs not ask which it is.
     */
    private fun aim(spot: SpotLight, at: Int) {
        val v = view
        val x = spot.target.x - spot.position.x
        val y = spot.target.y - spot.position.y
        val z = spot.target.z - spot.position.z
        val length = sqrt(x * x + y * y + z * z)
        // On its own target it shines nowhere in particular, so all around.
        if (!(length > 0f)) return
        points[at + 7] = (v[0] * x + v[1] * y + v[2] * z) / length
        points[at + 8] = (v[3] * x + v[4] * y + v[5] * z) / length
        points[at + 9] = (v[6] * x + v[7] * y + v[8] * z) / length
        val half = spot.angle * (PI.toFloat() / 360f)
        val rim = cos(half)
        val over = 1f / max(cos(half * (1f - spot.softness)) - rim, 0.001f)
        points[at + 10] = over
        points[at + 11] = -rim * over - 1f
    }

    /** Writes the light of this frame as finishes take it; its lamps come once it is known which count. */
    private fun lightFinishes(lighting: Lighting) {
        val to = finishLight
        to.row(0, light[0], light[1], light[2], 0f)
        to.row(1, lightR, lightG, lightB, if (hasFog) 1f else 0f)
        to.row(2, ambientR, ambientG, ambientB, fogStart)
        to.row(3, fogR, fogG, fogB, fogEnd)
        to.row(4, view[1], view[4], view[7], 0f)
        val given = lighting.surroundings
        if (given != null) {
            surround(5, given.above, 1f)
            surround(6, given.horizon, 1f)
            surround(7, given.below, 1f)
            return
        }
        // As bright as the scene is: a night's metal must not shine as by day. In fog, its
        // colour is what stands around.
        val bright = 0.5f
        val r = ambientR + bright * lightR
        val g = ambientG + bright * lightG
        val b = ambientB + bright * lightB
        to.row(5, 0.86f * r, 0.93f * g, 1.02f * b, 0f)
        if (hasFog) to.row(6, fogR, fogG, fogB, 0f) else to.row(6, 1.05f * r, 1.05f * g, 1.05f * b, 0f)
        to.row(7, 0.5f * r, 0.47f * g, 0.44f * b, 0f)
    }

    private fun surround(row: Int, color: Color, strength: Float) =
        finishLight.row(row, color.red / 255f * strength, color.green / 255f * strength, color.blue / 255f * strength, 0f)

    /** Gives [finishLight] the first lamps that reach a mesh with a finish. */
    private fun lampsOfFinishes() {
        var count = 0
        for (i in 0 until pointCount) {
            if (count == FinishLight.LAMPS) break
            val at = LAMP * i
            if (!lightsFinish(at)) continue
            finishLight.row(8 + 2 * count, points[at], points[at + 1], points[at + 2], points[at + 6])
            finishLight.row(9 + 2 * count, points[at + 3], points[at + 4], points[at + 5], points[at + 10])
            finishLight.row(8 + 2 * FinishLight.LAMPS + count, points[at + 7], points[at + 8], points[at + 9], points[at + 11])
            count++
        }
        finishLight.numbers[3] = count.toFloat()
    }

    /** Whether the lamp at [at] in [points] is among those that reach a mesh with a finish. */
    private fun lightsFinish(at: Int): Boolean {
        for (i in 0 until call) {
            val entry = kept[i]
            if (entry.finish == null) continue
            for (k in 0 until entry.lampCount) {
                var same = true
                for (n in 0 until LAMP) if (entry.lamps[LAMP * k + n] != points[at + n]) same = false
                if (same) return true
            }
        }
        return false
    }

    /**
     * Whether everything a call's vertices and triangles depend on, besides the call itself and
     * the lamps that reach it (each call keeps its own, see [reuse]), is as it was in the last
     * frame: the view, the near and far planes, the sun, the fog and the shadows. Keeps this
     * frame's for the next.
     */
    private fun sameFrameKey(): Boolean {
        keySame = frameKeyed
        keyAt = 0
        for (i in 0 until 12) put(view[i])
        put(light[0]); put(light[1]); put(light[2])
        put(lightR); put(lightG); put(lightB); put(ambientR); put(ambientG); put(ambientB)
        put(if (hasFog) 1f else 0f); put(fogStart); put(fogEnd); put(fogR); put(fogG); put(fogB)
        put(shadowOpacity); put(shadowX); put(shadowZ); put(shadowY)
        put(shadowR); put(shadowG); put(shadowB); put(shadowSoftness)
        put(near); put(far)
        frameKeyed = true
        return keySame
    }

    private var keyAt = 0
    private var keySame = false

    private fun put(value: Float) {
        if (frameKey[keyAt] != value) { keySame = false; frameKey[keyAt] = value }
        keyAt++
    }

    // Whether the mesh being drawn, unchanged itself, got so far since the last frame that its
    // straight edges can do without a band, see [addBand].
    private var swift = false

    /** Whether what [place] found, moved from [from] to [to] since the last frame, went [SWIFT] pixels or more on the screen. */
    private fun isSwift(from: FloatArray, to: FloatArray): Boolean {
        val v = view
        val x = to[12] - from[12]; val y = to[13] - from[13]; val z = to[14] - from[14]
        // Only across the view; towards the camera nothing gets far.
        val right = v[0] * x + v[1] * y + v[2] * z
        val up = v[3] * x + v[4] * y + v[5] * z
        val furthest = ballRadius - (v[6] * ballX + v[7] * ballY + v[8] * ballZ + v[11])
        val least = SWIFT * pixel * furthest
        return right * right + up * up >= least * least
    }

    /**
     * Copies what the same call added in the last frame, if it is the same as this one and
     * the frame's camera and light are too, and answers whether it did. If not, this call is
     * marked to be kept once it is done ([kept]), when it repeated its last frame's.
     */
    private fun reuse(mesh: Mesh, model: FloatArray?, lit: Boolean, level: Int, tint: Int): Boolean {
        val index = call++
        if (kept.size == index) kept.add(Kept())
        val entry = kept[index]
        place(mesh, model, lit)
        val same = entry.matches(mesh, model, lit, level, tint) && (entry.finish != null) == (lit && lighting.finishes && mesh.finish != null) &&
            entry.band == (if (smoothEdges) pixel else 0f)
        if (same && entry.turn == turn && entry.filled) {
            // What it added is put among the frame's triangles by [finish], if that needs it.
            entry.copied = true
            entry.repeats = true
            entry.first = 0
            entry.end = 0
            copiedCalls++
            return true
        }
        entry.copied = false
        entry.first = triangles
        picture = if (level == CAST_LEVEL) null else mesh.picture
        entry.picture = picture
        finish = if (lit && lighting.finishes) mesh.finish else null
        entry.finish = finish
        entry.band = if (smoothEdges) pixel else 0f
        // Filled when the call comes again as it was, so that one that changes every frame
        // (a moving arm) costs no copying; and at once when it did so after its last change,
        // as somebody does who moves too little to be seen to in most frames.
        val repeated = same && entry.turn == turn
        val fill = repeated || entry.repeats
        entry.repeats = repeated
        // What is kept may be all there is to see of it from now on.
        swift = !fill && model != null && entry.hasModel && entry.mesh === mesh && entry.edition == mesh.edition &&
            isSwift(entry.model, model)
        if (!same) entry.set(mesh, model, lit, level, tint)
        entry.turn = turn
        entry.filled = false
        keeping = if (fill) entry else null
        keepVertices = vertices
        keepTriangles = triangles
        return false
    }

    /**
     * Finds the ball around [mesh] where [model] puts it, and for a [lit] one the lamps that
     * reach into it: beyond a lamp's range and beside a spot's cone nothing of it arrives, so
     * the others can change without the mesh's light changing.
     */
    private fun place(mesh: Mesh, model: FloatArray?, lit: Boolean) {
        mesh.measure()
        val x = mesh.ballX; val y = mesh.ballY; val z = mesh.ballZ
        if (model == null) {
            ballX = x; ballY = y; ballZ = z; ballRadius = mesh.ballRadius
        } else {
            ballX = model[0] * x + model[4] * y + model[8] * z + model[12]
            ballY = model[1] * x + model[5] * y + model[9] * z + model[13]
            ballZ = model[2] * x + model[6] * y + model[10] * z + model[14]
            ballRadius = mesh.ballRadius * stretch(model, 0)
        }
        // A little more, for what rounding takes.
        ballRadius *= 1.0001f
        lampCount = 0
        if (!lit || pointCount == 0) return
        val v = view
        val cx = v[0] * ballX + v[1] * ballY + v[2] * ballZ + v[9]
        val cy = v[3] * ballX + v[4] * ballY + v[5] * ballZ + v[10]
        val cz = v[6] * ballX + v[7] * ballY + v[8] * ballZ + v[11]
        for (i in 0 until pointCount) {
            val p = LAMP * i
            val dx = points[p] - cx; val dy = points[p + 1] - cy; val dz = points[p + 2] - cz
            val reach = points[p + 6] + ballRadius
            val squared = dx * dx + dy * dy + dz * dz
            if (squared >= reach * reach) continue
            val over = points[p + 10]
            if (over != 0f) {
                // How far the ball's middle is from the cone, or less behind the lamp.
                val rim = -(points[p + 11] + 1f) / over
                val ahead = -(dx * points[p + 7] + dy * points[p + 8] + dz * points[p + 9])
                val aside = sqrt(max(0f, squared - ahead * ahead))
                if (rim * aside - sqrt(max(0f, 1f - rim * rim)) * ahead >= ballRadius) continue
            }
            points.copyInto(lamps, LAMP * lampCount, p, p + LAMP)
            lampCount++
        }
    }

    /**
     * Whether something that is moved by [way] in the world is seen to move: by a quarter of a
     * pixel of the screen or more. It is within [radius] about ([x], [y], [z]), which [transform]
     * places in the world.
     */
    internal fun shows(way: Float, transform: Transform3D?, x: Float, y: Float, z: Float, radius: Float): Boolean {
        var wx = x; var wy = y; var wz = z
        if (transform != null) {
            val m = transform.m
            wx = m[0] * x + m[4] * y + m[8] * z + m[12]
            wy = m[1] * x + m[5] * y + m[9] * z + m[13]
            wz = m[2] * x + m[6] * y + m[10] * z + m[14]
        }
        val v = view
        val distance = -(v[6] * wx + v[7] * wy + v[8] * wz + v[11]) - radius
        // Written so that what is not a number counts as seen.
        return !(distance > near && way < SEEN_MOVE * pixel * distance)
    }

    /** Whether something of a ball about ([x], [y], [z]) in the world can be on the canvas. */
    private fun inView(x: Float, y: Float, z: Float, radius: Float): Boolean {
        val v = view
        val vx = v[0] * x + v[1] * y + v[2] * z + v[9]
        val vy = v[3] * x + v[4] * y + v[5] * z + v[10]
        val vz = v[6] * x + v[7] * y + v[8] * z + v[11]
        // Written so that a place that is not a number counts as seen, as it did triangle by triangle.
        return !(vz - radius > -near || vz + radius < -far ||
            (focalX * abs(vx) + vz) * sideX > radius || (focalY * abs(vy) + vz) * sideY > radius)
    }

    /**
     * Whether something of the shadow that the mesh being drawn casts can be on the canvas: a
     * ball that is flattened along the sun's light reaches as much further as the shadow is
     * longer than what casts it, and by its rim.
     */
    private fun shadowInView(): Boolean {
        val above = max(0f, ballY - shadowY)
        val length = sqrt(shadowX * shadowX + shadowZ * shadowZ)
        val radius = ballRadius * (1f + length) + shadowSoftness * (above + ballRadius)
        return inView(ballX - shadowX * above, shadowY, ballZ - shadowZ * above, radius)
    }

    /** Ends a call that [reuse] did not copy: keeps what it added, if it is to be kept. */
    private fun kept() {
        kept[call - 1].end = triangles
        val entry = keeping ?: return
        keeping = null
        entry.fill(keepVertices, vertices, keepTriangles, triangles)
    }

    /** Adds [entry]'s vertices and triangles to the frame's. */
    private fun paste(entry: Kept) {
        val base = vertices
        val nv = entry.vertexCount
        ensureVertices(base + nv)
        entry.vx.copyInto(vx, base, 0, nv)
        entry.vy.copyInto(vy, base, 0, nv)
        entry.vz.copyInto(vz, base, 0, nv)
        entry.vc.copyInto(vc, base, 0, nv)
        entry.used.copyInto(used, base, 0, nv)
        if (entry.picture != null || entry.finish != null) {
            roomForPictures()
            entry.vl.copyInto(vl, base, 0, nv)
            entry.vu.copyInto(vu, base, 0, nv)
            entry.vv.copyInto(vv, base, 0, nv)
        }
        if (entry.finish != null) {
            roomForFinishes()
            entry.vn.copyInto(vn, base * 3, 0, nv * 3)
            entry.vo.copyInto(vo, base, 0, nv)
        }
        vertices += nv
        val nt = entry.triangleCount
        entry.first = triangles
        entry.end = triangles
        if (nt == 0) return
        ensureTriangles(triangles + nt)
        entry.end = triangles + nt
        val corners = corners
        val from = entry.corners
        val at = triangles * 3
        for (i in 0 until nt * 3) corners[at + i] = from[i] + base
        entry.levels.copyInto(levels, triangles, 0, nt)
        entry.depths.copyInto(depths, triangles, 0, nt)
        triangles += nt
    }

    /** What one call of [mesh] (its shadow apart), [ground] or a shadow added to a frame, kept for the next. */
    private inner class Kept {
        var mesh: Mesh? = null
        var picture: TrianglePicture? = null
        var finish: Finish? = null
        // How wide the band along its outline is, 0 without one.
        var band = 0f
        var edition = -1
        val model = FloatArray(16)
        var hasModel = false
        var lit = false
        var level = 0
        var tint = 0
        var turn = -1
        var filled = false

        // Whether it came again as it was after it last changed.
        var repeats = false

        // In this frame: whether the call is copied, and which of the frame's triangles are its.
        var copied = false
        var first = 0
        var end = 0

        // In how many frames in a row it was copied, and in how many it has to be until it
        // counts to what stands still: more once it moved, as it then may again. And whether it
        // is among that now.
        var rested = 0
        var patience = STILL_FRAMES
        var still = false

        // The lamps that reached the mesh.
        var lamps = EMPTY_FLOATS
        var lampCount = 0

        var vertexCount = 0
        var vx = EMPTY_FLOATS
        var vy = EMPTY_FLOATS
        var vz = EMPTY_FLOATS
        var vc = EMPTY_INTS
        var used = BooleanArray(0)
        var vl = EMPTY_INTS
        var vu = EMPTY_FLOATS
        var vv = EMPTY_FLOATS
        var vn = EMPTY_FLOATS
        var vo = EMPTY_INTS
        var triangleCount = 0
        var corners = EMPTY_INTS
        var levels = EMPTY_INTS
        var depths = EMPTY_FLOATS
        var nearest = 0f
        var furthest = 0f
        var castCount = 0

        fun matches(mesh: Mesh, model: FloatArray?, lit: Boolean, level: Int, tint: Int): Boolean {
            if (this.mesh !== mesh || edition != mesh.edition || this.lit != lit || this.level != level ||
                this.tint != tint || hasModel != (model != null)
            ) return false
            if (model != null) for (i in 0 until 16) if (this.model[i] != model[i]) return false
            if (lampCount != this@Scene3DScope.lampCount) return false
            for (i in 0 until LAMP * lampCount) if (lamps[i] != this@Scene3DScope.lamps[i]) return false
            return true
        }

        fun set(mesh: Mesh, model: FloatArray?, lit: Boolean, level: Int, tint: Int) {
            patience = if (this.mesh === mesh) STILL_FRAMES_AGAIN else STILL_FRAMES
            this.mesh = mesh
            edition = mesh.edition
            hasModel = model != null
            model?.copyInto(this.model)
            this.lit = lit
            this.level = level
            this.tint = tint
            lampCount = this@Scene3DScope.lampCount
            if (lamps.size < LAMP * lampCount) lamps = FloatArray(LAMP * lampCount)
            this@Scene3DScope.lamps.copyInto(lamps, 0, 0, LAMP * lampCount)
        }

        /** Keeps the frame's vertices from [v0] to [v1] and triangles from [t0] to [t1]. */
        fun fill(v0: Int, v1: Int, t0: Int, t1: Int) {
            val nv = v1 - v0
            if (vx.size < nv) {
                val size = max(nv, vx.size * 2)
                vx = FloatArray(size); vy = FloatArray(size); vz = FloatArray(size)
                vc = IntArray(size); used = BooleanArray(size)
            }
            this@Scene3DScope.vx.copyInto(vx, 0, v0, v1)
            this@Scene3DScope.vy.copyInto(vy, 0, v0, v1)
            this@Scene3DScope.vz.copyInto(vz, 0, v0, v1)
            this@Scene3DScope.vc.copyInto(vc, 0, v0, v1)
            this@Scene3DScope.used.copyInto(used, 0, v0, v1)
            if (finish != null) {
                if (vo.size < nv) { vo = IntArray(vx.size); vn = FloatArray(vx.size * 3) }
                this@Scene3DScope.vn.copyInto(vn, 0, v0 * 3, v1 * 3)
                this@Scene3DScope.vo.copyInto(vo, 0, v0, v1)
            }
            if (picture != null || finish != null) {
                if (vl.size < nv) { vl = IntArray(vx.size); vu = FloatArray(vx.size); vv = FloatArray(vx.size) }
                this@Scene3DScope.vl.copyInto(vl, 0, v0, v1)
                this@Scene3DScope.vu.copyInto(vu, 0, v0, v1)
                this@Scene3DScope.vv.copyInto(vv, 0, v0, v1)
            }
            vertexCount = nv
            val nt = t1 - t0
            if (levels.size < nt) {
                val size = max(nt, levels.size * 2)
                corners = IntArray(size * 3); levels = IntArray(size); depths = FloatArray(size)
            }
            val from = this@Scene3DScope.corners
            for (i in 0 until nt * 3) corners[i] = from[t0 * 3 + i] - v0
            this@Scene3DScope.levels.copyInto(levels, 0, t0, t1)
            this@Scene3DScope.depths.copyInto(depths, 0, t0, t1)
            triangleCount = nt
            var near = Float.MAX_VALUE
            var far = -Float.MAX_VALUE
            var cast = 0
            for (t in 0 until nt) {
                val d = depths[t]
                if (d < near) near = d
                if (d > far) far = d
                if (levels[t] == CAST_LEVEL) cast++
            }
            nearest = near
            furthest = far
            castCount = cast
            filled = true
        }
    }

    /**
     * Transforms, lights and keeps the vertices of [mesh]; keeps its triangles that show, at
     * [level]. As a [shadow] it is laid flat on the ground first, away from the sun, and takes
     * the shadows' colour.
     */
    private fun add(mesh: Mesh, model: FloatArray?, lit: Boolean, level: Int, tint: Int, shadow: Boolean, rim: Boolean = false, smooth: Boolean = false) {
        val nv = mesh.vertexCount
        if (nv == 0 || mesh.triangleCount == 0) return
        val v = view
        val mv = modelView
        if (model == null) {
            Transform3D.identity(mv)
        } else {
            model.copyInto(mv)
        }
        // The view is a turn and a move, so a mirror in the model is one after it as well.
        val mirrored = Mesh.determinant3(mv) < 0f
        if (!shadow) {
            // Model to view: the view's rotation and move after the model's transform. A
            // shadow needs the model's places in the world and moves them into the view itself.
            for (c in 0 until 4) {
                val x = mv[c * 4]; val y = mv[c * 4 + 1]; val z = mv[c * 4 + 2]; val w = mv[c * 4 + 3]
                mv[c * 4] = v[0] * x + v[1] * y + v[2] * z + v[9] * w
                mv[c * 4 + 1] = v[3] * x + v[4] * y + v[5] * z + v[10] * w
                mv[c * 4 + 2] = v[6] * x + v[7] * y + v[8] * z + v[11] * w
            }
            Mesh.normalMatrix(mv, normalsView)
        }

        ensureVertices(vertices + nv)
        val positions = mesh.positions
        val base = vertices
        if (picture != null || finish != null) {
            roomForPictures()
            val places = mesh.places
            if (mesh.painted) for (i in 0 until nv) { vu[base + i] = places[2 * i]; vv[base + i] = places[2 * i + 1] }
        }
        if (finish != null) roomForFinishes()
        val m0 = mv[0]; val m1 = mv[1]; val m2 = mv[2]
        val m4 = mv[4]; val m5 = mv[5]; val m6 = mv[6]
        val m8 = mv[8]; val m9 = mv[9]; val m10 = mv[10]
        val m12 = mv[12]; val m13 = mv[13]; val m14 = mv[14]
        // The arrays in locals, which the loops below read faster than fields; only cutting
        // at the near plane grows them, and that comes last.
        val vx = vx; val vy = vy; val vz = vz; val used = used
        if (shadow) {
            // Each point in the world slides down along the sunlight onto the ground; what is
            // below the ground stays where it is, or it would throw its shadow towards the sun.
            val ground = shadowY
            val sx = shadowX; val sz = shadowZ
            for (i in 0 until nv) {
                val at = i * 3
                val x = positions[at]; val y = positions[at + 1]; val z = positions[at + 2]
                var wx = m0 * x + m4 * y + m8 * z + m12
                val wy = m1 * x + m5 * y + m9 * z + m13
                var wz = m2 * x + m6 * y + m10 * z + m14
                val above = wy - ground
                if (above > 0f) {
                    wx -= sx * above
                    wz -= sz * above
                }
                val k = base + i
                vx[k] = v[0] * wx + v[1] * ground + v[2] * wz + v[9]
                vy[k] = v[3] * wx + v[4] * ground + v[5] * wz + v[10]
                vz[k] = v[6] * wx + v[7] * ground + v[8] * wz + v[11]
                used[k] = false
            }
        } else {
            for (i in 0 until nv) {
                val at = i * 3
                val x = positions[at]; val y = positions[at + 1]; val z = positions[at + 2]
                val k = base + i
                vx[k] = m0 * x + m4 * y + m8 * z + m12
                vy[k] = m1 * x + m5 * y + m9 * z + m13
                vz[k] = m2 * x + m6 * y + m10 * z + m14
                used[k] = false
            }
        }
        vertices += nv

        // The triangles that show: in front of the near plane and facing the camera. Their
        // vertices are marked; those that cross the near plane are cut after the lighting,
        // since a cut takes its colour from the two ends of an edge. Laid flat, the faces
        // turned to the sun face up and the others down, so seen from above a shadow keeps
        // only the former: for a closed mesh with no dents they cover its outline once.
        val indices = mesh.indices
        val limit = -near
        val beyond = -far
        crossing = 0
        if (smooth) {
            if (shown.size < mesh.triangleCount) shown = ByteArray(max(mesh.triangleCount, shown.size * 2))
            shown.fill(HIDDEN, 0, mesh.triangleCount)
        }
        val shown = shown
        // What lies wholly beside the canvas is not worth its light, its band and its place in
        // the order. Kept for later frames it may be, which can have a wider canvas. Four pixels
        // to spare, for a band that still reaches in.
        val whole = keeping != null
        val edgeX = focalX / (1f + 4f * pixel * focalX)
        val edgeY = focalY / (1f + 4f * pixel * focalY)
        var alone = true
        for (t in 0 until mesh.triangleCount) {
            val a = base + indices[t * 3]
            val b = base + indices[t * 3 + 1]
            val c = base + indices[t * 3 + 2]
            val az = vz[a]; val bz = vz[b]; val cz = vz[c]
            // Beyond the far plane, or wholly behind the near one.
            if (az < beyond && bz < beyond && cz < beyond) continue
            val aIn = az <= limit
            val bIn = bz <= limit
            val cIn = cz <= limit
            if (!aIn && !bIn && !cIn) continue
            // Its front faces the camera, at the origin, when its normal points back at it.
            val ax = vx[a]; val ay = vy[a]
            val e1x = vx[b] - ax; val e1y = vy[b] - ay; val e1z = bz - az
            val e2x = vx[c] - ax; val e2y = vy[c] - ay; val e2z = cz - az
            val facing = (e1y * e2z - e1z * e2y) * ax + (e1z * e2x - e1x * e2z) * ay + (e1x * e2y - e1y * e2x) * az
            // A rim lies flat on the ground and is seen from above; its corners go either way.
            if (!rim && (if (mirrored) facing <= 0f else facing >= 0f)) continue
            if (!whole && aIn && bIn && cIn && beside(a, b, c, edgeX, edgeY)) {
                if (smooth) shown[t] = BESIDE
                // The first one stays, so that its layer is one of the frame's whatever moves
                // out of sight: the layers in use are what the depths are shared out among.
                if (alone) { alone = false } else { pass(a, b, c); continue }
                used[a] = true; used[b] = true; used[c] = true
                keep(a, b, c, level)
                continue
            }
            used[a] = true; used[b] = true; used[c] = true
            if (smooth) shown[t] = if (aIn && bIn && cIn) SHOWN else CUT
            if (aIn && bIn && cIn) {
                keep(a, b, c, level)
            } else {
                if (crossing * 3 + 3 > crossings.size) crossings = crossings.copyOf(crossings.size * 2)
                crossings[crossing * 3] = a; crossings[crossing * 3 + 1] = b; crossings[crossing * 3 + 2] = c
                crossing++
            }
        }

        if (shadow || rim) shadeShadow(nv, base, if (rim) mesh.colors else null) else shade(mesh, base, lit, tint)
        if (smooth) addBand(mesh, base, level)

        for (j in 0 until crossing) {
            val a = crossings[j * 3]; val b = crossings[j * 3 + 1]; val c = crossings[j * 3 + 2]
            clipNear(a, b, c, this.vz[a] <= limit, this.vz[b] <= limit, this.vz[c] <= limit, level)
        }
    }

    /** Whether a triangle before the camera lies wholly beyond one of the canvas' four edges. */
    private fun beside(a: Int, b: Int, c: Int, edgeX: Float, edgeY: Float): Boolean {
        val az = vz[a]; val bz = vz[b]; val cz = vz[c]
        val ax = vx[a] * edgeX; val bx = vx[b] * edgeX; val cx = vx[c] * edgeX
        if ((ax < az && bx < bz && cx < cz) || (ax > -az && bx > -bz && cx > -cz)) return true
        val ay = vy[a] * edgeY; val by = vy[b] * edgeY; val cy = vy[c] * edgeY
        return (ay < az && by < bz && cy < cz) || (ay > -az && by > -bz && cy > -cz)
    }

    /**
     * Leaves a triangle out, but not the distances it spans: the order and the depths of all
     * others are relative to those, and what stands still is only merged ([merge]) while they
     * stay the same.
     */
    private fun pass(a: Int, b: Int, c: Int) {
        val az = vz[a]; val bz = vz[b]; val cz = vz[c]
        val distance = -(az + bz + cz) / 3f
        if (distance < nearest) nearest = distance
        if (distance > furthest) furthest = distance
        besideNear = max(besideNear, max(az, max(bz, cz)))
        besideFar = min(besideFar, min(az, min(bz, cz)))
    }

    /**
     * Adds the band along the outline of [mesh], whose vertices begin at [base]: from each edge
     * between a triangle that shows and one that does not, a pixel outwards, where it is gone.
     *
     * The band is there for the steps of a slanting edge. One along the canvas' rows or columns
     * has one step at most, and otherwise only lies up to half a pixel off without a band.
     * Nobody sees that on what is pixels further in each frame ([swift]), like the houses past a
     * train, whose edges are mostly such: two triangles each that need not be sorted and drawn.
     * What is thin itself keeps its band, or it would be a row thicker here than there.
     */
    private fun addBand(mesh: Mesh, base: Int, level: Int) {
        val edges = mesh.edges()
        val indices = mesh.indices
        val shown = shown
        val swift = swift
        for (e in 0 until mesh.edgeCount) {
            val first = edges[e * 4 + 2]
            val other = edges[e * 4 + 3]
            val one = shown[first]
            val two = if (other >= 0) shown[other] else HIDDEN
            if ((one == HIDDEN) == (two == HIDDEN) || one == CUT || two == CUT || one == BESIDE || two == BESIDE) continue
            val t = if (one == SHOWN) first else other
            val corner = mesh.edgeCorner(e, one != SHOWN)
            val a = base + indices[t * 3 + corner]
            val b = base + indices[t * 3 + (if (corner == 2) 0 else corner + 1)]
            val inner = base + indices[t * 3 + (if (corner == 0) 2 else corner - 1)]
            // On the screen, up to its size.
            val aw = -1f / vz[a]; val bw = -1f / vz[b]; val iw = -1f / vz[inner]
            val ax = vx[a] * aw; val ay = vy[a] * aw
            var nx = vy[b] * bw - ay
            var ny = ax - vx[b] * bw
            val length = sqrt(nx * nx + ny * ny)
            if (!(length > 1e-9f)) continue
            // Away from the triangle's third corner.
            val inwards = nx * (vx[inner] * iw - ax) + ny * (vy[inner] * iw - ay)
            if (swift && min(abs(nx), abs(ny)) < 0.5f * pixel && abs(inwards) > THIN * pixel * length) continue
            val away = if (inwards > 0f) -pixel / length else pixel / length
            nx *= away
            ny *= away
            val a2 = faded(a, nx, ny)
            val b2 = faded(b, nx, ny)
            // Sorted with its triangle: what hides that hides the band, and it comes right after.
            val distance = -(vz[a] + vz[b] + vz[inner]) / 3f
            keep(a, b, b2, level, distance)
            keep(a, b2, a2, level, distance)
        }
    }

    /** A vertex like [from], ([dx], [dy]) further on the screen and without colour. */
    private fun faded(from: Int, dx: Float, dy: Float): Int {
        ensureVertices(vertices + 1)
        val k = vertices++
        val distance = -vz[from]
        vx[k] = vx[from] + dx * distance
        vy[k] = vy[from] + dy * distance
        vz[k] = vz[from]
        vc[k] = vc[from] and 0xFFFFFF
        if (picture != null || finish != null) {
            vl[k] = vl[from] and 0xFFFFFF
            vu[k] = vu[from]
            vv[k] = vv[from]
        }
        if (finish != null) {
            for (i in 0 until 3) vn[k * 3 + i] = vn[from * 3 + i]
            vo[k] = vo[from] and 0xFFFFFF
        }
        used[k] = true
        return k
    }

    /**
     * Colours the [count] vertices of a shadow, added from [base] on, that a triangle kept
     * uses: the shadows' colour, opaque, since their layer lays them on; towards the fog's with
     * distance, so that where the ground has faded into the fog its shadow has too. A rim
     * takes its alpha from the [alphas] of its own vertices.
     */
    private fun shadeShadow(count: Int, base: Int, alphas: IntArray?) {
        val vx = vx; val vy = vy; val vz = vz; val vc = vc; val used = used
        val fog = hasFog
        val fogFrom = fogStart
        val fogOver = 1f / (fogEnd - fogStart)
        for (k in base until base + count) {
            if (!used[k]) continue
            var r = shadowR
            var g = shadowG
            var b = shadowB
            if (fog) {
                val ex = vx[k]; val ey = vy[k]; val ez = vz[k]
                var t = (sqrt(ex * ex + ey * ey + ez * ez) - fogFrom) * fogOver
                if (t < 0f) t = 0f else if (t > 1f) t = 1f
                r += (fogR - r) * t
                g += (fogG - g) * t
                b += (fogB - b) * t
            }
            vc[k] = argb(r, g, b, if (alphas == null) 1f else (alphas[k - base] ushr 24) / 255f)
        }
    }

    /**
     * Adds the soft rim of [mesh]'s shadow, placed by [model]: along each edge of its outline as
     * the sun sees it (an edge between a face turned to the sun and one turned away), a band on
     * the ground that fades outwards, and at each corner that turns outwards a fan that joins
     * the bands. Drawn in the shadows' layer, the bands only show beyond the shadow itself.
     */
    private fun addRim(mesh: Mesh, model: FloatArray?) {
        val edges = mesh.edges()
        val edgeCount = mesh.edgeCount
        val places = mesh.weldCount
        val nv = mesh.vertexCount
        val nt = mesh.triangleCount
        if (world.size < nv * 3) world = FloatArray(max(nv * 3, world.size * 2))
        if (sunward.size < nt) sunward = BooleanArray(max(nt, sunward.size * 2))
        if (outStamp.size < places) {
            val size = max(places, outStamp.size * 2)
            outX = FloatArray(size); outZ = FloatArray(size); outStamp = IntArray(size)
        }
        stamp++
        val m = modelView
        if (model == null) Transform3D.identity(m) else model.copyInto(m)
        val mirrored = Mesh.determinant3(m) < 0f
        rimMirrored = mirrored
        val positions = mesh.positions
        val w = world
        for (i in 0 until nv) {
            val at = i * 3
            val x = positions[at]; val y = positions[at + 1]; val z = positions[at + 2]
            w[at] = m[0] * x + m[4] * y + m[8] * z + m[12]
            w[at + 1] = m[1] * x + m[5] * y + m[9] * z + m[13]
            w[at + 2] = m[2] * x + m[6] * y + m[10] * z + m[14]
        }
        // Which faces the sun sees: their normal, from their corners in the world, against
        // the way to the sun, which is (shadowX, 1, shadowZ) before it is scaled.
        val indices = mesh.indices
        val sx = shadowX; val sz = shadowZ
        for (t in 0 until nt) {
            val a = indices[t * 3] * 3; val b = indices[t * 3 + 1] * 3; val c = indices[t * 3 + 2] * 3
            val e1x = w[b] - w[a]; val e1y = w[b + 1] - w[a + 1]; val e1z = w[b + 2] - w[a + 2]
            val e2x = w[c] - w[a]; val e2y = w[c + 1] - w[a + 1]; val e2z = w[c + 2] - w[a + 2]
            val toSun = (e1y * e2z - e1z * e2y) * sx + (e1z * e2x - e1x * e2z) + (e1x * e2y - e1y * e2x) * sz
            sunward[t] = if (mirrored) toSun < 0f else toSun > 0f
        }
        // The outline's edges go round what the sun sees anticlockwise from above, so their
        // outside is on their right; each place notes the way out of the edge that leaves it.
        // Edges not on the outline are marked by a from of -1 for the second pass.
        if (rimEdges.size < edgeCount * 2) rimEdges = IntArray(max(edgeCount * 2, rimEdges.size * 2))
        val outline = rimEdges
        for (e in 0 until edgeCount) {
            outline[e * 2] = -1
            val from = outlineFrom(edges, e)
            if (from < 0) continue
            val to = if (from == edges[e * 4]) edges[e * 4 + 1] else edges[e * 4]
            if (!flatten(mesh.weldVertex(from))) continue
            val fx = flatX; val fz = flatZ
            if (!flatten(mesh.weldVertex(to))) continue
            var nx = -(flatZ - fz)
            var nz = flatX - fx
            val l = sqrt(nx * nx + nz * nz)
            if (l < 1e-6f) continue
            nx /= l; nz /= l
            outX[from] = nx; outZ[from] = nz; outStamp[from] = stamp
            outline[e * 2] = from; outline[e * 2 + 1] = to
        }
        // The bands, and the fans where the outline turns outwards.
        val r = rim.clear()
        val ground = shadowY
        val solid = 0xFF000000.toInt()
        for (e in 0 until edgeCount) {
            val from = outline[e * 2]
            if (from < 0 || outStamp[from] != stamp) continue
            val to = outline[e * 2 + 1]
            val nx = outX[from]; val nz = outZ[from]
            flatten(mesh.weldVertex(from))
            val ax = flatX; val az = flatZ; val aw = flatWidth
            flatten(mesh.weldVertex(to))
            val bx = flatX; val bz = flatZ; val bw = flatWidth
            if (aw <= 0f && bw <= 0f) continue
            val a = r.upVertex(ax, ground, az, solid)
            val b = r.upVertex(bx, ground, bz, solid)
            val b2 = r.upVertex(bx + nx * bw, ground, bz + nz * bw, 0)
            val a2 = r.upVertex(ax + nx * aw, ground, az + nz * aw, 0)
            r.knownTriangle(a, b, b2)
            r.knownTriangle(a, b2, a2)
            // At its end, the next edge's way out: where the outline turns inwards there, the
            // two bands overlap and need nothing more.
            if (outStamp[to] != stamp || bw <= 0f) continue
            val mx = outX[to]; val mz = outZ[to]
            val dx = bx - ax; val dz = bz - az
            if (mx * dx + mz * dz <= 0f) continue
            var turn = nx * mx + nz * mz
            if (turn > 1f) turn = 1f else if (turn < -1f) turn = -1f
            // Most corners turn by less than a step, which a comparison tells: `acos` for each was
            // a twentieth of a whole frame of the example launcher's island.
            if (turn >= FAN_STEP_COS) {
                r.knownTriangle(b, b2, r.upVertex(bx + mx * bw, ground, bz + mz * bw, 0))
                continue
            }
            val angle = acos(turn)
            val steps = max(1, ceil(angle / FAN_STEP).toInt())
            // Turn from n towards m in their plane, a few degrees at a time.
            var px = mx - nx * turn
            var pz = mz - nz * turn
            val pl = sqrt(px * px + pz * pz)
            if (pl < 1e-6f) continue
            px /= pl; pz /= pl
            var previous = b2
            for (k in 1..steps) {
                val phi = angle * k / steps
                val c = cos(phi)
                val s = sin(phi)
                val next = r.upVertex(bx + (nx * c + px * s) * bw, ground, bz + (nz * c + pz * s) * bw, 0)
                r.knownTriangle(b, previous, next)
                previous = next
            }
        }
        if (r.triangleCount > 0) add(r, null, false, CAST_LEVEL, 0, shadow = false, rim = true)
    }

    /**
     * The place at which edge [e] of [edges] starts as part of the outline the sun sees, going
     * round its sunward side anticlockwise, or -1 when it is not on the outline.
     */
    private fun outlineFrom(edges: IntArray, e: Int): Int {
        val first = sunward[edges[e * 4 + 2]]
        val other = edges[e * 4 + 3]
        val second = other >= 0 && sunward[other]
        if (first == second) return -1
        // The first triangle goes round from the first end to the second, the other way
        // round in a mirror.
        return if (first != rimMirrored) edges[e * 4] else edges[e * 4 + 1]
    }

    private var rimMirrored = false

    // Where flatten put a vertex: on the ground, and the width of the rim there.
    private var flatX = 0f
    private var flatZ = 0f
    private var flatWidth = 0f

    /** Lays vertex [index] of the mesh in [world] on the ground along the sun; false if not finite. */
    private fun flatten(index: Int): Boolean {
        val at = index * 3
        val above = max(0f, world[at + 1] - shadowY)
        flatX = world[at] - shadowX * above
        flatZ = world[at + 2] - shadowZ * above
        flatWidth = shadowSoftness * above
        return flatX.isFinite() && flatZ.isFinite()
    }

    /** Lights the vertices of [mesh], added from [base] on, that a triangle kept uses. */
    private fun shade(mesh: Mesh, base: Int, lit: Boolean, tint: Int) {
        val tr = ((tint ushr 16) and 0xFF) / 255f / 255f
        val tg = ((tint ushr 8) and 0xFF) / 255f / 255f
        val tb = (tint and 0xFF) / 255f / 255f
        val ta = ((tint ushr 24) and 0xFF) / 255f / 255f
        val meshNormals = mesh.normals
        val meshColors = mesh.colors
        val vx = vx; val vy = vy; val vz = vz; val vc = vc; val used = used
        val n = normalsView
        var n0 = n[0]; var n1 = n[1]; var n2 = n[2]
        var n3 = n[3]; var n4 = n[4]; var n5 = n[5]
        var n6 = n[6]; var n7 = n[7]; var n8 = n[8]
        // A mesh's normals have a length of 1 (Mesh.vertex). Turned and moved, and scaled the
        // same way along every axis, they all keep one length, which the matrix can take out
        // once; only a mesh stretched along some axis needs each normal scaled on its own.
        val c0 = n0 * n0 + n1 * n1 + n2 * n2
        val c1 = n3 * n3 + n4 * n4 + n5 * n5
        val c2 = n6 * n6 + n7 * n7 + n8 * n8
        val d01 = n0 * n3 + n1 * n4 + n2 * n5
        val d02 = n0 * n6 + n1 * n7 + n2 * n8
        val d12 = n3 * n6 + n4 * n7 + n5 * n8
        val tolerance = c0 * 1e-4f
        val uniform = c0 > 0f && abs(c1 - c0) < tolerance && abs(c2 - c0) < tolerance &&
            abs(d01) < tolerance && abs(d02) < tolerance && abs(d12) < tolerance
        if (uniform) {
            val k = 1f / sqrt(c0)
            n0 *= k; n1 *= k; n2 *= k; n3 *= k; n4 *= k; n5 *= k; n6 *= k; n7 *= k; n8 *= k
        }
        val sunX = light[0]; val sunY = light[1]; val sunZ = light[2]
        val points = lamps
        val lamps = lampCount
        val fog = hasFog
        val fogFrom = fogStart
        val fogOver = 1f / (fogEnd - fogStart)
        val plain = if (picture != null) mesh.plain else null
        val vl = vl
        val finish = finish
        val vn = vn; val vo = vo
        // An even glow is on top of the light, also where only vertices are lit.
        val glow = if (lit) mesh.finish?.takeIf { it.glowPicture == null } else null
        val glowR = if (glow != null) glow.glow.red / 255f * glow.glowStrength else 0f
        val glowG = if (glow != null) glow.glow.green / 255f * glow.glowStrength else 0f
        val glowB = if (glow != null) glow.glow.blue / 255f * glow.glowStrength else 0f
        for (i in 0 until mesh.vertexCount) {
            val k = base + i
            if (!used[k]) continue
            val ex = vx[k]; val ey = vy[k]; val ez = vz[k]
            val argb = meshColors[i]
            var r = ((argb ushr 16) and 0xFF) * tr
            var g = ((argb ushr 8) and 0xFF) * tg
            var b = (argb and 0xFF) * tb
            val a = ((argb ushr 24) and 0xFF) * ta
            var lr = 1f
            var lg = 1f
            var lb = 1f
            if (lit) {
                val at = i * 3
                val mx = meshNormals[at]; val my = meshNormals[at + 1]; val mz = meshNormals[at + 2]
                var nx = n0 * mx + n3 * my + n6 * mz
                var ny = n1 * mx + n4 * my + n7 * mz
                var nz = n2 * mx + n5 * my + n8 * mz
                if (!uniform) {
                    val nl = nx * nx + ny * ny + nz * nz
                    if (nl > 0f) {
                        val inverse = 1f / sqrt(nl)
                        nx *= inverse; ny *= inverse; nz *= inverse
                    }
                }
                if (finish != null) {
                    vn[k * 3] = nx; vn[k * 3 + 1] = ny; vn[k * 3 + 2] = nz
                    val own = if (plain != null) plain[i] else argb
                    vo[k] = if (tint == WHITE) own else tinted(own, tint)
                }
                val sun = max(0f, nx * sunX + ny * sunY + nz * sunZ)
                lr = ambientR + lightR * sun
                lg = ambientG + lightG * sun
                lb = ambientB + lightB * sun
                for (q in 0 until lamps) {
                    val p = LAMP * q
                    val dx = points[p] - ex
                    val dy = points[p + 1] - ey
                    val dz = points[p + 2] - ez
                    val range = points[p + 6]
                    val squared = dx * dx + dy * dy + dz * dz
                    if (squared >= range * range || squared == 0f) continue
                    val facing = nx * dx + ny * dy + nz * dz
                    if (facing <= 0f) continue
                    val distance = sqrt(squared)
                    val fade = 1f - distance / range
                    var strength = facing / distance * fade * fade
                    val over = points[p + 10]
                    if (over != 0f) {
                        val along = -(dx * points[p + 7] + dy * points[p + 8] + dz * points[p + 9]) / distance
                        val share = along * over + 1f + points[p + 11]
                        if (share <= 0f) continue
                        if (share < 1f) strength *= share
                    }
                    lr += points[p + 3] * strength
                    lg += points[p + 4] * strength
                    lb += points[p + 5] * strength
                }
                r = min(1f, r * lr + glowR)
                g = min(1f, g * lg + glowG)
                b = min(1f, b * lb + glowB)
            }
            var t = 0f
            if (fog) {
                val distance = sqrt(ex * ex + ey * ey + ez * ez)
                // Clamped by hand: coerceIn is a call on Android's runtime, here once a vertex.
                t = (distance - fogFrom) * fogOver
                if (t < 0f) t = 0f else if (t > 1f) t = 1f
                r += (fogR - r) * t
                g += (fogG - g) * t
                b += (fogB - b) * t
            }
            vc[k] = argb(r, g, b, a)
            if (plain == null) continue
            // The same without the picture's colour, which this will be multiplied by. Fog tints
            // a picture with that rather than laying itself over it: its light parts take the
            // fog's colour, its dark ones stay dark.
            val own = plain[i]
            r = min(1f, ((own ushr 16) and 0xFF) * tr * lr + glowR)
            g = min(1f, ((own ushr 8) and 0xFF) * tg * lg + glowG)
            b = min(1f, (own and 0xFF) * tb * lb + glowB)
            vl[k] = argb(r + (fogR - r) * t, g + (fogG - g) * t, b + (fogB - b) * t, ((own ushr 24) and 0xFF) * ta)
        }
    }

    /** Cuts a triangle that crosses the near plane; what is in front stays, as one or two. */
    private fun clipNear(a: Int, b: Int, c: Int, aIn: Boolean, bIn: Boolean, cIn: Boolean, level: Int) {
        // Turn the corners round so that the odd one out comes first; the order round stays.
        val inside = (if (aIn) 1 else 0) + (if (bIn) 1 else 0) + (if (cIn) 1 else 0)
        var p = a; var q = b; var r = c
        if (inside == 1) {
            if (bIn) { p = b; q = c; r = a } else if (cIn) { p = c; q = a; r = b }
            // p in front, q and r behind: one smaller triangle.
            val pq = cut(p, q)
            val pr = cut(p, r)
            keep(p, pq, pr, level)
        } else {
            if (!bIn) { p = b; q = c; r = a } else if (!cIn) { p = c; q = a; r = b }
            // p behind, q and r in front: a quad, as two triangles.
            val qp = cut(q, p)
            val rp = cut(r, p)
            keep(qp, q, r, level)
            keep(qp, r, rp, level)
        }
    }

    /** A new vertex where the edge from [from] (in front) to [to] (behind) meets the near plane. */
    private fun cut(from: Int, to: Int): Int {
        val plane = -near
        val t = (vz[from] - plane) / (vz[from] - vz[to])
        ensureVertices(vertices + 1)
        val k = vertices++
        vx[k] = vx[from] + (vx[to] - vx[from]) * t
        vy[k] = vy[from] + (vy[to] - vy[from]) * t
        vz[k] = plane
        vc[k] = mixArgb(vc[from], vc[to], t)
        if (picture != null || finish != null) {
            vl[k] = mixArgb(vl[from], vl[to], t)
            vu[k] = vu[from] + (vu[to] - vu[from]) * t
            vv[k] = vv[from] + (vv[to] - vv[from]) * t
        }
        if (finish != null) {
            for (i in 0 until 3) vn[k * 3 + i] = vn[from * 3 + i] + (vn[to * 3 + i] - vn[from * 3 + i]) * t
            vo[k] = mixArgb(vo[from], vo[to], t)
        }
        used[k] = true
        return k
    }

    private fun ensureTriangles(count: Int) {
        if (count <= levels.size) return
        val size = max(count, levels.size * 2)
        levels = levels.copyOf(size); depths = depths.copyOf(size); corners = corners.copyOf(size * 3)
        sortKeys = IntArray(size); order = IntArray(size); spare = IntArray(size)
        callOf = IntArray(size)
    }

    private fun keep(a: Int, b: Int, c: Int, level: Int) = keep(a, b, c, level, -(vz[a] + vz[b] + vz[c]) / 3f)

    private fun keep(a: Int, b: Int, c: Int, level: Int, distance: Float) {
        ensureTriangles(triangles + 1)
        val at = triangles * 3
        corners[at] = a; corners[at + 1] = b; corners[at + 2] = c
        if (distance < nearest) nearest = distance
        if (distance > furthest) furthest = distance
        levels[triangles] = level
        if (level == CAST_LEVEL) castTriangles++
        depths[triangles] = distance
        triangles++
    }

    /**
     * Puts the triangles' numbers into [order]: by layer, within a layer the furthest first,
     * and at equal depth in the order they came in. Depths are cut to 16 bits of the range
     * this frame's triangles span, finer than the sort by middles can make use of.
     */
    private fun sort() {
        val n = triangles
        val span = furthest - nearest
        val scale = if (span > 0f) 65535f / span else 0f
        for (t in 0 until n) {
            var farFirst = ((furthest - depths[t]) * scale).toInt()
            if (farFirst < 0) farFirst = 0 else if (farFirst > 65535) farFirst = 65535
            sortKeys[t] = (levels[t] shl 16) or farFirst
        }
        // The calls in their order, which is not that of their triangles once those of the
        // copied calls were put behind the others.
        var at = 0
        for (i in 0 until call) {
            val entry = kept[i]
            for (t in entry.first until entry.end) {
                order[at++] = t
                callOf[t] = i
            }
        }
        // The least significant digit first; each pass is stable, so the earlier ones hold within
        // ties. Two passes over long digits touch many triangles less often than three over
        // short ones, but have sixteen times the counts to go through.
        val bits = if (n < LONG_DIGITS) 8 else 12
        val digits = 1 shl bits
        var from = order
        var to = spare
        for (shift in 0 until KEY_BITS step bits) {
            counts.fill(0, 0, digits)
            // How many there are of each does not depend on the order.
            for (t in 0 until n) counts[(sortKeys[t] ushr shift) and (digits - 1)]++
            var sum = 0
            for (d in 0 until digits) {
                val c = counts[d]
                counts[d] = sum
                sum += c
            }
            for (i in 0 until n) {
                val t = from[i]
                val d = (sortKeys[t] ushr shift) and (digits - 1)
                to[counts[d]++] = t
            }
            val swap = from; from = to; to = swap
        }
        // The last pass's result lies in one of the two arrays, the other is the spare one.
        order = from
        spare = to
    }

    // What the last frame that was written out consisted of, and how many triangles it gave
    // the scene: a frame like it leaves the rows as they are.
    private var writtenCalls = -1
    private var writtenTriangles = 0
    private var writtenWidth = 0f
    private var writtenHeight = 0f
    private var writtenFocalX = 0f
    private var writtenFocalY = 0f
    private var writtenMended = false

    /** How many frames in a row gave the scene what was written before, without sorting; for tests. */
    internal var unchangedFrames = 0
        private set

    // What stood still in the last frames, sorted and as it is written to the scene, so that a
    // frame in which a figure moves through a scene sorts the figure's triangles alone and
    // puts them in between: per triangle that shows its sort key and its call, and its
    // numbers in a row. It holds for frames that copy at least the same calls (the others they
    // copy are put in with what moves) and span the same distances, which the keys and the
    // depths are relative to.
    private var stillReady = false
    private var stillCount = 0
    // Another number whenever these were written.
    private var stillEdition = 0
    private var stillKeys = EMPTY_INTS
    private var stillCalls = EMPTY_INTS
    private var stillXy = EMPTY_FLOATS
    private var stillColors = EMPTY_INTS
    private var stillDepths = EMPTY_FLOATS
    private val stillPictures = TrianglePictures(0)
    private var stillPictured = false
    private var stillFinished = false
    private var stillNear = 0f
    private var stillFar = 0f
    private val stillLevels = BooleanArray(256)
    private var stillLevelCount = 0
    private val banded = BooleanArray(256)
    private var lastCalls = -1
    private var lastNearest = 0f
    private var lastFurthest = 0f
    private var lastNear = 0f
    private var lastFar = 0f

    /** How many frames in a row sorted only what moved; for tests. */
    internal var mergedFrames = 0
        private set

    /** Projects, sorts and writes what was drawn into [scene], at ([x], [y]) on it. */
    internal fun finish(scene: Scene, x: Float, y: Float, hasDepthBuffer: Boolean = false) {
        val mending = mendOverlaps && !hasDepthBuffer
        // The frame's triangles are so far those of the calls that were not copied. What the
        // others add is known without looking at theirs.
        var total = triangles
        workedOutTriangles = triangles
        sortedTriangles = 0
        if (call != lastCalls) stillReady = false
        lastCalls = call
        // The triangles that would stand still from now on, and those of them that do not yet.
        var resting = 0
        var joining = 0
        pictured = false
        finished = false
        for (i in 0 until call) {
            val entry = kept[i]
            if (entry.picture != null) pictured = true
            if (entry.finish != null) { pictured = true; finished = true }
            if (!entry.copied) {
                entry.rested = 0
                if (entry.still) { entry.still = false; stillReady = false }
                continue
            }
            if (entry.triangleCount == 0) continue
            if (entry.rested < STILL_FRAMES_AGAIN) entry.rested++
            if (entry.rested >= entry.patience) {
                resting += entry.triangleCount
                if (!entry.still) joining += entry.triangleCount
            }
            if (entry.nearest < nearest) nearest = entry.nearest
            if (entry.furthest > furthest) furthest = entry.furthest
            total += entry.triangleCount
            castTriangles += entry.castCount
        }
        keptTriangles = total
        val sameRange = nearest == lastNearest && furthest == lastFurthest
        lastNearest = nearest
        lastFurthest = furthest
        if (!sameRange) stillReady = false
        if (total == 0) return
        val sameCanvas = width == writtenWidth && height == writtenHeight && focalX == writtenFocalX && focalY == writtenFocalY
        // Nothing moved: every call copied what it added to the frame before (so the camera and
        // the light are that frame's too), and the canvas is as large. Projected and sorted,
        // this would come out as it did then, and that is still in the arrays.
        if (copiedCalls == call && call == writtenCalls && total == writtenTriangles && sameCanvas && mending == writtenMended) {
            unchangedFrames++
            emit(scene, x, y)
            return
        }
        unchangedFrames = 0
        writtenCalls = call
        writtenTriangles = total
        writtenWidth = width
        writtenHeight = height
        writtenFocalX = focalX
        writtenFocalY = focalY
        writtenMended = mending
        // What was mended may lie elsewhere once something in front of it moved.
        if (mending || joining > STILL_LEAST) stillReady = false
        val ready = stillReady && sameCanvas
        if (!ready) for (i in 0 until call) { val entry = kept[i]; entry.still = entry.copied && entry.rested >= entry.patience }
        for (i in 0 until call) if (kept[i].copied && !kept[i].still) paste(kept[i])
        if (ready && merge(hasDepthBuffer)) {
            mergedFrames++
            sortedTriangles = triangles
            emit(scene, x, y)
            return
        }
        mergedFrames = 0
        stillReady = false
        val movedVertices = vertices
        for (i in 0 until call) if (kept[i].still) paste(kept[i])
        project()
        val sameSpan = wNear == lastNear && wFar == lastFar
        lastNear = wNear
        lastFar = wFar
        sort()
        sortedTriangles = triangles
        // The levels in use, lowest first, each a band of depths of its own.
        banded.fill(false)
        var band = -1
        var last = -1
        for (k in 0 until triangles) {
            val level = levels[order[k]]
            if (level != last) { band++; bands[level] = band; banded[level] = true; last = level }
        }
        bandCount = band + 1
        // Sorted by level, the shadows cast lie together, after the ground and what is below.
        var under = 0
        if (castTriangles > 0) {
            while (levels[order[under]] < CAST_LEVEL) under++
        }
        val cast = castTriangles
        if (mending) mendOrder()
        writeAll(groundRow, 0, if (cast > 0) under else 0)
        writeAll(shadowRow, under, under + cast)
        writeAll(restRow, if (cast > 0) under + cast else 0, triangles)
        // Most of the scene stood still for a while: likely not for the last time.
        if (!mending && sameRange && sameSpan && sameCanvas && resting > max(triangles - resting, STILL_LEAST)) keepStill(movedVertices)
        emit(scene, x, y)
    }

    private var overlaps: OverlapOrder? = null

    /** Mends the order of the triangles, layer by layer; the ground and its shadows lie flat below all. */
    private fun mendOrder() {
        val overlaps = overlaps ?: OverlapOrder().also { overlaps = it }
        var start = 0
        while (start < triangles) {
            val level = levels[order[start]]
            var end = start + 1
            while (end < triangles && levels[order[end]] == level) end++
            if (level > CAST_LEVEL) overlaps.mend(order, start, end, corners, px, py, pw, vc, width, height)
            start = end
        }
    }

    /** Puts the frame's vertices on the canvas, and finds the nearest and the furthest of them. */
    private fun project() {
        val halfW = width / 2f
        val halfH = height / 2f
        val scaleX = halfW * focalX
        val scaleY = halfH * focalY
        var wMax = 0f
        var wMin = Float.MAX_VALUE
        if (besideFar < 0f) {
            wMax = -1f / besideNear
            wMin = -1f / besideFar
        }
        for (i in 0 until vertices) {
            // Vertices behind the near plane are used by no triangle that is kept.
            if (!used[i]) continue
            val w = -1f / vz[i]
            px[i] = halfW + scaleX * vx[i] * w
            py[i] = halfH - scaleY * vy[i] * w
            pw[i] = w
            if (w > wMax) wMax = w
            if (w < wMin) wMin = w
        }
        wNear = wMax
        wFar = wMin
    }

    /** Writes the sorted triangles from [from] to [to] into [row], all of them. */
    private fun writeAll(row: TriangleRow, from: Int, to: Int) {
        row.front.clear()
        row.back.clear()
        val piece = row.begin()
        piece.room(to - from, pictured, finished)
        piece.count = write(from, to, piece.xy, piece.colors, piece.depths, piece.pictures, 0)
    }

    /**
     * Keeps what the calls that stand still gave this frame, which is sorted, for [merge]. Their vertices
     * are those from [movedVertices] on.
     */
    private fun keepStill(movedVertices: Int) {
        var n = 0
        stillPictured = pictured
        stillFinished = finished
        stillLevels.fill(false)
        stillLevelCount = 0
        for (k in 0 until triangles) {
            val t = order[k]
            val call = callOf[t]
            if (!kept[call].still) continue
            val level = levels[t]
            if (!stillLevels[level]) { stillLevels[level] = true; stillLevelCount++ }
            if (stillKeys.size == n) {
                val size = max(triangles, n * 2)
                stillKeys = stillKeys.copyOf(size); stillCalls = stillCalls.copyOf(size); stillXy = stillXy.copyOf(size * 6)
                stillColors = stillColors.copyOf(size * 3); stillDepths = stillDepths.copyOf(size * 3)
            }
            if (pictured) stillPictures.ensure(stillKeys.size, keep = true, finished)
            if (write(k, k + 1, stillXy, stillColors, stillDepths, stillPictures, n) == n) continue
            stillKeys[n] = sortKeys[t]
            stillCalls[n] = call
            n++
        }
        stillCount = n
        stillNear = wNear
        stillFar = wFar
        // The nearest and the furthest of the vertices that stand still, which lie after the
        // others: together with the moving ones of a later frame they must span what the
        // depths kept here are relative to.
        var wMax = 0f
        var wMin = Float.MAX_VALUE
        for (i in movedVertices until vertices) {
            if (!used[i]) continue
            val w = pw[i]
            if (w > wMax) wMax = w
            if (w < wMin) wMin = w
        }
        stillOwnNear = wMax
        stillOwnFar = wMin
        stillEdition++
        stillReady = true
    }

    private var stillOwnNear = 0f
    private var stillOwnFar = 0f

    /**
     * Writes a frame whose copied calls are those [keepStill] kept: sorts the triangles of the
     * others and writes them between the kept ones, which gives what sorting all of them would.
     * Answers false, having written nothing, when the kept ones do not fit this frame.
     */
    private fun merge(hasDepthBuffer: Boolean): Boolean {
        // Kept before anything had a picture on it.
        if (pictured != stillPictured || finished != stillFinished) return false
        project()
        wNear = max(wNear, stillOwnNear)
        wFar = min(wFar, stillOwnFar)
        if (wNear != stillNear || wFar != stillFar) return false
        sort()
        // The same levels in use, or the bands of the depths would be others.
        var inUse = stillLevelCount
        var last = -1
        var freshUnder = 0
        var freshCast = 0
        for (k in 0 until triangles) {
            val level = levels[order[k]]
            if (level < CAST_LEVEL) freshUnder++ else if (level == CAST_LEVEL) freshCast++
            if (level == last) continue
            last = level
            if (!banded[level]) return false
            if (!stillLevels[level]) inUse++
        }
        if (inUse != bandCount) return false
        val cast = castTriangles > 0
        val under = if (cast) stillBefore(0, CAST_LEVEL shl 16, 0) else 0
        val over = if (cast) stillBefore(under, (CAST_LEVEL + 1) shl 16, 0) else 0
        val freshOver = if (cast) freshUnder + freshCast else 0
        // A depth buffer compares the depths within one operation, so there it stays one.
        val apart = !hasDepthBuffer && !pictured
        mergeInto(groundRow, 0, under, 0, if (cast) freshUnder else 0, apart)
        mergeInto(shadowRow, under, over, if (cast) freshUnder else 0, freshOver, apart)
        mergeInto(restRow, over, stillCount, freshOver, triangles, apart)
        return true
    }

    /**
     * Writes the kept triangles from [stillFrom] to [stillTo] and the frame's own from
     * [freshFrom] to [freshTo] in [order], both sorted, as one sorted [row]: the kept ones
     * before and after all of the frame's own, if there are enough of them and [apart] is
     * given, at the row's ends, where they are likely to be already, and so are long runs of
     * them that lie between the frame's own.
     */
    private fun mergeInto(row: TriangleRow, stillFrom: Int, stillTo: Int, freshFrom: Int, freshTo: Int, apart: Boolean) {
        var from = stillFrom
        var end = stillTo
        if (apart) {
            var before = stillTo
            var after = stillTo
            if (freshTo > freshFrom) {
                val first = order[freshFrom]
                val last = order[freshTo - 1]
                before = stillBefore(stillFrom, sortKeys[first], callOf[first], stillTo)
                after = stillBefore(before, sortKeys[last], callOf[last], stillTo)
            }
            from += row.front.lengthOf(before - stillFrom)
            end -= row.back.lengthOf(stillTo - after)
            row.front.take(stillXy, stillColors, stillDepths, stillFrom, from, stillEdition)
            row.back.take(stillXy, stillColors, stillDepths, end, stillTo, stillEdition)
        } else {
            row.front.clear()
            row.back.clear()
        }
        var piece = row.begin()
        // In pieces it is only known on the way how many come into each.
        if (!apart) piece.room(end - from + freshTo - freshFrom, pictured, finished)
        var k = freshFrom
        while (true) {
            val to = if (k == freshTo) end else stillBefore(from, sortKeys[order[k]], callOf[order[k]], end)
            if (to > from) {
                if (apart && row.liesApart(from, to, stillEdition)) {
                    row.part().take(stillXy, stillColors, stillDepths, from, to, stillEdition)
                    piece = row.moving(row.parts)
                } else {
                    if (apart) piece.room(to - from, pictured, finished)
                    val out = piece.count
                    stillXy.copyInto(piece.xy, out * 6, from * 6, to * 6)
                    stillColors.copyInto(piece.colors, out * 3, from * 3, to * 3)
                    piece.depths?.let { stillDepths.copyInto(it, out * 3, from * 3, to * 3) }
                    if (pictured) piece.pictures?.copyFrom(stillPictures, from, to, out)
                    piece.count = out + to - from
                }
                from = to
            }
            if (k == freshTo) break
            // And those that follow before the next kept one.
            val first = k++
            while (k < freshTo && (from == end || !stillComesBefore(from, sortKeys[order[k]], callOf[order[k]]))) k++
            if (apart) piece.room(k - first, pictured, finished)
            piece.count = write(first, k, piece.xy, piece.colors, piece.depths, piece.pictures, piece.count)
        }
    }

    /**
     * The first kept triangle, from [from] on, that is not drawn before one with [key] of
     * [call]. It is mostly close by, so the steps grow from there until they pass it.
     */
    private fun stillBefore(from: Int, key: Int, call: Int, to: Int = stillCount): Int {
        var low = from
        var high = from
        var step = 1
        while (high < to && stillComesBefore(high, key, call)) {
            low = high + 1
            high += step
            step *= 2
        }
        if (high > to) high = to
        while (low < high) {
            val middle = (low + high) ushr 1
            if (stillComesBefore(middle, key, call)) low = middle + 1 else high = middle
        }
        return low
    }

    private fun stillComesBefore(at: Int, key: Int, call: Int): Boolean {
        val other = stillKeys[at]
        return other < key || (other == key && stillCalls[at] < call)
    }

    /** Gives [scene] the triangles written for the ground, the shadows cast and the rest, at ([x], [y]). */
    private fun emit(scene: Scene, x: Float, y: Float) {
        if (groundRow.isEmpty && shadowRow.isEmpty && restRow.isEmpty) return
        if (finished) {
            lampsOfFinishes()
            restRow.moving(0).pictures?.finishLight?.copyFrom(finishLight)
            groundRow.moving(0).pictures?.finishLight?.copyFrom(finishLight)
        }
        scene.pushClip(x, y, width, height)
        groundRow.emit(scene, x, y, width, height, pictured, relit = finished)
        if (!shadowRow.isEmpty) {
            // Opaque within a layer that is not: where shadows overlap, the ground is no darker.
            // A renderer makes room off screen for all that a layer may draw, which without a
            // clip is the window: cleared, drawn over it and laid back in every frame, for
            // shadows that lie on a part of it.
            clipToShadows(scene, x, y)
            scene.pushLayer(shadowOpacity)
            shadowRow.emit(scene, x, y, width, height, pictured = false, relit = false)
            scene.popLayer()
            scene.popClip()
        }
        restRow.emit(scene, x, y, width, height, pictured, relit = finished)
        scene.popClip()
    }

    /**
     * Clips [scene] to where the shadows written lie on the canvas at ([x], [y]): whole pixels
     * with one to spare on each side, so that the clip's own edge touches none.
     */
    private fun clipToShadows(scene: Scene, x: Float, y: Float) {
        var left = width
        var top = height
        var right = 0f
        var bottom = 0f
        for (i in -1..shadowRow.parts) {
            val still = if (i < 0) shadowRow.front else if (i < shadowRow.parts) shadowRow.still(i) else shadowRow.back
            if (still.count > 0) {
                left = min(left, still.left); top = min(top, still.top)
                right = max(right, still.right); bottom = max(bottom, still.bottom)
            }
            if (i < 0) continue
            val moving = shadowRow.moving(i)
            val points = moving.xy
            var at = 0
            while (at < moving.count * 6) {
                val px = points[at]
                val py = points[at + 1]
                if (px < left) left = px
                if (px > right) right = px
                if (py < top) top = py
                if (py > bottom) bottom = py
                at += 2
            }
        }
        left = max(0f, floor(left) - 1f)
        top = max(0f, floor(top) - 1f)
        right = min(width, ceil(right) + 1f)
        bottom = min(height, ceil(bottom) + 1f)
        scene.pushClip(x + left, y + top, max(0f, right - left), max(0f, bottom - top))
    }

    /**
     * Writes the sorted triangles from [from] to [to] that reach into the canvas into [xy],
     * [colors] and [depths], which are large enough, after the [at] that are there, and says
     * how many are there then. A depth is the level's
     * band (the highest level nearest) and within it where the corner lies between the nearest
     * and the furthest vertex of the frame, by one over the distance, which changes evenly
     * across a triangle on the screen, as a GPU blends depths. Bands do not touch, so that a
     * corner at the far end of one is still nearer than any of the band behind.
     */
    private fun write(
        from: Int, to: Int, xy: FloatArray, colors: IntArray, depths: FloatArray?, pictures: TrianglePictures?, at: Int,
    ): Int {
        val bandSize = 1f / bandCount
        val within = if (wNear > wFar) bandSize * BAND_FILL / (wNear - wFar) else 0f
        val wNear = wNear
        var out = at
        for (k in from until to) {
            val t = order[k]
            val a = corners[t * 3]
            val b = corners[t * 3 + 1]
            val c = corners[t * 3 + 2]
            val ax = px[a]; val ay = py[a]; val bx = px[b]; val by = py[b]; val cx = px[c]; val cy = py[c]
            // Wholly beside the canvas: nothing to draw.
            if ((ax < 0f && bx < 0f && cx < 0f) || (ax > width && bx > width && cx > width)) continue
            if ((ay < 0f && by < 0f && cy < 0f) || (ay > height && by > height && cy > height)) continue
            val o = out * 6
            xy[o] = ax; xy[o + 1] = ay; xy[o + 2] = bx; xy[o + 3] = by; xy[o + 4] = cx; xy[o + 5] = cy
            colors[out * 3] = vc[a]; colors[out * 3 + 1] = vc[b]; colors[out * 3 + 2] = vc[c]
            if (depths != null) {
                val start = (bandCount - 1 - bands[levels[t]]) * bandSize
                depths[out * 3] = start + (wNear - pw[a]) * within
                depths[out * 3 + 1] = start + (wNear - pw[b]) * within
                depths[out * 3 + 2] = start + (wNear - pw[c]) * within
            }
            if (pictures != null && pictured) {
                val picture = kept[callOf[t]].picture
                pictures.pictures[out] = picture
                val finish = kept[callOf[t]].finish
                if (pictures.finishLight != null) pictures.finishes[out] = finish
                if (finish != null) {
                    writeFace(pictures, out, 0, a)
                    writeFace(pictures, out, 1, b)
                    writeFace(pictures, out, 2, c)
                }
                if (picture != null || finish != null) {
                    val places = pictures.places
                    places[o] = vu[a]; places[o + 1] = vv[a]; places[o + 2] = vu[b]; places[o + 3] = vv[b]; places[o + 4] = vu[c]; places[o + 5] = vv[c]
                    val light = pictures.light
                    light[out * 3] = vl[a]; light[out * 3 + 1] = vl[b]; light[out * 3 + 2] = vl[c]
                }
            }
            out++
        }
        return out
    }

    /** Writes vertex [v] as corner [corner] of triangle [out], which has a finish. */
    private fun writeFace(pictures: TrianglePictures, out: Int, corner: Int, v: Int) {
        val faces = pictures.faces
        val at = out * 18 + corner * 6
        faces[at] = vx[v]; faces[at + 1] = vy[v]; faces[at + 2] = vz[v]
        faces[at + 3] = vn[v * 3]; faces[at + 4] = vn[v * 3 + 1]; faces[at + 5] = vn[v * 3 + 2]
        pictures.tints[out * 3 + corner] = vo[v]
    }

    /** How many calls the last frame copied from the frame before; for tests. */
    internal var copiedCalls = 0
        private set

    /** How many triangles the last frame kept after culling and clipping, copied or not. */
    internal var keptTriangles = 0
        private set

    /** How many of [keptTriangles] come from calls that were not copied. */
    internal var workedOutTriangles = 0
        private set

    /** How many triangles the last frame sorted. */
    internal var sortedTriangles = 0
        private set

    private fun ensureVertices(count: Int) {
        if (count <= vx.size) return
        val size = max(count, vx.size * 2)
        vx = vx.copyOf(size); vy = vy.copyOf(size); vz = vz.copyOf(size)
        vc = vc.copyOf(size); px = px.copyOf(size); py = py.copyOf(size); pw = pw.copyOf(size)
        used = used.copyOf(size)
        if (vl.isNotEmpty()) roomForPictures()
        if (vo.isNotEmpty()) roomForFinishes()
    }

    /** Makes the arrays for the vertices of meshes with a finish as large as the others. */
    private fun roomForFinishes() {
        val size = vx.size
        if (vo.size >= size) return
        vo = vo.copyOf(size); vn = vn.copyOf(size * 3)
    }

    /** Makes the arrays for the vertices of meshes with a picture as large as the others. */
    private fun roomForPictures() {
        val size = vx.size
        if (vl.size >= size) return
        vl = vl.copyOf(size); vu = vu.copyOf(size); vv = vv.copyOf(size)
    }

    companion object {
        /** The layer of [ground]: under everything else. */
        const val GROUND_LAYER = -2

        /** The layer of [softShadow]: on the ground, under everything else. */
        const val SHADOW_LAYER = -1

        private val DEFAULT_SHADOW = Color(0x40000000)

        // A tint that leaves a mesh's colours as they are.
        private const val WHITE = 0xFFFFFFFF.toInt()

        // Layers become levels that leave a place for the shadows cast: between the ground's
        // and the soft shadows', where no layer can go. Odd for layers, so the sort's byte holds
        // layers from -64 to 63.
        private const val CAST_LEVEL = 2 * (GROUND_LAYER + 64) + 2

        // How high the sun stands (the sine of its height) when shadows begin to fade, about 12°.
        private const val SHADOW_FADE_RISE = 0.2f

        // The angle a fan of a shadow's rim turns by at most per triangle: 30°.
        private const val FAN_STEP = (PI / 6).toFloat()
        private val FAN_STEP_COS = cos(FAN_STEP)

        // How much of its band the depths of a level fill, leaving a gap to the next.
        private const val BAND_FILL = 0.98f

        // How many triangles must stand still for it to be worth keeping them sorted.
        private const val STILL_LEAST = 256

        // The bits of a triangle's sort key, and from how many triangles on long digits sort sooner.
        private const val KEY_BITS = 24
        private const val LONG_DIGITS = 1024

        // For how many frames a mesh must be copied to count to that, and for how many one
        // that moved: a second or two, as each change to what counts sorts the scene anew.
        private const val STILL_FRAMES = 2
        private const val STILL_FRAMES_AGAIN = 40

        // How far something must move to be seen to, in pixels of the screen. An edge's soft
        // band is one wide, and changes by a quarter of its strength on that way.
        private const val SEEN_MOVE = 0.25f

        // How far something must get from one frame to the next, in the same pixels, for its
        // straight edges to need no soft band, and how thin it is when they keep it all the same.
        private const val SWIFT = 4f
        private const val THIN = 3f

        // What of a mesh's triangle shows, in [shown].
        private const val HIDDEN: Byte = 0
        private const val SHOWN: Byte = 1
        private const val CUT: Byte = 2
        private const val BESIDE: Byte = 3

        private val EMPTY_FLOATS = FloatArray(0)
        private val EMPTY_INTS = IntArray(0)
    }
}

/**
 * How many times longer the 4x4 matrix at [at] in [m] makes a vector at most: exactly that for
 * turns, moves and scales, and never less when they are mixed so that a shape comes out slanted.
 */
internal fun stretch(m: FloatArray, at: Int): Float {
    val a = m[at]; val b = m[at + 1]; val c = m[at + 2]
    val d = m[at + 4]; val e = m[at + 5]; val f = m[at + 6]
    val g = m[at + 8]; val h = m[at + 9]; val i = m[at + 10]
    val xx = a * a + b * b + c * c
    val yy = d * d + e * e + f * f
    val zz = g * g + h * h + i * i
    val xy = abs(a * d + b * e + c * f)
    val xz = abs(a * g + b * h + c * i)
    val yz = abs(d * g + e * h + f * i)
    return sqrt(max(xx + xy + xz, max(yy + xy + yz, zz + xz + yz)))
}

// A layer's level in the sort; see CAST_LEVEL.
private fun levelOf(layer: Int): Int {
    val clamped = if (layer < -64) -64 else if (layer > 63) 63 else layer
    return 2 * (clamped + 64) + 1
}

// The numbers of a lamp in view space: its place, its colour, its range, the way a spot shines and
// the two that make its cone; see Scene3DScope.aim.
private const val LAMP = 12

// Outside the class: a private function of a companion object is reached through an accessor,
// a call per use on Android's runtime, and these run once a vertex.
/** [color] times [tint], channel by channel. */
private fun tinted(color: Int, tint: Int): Int {
    fun channel(shift: Int) = (((color ushr shift) and 0xFF) * ((tint ushr shift) and 0xFF) + 127) / 255 shl shift
    return channel(24) or channel(16) or channel(8) or channel(0)
}

private fun argb(r: Float, g: Float, b: Float, a: Float): Int =
    (channel(a) shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)

private fun channel(value: Float): Int {
    val c = (value * 255f + 0.5f).toInt()
    return if (c < 0) 0 else if (c > 255) 255 else c
}

private fun mixArgb(from: Int, to: Int, t: Float): Int {
    var result = 0
    var shift = 0
    while (shift < 32) {
        val a = (from ushr shift) and 0xFF
        val b = (to ushr shift) and 0xFF
        var c = ((a + (b - a) * t) + 0.5f).toInt()
        if (c < 0) c = 0 else if (c > 255) c = 255
        result = result or (c shl shift)
        shift += 8
    }
    return result
}
