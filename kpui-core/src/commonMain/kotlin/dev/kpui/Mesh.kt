package dev.kpui

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// ---------------------------------------------------------------------------------------------
// 3D for canvases (K16): points, transforms and meshes. Scene3D.kt draws them.
// ---------------------------------------------------------------------------------------------

/**
 * A point or a direction in 3D, for [Camera], [Lighting] and [Mesh]. kpui's 3D space is
 * right-handed with y up: x to the right, y up, z towards the viewer of a camera that looks
 * along -z.
 */
data class Point3D(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: Point3D): Point3D = Point3D(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Point3D): Point3D = Point3D(x - other.x, y - other.y, z - other.z)
    operator fun times(factor: Float): Point3D = Point3D(x * factor, y * factor, z * factor)

    /** The dot product. */
    infix fun dot(other: Point3D): Float = x * other.x + y * other.y + z * other.z

    /** The cross product: at right angles to both, by the right-hand rule. */
    infix fun cross(other: Point3D): Point3D =
        Point3D(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)

    /** The distance from the origin. */
    val length: Float get() = sqrt(x * x + y * y + z * z)

    /** The same direction with a length of 1; the origin stays the origin. */
    fun normalized(): Point3D {
        val l = length
        return if (l > 0f) Point3D(x / l, y / l, z / l) else this
    }

    companion object {
        val Origin = Point3D(0f, 0f, 0f)
    }
}

/**
 * A 4×4 matrix that places a [Mesh] in a scene: moved, turned and scaled. It changes in
 * place and every call returns it, so that one kept per moving part costs nothing per frame:
 * `arm.reset().translate(0f, 1.4f, 0f).rotateX(swing)`.
 *
 * Each call works in the coordinates the calls before it set up, as a canvas's transforms do:
 * `translate(2f, 0f, 0f).rotateY(30f)` turns the mesh about its own origin and then moves it
 * two units to the right. Angles are in degrees, turning anticlockwise when one looks along
 * the axis towards the origin.
 */
class Transform3D {
    // Column-major, as GPUs and the math books have it: element (row r, column c) is at 4c + r.
    internal val m = FloatArray(16).also { identity(it) }
    private var scratch: FloatArray? = null

    /** The element in [row] and [column], both from 0 to 3. */
    operator fun get(row: Int, column: Int): Float = m[column * 4 + row]

    /** Back to no transform at all. */
    fun reset(): Transform3D = apply { identity(m) }

    /** Makes this the same transform as [other]. */
    fun set(other: Transform3D): Transform3D = apply { other.m.copyInto(m) }

    /** Moves by ([x], [y], [z]). */
    fun translate(x: Float, y: Float, z: Float): Transform3D = apply {
        for (r in 0 until 4) m[12 + r] += m[r] * x + m[4 + r] * y + m[8 + r] * z
    }

    /** Scales along each axis; one factor scales evenly. */
    fun scale(x: Float, y: Float = x, z: Float = x): Transform3D = apply {
        for (r in 0 until 4) {
            m[r] *= x
            m[4 + r] *= y
            m[8 + r] *= z
        }
    }

    /** Turns about the x axis: from y towards z. */
    fun rotateX(degrees: Float): Transform3D = rotate(degrees, 4, 8)

    /** Turns about the y axis: from z towards x. */
    fun rotateY(degrees: Float): Transform3D = rotate(degrees, 8, 0)

    /** Turns about the z axis: from x towards y. */
    fun rotateZ(degrees: Float): Transform3D = rotate(degrees, 0, 4)

    // Multiplies by a rotation in the plane of the columns at [a] and [b], from a towards b.
    private fun rotate(degrees: Float, a: Int, b: Int): Transform3D = apply {
        val radians = degrees * PI.toFloat() / 180f
        val c = cos(radians)
        val s = sin(radians)
        for (r in 0 until 4) {
            val ca = m[a + r]
            val cb = m[b + r]
            m[a + r] = ca * c + cb * s
            m[b + r] = cb * c - ca * s
        }
    }

    /** Applies [other] after the calls so far, in their coordinates: this = this × other. */
    fun multiply(other: Transform3D): Transform3D = apply {
        val result = scratch ?: FloatArray(16).also { scratch = it }
        val o = other.m
        for (c in 0 until 4) {
            for (r in 0 until 4) {
                result[c * 4 + r] = m[r] * o[c * 4] + m[4 + r] * o[c * 4 + 1] + m[8 + r] * o[c * 4 + 2] + m[12 + r] * o[c * 4 + 3]
            }
        }
        result.copyInto(m)
    }

    /** [multiply] by the matrix whose sixteen numbers start at [at] of [other], in columns. */
    internal fun multiply(other: FloatArray, at: Int): Transform3D = apply {
        val result = scratch ?: FloatArray(16).also { scratch = it }
        for (c in 0 until 4) {
            for (r in 0 until 4) {
                result[c * 4 + r] = m[r] * other[at + c * 4] + m[4 + r] * other[at + c * 4 + 1] +
                    m[8 + r] * other[at + c * 4 + 2] + m[12 + r] * other[at + c * 4 + 3]
            }
        }
        result.copyInto(m)
    }

    /** Where [point] ends up. Makes a new point; [PaintScope.scene3d] does this without objects. */
    fun apply(point: Point3D): Point3D = Point3D(
        m[0] * point.x + m[4] * point.y + m[8] * point.z + m[12],
        m[1] * point.x + m[5] * point.y + m[9] * point.z + m[13],
        m[2] * point.x + m[6] * point.y + m[10] * point.z + m[14],
    )

    override fun toString(): String = (0 until 4).joinToString("; ", "Transform3D(", ")") { r ->
        (0 until 4).joinToString(", ") { c -> this[r, c].toString() }
    }

