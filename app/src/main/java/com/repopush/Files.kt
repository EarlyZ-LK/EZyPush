package com.repopush

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import java.io.File

/** Full screen browser for the local copy of a repository. */
internal class FileBrowser(
    private val activity: Activity, private val ui: Ui, private val title: String, private val root: File,
    private val edit: (String, String) -> Unit, private val rename: (String) -> Unit,
    private val delete: (String) -> Unit
) {
    private val screen = Dialog(activity, if (ui.dark) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar)
    private var folder = root
    private var open: File? = null
    private var raw = false

    fun show() {
        screen.setOnKeyListener { _, key, event ->
            if (key == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) {
                back()
                true
            } else false
        }
        render()
        screen.show()
    }

    private fun back() {
        when {
            open != null -> open = null
            folder != root -> folder = folder.parentFile!!
            else -> return screen.dismiss()
        }
        render()
    }

    private fun path(file: File) = file.relativeTo(root).invariantSeparatorsPath

    private fun render(): Unit = with(ui) {
        val page = column().apply { setBackgroundColor(canvas) }
        val bar = row().apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        bar.addView(iconButton(Icon.BACK, "Back") { back() })
        val here = open ?: folder
        bar.addView(label(if (here == root) title else path(here), 15, ink, mono), weight(4))
        val file = open
        if (file != null) {
            if (markdown(file)) bar.addView(button(if (raw) "Preview" else "Raw", green) { raw = !raw; render() })
            bar.addView(iconButton(Icon.EDIT, "File actions") { actions(file) })
        }
        bar.addView(iconButton(Icon.CLOSE, "Close files", muted) { screen.dismiss() })
        page.addView(bar, gap())
        val body = if (file != null) view(file) else list()
        page.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        screen.setContentView(page)
    }

    private fun list(): View = with(ui) {
        val rows = column().apply { setPadding(dp(16), 0, dp(16), dp(24)) }
        val items = folder.listFiles().orEmpty().filter { it.name != ".git" }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
        if (items.isEmpty()) rows.addView(label("This folder is empty.", 15, muted), gap(16))
        for (item in items) {
            val line = row().apply {
                minimumHeight = dp(52)
                setPadding(dp(8), 0, dp(8), 0)
                background = interactive()
                isFocusable = true
                setOnClickListener {
                    if (item.isDirectory) folder = item else { open = item; raw = false }
                    render()
                }
                if (item.isFile) setOnLongClickListener { actions(item); true }
            }
            line.addView(icon(if (item.isDirectory) Icon.FOLDER else Icon.FILE,
                if (item.isDirectory) gold else blue, 20))
            line.addView(label(item.name, 15), weight(12))
            if (item.isFile) line.addView(label(Formatter.formatShortFileSize(activity, item.length()), 12, muted))
            rows.addView(line, gap())
        }
        ScrollView(activity).apply { addView(rows) }
    }

    private fun markdown(file: File) = file.extension.lowercase() in setOf("md", "markdown")

    /** The text of a small UTF-8 file, or null for large and binary files. */
    private fun text(file: File): String? {
        if (file.length() > 300_000) return null
        val bytes = file.readBytes()
        return if (bytes.contains(0.toByte())) null else String(bytes)
    }

    private fun view(file: File): View = with(ui) {
        if (file.extension.lowercase() in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")) {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, size)
            val scale = BitmapFactory.Options().apply {
                inSampleSize = maxOf(1, maxOf(size.outWidth, size.outHeight) / 1600)
            }
            return ImageView(activity).apply { setImageBitmap(BitmapFactory.decodeFile(file.path, scale)) }
        }
        val value = text(file) ?: return label("Binary or large file, " +
            Formatter.formatShortFileSize(activity, file.length()), 15, muted).apply { gravity = Gravity.CENTER }
        if (markdown(file) && !raw) return web(value)
        val body = label(value, 13, ink, mono).apply {
            setTextIsSelectable(true)
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        ScrollView(activity).apply { addView(HorizontalScrollView(activity).apply { addView(body) }) }
    }

    // Repository content is untrusted: no scripts, raw HTML, local files or network loads.
    private fun web(value: String) = WebView(activity).apply {
        val extensions = listOf(TablesExtension.create(), StrikethroughExtension.create())
        val html = HtmlRenderer.builder().extensions(extensions).escapeHtml(true).sanitizeUrls(true).build()
            .render(Parser.builder().extensions(extensions).build().parse(value))
        fun hex(color: Int) = "#%06x".format(color and 0xffffff)
        settings.javaScriptEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        setBackgroundColor(ui.canvas)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.scheme in setOf("http", "https"))
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.url.toString()))) }
                return true
            }
        }
        val css = "body{font:15px/1.6 sans-serif;margin:16px;color:${hex(ui.ink)};overflow-wrap:break-word}" +
            "a{color:${hex(ui.blue)}}code,pre{font-family:monospace;background:${hex(ui.raised)};border-radius:6px}" +
            "code{padding:2px 4px}pre{padding:12px;overflow:auto}pre code{padding:0}" +
            "table{display:block;overflow:auto;border-collapse:collapse}td,th{border:1px solid ${hex(ui.line)};padding:6px 10px}" +
            "blockquote{margin:0;padding-left:12px;border-left:3px solid ${hex(ui.line)};color:${hex(ui.muted)}}"
        loadDataWithBaseURL(null, "<meta name=viewport content='width=device-width'><style>$css</style>$html",
            "text/html", "utf-8", null)
    }

    private fun actions(file: File) = with(ui) {
        dialog(file.name).setItems(arrayOf("Edit", "Rename or move", "Delete")) { _, choice ->
            val value = if (choice == 0) text(file) else null
            if (choice == 0 && value == null) {
                Toast.makeText(activity, "Only small text files can be edited.", Toast.LENGTH_SHORT).show()
            } else {
                screen.dismiss()
                when (choice) {
                    0 -> edit(path(file), value!!)
                    1 -> rename(path(file))
                    else -> delete(path(file))
                }
            }
        }.setNegativeButton("Cancel", null).present()
    }
}
