package com.silverfs.archive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.View

/** Page key for the three onboarding drawings (spec §12.2 A). */
object OnboardingScenes {
    fun key(page: Int): String = when (page) {
        0 -> "role"
        1 -> "lookup"
        else -> "motion"
    }
}

/** Simple drawn scenes: shrink on the phone, name-then-hash lookup, motion split. */
class OnboardingArt(context: Context, private val page: Int) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    init {
        contentDescription = when (OnboardingScenes.key(page)) {
            "role" -> Copy.t("onboarding.role.title")
            "lookup" -> Copy.t("onboarding.lookup.title")
            else -> Copy.t("onboarding.motion.title")
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onDraw(canvas: Canvas) {
        stroke.strokeWidth = dp(2).toFloat()
        label.textSize = dp(13).toFloat()
        label.color = Ui.TEXT
        when (OnboardingScenes.key(page)) {
            "role" -> drawRole(canvas)
            "lookup" -> drawLookup(canvas)
            else -> drawMotion(canvas)
        }
    }

    private fun drawRole(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        card(c, w * 0.08f, h * 0.12f, w * 0.36f, h * 0.72f)
        block(c, w * 0.14f, h * 0.24f, w * 0.30f, h * 0.52f, Ui.ACCENT)
        caption(c, w * 0.22f, h * 0.88f, "12MB")
        arrow(c, w * 0.40f, h * 0.42f, w * 0.58f, h * 0.42f)
        card(c, w * 0.60f, h * 0.28f, w * 0.82f, h * 0.62f)
        block(c, w * 0.66f, h * 0.36f, w * 0.76f, h * 0.52f, Ui.ACCENT)
        caption(c, w * 0.71f, h * 0.88f, "1MB")
    }

    private fun drawLookup(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        card(c, w * 0.06f, h * 0.22f, w * 0.34f, h * 0.70f)
        caption(c, w * 0.20f, h * 0.52f, "IMG")
        arrow(c, w * 0.38f, h * 0.46f, w * 0.52f, h * 0.46f)
        card(c, w * 0.56f, h * 0.22f, w * 0.84f, h * 0.70f)
        caption(c, w * 0.70f, h * 0.50f, "#")
        val r = dp(14).toFloat()
        fill.color = Ui.ACCENT
        c.drawCircle(w * 0.90f, h * 0.28f, r, fill)
    }

    private fun drawMotion(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        card(c, w * 0.08f, h * 0.18f, w * 0.36f, h * 0.74f)
        block(c, w * 0.14f, h * 0.30f, w * 0.30f, h * 0.60f, Ui.ACCENT)
        arrow(c, w * 0.40f, h * 0.32f, w * 0.52f, h * 0.24f)
        arrow(c, w * 0.40f, h * 0.58f, w * 0.52f, h * 0.68f)
        card(c, w * 0.56f, h * 0.08f, w * 0.90f, h * 0.42f)
        caption(c, w * 0.73f, h * 0.30f, "JPG")
        film(c, w * 0.56f, h * 0.52f, w * 0.90f, h * 0.86f)
    }

    private fun card(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        fill.color = Ui.SURFACE
        c.drawRoundRect(l, t, r, b, dp(12).toFloat(), dp(12).toFloat(), fill)
        stroke.color = Ui.ACCENT
        c.drawRoundRect(l, t, r, b, dp(12).toFloat(), dp(12).toFloat(), stroke)
    }

    private fun block(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int) {
        fill.color = color
        c.drawRoundRect(l, t, r, b, dp(6).toFloat(), dp(6).toFloat(), fill)
    }

    private fun caption(c: Canvas, x: Float, y: Float, text: String) {
        c.drawText(text, x, y, label)
    }

    private fun arrow(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) {
        stroke.color = Ui.TEXT
        c.drawLine(x1, y1, x2, y2, stroke)
        val s = dp(6).toFloat()
        c.drawLine(x2, y2, x2 - s, y2 - s, stroke)
        c.drawLine(x2, y2, x2 - s, y2 + s, stroke)
    }

    private fun film(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        card(c, l, t, r, b)
        fill.color = Ui.MUTED
        val hole = dp(4).toFloat()
        var x = l + dp(10)
        val step = dp(14).toFloat()
        while (x < r - dp(8)) {
            c.drawCircle(x, t + dp(8), hole, fill)
            c.drawCircle(x, b - dp(8), hole, fill)
            x += step
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