    internal companion object {
        fun identity(into: FloatArray) {
            into.fill(0f)
            into[0] = 1f; into[5] = 1f; into[10] = 1f; into[15] = 1f
        }
    }
}

/**
 * A model made of triangles, for [Scene3DScope.mesh]: positions, normals and a colour per
 * vertex, and three vertex indices per triangle, in growing arrays that are kept. A triangle's
 * front is the side from which its corners go round anticlockwise; only fronts are drawn.
 *
 * The builders in the companion make what a scene is mostly made of: [box], [plane],
 * [cylinder], [cone], [sphere], [lathe] and [extrude]. Low-poly, by a number of segments;
 * [add] puts several together, each with a transform, into one mesh. Build meshes once and
 * keep them: drawing one allocates nothing, building one does.
 *
 * Meshes are sorted triangle by triangle, back to front, and drawn without a depth buffer.
 * That is right for scenes of a few thousand triangles whose parts do not cut through each
 * other; where two do, split one of them where they meet.
 */
class Mesh {
    internal var positions = FloatArray(3 * 16)
    internal var normals = FloatArray(3 * 16)
    internal var colors = IntArray(16)
    internal var indices = IntArray(3 * 16)

    /**
     * A picture on the mesh, from [Mesh.picture] or a model's file ([Model3D]), or none: [places] says
     * where in it each vertex lies (two floats) and [plain] the vertex's colour apart from it;
     * [colors] then has the picture's own colour there in it, for renderers that draw no
     * pictures on triangles. Vertices added one by one know no place in it and end it.
     */
    internal var picture: TrianglePicture? = null
        private set
    internal var places = NO_PLACES
        private set
    internal var plain = NO_COLORS
        private set

    /** How many vertices the mesh has. */
    var vertexCount = 0
        private set

    /** How many triangles the mesh has. */
    var triangleCount = 0
        private set

    // Changes whenever the shape or the colours do, so that what is worked out from it (its
    // edges, what a scene kept of it) is kept until then.
    internal var edition = 0
        private set
    private var edgesEdition = -1
    private var edgeList = IntArray(0)
    private var edgeTotal = 0
    private var edgeCorners = IntArray(0)
    private var weldVertices = IntArray(0)
    private var weldTotal = 0
    private var ballEdition = -1

    /** The middle of a ball around every vertex, and its radius, as [measure] last found them. */
    internal var ballX = 0f
        private set
    internal var ballY = 0f
        private set
    internal var ballZ = 0f
        private set
    internal var ballRadius = 0f
        private set

    /**
     * Adds a vertex at ([x], [y], [z]) whose surface faces ([nx], [ny], [nz]), in [color], and
     * returns its index for [triangle]. Only the normal's direction counts; it is kept with a
     * length of 1, which spares the lighting of each frame from scaling it.
     */
    fun vertex(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, color: Color): Int {
        if (vertexCount == colors.size) grow(vertexCount + 1, 0)
        val at = vertexCount * 3
        positions[at] = x; positions[at + 1] = y; positions[at + 2] = z
        val l = sqrt(nx * nx + ny * ny + nz * nz)
        val k = if (l > 0f) 1f / l else 0f
        normals[at] = nx * k; normals[at + 1] = ny * k; normals[at + 2] = nz * k
        colors[vertexCount] = color.argb
        if (painted) unpaint()
        edition++
        return vertexCount++
    }

    /**
     * How the mesh's surface answers light: shiny, metal, glowing; `null`, matt, unless set.
     * One mesh has one finish: what is [add]ed to it takes this one's.
     */
    var finish: Finish? = null
        set(value) {
            if (field === value) return
            field = value
            edition++
        }

    /**
     * Puts [picture] on the mesh as it is now; see [Mesh.picture]. `null` only says where the
     * pictures of its [finish] lie.
     */
    internal fun paint(picture: TrianglePicture?, places: FloatArray, plain: IntArray) {
        require(places.size >= vertexCount * 2 && plain.size >= vertexCount)
        this.picture = picture
        this.places = places
        this.plain = plain
        edition++
    }

    // Whether each vertex knows its place in the mesh's pictures.
    internal val painted: Boolean get() = places !== NO_PLACES

    private fun unpaint() {
        picture = null
        finish = finish?.plain()
        places = NO_PLACES
        plain = NO_COLORS
    }

    /** [vertex] facing up, for a frame's own meshes: no normal to scale, no colour to box. */
    internal fun upVertex(x: Float, y: Float, z: Float, argb: Int): Int {
        if (vertexCount == colors.size) grow(vertexCount + 1, 0)
        val at = vertexCount * 3
        positions[at] = x; positions[at + 1] = y; positions[at + 2] = z
        normals[at] = 0f; normals[at + 1] = 1f; normals[at + 2] = 0f
        colors[vertexCount] = argb
        edition++
        return vertexCount++
    }

    /** [triangle] of vertices known to exist, for a frame's own meshes. */
    internal fun knownTriangle(a: Int, b: Int, c: Int) {
        if (triangleCount * 3 + 3 > indices.size) grow(0, triangleCount + 1)
        val at = triangleCount * 3
        indices[at] = a; indices[at + 1] = b; indices[at + 2] = c
        triangleCount++
        edition++
    }

    /** Adds a triangle of the vertices [a], [b] and [c], anticlockwise seen from its front. */
    fun triangle(a: Int, b: Int, c: Int): Mesh = apply {
        require(a in 0 until vertexCount && b in 0 until vertexCount && c in 0 until vertexCount) {
            "Triangle ($a, $b, $c) of a mesh with $vertexCount vertices"
        }
        if (triangleCount * 3 + 3 > indices.size) grow(0, triangleCount + 1)
        val at = triangleCount * 3
        indices[at] = a; indices[at + 1] = b; indices[at + 2] = c
        triangleCount++
        edition++
    }

