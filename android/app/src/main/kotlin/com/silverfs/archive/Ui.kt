package com.silverfs.archive

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** System light/dark palette (spec §12.5). No extra libraries. */
object Ui {
    class Colors(
        val bg: Int,
        val surface: Int,
        val text: Int,
        val muted: Int,
        val accent: Int,
        val onAccent: Int
    )

    private val NIGHT = Colors(
        0xFF121418.toInt(),
        0xFF1E2430.toInt(),
        0xFFE8EAED.toInt(),
        0xFFB0B6BE.toInt(),
        0xFF8AB4F8.toInt(),
        0xFF0E1116.toInt()
    )
    private val DAY = Colors(
        0xFFF4F6F8.toInt(),
        0xFFFFFFFF.toInt(),
        0xFF1A1C1E.toInt(),
        0xFF5F6368.toInt(),
        0xFF1A73E8.toInt(),
        0xFFFFFFFF.toInt()
    )

    var BG = NIGHT.bg
    var SURFACE = NIGHT.surface
    var TEXT = NIGHT.text
    var MUTED = NIGHT.muted
    var ACCENT = NIGHT.accent
    var ON_ACCENT = NIGHT.onAccent

    fun colorsFor(night: Boolean): Colors = if (night) NIGHT else DAY

    fun isNight(a: Activity): Boolean {
        val mode = a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    /** Paint the window to match the current system night mode.
     *  Status/nav bar colors are safe before setContentView.
     *  Insets appearance needs a DecorView — skip until one exists (API 30+
     *  window.insetsController NPEs when DecorView is still null). */
    fun apply(a: Activity) {
        val night = isNight(a)
        val c = colorsFor(night)
        BG = c.bg
        SURFACE = c.surface
        TEXT = c.text
        MUTED = c.muted
        ACCENT = c.accent
        ON_ACCENT = c.onAccent
        a.window.statusBarColor = c.bg
        a.window.navigationBarColor = c.surface
        // peekDecorView is null before setContentView; do not touch insets yet.
        val decor = a.window.peekDecorView() ?: return
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = decor.windowInsetsController ?: return
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            controller.setSystemBarsAppearance(if (night) 0 else mask, mask)
        } else {
            @Suppress("DEPRECATION")
            val flag = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = if (night) 0 else flag
        }
    }

