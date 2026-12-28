package com.repopush

import android.app.Activity
import android.app.PendingIntent
import android.content.pm.PackageInstaller
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.*
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private var picked = listOf<Uri>()
    private var zip: Uri? = null
    private lateinit var box: LinearLayout
    private lateinit var status: TextView
    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }

    private fun field(hint: String, saveAs: String? = null, lines: Int = 1) = EditText(this).also { e ->
        e.hint = hint
        if (lines == 1) e.setSingleLine() else e.minLines = lines
        saveAs?.let { e.setText(prefs.getString(it, "")); e.tag = it }
        box.addView(e)
    }

    private fun button(label: String, action: () -> Unit): Button = Button(this).also {
        it.text = label
        it.setOnClickListener { action() }
        box.addView(it)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        System.setProperty("user.home", filesDir.path)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(box) })

        val repoName = field("Repository (owner/name)", "repo")
        val author = field("Your name", "author")
        val email = field("Your email", "email")
        fun repo(): Repo {
            val n = repoName.text.toString().trim().removeSuffix(".git")
            require(Regex("[\\w.-]+/[\\w.-]+").matches(n)) { "Enter the repository as owner/name" }
            prefs.edit().putString("repo", n).putString("author", author.text.toString())
                .putString("email", email.text.toString()).apply()
            return Repo(filesDir, n)
        }

        lateinit var branchButton: Button
        fun branchKey() = "branch:" + repoName.text.toString().trim().removeSuffix(".git")
        fun showBranch() { branchButton.text = "Branch: " + (prefs.getString(branchKey(), null) ?: "default") }
        branchButton = button("") {
            run {
                val r = repo()
                val list = r.branches()
                check(list.isNotEmpty()) { "No branches yet. Make the first commit." }
                runOnUiThread {
                    android.app.AlertDialog.Builder(this).setTitle("Switch branch")
                        .setItems(list.toTypedArray()) { _, i ->
                            prefs.edit().putString("branch:" + r.name, list[i]).apply()
                            showBranch()
                            status.text = "Switched to " + list[i]
                        }.show()
                }
                "Found ${list.size} branch(es)."
            }
        }
        showBranch()
        repoName.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = showBranch()
        })

        button("Copy deploy key") {
            run {
                val k = repo().publicKey()
                runOnUiThread {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("key", k))
                }
                "Public key copied. Add it in the repo: Settings > Deploy keys > Allow write access."
            }
        }
        val folder = field("Folder in repo (blank = root)")
        button("Choose files") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 1)
        }
        button("Choose zip (keeps hidden files)") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE), 2)
        }
        val strip = CheckBox(this).apply { text = "Remove the zip's top folder"; isChecked = true }
        box.addView(strip)
        val path = field("Or write a file: path, e.g. notes/today.md")
        val content = field("File content (replaces the whole file)", lines = 6)
        val message = field("Commit message")
        button("Commit & push") {
            val files = picked
            val archive = zip
            val stripTop = strip.isChecked
            val dir = folder.text.toString().trim().trim('/')
            val p = path.text.toString().trim()
            val text = content.text.toString()
            val msg = message.text.toString().ifBlank { "Update from phone" }
            val who = author.text.toString().ifBlank { "RepoPush" }
            val mail = email.text.toString().ifBlank { "repopush@localhost" }
            val branch = prefs.getString(branchKey(), null)
            run {
                require(files.isNotEmpty() || archive != null || p.isNotEmpty()) { "Choose files, a zip or a file path" }
                val result = repo().commitAndPush(msg, who, mail, branch) { root ->
                    archive?.let { unzip(it, root, dir, stripTop) }
                    for (uri in files) target(root, listOf(dir, nameOf(uri)).filter { it.isNotEmpty() }.joinToString("/"))
                        .outputStream().use { out -> contentResolver.openInputStream(uri)!!.use { it.copyTo(out) } }
                    if (p.isNotEmpty()) target(root, p).writeText(text)
                }
                runOnUiThread { picked = emptyList(); zip = null }
                result
            }
        }
        val source = field("App update repo (owner/name)", "update")
        button("Update app") {
            val n = source.text.toString().trim()
            run {
                require(Regex("[\\w.-]+/[\\w.-]+").matches(n)) { "Enter the app's repo as owner/name" }
                prefs.edit().putString("update", n).apply()
                @Suppress("DEPRECATION")
                val installed = packageManager.getPackageInfo(packageName, 0).versionCode
                val apk = Repo(filesDir, n).fetchUpdate(File(cacheDir, "update"), installed)
                if (apk == null) "Already up to date." else { install(apk); "Confirm the update when asked." }
            }
        }
        status = TextView(this).apply { textSize = 15f; setTextIsSelectable(true) }
        box.addView(status)
    }

    private fun install(apk: File) {
        val installer = packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        installer.openSession(id).use { session ->
            session.openWrite("apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val back = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction("install"),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(back.intentSender)
        }
    }

    @Suppress("DEPRECATION")
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.action != "install") return
        val code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION)
            startActivity(intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        else if (code != PackageInstaller.STATUS_SUCCESS)
            status.text = "Update failed: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
    }

    private fun eachEntry(uri: Uri, action: (String, ZipInputStream) -> Unit) {
        ZipInputStream(contentResolver.openInputStream(uri)!!.buffered()).use { z ->
            while (true) {
                val entry = z.nextEntry ?: break
                val parts = entry.name.split("/")
                if (!entry.isDirectory && parts[0] != "__MACOSX" && parts.none { it.equals(".git", true) })
                    action(entry.name, z)
            }
        }
    }

    private fun unzip(uri: Uri, root: File, dir: String, stripTop: Boolean) {
        val names = mutableListOf<String>()
        eachEntry(uri) { name, _ -> names.add(name) }
        require(names.isNotEmpty()) { "No files found in that zip" }
        val top = names[0].substringBefore('/') + "/"
        // A hidden top folder such as .github is real content, so keep it
        val prefix = if (stripTop && !top.startsWith(".") && names.all { it.startsWith(top) }) top else ""
        eachEntry(uri) { name, z ->
            val path = listOf(dir, name.removePrefix(prefix)).filter { it.isNotEmpty() }.joinToString("/")
            target(root, path).outputStream().use { z.copyTo(it) }
        }
    }

    /** Keeps writes inside the repo and away from .git */
    private fun target(root: File, path: String): File {
        val f = File(root, path).canonicalFile
        val rel = f.path.removePrefix(root.canonicalPath + "/")
        require(rel != f.path && rel.split("/").none { it.equals(".git", true) }) { "Bad path: $path" }
        f.parentFile!!.mkdirs()
        return f
    }

    private fun nameOf(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "file"

    private var busy = false
    private fun run(job: () -> String) {
        if (busy) return
        busy = true
        status.text = "Working…"
        thread {
            val out = try { job() } catch (e: Throwable) {
                "Failed: " + generateSequence(e) { it.cause }.mapNotNull { it.message }.distinct().joinToString("\n")
            }
            runOnUiThread { busy = false; status.text = out }
        }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (res != RESULT_OK || data == null) return
        if (req == 2) {
            zip = data.data
            status.text = "Selected zip: " + (zip?.let { nameOf(it) } ?: "none")
            return
        }
        val clip = data.clipData
        picked = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        status.text = "Selected: " + picked.joinToString { nameOf(it) }
    }
}