    /** Adds the vertices and triangles of [other], placed by [transform]. */
    fun add(other: Mesh, transform: Transform3D? = null): Mesh = apply {
        val base = vertexCount
        if (base == 0 && finish == null) finish = other.finish
        if (base == 0 && other.painted) {
            paint(other.picture, other.places.copyOf(other.vertexCount * 2), other.plain.copyOf(other.vertexCount))
        } else if (painted) {
            // One mesh carries one picture; a second leaves the colours it has at the vertices.
            if (other.painted && other.picture === picture) {
                paint(
                    picture, places.copyOf(base * 2) + other.places.copyOf(other.vertexCount * 2),
                    plain.copyOf(base) + other.plain.copyOf(other.vertexCount),
                )
            } else {
                unpaint()
            }
        }
        grow(vertexCount + other.vertexCount, triangleCount + other.triangleCount)
        val m = transform?.m
        val n = if (m != null) normalMatrix(m, FloatArray(9)) else null
        for (v in 0 until other.vertexCount) {
            val at = v * 3
            val x = other.positions[at]; val y = other.positions[at + 1]; val z = other.positions[at + 2]
            val nx = other.normals[at]; val ny = other.normals[at + 1]; val nz = other.normals[at + 2]
            val to = (base + v) * 3
            if (m == null || n == null) {
                positions[to] = x; positions[to + 1] = y; positions[to + 2] = z
                normals[to] = nx; normals[to + 1] = ny; normals[to + 2] = nz
            } else {
                positions[to] = m[0] * x + m[4] * y + m[8] * z + m[12]
                positions[to + 1] = m[1] * x + m[5] * y + m[9] * z + m[13]
                positions[to + 2] = m[2] * x + m[6] * y + m[10] * z + m[14]
                val tx = n[0] * nx + n[3] * ny + n[6] * nz
                val ty = n[1] * nx + n[4] * ny + n[7] * nz
                val tz = n[2] * nx + n[5] * ny + n[8] * nz
                val l = sqrt(tx * tx + ty * ty + tz * tz)
                val k = if (l > 0f) 1f / l else 0f
                normals[to] = tx * k; normals[to + 1] = ty * k; normals[to + 2] = tz * k
            }
            colors[base + v] = other.colors[v]
        }
        // A mirroring transform turns fronts into backs; the corners go the other way round.
        val mirrored = m != null && determinant3(m) < 0f
        for (t in 0 until other.triangleCount) {
            val from = t * 3
            val to = (triangleCount + t) * 3
            indices[to] = base + other.indices[from]
            indices[to + 1] = base + other.indices[if (mirrored) from + 2 else from + 1]
            indices[to + 2] = base + other.indices[if (mirrored) from + 1 else from + 2]
        }
        vertexCount += other.vertexCount
        triangleCount += other.triangleCount
        edition++
    }

    /**
     * Says that the positions or normals were written in place (a pose that bends the mesh),
     * so that what was worked out from them is worked out again.
     */
    internal fun moved() {
        // Its triangles still meet along the same edges, which are costly to find.
        val edgesKept = edgesEdition == edition
        edition++
        if (edgesKept) edgesEdition = edition
    }

    /** Gives every vertex [color], in place of a model's picture too; returns the mesh. */
    fun recolor(color: Color): Mesh = apply {
        colors.fill(color.argb, 0, vertexCount)
        if (painted) unpaint()
        edition++
    }

    /** Removes all vertices and triangles and keeps the memory. */
    fun clear(): Mesh = apply {
        vertexCount = 0
        triangleCount = 0
        if (painted) unpaint()
        edition++
    }

    /**
     * Finds a ball that holds every vertex ([ballX] and its siblings), if the shape has changed
     * since the last time: about the middle of the mesh's bounds, so not the smallest there is.
     */
    internal fun measure() {
        if (ballEdition == edition) return
        ballEdition = edition
        val p = positions
        val end = vertexCount * 3
        if (end == 0) { ballX = 0f; ballY = 0f; ballZ = 0f; ballRadius = 0f; return }
        var x0 = p[0]; var y0 = p[1]; var z0 = p[2]
        var x1 = x0; var y1 = y0; var z1 = z0
        // By hand, not `until end step 3`: that makes two objects each time, and a figure that
        // moves has each of its meshes measured in every frame.
        var at = 3
        while (at < end) {
            val x = p[at]; val y = p[at + 1]; val z = p[at + 2]
            if (x < x0) x0 = x else if (x > x1) x1 = x
            if (y < y0) y0 = y else if (y > y1) y1 = y
            if (z < z0) z0 = z else if (z > z1) z1 = z
            at += 3
        }
        val mx = (x0 + x1) / 2f; val my = (y0 + y1) / 2f; val mz = (z0 + z1) / 2f
        var most = 0f
        at = 0
        while (at < end) {
            val dx = p[at] - mx; val dy = p[at + 1] - my; val dz = p[at + 2] - mz
            val squared = dx * dx + dy * dy + dz * dz
            if (squared > most) most = squared
            at += 3
        }
        ballX = mx; ballY = my; ballZ = mz
        ballRadius = sqrt(most)
    }

    /**
     * The edges between the mesh's triangles, four numbers each: the two ends as places (see
     * [weldCount]), in the order the first triangle goes round them, that triangle, and the
     * other one or -1 at an open rim; [edgeCount] of them. Vertices at the same place are one
     * end, though a sharp edge gives each face vertices of its own. Worked out when first
     * asked for after the shape changed, which allocates.
     */
    internal fun edges(): IntArray {
        if (edgesEdition != edition) findEdges()
        return edgeList
    }

