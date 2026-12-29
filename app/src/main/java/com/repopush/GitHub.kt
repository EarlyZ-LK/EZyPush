package com.repopush

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** GitHub App user sign-in with the device flow. Call network methods off the main thread. */
class GitHub(context: Context) {
    val avatar = java.io.File(context.filesDir, "avatar")
    private val prefs = context.getSharedPreferences("github", Context.MODE_PRIVATE)

    class Code(val device: String, val user: String, val url: String, val interval: Int, val expires: Long)

    var clientId: String
        get() = prefs.getString("client", null) ?: BuildConfig.CLIENT_ID
        set(value) = prefs.edit().putString("client", value).apply()
    var slug: String
        get() = prefs.getString("slug", null) ?: BuildConfig.APP_SLUG
        set(value) = prefs.edit().putString("slug", value).apply()

    val signedIn get() = prefs.contains("access")
    val login get() = prefs.getString("login", "").orEmpty()
    val repos: List<String> get() = prefs.getStringSet("repos", null).orEmpty().sortedBy { it.lowercase() }
    /** Null when GitHub has not told us, for example for deploy key repositories. */
    fun visibility(name: String): String? {
        val hidden = prefs.getStringSet("private", null) ?: return null
        if (!covers(name)) return null
        return if (name.lowercase() in hidden) "Private" else "Public"
    }
    fun covers(name: String) = signedIn && repos.any { it.equals(name, true) }

    fun start(): Code {
        val r = post("device/code", "client_id" to clientId)
        check(r.has("device_code")) { problem(r) }
        return Code(r.getString("device_code"), r.getString("user_code"), r.getString("verification_uri"),
            r.optInt("interval", 5), System.currentTimeMillis() + r.optLong("expires_in", 900) * 1000)
    }

    /** Waits until the code is entered on GitHub. Returns false if cancelled. */
    fun await(code: Code, cancelled: () -> Boolean, report: (String) -> Unit): Boolean {
        var interval = code.interval
        while (System.currentTimeMillis() < code.expires) {
            Thread.sleep(interval * 1000L)
            if (cancelled()) return false
            val r = try {
                post("oauth/access_token", "client_id" to clientId, "device_code" to code.device,
                    "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")
            } catch (e: Exception) {
                // Paused network or a GitHub server error: say so and keep trying
                report("Can’t reach GitHub, retrying… (${e.message ?: e.javaClass.simpleName})")
                continue
            }
            if (cancelled()) return false
            if (r.has("access_token")) {
                store(r)
                return true
            }
            when (r.optString("error")) {
                "authorization_pending" -> report("Waiting for approval on GitHub…")
                "slow_down" -> interval = r.optInt("interval", interval + 5)
                else -> error(problem(r))
            }
        }
        error("The code expired. Sign in again.")
    }

    /** A usable access token, refreshed when it is about to expire. */
    fun token(): String = synchronized(LOCK) {
        check(signedIn) { "Sign in with GitHub first." }
        val expires = prefs.getLong("expires", 0)
        if (expires != 0L && System.currentTimeMillis() > expires - 5 * 60_000) {
            val r = post("oauth/access_token", "client_id" to clientId,
                "grant_type" to "refresh_token", "refresh_token" to open("refresh"))
            if (!r.has("access_token")) {
                if (r.optString("error") == "bad_refresh_token") signOut()
                error("Sign in with GitHub again. " + problem(r))
            }
            store(r)
        }
        open("access")
    }

    /** Reloads the account name and the repositories the GitHub App is installed on. */
    fun refresh(): List<String> {
        val user = get("user")
        val name = user.getString("login")
        // The picture is optional, so a failed download never breaks sign-in
        runCatching {
            val c = URL(user.getString("avatar_url") + "&s=192").openConnection()
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            val bytes = c.getInputStream().use { it.readBytes() }
            avatar.writeBytes(bytes)
        }
        val found = mutableSetOf<String>()
        val hidden = mutableSetOf<String>()
        val installs = get("user/installations?per_page=100").getJSONArray("installations")
        for (i in 0 until installs.length()) {
            val id = installs.getJSONObject(i).getLong("id")
            var page = 1
            do {
                val list = get("user/installations/$id/repositories?per_page=100&page=$page").getJSONArray("repositories")
                for (n in 0 until list.length()) {
                    val repo = list.getJSONObject(n)
                    found.add(repo.getString("full_name"))
                    if (repo.optBoolean("private")) hidden.add(repo.getString("full_name").lowercase())
                }
                page++
            } while (list.length() == 100)
        }
        prefs.edit().putString("login", name).putStringSet("repos", found).putStringSet("private", hidden).apply()
        return repos
    }

    fun signOut() {
        avatar.delete()
        prefs.edit().remove("access").remove("refresh").remove("expires").remove("login").remove("repos").remove("private").apply()
    }

    private fun store(r: JSONObject) {
        val life = r.optLong("expires_in", 0)
        prefs.edit().putString("access", seal(r.getString("access_token")))
            .putString("refresh", seal(r.optString("refresh_token")))
            .putLong("expires", if (life == 0L) 0L else System.currentTimeMillis() + life * 1000)
            .apply()
    }

    private fun problem(r: JSONObject) =
        r.optString("error_description").ifEmpty { r.optString("error").ifEmpty { "GitHub refused the request. Check the Client ID." } }

    private fun post(path: String, vararg form: Pair<String, String>): JSONObject {
        val body = form.joinToString("&") { it.first + "=" + URLEncoder.encode(it.second, "UTF-8") }
        return send("https://github.com/login/$path") {
            requestMethod = "POST"
            connectTimeout = 10_000 // a stalled poll must not hold up sign-in
            readTimeout = 10_000
            doOutput = true
            outputStream.use { it.write(body.toByteArray()) }
        }
    }

    private fun get(path: String): JSONObject {
        val token = token()
        return send("https://api.github.com/$path") { setRequestProperty("Authorization", "Bearer $token") }
    }

    private fun send(url: String, setup: HttpURLConnection.() -> Unit): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 20_000
            c.setRequestProperty("Accept", if (url.startsWith("https://api.")) "application/vnd.github+json" else "application/json")
            c.setRequestProperty("User-Agent", "EZyPush")
            c.setup()
            val status = c.responseCode
            val text = (if (status < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            check(json != null && (status < 400 || json.has("error"))) {
                "GitHub error $status. ${json?.optString("message").orEmpty()}"
            }
            return json!!
        } finally {
            c.disconnect()
        }
    }

    // Tokens are encrypted with a key that never leaves the Android Keystore.
    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("github", null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("github",
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun seal(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    private fun open(name: String): String {
        val data = Base64.decode(prefs.getString(name, ""), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, data, 0, 12))
        }
        return String(cipher.doFinal(data, 12, data.size - 12))
    }

    private companion object { val LOCK = Any() }
}
