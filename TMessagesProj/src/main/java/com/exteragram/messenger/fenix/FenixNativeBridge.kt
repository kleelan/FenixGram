/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * JNI bridge to the Rust `tmessages-jni` MD3 Expressive motion, ARGB blur, and
 * Monochrome WCAG contrast/palette routines, with low-allocation Kotlin fallbacks
 * if the native library is unavailable.
 */
object FenixNativeBridge {

    const val SPRING_EXPRESSIVE_STIFFNESS = 380f
    const val SPRING_EXPRESSIVE_DAMPING = 0.72f
    const val SPRING_FAST_STIFFNESS = 800f
    const val SPRING_FAST_DAMPING = 0.65f
    const val SPRING_EFFECTS_STIFFNESS = 1600f
    const val SPRING_EFFECTS_DAMPING = 1.0f

    const val PALETTE_SIZE = 9

    @Volatile
    private var nativeState = 0 // 0 = unknown, 1 = loaded, -1 = unavailable

    private fun ensureLoaded(): Boolean {
        val state = nativeState
        if (state != 0) return state > 0
        synchronized(this) {
            if (nativeState != 0) return nativeState > 0
            return try {
                System.loadLibrary("tmessages.49")
                nativeState = 1
                true
            } catch (_: UnsatisfiedLinkError) {
                nativeState = -1
                false
            }
        }
    }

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
    private external fun nativeEnsureContrast(
        rgbCandidate: Int,
        alpha: Int,
        s0: Int,
        s1: Int,
        s2: Int,
        s3: Int,
        stopCount: Int,
        minContrastMilli: Int,
    ): Int

    @JvmStatic
    private external fun nativeBuildCustomPalette(
        customColor: Int,
        isDark: Boolean,
        out: IntArray,
    ): Boolean

    @JvmStatic
    private external fun nativeBuildAdaptivePalette(
        appBg: Int,
        out: IntArray,
    ): Boolean