    /**
     * At which corner of its first triangle edge [e] of [edges] begins, going round that one, or
     * of its [second]: the edge goes on to the next corner.
     */
    internal fun edgeCorner(e: Int, second: Boolean): Int = edgeCorners[2 * e + (if (second) 1 else 0)]

    /** How many entries [edges] has. */
    internal val edgeCount: Int get() { edges(); return edgeTotal }

    /** How many places [edges] knows, the vertices at one place counted once. */
    internal val weldCount: Int get() { edges(); return weldTotal }

    /** A vertex at place [weld] of [edges]. */
    internal fun weldVertex(weld: Int): Int = weldVertices[weld]

    private fun findEdges() {
        // Two hash tables of plain numbers, each at most half full: maps of objects would make
        // several for every corner of a model of thousands.
        // Places to a ten-thousandth, so that corners computed along different faces meet.
        val grid = IntArray(vertexCount * 3) { (positions[it] * 1e4f).roundToInt() }
        val places = IntArray(tableSize(vertexCount)) { -1 }
        val weldOf = IntArray(vertexCount)
        weldVertices = IntArray(vertexCount)
        weldTotal = 0
        for (v in 0 until vertexCount) {
            val x = grid[v * 3]; val y = grid[v * 3 + 1]; val z = grid[v * 3 + 2]
            var slot = slot((x * 31 + y) * 31 + z, places.size)
            while (true) {
                val weld = places[slot]
                if (weld < 0) {
                    places[slot] = weldTotal
                    weldOf[v] = weldTotal
                    weldVertices[weldTotal++] = v
                    break
                }
                val at = weldVertices[weld] * 3
                if (grid[at] == x && grid[at + 1] == y && grid[at + 2] == z) { weldOf[v] = weld; break }
                slot = (slot + 1) and (places.size - 1)
            }
        }
        val byEnds = IntArray(tableSize(3 * triangleCount)) { -1 }
        val list = IntArray(4 * 3 * triangleCount)
        val begins = IntArray(2 * 3 * triangleCount)
        var count = 0
        for (t in 0 until triangleCount) {
            for (corner in 0 until 3) {
                val a = weldOf[indices[t * 3 + corner]]
                val b = weldOf[indices[t * 3 + (corner + 1) % 3]]
                if (a == b) continue
                var slot = slot(min(a, b) * 31 + max(a, b), byEnds.size)
                while (true) {
                    val known = byEnds[slot]
                    if (known < 0) {
                        byEnds[slot] = count
                        list[count * 4] = a; list[count * 4 + 1] = b
                        list[count * 4 + 2] = t; list[count * 4 + 3] = -1
                        begins[count * 2] = corner
                        count++
                        break
                    }
                    val from = list[known * 4]; val to = list[known * 4 + 1]
                    if ((from == a && to == b) || (from == b && to == a)) {
                        // A third triangle on one edge is left out: such a mesh is not closed anyway.
                        if (list[known * 4 + 3] == -1 && list[known * 4 + 2] != t) {
                            list[known * 4 + 3] = t
                            begins[known * 2 + 1] = corner
                        }
                        break
                    }
                    slot = (slot + 1) and (byEnds.size - 1)
                }
            }
        }
        edgeList = list
        edgeCorners = begins
        edgeTotal = count
        edgesEdition = edition
    }

    /** The next power of two that leaves half of a hash table of [entries] empty. */
    private fun tableSize(entries: Int): Int {
        var size = 16
        while (size < 2 * entries) size *= 2
        return size
    }

    private fun slot(hash: Int, size: Int): Int {
        val spread = hash * 0x9E3779B1.toInt()
        return (spread xor (spread ushr 15)) and (size - 1)
    }

    /** The position of vertex [index]. */
    fun position(index: Int): Point3D {
        checkVertex(index)
        return Point3D(positions[index * 3], positions[index * 3 + 1], positions[index * 3 + 2])
    }

    /** The normal of vertex [index]. */
    fun normal(index: Int): Point3D {
        checkVertex(index)
        return Point3D(normals[index * 3], normals[index * 3 + 1], normals[index * 3 + 2])
    }

    /** The colour of vertex [index]. */
    fun color(index: Int): Color {
        checkVertex(index)
        return Color(colors[index])
    }

    /** The vertex at corner [corner] (0 to 2) of triangle [triangle]. */
    fun corner(triangle: Int, corner: Int): Int {
        if (triangle !in 0 until triangleCount || corner !in 0..2) throw IndexOutOfBoundsException("corner $corner of triangle $triangle")
        return indices[triangle * 3 + corner]
    }

    private fun checkVertex(index: Int) {
        if (index !in 0 until vertexCount) throw IndexOutOfBoundsException("vertex $index of $vertexCount")
    }

    private fun grow(vertices: Int, triangles: Int) {
        if (vertices > colors.size) {
            val size = max(vertices, colors.size * 2)
            positions = positions.copyOf(size * 3)
            normals = normals.copyOf(size * 3)
            colors = colors.copyOf(size)
        }
        if (triangles * 3 > indices.size) indices = indices.copyOf(max(triangles * 3, indices.size * 2))
    }

    // A quad from o along u and then v, anticlockwise about u × v, which it faces; flat.
    internal fun quad(
        ox: Float, oy: Float, oz: Float,
        ux: Float, uy: Float, uz: Float,
        vx: Float, vy: Float, vz: Float,
        color: Color,
    ) {
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val l = sqrt(nx * nx + ny * ny + nz * nz)
        if (l == 0f) return
        nx /= l; ny /= l; nz /= l
        val a = vertex(ox, oy, oz, nx, ny, nz, color)
        val b = vertex(ox + ux, oy + uy, oz + uz, nx, ny, nz, color)
        val c = vertex(ox + ux + vx, oy + uy + vy, oz + uz + vz, nx, ny, nz, color)
        val d = vertex(ox + vx, oy + vy, oz + vz, nx, ny, nz, color)
        triangle(a, b, c)
        triangle(a, c, d)
    }

