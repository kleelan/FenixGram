/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * Material 3 Expressive avatar clipping shapes strictly inscribed within [0, 1] x [0, 1].
 * Cropping preserves the underlying avatar's original proportions without enlarging or stretching.
 */
object FenixAvatarShapes {

    const val SHAPE_CLOVER_4 = 0
    const val SHAPE_COOKIE_12 = 1
    const val SHAPE_PENTAGON = 2
    const val SHAPE_SUNNY_10 = 3
    const val SHAPE_SQUIRCLE = 4
    const val SHAPE_COOKIE_8 = 5
    const val SHAPE_COUNT = 6

    private val unitPaths: Array<Path> = Array(SHAPE_COUNT) { index ->
        when (index) {
            SHAPE_CLOVER_4 -> buildPolarPath(samples = 160) { theta ->
                0.385f - 0.115f * cos(4.0 * theta).toFloat()
            }
            SHAPE_COOKIE_12 -> buildPolarPath(samples = 192) { theta ->
                0.462f + 0.038f * cos(12.0 * theta).toFloat()
            }
            SHAPE_PENTAGON -> buildRoundedPolygonPath(
                sides = 5,
                startAngleDeg = -90.0,
                roundness = 0.24f
            )
            SHAPE_SUNNY_10 -> buildRoundedStarPath(
                points = 10,
                outerRadius = 0.50f,
                innerRadius = 0.355f,
                roundness = 0.16f
            )
            SHAPE_SQUIRCLE -> buildSquirclePath(exponent = 4.2, samples = 128)
            SHAPE_COOKIE_8 -> buildPolarPath(samples = 160) { theta ->
                0.442f + 0.058f * cos(8.0 * theta).toFloat()
            }
            else -> Path().apply { addOval(0f, 0f, 1f, 1f, Path.Direction.CW) }
        }
    }

    private class ScaledPathEntry {
        var width: Float = -1f
        var height: Float = -1f
        val path: Path = Path()
    }

    private val threadMatrix = object : ThreadLocal<Matrix>() {
        override fun initialValue(): Matrix = Matrix()
    }

    private val scaledPathCache = object : ThreadLocal<Array<ScaledPathEntry>>() {
        override fun initialValue(): Array<ScaledPathEntry> = Array(SHAPE_COUNT) { ScaledPathEntry() }
    }

    @JvmStatic
    fun isEnabled(): Boolean = FenixConfig.md3AvatarShapes

    @JvmStatic
    fun isEnabledFor(isProfileAvatar: Boolean): Boolean {
        if (!FenixConfig.md3AvatarShapes) return false
        return !FenixConfig.md3AvatarShapesProfileOnly || isProfileAvatar
    }

    @JvmStatic
    fun getSelectedShape(): Int = FenixConfig.md3AvatarShapeType.coerceIn(0, SHAPE_COUNT - 1)

    @JvmStatic
    fun fillPath(rect: RectF, outPath: Path) {
        fillPath(getSelectedShape(), rect.left, rect.top, rect.right, rect.bottom, outPath)
    }

    @JvmStatic
    fun fillPath(left: Float, top: Float, right: Float, bottom: Float, outPath: Path) {
        fillPath(getSelectedShape(), left, top, right, bottom, outPath)
    }

    @JvmStatic
    fun fillPath(shapeIndex: Int, rect: RectF, outPath: Path) {
        fillPath(shapeIndex, rect.left, rect.top, rect.right, rect.bottom, outPath)
    }

    @JvmStatic
    fun fillPath(
        shapeIndex: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        outPath: Path,
    ) {
        val safeIdx = shapeIndex.coerceIn(0, SHAPE_COUNT - 1)
        val w = right - left
        val h = bottom - top
        val cache = scaledPathCache.get()!![safeIdx]
        if (cache.width != w || cache.height != h) {
            val matrix = threadMatrix.get()!!
            matrix.reset()
            matrix.setScale(w, h)
            cache.path.set(unitPaths[safeIdx])
            cache.path.transform(matrix)
            cache.width = w
            cache.height = h
        }
        outPath.set(cache.path)
        if (left != 0f || top != 0f) {
            outPath.offset(left, top)
        }
    }