    @JvmStatic
    fun stepSpring(
        stateInOut: FloatArray,
        target: Float,
        stiffness: Float,
        dampingRatio: Float,
        dt: Float,
    ): Boolean {
        if (ensureLoaded()) {
            try {
                return nativeStepSpring(stateInOut, target, stiffness, dampingRatio, dt)
            } catch (_: UnsatisfiedLinkError) {
                nativeState = -1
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
        if (ensureLoaded()) {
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
                nativeState = -1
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
        if (ensureLoaded()) {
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
                nativeState = -1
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
        if (ensureLoaded()) {
            try {
                nativeBlurArgbRegion(pixels, width, height, rx, ry, rw, rh, radius)
                return
            } catch (_: UnsatisfiedLinkError) {
                nativeState = -1
            }
        }
        blurArgbRegionFallback(pixels, width, height, rx, ry, rw, rh, radius)
    }

    /**
     * Zero-allocation WCAG contrast solver taking up to 4 background stops in registers.
     */
    @JvmStatic
    fun ensureContrast(
        rgbCandidate: Int,
        alpha: Int,
        s0: Int,
        s1: Int,
        s2: Int,
        s3: Int,
        stopCount: Int,
        minContrastMilli: Int,
    ): Int {
        if (ensureLoaded()) {
            try {
                return nativeEnsureContrast(
                    rgbCandidate,
                    alpha,
                    s0,
                    s1,
                    s2,
                    s3,
                    stopCount,
                    minContrastMilli,
                )
            } catch (_: UnsatisfiedLinkError) {
                nativeState = -1
            }
        }
        return ensureContrastFallback(
            rgbCandidate,
            alpha,
            s0,
            s1,
            s2,
            s3,
            stopCount,
            minContrastMilli / 1000.0,
        )
    }

    @JvmStatic
    fun buildCustomPalette(customColor: Int, isDark: Boolean, out: IntArray): Boolean {
        if (out.size < PALETTE_SIZE) return false
        if (ensureLoaded()) {
            try {
                return nativeBuildCustomPalette(customColor, isDark, out)
            } catch (_: UnsatisfiedLinkError) {
                nativeState = -1
            }
        }
        buildCustomPaletteFallback(customColor, isDark, out)
        return true
    }

    @JvmStatic
    fun buildAdaptivePalette(appBg: Int, out: IntArray): Boolean {
        if (out.size < PALETTE_SIZE) return false
        if (ensureLoaded()) {
            try {
                return nativeBuildAdaptivePalette(appBg, out)
            } catch (_: UnsatisfiedLinkError) {
                nativeState = -1
            }
        }
        buildAdaptivePaletteFallback(appBg, out)
        return true
    }

    // -----------------------------------------------------------------------
    // Kotlin fallbacks (used only if native library is unavailable)
    // -----------------------------------------------------------------------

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
        val line = IntArray(max(regionW, regionH))
        for (pass in 0 until 3) {
            for (row in 0 until regionH) {
                val rowOff = (y0 + row) * width + x0
                System.arraycopy(pixels, rowOff, line, 0, regionW)
                var sa = 0; var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                val initEnd = min(r + 1, regionW)
                for (dx in 0 until initEnd) {
                    val p = line[dx]
                    sa += (p ushr 24) and 0xff; sr += (p ushr 16) and 0xff; sg += (p ushr 8) and 0xff; sb += p and 0xff
                    cnt++
                }
                for (col in 0 until regionW) {
                    pixels[rowOff + col] = ((sa / cnt) shl 24) or ((sr / cnt) shl 16) or ((sg / cnt) shl 8) or (sb / cnt)
                    val addCol = col + r + 1
                    if (addCol < regionW) {
                        val p = line[addCol]
                        sa += (p ushr 24) and 0xff; sr += (p ushr 16) and 0xff; sg += (p ushr 8) and 0xff; sb += p and 0xff
                        cnt++
                    }
                    if (col >= r) {
                        val p = line[col - r]
                        sa -= (p ushr 24) and 0xff; sr -= (p ushr 16) and 0xff; sg -= (p ushr 8) and 0xff; sb -= p and 0xff
                        cnt--
                    }
                }
            }
            for (col in 0 until regionW) {
                val px = x0 + col
                for (row in 0 until regionH) {
                    line[row] = pixels[(y0 + row) * width + px]
                }
                var sa = 0; var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                val initEnd = min(r + 1, regionH)
                for (dy in 0 until initEnd) {
                    val p = line[dy]
                    sa += (p ushr 24) and 0xff; sr += (p ushr 16) and 0xff; sg += (p ushr 8) and 0xff; sb += p and 0xff
                    cnt++
                }
                for (row in 0 until regionH) {
                    pixels[(y0 + row) * width + px] = ((sa / cnt) shl 24) or ((sr / cnt) shl 16) or ((sg / cnt) shl 8) or (sb / cnt)
                    val addRow = row + r + 1
                    if (addRow < regionH) {
                        val p = line[addRow]
                        sa += (p ushr 24) and 0xff; sr += (p ushr 16) and 0xff; sg += (p ushr 8) and 0xff; sb += p and 0xff
                        cnt++
                    }
                    if (row >= r) {
                        val p = line[row - r]
                        sa -= (p ushr 24) and 0xff; sr -= (p ushr 16) and 0xff; sg -= (p ushr 8) and 0xff; sb -= p and 0xff
                        cnt--
                    }
                }
            }
        }
    }

    private fun adaptLightnessFallback(baseColor: Int, minL: Float, maxL: Float, hsl: FloatArray): Int {
        ColorUtils.colorToHSL(ColorUtils.setAlphaComponent(baseColor, 255), hsl)
        hsl[2] = hsl[2].coerceIn(minL, maxL)
        return ColorUtils.HSLToColor(hsl)
    }

    private fun buildCustomPaletteFallback(customColor: Int, isDark: Boolean, out: IntArray) {
        val base = ColorUtils.setAlphaComponent(customColor, 255)
        val hsl = FloatArray(3)
        out[0] = base
        if (isDark) {
            out[1] = adaptLightnessFallback(base, 0.64f, 0.88f, hsl)
            out[2] = adaptLightnessFallback(base, 0.36f, 0.78f, hsl)
            out[3] = adaptLightnessFallback(base, 0.56f, 0.76f, hsl)
            out[4] = adaptLightnessFallback(base, 0.20f, 0.34f, hsl)
            out[5] = adaptLightnessFallback(base, 0.12f, 0.24f, hsl)
            out[6] = adaptLightnessFallback(base, 0.52f, 0.84f, hsl)
            out[7] = adaptLightnessFallback(base, 0.62f, 0.86f, hsl)
            out[8] = adaptLightnessFallback(base, 0.44f, 0.68f, hsl)
        } else {
            out[1] = adaptLightnessFallback(base, 0.25f, 0.48f, hsl)
            out[2] = adaptLightnessFallback(base, 0.28f, 0.54f, hsl)
            out[3] = adaptLightnessFallback(base, 0.34f, 0.54f, hsl)
            out[4] = adaptLightnessFallback(base, 0.48f, 0.64f, hsl)
            out[5] = adaptLightnessFallback(base, 0.38f, 0.54f, hsl)
            out[6] = adaptLightnessFallback(base, 0.26f, 0.56f, hsl)
            out[7] = adaptLightnessFallback(base, 0.32f, 0.56f, hsl)
            out[8] = adaptLightnessFallback(base, 0.22f, 0.44f, hsl)
        }
    }

    private fun buildAdaptivePaletteFallback(appBg: Int, out: IntArray) {
        val bg = ColorUtils.setAlphaComponent(appBg, 255)
        val darkSurface = ColorUtils.calculateLuminance(bg) < 0.42
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(bg, hsl)
        hsl[1] = hsl[1].coerceAtMost(0.12f)
        fun tone(l: Float): Int {
            hsl[2] = l.coerceIn(0f, 1f)
            return ColorUtils.HSLToColor(hsl)
        }
        if (darkSurface) {
            out[0] = tone(0.76f); out[1] = tone(0.84f); out[2] = tone(0.66f)
            out[3] = tone(0.64f); out[4] = tone(0.26f); out[5] = tone(0.18f)
            out[6] = tone(0.78f); out[7] = tone(0.84f); out[8] = tone(0.62f)
        } else {
            out[0] = tone(0.38f); out[1] = tone(0.24f); out[2] = tone(0.32f)
            out[3] = tone(0.42f); out[4] = tone(0.46f); out[5] = tone(0.36f)
            out[6] = tone(0.28f); out[7] = tone(0.34f); out[8] = tone(0.22f)
        }
    }

    private fun ensureContrastFallback(
        rgbCandidate: Int,
        alpha: Int,
        s0: Int,
        s1: Int,
        s2: Int,
        s3: Int,
        stopCount: Int,
        minContrast: Double,
    ): Int {
        val n = stopCount.coerceIn(0, 4)
        val clampedAlpha = alpha.coerceIn(1, 255)
        if (n == 0) return ColorUtils.setAlphaComponent(rgbCandidate, clampedAlpha)
        fun stopAt(i: Int): Int = when (i) {
            0 -> s0; 1 -> s1; 2 -> s2; else -> s3
        }
        fun minC(rgb: Int, a: Int): Double {
            val fg = ColorUtils.setAlphaComponent(rgb, a)
            var minVal = Double.MAX_VALUE
            for (i in 0 until n) {
                val bg = stopAt(i)
                val comp = if (a >= 255) fg else ColorUtils.compositeColors(fg, bg)
                val c = ColorUtils.calculateContrast(comp, bg)
                if (c < minVal) minVal = c
            }
            return minVal
        }
        if (minC(rgbCandidate, clampedAlpha) >= minContrast) {
            return ColorUtils.setAlphaComponent(rgbCandidate, clampedAlpha)
        }
        var lumSum = 0.0
        for (i in 0 until n) lumSum += ColorUtils.calculateLuminance(stopAt(i))
        val lighten = (lumSum / n) < 0.42
        val hsl = FloatArray(3)
        val tmp = FloatArray(3)
        ColorUtils.colorToHSL(ColorUtils.setAlphaComponent(rgbCandidate, 255), hsl)
        if ((lighten && hsl[2] > 0.88f) || (!lighten && hsl[2] < 0.12f)) {
            hsl[1] = hsl[1].coerceAtMost(0.25f)
        }
        val startL = hsl[2]
        val extremeL = if (lighten) 0.97f else 0.06f
        fun colorAt(l: Float): Int {
            tmp[0] = hsl[0]
            tmp[1] = if ((lighten && l > 0.88f) || (!lighten && l < 0.12f)) hsl[1].coerceAtMost(0.25f) else hsl[1]
            tmp[2] = l.coerceIn(0f, 1f)
            return ColorUtils.HSLToColor(tmp)
        }
        fun solve(a: Int): Int? {
            if (minC(colorAt(startL), a) >= minContrast) return colorAt(startL)
            if (minC(colorAt(extremeL), a) < minContrast) return null
            var lo = if (lighten) startL else extremeL
            var hi = if (lighten) extremeL else startL
            for (i in 0 until 12) {
                val mid = (lo + hi) * 0.5f
                val ok = minC(colorAt(mid), a) >= minContrast
                if (lighten) {
                    if (ok) hi = mid else lo = mid
                } else {
                    if (ok) lo = mid else hi = mid
                }
            }
            return colorAt(if (lighten) hi else lo)
        }
        solve(clampedAlpha)?.let { return ColorUtils.setAlphaComponent(it, clampedAlpha) }
        val ext = colorAt(extremeL)
        if (clampedAlpha < 255 && minC(ext, 255) >= minContrast) {
            var loA = clampedAlpha; var hiA = 255
            while (loA < hiA) {
                val midA = (loA + hiA) ushr 1
                if (minC(ext, midA) >= minContrast) hiA = midA else loA = midA + 1
            }
            return ColorUtils.setAlphaComponent(solve(hiA) ?: ext, hiA)
        }
        val fallbackAlpha = clampedAlpha.coerceAtLeast(235)
        val lightExt = colorAt(0.96f)
        val darkExt = colorAt(0.08f)
        val best = if (minC(lightExt, fallbackAlpha) >= minC(darkExt, fallbackAlpha)) lightExt else darkExt
        return ColorUtils.setAlphaComponent(best, fallbackAlpha)
    }
}