    fun dp(a: Activity, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), a.resources.displayMetrics).toInt()

    fun text(a: Activity, value: String, sp: Float, strong: Boolean): TextView {
        val t = TextView(a)
        t.text = value
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        t.setTextColor(if (strong) TEXT else MUTED)
        if (strong) t.setTypeface(Typeface.DEFAULT_BOLD)
        val p = dp(a, 4)
        t.setPadding(0, p, 0, p)
        return t
    }

    fun styleLabel(t: TextView) {
        t.setTextColor(TEXT)
    }

    fun styleMuted(t: TextView) {
        t.setTextColor(MUTED)
    }

    fun styleProgress(p: ProgressBar) {
        p.progressTintList = ColorStateList.valueOf(ACCENT)
    }

    fun button(a: Activity, label: String, action: () -> Unit): Button {
        val b = Button(a)
        b.text = label
        b.setAllCaps(false)
        b.setTextColor(ON_ACCENT)
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        b.minHeight = dp(a, 48)
        b.setBackgroundColor(ACCENT)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(a, 8)
        b.layoutParams = lp
        b.setOnClickListener { action() }
        return b
    }

    fun chip(a: Activity, label: String): TextView {
        val t = text(a, label, 13f, true)
        t.setTextColor(ACCENT)
        t.setBackgroundColor(SURFACE)
        val p = dp(a, 8)
        t.setPadding(p, p, p, p)
        return t
    }

    fun card(a: Activity): LinearLayout {
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundColor(SURFACE)
        val p = dp(a, 12)
        box.setPadding(p, p, p, p)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(a, 8)
        lp.bottomMargin = dp(a, 4)
        box.layoutParams = lp
        return box
    }

    fun dots(a: Activity, page: Int, count: Int): TextView {
        val sb = StringBuilder()
        for (i in 0 until count) {
            if (i > 0) sb.append("  ")
            sb.append(if (i == page) "●" else "○")
        }
        val t = text(a, sb.toString(), 16f, true)
        t.gravity = Gravity.CENTER_HORIZONTAL
        return t
    }

    fun navButton(a: Activity, label: String, selected: Boolean, action: () -> Unit): Button {
        val b = Button(a)
        b.text = label
        b.setAllCaps(false)
        b.minHeight = dp(a, 48)
        b.setTextColor(if (selected) ON_ACCENT else TEXT)
        b.setBackgroundColor(if (selected) ACCENT else SURFACE)
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        b.layoutParams = lp
        b.setOnClickListener { action() }
        return b
    }

    fun check(a: Activity, label: String, checked: Boolean, onChange: (Boolean) -> Unit): CheckBox {
        val c = CheckBox(a)
        c.text = label
        c.setTextColor(TEXT)
        c.buttonTintList = ColorStateList.valueOf(ACCENT)
        c.minHeight = dp(a, 48)
        c.isChecked = checked
        c.setOnCheckedChangeListener { _, on -> onChange(on) }
        return c
    }

    /** Toggle chip for filter/sort bars. Selected = accent fill. */
    fun filterChip(a: Activity, label: String, selected: Boolean, action: () -> Unit): Button {
        val b = Button(a)
        b.text = label
        b.setAllCaps(false)
        b.minHeight = dp(a, 40)
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        b.setTextColor(if (selected) ON_ACCENT else TEXT)
        b.setBackgroundColor(if (selected) ACCENT else SURFACE)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.rightMargin = dp(a, 6)
        b.layoutParams = lp
        b.setOnClickListener { action() }
        return b
    }

    fun chipRow(a: Activity): LinearLayout {
        val row = LinearLayout(a)
        row.orientation = LinearLayout.HORIZONTAL
        row.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        return row
    }

    fun scrollRow(a: Activity, inner: LinearLayout): HorizontalScrollView {
        val hsv = HorizontalScrollView(a)
        hsv.isHorizontalScrollBarEnabled = false
        hsv.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        val pad = dp(a, 2)
        hsv.setPadding(0, pad, 0, pad)
        hsv.addView(inner)
        return hsv
    }

    /**
     * Media list row: [thumb 72dp] [title + meta] [optional check].
     * ImageView tag = uri for async thumb binding.
     */
    fun mediaRow(
        a: Activity,
        title: String,
        meta: String,
        checked: Boolean,
        showCheck: Boolean,
        onToggle: ((Boolean) -> Unit)?,
        onOpen: (() -> Unit)?
    ): LinearLayout {
        val row = LinearLayout(a)
        row.orientation = LinearLayout.HORIZONTAL
        row.setBackgroundColor(SURFACE)
        val p = dp(a, 8)
        row.setPadding(p, p, p, p)
        row.gravity = Gravity.CENTER_VERTICAL
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(a, 6)
        row.layoutParams = lp
        val thumb = ImageView(a)
        val side = dp(a, 72)
        thumb.layoutParams = LinearLayout.LayoutParams(side, side)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.setBackgroundColor(BG)
        thumb.contentDescription = title
        row.addView(thumb)
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        val clp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        clp.leftMargin = dp(a, 10)
        col.layoutParams = clp
        col.addView(text(a, title, 14f, true))
        col.addView(text(a, meta, 12f, false))
        row.addView(col)
        if (showCheck && onToggle != null) {
            val c = CheckBox(a)
            c.isChecked = checked
            c.buttonTintList = ColorStateList.valueOf(ACCENT)
            c.minHeight = dp(a, 48)
            c.minWidth = dp(a, 48)
            c.setOnCheckedChangeListener { _, on -> onToggle(on) }
            row.addView(c)
        }
        if (onOpen != null) {
            row.setOnClickListener { onOpen() }
        }
        row.tag = thumb
        return row
    }
}
