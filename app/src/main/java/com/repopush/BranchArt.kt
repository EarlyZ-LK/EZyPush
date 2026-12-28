package com.repopush

import android.graphics.*
import android.view.View

/** Decorative branch graph clipped to the right edge of the repository selector. */
internal class BranchArt(private val ui: Ui) : View(ui.activity) {
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.color("#295678", "#B6D4E0")
    }
    private val main = ui.color("#55E5AF", "#06815D")
    private val side = ui.color("#83B2FF", "#417AD8")
    private val node = ui.color("#163246", "#E6F4F6")
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2.5f
        strokeCap = Paint.Cap.ROUND
    }
    private val trunk = Path().apply {
        moveTo(40f, 2000f)
        lineTo(40f, 103f)
        cubicTo(40f, 76f, 89f, 84f, 89f, 54f)
        lineTo(89f, -2000f)
    }
    private val fork = Path().apply {
        moveTo(40f, -2000f)
        lineTo(40f, 36f)
        cubicTo(40f, 72f, 89f, 60f, 89f, 94f)
        lineTo(89f, 2000f)
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val scale = width / 120f
        if (scale == 0f) return
        canvas.translate(0f, (height - 128f * scale) / 2f)
        canvas.scale(scale, scale)
        val extent = (height / scale / 24f).toInt()
        for (x in 4..110 step 12) {
            for (i in -extent..extent) canvas.drawCircle(x.toFloat(), 64f + i * 12f, 1f, grid)
        }
        pen.style = Paint.Style.STROKE
        pen.color = side
        canvas.drawPath(fork, pen)
        pen.color = node
        pen.strokeWidth = 8f
        canvas.drawPath(trunk, pen)
        pen.strokeWidth = 2.5f
        pen.color = main
        canvas.drawPath(trunk, pen)
        fun commit(x: Float, y: Float, color: Int) {
            pen.style = Paint.Style.FILL
            pen.color = node
            canvas.drawCircle(x, y, 6f, pen)
            pen.style = Paint.Style.STROKE
            pen.color = color
            canvas.drawCircle(x, y, 5f, pen)
        }
        commit(40f, 32f, side)
        commit(40f, 104f, main)
        commit(89f, 44f, main)
        commit(89f, 99f, side)
    }
}
