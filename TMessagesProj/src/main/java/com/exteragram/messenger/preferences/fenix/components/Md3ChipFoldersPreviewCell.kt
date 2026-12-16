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
import com.exteragram.messenger.utils.text.LocaleUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme

/**
 * Animated vector preview for Folder Tabs:
 * - Standard Telegram underline tabs when MD3 Chip Folders is off
 * - MD3 Chip Folders capsule indicator when MD3 Chip Folders is on
 * Clipped and fitted dynamically so labels and chips never overflow container bounds.
 */
class Md3ChipFoldersPreviewCell(context: Context) : View(context), CustomPreferenceCell, Choreographer.FrameCallback {

    private val cardDrawable = PreviewBackgroundDrawable(14f)
    private val headerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(1.8f).toFloat()
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = AndroidUtilities.bold()
        textSize = dp(15f).toFloat()
    }
    private val tabPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = AndroidUtilities.bold()
        textSize = dp(13f).toFloat()
    }

    private val cardRect = Rect()
    private val headerRect = RectF()
    private val chipRect = RectF()
    private val headerClipPath = Path()

    private val tabLabels by lazy {
        arrayOf(
            LocaleController.getString(R.string.FilterAllChats),
            LocaleController.getString(R.string.FenixChipSampleCreated),
            LocaleController.getString(R.string.FenixChipSampleBots),
            LocaleController.getString(R.string.FenixChipSampleHuman),
            LocaleController.getString(R.string.Plugins)
        )
    }

    private val tabXs = FloatArray(5)
    private val tabWidths = FloatArray(5)
    private val chipOut = FloatArray(2)
    private val springState = floatArrayOf(0f, 0f)

    private var fromTab = 0
    private var toTab = 0
    private var visibleCount = 5
    private var lastFrameMs = 0L
    private var nextSwitchMs = 0L
    private var active = false
    private var running = false

    init {
        setWillNotDraw(false)
    }

    fun syncMode() {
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
            nextSwitchMs = now + 1150L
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

        val count = visibleCount.coerceIn(2, tabLabels.size)
        if (now >= nextSwitchMs) {
            fromTab = toTab.coerceIn(0, count - 1)
            toTab = (fromTab + 1) % count
            springState[0] = 0f
            springState[1] = 0f
            nextSwitchMs = now + 1400L
        }

        FenixNativeBridge.stepSpring(
            springState,
            1f,
            FenixNativeBridge.SPRING_EXPRESSIVE_STIFFNESS,
            FenixNativeBridge.SPRING_EXPRESSIVE_DAMPING,
            dt
        )
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(dp(124f), MeasureSpec.EXACTLY)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padH = dp(16f)
        val padV = dp(10f)
        cardRect.set(padH, padV, measuredWidth - padH, measuredHeight - padV)
        cardDrawable.bounds = cardRect
        cardDrawable.draw(canvas)

        val dark = Theme.isCurrentThemeDark()
        val textNormal = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        val mutedCandidate = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
        val textMuted = if (dark && ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(mutedCandidate, 255)) < 0.25) {
            0xFFD8D8DE.toInt()
        } else {
            mutedCandidate
        }
        val accent = Theme.getColor(Theme.key_featuredStickers_addButton)
        val chipMode = FenixConfig.md3ChipFolders
        val chipFill = if (dark) 0xFFE4E4E8.toInt() else accent
        val onChipText = if (ColorUtils.calculateLuminance(chipFill) > 0.42) 0xFF1A1A1D.toInt() else 0xFFFFFFFF.toInt()

        headerRect.set(
            cardRect.left + dp(6f).toFloat(),
            cardRect.top + dp(6f).toFloat(),
            cardRect.right - dp(6f).toFloat(),
            cardRect.bottom - dp(6f).toFloat()
        )
        headerBgPaint.color = ColorUtils.setAlphaComponent(accent, if (dark) 22 else 14)
        val headerRadius = dp(10f).toFloat()
        canvas.drawRoundRect(headerRect, headerRadius, headerRadius, headerBgPaint)

        headerClipPath.rewind()
        headerClipPath.addRoundRect(headerRect, headerRadius, headerRadius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(headerClipPath)

        // Top app bar row: hamburger icon, app title, search icon
        val topY = headerRect.top + dp(24f)
        iconPaint.color = textNormal
        val menuX = headerRect.left + dp(18f)
        for (line in -1..1) {
            val ly = topY + line * dp(4.5f)
            canvas.drawLine(menuX, ly, menuX + dp(15f), ly, iconPaint)
        }

        val appTitle = LocaleUtils.getAppName()
        titlePaint.color = textNormal
        val titleW = titlePaint.measureText(appTitle)
        val titleFm = titlePaint.fontMetrics
        canvas.drawText(appTitle, headerRect.centerX() - titleW / 2f, topY - (titleFm.ascent + titleFm.descent) / 2f, titlePaint)

        val searchCx = headerRect.right - dp(24f)
        canvas.drawCircle(searchCx, topY - dp(1f), dp(5.5f).toFloat(), iconPaint)
        canvas.drawLine(searchCx + dp(4f), topY + dp(3f), searchCx + dp(8f), topY + dp(7f), iconPaint)

        // Fit tabs dynamically within headerRect so they never overflow
        val innerEdgePad = dp(14f).toFloat()
        val availW = (headerRect.width() - innerEdgePad * 2f).coerceAtLeast(dp(80f).toFloat())
        var textSizeDp = 13f
        var count = tabLabels.size
        var spacing = dp(12f).toFloat()
        var totalLabelsW = 0f

        while (true) {
            tabPaint.textSize = dp(textSizeDp).toFloat()
            totalLabelsW = 0f
            for (i in 0 until count) {
                tabWidths[i] = tabPaint.measureText(tabLabels[i])
                totalLabelsW += tabWidths[i]
            }
            val minSpacing = dp(if (chipMode) 12f else 10f).toFloat()
            val neededW = totalLabelsW + minSpacing * (count - 1).coerceAtLeast(0)
            if (neededW <= availW) {
                spacing = ((availW - totalLabelsW) / (count - 1).coerceAtLeast(1)).coerceIn(minSpacing, dp(22f).toFloat())
                break
            }
            if (textSizeDp > 10.5f) {
                textSizeDp -= 0.5f
            } else if (count > 3) {
                count--
            } else {
                spacing = ((availW - totalLabelsW) / (count - 1).coerceAtLeast(1)).coerceAtLeast(dp(6f).toFloat())
                break
            }
        }

        visibleCount = count
        val safeFrom = fromTab.coerceIn(0, count - 1)
        val safeTo = toTab.coerceIn(0, count - 1)

        val totalRowW = totalLabelsW + spacing * (count - 1).coerceAtLeast(0)
        var cursorX = headerRect.left + (headerRect.width() - totalRowW) / 2f
        for (i in 0 until count) {
            tabXs[i] = cursorX
            cursorX += tabWidths[i] + spacing
        }

        val tabsCy = headerRect.bottom - dp(24f)
        val chipPadX = if (chipMode) dp(10f).toFloat() else 0f
        FenixNativeBridge.computeChipIndicator(tabXs, tabWidths, safeFrom, safeTo, springState[0], chipPadX, chipOut)

        val minX = headerRect.left + dp(4f)
        val maxX = headerRect.right - dp(4f)
        val indLeft = chipOut[0].coerceAtLeast(minX)
        val indRight = (chipOut[0] + chipOut[1]).coerceAtMost(maxX)

        if (chipMode) {
            val chipH = dp(32f).toFloat()
            chipPaint.color = chipFill
            chipRect.set(indLeft, tabsCy - chipH / 2f, indRight, tabsCy + chipH / 2f)
            canvas.drawRoundRect(chipRect, chipH / 2f, chipH / 2f, chipPaint)
        } else {
            val lineH = dp(3f).toFloat()
            val lineTop = headerRect.bottom - lineH
            chipPaint.color = accent
            chipRect.set(indLeft, lineTop, indRight, headerRect.bottom)
            canvas.drawRoundRect(chipRect, lineH / 2f, lineH / 2f, chipPaint)
        }

        val tabFm = tabPaint.fontMetrics
        val textBaseY = tabsCy - (tabFm.ascent + tabFm.descent) / 2f
        val progress = springState[0].coerceIn(0f, 1f)
        val activeTextColor = if (chipMode) onChipText else accent
        for (i in 0 until count) {
            val activeWeight = when {
                safeFrom == safeTo && i == safeTo -> 1f
                i == safeTo -> progress
                i == safeFrom -> 1f - progress
                else -> 0f
            }
            tabPaint.color = ColorUtils.blendARGB(textMuted, activeTextColor, activeWeight)
            canvas.drawText(tabLabels[i], tabXs[i], textBaseY, tabPaint)
        }

        canvas.restore()
        canvas.drawLine(0f, measuredHeight - 1f, measuredWidth.toFloat(), measuredHeight - 1f, Theme.dividerPaint)
    }

    override fun isSameCell(other: Any?): Boolean = this === other
}
