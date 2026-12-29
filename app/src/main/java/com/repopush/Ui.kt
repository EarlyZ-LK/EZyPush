package com.repopush

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.InputType
import android.text.SpannableString
import android.text.style.ReplacementSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.*
import kotlin.math.roundToInt

// Code points in the bundled Lucide 0.468.0 icon font.
internal enum class Icon(val glyph: String) {
    BRANCH("\ue0e5"), COMMIT("\ue0e6"), REPO("\ue3f5"), SYNC("\ue04a"),
    SETTINGS("\ue157"), USER("\ue46c"), HELP("\ue082"), DOWN("\ue071"),
    RIGHT("\ue073"), BACK("\ue04c"), CLOSE("\ue1b1"), PLUS("\ue140"),
    ARCHIVE("\ue30c"), FILES("\ue0d3"), FILE("\ue0d0"), WRITE("\ue175"),
    FOLDER("\ue0dc"), OPEN("\ue246"), PREVIEW("\ue0be"), PUSH("\ue095"),
    UP("\ue04e"), PULL("\ue08d"), FETCH("\ue148"), CLONE("\ue0a2"),
    COMPARE("\ue35c"), DOWNLOAD("\ue0b6"), DELETE("\ue18d"), EDIT("\ue1f8"),
    KEY("\ue4a7"), MOON("\ue121"), PHONE("\ue166"), CHECK("\ue225"),
    ALERT("\ue07b"), BOOK("\ue063")
}

internal class Ui(val activity: Activity, val dark: Boolean) {
    fun color(night: String, day: String) = Color.parseColor(if (dark) night else day)
    val canvas = color("#0B1220", "#F5F7FB")
    val surface = color("#172235", "#FFFFFF")
    val raised = color("#1F2B3E", "#E9EFF7")
    val line = color("#26364A", "#D2DBE7")
    val outline = color("#607189", "#7E8A9C")
    val ink = color("#F1F5F9", "#122034")
    val muted = color("#A8B5C8", "#4C5F76")
    val green = color("#50DDAA", "#006947")
    val accent = color("#50DDAA", "#007451")
    val onAccent = color("#08291F", "#FFFFFF")
    val tint = color("#16382F", "#D8F5E9")
    val danger = color("#FF8295", "#AD2435")
    val blue = color("#8EB8FF", "#225AAC")
    val violet = color("#C3ACFF", "#6842BD")
    val gold = color("#F8C47B", "#965600")
    private val ring = color("#97C7FF", "#1E58B6")
    private val density = activity.resources.displayMetrics.density
    private fun font(name: String) = Typeface.createFromAsset(activity.assets, "$name.ttf")
    val regular = font("IBMPlexSans-Regular")
    val strong = font("IBMPlexSans-SemiBold")
    val mono = font("JetBrainsMono-Medium")
    val brand = font("JetBrainsMono-SemiBold")
    val icons = font("lucide")

    fun dp(size: Int) = (density * size).roundToInt()
    fun gap(top: Int = 0, width: Int = -1) =
        LinearLayout.LayoutParams(width, -2).apply { topMargin = dp(top) }

    fun weight(start: Int = 0, height: Int = -2) =
        LinearLayout.LayoutParams(0, height, 1f).apply { marginStart = dp(start) }

