package dev.kpui.web

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// FreeType's CJK writing system (src/autofit/afcjk.c, FreeType 2.14) in light mode, vertical
// only: the auto-hinter uses it for Chinese, Japanese and Korean, and for every glyph whose
// characters belong to none of its scripts (symbols, arrows). It also moves such glyphs
// horizontally in light mode, but by at most a fraction of a pixel; that is left out. Portions
// of this file are copyright (C) 2006-2025 by David Turner, Robert Wilhelm, and Werner Lemberg,
// used under the FreeType License (FTL). See LightHinting.kt for the parts both share.

/** A CJK blue zone in font units: where filled letters end ([ref]) and where open ones do ([shoot]). */
internal class CjkBlue(val ref: Int, val shoot: Int, val top: Boolean)

/** What the CJK hinter measures of a face once (af_cjk_metrics_init). */
internal class CjkMetrics(val upem: Int, val blues: List<CjkBlue>, widths: IntArray) {
    val edgeDistanceThreshold = (if (widths.isNotEmpty()) widths[0] else 50 * upem / 2048) / 5
}

/**
 * The ideographs whose tops and bottoms make the CJK blue zones (afblue.dat): before the bar the
 * ones that fill their square, after it the ones that do not.
 */
private val cjkBlueLetters = listOf(
    "他们你來們到和地对對就席我时時會来為能舰說说这這齊|军同已愿既星是景民照现現理用置要軍那配里開雷露面顾" to true,
    "个为人他以们你來個們到和大对對就我时時有来為要說说|主些因它想意理生當看着置者自著裡过还进進過道還里面" to false,
)

/** Measures a face as [CjkMetrics]; [outlineOf] gives a character's outline in font units, or null. */
internal fun cjkMetrics(upem: Int, outlineOf: (Int) -> Outline?): CjkMetrics {
    val blues = ArrayList<CjkBlue>()
    for ((letters, top) in cjkBlueLetters) {
        val fills = ArrayList<Int>()
        val flats = ArrayList<Int>()
        var fill = true
        for (letter in letters) {
            if (letter == '|') { fill = false; continue }
            val points = outlineOf(letter.code)?.let { FontPoints(it) } ?: continue
            if (points.count <= 2) continue
            var best = -1
            var bestY = 0
            for (c in points.contourFirst.indices) {
                val first = points.contourFirst[c]
                val last = points.contourLast[c]
                if (last <= first) continue
                for (p in first..last) {
                    val y = points.fy[p]
                    if (best < 0 || (if (top) y > bestY else y < bestY)) { best = p; bestY = y }
                }
            }
            if (best < 0) continue
            if (fill) fills.add(bestY) else flats.add(bestY)
        }
        if (fills.isEmpty() && flats.isEmpty()) continue
        fills.sort()
        flats.sort()
        var ref = if (fills.isEmpty()) flats[flats.size / 2] else fills[fills.size / 2]
        var shoot = if (flats.isEmpty()) ref else flats[flats.size / 2]
        // An open letter beyond the filled ones is no overshoot.
        if (shoot != ref && top xor (shoot < ref)) {
            ref = (shoot + ref) / 2
            shoot = ref
        }
        blues.add(CjkBlue(ref, shoot, top))
    }
    return CjkMetrics(upem, blues, strokeWidths(upem, "田囗", outlineOf))
}

/**
 * CJK light hinting of [outline] (font units) at [size] pixels per em: returns the outline's y
 * in pixels, upwards, for each of its points, as [hintVertically] does for Latin.
 */
internal fun hintCjk(outline: Outline, size: Float, metrics: CjkMetrics): FloatArray {
    val result = FloatArray(outline.ys.size)
    val points = FontPoints(outline)
    val scale = divFix((size * 64f).roundToInt(), metrics.upem)
    if (points.count > 0) {
        val hints = Hints(points, metrics.upem, scale)
        hints.computeSegments()
        hints.linkCjkSegments()
        hints.computeCjkEdges(metrics.edgeDistanceThreshold)
        hints.computeCjkBlueEdges(metrics)
        hints.hintCjkEdges()
        hints.alignCjkEdgePoints()
        hints.alignStrongPoints()
        hints.alignWeakPoints()
        for (p in 0 until points.count) result[points.source[p]] = hints.y[p] / 64f
    }
    points.complete(result)
    return result
}

