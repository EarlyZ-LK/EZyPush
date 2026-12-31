package com.repopush

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Updates come from the latest published GitHub release only. Call off the main thread. */
class Update(private val repo: String, private val github: GitHub) {
    class Release(val version: String, val url: String)

    // A private repo needs sign-in access; a public one needs nothing
    private val signIn = github.covers(repo)

    private fun open(url: String, type: String, auth: Boolean): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = !auth || url.contains("/releases/latest")
            setRequestProperty("Accept", type)
            setRequestProperty("User-Agent", "EZyPush")
            if (auth) setRequestProperty("Authorization", "Bearer ${github.token()}")
        }

    /** The latest release if it is newer than the installed version. */
    fun newer(installed: String): Release? {
        val c = open("https://api.github.com/repos/$repo/releases/latest", "application/vnd.github+json", signIn)
        val status = c.responseCode
        val body = if (status == 200) c.inputStream.bufferedReader().use { it.readText() } else ""
        return latestRelease(status, body, installed, signIn)
    }

    fun download(release: Release, file: File): File {
        var c = open(release.url, "application/octet-stream", signIn)
        // Never forward the token to the download host
        if (c.responseCode in 301..308) c = open(c.getHeaderField("Location"), "application/octet-stream", false)
        check(c.responseCode == 200) { "Download failed: ${c.responseCode}" }
        c.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
        return file
    }
}

/** Null only after a successful comparison shows nothing newer. */
internal fun latestRelease(status: Int, body: String, installed: String, signIn: Boolean): Update.Release? {
    check(status != 404) { "No release found. Check the repository name, your access and its published releases." }
    check(status == 200) { "GitHub error $status. Try again later." }
    val json = JSONObject(body)
    val version = json.getString("tag_name").removePrefix("v")
    if (!isNewer(version, installed)) return null
    val assets = json.getJSONArray("assets")
    for (i in 0 until assets.length()) {
        val asset = assets.getJSONObject(i)
        if (asset.getString("name").endsWith(".apk", true))
            return Update.Release(version, asset.getString(if (signIn) "url" else "browser_download_url"))
    }
    error("Release $version has no APK attached.")
}

private fun isNewer(a: String, b: String): Boolean {
    fun parts(v: String) = v.split(Regex("\\D+")).mapNotNull { it.toIntOrNull() }
    val x = parts(a)
    val y = parts(b)
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
        if (d != 0) return d > 0
    }
    return false
}

/** Runs the check first, so a failed one never replaces what was saved. */
internal fun <T> saveAfterCheck(check: () -> T, save: () -> Unit): T = check().also { save() }