    private inline fun buildPolarPath(samples: Int, radiusFn: (Double) -> Float): Path {
        val path = Path()
        for (i in 0 until samples) {
            val theta = (2.0 * PI * i) / samples
            val r = radiusFn(theta)
            val x = r * cos(theta).toFloat()
            val y = r * sin(theta).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return normalizeToUnitSquare(path, uniformScale = true)
    }

    private fun buildSquirclePath(exponent: Double, samples: Int): Path {
        val path = Path()
        val invExp = 1.0 / exponent
        for (i in 0 until samples) {
            val theta = (2.0 * PI * i) / samples
            val c = cos(theta)
            val s = sin(theta)
            val x = 0.5f * (sign(c) * kotlin.math.abs(c).pow(invExp)).toFloat()
            val y = 0.5f * (sign(s) * kotlin.math.abs(s).pow(invExp)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return normalizeToUnitSquare(path, uniformScale = true)
    }

    private fun buildRoundedPolygonPath(
        sides: Int,
        startAngleDeg: Double,
        roundness: Float,
    ): Path {
        val xs = FloatArray(sides)
        val ys = FloatArray(sides)
        val startRad = Math.toRadians(startAngleDeg)
        for (i in 0 until sides) {
            val a = startRad + (2.0 * PI * i) / sides
            xs[i] = (0.5 * cos(a)).toFloat()
            ys[i] = (0.5 * sin(a)).toFloat()
        }
        return buildRoundedPolylinePath(xs, ys, roundness)
    }

    private fun buildRoundedStarPath(
        points: Int,
        outerRadius: Float,
        innerRadius: Float,
        roundness: Float,
    ): Path {
        val total = points * 2
        val xs = FloatArray(total)
        val ys = FloatArray(total)
        val startRad = -PI / 2.0
        for (i in 0 until total) {
            val a = startRad + (2.0 * PI * i) / total
            val r = if (i % 2 == 0) outerRadius else innerRadius
            xs[i] = (r * cos(a)).toFloat()
            ys[i] = (r * sin(a)).toFloat()
        }
        return buildRoundedPolylinePath(xs, ys, roundness)
    }

    private fun buildRoundedPolylinePath(xs: FloatArray, ys: FloatArray, roundness: Float): Path {
        val n = xs.size
        val path = Path()
        val t = roundness.coerceIn(0.02f, 0.45f)
        for (i in 0 until n) {
            val prev = (i - 1 + n) % n
            val next = (i + 1) % n
            val inX = xs[i] + (xs[prev] - xs[i]) * t
            val inY = ys[i] + (ys[prev] - ys[i]) * t
            val outX = xs[i] + (xs[next] - xs[i]) * t
            val outY = ys[i] + (ys[next] - ys[i]) * t
            if (i == 0) path.moveTo(inX, inY) else path.lineTo(inX, inY)
            path.quadTo(xs[i], ys[i], outX, outY)
        }
        path.close()
        return normalizeToUnitSquare(path, uniformScale = true)
    }

    private fun normalizeToUnitSquare(path: Path, uniformScale: Boolean): Path {
        val bounds = RectF()
        path.computeBounds(bounds, true)
        val w = bounds.width().coerceAtLeast(1e-4f)
        val h = bounds.height().coerceAtLeast(1e-4f)
        val sx = if (uniformScale) 1f / max(w, h) else 1f / w
        val sy = if (uniformScale) 1f / max(w, h) else 1f / h
        val tx = (1f - w * sx) * 0.5f - bounds.left * sx
        val ty = (1f - h * sy) * 0.5f - bounds.top * sy
        val m = Matrix()
        m.setScale(sx, sy)
        m.postTranslate(tx, ty)
        path.transform(m)
        return path
    }
}
