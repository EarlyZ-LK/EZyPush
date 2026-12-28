package com.repopush

import android.app.Activity
import android.app.PendingIntent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.content.pm.PackageInstaller
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private var picked = listOf<Uri>()
    private var zip: Uri? = null
    private lateinit var chosen: LinearLayout

    private fun showChosen() {
        chosen.removeAllViews()
        fun row(label: String, remove: (() -> Unit)?) {
            val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(TextView(this).apply {
                text = label; textSize = 14f
                setTextColor(if (remove == null) color("#77777F", "#777F88") else color("#F2F2F2", "#111111"))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (remove != null) line.addView(TextView(this).apply {
                text = "\u2715"; textSize = 20f; contentDescription = "Remove $label"
                setTextColor(color("#FF7B72", "#CF222E")); setPadding(dp(14), dp(8), dp(8), dp(8))
                setOnClickListener { remove(); showChosen() }
            })
            chosen.addView(line, gap(6))
        }
        fun safeName(uri: Uri) = runCatching { nameOf(uri) }.getOrDefault("file")
        zip?.let { row("\uD83D\uDCE6 " + safeName(it)) { zip = null } }
        for (uri in picked) row("\uD83D\uDCC4 " + safeName(uri)) { picked = picked - uri }
        if (zip == null && picked.isEmpty()) row("No files chosen", null)
    }
    private lateinit var box: LinearLayout
    private lateinit var status: TextView
    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }

    private var dark = true
    private var nextId = 1000
    private lateinit var page: LinearLayout
    private lateinit var pages: List<LinearLayout>
    private lateinit var drawer: LinearLayout
    private var current = 0
    private var exportTo: (Uri) -> Unit = {}
    private var closeMenuOrGoHome: () -> Boolean = { false }

    private fun color(night: String, day: String) = Color.parseColor(if (dark) night else day)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(fill: Int, line: Int = fill) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(12).toFloat(); setStroke(dp(1), line)
    }
    private fun gap(top: Int = 10) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun section(title: String) {
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = shape(color("#0E0E10", "#FFFFFF"), color("#242428", "#E1E4E8"))
        }
        box.addView(TextView(this).apply {
            text = title; textSize = 16f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(color("#FFFFFF", "#111111"))
        })
        page.addView(box, gap(14))
    }

    private fun field(hint: String, saveAs: String? = null, lines: Int = 1) = EditText(this).also { e ->
        e.id = nextId++  // ids let Android keep typed text when the theme changes
        e.hint = hint
        e.textSize = 15f
        e.setTextColor(color("#F2F2F2", "#111111"))
        e.setHintTextColor(color("#77777F", "#777F88"))
        e.background = shape(color("#18181B", "#F6F8FA"), color("#2C2C31", "#D0D7DE"))
        e.setPadding(dp(12), dp(12), dp(12), dp(12))
        if (lines == 1) e.setSingleLine() else { e.minLines = lines; e.gravity = Gravity.TOP }
        saveAs?.let { key ->
            e.setText(prefs.getString(key, ""))
            if (key != "repo") e.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) =
                    prefs.edit().putString(key, s.toString()).apply()
            })
        }
        box.addView(e, gap())
    }

    private fun button(label: String, primary: Boolean = false, action: () -> Unit): Button = Button(this).also {
        it.text = label
        it.isAllCaps = false
        it.stateListAnimator = null
        it.setTextColor(if (primary) Color.WHITE else color("#F2F2F2", "#111111"))
        it.background = if (primary) shape(Color.parseColor("#2F6FEB")) else shape(color("#1F1F23", "#EEF1F4"))
        it.setOnClickListener { action() }
        box.addView(it, gap())
    }

    @Suppress("DEPRECATION")
    override fun onCreate(state: Bundle?) {
        dark = prefs.getBoolean("dark", true)
        setTheme(if (dark) android.R.style.Theme_DeviceDefault_NoActionBar
            else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        super.onCreate(state)
        System.setProperty("user.home", filesDir.path)
        val bg = color("#000000", "#F2F4F7")
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = if (dark) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        picked = state?.getStringArray("picked")?.map { Uri.parse(it) } ?: listOf()
        zip = state?.getString("zip")?.let { Uri.parse(it) }

        val names = listOf("Commit", "Settings", "App update", "Pull & compare", "Repo setup")
        pages = names.map { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), dp(20)) } }
        val ink = color("#FFFFFF", "#111111")
        fun label(value: String, size: Float) = TextView(this).apply {
            text = value; textSize = size; setTextColor(ink); setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val heading = label("", 20f).apply { typeface = Typeface.DEFAULT_BOLD }
        drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true; visibility = View.GONE
            setBackgroundColor(color("#0E0E10", "#FFFFFF")); setPadding(0, dp(16), 0, 0)
        }
        val scrim = View(this).apply { setBackgroundColor(0x99000000.toInt()); visibility = View.GONE }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroller = ScrollView(this).apply { addView(body) }
        fun open(show: Boolean) {
            drawer.visibility = if (show) View.VISIBLE else View.GONE
            scrim.visibility = drawer.visibility
        }
        fun show(i: Int) {
            current = i
            pages.forEachIndexed { n, p -> p.visibility = if (n == i) View.VISIBLE else View.GONE }
            heading.text = names[i]
            scroller.scrollTo(0, 0)
            open(false)
        }
        closeMenuOrGoHome = {
            when {
                drawer.visibility == View.VISIBLE -> { open(false); true }
                current != 0 -> { show(0); true }
                else -> false
            }
        }
        scrim.setOnClickListener { open(false) }
        drawer.addView(label("RepoPush", 22f).apply { typeface = Typeface.DEFAULT_BOLD })
        for (i in listOf(0, 4, 3, 1, 2)) drawer.addView(label(names[i], 17f).apply { setOnClickListener { show(i) } })
        drawer.addView(label("How to use", 17f).apply { setOnClickListener { open(false); showGuide() } })
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(label("\u2630", 24f).apply { contentDescription = "Menu"; setOnClickListener { open(true) } })
        bar.addView(heading)
        pages.forEach { body.addView(it) }
        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        screen.addView(bar)
        screen.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(FrameLayout(this).apply {
            addView(screen); addView(scrim); addView(drawer, FrameLayout.LayoutParams(dp(250), -1))
        })
        show(state?.getInt("page") ?: 0)
        page = pages[0]
        if (state == null && !prefs.getBoolean("guided", false)) showGuide()

        section("Repository")
        val repoName = field("Repository (owner/name)", "repo")
        fun typed() = repoName.text.toString().trim().removeSuffix(".git")
        fun saved() = (prefs.getStringSet("repos", null) ?: setOfNotNull(prefs.getString("repo", null))).toSet()
        fun save(n: String) {
            require(Regex("[\\w.-]+/[\\w.-]+").matches(n)) { "Enter the repository as owner/name" }
            prefs.edit().putStringSet("repos", saved() + n).putString("repo", n).apply()
        }
        repoName.visibility = View.GONE
        lateinit var repoButton: Button
        fun showRepo() { repoButton.text = "Repository: " + typed().ifEmpty { "choose" } }
        repoButton = button("") {
            val list = saved().sorted()
            if (list.isEmpty()) show(4)
            else android.app.AlertDialog.Builder(this).setTitle("Choose repository")
                .setItems(list.toTypedArray()) { _, i ->
                    prefs.edit().putString("repo", list[i]).apply()
                    repoName.setText(list[i])
                }.show()
        }
        showRepo()
        var lastRepo = typed()
        repoName.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                showRepo()
                if (typed() != lastRepo) {
                    lastRepo = typed()
                    picked = emptyList()
                    zip = null
                    if (::chosen.isInitialized) showChosen()
                }
            }
        })
        val repoCard = box
        page = pages[1]
        section("Appearance")
        box.addView(Switch(this).apply {
            text = "Dark mode"; textSize = 15f; isChecked = dark
            setTextColor(color("#F2F2F2", "#111111"))
            setOnCheckedChangeListener { view, on ->
                if (busy) { if (on != dark) view.isChecked = dark }
                else if (on != dark) { prefs.edit().putBoolean("dark", on).apply(); recreate() }
            }
        }, gap())
        box = repoCard
        page = pages[0]
        fun repo(): Repo {
            val n = repoName.text.toString().trim().removeSuffix(".git")
            save(n)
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

        section("Local repo")
        button("Clone") {
            val branch = prefs.getString(branchKey(), null)
            run { repo().cloneLocal(branch) }
        }
        button("Fetch") {
            val branch = prefs.getString(branchKey(), null)
            run { repo().fetch(branch) }
        }
        button("View files") {
            val branch = prefs.getString(branchKey(), null)
            run {
                val r = repo()
                r.cloneLocal(branch)
                val files = r.work.walkTopDown().onEnter { it.name != ".git" }.filter { it.isFile }
                    .map { it.relativeTo(r.work).invariantSeparatorsPath }.sorted().toList()
                check(files.isNotEmpty()) { "The local repository is empty." }
                runOnUiThread {
                    android.app.AlertDialog.Builder(this).setTitle("Local files")
                        .setItems(files.toTypedArray()) { _, i -> showFile(File(r.work, files[i]), files[i]) }
                        .setNegativeButton("Close", null).show()
                }
                "${files.size} local file(s)"
            }
        }
        section("Files")
        val folder = field("Folder in repo (blank = root)")
        button("Choose files") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 1)
        }
        button("Choose zip (keeps hidden files)") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE), 2)
        }
        chosen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(chosen, gap(6))
        showChosen()
        val strip = CheckBox(this).apply { id = nextId++; setTextColor(color("#F2F2F2", "#111111")); text = "Remove the zip's top folder"; isChecked = true }
        box.addView(strip)
        val path = field("Or write a file: path, e.g. notes/today.md")
        val content = field("File content (replaces the whole file)", lines = 6)
        section("Commit")
        button("Set commit author") {
            fun input(hint: String, key: String) = EditText(this).apply {
                this.hint = hint; setSingleLine(); setText(prefs.getString(key, ""))
            }
            val name = input("Your name", "author")
            val mail = input("Your email", "email")
            val form = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(20), 0, dp(20), 0); addView(name); addView(mail)
            }
            android.app.AlertDialog.Builder(this).setTitle("Commit author").setView(form)
                .setPositiveButton("Save") { _, _ ->
                    prefs.edit().putString("author", name.text.toString().trim())
                        .putString("email", mail.text.toString().trim()).apply()
                }
                .setNegativeButton("Cancel", null).show()
        }
        val message = field("Commit message")
        button("Preview changes") {
            val files = picked
            val archive = zip
            val stripTop = strip.isChecked
            val dir = folder.text.toString().trim().trim('/')
            val p = path.text.toString().trim()
            val text = content.text.toString()
            val branch = prefs.getString(branchKey(), null)
            run {
                require(files.isNotEmpty() || archive != null || p.isNotEmpty()) { "Choose files, a zip or a file path" }
                val result = repo().preview(branch) { root ->
                    archive?.let { unzip(it, root, dir, stripTop) }
                    for (uri in files) target(root, listOf(dir, nameOf(uri)).filter { it.isNotEmpty() }.joinToString("/"))
                        .outputStream().use { out -> contentResolver.openInputStream(uri)!!.use { it.copyTo(out) } }
                    if (p.isNotEmpty()) target(root, p).writeText(text)
                }
                runOnUiThread { showPreview(result) }
                "Preview ready. Nothing was pushed."
            }
        }
        fun doCommit(push: Boolean) {
            val files = picked
            val archive = zip
            val stripTop = strip.isChecked
            val dir = folder.text.toString().trim().trim('/')
            val p = path.text.toString().trim()
            val text = content.text.toString()
            val msg = message.text.toString().ifBlank { "Update from phone" }
            val who = prefs.getString("author", "")!!.ifBlank { "RepoPush" }
            val mail = prefs.getString("email", "")!!.ifBlank { "repopush@localhost" }
            val branch = prefs.getString(branchKey(), null)
            run {
                require(files.isNotEmpty() || archive != null || p.isNotEmpty()) { "Choose files, a zip or a file path" }
                val result = repo().commitAndPush(msg, who, mail, branch, push) { root ->
                    archive?.let { unzip(it, root, dir, stripTop) }
                    for (uri in files) target(root, listOf(dir, nameOf(uri)).filter { it.isNotEmpty() }.joinToString("/"))
                        .outputStream().use { out -> contentResolver.openInputStream(uri)!!.use { it.copyTo(out) } }
                    if (p.isNotEmpty()) target(root, p).writeText(text)
                }
                runOnUiThread { picked = emptyList(); zip = null; showChosen() }
                result
            }
        }
        fun onRepo(job: (Repo, String?) -> String) {
            val branch = prefs.getString(branchKey(), null)
            run { job(repo(), branch) }
        }
        button("Commit to local") { doCommit(false) }
        button("Compare with GitHub") {
            onRepo { r, b ->
                val result = r.pending(b)
                runOnUiThread { showPreview(result) }
                "Compare ready."
            }
        }
        button("Push", true) { onRepo { r, b -> r.push(b) } }
        button("Commit & push") { doCommit(true) }
        button("Discard local commits") {
            android.app.AlertDialog.Builder(this).setTitle("Discard local commits?")
                .setMessage("Unpushed commits on this branch will be lost.")
                .setPositiveButton("Discard") { _, _ -> onRepo { r, b -> r.discard(b) } }
                .setNegativeButton("Cancel", null).show()
        }
        page = pages[2]
        section("App update")
        box.addView(TextView(this).apply {
            text = "Installed version " + packageManager.getPackageInfo(packageName, 0).versionName
            setTextColor(color("#C9C9D1", "#333333"))
        }, gap())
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
        page = pages[3]
        section("Pull & compare")
        box.addView(TextView(this).apply {
            text = "Uses the repository and branch chosen on the Commit page."
            setTextColor(color("#C9C9D1", "#333333"))
        }, gap())
        val output = TextView(this).apply {
            id = nextId++; freezesText = true; textSize = 13f; typeface = Typeface.MONOSPACE
            setTextIsSelectable(true); setTextColor(color("#F2F2F2", "#111111"))
        }
        button("Pull", true) {
            val branch = prefs.getString(branchKey(), null)
            run {
                val text = repo().pull(branch)
                runOnUiThread { output.text = text }
                "Pull finished."
            }
        }
        button("Compare with branch") {
            val branch = prefs.getString(branchKey(), null)
            run {
                val r = repo()
                val list = r.branches()
                check(list.isNotEmpty()) { "No branches yet." }
                runOnUiThread {
                    android.app.AlertDialog.Builder(this).setTitle("Compare with")
                        .setItems(list.toTypedArray()) { _, i ->
                            run {
                                val text = r.compare(branch, list[i])
                                runOnUiThread { output.text = text }
                                "Compare finished."
                            }
                        }.show()
                }
                "Choose a branch."
            }
        }
        button("Save copy as zip") {
            val name = repoName.text.toString().trim().substringAfterLast('/').ifEmpty { "repo" }
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "$name.zip"), 3)
        }
        box.addView(output, gap())
        exportTo = { uri ->
            val branch = prefs.getString(branchKey(), null)
            run {
                val r = repo()
                r.pull(branch)
                ZipOutputStream(contentResolver.openOutputStream(uri, "wt")!!.buffered()).use { out ->
                    r.work.walkTopDown().onEnter { it.name != ".git" }.filter { it.isFile }.forEach { f ->
                        out.putNextEntry(ZipEntry(f.relativeTo(r.work).invariantSeparatorsPath))
                        f.inputStream().use { it.copyTo(out) }
                        out.closeEntry()
                    }
                }
                "Zip saved."
            }
        }

        page = pages[4]
        section("Add repository")
        val addName = field("owner/name")
        lateinit var list: LinearLayout
        fun dirOf(n: String) = File(filesDir, n.replace("/", "__"))
        fun select(n: String) {
            prefs.edit().putString("repo", n).apply()
            repoName.setText(n)
        }
        fun copyKey(n: String) = run {
            val k = Repo(filesDir, n).publicKey()
            runOnUiThread {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("key", k))
            }
            "Key for $n copied. Add it on GitHub: Settings > Deploy keys > Allow write access."
        }
        fun refresh() {
            list.removeAllViews()
            val card = box
            for (n in saved().sorted()) {
                list.addView(TextView(this).apply {
                    text = n; textSize = 15f; setTextColor(color("#F2F2F2", "#111111"))
                }, gap(14))
                val row = LinearLayout(this)
                box = row
                val copy = button("Copy key") { copyKey(n) }
                val edit = button("Edit") {
                    val input = EditText(this).apply { setSingleLine(); setText(n) }
                    if (!busy) android.app.AlertDialog.Builder(this).setTitle("Edit repository").setView(input)
                        .setPositiveButton("Save") { _, _ ->
                            val new = input.text.toString().trim().removeSuffix(".git")
                            if (new == n || busy) return@setPositiveButton
                            if (!Regex("[\\w.-]+/[\\w.-]+").matches(new) || new in saved() || dirOf(new).exists()) {
                                status.text = "Use a new name in the form owner/name"
                            } else if (dirOf(n).exists() && !dirOf(n).renameTo(dirOf(new))) {
                                status.text = "Could not rename"
                            } else {
                                File(dirOf(new), "work").deleteRecursively()
                                val branch = prefs.getString("branch:$n", null)
                                prefs.edit().putStringSet("repos", saved() - n + new)
                                    .putString("branch:$new", branch).remove("branch:$n").apply()
                                if (typed() == n) select(new)
                                status.text = "Renamed. The deploy key was kept."
                                refresh()
                            }
                        }
                        .setNegativeButton("Cancel", null).show()
                }
                val delete = button("Delete") {
                    if (!busy) android.app.AlertDialog.Builder(this).setTitle("Delete $n?")
                        .setMessage("Removes it, its deploy key and any unpushed commits from this phone. Nothing on GitHub is deleted. If this is the app update repo, updates will need a new key.")
                        .setPositiveButton("Delete") { _, _ ->
                            if (!busy) {
                                dirOf(n).deleteRecursively()
                                prefs.edit().putStringSet("repos", saved() - n).remove("branch:$n").apply()
                                if (typed() == n) select("")
                                status.text = "Deleted $n. Remove its key on GitHub too."
                                refresh()
                            }
                        }
                        .setNegativeButton("Cancel", null).show()
                }
                for (b in listOf(copy, edit, delete)) b.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                list.addView(row, gap(6))
                box = card
            }
        }
        button("Add repository", true) {
            val n = addName.text.toString().trim().removeSuffix(".git")
            try {
                save(n)
                repoName.setText(n)
                addName.setText("")
                refresh()
                status.text = "Added $n. Now tap Copy key."
            } catch (e: IllegalArgumentException) { status.text = e.message }
        }
        section("My repositories")
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(list)
        refresh()

        status = TextView(this).apply {
            textSize = 14f; setTextIsSelectable(true); maxLines = 5
            movementMethod = android.text.method.ScrollingMovementMethod()
            setTextColor(color("#C9C9D1", "#333333"))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setBackgroundColor(color("#0E0E10", "#FFFFFF"))
            text = state?.getString("status") ?: "Ready"
        }
        screen.addView(status, LinearLayout.LayoutParams(-1, -2))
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

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putStringArray("picked", picked.map { it.toString() }.toTypedArray())
        out.putString("zip", zip?.toString())
        out.putInt("page", current)
        out.putString("status", status.text.toString())
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (!closeMenuOrGoHome()) super.onBackPressed()
    }

    /** Change list with a badge per file: green + is new, amber dot is modified. */
    private fun showPreview(result: String) {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        fun text(value: CharSequence) = TextView(this).apply {
            text = value; textSize = 14f; setTextColor(color("#F2F2F2", "#111111"))
        }
        val lines = result.lines()
        for (line in lines.take(301)) {
            if (!line.contains('\t')) { list.addView(text(line), gap(4)); continue }
            val added = line.startsWith("A")
            val deleted = line.startsWith("D")
            val tint = if (added) color("#3FB950", "#1A7F37")
                else if (deleted) color("#FF7B72", "#CF222E") else color("#D29922", "#9A6700")
            val badge = text(if (added) "+" else if (deleted) "\u2212" else "\u2022").apply {
                gravity = Gravity.CENTER; includeFontPadding = false; setTextColor(tint)
                typeface = Typeface.DEFAULT_BOLD
                contentDescription = if (added) "New file" else if (deleted) "Deleted file" else "Modified file"
                background = shape(Color.TRANSPARENT, tint).apply { cornerRadius = dp(5).toFloat() }
            }
            val path = line.substringAfter('\t')
            val name = android.text.SpannableString(path)
            name.setSpan(android.text.style.ForegroundColorSpan(color("#8B8B93", "#6E7781")),
                0, path.lastIndexOf('/') + 1, 0)
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(text(name), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(badge, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(10) })
            row.setOnClickListener { showText(path, patches[path] ?: "No preview for this file", true) }
            row.minimumHeight = dp(36)
            list.addView(row, gap(6))
        }
        if (lines.size > 301) list.addView(text("And ${lines.size - 301} more"), gap())
        android.app.AlertDialog.Builder(this).setTitle("Changes")
            .setView(ScrollView(this).apply { addView(list) })
            .setPositiveButton("Close", null).show()
    }

    private fun showText(title: String, value: String, diff: Boolean) {
        val out = android.text.SpannableStringBuilder()
        for (line in value.lineSequence().take(1500)) {
            val start = out.length
            out.append(line).append('\n')
            val tint = when {
                !diff -> null
                line.startsWith("+") -> color("#3FB950", "#1A7F37")
                line.startsWith("-") -> color("#FF7B72", "#CF222E")
                line.startsWith("@@") -> color("#58A6FF", "#0969DA")
                else -> null
            }
            if (tint != null) out.setSpan(android.text.style.ForegroundColorSpan(tint), start, out.length, 33)
        }
        val body = TextView(this).apply {
            text = out; textSize = 12f; typeface = Typeface.MONOSPACE; setTextIsSelectable(true)
            setTextColor(color("#F2F2F2", "#111111")); setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        android.app.AlertDialog.Builder(this).setTitle(title)
            .setView(ScrollView(this).apply { addView(HorizontalScrollView(this@MainActivity).apply { addView(body) }) })
            .setPositiveButton("Close", null).show()
    }

    private fun showFile(file: File, name: String) {
        val bytes = file.inputStream().use { input ->
            val buffer = ByteArray(100_000)
            var size = 0
            while (size < buffer.size) {
                val n = input.read(buffer, size, buffer.size - size)
                if (n < 0) break
                size += n
            }
            buffer.copyOf(size)
        }
        val value = if (bytes.contains(0.toByte())) "Binary file, ${file.length()} bytes"
            else String(bytes) + if (file.length() > bytes.size) "\n[cut off]" else ""
        showText(name, value, false)
    }

    private fun showGuide() {
        android.app.AlertDialog.Builder(this).setTitle("How to use RepoPush")
            .setMessage(listOf(
                "1. On Commit, tap Set commit author.",
                "2. Open \u2630 > Repo setup and add your repository as owner/name.",
                "3. Tap Copy key. On GitHub open the repo > Settings > Deploy keys, add it and tick Allow write access. Each repo needs its own key.",
                "4. Choose files or a zip, or write a file.",
                "5. Add a commit message and tap Commit & push. The result shows at the bottom.",
                "Use Branch to switch branches and Repository to move between repos."
            ).joinToString("\n\n"))
            .setPositiveButton("Got it") { _, _ -> prefs.edit().putBoolean("guided", true).apply() }
            .show()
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
        if (req == 3) {
            data.data?.let(exportTo)
            return
        }
        if (req == 2) {
            zip = data.data
            showChosen()
            status.text = "Zip chosen"
            return
        }
        val clip = data.clipData
        picked = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        showChosen()
        status.text = "${picked.size} file(s) chosen"
    }
}
