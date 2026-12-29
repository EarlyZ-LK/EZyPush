package com.repopush

import android.app.Activity
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.text.SpannableString
import android.text.TextUtils
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** Full screen commit list with a branch graph. */
internal class HistoryScreen(
    private val activity: Activity, private val ui: Ui, private val title: String,
    private val commits: List<Repo.Commit>, private val open: (Repo.Commit) -> Unit
) {
    private class Lanes(val column: Int, val above: List<String?>, val below: List<Int>)

    private val screen = Dialog(activity, if (ui.dark) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar)
    private val graph = layoutGraph()
    private val width = graph.maxOfOrNull { maxOf(it.above.size, (it.below.maxOrNull() ?: 0) + 1) }
        ?.coerceIn(1, 6) ?: 1

    /** Each lane holds the commit it is waiting for. Commits arrive children first. */
    private fun layoutGraph(): List<Lanes> {
        val lanes = mutableListOf<String?>()
        fun free(): Int = lanes.indexOf(null).takeIf { it >= 0 } ?: lanes.size.also { lanes.add(null) }
        return commits.map { commit ->
            val column = lanes.indexOf(commit.id).takeIf { it >= 0 } ?: free()
            val above = lanes.toList()
            for (i in lanes.indices) if (lanes[i] == commit.id) lanes[i] = null
            val below = commit.parents.mapIndexed { n, parent ->
                val known = lanes.indexOf(parent)
                val target = if (known >= 0) known else if (n == 0) column else free()
                while (lanes.size <= target) lanes.add(null)
                lanes[target] = parent
                target
            }
            Lanes(column, above, below)
        }
    }

    private inner class Graph(private val row: Lanes, private val id: String) : View(activity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val colors = intArrayOf(ui.green, ui.blue, ui.gold, ui.violet, ui.danger)

        private fun x(lane: Int) = ui.dp(14) + minOf(lane, 5) * ui.dp(14).toFloat()

        private fun link(canvas: Canvas, from: Int, top: Float, to: Int, bottom: Float, color: Int) {
            paint.color = color
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = ui.dp(2).toFloat()
            val middle = (top + bottom) / 2
            canvas.drawPath(Path().apply {
                moveTo(x(from), top)
                cubicTo(x(from), middle, x(to), middle, x(to), bottom)
            }, paint)
        }

        override fun onDraw(canvas: Canvas) {
            val dot = ui.dp(22).toFloat()
            val end = height.toFloat()
            row.above.forEachIndexed { i, waiting ->
                if (waiting == id) link(canvas, i, 0f, row.column, dot, colors[i % colors.size])
                else if (waiting != null) link(canvas, i, 0f, i, end, colors[i % colors.size])
            }
            for (lane in row.below) link(canvas, row.column, dot, lane, end, colors[lane % colors.size])
            paint.style = Paint.Style.FILL
            paint.color = colors[row.column % colors.size]
            canvas.drawCircle(x(row.column), dot, ui.dp(5).toFloat(), paint)
        }
    }

    fun show() = with(ui) {
        val page = column().apply { setBackgroundColor(canvas) }
        val bar = row().apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        bar.addView(iconButton(Icon.BACK, "Back") { screen.dismiss() })
        val names = column()
        names.addView(heading("Commit history", 20), gap())
        names.addView(label(title, 12, muted, mono), gap())
        bar.addView(names, weight(8))
        page.addView(bar, gap())
        val list = ListView(activity).apply {
            divider = android.graphics.drawable.ColorDrawable(line)
            dividerHeight = 1
            adapter = object : BaseAdapter() {
                override fun getCount() = commits.size
                override fun getItem(position: Int) = commits[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, old: View?, parent: ViewGroup): View = item(position)
            }
            setOnItemClickListener { _, _, position, _ -> open(commits[position]) }
        }
        page.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        screen.setContentView(page)
        screen.show()
    }

    private fun item(position: Int): View = with(ui) {
        val commit = commits[position]
        val item = row().apply { gravity = Gravity.TOP }
        item.addView(Graph(graph[position], commit.id), LinearLayout.LayoutParams(dp(14) * (width + 1), -1))
        val text = column().apply { setPadding(dp(4), dp(10), dp(12), dp(10)) }
        val subject = SpannableString(commit.subject)
        for (match in Regex("#\\d+").findAll(commit.subject))
            subject.setSpan(ForegroundColorSpan(blue), match.range.first, match.range.last + 1, 33)
        text.addView(label(subject, 15, ink, strong).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, gap())
        val meta = row()
        meta.addView(label(commit.author.take(1).uppercase(), 11, ink, strong).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = shape(Color.TRANSPARENT, muted, 10)
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        val age = DateUtils.getRelativeTimeSpanString(commit.time)
        meta.addView(label("${commit.author} · $age", 12, muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, weight(8))
        meta.addView(label(commit.id.take(7), 12, muted, mono))
        text.addView(meta, gap(6))
        item.addView(text, weight())
        item
    }
}
