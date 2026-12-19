package com.felo.matchpair

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure image analysis. Works on a screenshot downscaled to W pixels wide.
 * Finds the hex tiles of the "Match pair" board, compares their icons and returns
 * the one identical pair; or, when no board is visible, the big yellow PLAY / NEXT button.
 */
object Detector {
    const val W = 360
    const val PAIR = 1
    const val BUTTON = 2
    const val UNSURE = 3 // a board is on screen but no confident pair (animation / selected state)

    class Found(
        val kind: Int,
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val key: String,
        val sig: FloatArray,
        val immediate: Boolean,
        val tiles: Int
    )

    private class Comp(val x: Int, val y: Int, val w: Int, val h: Int, val area: Int)

    fun analyze(px: IntArray, w: Int, h: Int): Found? {
        val pair = findPair(px, w, h)
        if (pair != null) return pair
        return findButton(px, w, h)
    }

    /** What kind of screen this is: reward-app home, WIN screen, or the pause menu (Save and Exit). */
    class Screen(
        val home: Boolean,
        val win: Boolean,
        val pause: Boolean,
        val saveX: Float,
        val saveY: Float
    )

    fun screen(px: IntArray, w: Int, h: Int): Screen {
        var white = 0
        var brown = 0
        var pink = 0
        for (c in px) {
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            if (r > 238 && g > 238 && b > 238) white++
            if (r > 90 && r < 235 && r - g > 18 && g - b > 12 && r - b > 45) brown++
            if (r > 190 && g < 110 && b > 50 && b < 160 && r - g > 110) pink++
        }
        val total = (w * h).toFloat()
        val home = white > 0.20f * total && brown < 0.25f * total
        val win = pink > 0.025f * total
        if (home || win) return Screen(home, win, false, 0f, 0f)

        // pause menu: yellow "Continue" button in the upper middle, "Save and Exit" is the 4th button
        val m = BooleanArray(w * h)
        val y0 = (h * 0.28f).toInt()
        val y1 = (h * 0.46f).toInt()
        for (y in y0 until y1) {
            for (x in 0 until w) {
                val c = px[y * w + x]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                m[y * w + x] = r > 225 && g > 185 && g < 245 && b < 165 && (r - b) > 90
            }
        }
        val closed = close(m, w, h, 3)
        for (c in components(closed, w, h)) {
            if (c.w > w * 0.40f && c.w < w * 0.75f && c.h > h * 0.03f && c.h < h * 0.09f &&
                c.w.toFloat() / c.h > 3.2f && c.area > 0.5f * c.w * c.h
            ) {
                return Screen(false, false, true, c.x + c.w / 2f, c.y + c.h / 2f + 0.2373f * h)
            }
        }
        return Screen(false, false, false, 0f, 0f)
    }

    /** Box-average downscale of a full-size ARGB pixel array. */
    fun downscale(full: IntArray, fw: Int, fh: Int, tw: Int, th: Int): IntArray {
        val out = IntArray(tw * th)
        for (y in 0 until th) {
            val ya = y * fh / th
            var yb = (y + 1) * fh / th
            if (yb <= ya) yb = ya + 1
            for (x in 0 until tw) {
                val xa = x * fw / tw
                var xb = (x + 1) * fw / tw
                if (xb <= xa) xb = xa + 1
                var sr = 0
                var sg = 0
                var sb = 0
                var n = 0
                for (yy in ya until yb) {
                    val row = yy * fw
                    for (xx in xa until xb) {
                        val c = full[row + xx]
                        sr += (c shr 16) and 255
                        sg += (c shr 8) and 255
                        sb += c and 255
                        n++
                    }
                }
                out[y * tw + x] = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
            }
        }
        return out
    }

