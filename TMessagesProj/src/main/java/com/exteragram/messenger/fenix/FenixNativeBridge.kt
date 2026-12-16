/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * JNI bridge to the Rust `tmessages-jni` MD3 Expressive motion & ARGB blur routines,
 * with zero-allocation Kotlin fallbacks if the native library is unavailable.
 */
object FenixNativeBridge {

    const val SPRING_EXPRESSIVE_STIFFNESS = 380f
    const val SPRING_EXPRESSIVE_DAMPING = 0.72f
    const val SPRING_FAST_STIFFNESS = 800f
    const val SPRING_FAST_DAMPING = 0.65f
    const val SPRING_EFFECTS_STIFFNESS = 1600f
    const val SPRING_EFFECTS_DAMPING = 1.0f

    @Volatile
    private var nativeUnavailable = false

    @JvmStatic
    private external fun nativeStepSpring(
        stateInOut: FloatArray,
        target: Float,
        stiffness: Float,
        dampingRatio: Float,
        dt: Float,
    ): Boolean

    @JvmStatic
    private external fun nativeComputeToolbarLayout(
        tabCount: Int,
        activeProgress: Float,
        expandedWidth: Float,
        collapsedWidth: Float,
        gap: Float,
        compact: Boolean,
        out: FloatArray,
    ): Boolean

    @JvmStatic
    private external fun nativeComputeChipIndicator(
        tabXs: FloatArray,
        tabWidths: FloatArray,
        fromIdx: Int,
        toIdx: Int,
        progress: Float,
        padX: Float,
        out: FloatArray,
    ): Boolean

    @JvmStatic
    private external fun nativeBlurArgbRegion(
        pixels: IntArray,
        width: Int,
        height: Int,
        rx: Int,
        ry: Int,
        rw: Int,
        rh: Int,
        radius: Int,
    )

    @JvmStatic
    fun stepSpring(
        stateInOut: FloatArray,
        target: Float,
        stiffness: Float,
        dampingRatio: Float,
        dt: Float,
    ): Boolean {
        if (!nativeUnavailable) {
            try {
                return nativeStepSpring(stateInOut, target, stiffness, dampingRatio, dt)
            } catch (_: UnsatisfiedLinkError) {
                nativeUnavailable = true
            }
        }
        return stepSpringFallback(stateInOut, target, stiffness, dampingRatio, dt)
    }

    @JvmStatic
    fun computeToolbarLayout(
        tabCount: Int,
        activeProgress: Float,
        expandedWidth: Float,
        collapsedWidth: Float,
        gap: Float,
        compact: Boolean,
        out: FloatArray,
    ): Boolean {
        if (!nativeUnavailable) {
            try {
                return nativeComputeToolbarLayout(
                    tabCount,
                    activeProgress,
                    expandedWidth,
                    collapsedWidth,
                    gap,
                    compact,
                    out,
                )
            } catch (_: UnsatisfiedLinkError) {
                nativeUnavailable = true
            }
        }
        return computeToolbarLayoutFallback(
            tabCount,
            activeProgress,
            expandedWidth,
            collapsedWidth,
            gap,
            compact,
            out,
        )
    }

    @JvmStatic
    fun computeChipIndicator(
        tabXs: FloatArray,
        tabWidths: FloatArray,
        fromIdx: Int,
        toIdx: Int,
        progress: Float,
        padX: Float,
        out: FloatArray,
    ): Boolean {
        if (!nativeUnavailable) {
            try {
                return nativeComputeChipIndicator(
                    tabXs,
                    tabWidths,
                    fromIdx,
                    toIdx,
                    progress,
                    padX,
                    out,
                )
            } catch (_: UnsatisfiedLinkError) {
                nativeUnavailable = true
            }
        }
        return computeChipIndicatorFallback(tabXs, tabWidths, fromIdx, toIdx, progress, padX, out)
    }