/** Pairs segments into strokes (af_cjk_hints_link_segments). */
private fun Hints.linkCjkSegments() {
    val lenThreshold = 8 * upem / 2048
    val distThreshold = divFix(64 * 3, scale)
    for (seg1 in segments) {
        if (seg1.dir != majorDir) continue
        for (seg2 in segments) {
            if (seg2 === seg1 || seg1.dir + seg2.dir != 0) continue
            val dist = seg2.pos - seg1.pos
            if (dist < 0) continue
            val len = min(seg1.maxCoord, seg2.maxCoord) - max(seg1.minCoord, seg2.minCoord)
            if (len < lenThreshold) continue
            if (dist * 8 < seg1.score * 9 && (dist * 8 < seg1.score * 7 || seg1.len < len)) {
                seg1.score = dist
                seg1.len = len
                seg1.link = seg2
            }
            if (dist * 8 < seg2.score * 9 && (dist * 8 < seg2.score * 7 || seg2.len < len)) {
                seg2.score = dist
                seg2.len = len
                seg2.link = seg1
            }
        }
    }
    // A thin stroke inside a thick one that encloses it becomes a serif of it, or the pair is undone.
    for (seg1 in segments) {
        val link1 = seg1.link ?: continue
        if (link1.link !== seg1 || link1.pos <= seg1.pos) continue
        if (seg1.score >= distThreshold) continue
        for (seg2 in segments) {
            if (seg2.pos > seg1.pos || seg1 === seg2) continue
            val link2 = seg2.link ?: continue
            if (link2.link !== seg2 || link2.pos < link1.pos) continue
            if (seg1.pos == seg2.pos && link1.pos == link2.pos) continue
            if (seg2.score <= seg1.score || seg1.score * 4 <= seg2.score) continue
            if (seg1.len >= seg2.len * 3) {
                for (seg in segments) {
                    val link = seg.link
                    if (link === seg2) {
                        seg.link = null
                        seg.serif = link1
                    } else if (link === link2) {
                        seg.link = null
                        seg.serif = seg1
                    }
                }
            } else {
                seg1.link = null
                link1.link = null
                break
            }
        }
    }
    for (seg1 in segments) {
        val seg2 = seg1.link ?: continue
        if (seg2.link !== seg1) {
            seg1.link = null
            if (seg2.score < distThreshold || seg1.score < seg2.score * 4) seg1.serif = seg2.link
        }
    }
}

/** Joins segments into edges, in order of height (af_cjk_hints_compute_edges). */
private fun Hints.computeCjkEdges(edgeDistance: Int) {
    val threshold = if (mulFix(edgeDistance, scale) > 64 / 4) divFix(64 / 4, scale) else edgeDistance
    for (seg in segments) {
        var found: Edge? = null
        var best = 0xFFFF
        for (edge in edges) {
            if (edge.dir != seg.dir) continue
            val dist = abs(seg.pos - edge.fpos)
            if (dist >= threshold || dist >= best) continue
            val link = seg.link
            if (link != null) {
                // Not where the strokes it pairs with would be far apart.
                var dist2 = 0
                for (other in edge.segments) {
                    val link1 = other.link ?: continue
                    dist2 = abs(link.pos - link1.pos)
                    if (dist2 >= threshold) break
                }
                if (dist2 >= threshold) continue
            }
            best = dist
            found = edge
        }
        if (found != null) {
            found.segments.add(seg)
            continue
        }
        val edge = Edge(seg.pos, seg.dir, mulFix(seg.pos, scale))
        edge.segments.add(seg)
        var at = edges.size
        while (at > 0) {
            if (edges[at - 1].fpos < seg.pos) break
            if (edges[at - 1].fpos == seg.pos && seg.dir == majorDir) break
            at--
        }
        edges.add(at, edge)
    }
    for (edge in edges) for (seg in edge.segments) seg.edge = edge
    for (edge in edges) {
        var round = 0
        var straight = 0
        for (seg in edge.segments) {
            if (seg.flags and EDGE_ROUND != 0) round++ else straight++
            val serif = seg.serif
            val isSerif = serif != null && serif.edge !== edge
            val link = seg.link
            if (link == null && !isSerif) continue
            val seg2 = if (isSerif) serif!! else link!!
            var edge2 = if (isSerif) edge.serif else edge.link
            edge2 = if (edge2 != null) {
                if (abs(seg.pos - seg2.pos) < abs(edge.fpos - edge2.fpos)) seg2.edge else edge2
            } else {
                seg2.edge
            }
            if (edge2 == null) continue
            if (isSerif) {
                edge.serif = edge2
                edge2.flags = edge2.flags or EDGE_SERIF
            } else {
                edge.link = edge2
            }
        }
        edge.flags = if (round > 0 && round >= straight) EDGE_ROUND else 0
        if (edge.serif != null && edge.link != null) edge.serif = null
    }
}