    fun rms(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) {
            val d = a[i] - b[i]
            s += d * d
        }
        return sqrt(s / a.size)
    }

    // ---------------------------------------------------------------- pair

    private fun findPair(px: IntArray, w: Int, h: Int): Found? {
        val m = BooleanArray(w * h)
        val top = (h * 0.12f).toInt()
        val bottom = (h * 0.95f).toInt()
        for (y in top until bottom) {
            for (x in 0 until w) {
                val c = px[y * w + x]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                val mx = max(r, max(g, b))
                val mn = min(r, min(g, b))
                m[y * w + x] = mx > 170 && (mx - mn) < 0.18f * mx
            }
        }
        val closed = close(m, w, h, 2)
        val comps = components(closed, w, h)
        val lo = w * 0.12f
        val hi = w * 0.30f
        val cand = comps.filter { it.w > lo && it.w < hi && it.h > lo && it.h < hi }
        if (cand.size < 4) return null
        val mw = median(cand.map { it.w })
        val mh = median(cand.map { it.h })
        val tiles = cand.filter { abs(it.w - mw) < mw * 0.25f && abs(it.h - mh) < mh * 0.25f }
        if (tiles.size < 6) return null

        val n = tiles.size
        // 9 descriptors per tile (centre shifted by -1..+1 px) so 1px rounding differences don't matter
        val ds = ArrayList<Array<FloatArray>>()
        for (t in tiles) {
            ds.add(Array(9) { k -> descriptor(px, w, h, t, (k % 3) - 1, (k / 3) - 1) })
        }

        // distance between every two tiles (best of the 9 shifted descriptors)
        val dm = FloatArray(n * n) { Float.MAX_VALUE }
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                var d = Float.MAX_VALUE
                for (k in 0 until 9) {
                    val v = rms(ds[i][4], ds[j][k])
                    if (v < d) d = v
                }
                dm[i * n + j] = d
                dm[j * n + i] = d
            }
        }
        // nearest neighbour of every tile
        val nn = IntArray(n)
        for (i in 0 until n) {
            var bd = Float.MAX_VALUE
            var bn = -1
            for (j in 0 until n) {
                if (j != i && dm[i * n + j] < bd) {
                    bd = dm[i * n + j]
                    bn = j
                }
            }
            nn[i] = bn
        }
        // A pair = two tiles that are each other's nearest neighbour, very similar, and clearly
        // different from every other tile. Several pairs may be on screen ("2 pairs remaining"):
        // take the most certain one, the others come next round.
        var best = Float.MAX_VALUE
        var other = Float.MAX_VALUE
        var bi = -1
        var bj = -1
        for (i in 0 until n) {
            val j = nn[i]
            if (j <= i || nn[j] != i) continue
            val d = dm[i * n + j]
            if (d >= 18f) continue
            var o = Float.MAX_VALUE
            for (k in 0 until n) {
                if (k == i || k == j) continue
                o = min(o, min(dm[i * n + k], dm[j * n + k]))
            }
            if (d < 0.5f * o && d < best) {
                best = d
                other = o
                bi = i
                bj = j
            }
        }
        if (bi < 0) return Found(UNSURE, 0f, 0f, 0f, 0f, "", FloatArray(0), false, n)
        val immediate = best < 15f && other > 20f

        val a = tiles[bi]
        val b = tiles[bj]
        val ax = a.x + a.w / 2f
        val ay = a.y + a.h / 2f
        val bx = b.x + b.w / 2f
        val by = b.y + b.h / 2f
        val key = "" + n + ":" + (ax / 6).toInt() + "," + (ay / 6).toInt() + "-" +
            (bx / 6).toInt() + "," + (by / 6).toInt()
        return Found(PAIR, ax, ay, bx, by, key, ds[bi][4], immediate, n)
    }

    private fun descriptor(px: IntArray, w: Int, h: Int, t: Comp, dx: Int, dy: Int): FloatArray {
        val cx = t.x + t.w / 2 + dx
        val cy = t.y + t.h / 2 + dy
        val r = (min(t.w, t.h) * 0.30f).toInt()
        val side = 2 * r
        val out = FloatArray(20 * 20 * 3)
        for (j in 0 until 20) {
            var ya = cy - r + j * side / 20
            var yb = cy - r + (j + 1) * side / 20
            if (yb <= ya) yb = ya + 1
            ya = ya.coerceIn(0, h - 1)
            yb = yb.coerceIn(ya + 1, h)
            for (i in 0 until 20) {
                var xa = cx - r + i * side / 20
                var xb = cx - r + (i + 1) * side / 20
                if (xb <= xa) xb = xa + 1
                xa = xa.coerceIn(0, w - 1)
                xb = xb.coerceIn(xa + 1, w)
                var sr = 0f
                var sg = 0f
                var sb = 0f
                var n = 0
                for (yy in ya until yb) {
                    for (xx in xa until xb) {
                        val c = px[yy * w + xx]
                        sr += ((c shr 16) and 255).toFloat()
                        sg += ((c shr 8) and 255).toFloat()
                        sb += (c and 255).toFloat()
                        n++
                    }
                }
                val k = (j * 20 + i) * 3
                out[k] = sr / n
                out[k + 1] = sg / n
                out[k + 2] = sb / n
            }
        }
        return out
    }

    // -------------------------------------------------------------- button

    private fun findButton(px: IntArray, w: Int, h: Int): Found? {
        val m = BooleanArray(w * h)
        val top = (h * 0.55f).toInt()
        for (y in top until h) {
            for (x in 0 until w) {
                val c = px[y * w + x]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                m[y * w + x] = r > 225 && g > 185 && g < 245 && b < 165 && (r - b) > 90
            }
        }
        val closed = close(m, w, h, 3)
        val comps = components(closed, w, h)
        var best: Comp? = null
        for (c in comps) {
            if (c.w > w * 0.30f && c.w < w * 0.80f && c.h > h * 0.025f && c.h < h * 0.10f &&
                c.w.toFloat() / c.h > 3.2f && c.area > 0.55f * c.w * c.h
            ) {
                if (best == null || c.area > best.area) best = c
            }
        }
        if (best == null) return null
        val cx = best.x + best.w / 2f
        val cy = best.y + best.h / 2f
        return Found(BUTTON, cx, cy, best.w.toFloat(), 0f, "btn", FloatArray(0), false, 0)
    }

    // ------------------------------------------------------------ helpers

    private fun median(v: List<Int>): Float {
        val s = v.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2].toFloat() else (s[n / 2 - 1] + s[n / 2]) / 2f
    }

    private fun dilate(src: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val i = row + x
                out[i] = src[i] ||
                    (x > 0 && src[i - 1]) ||
                    (x < w - 1 && src[i + 1]) ||
                    (y > 0 && src[i - w]) ||
                    (y < h - 1 && src[i + w])
            }
        }
        return out
    }

    private fun erode(src: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                out[i] = src[i] && src[i - 1] && src[i + 1] && src[i - w] && src[i + w]
            }
        }
        return out
    }

    private fun close(m: BooleanArray, w: Int, h: Int, iterations: Int): BooleanArray {
        var a = m
        for (k in 0 until iterations) a = dilate(a, w, h)
        for (k in 0 until iterations) a = erode(a, w, h)
        return a
    }

    private fun components(m: BooleanArray, w: Int, h: Int): List<Comp> {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val out = ArrayList<Comp>()
        for (s in 0 until w * h) {
            if (!m[s] || seen[s]) continue
            var sp = 0
            stack[sp++] = s
            seen[s] = true
            var x0 = w
            var y0 = h
            var x1 = -1
            var y1 = -1
            var area = 0
            while (sp > 0) {
                val i = stack[--sp]
                val x = i % w
                val y = i / w
                area++
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                if (y > y1) y1 = y
                if (x > 0 && m[i - 1] && !seen[i - 1]) { seen[i - 1] = true; stack[sp++] = i - 1 }
                if (x < w - 1 && m[i + 1] && !seen[i + 1]) { seen[i + 1] = true; stack[sp++] = i + 1 }
                if (y > 0 && m[i - w] && !seen[i - w]) { seen[i - w] = true; stack[sp++] = i - w }
                if (y < h - 1 && m[i + w] && !seen[i + w]) { seen[i + w] = true; stack[sp++] = i + w }
            }
            out.add(Comp(x0, y0, x1 - x0 + 1, y1 - y0 + 1, area))
        }
        return out
    }
}
