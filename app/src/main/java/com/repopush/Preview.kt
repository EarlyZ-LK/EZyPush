package com.repopush

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.view.View
import android.widget.*

/** Full screen change review: summary, then a card with a coloured diff for each file. */
internal class PreviewScreen(
    private val activity: Activity, private val ui: Ui, private val repo: String,
    result: String, private val onCommit: (() -> Unit)?,
    private val onCancel: () -> Unit = {},
    private val title: String = "Preview",
    private val header: View? = null
) {
    private var confirmed = false
    private val diffs = HashMap(patches) // a later operation must not change what is on screen
    private val files = result.lines().filter { it.contains('\t') }
        .map { it.substringBefore('\t') to it.substringAfter('\t') }
    private val pushLabel = Regex("(?m)^Push \\d+ commits? to .+$").find(result)?.value
    private val pushCount = Regex("^Push (\\d+)").find(pushLabel.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0
    private val notes = result.replace(" Tap a file to see its changes.", "")
        .lines().filter { !it.contains('\t') }.joinToString("\n").trim()
    private val screen = Dialog(activity, if (ui.dark) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar)

    private fun count(path: String, mark: Char) = diffs[path].orEmpty().lineSequence()
        .count { it.startsWith(mark) && !it.startsWith("$mark$mark$mark") }

    fun show() = with(ui) {
        val page = column().apply { setBackgroundColor(canvas) }
        val bar = row().apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        bar.addView(iconButton(Icon.BACK, "Back") { screen.dismiss() })
        val names = column()
        names.addView(heading(title, 20), gap())
        names.addView(label(repo, 12, muted, mono), gap())
        bar.addView(names, weight(8))
        page.addView(bar, gap())

        val body = column().apply { setPadding(dp(12), 0, dp(12), dp(24)) }
        if (notes.isNotEmpty()) body.addView(label(notes, 13, muted), gap(4))
        if (header != null) body.addView(header, gap(4))
        val summary = card()
        val top = row()
        top.addView(heading("${files.size} file${if (files.size == 1) "" else "s"} changed", 17), weight())
        top.addView(label("+${files.sumOf { count(it.second, '+') }}", 14, green, mono))
        top.addView(label("−${files.sumOf { count(it.second, '-') }}", 14, danger, mono), gap(width = -2).apply { marginStart = dp(10) })
        summary.addView(top, gap())
        if (onCommit != null && pushCount > 0) summary.addView(button(pushLabel ?: "Commit & push", green) {
            confirmed = true
            screen.dismiss()
            onCommit.invoke()
        }, gap(10))
        body.addView(summary, gap(10))
        files.take(200).forEachIndexed { i, (mark, path) -> body.addView(fileCard(mark, path, i < 3), gap(10)) }
        if (files.size > 200) body.addView(label("And ${files.size - 200} more", 13, muted), gap(8))

        page.addView(ScrollView(activity).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        screen.setContentView(page)
        screen.setOnDismissListener { if (!confirmed) onCancel() }
        screen.show()
    }

    private fun fileCard(mark: String, path: String, open: Boolean): View = with(ui) {
        val card = card()
        val tint = if (mark == "A") green else if (mark == "D") danger else gold
        val head = row().apply { isFocusable = true }
        head.addView(label(mark, 13, tint, mono).apply {
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = shape(Color.TRANSPARENT, tint, 6)
            contentDescription = when (mark) { "A" -> "Added"; "D" -> "Deleted"; else -> "Modified" }
        })
        head.addView(label("+${count(path, '+')} −${count(path, '-')}", 12, muted, mono), weight(8))
        card.addView(head, gap())
        val name = label(path.substringAfterLast('/'), 15, ink, strong)
        card.addView(name, gap(8))
        if ('/' in path) card.addView(label(path.substringBeforeLast('/'), 12, muted, mono), gap(2))
        val diff = column().apply { visibility = View.GONE }
        card.addView(diff, gap(8))
        fun toggle() {
            if (diff.childCount == 0) fill(diff, diffs[path] ?: "No preview for this file")
            diff.visibility = if (diff.visibility == View.GONE) View.VISIBLE else View.GONE
        }
        head.setOnClickListener { toggle() }
        name.setOnClickListener { toggle() }
        if (open) toggle()
        card
    }

    private fun fill(into: LinearLayout, patch: String): Unit = with(ui) {
        val lines = patch.trimEnd().lines()
        for (line in lines.take(300)) {
            val added = line.startsWith("+") && !line.startsWith("+++")
            val removed = line.startsWith("-") && !line.startsWith("---")
            val tint = if (added) green else if (removed) danger else if (line.startsWith("@@")) blue else muted
            into.addView(label(line, 12, tint, mono).apply {
                setPadding(dp(6), dp(1), dp(6), dp(1))
                if (added || removed) setBackgroundColor((tint and 0x00FFFFFF) or 0x26000000)
            }, gap())
        }
        if (lines.size > 300) into.addView(label("Diff cut off", 12, muted), gap(6))
    }
}
