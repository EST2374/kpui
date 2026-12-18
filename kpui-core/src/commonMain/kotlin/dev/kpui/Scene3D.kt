package dev.kpui

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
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
}

/** A lamp at [position] that lights what is within [range] of it, less with distance. */
class PointLight(val position: Point3D, val color: Color = Color.White, val range: Float = 10f)

/**
 * Air between the camera and what it sees: from [start] away from the camera on, colours fade
 * towards [color], and from [end] on they are [color]. Fog in the colour of the sky behind a
 * scene makes its far parts soft and light, as distance does outdoors.
 */
class Fog(val color: Color, val start: Float, val end: Float)

/**
 * How a [PaintScope.scene3d] is lit, per vertex: [ambient] everywhere, a light from far away
 * (the sun or the moon) shining from [direction], so on what faces that way, in [color], and
 * the [points], lamps that light what is near them. [fog] fades distant colours. A surface
 * gets its own colour times the light that falls on it.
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
 * into the canvas as one [Scene.triangles], clipped to the canvas.
 *
 * Sorting is by the middle of each triangle and needs no depth buffer, which is what lets
 * every renderer draw it. Large triangles next to small ones can come out in the wrong order:
 * a floor is one, so floors go in with [ground] and lie under everything else, and soft
 * shadows ([softShadow]) lie on them.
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
    private var points = FloatArray(7 * 4)
    private var pointCount = 0
    private var fogStart = 0f
    private var fogEnd = 0f
    private var fogR = 0f
    private var fogG = 0f
    private var fogB = 0f
    private var hasFog = false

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
    private var vertices = 0

    // The triangles: three vertices each, and a key per triangle that sorts them.
    private var corners = IntArray(3 * 256)
    private var keys = LongArray(256)
    private var triangles = 0

    // What the scene gets; kept, see Scene.triangles.
    private var xy = FloatArray(6 * 256)
    private var colors = IntArray(3 * 256)

    private val shadowTransform = Transform3D()

    /**
     * Draws [mesh], placed by [transform] (none: as it is). [lit] shades it by [lighting];
     * without, it shows its own colours, faded by the fog. A lower [layer] is drawn before
     * every higher one, whatever the distances; within a layer, back to front.
     */
    fun mesh(mesh: Mesh, transform: Transform3D? = null, lit: Boolean = true, layer: Int = 0) {
        add(mesh, transform?.m, lit, layer, 0xFFFFFFFF.toInt())
    }

    /** Draws [mesh] under everything else in the scene, [GROUND_LAYER]: a floor, a road, a lawn. */
    fun ground(mesh: Mesh, transform: Transform3D? = null, lit: Boolean = true) {
        add(mesh, transform?.m, lit, GROUND_LAYER, 0xFFFFFFFF.toInt())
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
        add(Mesh.softDisc, shadowTransform.m, false, SHADOW_LAYER, color.argb)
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

    internal fun begin(camera: Camera, lighting: Lighting, width: Float, height: Float) {
        this.camera = camera
        this.lighting = lighting
        this.width = width
        this.height = height
        vertices = 0
        triangles = 0
        near = camera.near
        far = camera.far
        val f = 1f / tan(camera.fieldOfView * PI.toFloat() / 360f)
        focalY = f
        focalX = f * height / width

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
        lightR = lighting.color.red / 255f
        lightG = lighting.color.green / 255f
        lightB = lighting.color.blue / 255f
        ambientR = lighting.ambient.red / 255f
        ambientG = lighting.ambient.green / 255f
        ambientB = lighting.ambient.blue / 255f
        val lamps = lighting.points
        pointCount = lamps.size
        if (points.size < 7 * pointCount) points = FloatArray(7 * pointCount)
        for (i in 0 until pointCount) {
            val p = lamps[i]
            val at = 7 * i
            val q = p.position
            points[at] = v[0] * q.x + v[1] * q.y + v[2] * q.z + v[9]
            points[at + 1] = v[3] * q.x + v[4] * q.y + v[5] * q.z + v[10]
            points[at + 2] = v[6] * q.x + v[7] * q.y + v[8] * q.z + v[11]
            points[at + 3] = p.color.red / 255f
            points[at + 4] = p.color.green / 255f
            points[at + 5] = p.color.blue / 255f
            points[at + 6] = max(p.range, 0.0001f)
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
    }

    // Transforms, lights and keeps the vertices of [mesh]; keeps its triangles that show.
    private fun add(mesh: Mesh, model: FloatArray?, lit: Boolean, layer: Int, tint: Int) {
        val nv = mesh.vertexCount
        if (nv == 0 || mesh.triangleCount == 0) return
        val v = view
        val mv = modelView
        if (model == null) {
            Transform3D.identity(mv)
        } else {
            model.copyInto(mv)
        }
        // Model to view: the view's rotation and move after the model's transform.
        for (c in 0 until 4) {
            val x = mv[c * 4]; val y = mv[c * 4 + 1]; val z = mv[c * 4 + 2]; val w = mv[c * 4 + 3]
            mv[c * 4] = v[0] * x + v[1] * y + v[2] * z + v[9] * w
            mv[c * 4 + 1] = v[3] * x + v[4] * y + v[5] * z + v[10] * w
            mv[c * 4 + 2] = v[6] * x + v[7] * y + v[8] * z + v[11] * w
        }
        Mesh.normalMatrix(mv, normalsView)
        val mirrored = Mesh.determinant3(mv) < 0f

        ensureVertices(vertices + nv)
        val tr = ((tint ushr 16) and 0xFF) / 255f
        val tg = ((tint ushr 8) and 0xFF) / 255f
        val tb = (tint and 0xFF) / 255f
        val ta = ((tint ushr 24) and 0xFF) / 255f
        val positions = mesh.positions
        val meshNormals = mesh.normals
        val meshColors = mesh.colors
        val n = normalsView
        val base = vertices
        for (i in 0 until nv) {
            val at = i * 3
            val x = positions[at]; val y = positions[at + 1]; val z = positions[at + 2]
            val ex = mv[0] * x + mv[4] * y + mv[8] * z + mv[12]
            val ey = mv[1] * x + mv[5] * y + mv[9] * z + mv[13]
            val ez = mv[2] * x + mv[6] * y + mv[10] * z + mv[14]
            val argb = meshColors[i]
            var r = ((argb ushr 16) and 0xFF) / 255f * tr
            var g = ((argb ushr 8) and 0xFF) / 255f * tg
            var b = (argb and 0xFF) / 255f * tb
            val a = ((argb ushr 24) and 0xFF) / 255f * ta
            if (lit) {
                val mx = meshNormals[at]; val my = meshNormals[at + 1]; val mz = meshNormals[at + 2]
                var nx = n[0] * mx + n[3] * my + n[6] * mz
                var ny = n[1] * mx + n[4] * my + n[7] * mz
                var nz = n[2] * mx + n[5] * my + n[8] * mz
                val nl = sqrt(nx * nx + ny * ny + nz * nz)
                if (nl > 0f) { nx /= nl; ny /= nl; nz /= nl }
                val sun = max(0f, nx * light[0] + ny * light[1] + nz * light[2])
                var lr = ambientR + lightR * sun
                var lg = ambientG + lightG * sun
                var lb = ambientB + lightB * sun
                for (k in 0 until pointCount) {
                    val p = 7 * k
                    val dx = points[p] - ex
                    val dy = points[p + 1] - ey
                    val dz = points[p + 2] - ez
                    val distance = sqrt(dx * dx + dy * dy + dz * dz)
                    val range = points[p + 6]
                    if (distance >= range || distance == 0f) continue
                    val facing = (nx * dx + ny * dy + nz * dz) / distance
                    if (facing <= 0f) continue
                    val fade = 1f - distance / range
                    val strength = facing * fade * fade
                    lr += points[p + 3] * strength
                    lg += points[p + 4] * strength
                    lb += points[p + 5] * strength
                }
                r = min(1f, r * lr)
                g = min(1f, g * lg)
                b = min(1f, b * lb)
            }
            if (hasFog) {
                val distance = sqrt(ex * ex + ey * ey + ez * ez)
                val t = ((distance - fogStart) / (fogEnd - fogStart)).coerceIn(0f, 1f)
                r += (fogR - r) * t
                g += (fogG - g) * t
                b += (fogB - b) * t
            }
            val k = base + i
            vx[k] = ex; vy[k] = ey; vz[k] = ez
            vc[k] = argb(r, g, b, a)
        }
        vertices += nv

        val indices = mesh.indices
        val limit = -near
        for (t in 0 until mesh.triangleCount) {
            val a = base + indices[t * 3]
            val b = base + indices[t * 3 + 1]
            val c = base + indices[t * 3 + 2]
            val az = vz[a]; val bz = vz[b]; val cz = vz[c]
            // Beyond the far plane, or wholly behind the near one.
            if (az < -far && bz < -far && cz < -far) continue
            val aIn = az <= limit
            val bIn = bz <= limit
            val cIn = cz <= limit
            if (!aIn && !bIn && !cIn) continue
            // Its front faces the camera, at the origin, when its normal points back at it.
            val e1x = vx[b] - vx[a]; val e1y = vy[b] - vy[a]; val e1z = bz - az
            val e2x = vx[c] - vx[a]; val e2y = vy[c] - vy[a]; val e2z = cz - az
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            val facing = nx * vx[a] + ny * vy[a] + nz * az
            if (if (mirrored) facing <= 0f else facing >= 0f) continue
            if (aIn && bIn && cIn) {
                keep(a, b, c, layer)
            } else {
                clipNear(a, b, c, aIn, bIn, cIn, layer)
            }
        }
    }

    /** Cuts a triangle that crosses the near plane; what is in front stays, as one or two. */
    private fun clipNear(a: Int, b: Int, c: Int, aIn: Boolean, bIn: Boolean, cIn: Boolean, layer: Int) {
        // Turn the corners round so that the odd one out comes first; the order round stays.
        val inside = (if (aIn) 1 else 0) + (if (bIn) 1 else 0) + (if (cIn) 1 else 0)
        var p = a; var q = b; var r = c
        if (inside == 1) {
            if (bIn) { p = b; q = c; r = a } else if (cIn) { p = c; q = a; r = b }
            // p in front, q and r behind: one smaller triangle.
            val pq = cut(p, q)
            val pr = cut(p, r)
            keep(p, pq, pr, layer)
        } else {
            if (!bIn) { p = b; q = c; r = a } else if (!cIn) { p = c; q = a; r = b }
            // p behind, q and r in front: a quad, as two triangles.
            val qp = cut(q, p)
            val rp = cut(r, p)
            keep(qp, q, r, layer)
            keep(qp, r, rp, layer)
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
        return k
    }

    private fun keep(a: Int, b: Int, c: Int, layer: Int) {
        if (triangles == keys.size) {
            keys = keys.copyOf(triangles * 2)
            corners = corners.copyOf(triangles * 6)
        }
        if (triangles >= MAX_TRIANGLES) return
        val at = triangles * 3
        corners[at] = a; corners[at + 1] = b; corners[at + 2] = c
        val distance = -(vz[a] + vz[b] + vz[c]) / 3f
        // Layer first, then the furthest first, then the order they came in.
        val farFirst = Int.MAX_VALUE - max(distance, 0f).toRawBits()
        val level = (layer + 64).coerceIn(0, 255).toLong()
        keys[triangles] = (level shl 55) or (farFirst.toLong() shl 24) or triangles.toLong()
        triangles++
    }

    /** Projects, sorts and writes what was drawn into [scene], at ([x], [y]) on it. */
    internal fun finish(scene: Scene, x: Float, y: Float) {
        if (triangles == 0) return
        val halfW = width / 2f
        val halfH = height / 2f
        for (i in 0 until vertices) {
            val z = vz[i]
            // Vertices behind the near plane are used by no triangle that is kept.
            if (z >= -near * 0.5f) continue
            px[i] = halfW * (1f + focalX * vx[i] / -z)
            py[i] = halfH * (1f - focalY * vy[i] / -z)
        }
        keys.sort(0, triangles)
        if (xy.size < triangles * 6) {
            xy = FloatArray(max(triangles * 6, xy.size * 2))
            colors = IntArray(max(triangles * 3, colors.size * 2))
        }
        var out = 0
        for (k in 0 until triangles) {
            val t = (keys[k] and 0xFFFFFF).toInt()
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
            out++
        }
        if (out == 0) return
        scene.pushClip(Rect(x, y, width, height))
        scene.triangles(xy, colors, out, x, y)
        scene.popClip()
    }

    /** How many triangles the last frame kept after culling and clipping; for tests. */
    internal val keptTriangles: Int get() = triangles

    private fun ensureVertices(count: Int) {
        if (count <= vx.size) return
        val size = max(count, vx.size * 2)
        vx = vx.copyOf(size); vy = vy.copyOf(size); vz = vz.copyOf(size)
        vc = vc.copyOf(size); px = px.copyOf(size); py = py.copyOf(size)
    }

    companion object {
        /** The layer of [ground]: under everything else. */
        const val GROUND_LAYER = -2

        /** The layer of [softShadow]: on the ground, under everything else. */
        const val SHADOW_LAYER = -1

        private val DEFAULT_SHADOW = Color(0x40000000)

        // The sort key holds a triangle's number in 24 bits.
        private const val MAX_TRIANGLES = 1 shl 24

        private fun argb(r: Float, g: Float, b: Float, a: Float): Int =
            (channel(a) shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)

        private fun channel(value: Float): Int = (value * 255f + 0.5f).toInt().coerceIn(0, 255)

        private fun mixArgb(from: Int, to: Int, t: Float): Int {
            var result = 0
            for (shift in 0 until 32 step 8) {
                val a = (from ushr shift) and 0xFF
                val b = (to ushr shift) and 0xFF
                result = result or (((a + (b - a) * t) + 0.5f).toInt().coerceIn(0, 255) shl shift)
            }
            return result
        }
    }
}