    override fun toString(): String = "Mesh($vertexCount vertices, $triangleCount triangles)"

    companion object {
        private val NO_PLACES = FloatArray(0)
        private val NO_COLORS = IntArray(0)

        /**
         * A box [width] wide (x), [height] tall (y) and [depth] deep (z), standing on y = 0
         * with its middle on the y axis. Flat faces.
         */
        fun box(width: Float, height: Float, depth: Float, color: Color): Mesh {
            val w = width / 2f
            val d = depth / 2f
            return Mesh().apply {
                quad(-w, 0f, d, width, 0f, 0f, 0f, height, 0f, color) // front, +z
                quad(w, 0f, -d, -width, 0f, 0f, 0f, height, 0f, color) // back, -z
                quad(w, 0f, d, 0f, 0f, -depth, 0f, height, 0f, color) // right, +x
                quad(-w, 0f, -d, 0f, 0f, depth, 0f, height, 0f, color) // left, -x
                quad(-w, height, d, width, 0f, 0f, 0f, 0f, -depth, color) // top, +y
                quad(-w, 0f, -d, width, 0f, 0f, 0f, 0f, depth, color) // bottom, -y
            }
        }

        /**
         * A box like [box] whose edges and corners are rounded with [radius], at most half its
         * smallest side, shaded smooth: a cushion, a phone, a carriage, the body of a toy. Each
         * rounding is [segments] steps of a quarter circle. With the radius half the width and
         * the depth it is a capsule standing up: an arm, a leg.
         */
        fun roundedBox(width: Float, height: Float, depth: Float, radius: Float, color: Color, segments: Int = 3): Mesh {
            require(segments >= 1) { "A rounded box needs at least one segment" }
            val r = min(max(radius, 0f), min(width, min(height, depth)) / 2f)
            // How far the flat part of each face reaches from the middle, along x, y and z.
            val inner = floatArrayOf(width / 2f - r, height / 2f - r, depth / 2f - r)
            // Along each axis of a face: the steps of the roundings, from one side to the other,
            // twice at the middle where the face is flat between them (once where it is not).
            fun steps(flat: Float): Pair<FloatArray, FloatArray> {
                val t = ArrayList<Float>()
                val side = ArrayList<Float>()
                for (i in 0..segments) { t.add(-1f + i.toFloat() / segments); side.add(-1f) }
                for (i in (if (flat > 0f) 0 else 1)..segments) { t.add(i.toFloat() / segments); side.add(1f) }
                // Even angles rather than even steps on the cube's face; the ends exactly at one,
                // where the faces meet, so that the vertices they share are the same.
                val even = FloatArray(t.size) {
                    val x = t[it]
                    if (x == -1f || x == 1f || x == 0f) x else tan(x * PI.toFloat() / 4f)
                }
                return even to FloatArray(side.size) { side[it] }
            }
            val mesh = Mesh()
            // Each face: the axis it faces along, which way, and the two across it, such that
            // u × v points out of it.
            val faces = intArrayOf(0, 1, 1, 2, 0, -1, 2, 1, 1, 1, 2, 0, 1, -1, 0, 2, 2, 1, 0, 1, 2, -1, 1, 0)
            val c = FloatArray(3)
            for (f in 0 until 6) {
                val axis = faces[f * 4]; val sign = faces[f * 4 + 1].toFloat()
                val u = faces[f * 4 + 2]; val v = faces[f * 4 + 3]
                val (tu, su) = steps(inner[u])
                val (tv, sv) = steps(inner[v])
                val first = mesh.vertexCount
                for (i in tu.indices) {
                    for (j in tv.indices) {
                        c[axis] = sign; c[u] = tu[i]; c[v] = tv[j]
                        val l = sqrt(c[0] * c[0] + c[1] * c[1] + c[2] * c[2])
                        val nx = c[0] / l; val ny = c[1] / l; val nz = c[2] / l
                        val ox = (if (axis == 0) sign else if (u == 0) su[i] else sv[j]) * inner[0]
                        val oy = (if (axis == 1) sign else if (u == 1) su[i] else sv[j]) * inner[1]
                        val oz = (if (axis == 2) sign else if (u == 2) su[i] else sv[j]) * inner[2]
                        mesh.vertex(ox + nx * r, height / 2f + oy + ny * r, oz + nz * r, nx, ny, nz, color)
                    }
                }
                val across = tv.size
                for (i in 0 until tu.size - 1) {
                    for (j in 0 until across - 1) {
                        val a = first + i * across + j
                        val b = a + across
                        mesh.triangle(a, b, b + 1)
                        mesh.triangle(a, b + 1, a + 1)
                    }
                }
            }
            return mesh
        }

        /**
         * [image] on a rectangle [width] wide (x) and [height] tall (y), centred on the origin and
         * facing the viewer (+z): a sign on a wall, an app's icon on a tile, a photo in its frame.
         * It is stretched to fill it and takes the scene's light. What is clear in it shows what
         * lies behind, so draw it after that, on a higher `layer` where the two nearly touch.
         *
         * The rectangle is cut into [segments] by [segments] squares, however fine the image: a
         * triangle carries its part of it evenly, without the perspective, so one that comes
         * close to the camera at a slant needs them to look straight. A small one does with fewer.
         *
         * Before Android 10 no picture can be drawn on triangles: they show [color] there. The
         * other renderers never do.
         */
        fun picture(image: Image, width: Float, height: Float, segments: Int = 4, color: Color = Color.White): Mesh {
            require(segments >= 1) { "A picture needs at least one segment" }
            val mesh = Mesh()
            val across = segments + 1
            val places = FloatArray(across * across * 2)
            for (row in 0..segments) for (column in 0..segments) {
                val u = column.toFloat() / segments
                val v = row.toFloat() / segments
                val at = mesh.vertex(width * (u - 0.5f), height * (0.5f - v), 0f, 0f, 0f, 1f, color)
                places[at * 2] = u
                places[at * 2 + 1] = v
            }
            // Row by row from the top, anticlockwise seen from the front.
            for (row in 0 until segments) for (column in 0 until segments) {
                val a = row * across + column
                val b = a + across
                mesh.triangle(a, b, b + 1).triangle(a, b + 1, a + 1)
            }
            mesh.paint(TrianglePicture(image, PictureRepeat.Clamp, PictureRepeat.Clamp), places, IntArray(across * across) { Color.White.argb })
            return mesh
        }

        /**
         * A flat rectangle [width] by [depth] on y = 0, centred on the origin and facing up: a
         * floor, cut into [segments] by [segments] squares. Light and fog are worked out at the
         * vertices and blended between them, so a floor that reaches from near the camera into
         * the distance, or that a lamp lights in a spot, needs its squares to show it.
         */
        fun plane(width: Float, depth: Float, color: Color, segments: Int = 1): Mesh {
            require(segments >= 1) { "A plane needs at least one segment" }
            val mesh = Mesh()
            for (row in 0..segments) {
                for (column in 0..segments) {
                    val x = -width / 2f + width * column / segments
                    val z = depth / 2f - depth * row / segments
                    mesh.vertex(x, 0f, z, 0f, 1f, 0f, color)
                }
            }
            // Row by row away from the viewer of the front (+z), anticlockwise seen from above.
            for (row in 0 until segments) {
                for (column in 0 until segments) {
                    val a = row * (segments + 1) + column
                    val b = a + 1
                    val c = a + segments + 2
                    val d = a + segments + 1
                    mesh.triangle(a, b, c)
                    mesh.triangle(a, c, d)
                }
            }
            return mesh
        }

        /**
         * A cylinder of [radius] and [height] standing on y = 0 about the y axis, with
         * [segments] sides and both ends closed. [smooth] shades the sides as round; without,
         * each side is flat.
         */
        fun cylinder(radius: Float, height: Float, color: Color, segments: Int = 16, smooth: Boolean = true): Mesh =
            lathe(listOf(Point(0f, 0f), Point(radius, 0f), Point(radius, height), Point(0f, height)), color, segments, smooth)

        /** A cone of [radius] at its base on y = 0 and its tip at [height] on the y axis. */
        fun cone(radius: Float, height: Float, color: Color, segments: Int = 16, smooth: Boolean = true): Mesh =
            lathe(listOf(Point(0f, 0f), Point(radius, 0f), Point(0f, height)), color, segments, smooth)

        /** A sphere of [radius] about the origin, of [segments] around and [rings] from pole to pole. */
        fun sphere(
            radius: Float,
            color: Color,
            segments: Int = 16,
            rings: Int = max(2, segments / 2),
            smooth: Boolean = true,
        ): Mesh {
            val profile = List(rings + 1) { i ->
                val angle = PI.toFloat() * i / rings
                // Exactly on the axis at the poles, where sin(π) is a hair off it.
                Point(if (i == 0 || i == rings) 0f else radius * sin(angle), -radius * cos(angle))
            }
            return lathe(profile, color, segments, smooth)
        }

        /**
         * [profile] turned about the y axis in [segments] steps: each point's x is its distance
         * from the axis, its y its height, as on a potter's wheel. Give the points from the
         * bottom up, so that the outside is to the right of the line through them; a point on
         * the axis (x = 0) closes the shape there. [smooth] shades it as round; points where
         * the profile bends by more than 50° keep a sharp edge either way.
         */
        fun lathe(profile: List<Point>, color: Color, segments: Int = 16, smooth: Boolean = true): Mesh {
            require(profile.size >= 2) { "A profile needs at least two points" }
            require(segments >= 3) { "A lathe needs at least three segments" }
            val mesh = Mesh()
            val sines = FloatArray(segments + 1) { sin(2f * PI.toFloat() * it / segments) }
            val cosines = FloatArray(segments + 1) { cos(2f * PI.toFloat() * it / segments) }
            // The outward normal of each piece of the profile, in its plane: (radial, up).
            val pieces = profile.size - 1
            val pr = FloatArray(pieces)
            val py = FloatArray(pieces)
            for (k in 0 until pieces) {
                val dx = profile[k + 1].x - profile[k].x
                val dy = profile[k + 1].y - profile[k].y
                val l = sqrt(dx * dx + dy * dy)
                pr[k] = if (l > 0f) dy / l else 0f
                py[k] = if (l > 0f) -dx / l else 0f
            }
            val crease = cos(50f * PI.toFloat() / 180f)
            for (k in 0 until pieces) {
                val a = profile[k]
                val b = profile[k + 1]
                if (a.x == b.x && a.y == b.y) continue
                // The normals at either end: this piece's, or shared with the neighbour's where
                // the bend is gentle.
                var ar = pr[k]; var ay = py[k]; var br = pr[k]; var by = py[k]
                if (smooth && k > 0 && pr[k] * pr[k - 1] + py[k] * py[k - 1] > crease) {
                    val r = pr[k] + pr[k - 1]; val y = py[k] + py[k - 1]; val l = sqrt(r * r + y * y)
                    ar = r / l; ay = y / l
                }
                if (smooth && k < pieces - 1 && pr[k] * pr[k + 1] + py[k] * py[k + 1] > crease) {
                    val r = pr[k] + pr[k + 1]; val y = py[k] + py[k + 1]; val l = sqrt(r * r + y * y)
                    br = r / l; by = y / l
                }
                if (smooth) {
                    // One ring of vertices at each end of the piece, shared all round.
                    val first = mesh.vertexCount
                    for (j in 0..segments) {
                        val s = sines[j]; val c = cosines[j]
                        mesh.vertex(a.x * s, a.y, a.x * c, ar * s, ay, ar * c, color)
                        mesh.vertex(b.x * s, b.y, b.x * c, br * s, by, br * c, color)
                    }
                    for (j in 0 until segments) {
                        val a0 = first + 2 * j; val b0 = a0 + 1; val a1 = a0 + 2; val b1 = a0 + 3
                        if (a.x != 0f) mesh.triangle(a0, a1, b1)
                        if (b.x != 0f) mesh.triangle(a0, b1, b0)
                    }
                } else {
                    for (j in 0 until segments) {
                        val s0 = sines[j]; val c0 = cosines[j]; val s1 = sines[j + 1]; val c1 = cosines[j + 1]
                        // The face's own normal, from the middle of its angle.
                        val mid = 2f * PI.toFloat() * (j + 0.5f) / segments
                        val ms = sin(mid); val mc = cos(mid)
                        val fr = pr[k]; val fy = py[k]
                        val nx = fr * ms; val nz = fr * mc
                        val a0 = mesh.vertex(a.x * s0, a.y, a.x * c0, nx, fy, nz, color)
                        val a1 = mesh.vertex(a.x * s1, a.y, a.x * c1, nx, fy, nz, color)
                        val b1 = mesh.vertex(b.x * s1, b.y, b.x * c1, nx, fy, nz, color)
                        val b0 = mesh.vertex(b.x * s0, b.y, b.x * c0, nx, fy, nz, color)
                        if (a.x != 0f) mesh.triangle(a0, a1, b1)
                        if (b.x != 0f) mesh.triangle(a0, b1, b0)
                    }
                }
            }
            return mesh
        }

        /**
         * The outline of [path] made [depth] thick: its closed shapes, flat at the front and
         * the back (z = ±depth / 2) and with flat sides. A path is written with y downwards,
         * as on screen, and a mesh has y upwards, so the path is mirrored: an icon comes out
         * the right way up. Curves are cut into straight pieces no further than [tolerance]
         * from them. Each shape is filled on its own; one shape inside another (the hole of
         * an O) is filled too, not cut out.
         */
        fun extrude(path: Path, depth: Float, color: Color, tolerance: Float = 0.25f): Mesh {
            val mesh = Mesh()
            val half = depth / 2f
            for (outline in flatten(path, max(tolerance, 0.001f))) {
                var n = outline.size / 2
                // A closing point on the start adds nothing.
                if (n > 1 && outline[0] == outline[2 * n - 2] && outline[1] == outline[2 * n - 1]) n--
                if (n < 3) continue
                // Mirrored: y upwards. Then anticlockwise, so that the fronts face outwards.
                val xs = FloatArray(n) { outline[2 * it] }
                val ys = FloatArray(n) { -outline[2 * it + 1] }
                var area = 0f
                for (i in 0 until n) {
                    val j = (i + 1) % n
                    area += xs[i] * ys[j] - xs[j] * ys[i]
                }
                if (area == 0f) continue
                if (area < 0f) {
                    xs.reverse()
                    ys.reverse()
                }
                val ears = triangulate(xs, ys)
                val front = mesh.vertexCount
                for (i in 0 until n) mesh.vertex(xs[i], ys[i], half, 0f, 0f, 1f, color)
                val back = mesh.vertexCount
                for (i in 0 until n) mesh.vertex(xs[i], ys[i], -half, 0f, 0f, -1f, color)
                var t = 0
                while (t < ears.size) {
                    mesh.triangle(front + ears[t], front + ears[t + 1], front + ears[t + 2])
                    mesh.triangle(back + ears[t], back + ears[t + 2], back + ears[t + 1])
                    t += 3
                }
                for (i in 0 until n) {
                    val j = (i + 1) % n
                    mesh.quad(xs[i], ys[i], -half, xs[j] - xs[i], ys[j] - ys[i], 0f, 0f, 0f, depth, color)
                }
            }
            return mesh
        }

        /** The closed shapes of [path] as straight lines: x, y, x, y, ... per shape. */
        internal fun flatten(path: Path, tolerance: Float): List<FloatArray> {
            val shapes = ArrayList<FloatArray>()
            var points = FloatArray(32)
            var count = 0
            fun add(x: Float, y: Float) {
                if (count + 2 > points.size) points = points.copyOf(points.size * 2)
                points[count++] = x
                points[count++] = y
            }
            fun finish() {
                if (count >= 6) shapes.add(points.copyOf(count))
                count = 0
            }
            fun steps(length: Float): Int = min(64, max(1, ceil(sqrt(length / tolerance)).toInt()))
            var c = 0
            var lastX = 0f
            var lastY = 0f
            for (v in 0 until path.verbCount) {
                when (path.verb(v)) {
                    Path.Verb.Move -> {
                        finish()
                        lastX = path.coordinate(c); lastY = path.coordinate(c + 1); c += 2
                        add(lastX, lastY)
                    }
                    Path.Verb.Line -> {
                        lastX = path.coordinate(c); lastY = path.coordinate(c + 1); c += 2
                        add(lastX, lastY)
                    }
                    Path.Verb.Quad -> {
                        val cx = path.coordinate(c); val cy = path.coordinate(c + 1)
                        val x = path.coordinate(c + 2); val y = path.coordinate(c + 3); c += 4
                        val n = steps(distance(lastX, lastY, cx, cy) + distance(cx, cy, x, y))
                        for (i in 1..n) {
                            val t = i.toFloat() / n; val u = 1f - t
                            add(u * u * lastX + 2f * u * t * cx + t * t * x, u * u * lastY + 2f * u * t * cy + t * t * y)
                        }
                        lastX = x; lastY = y
                    }
                    Path.Verb.Cubic -> {
                        val ax = path.coordinate(c); val ay = path.coordinate(c + 1)
                        val bx = path.coordinate(c + 2); val by = path.coordinate(c + 3)
                        val x = path.coordinate(c + 4); val y = path.coordinate(c + 5); c += 6
                        val n = steps(distance(lastX, lastY, ax, ay) + distance(ax, ay, bx, by) + distance(bx, by, x, y))
                        for (i in 1..n) {
                            val t = i.toFloat() / n; val u = 1f - t
                            add(
                                u * u * u * lastX + 3f * u * u * t * ax + 3f * u * t * t * bx + t * t * t * x,
                                u * u * u * lastY + 3f * u * u * t * ay + 3f * u * t * t * by + t * t * t * y,
                            )
                        }
                        lastX = x; lastY = y
                    }
                    Path.Verb.Close -> {
                        val sx = if (count >= 2) points[0] else lastX
                        val sy = if (count >= 2) points[1] else lastY
                        finish()
                        lastX = sx; lastY = sy
                    }
                }
            }
            finish()
            return shapes
        }

        private fun distance(x0: Float, y0: Float, x1: Float, y1: Float): Float {
            val dx = x1 - x0
            val dy = y1 - y0
            return sqrt(dx * dx + dy * dy)
        }

        /**
         * Cuts an anticlockwise polygon into triangles by clipping ears: three indices each.
         * Each step takes a corner that turns left and holds no other point; where none is
         * left (a polygon that crosses itself), the rest is cut as a fan.
         */
        internal fun triangulate(xs: FloatArray, ys: FloatArray): IntArray {
            val n = xs.size
            val left = IntArray(n) { it }
            var size = n
            val result = IntArray(3 * (n - 2))
            var out = 0
            var i = 0
            var stuck = 0
            while (size > 3 && stuck < size) {
                val p = left[(i + size - 1) % size]
                val c = left[i % size]
                val q = left[(i + 1) % size]
                if (isEar(xs, ys, left, size, p, c, q)) {
                    result[out++] = p; result[out++] = c; result[out++] = q
                    for (k in i % size until size - 1) left[k] = left[k + 1]
                    size--
                    stuck = 0
                    if (i >= size) i = 0
                } else {
                    i = (i + 1) % size
                    stuck++
                }
            }
            for (k in 1 until size - 1) {
                result[out++] = left[0]; result[out++] = left[k]; result[out++] = left[k + 1]
            }
            return result.copyOf(out)
        }

        private fun isEar(xs: FloatArray, ys: FloatArray, left: IntArray, size: Int, p: Int, c: Int, q: Int): Boolean {
            val turn = (xs[c] - xs[p]) * (ys[q] - ys[p]) - (ys[c] - ys[p]) * (xs[q] - xs[p])
            if (turn <= 0f) return false
            for (k in 0 until size) {
                val v = left[k]
                if (v == p || v == c || v == q) continue
                if (inside(xs[v], ys[v], xs[p], ys[p], xs[c], ys[c], xs[q], ys[q])) return false
            }
            return true
        }

        private fun inside(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Boolean {
            val d1 = (bx - ax) * (y - ay) - (by - ay) * (x - ax)
            val d2 = (cx - bx) * (y - by) - (cy - by) * (x - bx)
            val d3 = (ax - cx) * (y - cy) - (ay - cy) * (x - cx)
            return d1 >= 0f && d2 >= 0f && d3 >= 0f
        }

        /**
         * The matrix that turns normals as [m] turns the surface: the inverse transpose of its
         * upper 3×3, column-major into [into]. Scaling unevenly bends normals; this keeps them
         * at right angles to the surface. Its length is not 1; normalise after.
         */
        internal fun normalMatrix(m: FloatArray, into: FloatArray): FloatArray {
            // The cofactors of the 3×3 are its inverse transpose times the determinant, whose
            // size only scales the normals; its sign is kept, so they still point outwards.
            val a = m[0]; val b = m[4]; val c = m[8]
            val d = m[1]; val e = m[5]; val f = m[9]
            val g = m[2]; val h = m[6]; val i = m[10]
            val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
            val s = if (det < 0f) -1f else 1f
            // Column-major: column 0 is row 0 of the cofactor matrix.
            into[0] = s * (e * i - f * h); into[3] = s * -(d * i - f * g); into[6] = s * (d * h - e * g)
            into[1] = s * -(b * i - c * h); into[4] = s * (a * i - c * g); into[7] = s * -(a * h - b * g)
            into[2] = s * (b * f - c * e); into[5] = s * -(a * f - c * d); into[8] = s * (a * e - b * d)
            return into
        }

        internal fun determinant3(m: FloatArray): Float {
            val a = m[0]; val b = m[4]; val c = m[8]
            val d = m[1]; val e = m[5]; val f = m[9]
            val g = m[2]; val h = m[6]; val i = m[10]
            return a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        }

        /** A disc of radius 1 on y = 0 facing up, its middle white and its rim transparent. */
        internal val softDisc: Mesh by lazy {
            Mesh().apply {
                val middle = vertex(0f, 0f, 0f, 0f, 1f, 0f, Color.White)
                val segments = 24
                for (j in 0 until segments) {
                    val angle = 2f * PI.toFloat() * j / segments
                    vertex(sin(angle), 0f, cos(angle), 0f, 1f, 0f, Color.White.withAlpha(0f))
                }
                for (j in 0 until segments) triangle(middle, 1 + j, 1 + (j + 1) % segments)
            }
        }
    }
}
