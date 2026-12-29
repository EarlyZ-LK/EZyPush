package com.repopush

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import kotlin.concurrent.thread

/** Full screen list of GitHub Actions runs. Refreshes itself while it is open. */
internal class ActionsScreen(
    private val activity: Activity, private val ui: Ui, private val github: GitHub,
    private val selected: String, private val saved: List<String>
) {
    private class Run(val repo: String, val title: String, val detail: String, val status: String,
                      val result: String, val url: String, val started: String) {
        val active get() = status != "completed"
    }

    private val screen = Dialog(activity, if (ui.dark) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar)
    private val handler = Handler(Looper.getMainLooper())
    private val rows = ui.column()
    private lateinit var scope: Button
    private lateinit var updated: TextView
    private var all = false
    private var loading = false
    private var request = 0
    private val tick = Runnable { load() }

    fun show() = with(ui) {
        val page = column().apply { setBackgroundColor(canvas) }
        val bar = row().apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        bar.addView(iconButton(Icon.BACK, "Back") { screen.dismiss() })
        bar.addView(heading("Actions"), weight(8))
        bar.addView(iconButton(Icon.SYNC, "Refresh", green) { load() })
        page.addView(bar, gap())
        scope = button("", green) {
            all = !all
            request++
            loading = false
            rows.removeAllViews()
            load()
        }
        page.addView(scope, gap())
        updated = label("", 12, muted).apply { setPadding(dp(16), 0, dp(16), 0) }
        page.addView(updated, gap())
        rows.setPadding(dp(16), 0, dp(16), dp(24))
        page.addView(ScrollView(activity).apply { addView(rows) }, LinearLayout.LayoutParams(-1, 0, 1f))
        screen.setContentView(page)
        screen.setOnDismissListener {
            request++
            handler.removeCallbacks(tick)
        }
        screen.show()
        load()
    }

    private fun load() {
        handler.removeCallbacks(tick)
        scope.text = if (all) "All saved repositories (tap for one)" else "$selected (tap for all)"
        // Skip the network while the app is in the background
        if (screen.window?.decorView?.windowVisibility == View.GONE) {
            handler.postDelayed(tick, 5_000)
            return
        }
        if (loading) return
        loading = true
        updated.text = "Loading…"
        val id = ++request
        val names = if (all) saved else listOf(selected)
        thread {
            val runs = mutableListOf<Run>()
            val errors = mutableListOf<String>()
            for (name in names) runCatching { runs.addAll(fetch(name)) }
                .onFailure { errors.add("$name: ${it.message ?: it.javaClass.simpleName}") }
            handler.post {
                if (id != request || !screen.isShowing) return@post
                loading = false
                render(runs, errors)
                // Without sign-in GitHub allows only 60 requests an hour
                val wait = if (!github.signedIn) 90_000L * names.size
                    else if (runs.any { it.active }) 10_000L else 30_000L
                handler.postDelayed(tick, wait)
            }
        }
    }

    private fun fetch(name: String): List<Run> {
        val c = URL("https://api.github.com/repos/$name/actions/runs?per_page=15")
            .openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "EZyPush")
            if (github.signedIn) c.setRequestProperty("Authorization", "Bearer ${github.token()}")
            when (val code = c.responseCode) {
                200 -> {}
                403, 429 -> error("Refused. Give your GitHub App Actions: Read permission, or wait if the rate limit is used up.")
                404 -> error("No access. Sign in and allow this repository.")
                else -> error("GitHub error $code")
            }
            val list = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("workflow_runs")
            return (0 until list.length()).map {
                val r = list.getJSONObject(it)
                Run(name, r.optString("display_title"),
                    "${r.optString("name")} #${r.optInt("run_number")} · ${r.optString("head_branch")}",
                    r.optString("status"), r.optString("conclusion"), r.optString("html_url"),
                    r.optString("run_started_at"))
            }
        } finally {
            c.disconnect()
        }
    }

    private fun age(time: String): String = runCatching {
        val minutes = Duration.between(Instant.parse(time), Instant.now()).toMinutes()
        when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 1440 -> "${minutes / 60} h ago"
            else -> "${minutes / 1440} d ago"
        }
    }.getOrDefault("")

    private fun render(runs: List<Run>, errors: List<String>): Unit = with(ui) {
        rows.removeAllViews()
        updated.text = "Updated just now. Tap a run to open it on GitHub."
        for (error in errors) rows.addView(label(error, 14, danger), gap(8))
        val sorted = runs.sortedByDescending { it.started }
        section("Running", sorted.filter { it.active }, "Nothing is running.")
        section("Recent", sorted.filter { !it.active }.take(15), "No finished runs.")
    }

    private fun section(title: String, runs: List<Run>, empty: String): Unit = with(ui) {
        rows.addView(heading(title, 16), gap(16))
        if (runs.isEmpty()) rows.addView(label(empty, 14, muted), gap(6))
        for (run in runs) {
            val state = if (run.active) run.status.replace('_', ' ') else run.result.replace('_', ' ')
            val symbol = when {
                run.active -> Icon.SYNC
                run.result == "success" -> Icon.CHECK
                run.result == "failure" -> Icon.ALERT
                else -> Icon.CLOSE
            }
            val tint = when {
                run.active -> gold
                run.result == "success" -> green
                run.result == "failure" -> danger
                else -> muted
            }
            val item = card().apply {
                background = interactive(surface, line, 14)
                isFocusable = true
                setOnClickListener {
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(run.url))) }
                }
            }
            val top = row()
            top.addView(icon(symbol, tint, 18))
            top.addView(label(run.title, 15, ink, strong), weight(8))
            item.addView(top, gap())
            item.addView(label(if (all) "${run.repo}\n${run.detail}" else run.detail, 12, muted, mono), gap(4))
            item.addView(label("$state · ${age(run.started)}", 13, tint), gap(4))
            rows.addView(item, gap(8))
        }
    }
}
