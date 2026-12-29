package com.repopush

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Full screen list of a repository's GitHub releases. */
internal class ReleasesScreen(
    private val activity: Activity, private val ui: Ui, private val github: GitHub, private val repo: String
) {
    private val screen = Dialog(activity, if (ui.dark) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar)
    private val rows = ui.column()
    private var loading = false

    fun show() = with(ui) {
        val page = column().apply { setBackgroundColor(canvas) }
        val bar = row().apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        bar.addView(iconButton(Icon.BACK, "Back") { screen.dismiss() })
        bar.addView(heading("Releases"), weight(8))
        bar.addView(iconButton(Icon.SYNC, "Refresh", green) { load() })
        page.addView(bar, gap())
        page.addView(label(repo, 13, muted, mono).apply { setPadding(dp(16), 0, dp(16), 0) }, gap())
        rows.setPadding(dp(16), 0, dp(16), dp(24))
        page.addView(ScrollView(activity).apply { addView(rows) }, LinearLayout.LayoutParams(-1, 0, 1f))
        screen.setContentView(page)
        screen.show()
        load()
    }

    private fun load() {
        if (loading) return
        loading = true
        message("Loading…")
        thread {
            val result = runCatching { fetch() }
            activity.runOnUiThread {
                loading = false
                if (screen.isShowing) result.fold(::render) { message("Failed: ${it.message}") }
            }
        }
    }

    private fun message(value: String): Unit = with(ui) {
        rows.removeAllViews()
        rows.addView(label(value, 14, muted), gap(16))
    }

    private fun fetch(): JSONArray {
        val c = URL("https://api.github.com/repos/$repo/releases?per_page=30").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "EZyPush")
            if (github.signedIn) c.setRequestProperty("Authorization", "Bearer ${github.token()}")
            when (val code = c.responseCode) {
                200 -> {}
                404 -> error("No access. Private repositories need sign-in and repository access.")
                403, 429 -> error("GitHub refused the request. The rate limit may be used up.")
                else -> error("GitHub error $code")
            }
            return JSONArray(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    private fun open(url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun text(o: JSONObject, key: String) = if (o.isNull(key)) "" else o.optString(key)

    private fun render(list: JSONArray): Unit = with(ui) {
        if (list.length() == 0) return@with message("No releases yet.")
        rows.removeAllViews()
        for (i in 0 until list.length()) {
            val release = list.getJSONObject(i)
            val tag = release.getString("tag_name")
            val item = card()
            item.addView(heading(text(release, "name").ifEmpty { tag }, 17), gap())
            val kind = when {
                release.optBoolean("draft") -> " · Draft"
                release.optBoolean("prerelease") -> " · Pre-release"
                else -> ""
            }
            val date = text(release, "published_at").take(10)
            item.addView(label("$tag · $date$kind", 12, muted, mono), gap(4))
            val notes = text(release, "body").trim()
            if (notes.isNotEmpty()) item.addView(label(notes, 14, muted).apply {
                maxLines = 4
                ellipsize = android.text.TextUtils.TruncateAt.END
                setOnClickListener { maxLines = if (maxLines == 4) Int.MAX_VALUE else 4 }
            }, gap(8))
            val assets = release.getJSONArray("assets")
            for (n in 0 until assets.length()) {
                val asset = assets.getJSONObject(n)
                val info = Formatter.formatShortFileSize(activity, asset.optLong("size")) +
                    ", ${asset.optInt("download_count")} downloads"
                item.addView(link("${asset.getString("name")}\n$info", Icon.DOWNLOAD) {
                    open(asset.getString("browser_download_url"))
                }, gap(8))
            }
            item.addView(button("View on GitHub", green) { open(release.getString("html_url")) }, gap(8))
            rows.addView(item, gap(12))
        }
    }
}