    @JvmStatic
    fun blurArgbRegion(
        pixels: IntArray,
        width: Int,
        height: Int,
        rx: Int,
        ry: Int,
        rw: Int,
        rh: Int,
        radius: Int,
    ) {
        if (!nativeUnavailable) {
            try {
                nativeBlurArgbRegion(pixels, width, height, rx, ry, rw, rh, radius)
                return
            } catch (_: UnsatisfiedLinkError) {
                nativeUnavailable = true
            }
        }
        blurArgbRegionFallback(pixels, width, height, rx, ry, rw, rh, radius)
    }

    private fun stepSpringFallback(
        state: FloatArray,
        target: Float,
        stiffness: Float,
        dampingRatio: Float,
        dt: Float,
    ): Boolean {
        var value = state[0]
        var velocity = state[1]
        if (!value.isFinite() || !target.isFinite() || !velocity.isFinite()) {
            state[0] = target
            state[1] = 0f
            return true
        }
        if (stiffness <= 0f || dt <= 0f) {
            val settled = abs(target - value) < 0.001f && abs(velocity) < 0.005f
            if (settled) {
                state[0] = target
                state[1] = 0f
            }
            return settled
        }
        val clampedDt = min(dt, 0.05f)
        val damping = 2f * max(dampingRatio, 0.05f) * sqrt(stiffness)
        val steps = max(1, ceil(clampedDt / 0.004f).toInt())
        val subDt = clampedDt / steps
        for (i in 0 until steps) {
            val accel = -stiffness * (value - target) - damping * velocity
            velocity += accel * subDt
            value += velocity * subDt
        }
        val settled = abs(target - value) < 0.001f && abs(velocity) < 0.005f
        if (settled) {
            state[0] = target
            state[1] = 0f
            return true
        }
        state[0] = value
        state[1] = velocity
        return false
    }

    private fun computeToolbarLayoutFallback(
        tabCount: Int,
        activeProgress: Float,
        expandedWidth: Float,
        collapsedWidth: Float,
        gap: Float,
        compact: Boolean,
        out: FloatArray,
    ): Boolean {
        if (tabCount <= 0 || out.size < tabCount * 4 + 3) return false
        val clamped = activeProgress.coerceIn(0f, (tabCount - 1).toFloat())
        var cursorX = 0f
        var pillX = 0f
        var pillW = 0f
        var pillRadiusFactor = if (compact) 0.30f else 0.50f
        for (i in 0 until tabCount) {
            val dist = min(1f, abs(clamped - i.toFloat()))
            val w = 1f - dist
            val weight = w * w * (3f - 2f * w)
            val itemW = if (compact) collapsedWidth else collapsedWidth + (expandedWidth - collapsedWidth) * weight
            val cornerFactor = if (compact) 0.50f - 0.20f * weight else 0.50f
            val labelAlpha = if (compact) 0f else weight
            val base = i * 4
            out[base] = cursorX
            out[base + 1] = itemW
            out[base + 2] = cornerFactor
            out[base + 3] = labelAlpha
            pillX += cursorX * weight
            pillW += itemW * weight
            if (compact) {
                pillRadiusFactor = 0.30f + 0.20f * min(0.5f, 1f - weight)
            }
            cursorX += itemW + gap
        }
        val tail = tabCount * 4
        out[tail] = pillX
        out[tail + 1] = max(pillW, collapsedWidth)
        out[tail + 2] = pillRadiusFactor
        return true
    }