/** Which blue zone line, if any, each edge goes to (af_cjk_metrics_scale_dim, af_cjk_hints_compute_blue_edges). */
private fun Hints.computeCjkBlueEdges(metrics: CjkMetrics) {
    val blues = metrics.blues
    val refFit = IntArray(blues.size)
    val shootFit = IntArray(blues.size)
    val active = BooleanArray(blues.size)
    for (i in blues.indices) {
        val blue = blues[i]
        val dist = mulFix(blue.ref - blue.shoot, scale)
        if (dist !in -48..48) continue
        refFit[i] = pixRound(mulFix(blue.ref, scale))
        val delta1 = divFix(refFit[i], scale) - blue.shoot
        var delta2 = mulFix(abs(delta1), scale)
        delta2 = when {
            delta2 < 32 -> 0
            delta2 < 64 -> 32 + ((delta2 - 32 + 16) and -32)
            else -> pixRound(delta2)
        }
        if (delta1 < 0) delta2 = -delta2
        shootFit[i] = refFit[i] - delta2
        active[i] = true
    }
    val bestDist0 = min(mulFix(metrics.upem / 40, scale), 64 / 2)
    for (edge in edges) {
        var bestDist = bestDist0
        for (i in blues.indices) {
            if (!active[i]) continue
            val blue = blues[i]
            if (!(blue.top xor (edge.dir == majorDir))) continue
            val toShoot = abs(edge.fpos - blue.ref) > abs(edge.fpos - blue.shoot)
            val dist = mulFix(abs(edge.fpos - if (toShoot) blue.shoot else blue.ref), scale)
            if (dist < bestDist) {
                bestDist = dist
                edge.hasBlue = true
                edge.blue = if (toShoot) shootFit[i] else refFit[i]
            }
        }
    }
}

/** Puts the edges on the grid (af_cjk_hint_edges, vertical, light). */
private fun Hints.hintCjkEdges() {
    var skipped = 0
    var hasLastStem = false
    var lastStemPos = 0

    for (edge in edges) {
        if (edge.flags and EDGE_DONE != 0) continue
        var edge1: Edge? = null
        var edge2 = edge.link
        val blue: Int
        if (edge.hasBlue) {
            edge1 = edge
            blue = edge.blue
        } else if (edge2 != null && edge2.hasBlue) {
            edge1 = edge2
            blue = edge2.blue
            edge2 = edge
        } else {
            continue
        }
        edge1.pos = blue
        edge1.flags = edge1.flags or EDGE_DONE
        if (edge2 != null && !edge2.hasBlue) {
            edge2.pos = edge1.pos + (edge2.opos - edge1.opos)
            edge2.flags = edge2.flags or EDGE_DONE
        }
    }

    for (index in edges.indices) {
        val edge = edges[index]
        if (edge.flags and EDGE_DONE != 0) continue
        val edge2 = edge.link
        if (edge2 == null) {
            skipped++
            continue
        }
        if (hasLastStem && (edge.pos < lastStemPos + 64 || edge2.pos < lastStemPos + 64)) {
            skipped++
            continue
        }
        if (edge2.hasBlue) {
            edge.pos = edge2.pos + (edge.opos - edge2.opos)
            edge.flags = edge.flags or EDGE_DONE
            continue
        }
        if (edges.indexOf(edge2) < index) {
            edge.pos = edge2.pos + (edge.opos - edge2.opos)
            edge.flags = edge.flags or EDGE_DONE
            hasLastStem = true
            lastStemPos = edge.pos
            continue
        }
        hintNormalStem(edge, edge2)
        edge.flags = edge.flags or EDGE_DONE
        edge2.flags = edge2.flags or EDGE_DONE
        hasLastStem = true
        lastStemPos = edge2.pos
    }
    if (skipped == 0) return

    for (edge in edges) {
        if (edge.flags and EDGE_DONE != 0) continue
        val serif = edge.serif ?: continue
        edge.pos = serif.pos + (edge.opos - serif.opos)
        edge.flags = edge.flags or EDGE_DONE
        skipped--
    }
    if (skipped == 0) return

    for (index in edges.indices) {
        val edge = edges[index]
        if (edge.flags and EDGE_DONE != 0) continue
        var before = index - 1
        while (before >= 0 && edges[before].flags and EDGE_DONE == 0) before--
        var after = index + 1
        while (after < edges.size && edges[after].flags and EDGE_DONE == 0) after++
        if (before < 0 && after >= edges.size) continue
        edge.pos = when {
            before < 0 -> edges[after].pos + (edge.opos - edges[after].opos)
            after >= edges.size -> edges[before].pos + (edge.opos - edges[before].opos)
            else -> {
                val b = edges[before]
                val a = edges[after]
                if (a.fpos == b.fpos) b.pos else b.pos + mulDiv(edge.fpos - b.fpos, a.pos - b.pos, a.fpos - b.fpos)
            }
        }
    }
}

