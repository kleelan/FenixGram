/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.preferences.fenix.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextPaint
import android.view.Choreographer
import android.view.View
import androidx.core.graphics.ColorUtils
import com.exteragram.messenger.fenix.FenixConfig
import com.exteragram.messenger.fenix.FenixNativeBridge
import com.exteragram.messenger.preferences.components.CustomPreferenceCell
import com.exteragram.messenger.preferences.components.PreviewBackgroundDrawable
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Single animated preview for bottom navigation bar modes:
 * - Standard Telegram bar (when both MD3 bars are off)
 * - MD3 Expressive bar (when MD3 Expressive Bottom Toolbar is on)
 * - Mini Bar (when Compact MD3 Toolbar is on)
 */
class Md3UnifiedToolbarPreviewCell(context: Context) : View(context), CustomPreferenceCell, Choreographer.FrameCallback {

    private enum class BarMode {
        STANDARD,
        MD3_EXPRESSIVE,
        MINI_BAR
    }

    private val cardDrawable = PreviewBackgroundDrawable(14f)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fabPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val avatarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = AndroidUtilities.bold()
        textSize = dp(12.5f).toFloat()
    }
    private val standardLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = AndroidUtilities.bold()
        textSize = dp(10.5f).toFloat()
    }

    private val cardRect = Rect()
    private val barRect = RectF()
    private val pillRect = RectF()
    private val fabRect = RectF()
    private val iconPath = Path()

    private val springState = floatArrayOf(0f, 0f)
    private val fabScaleState = floatArrayOf(1f, 0f)
    private val layoutOut = FloatArray(4 * 4 + 3)

    private var targetTab = 0
    private var lastFrameMs = 0L
    private var nextSwitchMs = 0L
    private var active = false
    private var running = false
    private var lastMode: BarMode = currentMode()

    private val expressiveLabels by lazy {
        arrayOf(
            LocaleController.getString(R.string.FilterChats),
            LocaleController.getString(R.string.Settings),
            LocaleController.getString(R.string.MainTabsProfile)
        )
    }

    private val standardLabels by lazy {
        arrayOf(
            LocaleController.getString(R.string.FilterChats),
            LocaleController.getString(R.string.Contacts),
            LocaleController.getString(R.string.Settings),
            LocaleController.getString(R.string.MainTabsProfile)
        )
    }

    init {
        setWillNotDraw(false)
    }

    private fun currentMode(): BarMode = when {
        FenixConfig.md3CompactToolbar -> BarMode.MINI_BAR
        FenixConfig.md3ExpressiveToolbar -> BarMode.MD3_EXPRESSIVE
        else -> BarMode.STANDARD
    }

    fun syncMode() {
        val mode = currentMode()
        if (mode != lastMode) {
            lastMode = mode
            targetTab = 0
            springState[0] = 0f
            springState[1] = 0f
            fabScaleState[0] = 1f
            fabScaleState[1] = 0f
        }
        invalidate()
    }

    fun setAnimationsActive(enabled: Boolean) {
        if (active == enabled) return
        active = enabled
        updateRunningState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        active = true
        updateRunningState()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        active = false
        updateRunningState()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateRunningState()
    }

    private fun updateRunningState() {
        val shouldRun = active && isAttachedToWindow && visibility == VISIBLE
        if (shouldRun == running) return
        running = shouldRun
        if (running) {
            val now = SystemClock.uptimeMillis()
            lastFrameMs = now
            nextSwitchMs = now + 1300L
            Choreographer.getInstance().postFrameCallback(this)
        } else {
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(1L, 50L)) / 1000f
        lastFrameMs = now

        val mode = currentMode()
        val tabCount = if (mode == BarMode.MD3_EXPRESSIVE) 3 else 4
        if (now >= nextSwitchMs) {
            targetTab = (targetTab + 1) % tabCount
            if (mode == BarMode.MD3_EXPRESSIVE) {
                fabScaleState[1] = if (targetTab == 0) 1.8f else -1.6f
            }
            nextSwitchMs = now + 1450L
        }

        FenixNativeBridge.stepSpring(
            springState,
            targetTab.coerceIn(0, tabCount - 1).toFloat(),
            FenixNativeBridge.SPRING_EXPRESSIVE_STIFFNESS,
            FenixNativeBridge.SPRING_EXPRESSIVE_DAMPING,
            dt
        )
        if (mode == BarMode.MD3_EXPRESSIVE) {
            FenixNativeBridge.stepSpring(
                fabScaleState,
                if (targetTab == 0) 1f else 0.90f,
                FenixNativeBridge.SPRING_FAST_STIFFNESS,
                FenixNativeBridge.SPRING_FAST_DAMPING,
                dt
            )
        }

        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(dp(116f), MeasureSpec.EXACTLY)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padH = dp(16f)
        val padV = dp(10f)
        cardRect.set(padH, padV, measuredWidth - padH, measuredHeight - padV)
        cardDrawable.bounds = cardRect
        cardDrawable.draw(canvas)

        when (currentMode()) {
            BarMode.STANDARD -> drawStandardTelegramBar(canvas)
            BarMode.MD3_EXPRESSIVE -> drawMd3ExpressiveBar(canvas)
            BarMode.MINI_BAR -> drawMiniBar(canvas)
        }

        canvas.drawLine(0f, measuredHeight - 1f, measuredWidth.toFloat(), measuredHeight - 1f, Theme.dividerPaint)
    }

    private fun drawStandardTelegramBar(canvas: Canvas) {
        val dark = Theme.isCurrentThemeDark()
        val bg = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhite), 255)
        val onBg = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), 255)
        val accent = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_featuredStickers_addButton), 255)

        val barW = min(dp(292f).toFloat(), cardRect.width() - dp(24f).toFloat())
        val barH = dp(58f).toFloat()
        val startX = cardRect.centerX() - barW / 2f
        val cy = cardRect.centerY().toFloat()

        barPaint.color = if (dark) ColorUtils.blendARGB(bg, onBg, 0.07f) else bg
        barStrokePaint.color = Theme.multAlpha(onBg, if (dark) 0.10f else 0.08f)
        barRect.set(startX, cy - barH / 2f, startX + barW, cy + barH / 2f)
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, barPaint)
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, barStrokePaint)

        val innerPad = dp(5f).toFloat()
        val tabW = (barW - innerPad * 2f) / 4f
        val activePos = springState[0].coerceIn(0f, 3f)
        val pillX = startX + innerPad + activePos * tabW
        val pillH = barH - innerPad * 2f

        pillPaint.color = ColorUtils.setAlphaComponent(accent, if (dark) 34 else 28)
        pillRect.set(pillX, cy - pillH / 2f, pillX + tabW, cy + pillH / 2f)
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillPaint)

        val inactive = ColorUtils.setAlphaComponent(onBg, if (dark) 160 else 148)
        val active = accent
        strokePaint.strokeWidth = dp(1.75f).toFloat()

        for (i in 0 until 4) {
            val weight = (1f - kotlin.math.abs(activePos - i)).coerceIn(0f, 1f)
            val color = ColorUtils.blendARGB(inactive, active, weight)
            strokePaint.color = color
            val cx = startX + innerPad + tabW * (i + 0.5f)
            val iconCy = cy - dp(8f)
            when (i) {
                0 -> drawMessagesVector(canvas, cx, iconCy, dp(8.5f).toFloat())
                1 -> drawUserCircleVector(canvas, cx, iconCy, dp(8.8f).toFloat())
                2 -> drawGearVector(canvas, cx, iconCy, dp(8.2f).toFloat())
                3 -> {
                    avatarPaint.color = ColorUtils.blendARGB(inactive, accent, weight * 0.85f)
                    canvas.drawCircle(cx, iconCy, dp(8.5f).toFloat(), avatarPaint)
                }
            }
            standardLabelPaint.color = color
            val label = standardLabels[i]
            val lw = standardLabelPaint.measureText(label)
            val fm = standardLabelPaint.fontMetrics
            val textY = cy + dp(13f) - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, cx - lw / 2f, textY, standardLabelPaint)
        }
    }

    private fun drawMd3ExpressiveBar(canvas: Canvas) {
        val dark = Theme.isCurrentThemeDark()
        val bg = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhite), 255)
        val onBg = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), 255)
        val accent = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_featuredStickers_addButton), 255)
        val fabBase = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_chats_actionBackground), 255)

        val barH = dp(52f).toFloat()
        val fabSize = dp(52f).toFloat()
        val gapBetween = dp(8f).toFloat()
        val expandedW = dp(104f).toFloat()
        val collapsedW = dp(44f).toFloat()
        val tabGap = dp(4f).toFloat()
        val innerPad = dp(5f).toFloat()

        FenixNativeBridge.computeToolbarLayout(3, springState[0], expandedW, collapsedW, tabGap, false, layoutOut)

        val tabsTotalW = layoutOut[8] + layoutOut[9] + innerPad * 2f
        val groupW = tabsTotalW + gapBetween + fabSize
        val startX = cardRect.centerX() - groupW / 2f
        val cy = cardRect.centerY().toFloat()

        val baseSurface = if (dark) ColorUtils.blendARGB(bg, onBg, 0.06f) else bg
        barPaint.color = ColorUtils.blendARGB(baseSurface, accent, 0.06f)
        barStrokePaint.color = Theme.multAlpha(onBg, if (dark) 0.10f else 0.08f)
        barRect.set(startX, cy - barH / 2f, startX + tabsTotalW, cy + barH / 2f)
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, barPaint)
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, barStrokePaint)

        val pillX = startX + innerPad + layoutOut[12]
        val pillW = layoutOut[13]
        val pillH = barH - innerPad * 2f
        pillPaint.color = if (dark) {
            ColorUtils.blendARGB(ColorUtils.blendARGB(bg, onBg, 0.16f), accent, 0.22f)
        } else {
            ColorUtils.blendARGB(bg, accent, 0.18f)
        }
        pillRect.set(pillX, cy - pillH / 2f, pillX + pillW, cy + pillH / 2f)
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillPaint)

        strokePaint.strokeWidth = dp(1.75f).toFloat()
        val inactiveColor = ColorUtils.setAlphaComponent(onBg, if (dark) 168 else 156)
        val activeColor = onBg
        for (i in 0 until 3) {
            val base = i * 4
            val tx = startX + innerPad + layoutOut[base]
            val tw = layoutOut[base + 1]
            val labelAlpha = layoutOut[base + 3].coerceIn(0f, 1f)
            val iconColor = ColorUtils.blendARGB(inactiveColor, activeColor, labelAlpha)
            strokePaint.color = iconColor

            val iconSize = dp(18f).toFloat()
            val labelText = expressiveLabels[i]
            val labelW = if (labelAlpha > 0.05f) labelPaint.measureText(labelText) else 0f
            val contentGap = if (labelAlpha > 0.05f) dp(6f) * labelAlpha else 0f
            val totalContentW = iconSize + contentGap + labelW * labelAlpha
            val iconCx = tx + (tw - totalContentW) / 2f + iconSize / 2f

            drawExpressiveTabIcon(canvas, i, iconCx, cy, iconSize * 0.45f)

            if (labelAlpha > 0.05f) {
                labelPaint.color = ColorUtils.setAlphaComponent(activeColor, (labelAlpha * 255).roundToInt())
                val fm = labelPaint.fontMetrics
                val textY = cy - (fm.ascent + fm.descent) / 2f
                canvas.drawText(labelText, iconCx + iconSize / 2f + contentGap, textY, labelPaint)
            }
        }

        val fabCx = barRect.right + gapBetween + fabSize / 2f
        val scale = fabScaleState[0].coerceIn(0.82f, 1.12f)
        val scaledHalf = (fabSize * scale) / 2f
        fabPaint.color = fabBase
        fabRect.set(fabCx - scaledHalf, cy - scaledHalf, fabCx + scaledHalf, cy + scaledHalf)
        canvas.drawRoundRect(fabRect, scaledHalf, scaledHalf, fabPaint)

        strokePaint.color = if (ColorUtils.calculateLuminance(fabBase) > 0.45) 0xFF1A1A1D.toInt() else 0xFFFFFFFF.toInt()
        drawComposeVectorIcon(canvas, fabCx, cy, dp(9f) * scale)
    }

    private fun drawMiniBar(canvas: Canvas) {
        val dark = Theme.isCurrentThemeDark()
        val bg = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhite), 255)
        val onBg = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), 255)
        val accent = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_featuredStickers_addButton), 255)
        val fabBase = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_chats_actionBackground), 255)

        val baseSurface = if (dark) ColorUtils.blendARGB(bg, onBg, 0.08f) else bg
        val barContainerColor = ColorUtils.blendARGB(baseSurface, accent, 0.12f)
        val toggleContainerColor = if (dark) {
            ColorUtils.blendARGB(ColorUtils.blendARGB(bg, onBg, 0.16f), accent, 0.22f)
        } else {
            ColorUtils.blendARGB(bg, accent, 0.24f)
        }
        var fabContainerColor = fabBase
        if (ColorUtils.calculateContrast(fabContainerColor, barContainerColor) < 1.35) {
            fabContainerColor = ColorUtils.blendARGB(fabBase, onBg, 0.22f)
        }

        val barW = dp(188f).toFloat()
        val barH = dp(64f).toFloat()
        val fabSize = dp(56f).toFloat()
        val gapBetween = dp(8f).toFloat()
        val btnSize = dp(40f).toFloat()
        val btnGap = dp(4f).toFloat()
        val innerPad = dp(8f).toFloat()

        FenixNativeBridge.computeToolbarLayout(4, springState[0], btnSize, btnSize, btnGap, true, layoutOut)

        val totalW = barW + gapBetween + fabSize
        val startX = cardRect.centerX() - totalW / 2f
        val cy = cardRect.centerY().toFloat()

        barPaint.color = barContainerColor
        barStrokePaint.color = Theme.multAlpha(onBg, if (dark) 0.10f else 0.08f)
        barRect.set(startX, cy - barH / 2f, startX + barW, cy + barH / 2f)
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, barPaint)
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, barStrokePaint)

        val pillX = startX + innerPad + layoutOut[16]
        val pillRadius = btnSize * layoutOut[18]
        pillPaint.color = toggleContainerColor
        pillRect.set(pillX, cy - btnSize / 2f, pillX + btnSize, cy + btnSize / 2f)
        canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillPaint)

        strokePaint.strokeWidth = dp(1.8f).toFloat()
        val inactiveColor = ColorUtils.setAlphaComponent(onBg, if (dark) 168 else 156)
        for (i in 0 until 4) {
            val bx = startX + innerPad + layoutOut[i * 4]
            val bcx = bx + btnSize / 2f
            val weight = (1f - kotlin.math.abs(springState[0] - i)).coerceIn(0f, 1f)
            strokePaint.color = ColorUtils.blendARGB(inactiveColor, onBg, weight)
            when (i) {
                0 -> drawMessagesVector(canvas, bcx, cy, dp(9f).toFloat())
                1 -> drawUserCircleVector(canvas, bcx, cy, dp(10f).toFloat())
                2 -> drawGearVector(canvas, bcx, cy, dp(9.5f).toFloat())
                3 -> {
                    avatarPaint.color = ColorUtils.blendARGB(accent, onBg, 0.22f)
                    canvas.drawCircle(bcx, cy, dp(11f).toFloat(), avatarPaint)
                }
            }
        }

        val fabLeft = barRect.right + gapBetween
        fabPaint.color = fabContainerColor
        fabRect.set(fabLeft, cy - fabSize / 2f, fabLeft + fabSize, cy + fabSize / 2f)
        val fabRadius = dp(16f).toFloat()
        canvas.drawRoundRect(fabRect, fabRadius, fabRadius, fabPaint)

        strokePaint.color = if (ColorUtils.calculateLuminance(fabContainerColor) > 0.45) 0xFF1A1A1D.toInt() else 0xFFFFFFFF.toInt()
        drawComposeVectorIcon(canvas, fabRect.centerX(), cy, dp(9.5f).toFloat())
    }

    private fun drawExpressiveTabIcon(canvas: Canvas, index: Int, cx: Float, cy: Float, r: Float) {
        when (index) {
            0 -> {
                iconPath.reset()
                iconPath.addRoundRect(cx - r, cy - r * 0.75f, cx + r * 0.5f, cy + r * 0.45f, r * 0.35f, r * 0.35f, Path.Direction.CW)
                canvas.drawPath(iconPath, strokePaint)
                canvas.drawLine(cx - r * 0.3f, cy + r * 0.8f, cx + r * 0.9f, cy + r * 0.8f, strokePaint)
            }
            1 -> {
                canvas.drawCircle(cx, cy, r * 0.42f, strokePaint)
                canvas.drawCircle(cx, cy, r * 0.85f, strokePaint)
            }
            else -> {
                canvas.drawCircle(cx, cy - r * 0.35f, r * 0.38f, strokePaint)
                iconPath.reset()
                iconPath.moveTo(cx - r * 0.8f, cy + r * 0.85f)
                iconPath.quadTo(cx, cy + r * 0.1f, cx + r * 0.8f, cy + r * 0.85f)
                canvas.drawPath(iconPath, strokePaint)
            }
        }
    }

    private fun drawMessagesVector(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        iconPath.reset()
        iconPath.addRoundRect(cx - r, cy - r * 0.4f, cx + r * 0.35f, cy + r * 0.65f, r * 0.25f, r * 0.25f, Path.Direction.CW)
        iconPath.addRoundRect(cx - r * 0.3f, cy - r * 0.85f, cx + r, cy + r * 0.15f, r * 0.25f, r * 0.25f, Path.Direction.CW)
        canvas.drawPath(iconPath, strokePaint)
    }

    private fun drawUserCircleVector(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawCircle(cx, cy, r, strokePaint)
        canvas.drawCircle(cx, cy - r * 0.22f, r * 0.32f, strokePaint)
        iconPath.reset()
        iconPath.moveTo(cx - r * 0.56f, cy + r * 0.65f)
        iconPath.quadTo(cx, cy + r * 0.18f, cx + r * 0.56f, cy + r * 0.65f)
        canvas.drawPath(iconPath, strokePaint)
    }

    private fun drawGearVector(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawCircle(cx, cy, r * 0.38f, strokePaint)
        canvas.drawCircle(cx, cy, r * 0.82f, strokePaint)
    }

    private fun drawComposeVectorIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        iconPath.reset()
        iconPath.addRoundRect(cx - r, cy - r * 0.85f, cx + r, cy + r * 0.65f, r * 0.35f, r * 0.35f, Path.Direction.CW)
        canvas.drawPath(iconPath, strokePaint)
        canvas.drawLine(cx - r * 0.38f, cy - r * 0.1f, cx + r * 0.38f, cy - r * 0.1f, strokePaint)
        canvas.drawLine(cx, cy - r * 0.48f, cx, cy + r * 0.28f, strokePaint)
    }

    override fun isSameCell(other: Any?): Boolean = this === other
}
