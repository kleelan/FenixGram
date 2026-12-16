/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.preferences.fenix.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import com.exteragram.messenger.fenix.FenixAvatarShapes
import com.exteragram.messenger.fenix.FenixConfig
import com.exteragram.messenger.preferences.components.CustomPreferenceCell
import com.exteragram.messenger.preferences.components.PreviewBackgroundDrawable
import com.exteragram.messenger.utils.system.VibratorUtils
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ImageReceiver
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AvatarDrawable
import kotlin.math.min

/**
 * Interactive preview and selector for Material 3 Expressive Avatar Shapes.
 */
@SuppressLint("ViewConstructor")
class Md3AvatarShapesPreviewCell(
    context: Context,
    private val onShapeSelected: () -> Unit,
) : View(context), CustomPreferenceCell {

    private val cardDrawable = PreviewBackgroundDrawable(14f)
    private val headerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trayBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val circleBtnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectedSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectedSlotRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f).toFloat()
    }
    private val shapeIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glyphStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(1.6f).toFloat()
    }

    private val cardRect = Rect()
    private val outerPreviewRect = RectF()
    private val headerRect = RectF()
    private val trayRect = RectF()
    private val avatarRect = RectF()
    private val shapeSlotRect = RectF()
    private val tmpRect = RectF()

    private val avatarClipPath = Path()
    private val shapePath = Path()

    private val avatarDrawable = AvatarDrawable().apply {
        setIsProfileAvatar(true)
    }
    private val avatarReceiver = ImageReceiver(this).apply {
        setIsAvatar(true)
        setIsProfileAvatar(true)
        setRoundRadius(dp(44f))
    }

    private val slotCentersX = FloatArray(FenixAvatarShapes.SHAPE_COUNT)
    private var slotCenterY = 0f
    private var slotHitRadius = dp(24f).toFloat()

    init {
        setWillNotDraw(false)
        loadCurrentUserAvatar()
    }

    private fun loadCurrentUserAvatar() {
        val account = UserConfig.selectedAccount
        val user = UserConfig.getInstance(account).getCurrentUser()
        avatarReceiver.setCurrentAccount(account)
        if (user != null) {
            avatarDrawable.setInfo(account, user)
            avatarReceiver.setForUserOrChat(user, avatarDrawable)
        } else {
            avatarDrawable.setInfo(0L, "F", "G")
            avatarReceiver.setImageBitmap(avatarDrawable)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        avatarReceiver.onAttachedToWindow()
        loadCurrentUserAvatar()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        avatarReceiver.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(dp(236f), MeasureSpec.EXACTLY)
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
        val bg = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhite), 255)
        val onBg = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), 255)
        val accent = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_featuredStickers_addButton), 255)

        val innerPad = dp(8f).toFloat()
        outerPreviewRect.set(
            cardRect.left + innerPad,
            cardRect.top + innerPad,
            cardRect.right - innerPad,
            cardRect.bottom - innerPad
        )

        val trayH = dp(52f).toFloat()
        val trayGap = dp(8f).toFloat()
        headerRect.set(
            outerPreviewRect.left,
            outerPreviewRect.top,
            outerPreviewRect.right,
            outerPreviewRect.bottom - trayH - trayGap
        )
        headerBgPaint.color = if (dark) {
            ColorUtils.blendARGB(0xFF0A0A0C.toInt(), bg, 0.25f)
        } else {
            ColorUtils.blendARGB(bg, onBg, 0.05f)
        }
        canvas.drawRoundRect(headerRect, dp(16f).toFloat(), dp(16f).toFloat(), headerBgPaint)

        // Top-left QR circular button and top-right 3-dots circular button
        val btnRadius = dp(16f).toFloat()
        val btnMargin = dp(10f).toFloat()
        circleBtnPaint.color = ColorUtils.setAlphaComponent(onBg, if (dark) 26 else 18)
        glyphPaint.color = onBg
        glyphStrokePaint.color = onBg

        val qrCx = headerRect.left + btnMargin + btnRadius
        val btnCy = headerRect.top + btnMargin + btnRadius
        canvas.drawCircle(qrCx, btnCy, btnRadius, circleBtnPaint)
        drawQrIcon(canvas, qrCx, btnCy, dp(6.5f).toFloat())

        val moreCx = headerRect.right - btnMargin - btnRadius
        canvas.drawCircle(moreCx, btnCy, btnRadius, circleBtnPaint)
        drawMoreDotsIcon(canvas, moreCx, btnCy, dp(3.6f).toFloat())

        // Centered avatar cropped strictly inside its square bounds (no stretching/enlargement)
        val avatarSize = min(dp(86f).toFloat(), headerRect.height() - dp(24f))
        val avCx = headerRect.centerX()
        val avCy = headerRect.centerY()
        avatarRect.set(
            avCx - avatarSize / 2f,
            avCy - avatarSize / 2f,
            avCx + avatarSize / 2f,
            avCy + avatarSize / 2f
        )

        val selected = FenixAvatarShapes.getSelectedShape()
        avatarReceiver.setImageCoords(
            avatarRect.left,
            avatarRect.top,
            avatarRect.width(),
            avatarRect.height()
        )
        avatarReceiver.setRoundRadius((avatarSize / 2f).toInt())

        canvas.save()
        FenixAvatarShapes.fillPath(selected, avatarRect, avatarClipPath)
        canvas.clipPath(avatarClipPath)
        avatarReceiver.draw(canvas)
        canvas.restore()

        // Bottom pill tray with 6 avatar shape options
        trayRect.set(
            outerPreviewRect.left,
            outerPreviewRect.bottom - trayH,
            outerPreviewRect.right,
            outerPreviewRect.bottom
        )
        trayBgPaint.color = if (dark) {
            ColorUtils.blendARGB(bg, onBg, 0.08f)
        } else {
            ColorUtils.blendARGB(bg, onBg, 0.06f)
        }
        canvas.drawRoundRect(trayRect, trayH / 2f, trayH / 2f, trayBgPaint)

        val count = FenixAvatarShapes.SHAPE_COUNT
        val trayPadH = dp(10f).toFloat()
        val usableW = trayRect.width() - trayPadH * 2f
        val step = usableW / count
        val iconSize = min(dp(28f).toFloat(), step * 0.68f)
        val selRadius = min(dp(20f).toFloat(), min(trayH * 0.44f, step * 0.48f))
        slotCenterY = trayRect.centerY()
        slotHitRadius = step * 0.5f

        selectedSlotPaint.color = ColorUtils.setAlphaComponent(accent, if (dark) 44 else 36)
        selectedSlotRingPaint.color = ColorUtils.setAlphaComponent(onBg, if (dark) 64 else 48)
        val normalShapeColor = ColorUtils.blendARGB(onBg, bg, if (dark) 0.22f else 0.30f)

        for (i in 0 until count) {
            val cx = trayRect.left + trayPadH + step * (i + 0.5f)
            slotCentersX[i] = cx
            if (i == selected) {
                canvas.drawCircle(cx, slotCenterY, selRadius, selectedSlotPaint)
                canvas.drawCircle(cx, slotCenterY, selRadius, selectedSlotRingPaint)
            }
            shapeSlotRect.set(
                cx - iconSize / 2f,
                slotCenterY - iconSize / 2f,
                cx + iconSize / 2f,
                slotCenterY + iconSize / 2f
            )
            FenixAvatarShapes.fillPath(i, shapeSlotRect, shapePath)
            shapeIconPaint.color = if (i == selected) onBg else normalShapeColor
            canvas.drawPath(shapePath, shapeIconPaint)
        }

        canvas.drawLine(0f, measuredHeight - 1f, measuredWidth.toFloat(), measuredHeight - 1f, Theme.dividerPaint)
    }

    private fun drawQrIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val box = r * 0.72f
        val gap = r * 0.22f
        val corner = dp(1.2f).toFloat()
        tmpRect.set(cx - gap - box, cy - gap - box, cx - gap, cy - gap)
        canvas.drawRoundRect(tmpRect, corner, corner, glyphStrokePaint)
        tmpRect.set(cx + gap, cy - gap - box, cx + gap + box, cy - gap)
        canvas.drawRoundRect(tmpRect, corner, corner, glyphStrokePaint)
        tmpRect.set(cx - gap - box, cy + gap, cx - gap, cy + gap + box)
        canvas.drawRoundRect(tmpRect, corner, corner, glyphStrokePaint)
        val dotR = dp(1.1f).toFloat()
        canvas.drawCircle(cx + gap + dotR, cy + gap + dotR, dotR, glyphPaint)
        canvas.drawCircle(cx + gap + box - dotR, cy + gap + box - dotR, dotR, glyphPaint)
        canvas.drawCircle(cx + gap + box - dotR, cy + gap + dotR, dotR, glyphPaint)
        canvas.drawCircle(cx + gap + dotR, cy + gap + box - dotR, dotR, glyphPaint)
    }

    private fun drawMoreDotsIcon(canvas: Canvas, cx: Float, cy: Float, spacing: Float) {
        val dotR = dp(1.4f).toFloat()
        canvas.drawCircle(cx, cy - spacing, dotR, glyphPaint)
        canvas.drawCircle(cx, cy, dotR, glyphPaint)
        canvas.drawCircle(cx, cy + spacing, dotR, glyphPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (trayRect.contains(event.x, event.y)) {
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
        } else if (event.action == MotionEvent.ACTION_UP) {
            if (trayRect.contains(event.x, event.y)) {
                var bestIdx = -1
                var bestDist = Float.MAX_VALUE
                for (i in slotCentersX.indices) {
                    val d = kotlin.math.abs(event.x - slotCentersX[i])
                    if (d < bestDist && d <= slotHitRadius) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                if (bestIdx >= 0 && bestIdx != FenixAvatarShapes.getSelectedShape()) {
                    FenixConfig.md3AvatarShapeType = bestIdx
                    performHapticFeedback(
                        VibratorUtils.getType(HapticFeedbackConstants.KEYBOARD_TAP),
                        HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
                    )
                    invalidate()
                    onShapeSelected()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun isSameCell(other: Any?): Boolean = this === other
}