/**
 * Moves a stroke so that its edges come close to the pixel grid, by at most 14/64 of a pixel,
 * keeping its thickness (af_hint_normal_stem in light mode).
 */
private fun hintNormalStem(edge: Edge, edge2: Edge) {
    val round = edge.flags and EDGE_ROUND != 0 && edge2.flags and EDGE_ROUND != 0
    val threshold = 64 - if (round) MAX_HORZ_GAP else MAX_HORZ_GAP / 3
    val length = edge2.opos - edge.opos
    val center = (edge.opos + edge2.opos) / 2
    var pos1 = center - length / 2
    val pos2 = pos1 + length
    var dOff1 = pos1 - (pos1 and -64)
    var dOff2 = pos2 - (pos2 and -64)
    var uOff1 = 64 - dOff1
    var uOff2 = 64 - dOff2
    var delta = 0
    run {
        if (dOff1 == 0 || dOff2 == 0) return@run
        if (length <= threshold) {
            if (dOff2 < length) delta = if (uOff1 <= dOff2) uOff1 else -dOff2
            return@run
        }
        if (dOff1 >= threshold || uOff1 >= threshold || dOff2 >= threshold || uOff2 >= threshold) return@run
        var offset = length and 63
        if (offset < 32) {
            if (uOff1 <= offset || dOff2 <= offset) return@run
        } else {
            offset = 64 - threshold
        }
        dOff1 = threshold - uOff1
        uOff1 -= offset
        uOff2 = threshold - dOff2
        dOff2 -= offset
        if (dOff1 <= uOff1) uOff1 = -dOff1
        if (dOff2 <= uOff2) uOff2 = -dOff2
        delta = if (abs(uOff1) <= abs(uOff2)) uOff1 else uOff2
    }
    pos1 += delta.coerceIn(-MAX_DELTA, MAX_DELTA)
    if (edge.opos < edge2.opos) {
        edge.pos = pos1
        edge2.pos = pos1 + length
    } else {
        edge.pos = pos1 + length
        edge2.pos = pos1
    }
}

/** Light mode's limits (AF_LIGHT_MODE_MAX_HORZ_GAP, AF_LIGHT_MODE_MAX_DELTA_ABS), in 64ths of a pixel. */
private const val MAX_HORZ_GAP = 9
private const val MAX_DELTA = 14

/** The points of an edge's segments move as far as it did (af_cjk_align_edge_points without snapping). */
private fun Hints.alignCjkEdgePoints() {
    for (edge in edges) {
        val delta = edge.pos - edge.opos
        for (seg in edge.segments) {
            var p = seg.first
            while (true) {
                y[p] += delta
                flags[p] = flags[p] or TOUCH
                if (p == seg.last) break
                p = next[p]
            }
        }
    }
}