    private fun computeChipIndicatorFallback(
        tabXs: FloatArray,
        tabWidths: FloatArray,
        fromIdx: Int,
        toIdx: Int,
        progress: Float,
        padX: Float,
        out: FloatArray,
    ): Boolean {
        val len = min(tabXs.size, tabWidths.size)
        if (len == 0 || fromIdx < 0 || toIdx < 0 || fromIdx >= len || toIdx >= len || out.size < 2) {
            return false
        }
        val x0 = tabXs[fromIdx] - padX
        val w0 = tabWidths[fromIdx] + padX * 2f
        val x1 = tabXs[toIdx] - padX
        val w1 = tabWidths[toIdx] + padX * 2f
        val baseX = x0 + (x1 - x0) * progress
        val baseW = w0 + (w1 - w0) * progress
        val clampedT = progress.coerceIn(0f, 1f)
        val midBell = 4f * clampedT * (1f - clampedT)
        val stretch = if (fromIdx != toIdx) min(14f, abs(x1 - x0) * 0.10f) * midBell else 0f
        out[0] = baseX - stretch * 0.5f
        out[1] = max(1f, baseW + stretch)
        return true
    }

    private fun blurArgbRegionFallback(
        pixels: IntArray,
        width: Int,
        height: Int,
        rx: Int,
        ry: Int,
        rw: Int,
        rh: Int,
        radius: Int,
    ) {
        if (width <= 0 || height <= 0 || radius <= 0 || pixels.size < width * height) return
        val x0 = rx.coerceIn(0, width)
        val y0 = ry.coerceIn(0, height)
        val x1 = (rx + rw).coerceIn(0, width)
        val y1 = (ry + rh).coerceIn(0, height)
        if (x1 <= x0 || y1 <= y0) return
        val regionW = x1 - x0
        val regionH = y1 - y0
        val r = radius.coerceIn(1, max(regionW, regionH))
        val temp = IntArray(regionW * regionH)
        for (pass in 0 until 3) {
            for (row in 0 until regionH) {
                val rowOff = (y0 + row) * width
                val outOff = row * regionW
                var sa = 0; var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                val initEnd = min(r + 1, regionW)
                for (dx in 0 until initEnd) {
                    val p = pixels[rowOff + x0 + dx]
                    sa += (p ushr 24) and 0xff; sr += (p ushr 16) and 0xff; sg += (p ushr 8) and 0xff; sb += p and 0xff
                    cnt++
                }
                for (col in 0 until regionW) {
                    temp[outOff + col] = ((sa / cnt) shl 24) or ((sr / cnt) shl 16) or ((sg / cnt) shl 8) or (sb / cnt)
                    val addCol = col + r + 1
                    if (addCol < regionW) {
                        val p = pixels[rowOff + x0 + addCol]
                        sa += (p ushr 24) and 0xff; sr += (p ushr 16) and 0xff; sg += (p ushr 8) and 0xff; sb += p and 0xff
                        cnt++
                    }
                    if (col >= r) {
                        val p = pixels[rowOff + x0 + col - r]
                        sa -= (p ushr 24) and 0xff; sr -= (p ushr 16) and 0xff; sg -= (p ushr 8) and 0xff; sb -= p and 0xff
                        cnt--
                    }
                }
            }
            for (col in 0 until regionW) {
                val px = x0 + col
                var sa = 0; var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                val initEnd = min(r + 1, regionH)
                for (dy in 0 until initEnd) {
                    val p = temp[dy * regionW + col]
                    sa += (p ushr 24) and 0xff; sr += (p ushr 16) and 0xff; sg += (p ushr 8) and 0xff; sb += p and 0xff
                    cnt++
                }
                for (row in 0 until regionH) {
                    pixels[(y0 + row) * width + px] = ((sa / cnt) shl 24) or ((sr / cnt) shl 16) or ((sg / cnt) shl 8) or (sb / cnt)
                    val addRow = row + r + 1
                    if (addRow < regionH) {
                        val p = temp[addRow * regionW + col]
                        sa += (p ushr 24) and 0xff; sr += (p ushr 16) and 0xff; sg += (p ushr 8) and 0xff; sb += p and 0xff
                        cnt++
                    }
                    if (row >= r) {
                        val p = temp[(row - r) * regionW + col]
                        sa -= (p ushr 24) and 0xff; sr -= (p ushr 16) and 0xff; sg -= (p ushr 8) and 0xff; sb -= p and 0xff
                        cnt--
                    }
                }
            }
        }
    }
}