    fun shape(fill: Int, border: Int = fill, radius: Int = 14, stroke: Int = 1) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (border != fill) setStroke(dp(stroke), border)
        }

    fun interactive(fill: Int = Color.TRANSPARENT, border: Int = fill, radius: Int = 12): RippleDrawable {
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(fill, ring, radius, 2))
            addState(intArrayOf(), shape(fill, border, radius))
        }
        val ripple = if (fill == accent) onAccent else ink
        return RippleDrawable(ColorStateList.valueOf((ripple and 0xffffff) or 0x25000000),
            states, shape(Color.WHITE, radius = radius))
    }

    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }

    fun card() = column().apply {
        background = shape(surface, line, 18)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    fun label(value: CharSequence, size: Int = 15, tint: Int = ink, face: Typeface = regular) =
        TextView(activity).apply {
            text = value
            textSize = size.toFloat()
            typeface = face
            setTextColor(tint)
            includeFontPadding = false
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    fun heading(value: String, size: Int = 19) = label(value, size, ink, strong).apply {
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    fun icon(symbol: Icon, tint: Int = muted, size: Int = 21) =
        label(symbol.glyph, size, tint, icons).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    fun button(value: String, tint: Int = ink, click: () -> Unit) = Button(activity).apply {
        isAllCaps = false
        stateListAnimator = null
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        minimumHeight = dp(48)
        typeface = strong
        textSize = 15f
        letterSpacing = 0f
        includeFontPadding = false
        setTextColor(tint)
        text = value
        setPadding(dp(8), dp(8), dp(8), dp(8))
        gravity = Gravity.CENTER
        background = interactive()
        setOnClickListener { click() }
    }

    fun iconButton(symbol: Icon, description: String, tint: Int = ink, click: () -> Unit) =
        button(symbol.glyph, tint, click).apply {
            contentDescription = description
            typeface = icons
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
            minimumWidth = dp(48)
            background = interactive(radius = 24)
        }

    // Inline icons stay centered with the text as Android wraps or scales a button.
    private inner class Glyph(val symbol: Icon, val tint: Int, val size: Int) : ReplacementSpan() {
        override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int,
                             fm: Paint.FontMetricsInt?): Int {
            if (fm != null) {
                paint.getFontMetricsInt(fm)
                val extra = maxOf(0, dp(size) - fm.descent + fm.ascent)
                fm.ascent -= extra / 2
                fm.descent += extra - extra / 2
                fm.top = minOf(fm.ascent, fm.top)
                fm.bottom = maxOf(fm.descent, fm.bottom)
            }
            return dp(size)
        }

        override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float,
                          top: Int, y: Int, bottom: Int, paint: Paint) {
            val glyphPaint = Paint(paint).apply {
                typeface = icons
                textSize = dp(size).toFloat()
                color = tint
                textAlign = Paint.Align.CENTER
            }
            val center = (top + bottom - glyphPaint.ascent() - glyphPaint.descent()) / 2f
            canvas.drawText(symbol.glyph, x + dp(size) / 2f, center, glyphPaint)
        }
    }

    fun withIcon(symbol: Icon, title: String, tint: Int, size: Int = 19) =
        SpannableString("\uFFFC\u00A0\u00A0$title").apply {
            setSpan(Glyph(symbol, tint, size), 0, 1, 0)
        }

    fun stackedIcon(symbol: Icon, title: String, tint: Int) =
        SpannableString("\uFFFC\n$title").apply {
            setSpan(Glyph(symbol, tint, 23), 0, 1, 0)
        }

    fun trailingIcon(title: String, symbol: Icon, tint: Int) =
        SpannableString("$title\u00A0\uFFFC").apply {
            setSpan(Glyph(symbol, tint, 18), length - 1, length, 0)
        }

    fun branchLabel(name: String) = SpannableString("\uFFFC\u00A0$name\u00A0\uFFFC").apply {
        setSpan(Glyph(Icon.BRANCH, green, 16), 0, 1, 0)
        setSpan(Glyph(Icon.DOWN, green, 14), length - 1, length, 0)
    }

    fun action(title: String, symbol: Icon, primary: Boolean = false, click: () -> Unit): Button {
        val foreground = if (primary) onAccent else ink
        return button(title, foreground, click).apply {
            contentDescription = title
            textSize = 16f
            text = withIcon(symbol, title, foreground, 20)
            minimumHeight = dp(52)
            background = if (primary) interactive(accent, accent, 14) else interactive(surface, line, 14)
        }
    }

    fun tile(title: String, symbol: Icon, tint: Int, click: () -> Unit) =
        button(title, ink, click).apply {
            text = stackedIcon(symbol, title, tint)
            contentDescription = title
            setLineSpacing(dp(5).toFloat(), 1f)
            textSize = 14f
            minimumHeight = dp(76)
            background = interactive(surface, line, 14)
        }

    fun group(vararg controls: View) = row().apply {
        controls.forEachIndexed { i, control ->
            addView(control, weight(if (i == 0) 0 else 8, -1))
        }
    }

    fun link(title: String, symbol: Icon, tint: Int = ink, click: () -> Unit) =
        button(title, tint, click).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            text = withIcon(symbol, title, if (tint == ink) muted else tint, 20)
            textSize = 16f
            minimumHeight = dp(56)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            contentDescription = title
            background = interactive(surface, line, 14)
        }

    fun input(hintText: String, lines: Int = 1, code: Boolean = false) = EditText(activity).apply {
        setTextColor(ink)
        setHintTextColor(muted)
        textSize = if (code) 14f else 16f
        typeface = if (code) mono else regular
        hint = hintText
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(surface, ring, 12, 2))
            addState(intArrayOf(), shape(surface, outline, 12))
        }
        setPadding(dp(14), dp(12), dp(14), dp(12))
        if (lines == 1) {
            setSingleLine()
        } else {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = lines
            gravity = Gravity.TOP or Gravity.START
        }
        minimumHeight = dp(50)
        if (code) inputType = inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }

    fun formField(parent: LinearLayout, title: String, field: EditText, top: Int = 16) {
        if (field.id == View.NO_ID) field.id = View.generateViewId()
        parent.addView(label(title, 14, muted, strong).apply { labelFor = field.id }, gap(top))
        parent.addView(field, gap(8))
    }

    fun dialog(title: String) = AlertDialog.Builder(activity)
        .setCustomTitle(heading(title, 21).apply { setPadding(dp(22), dp(20), dp(22), dp(12)) })

    fun AlertDialog.Builder.present(destructive: Boolean = false): AlertDialog {
        val dialog = create()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.InsetDrawable(
            shape(surface, line, 22), dp(12)))
        dialog.show()
        for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
            dialog.getButton(which)?.apply {
                isAllCaps = false
                typeface = strong
                minimumHeight = dp(48)
                setTextColor(when {
                    which == AlertDialog.BUTTON_NEGATIVE -> muted
                    destructive -> danger
                    else -> green
                })
            }
        }
        return dialog
    }

    fun scrolling(body: View) = ScrollView(activity).apply {
        addView(body)
        setPadding(dp(22), dp(4), dp(22), dp(8))
        clipToPadding = false
    }
}
