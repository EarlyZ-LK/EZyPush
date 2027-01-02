package com.repopush

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** The lines leading up to the last error in a job log, without timestamps. */
internal fun errorExcerpt(lines: Sequence<String>, size: Int = 60): String {
    val recent = ArrayDeque<String>()
    var atError: List<String>? = null
    for (raw in lines) {
        val line = raw.replace(Regex("^\\uFEFF?\\d{4}-\\d\\d-\\d\\dT[\\d:.]+Z "), "")
        recent.addLast(line)
        if (recent.size > size) recent.removeFirst()
        if ("##[error]" in line) atError = recent.toList()
    }
    return (atError ?: recent.toList()).joinToString("\n")
}

/** One workflow run: its jobs and steps, the error log, re-run and cancel. */
internal class RunDetails(
    private val activity: Activity, private val ui: Ui, private val github: GitHub,
    private val repo: String, private val run: Long, private val title: String, private val url: String
) {
    private val screen = Dialog(activity, if (ui.dark) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar)
    private val handler = Handler(Looper.getMainLooper())
    private val body = ui.column()
    private val tick = Runnable { load() }

    fun show() = with(ui) {
        val page = column().apply { setBackgroundColor(canvas) }
        val bar = row().apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        bar.addView(iconButton(Icon.BACK, "Back") { screen.dismiss() })
        bar.addView(heading("Run details", 20), weight(8))
        bar.addView(iconButton(Icon.SYNC, "Refresh", green) { load() })
        page.addView(bar, gap())
        body.setPadding(dp(16), 0, dp(16), dp(24))
        page.addView(ScrollView(activity).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        screen.setContentView(page)
        screen.setOnDismissListener { handler.removeCallbacks(tick) }
        body.addView(label("Loading…", 14, muted))
        screen.show()
        load()
    }

    private fun connect(address: String, auth: Boolean) = (URL(address).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "EZyPush")
        if (auth) setRequestProperty("Authorization", "Bearer ${github.token()}")
    }

    private fun request(path: String, post: Boolean = false): String {
        val c = connect("https://api.github.com/repos/$repo/actions$path", github.signedIn)
        try {
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (post) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.outputStream.close()
            }
            val code = c.responseCode
            check(code < 300) {
                if (code == 403 || code == 404) "Refused. Check sign-in, repository access and the Actions permission."
                else "GitHub error $code"
            }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun log(job: Long): String {
        var c = connect("https://api.github.com/repos/$repo/actions/jobs/$job/logs", true)
        c.instanceFollowRedirects = false
        // The log is on another host, which must not receive the token
        if (c.responseCode in 301..308) c = connect(c.getHeaderField("Location"), false)
        check(c.responseCode == 200) { "The log is not available (${c.responseCode})." }
        return c.inputStream.bufferedReader().use { errorExcerpt(it.lineSequence()) }
    }

    private fun background(job: () -> Unit) {
        thread {
            runCatching(job).onFailure { e ->
                handler.post { Toast.makeText(activity, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun load() {
        handler.removeCallbacks(tick)
        background {
            val info = JSONObject(request("/runs/$run"))
            val jobs = JSONObject(request("/runs/$run/jobs?per_page=100")).getJSONArray("jobs")
            handler.post {
                if (!screen.isShowing) return@post
                val active = info.optString("status") != "completed"
                render(active, info.optString("conclusion"), jobs)
                if (active) handler.postDelayed(tick, if (github.signedIn) 10_000L else 90_000L)
            }
        }
    }

    private fun act(path: String, done: String) = background {
        request("/runs/$run/$path", post = true)
        handler.post {
            Toast.makeText(activity, done, Toast.LENGTH_LONG).show()
            handler.postDelayed(tick, 3_000)
        }
    }

    private fun state(item: JSONObject) =
        (if (item.optString("status") == "completed") item.optString("conclusion") else item.optString("status"))
            .replace('_', ' ')

    private fun tint(state: String) = when (state) {
        "success" -> ui.green
        "failure", "timed out" -> ui.danger
        "in progress", "queued", "waiting" -> ui.gold
        else -> ui.muted
    }

    private fun render(active: Boolean, result: String, jobs: JSONArray): Unit = with(ui) {
        body.removeAllViews()
        body.addView(label(title, 17, ink, strong), gap())
        body.addView(label(repo, 12, muted, mono), gap(4))
        if (github.signedIn) {
            if (active) body.addView(action("Cancel run", Icon.CLOSE) {
                dialog("Cancel this run?").setPositiveButton("Cancel run") { _, _ -> act("cancel", "Cancelling…") }
                    .setNegativeButton("Keep running", null).present(destructive = true)
            }, gap(12))
            else {
                if (result != "success") body.addView(action("Re-run failed jobs", Icon.SYNC, primary = true) {
                    act("rerun-failed-jobs", "Re-run started.")
                }, gap(12))
                body.addView(action("Re-run all jobs", Icon.SYNC) { act("rerun", "Re-run started.") }, gap(8))
            }
        }
        body.addView(link("Open on GitHub", Icon.BOOK) {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }, gap(8))
        if (jobs.length() == 0) body.addView(label("No jobs yet.", 14, muted), gap(16))
        for (i in 0 until jobs.length()) {
            val job = jobs.getJSONObject(i)
            val card = card()
            card.addView(label(job.optString("name"), 15, ink, strong), gap())
            card.addView(label(state(job), 13, tint(state(job))), gap(4))
            val steps = job.optJSONArray("steps") ?: JSONArray()
            for (n in 0 until steps.length()) {
                val step = steps.getJSONObject(n)
                val mark = when (state(step)) {
                    "success" -> "✓"
                    "failure" -> "✗"
                    "skipped" -> "–"
                    else -> "•"
                }
                card.addView(label("$mark  ${step.optString("name")}", 13,
                    if (state(step) == "success") ink else tint(state(step))), gap(8))
            }
            if (github.signedIn && state(job) in listOf("failure", "timed out")) {
                card.addView(link("Show error log", Icon.ALERT, danger) { showLog(job.getLong("id")) }, gap(8))
            }
            body.addView(card, gap(12))
        }
    }

    private fun showLog(job: Long) {
        Toast.makeText(activity, "Loading log…", Toast.LENGTH_SHORT).show()
        background {
            val text = log(job)
            handler.post {
                if (!screen.isShowing) return@post
                with(ui) {
                    val view = label(text, 12, ink, mono).apply { setTextIsSelectable(true) }
                    dialog("Error log").setView(scrolling(view))
                        .setPositiveButton("Copy") { _, _ ->
                            activity.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("log", text))
                        }.setNegativeButton("Close", null).present()
                }
            }
        }
    }
}
