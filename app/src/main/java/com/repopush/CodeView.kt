package com.repopush

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** Code with line numbers, syntax colours, optional wrapping and adjustable text size. */
internal class CodeView(private val activity: Activity, private val ui: Ui) {
    private val prefs = activity.getSharedPreferences("code", Context.MODE_PRIVATE)
    private var wrap = prefs.getBoolean("wrap", true)
    private var size = prefs.getInt("size", 13)

    fun create(value: String, extension: String): View = with(ui) {
        val holder = column()
        val code = highlight(value.replace("\r", "").removeSuffix("\n").replace("\t", "    "), extension)
        val body = FrameLayout(activity)
        val tools = row().apply { setPadding(dp(8), 0, dp(8), dp(4)) }
        lateinit var toggle: Button
        fun draw() {
            toggle.text = if (wrap) "Wrap: on" else "Wrap: off"
            body.removeAllViews()
            body.addView(if (wrap) wrapped(code) else unwrapped(code), FrameLayout.LayoutParams(-1, -1))
            prefs.edit().putBoolean("wrap", wrap).putInt("size", size).apply()
        }
        toggle = button("", green) { wrap = !wrap; draw() }
        tools.addView(toggle)
        tools.addView(button("A−", ink) { size = maxOf(9, size - 1); draw() }.apply { contentDescription = "Smaller text" })
        tools.addView(button("A+", ink) { size = minOf(22, size + 1); draw() }.apply { contentDescription = "Larger text" })
        tools.addView(button("Copy all", ink) {
            val done = runCatching {
                activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", value))
            }.isSuccess
            Toast.makeText(activity, if (done) "Copied" else "Too large to copy", Toast.LENGTH_SHORT).show()
        })
        holder.addView(tools, gap())
        holder.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        draw()
        holder
    }

    private fun highlight(text: String, extension: String): SpannableString = with(ui) {
        val out = SpannableString(text)
        val type = extension.lowercase()
        if (type in setOf("txt", "md", "markdown", "log", "")) return@with out
        val markup = type in setOf("xml", "html", "htm", "svg", "vue")
        val hash = type in setOf("py", "sh", "yml", "yaml", "properties", "toml", "rb", "conf", "env", "gitignore")
        val comment = if (markup) "<!--[\\s\\S]*?-->" else if (hash) "#[^\n]*" else "//[^\n]*|/\\*[\\s\\S]*?\\*/"
        val string = "\"(?:\\\\.|[^\"\\\\\n])*+\"|'(?:\\\\.|[^'\\\\\n])*+'"
        val word = if (markup) "</?[A-Za-z][\\w:.-]*+|/?>" else "\\b(?:abstract|as|async|await|boolean|break|case|catch|class|const|" +
            "continue|def|default|do|elif|else|enum|export|extends|false|final|finally|float|for|from|fun|function|if|" +
            "implements|import|in|int|interface|internal|is|lateinit|let|new|null|None|object|override|package|private|" +
            "protected|public|return|static|String|super|switch|this|throw|true|True|False|try|type|val|var|void|when|while|with|yield)\\b"
        val pattern = Regex("($comment)|($string)|($word)|(\\b\\d+(?:\\.\\d+)?\\b)")
        val tints = intArrayOf(muted, green, violet, gold)
        for (match in pattern.findAll(text).take(20_000)) {
            val group = (1..4).first { match.groups[it] != null }
            out.setSpan(ForegroundColorSpan(tints[group - 1]), match.range.first, match.range.last + 1, 33)
        }
        out
    }

    private fun cell(value: CharSequence, tint: Int) = ui.label(value, size, tint, ui.mono)

    /** One row per line, so long lines wrap under their own number. */
    private fun wrapped(code: SpannableString): View = with(ui) {
        var start = 0
        val lines = code.toString().split('\n').map { line ->
            val part = code.subSequence(start, start + line.length)
            start += line.length + 1
            part
        }
        val digits = lines.size.toString().length
        ListView(activity).apply {
            divider = null
            adapter = object : BaseAdapter() {
                override fun getCount() = lines.size
                override fun getItem(position: Int) = lines[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, old: View?, parent: ViewGroup): View {
                    val line = row().apply { gravity = Gravity.TOP; setPadding(dp(8), 0, dp(12), 0) }
                    line.addView(cell((position + 1).toString().padStart(digits), muted))
                    line.addView(cell(lines[position], ink).apply { setTextIsSelectable(true) },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
                    return line
                }
            }
        }
    }

    /** Unwrapped: numbers stay put while the code scrolls sideways. */
    private fun unwrapped(code: SpannableString): View = with(ui) {
        val count = code.count { it == '\n' } + 1
        val line = row().apply { gravity = Gravity.TOP; setPadding(dp(8), 0, 0, dp(24)) }
        line.addView(cell((1..count).joinToString("\n"), muted).apply { gravity = Gravity.END })
        val text = cell(code, ink).apply {
            setTextIsSelectable(true)
            setHorizontallyScrolling(true)
            setPadding(dp(12), 0, dp(16), 0)
        }
        line.addView(HorizontalScrollView(activity).apply { addView(text) }, LinearLayout.LayoutParams(0, -2, 1f))
        ScrollView(activity).apply { addView(line) }
    }
}
