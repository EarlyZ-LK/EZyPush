package com.repopush

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.BitmapDrawable
import android.view.ViewOutlineProvider
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private data class CommitDraft(
        val files: List<Uri> = emptyList(),
        val fileNames: Map<Uri, String> = emptyMap(),
        val zip: Uri? = null,
        val folder: String = "",
        val path: String = "",
        val content: String = "",
        val message: String = "",
        val writing: Boolean = false,
        val stripTop: Boolean = true,
        val writtenFileExcluded: Boolean = false
    )

    private data class PreparedInputs(
        val directory: File,
        val files: List<StagedFile>,
        val destinations: List<String>,
        val repository: String,
        val branch: String?,
        val draft: CommitDraft,
        val message: String,
        val author: String,
        val email: String,
        val push: Boolean,
        val preview: Boolean
    )

    private enum class Page(val title: String, val icon: Icon) {
        COMMIT("Commit", Icon.COMMIT), SETTINGS("Settings", Icon.SETTINGS),
        UPDATE("App update", Icon.DOWNLOAD), SYNC("Sync", Icon.SYNC), REPOS("Repos", Icon.REPO)
    }

    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
    private lateinit var ui: Ui
    private lateinit var pages: Map<Page, LinearLayout>
    private lateinit var scroller: ScrollView
    private lateinit var nav: LinearLayout
    private lateinit var bar: LinearLayout
    private lateinit var author: Button
    private lateinit var notice: LinearLayout
    private lateinit var status: TextView
    private lateinit var spinner: ProgressBar
    private lateinit var noticeIcon: TextView
    private lateinit var dismissNotice: Button
    private val github by lazy { GitHub(this) }
    private lateinit var account: LinearLayout
    private var signingIn = false
    private var current = Page.COMMIT
    private lateinit var syncStatus: TextView
    private var busy = false
    private var failed = false

    private var selected = ""
    private val branch get() = prefs.getString("branch:$selected", null)
    private val drafts = DraftVault<CommitDraft>()
    private var checkedOutRepository = ""
    private var checkedOutBranch: String? = null
    private lateinit var repoList: LinearLayout
    private lateinit var output: TextView
    private lateinit var chosen: LinearLayout
    private lateinit var strip: CheckBox
    private lateinit var folder: EditText
    private lateinit var editor: LinearLayout
    private lateinit var path: EditText
    private lateinit var content: EditText
    private lateinit var message: EditText
    private lateinit var write: Button
    private var picked = listOf<Uri>()
    private var renamedFiles = emptyMap<Uri, String>()
    private var zip: Uri? = null
    private var writtenFileExcluded = false
    private var staged: File? = null

    @Suppress("DEPRECATION")
    override fun onCreate(state: Bundle?) {
        val dark = prefs.getBoolean("dark", true)
        setTheme(if (dark) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(state)
        System.setProperty("user.home", filesDir.path)
        // Remove import copies left behind if the app was closed during a review
        if (state == null) cacheDir.listFiles()?.filter { it.name.startsWith("ezypush-import-") }
            ?.forEach { it.deleteRecursively() }
        ui = Ui(this, dark)
        window.statusBarColor = ui.canvas
        window.navigationBarColor = ui.surface
        window.decorView.systemUiVisibility = if (dark) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        selected = prefs.getString("repo", "").orEmpty().trim().removeSuffix(".git")
        picked = state?.getStringArray("picked")?.map { Uri.parse(it) }.orEmpty()
        zip = state?.getString("zip")?.let(Uri::parse)
        pages = Page.entries.associateWith { ui.column() }
        makeShell()
        buildCommit(state?.getBoolean("writing") == true)
        if (selected.isEmpty()) {
            loadDraft(UNASSIGNED_DRAFT_KEY, null)?.let {
                restoreDraft(it)
                showChosen()
            }
        } else {
            loadDraft(selected, branch)?.let {
                restoreDraft(it)
                showChosen()
            }
        }
        buildSync()
        buildRepos()
        buildSettings()
        buildUpdate()
        showPage(Page.entries.getOrNull(state?.getInt("page") ?: 0) ?: Page.COMMIT)
        state?.getString("status")?.takeUnless { it == "Ready" }?.let {
            notifyUser(it, state.getBoolean("failed"))
        }
        if (state == null) showLoading()
        if (state == null && !prefs.getBoolean("guided", false)) showGuide()
        if (state == null) checkOnLaunch()
        // Signed in before pictures were added: fetch it once
        if (github.signedIn && !github.avatar.exists()) thread {
            runCatching { github.refresh() }
            postResult { showAuthor() }
        }
    }

    /** Branded cover shown on a fresh start, then faded away. */
    private fun showLoading() = with(ui) {
        val cover = column().apply {
            gravity = Gravity.CENTER
            setBackgroundColor(canvas)
            isClickable = true // nothing underneath can be tapped yet
        }
        val logo = android.widget.ImageView(this@MainActivity).apply {
            setImageResource(applicationInfo.icon)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        cover.addView(logo, LinearLayout.LayoutParams(dp(96), dp(96)))
        cover.addView(heading("EZyPush", 26), gap(16, -2))
        cover.addView(android.widget.ProgressBar(this@MainActivity).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(green)
            contentDescription = "Loading"
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { topMargin = dp(28) })
        addContentView(cover, android.view.ViewGroup.LayoutParams(-1, -1))
        cover.postDelayed({
            cover.animate().alpha(0f).setDuration(200).withEndAction {
                (cover.parent as? android.view.ViewGroup)?.removeView(cover)
            }.start()
        }, 700)
        Unit
    }

    private fun makeShell() = with(ui) {
        val screen = column().apply {
            setBackgroundColor(canvas)
            isFocusableInTouchMode = true
        }
        bar = row()
        bar.addView(icon(Icon.BRANCH, onAccent, 22).apply {
            background = shape(accent, radius = 10)
        }, LinearLayout.LayoutParams(dp(34), dp(34)))
        bar.addView(label("EZyPush", 21, ink, brand).apply { letterSpacing = -0.045f }, weight(10))
        bar.addView(iconButton(Icon.HELP, "How to use", muted) { showGuide() })
        author = button("", green) { accountMenu() }.apply {
            contentDescription = "Set commit author"
            background = interactive(tint, radius = 28)
            minimumWidth = dp(48)
        }
        showAuthor()
        bar.addView(author, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
        screen.addView(bar, gap())
        val body = column()
        pages.values.forEach { body.addView(it, gap()) }
        scroller = ScrollView(this@MainActivity).apply {
            addView(body)
            isVerticalScrollBarEnabled = false
        }
        screen.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))

        notice = row().apply {
            setPadding(dp(12), 0, 0, 0)
            visibility = View.GONE
        }
        noticeIcon = icon(Icon.CHECK, green, 18)
        spinner = ProgressBar(this@MainActivity).apply { indeterminateTintList = ColorStateList.valueOf(green) }
        notice.addView(spinner, LinearLayout.LayoutParams(dp(20), dp(20)))
        notice.addView(noticeIcon)
        status = label("", 14).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setTextIsSelectable(true)
            setPadding(0, dp(10), 0, dp(10))
            movementMethod = android.text.method.ScrollingMovementMethod()
        }
        notice.addView(status, weight(10))
        dismissNotice = iconButton(Icon.CLOSE, "Dismiss status", muted) {
            notice.visibility = View.GONE
        }
        notice.addView(dismissNotice)
        screen.addView(notice, gap())
        nav = row().apply { setBackgroundColor(surface) }
        for (page in listOf(Page.COMMIT, Page.SYNC, Page.REPOS, Page.SETTINGS)) {
            val tab = button(page.title) { showPage(page) }.apply {
                tag = page
                contentDescription = page.title
                textSize = 13f
                setPadding(0, dp(5), 0, dp(5))
                setLineSpacing(dp(4).toFloat(), 1f)
            }
            nav.addView(tab, weight(if (nav.childCount == 0) 0 else 8, -1))
        }
        screen.addView(View(this@MainActivity).apply { setBackgroundColor(line) }, gap().apply { height = dp(1) })
        screen.addView(nav, gap())
        setContentView(screen)
        resize(resources.configuration)
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        resize(config)
    }

    private fun resize(config: Configuration) = with(ui) {
        val gutter = maxOf(16, (config.screenWidthDp - 620) / 2)
        pages.values.forEach { it.setPadding(dp(gutter), dp(8), dp(gutter), dp(24)) }
        bar.setPadding(dp(gutter), dp(6), dp(gutter), dp(6))
        nav.setPadding(dp(gutter - 4), dp(6), dp(gutter - 4), dp(6))
        notice.setPadding(dp(gutter), 0, dp(gutter - 8), 0)
        status.maxLines = if (config.screenHeightDp < 460 || config.fontScale > 1.4f) 2 else 4
        updateNav()
    }

    private fun updateNav() = with(ui) {
        val config = resources.configuration
        val compact = config.screenHeightDp < 460 && config.screenWidthDp >= 500
        val available = (dp(config.screenWidthDp) - nav.paddingLeft - nav.paddingRight -
            dp(8) * (nav.childCount - 1)) / nav.childCount
        // Keep labels on one line even at large system font scales.
        val sample = nav.getChildAt(0) as Button
        sample.textSize = 13f
        val widest = sample.paint.measureText(Page.SETTINGS.title)
        val room = available - dp(if (compact) 36 else 8)
        val size = sample.textSize * minOf(1f, room.coerceAtLeast(dp(40)) / widest)
        for (i in 0 until nav.childCount) {
            val tab = nav.getChildAt(i) as Button
            val page = tab.tag as Page
            val active = current == page || (current == Page.UPDATE && page == Page.SETTINGS)
            val color = if (active) green else muted
            tab.isSelected = active
            tab.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            tab.setTextColor(color)
            tab.background = interactive(if (active) tint else Color.TRANSPARENT, radius = 14)
            tab.minimumHeight = dp(if (compact) 48 else 56)
            tab.text = if (compact) withIcon(page.icon, page.title, color)
                else stackedIcon(page.icon, page.title, color)
        }
    }

    private fun showPage(page: Page) {
        currentFocus?.let {
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
            it.clearFocus()
        }
        if (current != page) pages.getValue(page).run {
            alpha = 0f
            animate().alpha(1f).setDuration(140).start()
        }
        current = page
        pages.forEach { (key, view) -> view.visibility = if (page == key) View.VISIBLE else View.GONE }
        scroller.scrollTo(0, 0)
        updateNav()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (current) {
            Page.UPDATE -> showPage(Page.SETTINGS)
            Page.COMMIT -> super.onBackPressed()
            else -> showPage(Page.COMMIT)
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        saveDraft()
        out.putStringArray("picked", picked.map { it.toString() }.toTypedArray())
        out.putString("zip", zip?.toString())
        out.putBoolean("writing", editor.visibility == View.VISIBLE)
        out.putInt("page", current.ordinal)
        if (notice.visibility == View.VISIBLE && !busy) {
            out.putString("status", status.text.toString())
            out.putBoolean("failed", failed)
        }
    }

    override fun onDestroy() {
        if (::folder.isInitialized && ::message.isInitialized) saveDraft()
        dropStaging()
        super.onDestroy()
    }

    private fun notifyUser(value: String, error: Boolean = false) = with(ui) {
        failed = error
        notice.background = shape(raised, radius = 0)
        status.setTextColor(if (error) danger else ink)
        status.text = value
        status.scrollTo(0, 0)
        noticeIcon.text = if (error) Icon.ALERT.glyph else Icon.CHECK.glyph
        noticeIcon.setTextColor(if (error) danger else green)
        noticeIcon.visibility = if (busy) View.GONE else View.VISIBLE
        spinner.visibility = if (busy) View.VISIBLE else View.GONE
        dismissNotice.visibility = if (busy) View.INVISIBLE else View.VISIBLE
        notice.visibility = View.VISIBLE
    }

    private fun setWorking(working: Boolean) {
        if (!working) refreshStatus()
        busy = working
        fun setEnabled(view: View) {
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) setEnabled(view.getChildAt(index))
            } else if (view is Button || view is EditText) {
                view.isEnabled = !working
                view.alpha = if (working) 0.55f else 1f
            }
        }
        pages.values.forEach(::setEnabled)
        setEnabled(author)
    }

    private fun postResult(update: () -> Unit) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) update()
        }
    }

    private fun perform(progress: String, job: () -> String) {
        if (busy) return
        val signedInBefore = github.signedIn
        setWorking(true)
        notifyUser(progress)
        thread {
            val result = runCatching(job)
            postResult {
                setWorking(false)
                if (signedInBefore != github.signedIn) refreshRepos()
                result.fold({ record(progress, it); notifyUser(it) }, { error ->
                    val causes = generateSequence(error) { it.cause }.toList()
                    val detail = (causes.mapNotNull { it.message } +
                        causes.flatMap { it.suppressed.mapNotNull { suppressed -> suppressed.message } })
                        .distinct().joinToString("\n").ifBlank { error.javaClass.simpleName }
                    record(progress, "Failed: $detail")
                    val hint = when {
                        detail.contains("Auth", true) || detail.contains("not authorized", true) ->
                            "\nCheck your sign-in, or that the deploy key has write access."
                        detail.contains("UnknownHost", true) || detail.contains("resolve host", true) ||
                            detail.contains("timed out", true) -> "\nCheck your internet connection."
                        else -> ""
                    }
                    notifyUser("Failed: $detail$hint", true)
                    if (detail.contains("Committed locally.", true)) showPushRecovery(detail)
                })
            }
        }
    }

    private fun hasTarget(): Boolean {
        if (selected.isNotEmpty()) return true
        showPage(Page.REPOS)
        notifyUser("Add or choose a repository first.", true)
        return false
    }

    private fun onRepo(progress: String, job: (Repo, String?) -> String) {
        if (!hasTarget()) return
        // Capture both before starting the worker, so Git never reads a live View.
        val repo = Repo(filesDir, selected, github)
        val target = branch
        perform(progress) { job(repo, target) }
    }

    private fun saved(): Set<String> =
        (prefs.getStringSet("repos", null) ?: setOfNotNull(prefs.getString("repo", null)))
            .filter { it.isNotEmpty() }.toSet()

    private fun select(name: String) {
        val unassigned = if (selected.isEmpty()) {
            currentDraft().also { draft ->
                drafts.save(UNASSIGNED_DRAFT_KEY, null, draft)
                val saved = prefs.edit()
                    .putString(draftPreferenceKey(UNASSIGNED_DRAFT_KEY, null), draft.toJson())
                    .commit()
                if (!saved) {
                    notifyUser("Could not save your current draft. It has not been moved.", true)
                    return
                }
            }
        } else null
        fun applySelection(useUnassigned: Boolean, snapshot: CommitDraft?) {
            if (selected.isNotEmpty() && selected != name) saveDraft()
            val targetBranch = prefs.getString("branch:$name", null)
            if (useUnassigned && snapshot != null) {
                val transfer = draftTransfer(name, targetBranch, snapshot.toJson())
                val saved = prefs.edit()
                    .putString("repo", name)
                    .putString(transfer.targetKey, transfer.serializedDraft)
                    .remove(transfer.sourceKey)
                    .commit()
                if (!saved) {
                    notifyUser("Could not save your draft to $name. The original draft is still available.", true)
                    return
                }
            } else {
                prefs.edit().putString("repo", name).apply()
            }
            if (selected != name) {
                selected = name
                checkedOutRepository = ""
                checkedOutBranch = null
                val draft = if (useUnassigned) {
                    snapshot?.also {
                        drafts.save(selected, branch, it)
                        drafts.removeRepository(UNASSIGNED_DRAFT_KEY)
                    } ?: loadDraft(selected, branch)
                } else loadDraft(selected, branch)
                restoreDraft(draft)
                showChosen()
                output.text = ""
            }
            refreshTargets()
            refreshRepos()
        }
        if (unassigned?.let(::draftHasMeaningfulContent) == true) {
            with(ui) {
                dialog("Keep your current draft?")
                    .setMessage("You prepared changes before selecting a repository. Use them in $name?")
                    .setPositiveButton("Use current draft") { _, _ -> applySelection(true, unassigned) }
                    .setNeutralButton("Start empty") { _, _ -> applySelection(false, unassigned) }
                    .setNegativeButton("Cancel", null)
                    .present()
            }
        } else {
            applySelection(false, unassigned)
        }
    }

    private fun draftHasMeaningfulContent(draft: CommitDraft): Boolean =
        hasDraftContent(
            draft.files.size, draft.zip != null, draft.folder, draft.path, draft.content, draft.message
        )

    private fun refreshTargets() {
        refreshRepositoryPanels()
        refreshStatus()
    }

    private fun refreshRepositoryPanels() {
        for (key in listOf(Page.COMMIT, Page.SYNC)) {
            val page = pages.getValue(key)
            page.removeViewAt(0)
            page.addView(repositoryPanel(), 0, ui.gap())
        }
    }

    private fun currentDraft() = CommitDraft(
        files = picked,
        fileNames = renamedFiles,
        zip = zip,
        folder = folder.text.toString(),
        path = path.text.toString(),
        content = content.text.toString(),
        message = message.text.toString(),
        writing = editor.visibility == View.VISIBLE,
        stripTop = strip.isChecked,
        writtenFileExcluded = writtenFileExcluded
    )

    private fun saveDraft() {
        if (::folder.isInitialized && ::message.isInitialized) {
            val value = currentDraft()
            if (selected.isEmpty()) {
                drafts.save(UNASSIGNED_DRAFT_KEY, null, value)
                prefs.edit().putString(draftPreferenceKey(UNASSIGNED_DRAFT_KEY, null), value.toJson()).apply()
            } else {
                val target = branch
                drafts.save(selected, target, value)
                prefs.edit().putString(draftPreferenceKey(selected, target), value.toJson()).apply()
            }
        }
    }

    private fun restoreDraft(draft: CommitDraft?) {
        val value = draft ?: loadDraft(selected, branch) ?: CommitDraft()
        picked = value.files
        renamedFiles = value.fileNames
        zip = value.zip
        folder.setText(value.folder)
        path.setText(value.path)
        content.setText(value.content)
        message.setText(value.message)
        strip.isChecked = value.stripTop
        writtenFileExcluded = value.writtenFileExcluded
        showEditor(value.writing)
        showChosen()
    }

    private fun draftPreferenceKey(repository: String, target: String?) =
        "draft:$repository:${target.orEmpty()}"

    private fun removeSavedDrafts(repository: String) {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("draft:$repository:") }.forEach { edit.remove(it) }
        edit.apply()
    }

    private fun renameSavedDrafts(from: String, to: String) {
        val prefix = "draft:$from:"
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach { oldKey ->
            val suffix = oldKey.removePrefix(prefix)
            (prefs.all[oldKey] as? String)?.let { edit.putString("draft:$to:$suffix", it) }
            edit.remove(oldKey)
        }
        edit.apply()
    }

    private fun loadDraft(repository: String, target: String?): CommitDraft? {
        drafts.load(repository, target)?.let { return it }
        val saved = prefs.getString(draftPreferenceKey(repository, target), null) ?: return null
        val json = org.json.JSONObject(saved)
        val files = json.getJSONArray("files")
        val uris = (0 until files.length()).map { Uri.parse(files.getString(it)) }
        val fileNamesObject = json.optJSONObject("fileNames") ?: org.json.JSONObject()
        val fileNames = fileNamesObject.keys().asSequence().associate { Uri.parse(it) to fileNamesObject.getString(it) }
        return CommitDraft(
            files = uris, fileNames = fileNames,
            zip = json.optString("zip").takeIf { it.isNotEmpty() }?.let(Uri::parse),
            folder = json.optString("folder"),
            path = json.optString("path"),
            content = json.optString("content"),
            message = json.optString("message"),
            writing = json.optBoolean("writing"),
            stripTop = json.optBoolean("stripTop", true),
            writtenFileExcluded = json.optBoolean("writtenFileExcluded", false)
        ).also { drafts.save(repository, target, it) }
    }

    private fun CommitDraft.toJson() = org.json.JSONObject().apply {
        put("files", org.json.JSONArray(files.map { it.toString() }))
        put("fileNames", org.json.JSONObject().apply {
            fileNames.forEach { (uri, name) -> put(uri.toString(), name) }
        })
        put("zip", zip?.toString().orEmpty())
        put("folder", folder)
        put("path", path)
        put("content", content)
        put("message", message)
        put("writing", writing)
        put("stripTop", stripTop)
        put("writtenFileExcluded", writtenFileExcluded)
    }.toString()

    private fun clearCommittedInputs() {
        picked = emptyList()
        renamedFiles = emptyMap()
        zip = null
        if (!writtenFileExcluded) {
            path.text.clear()
            content.text.clear()
        } else {
            path.text.clear()
        }
        showChosen()
        saveDraft()
    }

    private fun repositoryPanel() = with(ui) {
        val panel = FrameLayout(this@MainActivity).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(color("#162739", "#E6EFFD"), color("#13383C", "#DCF6ED"))).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), color("#2B4A5A", "#BAD9DC"))
            }
            clipToOutline = true
        }
        val graphWidth = if (resources.configuration.fontScale > 1.3f) 68 else 110
        panel.addView(BranchArt(this).apply { alpha = 0.45f }, FrameLayout.LayoutParams(dp(graphWidth), -1, Gravity.END))
        val info = column().apply { setPadding(dp(16), dp(8), dp(graphWidth), dp(6)) }
        info.addView(label(when {
            selected.isEmpty() -> "REPOSITORY"
            github.covers(selected) -> "REPOSITORY · SIGNED IN"
            else -> "REPOSITORY · DEPLOY KEY"
        }, 11, muted, strong).apply { letterSpacing = 0.08f })
        val empty = selected.isEmpty()
        val title = when {
            !empty -> selected
            saved().isEmpty() -> "Add repository"
            else -> "Choose repository"
        }
        val toggle = button(title) {}.apply {
            setOnClickListener { chooseRepository(this) }
            contentDescription = if (empty) title else "Repository: $selected. Choose repository"
            textSize = 18f
            text = trailingIcon(title, if (empty) Icon.RIGHT else Icon.DOWN, ink)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        info.addView(toggle, gap(width = -2))
        if (empty) {
            info.addView(label("Sign in with GitHub or use a deploy key", 14, muted), gap(4))
        } else {
            val name = branch ?: "Default branch"
            val actual = checkedOutBranch.takeIf { checkedOutRepository == selected }
            val switch = button("Target: $name", green) {}.apply {
                setOnClickListener { chooseBranch(this) }
                contentDescription = branchTargetLabel(name, actual) + ". Switch target branch"
                text = branchLabel("Target: $name")
                typeface = mono
                textSize = 13f
                background = android.graphics.drawable.InsetDrawable(
                    interactive(color("#1D4146", "#CEEBE4"), radius = 24), 0, dp(6), 0, dp(6))
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            info.addView(switch, gap(width = -2))
        }
        panel.addView(info)
        panel
    }

    /** A list that opens under its button, in the same colours. */
    private fun dropdown(anchor: View, items: List<String>, current: String?, pick: (Int) -> Unit) = with(ui) {
        val list = column().apply { setPadding(dp(6), dp(6), dp(6), dp(6)) }
        val width = maxOf(anchor.width, dp(220))
        val popup = PopupWindow(this@MainActivity).apply {
            isFocusable = true
            setBackgroundDrawable(shape(color("#1D4146", "#CEEBE4"), color("#2B4A5A", "#BAD9DC"), 18))
            elevation = dp(8).toFloat()
        }
        items.forEachIndexed { index, item ->
            val active = item == current
            list.addView(button(item, if (active) green else ink) {
                popup.dismiss()
                pick(index)
            }.apply {
                typeface = mono
                textSize = 13f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                text = withIcon(if (active) Icon.CHECK else Icon.BRANCH.takeIf { item != "Repo setup" } ?: Icon.SETTINGS,
                    item, if (active) green else muted)
            }, gap())
        }
        popup.contentView = ScrollView(this@MainActivity).apply { addView(list) }
        popup.width = width
        popup.height = if (items.size > 6) dp(320) else ViewGroup.LayoutParams.WRAP_CONTENT
        popup.showAsDropDown(anchor, 0, -dp(2))
    }

    private fun chooseRepository(anchor: View) {
        val names = saved().sorted()
        if (names.isEmpty()) showPage(Page.REPOS)
        else dropdown(anchor, names + "Repo setup", selected) { index ->
            if (index < names.size) select(names[index]) else showPage(Page.REPOS)
        }
    }

    private fun chooseBranch(anchor: View) {
        onRepo("Loading branches…") { repo, current ->
            val names = repo.branches()
            check(names.isNotEmpty()) { "No branches yet. Make the first commit." }
            postResult {
                if (anchor.isShown) dropdown(anchor, names, current) { index ->
                    switchTargetBranch(repo.name, names[index])
                }
            }
            "Found " + names.size + " branch(es)."
        }
    }

    private fun switchTargetBranch(repository: String, newBranch: String?, discardDraft: Boolean = false) {
        if (discardDraft) {
            prefs.edit().remove(draftPreferenceKey(repository, newBranch ?: branch)).apply()
            drafts.removeBranch(repository, newBranch ?: branch.orEmpty())
        } else {
            saveDraft()
        }
        prefs.edit().apply {
            val key = "branch:$repository"
            if (newBranch == null) remove(key) else putString(key, newBranch)
        }.apply()
        restoreDraft(loadDraft(repository, newBranch))
        showChosen()
        refreshTargets()
        output.text = ""
        if (newBranch != null)
            notifyUser("Target branch set to $newBranch. Local checkout switches when next synced.")
    }

    private fun buildCommit(writing: Boolean) = with(ui) {
        val page = pages.getValue(Page.COMMIT)
        page.addView(repositoryPanel(), gap())
        val changes = row()
        changes.addView(heading("Changes"), weight())
        changes.addView(button("Preview", green) { submit(preview = true) }.apply {
            text = withIcon(Icon.PREVIEW, "Preview", green, 18)
            contentDescription = "Preview changes"
        })
        page.addView(changes, gap(12))
        val files = tile("Files", Icon.FILES, blue) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 1)
        }.apply { contentDescription = "Choose files" }
        val archive = tile("ZIP", Icon.ARCHIVE, violet) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE), 2)
        }.apply { contentDescription = "Choose ZIP, keeps hidden files" }
        write = tile("Write", Icon.WRITE, gold) {
            showEditor(editor.visibility != View.VISIBLE)
            showChosen()
        }
        page.addView(group(files, archive, write), gap(4))

        val destination = row().apply {
            background = shape(surface, line, 12)
            setPadding(dp(14), 0, dp(4), 0)
        }
        val folderHint = if (resources.configuration.fontScale > 1.3f) "Root" else "Repository root"
        folder = input(folderHint, code = true).apply {
            id = 1001
            background = interactive()
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(10), dp(10))
        }
        destination.addView(button("Folder") { browseFolders() }.apply {
            text = withIcon(Icon.FOLDER, "Folder", blue)
            contentDescription = "Browse repository folders"
            setPadding(0, 0, dp(8), 0)
        })
        destination.addView(folder, weight(8))
        page.addView(destination, gap(12))
        chosen = column()
        page.addView(chosen, gap())
        strip = CheckBox(this@MainActivity).apply {
            id = 1002
            text = "Remove the ZIP’s top folder"
            typeface = regular
            textSize = 15f
            setTextColor(ink)
            buttonTintList = ColorStateList.valueOf(green)
            isChecked = true
            minimumHeight = dp(48)
        }
        page.addView(strip, gap())
        editor = column()
        path = input("notes/today.md", code = true).apply { id = 1003 }
        content = input("Enter file content", lines = 6, code = true).apply { id = 1004 }
        formField(editor, "File path from repository root", path)
        formField(editor, "Content replaces the whole file", content)
        page.addView(editor, gap())
        showEditor(writing)
        showChosen()

        message = input("Describe your changes…", lines = 2).apply { id = 1005 }
        page.addView(heading("Commit message").apply { labelFor = message.id }, gap(24))
        page.addView(message, gap(12))
        page.addView(action("Commit & push", Icon.UP, primary = true) { if (hasMessage()) submit(push = true) }, gap(20))
        page.addView(action("Commit locally", Icon.COMMIT) { if (hasMessage()) submit() }, gap(10))
    }

    private fun hasMessage(): Boolean {
        if (message.text.isNotBlank()) return true
        message.requestFocus()
        notifyUser("Describe your changes first.", true)
        return false
    }

    private fun showHistory() {
        onRepo("Loading history…") { repo, target ->
            val commits = repo.history(target)
            check(commits.isNotEmpty()) { "No commits yet." }
            postResult {
                HistoryScreen(this, ui, repo.name, commits) { commit ->
                    android.widget.Toast.makeText(this, "Loading commit…", android.widget.Toast.LENGTH_SHORT).show()
                    perform("Loading commit…") {
                        val result = repo.commitChanges(target, commit.id)
                        postResult { showPreview(result) }
                        "Commit loaded."
                    }
                }.show()
            }
            "Latest ${commits.size} commits."
        }
    }

    private fun manageBranches() {
        onRepo("Loading branches…") { repo, target ->
            val names = repo.branches()
            check(names.isNotEmpty()) { "Make the first commit before managing branches." }
            postResult {
                with(ui) {
                    dialog("Manage branches")
                        .setItems(names.toTypedArray()) { _, i -> branchActions(repo, target, names[i]) }
                        .setNegativeButton("Close", null).present()
                }
            }
            "${names.size} branch(es)."
        }
    }

    private fun branchActions(repo: Repo, target: String?, name: String): Unit = with(ui) {
        dialog(name).setItems(arrayOf("New branch from this", "Rename", "Delete")) { _, i ->
            if (i == 2) {
                val active = repo.name == selected && branch == name
                val draft = activeOrSavedDraft(active, currentDraft(), loadDraft(selected, name))
                val unsaved = draft?.let(::draftHasMeaningfulContent) == true
                val textDetail = draft?.content?.length?.takeIf { it > 0 }
                    ?.let { " It also contains $it characters of typed text." }.orEmpty()
                val warning = if (unsaved) {
                    "This branch has a draft with ${draft!!.files.size} file attachment(s)." +
                        (if (draft.zip != null) " It includes a ZIP attachment." else "") +
                        textDetail +
                        " Choose whether to keep that draft. Commits only on this branch may also be lost."
                } else {
                    "Deletes the branch on GitHub. Commits that are only on this branch may be lost."
                }
                val prompt = dialog("Delete $name?").setMessage(warning)
                if (unsaved) {
                    prompt.setPositiveButton("Delete, keep draft") { _, _ ->
                        changeBranch(repo, target, name, null, true, keepDraft = true)
                    }
                    prompt.setNeutralButton("Delete & discard draft") { _, _ ->
                        changeBranch(repo, target, name, null, true, keepDraft = false)
                    }
                } else {
                    prompt.setPositiveButton("Delete") { _, _ ->
                        changeBranch(repo, target, name, null, true, keepDraft = false)
                    }
                }
                prompt.setNegativeButton("Cancel", null).present(destructive = true)
            } else {
                val field = input("branch-name", code = true)
                val form = column()
                formField(form, if (i == 0) "New branch name" else "New name", field, 0)
                dialog(if (i == 0) "New branch from $name" else "Rename $name").apply {
                    if (i == 1) setMessage("Open pull requests for this branch will close.")
                }.setView(scrolling(form))
                    .setPositiveButton("Save") { _, _ ->
                        val new = field.text.toString().trim()
                        if (new.isNotEmpty()) changeBranch(repo, target, name, new, i == 1)
                    }.setNegativeButton("Cancel", null).present()
            }
        }.present()
    }

    private fun changeBranch(
        repo: Repo, target: String?, from: String, to: String?, delete: Boolean, keepDraft: Boolean = false
    ) {
        val name = selected
        val savedOrLiveDraft = if (repo.name == selected && branch == from) currentDraft()
            else loadDraft(name, from)
        if (to != null && delete && loadDraft(name, to)?.let { draft ->
                draftHasMeaningfulContent(draft) || draft.content.isNotEmpty()
            } == true) {
            notifyUser("A saved draft already exists for $to. Resolve that draft before renaming this branch.", true)
            return
        }
        if (repo.name == selected && branch == from) saveDraft()
        perform("Updating branches…") {
            val done = repo.editBranch(target, from, to, delete)
            postResult {
                val change = branchChange(to, delete)
                val current = branch ?: target
                if (change == BranchChange.CREATE) {
                    // The source keeps its draft; the new branch starts with its own
                    if (current == from) switchTargetBranch(name, to) else refreshTargets()
                } else {
                    saveDraft()
                    if (change == BranchChange.RENAME) {
                        val destination = requireNotNull(to)
                        val draftToMove = savedOrLiveDraft ?: loadDraft(name, from)
                        if (draftToMove != null) {
                            if (!drafts.hasBranch(name, from)) drafts.save(name, from, draftToMove)
                            // A visit can cache an empty form. The check above protects nonempty drafts.
                            drafts.removeBranch(name, destination)
                            drafts.renameBranch(name, from, destination)
                            prefs.edit()
                                .putString(draftPreferenceKey(name, destination), draftToMove.toJson())
                                .remove(draftPreferenceKey(name, from))
                                .apply()
                        } else {
                            prefs.edit().remove(draftPreferenceKey(name, from)).apply()
                        }
                    }
                    if (current == from) {
                        if (to == null) {
                            val draftToKeep = if (keepDraft) savedOrLiveDraft else null
                            val defaultDraft = loadDraft(name, null)
                            val destination = when {
                                draftToKeep == null -> null
                                defaultDraft == null || defaultDraft == draftToKeep -> null
                                else -> from
                            }
                            if (draftToKeep != null) {
                                drafts.save(name, destination, draftToKeep)
                                prefs.edit().putString(draftPreferenceKey(name, destination), draftToKeep.toJson()).apply()
                            }
                            val edits = prefs.edit().remove("branch:$name")
                            if (destination != from) edits.remove(draftPreferenceKey(name, from))
                            edits.apply()
                            if (destination != from) drafts.removeBranch(name, from)
                            restoreDraft(if (draftToKeep != null && destination == null) draftToKeep
                                else loadDraft(name, null))
                            if (destination == from)
                                notifyUser("The draft was preserved under its deleted branch name. Re-create $from to restore it.")
                        } else {
                            prefs.edit().putString("branch:$name", to).apply()
                            restoreDraft(loadDraft(name, to))
                        }
                        showChosen()
                        output.text = ""
                    } else if (to == null) {
                        if (keepDraft && savedOrLiveDraft != null) {
                            drafts.save(name, from, savedOrLiveDraft)
                            prefs.edit().putString(draftPreferenceKey(name, from), savedOrLiveDraft.toJson()).apply()
                        } else {
                            prefs.edit().remove(draftPreferenceKey(name, from)).apply()
                            drafts.removeBranch(name, from)
                        }
                    }
                    refreshTargets()
                }
            }
            done
        }
    }

    private fun startMerge() {
        onRepo("Checking for conflicts…") { repo, target ->
            val found = repo.conflicts(target)
            postResult { resolve(repo, target, found, emptyMap()) }
            if (found.isEmpty()) "No conflicting files." else "${found.size} conflicting file(s)."
        }
    }

    /** Asks about one conflict at a time. Nothing changes until the final Merge. */
    private fun resolve(repo: Repo, target: String?, found: Map<String, String>, chosen: Map<String, Boolean>): Unit =
        with(ui) {
            val path = found.keys.firstOrNull { it !in chosen }
            if (path == null) {
                val summary = chosen.entries.joinToString("\n") { "${it.key}: ${if (it.value) "mine" else "GitHub"}" }
                dialog("Merge GitHub changes?").setMessage(summary.ifEmpty { "No conflicts found." })
                    .setPositiveButton("Merge") { _, _ ->
                        val author = prefs.getString("author", "")!!.ifBlank { "EZyPush" }
                        val email = prefs.getString("email", "")!!.ifBlank { "ezypush@localhost" }
                        perform("Merging…") { repo.merge(target, chosen, author, email) }
                    }.setNegativeButton("Cancel", null).present()
            } else {
                val box = dialog(path).setMessage("Both sides changed this file. Which whole file should be kept?")
                    .setPositiveButton("Keep mine") { _, _ -> resolve(repo, target, found, chosen + (path to true)) }
                    .setNegativeButton("Keep GitHub") { _, _ -> resolve(repo, target, found, chosen + (path to false)) }
                    .setNeutralButton("View", null).present()
                // Set after showing, so viewing does not close the question
                box.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)
                    .setOnClickListener { showText(path, found.getValue(path), false) }
            }
        }

    private fun record(action: String, result: String) {
        val time = java.text.DateFormat.getDateTimeInstance(3, 3).format(java.util.Date())
        val entry = "$time  $selected\n$action $result"
        val old = prefs.getString("log", "")!!.split("\n\n").filter { it.isNotEmpty() }
        prefs.edit().putString("log", (listOf(entry) + old).take(50).joinToString("\n\n")).apply()
    }

    private fun showLog() {
        showText("Operation log", prefs.getString("log", "")!!.ifEmpty { "Nothing logged yet." }, false)
    }

    private fun browseFolders() {
        onRepo("Reading folders…") { repo, branch ->
            repo.cloneLocal(branch)
            postResult { pickFolder(repo.work, folder.text.toString().trim().trim('/')) }
            "Choose a folder."
        }
    }

    private fun pickFolder(root: File, wanted: String): Unit = with(ui) {
        // Never follow a link that leads outside the repository
        val base = root.canonicalPath + File.separator
        fun inside(f: File) = f.isDirectory && f.canonicalPath.startsWith(base)
        val current = if (wanted.isNotEmpty() && inside(File(root, wanted))) wanted else ""
        val children = File(root, current).listFiles().orEmpty()
            .filter { it.name != ".git" && inside(it) }.map { it.name }.sortedBy { it.lowercase() }
        val up = if (current.isEmpty()) emptyList() else listOf("↑ Parent folder")
        dialog(if (current.isEmpty()) "Repository root" else current.replace("/", " › "))
            .setItems((up + children.map { "$it/" }).toTypedArray()) { _, i ->
                pickFolder(root, if (i < up.size) current.substringBeforeLast('/', "")
                    else listOf(current, children[i - up.size]).filter { it.isNotEmpty() }.joinToString("/"))
            }
            .setPositiveButton("Use this folder") { _, _ -> folder.setText(current) }
            .setNegativeButton("Cancel", null).present()
    }

    private fun showActions() {
        if (hasTarget()) ActionsScreen(this, ui, github, selected, (saved() + selected).sorted()).show()
    }

    private fun showReleases() {
        if (hasTarget()) ReleasesScreen(this, ui, github, selected).show()
    }

    private fun showEditor(visible: Boolean) = with(ui) {
        editor.visibility = if (visible) View.VISIBLE else View.GONE
        write.isSelected = visible
        write.contentDescription = if (visible) "Hide file editor" else "Write a file"
        write.background = if (visible) interactive(raised, gold, 14) else interactive(surface, line, 14)
    }

    override fun onRestoreInstanceState(state: Bundle) {
        super.onRestoreInstanceState(state)
        showChosen()
    }

    private fun showChosen(): Unit = with(ui) {
        chosen.removeAllViews()
        fun entry(symbol: Icon, name: String, tint: Int, rename: (() -> Unit)? = null, remove: () -> Unit) {
            val line = row()
            line.addView(icon(symbol, tint, 18))
            line.addView(label(name, 14, ink, mono), weight(10))
            rename?.let {
                line.addView(iconButton(Icon.EDIT, "Rename destination $name", muted) { it() })
            }
            line.addView(iconButton(Icon.CLOSE, "Remove $name", muted) {
                remove()
                showChosen()
            })
            chosen.addView(line, gap(4))
        }
        fun displayName(uri: Uri) = runCatching { nameOf(uri) }.getOrDefault("file")
        zip?.let { entry(Icon.ARCHIVE, displayName(it), violet) { zip = null } }
        strip.visibility = if (zip == null) View.GONE else View.VISIBLE
        for (uri in picked) {
            val original = displayName(uri)
            val target = renamedFiles[uri]
            entry(
                Icon.FILE, if (target.isNullOrBlank() || target == original) original else "$original → $target",
                blue, { renamePickedFile(uri) },
                { picked = picked - uri; renamedFiles = renamedFiles - uri }
            )
        }
        if (editor.visibility == View.GONE && (path.text.isNotBlank() || writtenFileExcluded)) {
            entry(
                Icon.WRITE,
                if (writtenFileExcluded) "Written content saved separately" else path.text.toString(),
                gold,
                remove = { removeWrittenInput() }
            )
        }
    }

    private fun removeWrittenInput() = with(ui) {
        val hasText = content.text.isNotEmpty()
        if (!hasText) {
            path.text.clear()
            writtenFileExcluded = false
            saveDraft()
            showChosen()
            return@with
        }
        dialog("Remove written file?")
            .setMessage("Keep the typed text as a separate draft, or discard it?")
            .setPositiveButton("Keep text separately") { _, _ ->
                path.text.clear()
                writtenFileExcluded = true
                saveDraft()
                showChosen()
            }
            .setNeutralButton("Discard text") { _, _ ->
                path.text.clear()
                content.text.clear()
                writtenFileExcluded = false
                saveDraft()
                showChosen()
            }
            .setNegativeButton("Cancel", null)
            .present()
    }

    private fun renamePickedFile(uri: Uri) = with(ui) {
        val original = runCatching { nameOf(uri) }.getOrDefault("file")
        val destination = input("destination-name", code = true)
            .apply { setText(renamedFiles[uri] ?: original) }
        val form = column()
        formField(form, "Name or path inside the selected Folder", destination, 0)
        val modal = dialog("Rename destination").setView(scrolling(form))
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).present()
        modal.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = destination.text.toString().trim().trim('/')
            if (value.isBlank()) {
                destination.error = "Enter a destination"
                destination.requestFocus()
            } else {
                renamedFiles = renamedFiles + (uri to value)
                saveDraft()
                showChosen()
                modal.dismiss()
            }
        }
    }

    private fun submit(preview: Boolean = false, push: Boolean = false) {
        if (busy) return
        dropStaging()
        val files = picked
        val fileNames = renamedFiles
        val archive = zip
        val stripTop = strip.isChecked
        val dir = folder.text.toString().trim().trim('/')
        val filePath = path.text.toString().trim()
        val body = content.text.toString()
        if (filePath.isNotEmpty()) writtenFileExcluded = false
        val includeWrittenFile = !writtenFileExcluded || filePath.isNotEmpty()
        if (missingWrittenFilePath(body, filePath, includeWrittenFile)) {
            showEditor(true)
            showChosen()
            path.error = "Enter a file path for the written content"
            path.post {
                path.requestFocus()
                path.requestRectangleOnScreen(android.graphics.Rect(0, 0, path.width, path.height), true)
            }
            notifyUser("Written content needs a file path. Your inputs are unchanged.", true)
            return
        }
        if (files.isEmpty() && archive == null && (filePath.isEmpty() || !includeWrittenFile)) {
            notifyUser("Choose files, a ZIP or a file path.", true)
            if (editor.visibility == View.VISIBLE) {
                path.error = "Enter a file path"
                path.requestFocus()
            }
            return
        }
        val msg = message.text.toString().ifBlank { "Update from phone" }
        val who = prefs.getString("author", "").orEmpty().ifBlank { "EZyPush" }
        val mail = prefs.getString("email", "").orEmpty().ifBlank { "repopush@localhost" }
        val inputs = currentDraft()
        val repoName = selected
        val progress = when {
            preview || push -> "Importing files and preparing review…"
            else -> "Importing files and committing locally…"
        }
        onRepo(progress) { repo, branch ->
            val staging = java.nio.file.Files.createTempDirectory(cacheDir.toPath(), "ezypush-import-").toFile()
            staged = staging
            var keep = false
            try {
                val payload = File(staging, "payload").apply { mkdirs() }
                val sources = File(staging, "sources").apply { mkdirs() }
                val artifacts = mutableListOf<StagedFile>()
                try {
                    if (archive != null) {
                        val zipSnapshot = File(sources, "selected.zip")
                        captureInputSnapshot(zipSnapshot, { contentResolver.openInputStream(archive) },
                            "The selected ZIP could not be opened.")
                        artifacts += stageZipSnapshot(zipSnapshot, sources, dir, stripTop) { outputPath ->
                            target(payload, outputPath)
                        }
                    }
                    files.forEachIndexed { index, uri ->
                        val destination = listOf(dir, fileNames[uri] ?: nameOf(uri))
                            .filter { it.isNotEmpty() }.joinToString("/")
                        target(payload, destination)
                        val snapshot = File(sources, "file-$index")
                        captureInputSnapshot(snapshot, { contentResolver.openInputStream(uri) },
                            "The selected file ${nameOf(uri)} could not be opened.")
                        artifacts += StagedFile(destination, snapshot)
                    }
                    if (filePath.isNotEmpty() && includeWrittenFile) {
                        target(payload, filePath)
                        val snapshot = File(sources, "written-content")
                        snapshot.writeText(body)
                        artifacts += StagedFile(filePath, snapshot)
                    }
                } catch (error: Throwable) {
                    throw IllegalStateException(
                        "Import failed because a selected file could not be read. Choose the file again and retry. ${error.message}",
                        error
                    )
                }
                val plannedDestinations = artifacts.map { it.path }
                val prepared = PreparedInputs(
                    staging, artifacts.toList(), plannedDestinations, repoName, branch,
                    inputs, msg, who, mail, push, preview
                )
                val duplicates = duplicateDestinations(repo.work, plannedDestinations)
                if (duplicates.isNotEmpty()) {
                    keep = true
                    postResult {
                        showDuplicateInputs(
                            duplicates,
                            onReplace = { continuePrepared(prepared) },
                            onCancel = { releaseStaging(staging) }
                        )
                    }
                    "Review duplicate destination paths before continuing."
                } else {
                    keep = true
                    postResult {
                        window.decorView.post { continuePrepared(prepared) }
                    }
                    "Imported files and prepared the operation."
                }
            } finally {
                if (!keep || isDestroyed) releaseStaging(staging)
            }
        }
    }

    private fun continuePrepared(
        prepared: PreparedInputs,
        destinations: List<String> = prepared.destinations
    ) {
        if (isDestroyed) {
            releaseStaging(prepared.directory)
            return
        }
        if (busy) {
            window.decorView.postDelayed({ continuePrepared(prepared, destinations) }, 100)
            return
        }
        if (selected != prepared.repository || branch != prepared.branch || currentDraft() != prepared.draft) {
            releaseStaging(prepared.directory)
            notifyUser("Your repository, branch or inputs changed. Review again.", true)
            return
        }
        perform(if (prepared.push || prepared.preview) "Checking files and preparing review…" else "Checking files and committing…") {
            val repo = Repo(filesDir, prepared.repository, github)
            var keep = false
            try {
                val uniqueDestinations = destinations.distinct()
                val ignored = repo.ignoredDestinations(
                    prepared.branch, uniqueDestinations,
                    refreshRemote = shouldRefreshRefsForCommit(prepared.push, prepared.preview)
                )
                if (ignored.isNotEmpty()) {
                    if (uniqueDestinations.all { it in ignored }) {
                        postResult { notifyUser("All selected files are ignored by .gitignore. Nothing was committed.", true) }
                        return@perform "All selected files are ignored by Git. Nothing was committed."
                    }
                    keep = true
                    postResult {
                        showIgnoredInputs(
                            ignored,
                            onCommitSubset = { continuePrepared(prepared, uniqueDestinations - ignored.toSet()) },
                            onCancel = { releaseStaging(prepared.directory) }
                        )
                    }
                    return@perform "Some selected paths are ignored by Git. Choose whether to commit the other files."
                }
                val accepted = uniqueDestinations.toSet()
                val apply: (File) -> Unit = { root ->
                    prepared.files.filter { it.path in accepted }.forEach { artifact ->
                        target(root, artifact.path).outputStream().use { output ->
                            artifact.source.inputStream().use { it.copyTo(output) }
                        }
                    }
                }
                if (prepared.push || prepared.preview) {
                    val result = repo.preview(prepared.branch, uniqueDestinations, apply)
                    val state = repo.reviewedState
                    keep = true
                    postResult {
                        if (isDestroyed) {
                            releaseStaging(prepared.directory)
                        } else {
                            showPreview(result, { releaseStaging(prepared.directory) }) {
                                if (selected != prepared.repository || branch != prepared.branch ||
                                    currentDraft() != prepared.draft || !hasMessage()) {
                                    releaseStaging(prepared.directory)
                                    notifyUser("Your repository, branch or inputs changed. Review again.", true)
                                } else {
                                    perform("Committing and pushing…") {
                                        val pushRepo = Repo(filesDir, prepared.repository, github)
                                        pushRepo.expectedState = state
                                        try {
                                            val resultText = pushRepo.commitAndPush(
                                                prepared.message, prepared.author, prepared.email,
                                                prepared.branch, true, uniqueDestinations, apply
                                            )
                                            if (resultText.startsWith("Committed ") || resultText.startsWith("Pushed to ")) {
                                                postResult {
                                                    if (uniqueDestinations.toSet() == prepared.destinations.toSet())
                                                        clearCommittedInputs()
                                                    else notifyUser("The non-ignored files were committed. Inputs remain selected so you can remove the ignored files.")
                                                }
                                            }
                                            resultText
                                        } finally {
                                            releaseStaging(prepared.directory)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    "Preview ready. Nothing was pushed."
                } else {
                    val resultText = repo.commitAndPush(
                        prepared.message, prepared.author, prepared.email,
                        prepared.branch, false, uniqueDestinations, apply
                    )
                    if (resultText.startsWith("Committed ")) {
                        postResult {
                            if (uniqueDestinations.toSet() == prepared.destinations.toSet())
                                clearCommittedInputs()
                            else notifyUser("The non-ignored files were committed. Inputs remain selected so you can remove the ignored files.")
                        }
                    }
                    resultText
                }
            } finally {
                if (!keep || isDestroyed) releaseStaging(prepared.directory)
            }
        }
    }

    private fun showDuplicateInputs(
        paths: List<String>,
        onReplace: () -> Unit,
        onCancel: () -> Unit
    ) = with(ui) {
        var resolved = false
        val modal = dialog("Duplicate destination paths")
            .setMessage(
                "More than one input writes to:\n${paths.joinToString("\n")}\n\n" +
                    "Replace chooses the last listed input for each path. The exact imported copy will be used."
            )
            .setPositiveButton("Replace", null)
            .setNegativeButton("Cancel", null)
            .present()
        modal.setButton(android.app.AlertDialog.BUTTON_POSITIVE, "Replace") { _, _ ->
            resolved = true
            onReplace()
        }
        modal.setButton(android.app.AlertDialog.BUTTON_NEGATIVE, "Cancel") { _, _ ->
            resolved = true
            onCancel()
        }
        modal.setOnDismissListener { if (!resolved) onCancel() }
    }

    private fun showIgnoredInputs(paths: List<String>, onCommitSubset: () -> Unit, onCancel: () -> Unit) = with(ui) {
        var resolved = false
        val modal = dialog("Git will ignore some files")
            .setMessage(
                "These requested files are ignored by .gitignore and will not be committed:\n" +
                    paths.joinToString("\n") +
                    "\n\nCommit only the other files? The ignored inputs will remain in the editor."
            )
            .setPositiveButton("Commit other files", null)
            .setNegativeButton("Cancel", null)
            .present()
        modal.setButton(android.app.AlertDialog.BUTTON_POSITIVE, "Commit other files") { _, _ ->
            resolved = true
            onCommitSubset()
        }
        modal.setButton(android.app.AlertDialog.BUTTON_NEGATIVE, "Cancel") { _, _ ->
            resolved = true
            onCancel()
            notifyUser("Nothing was committed. Your inputs are unchanged.")
        }
        modal.setOnDismissListener {
            if (!resolved) {
                onCancel()
                notifyUser("Nothing was committed. Your inputs are unchanged.")
            }
        }
    }

    private fun releaseStaging(directory: File) {
        cleanupStaging(directory)
        if (staged == directory) staged = null
    }

    private fun dropStaging() {
        staged?.let(::releaseStaging)
    }

    private fun showAuthor(): Unit = with(ui) {
        val name = prefs.getString("author", "").orEmpty().trim()
        val photo = if (github.signedIn) BitmapFactory.decodeFile(github.avatar.path) else null
        author.clipToOutline = true
        author.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
        }
        author.background = if (photo != null) BitmapDrawable(resources, photo) else interactive(tint, radius = 28)
        author.contentDescription = if (github.signedIn) "Account: ${github.login}" else "Account. Sign in"
        if (photo != null) {
            author.text = ""
        } else if (name.isEmpty()) {
            author.typeface = icons
            author.text = Icon.USER.glyph
            author.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 21f)
        } else {
            author.typeface = strong
            author.textSize = 15f
            author.text = name.split(Regex("\\s+")).take(2).joinToString("") { it.take(1) }.uppercase()
        }
    }

    private fun accountMenu() = with(ui) {
        val signed = github.signedIn
        val items = arrayOf(if (signed) "Sign out" else "Sign in with GitHub", "Commit author")
        dialog(if (signed) github.login.ifEmpty { "GitHub" } else "Account").setItems(items) { _, index ->
            when {
                index == 1 -> editAuthor()
                signed -> signOut()
                else -> signIn()
            }
        }.setNegativeButton("Cancel", null).present()
    }

    private fun signOut() {
        github.signOut()
        refreshRepos()
        notifyUser("Signed out. To revoke access too, open GitHub Settings > Applications.")
    }

    private fun editAuthor() = with(ui) {
        val name = input("Your name").apply { setText(prefs.getString("author", "")) }
        val mail = input("you@example.com").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setText(prefs.getString("email", ""))
        }
        val form = column()
        formField(form, "Name", name, 0)
        formField(form, "Email", mail)
        dialog("Commit author").setView(scrolling(form)).setPositiveButton("Save") { _, _ ->
            prefs.edit().putString("author", name.text.toString().trim())
                .putString("email", mail.text.toString().trim()).apply()
            showAuthor()
            notifyUser("Commit author saved.")
        }.setNegativeButton("Cancel", null).present()
    }

    private fun refreshStatus() {
        if (!::syncStatus.isInitialized) return
        val name = selected
        if (name.isEmpty()) {
            checkedOutRepository = ""
            checkedOutBranch = null
            syncStatus.text = "Choose a repository to see its status."
            return
        }
        thread {
            val state = runCatching { Repo(filesDir, name, github).localStatus() ?: "Not cloned yet. Tap Fetch." }
                .getOrDefault("Local status unavailable")
            postResult {
                if (name == selected) {
                    checkedOutRepository = name
                    checkedOutBranch = state.lineSequence().firstOrNull { it.startsWith("Checked out: ") }
                        ?.removePrefix("Checked out: ")
                    syncStatus.text = "$state\n${accessLabel(github.signedIn, github.covers(name))}"
                    refreshRepositoryPanels()
                }
            }
        }
    }

    private fun buildSync() = with(ui) {
        val page = pages.getValue(Page.SYNC)
        page.addView(repositoryPanel(), gap())
        val status = card()
        status.addView(heading("Status", 17), gap())
        syncStatus = label("", 14, muted)
        status.addView(syncStatus, gap(6))
        page.addView(status, gap(12))
        refreshStatus()
        output = label("", 13, ink, mono).apply {
            id = 1007
            freezesText = true
            setTextIsSelectable(true)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                }
            })
            visibility = View.GONE
        }
        page.addView(output, gap(8))

        page.addView(heading("1. Get changes", 17), gap(20))
        page.addView(group(
            tile("Fetch", Icon.FETCH, violet) { onRepo("Fetching…") { r, b -> r.fetch(b) } },
            tile("Pull", Icon.PULL, blue) {
                onRepo("Pulling from GitHub…") { repo, branch ->
                    val result = repo.pull(branch)
                    postResult { output.text = result }
                    "Pull finished."
                }
            },
            tile("Merge", Icon.BRANCH, gold) { startMerge() }
        ), gap(8))

        page.addView(heading("2. Review", 17), gap(20))
        page.addView(group(
            tile("Compare", Icon.COMPARE, gold) {
                compareWithRemote()
            },
            tile("History", Icon.COMMIT, violet) { showHistory() },
            tile("Files", Icon.OPEN, blue) { browseFiles() }
        ), gap(8))

        page.addView(heading("3. Send", 17), gap(20))
        page.addView(group(tile("Push commits", Icon.PUSH, green) {
            onRepo("Pushing local commits…") { r, b -> r.push(b) }
        }), gap(8))

        page.addView(heading("Branches and GitHub", 17), gap(24))
        page.addView(group(
            tile("Branches", Icon.BRANCH, green) { manageBranches() },
            tile("Compare branches", Icon.COMPARE, violet) { compareBranch() }
        ), gap(8))
        page.addView(group(
            tile("Actions", Icon.SYNC, blue) { showActions() },
            tile("Releases", Icon.ARCHIVE, gold) { showReleases() }
        ), gap(8))

        val more = column().apply { visibility = View.GONE }
        page.addView(link("Advanced", Icon.FILE) {
            more.visibility = if (more.visibility == View.GONE) View.VISIBLE else View.GONE
            more.alpha = 0f
            more.animate().alpha(1f).setDuration(160).start()
        }, gap(24))
        page.addView(more, gap())
        more.addView(link("Clone", Icon.CLONE) { onRepo("Cloning…") { r, b -> r.cloneLocal(b) } }, gap(8))
        more.addView(link("Save copy as ZIP", Icon.DOWNLOAD) {
            if (!hasTarget()) return@link
            val name = selected.substringAfterLast('/').ifEmpty { "repo" }
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "$name.zip"), 3)
        }, gap(8))
        more.addView(link("Operation log", Icon.FILE) { showLog() }, gap(8))
        more.addView(link("Discard local commits", Icon.DELETE, danger) { confirmDiscard() }, gap(20))
    }

    private fun confirmDiscard() {
        onRepo("Reviewing local commits…") { repo, target ->
            val plan = repo.prepareDiscard(target)
            if (plan.commits.isEmpty()) {
                "No unpushed commits on ${plan.branch}."
            } else {
                val message = buildString {
                    append("Only local branch ${plan.branch} will be reset to its GitHub branch.")
                    if (plan.checkedOutBranch != plan.branch)
                        append("\nChecked out branch ${plan.checkedOutBranch} will not be changed.")
                    append("\n\n${plan.commits.size} commit(s) to discard:\n")
                    append(plan.commits.joinToString("\n"))
                    append("\n\nAffected files:\n")
                    append(plan.files.joinToString("\n").ifEmpty { "No file differences." })
                    append("\n\nOther local branches and their commits will be preserved.")
                }
                postResult {
                    with(ui) {
                        dialog("Discard ${plan.commits.size} commits from ${plan.branch}?")
                            .setMessage(message)
                            .setPositiveButton("Discard") { _, _ ->
                                perform("Discarding local commits…") { repo.discard(plan) }
                            }
                            .setNegativeButton("Cancel", null)
                            .present(destructive = true)
                    }
                }
                "Discard review ready."
            }
        }
    }

    private fun showPushRecovery(detail: String) = with(ui) {
        dialog("Committed locally; push failed")
            .setMessage("$detail\n\nYour commit is saved on this device. Compare the branches, merge incoming changes, or retry pushing the existing commit.")
            .setPositiveButton("Retry push") { _, _ ->
                onRepo("Retrying push…") { repo, target -> repo.push(target) }
            }
            .setNeutralButton("Compare") { _, _ -> compareWithRemote() }
            .setNegativeButton("Merge") { _, _ -> startMerge() }
            .present()
    }

    private fun compareWithRemote() {
        onRepo("Comparing with GitHub…") { repo, target ->
            val result = repo.pending(target)
            postResult {
                output.text = ""
                showComparison(result, local = true)
            }
            "Compare ready."
        }
    }

    private fun browseFiles() {
        onRepo("Opening local files…") { repo, branch ->
            repo.cloneLocal(branch)
            postResult {
                FileBrowser(this, ui, repo.name, repo.work, ::editFile, ::renameFile, ::removeFile).show()
            }
            "Files ready."
        }
    }

    private fun editFile(file: String, value: String) {
        path.setText(file)
        content.setText(value)
        showEditor(true)
        showChosen()
        showPage(Page.COMMIT)
        notifyUser("Edit the content, then commit.")
    }

    private fun renameFile(file: String) = with(ui) {
        val form = column()
        val to = input("folder/name", code = true).apply { setText(file) }
        formField(form, "New path", to, 0)
        dialog("Rename or move").setView(scrolling(form)).setPositiveButton("Next") { _, _ ->
            val new = to.text.toString().trim().trim('/')
            if (new.isNotEmpty() && new != file) commitChange("Rename $file to $new", listOf(file, new)) { root ->
                val from = target(root, file)
                val dest = target(root, new)
                check(from.isFile) { "$file is no longer there" }
                check(!dest.exists()) { "$new already exists" }
                check(from.renameTo(dest)) { "Could not rename $file" }
            }
        }.setNegativeButton("Cancel", null).present()
    }

    private fun removeFile(file: String) {
        commitChange("Delete $file", listOf(file)) { root ->
            check(target(root, file).delete()) { "Could not delete $file" }
        }
    }

    private fun commitChange(msg: String, destinations: List<String>, apply: (File) -> Unit) = with(ui) {
        fun run(push: Boolean) {
            val who = prefs.getString("author", "").orEmpty().ifBlank { "EZyPush" }
            val mail = prefs.getString("email", "").orEmpty().ifBlank { "repopush@localhost" }
            onRepo("Committing…") { repo, branch ->
                if (push) {
                    val preview = repo.preview(branch, destinations, apply)
                    val state = repo.reviewedState
                    postResult {
                        showPreview(preview) {
                            onRepo("Committing and pushing…") { pushRepo, pushBranch ->
                                pushRepo.expectedState = state
                                pushRepo.commitAndPush(msg, who, mail, pushBranch, true, destinations, apply)
                            }
                        }
                    }
                    "Changes ready for review."
                } else {
                    repo.commitAndPush(msg, who, mail, branch, false, destinations, apply)
                }
            }
        }
        dialog(msg).setMessage("This is saved as a commit.")
            .setPositiveButton("Commit & push") { _, _ -> run(true) }
            .setNeutralButton("Commit locally") { _, _ -> run(false) }
            .setNegativeButton("Cancel", null).present()
    }

    private fun compareBranch() {
        onRepo("Loading branches…") { repo, branch ->
            val names = repo.branches()
            check(names.isNotEmpty()) { "No branches yet." }
            postResult {
                with(ui) {
                    dialog("Compare with").setItems(names.toTypedArray()) { _, index ->
                        perform("Comparing branches…") {
                            val comparison = repo.compare(branch, names[index])
                            postResult {
                                output.text = ""
                                showComparison(comparison)
                            }
                            "Compare finished."
                        }
                    }.setNegativeButton("Cancel", null).present()
                }
            }
            "Choose a branch."
        }
    }

    private fun showComparison(c: Repo.Comparison, local: Boolean = false) = with(ui) {
        val header = column()
        val top = card()
        top.addView(label(if (local) "This phone · ${c.current}" else c.current, 15, ink, mono), gap())
        top.addView(label("compared with", 12, muted), gap(4))
        top.addView(label(c.other, 15, blue, mono), gap(4))
        top.addView(label("↑ ${c.ahead.size} ahead    ↓ ${c.behind.size} behind", 16, ink, strong), gap(12))
        val mine = if (local) "this phone" else c.current
        if (c.files.isNotEmpty())
            top.addView(label("Green lines are on $mine. Red lines are on ${c.other}.", 12, muted), gap(8))
        else if (c.ahead.isEmpty() && c.behind.isEmpty())
            top.addView(label(withIcon(Icon.CHECK, if (local) "Up to date with GitHub" else "Branches match", green), 14, green), gap(8))
        header.addView(top, gap())
        val groups = listOf((if (local) "Not pushed yet" else "Only in ${c.current}") to c.ahead,
            (if (local) "Only on GitHub" else "Only in ${c.other}") to c.behind)
        for ((groupName, commits) in groups) {
            if (commits.isEmpty()) continue
            header.addView(heading(groupName, 15), gap(16))
            val list = card()
            commits.take(30).forEachIndexed { i, commit ->
                list.addView(label(commit, 13, ink, mono), gap(if (i == 0) 0 else 12))
            }
            if (commits.size > 30) list.addView(label("And ${commits.size - 30} more", 12, muted), gap(8))
            header.addView(list, gap(8))
        }
        PreviewScreen(this@MainActivity, ui, selected, c.files, null, title = "Compare", header = header).show()
    }

    private fun exportTo(uri: Uri) {
        onRepo("Saving ZIP…") { repo, branch ->
            repo.pull(branch)
            ZipOutputStream(contentResolver.openOutputStream(uri, "wt")!!.buffered()).use { out ->
                repo.work.walkTopDown().onEnter { it.name != ".git" }.filter { it.isFile }.forEach { file ->
                    out.putNextEntry(ZipEntry(file.relativeTo(repo.work).invariantSeparatorsPath))
                    file.inputStream().use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
            "ZIP saved."
        }
    }

    private fun validRepo(value: String) = validRepositoryName(value)

    private fun buildRepos() = with(ui) {
        val page = pages.getValue(Page.REPOS)
        page.addView(heading("Repositories", 25), gap(4))
        account = column()
        page.addView(account, gap())
        val form = card()
        val input = input("owner/name or URL", code = true).apply { id = 1008 }
        formField(form, "GitHub repository", input, 0)
        form.addView(action("Add repository", Icon.PLUS, primary = true) {
            val name = input.text.toString().trim().substringAfter("github.com/").substringAfter("github.com:")
                .trimEnd('/').removeSuffix(".git")
            if (!validRepo(name)) {
                input.error = "Enter the repository as owner/name"
                input.requestFocus()
            } else {
                prefs.edit().putStringSet("repos", saved() + name).apply()
                select(name)
                input.text.clear()
                input.clearFocus()
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
                notifyUser(if (github.covers(name)) "Added $name." else "Added $name. Now tap Copy key.")
            }
        }, gap(12))
        form.visibility = if (github.signedIn) View.GONE else View.VISIBLE
        page.addView(link("Enter repository manually", Icon.PLUS) {
            form.visibility = if (form.visibility == View.GONE) View.VISIBLE else View.GONE
        }, gap(12))
        page.addView(form, gap(8))
        page.addView(heading("My repositories"), gap(24))
        repoList = column()
        page.addView(repoList, gap())
        refreshRepos()
    }

    private fun refreshRepos(): Unit = with(ui) {
        showAccount()
        showAuthor()
        repoList.removeAllViews()
        val names = saved().sorted()
        if (names.isEmpty()) {
            repoList.addView(label("Add a repository above.", 15, muted), gap(8))
        }
        for (name in names) {
            val active = name == selected
            val item = card()
            if (active) item.background = shape(surface, green, 18)
            val open = button(name) {
                select(name)
                showPage(Page.COMMIT)
            }.apply {
                contentDescription = if (active) "$name, selected. Open Commit" else "Open $name"
                text = withIcon(if (active) Icon.CHECK else Icon.REPO, name, if (active) green else muted)
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(0, 0, 0, 0)
                textSize = 17f
            }
            item.addView(open, gap())
            val fetched = File(filesDir, name.replace("/", "__") + "/work/.git/FETCH_HEAD")
            val details = listOfNotNull(
                github.visibility(name),
                "Target: " + (prefs.getString("branch:$name", null) ?: "default"),
                if (fetched.exists()) "Fetched " + android.text.format.DateUtils.getRelativeTimeSpanString(fetched.lastModified())
                else "Not fetched yet"
            ).joinToString(" · ")
            item.addView(label(details, 13, muted), gap(4))
            val controls = row()
            if (github.covers(name)) controls.addView(label("Uses GitHub sign-in", 14, muted), weight())
            else controls.addView(button("Copy key", green) { copyKey(name) }.apply {
                text = withIcon(Icon.KEY, "Copy key", green)
                contentDescription = "Copy key for $name"
                background = interactive(tint)
            }, weight())
            controls.addView(iconButton(Icon.EDIT, "Edit $name") { editRepo(name) },
                gap(0, -2).apply { marginStart = dp(8) })
            controls.addView(iconButton(Icon.DELETE, "Delete $name", danger) { deleteRepo(name) },
                gap(0, -2).apply { marginStart = dp(8) })
            item.addView(controls, gap(8))
            repoList.addView(item, gap(12))
        }
        refreshTargets()
    }

    private fun showAccount(): Unit = with(ui) {
        account.removeAllViews()
        val card = card()
        if (github.signedIn) {
            card.addView(action("Add from GitHub", Icon.PLUS, primary = true) { loadGitHubRepos() })
            card.addView(link("Choose repository access", Icon.KEY) { manageAccess() }, gap(8))
        } else {
            card.addView(action("Sign in with GitHub", Icon.USER, primary = true) { signIn() })
            card.addView(label("Or add a repository below and use a deploy key.", 14, muted), gap(8))
        }
        account.addView(card, gap(16))
    }

    private fun signIn() {
        if (github.clientId.isEmpty()) setUpGitHub() else startSignIn()
    }

    private fun setUpGitHub() = with(ui) {
        val form = column()
        val id = input("Client ID", code = true).apply { setText(github.clientId) }
        val slug = input("my-app-name", code = true).apply { setText(github.slug) }
        val validation = label("", 13, danger)
        formField(form, "GitHub App Client ID", id, 0)
        formField(form, "App URL name, from github.com/apps/NAME", slug)
        form.addView(validation, gap(8))
        val modal = dialog("GitHub App setup").setView(scrolling(form))
            .setPositiveButton("Continue", null).setNegativeButton("Cancel", null).present()
        modal.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val clientId = id.text.toString().trim()
            val error = githubSetupValidationError(clientId)
            if (error != null) {
                id.error = "Required"
                id.requestFocus()
                validation.text = error
            } else {
                github.clientId = clientId
                github.slug = slug.text.toString().trim()
                modal.dismiss()
                startSignIn()
            }
        }
    }

    private fun startSignIn() {
        if (signingIn) return
        perform("Contacting GitHub…") {
            val code = github.start()
            postResult { showCode(code) }
            "Enter the code on GitHub."
        }
    }

    private fun showCode(code: GitHub.Code) = with(ui) {
        signingIn = true
        var cancelled = false
        val body = column()
        body.addView(label(code.user, 28, ink, mono).apply {
            gravity = Gravity.CENTER
            setTextIsSelectable(true)
        }, gap(8))
        body.addView(label("Open GitHub, enter this code, then come back here.", 14, muted), gap(12))
        val state = label("Waiting for approval on GitHub…", 13, gold)
        body.addView(state, gap(12))
        val modal = dialog("Sign in with GitHub").setView(scrolling(body))
            .setPositiveButton("Copy & open", null).setNegativeButton("Cancel", null).present()
        modal.setCanceledOnTouchOutside(false)
        modal.setOnDismissListener {
            cancelled = true
            signingIn = false
        }
        modal.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", code.user))
            openUrl(code.url)
        }
        // A separate flag per attempt, so an old worker can never close a newer dialog.
        thread {
            val result = runCatching {
                github.await(code, { cancelled || isDestroyed }) { text -> postResult { state.text = text } }
            }
            postResult {
                if (result.getOrNull() == false) return@postResult
                // Close as soon as GitHub accepts; repositories load afterwards
                if (modal.isShowing) modal.dismiss()
                refreshRepos()
                val error = result.exceptionOrNull()
                if (error != null) notifyUser("Failed: ${error.message}", true)
                else finishSignIn()
            }
        }
    }

    private fun finishSignIn() {
        perform("Signed in. Loading your repositories…") {
            val all = github.refresh()
            postResult {
                refreshRepos()
                if (all.isEmpty()) askForAccess()
            }
            if (all.isEmpty()) "Signed in. Now choose repository access."
            else "Signed in as ${github.login}. Open Repos and tap Add from GitHub."
        }
    }

    /** A new account has not allowed the GitHub App to see any repository yet. */
    private fun askForAccess() = with(ui) {
        dialog("One more step")
            .setMessage("Choose which repositories EZyPush may use. After saving on GitHub, come back and tap Add from GitHub on Repos.")
            .setPositiveButton("Choose access") { _, _ ->
                showPage(Page.REPOS)
                manageAccess()
            }.setNegativeButton("Later", null).present()
    }

    private fun loadGitHubRepos() {
        perform("Loading repositories…") {
            val all = github.refresh()
            postResult {
                refreshRepos()
                pickRepos(all.filter { name -> saved().none { it.equals(name, true) } })
            }
            if (all.isEmpty()) "No repositories yet. Tap Choose repository access." else "${all.size} repositories available."
        }
    }

    private fun pickRepos(names: List<String>) = with(ui) {
        if (names.isEmpty()) return@with
        val checked = BooleanArray(names.size)
        dialog("Add repositories")
            .setMultiChoiceItems(names.toTypedArray(), checked) { _, index, on -> checked[index] = on }
            .setPositiveButton("Add") { _, _ ->
                val added = names.filterIndexed { index, _ -> checked[index] }
                if (added.isNotEmpty()) {
                    prefs.edit().putStringSet("repos", saved() + added).apply()
                    select(added.first())
                    notifyUser("Added ${added.size} repository(s).")
                }
            }.setNegativeButton("Cancel", null).present()
    }

    private fun manageAccess() {
        openUrl(if (github.slug.isEmpty()) "https://github.com/settings/installations"
            else "https://github.com/apps/${Uri.encode(github.slug)}/installations/new")
    }

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { notifyUser("No browser found. Open $url", true) }
    }

    private fun copyKey(name: String) {
        perform("Preparing deploy key…") {
            val key = Repo(filesDir, name, github).publicKey()
            postResult {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("key", key))
            }
            "Key for $name copied. Add it on GitHub: Settings > Deploy keys > Allow write access."
        }
    }

    private fun dirOf(name: String) = File(filesDir, name.replace("/", "__"))

    private fun editRepo(name: String) = with(ui) {
        val form = column()
        val input = input("owner/name", code = true).apply { setText(name) }
        formField(form, "GitHub repository", input, 0)
        form.addView(label("Renaming keeps the deploy key and removes the local copy, including unpushed commits.",
            14, gold), gap(12))
        val modal = dialog("Edit repository").setView(scrolling(form))
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).present()
        modal.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val new = input.text.toString().trim().removeSuffix(".git")
            when {
                new == name -> modal.dismiss()
                !validRepo(new) || new in saved() || dirOf(new).exists() ->
                    input.error = "Use a new name in the form owner/name"
                dirOf(name).exists() && !dirOf(name).renameTo(dirOf(new)) ->
                    input.error = "Could not rename"
                else -> {
                    saveDraft()
                    drafts.renameRepository(name, new)
                    renameSavedDrafts(name, new)
                    File(dirOf(new), "work").deleteRecursively()
                    prefs.edit().putStringSet("repos", saved() - name + new)
                        .putString("branch:$new", prefs.getString("branch:$name", null))
                        .remove("branch:$name").apply()
                    if (selected == name) select(new) else refreshRepos()
                    drafts.removeRepository(name)
                    removeSavedDrafts(name)
                    modal.dismiss()
                    notifyUser("Renamed. The deploy key was kept.")
                }
            }
        }
    }

    private fun deleteRepo(name: String) = with(ui) {
        dialog("Delete $name?")
            .setMessage("Removes it, its deploy key, any unpushed commits and its saved draft from this phone. Nothing on GitHub is deleted. If this is the app update repo, updates will need a new key.")
            .setPositiveButton("Delete") { _, _ ->
                dirOf(name).deleteRecursively()
                prefs.edit().putStringSet("repos", saved() - name).remove("branch:$name").apply()
                if (selected == name) select("") else refreshRepos()
                drafts.removeRepository(name)
                removeSavedDrafts(name)
                notifyUser("Deleted $name. Remove its key on GitHub too.")
            }.setNegativeButton("Cancel", null).present(destructive = true)
    }

    private fun buildSettings() = with(ui) {
        val page = pages.getValue(Page.SETTINGS)
        page.addView(heading("Settings", 25), gap(4))
        page.addView(heading("Appearance"), gap(24))
        page.addView(Switch(this@MainActivity).apply {
            text = withIcon(Icon.MOON, "Dark mode", muted)
            contentDescription = "Dark mode"
            textSize = 16f
            typeface = strong
            isChecked = dark
            background = interactive(surface, line, 14)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            minimumHeight = dp(60)
            setTextColor(ink)
            thumbTintList = ColorStateList.valueOf(if (dark) green else muted)
            trackTintList = ColorStateList.valueOf(if (dark) tint else line)
            setOnCheckedChangeListener { _, on ->
                if (!busy && on != dark) {
                    prefs.edit().putBoolean("dark", on).apply()
                    recreate()
                }
            }
        }, gap(12))
        page.addView(heading("EZyPush"), gap(24))
        page.addView(link("App update", Icon.DOWNLOAD) { showPage(Page.UPDATE) }, gap(12))
    }

    private fun buildUpdate() = with(ui) {
        val page = pages.getValue(Page.UPDATE)
        page.addView(button("Settings", green) { showPage(Page.SETTINGS) }.apply {
            contentDescription = "Back to Settings"
            text = withIcon(Icon.BACK, "Settings", green)
        }, gap(width = -2))
        page.addView(heading("App update", 25), gap(8))
        val form = card()
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        form.addView(label(withIcon(Icon.PHONE, "Installed version $version", green), 16, ink, strong))
        val source = input("owner/name", code = true).apply {
            id = 1006
            setText(prefs.getString("update", "").orEmpty().ifEmpty { BuildConfig.UPDATE_REPO })
        }
        formField(form, "App update repo", source, 20)
        form.addView(label("Updates come from this repository’s latest release.", 14, muted), gap(8))
        form.addView(action("Update app", Icon.DOWNLOAD, primary = true) {
            val name = source.text.toString().trim()
            if (!validRepo(name)) {
                source.error = "Enter the app’s repo as owner/name"
                source.requestFocus()
            } else {
                update(name, remember = true)
            }
        }, gap(20))
        page.addView(form, gap(16))
    }

    private val installedVersion get() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    private fun update(name: String, remember: Boolean = false) {
        perform("Checking for updates…") {
            val source = Update(name, github)
            val release = saveAfterCheck({ source.newer(installedVersion) }) {
                if (remember) prefs.edit().putString("update", name).apply()
            }
            if (release == null) "No update available." else {
                install(source.download(release, File(cacheDir, "update.apk")))
                "Confirm the update when asked."
            }
        }
    }

    /** Silent unless there is a newer release, so being offline never interrupts. */
    private fun checkOnLaunch() {
        val name = prefs.getString("update", "").orEmpty().trim().ifEmpty { BuildConfig.UPDATE_REPO }
        if (!validRepo(name)) return
        thread {
            val release = runCatching { Update(name, github).newer(installedVersion) }.getOrNull() ?: return@thread
            postResult {
                with(ui) {
                    dialog("Update available").setMessage("Version ${release.version} is ready. You have $installedVersion.")
                        .setPositiveButton("Update") { _, _ ->
                            showPage(Page.UPDATE)
                            update(name)
                        }.setNegativeButton("Later", null).present()
                }
            }
        }
    }

    private fun showPreview(result: String, onCancel: () -> Unit = {}, onCommit: (() -> Unit)? = null) {
        PreviewScreen(this, ui, selected, result, onCommit, onCancel).show()
    }

    private fun showText(title: String, value: String, diff: Boolean) = with(ui) {
        val out = SpannableStringBuilder()
        for (line in value.lineSequence().take(1500)) {
            val start = out.length
            out.append(line).append('\n')
            val tint = when {
                !diff -> null
                line.startsWith("+") -> green
                line.startsWith("-") -> danger
                line.startsWith("@@") -> blue
                else -> null
            }
            if (tint != null) out.setSpan(ForegroundColorSpan(tint), start, out.length, 33)
        }
        val body = label(out, 13, ink, mono).apply { setTextIsSelectable(true) }
        dialog(title).setView(scrolling(HorizontalScrollView(this@MainActivity).apply { addView(body) }))
            .setPositiveButton("Close", null).present()
    }

    private fun showGuide() = with(ui) {
        val list = column()
        fun step(icon: Icon, title: String, description: String) {
            val step = row().apply { gravity = Gravity.TOP }
            step.addView(icon(icon, green, 20).apply {
                background = shape(tint, radius = 10)
            }, LinearLayout.LayoutParams(dp(36), dp(36)))
            val text = column()
            text.addView(heading(title, 16))
            text.addView(label(description, 14, muted), gap(4))
            step.addView(text, weight(12))
            list.addView(step, gap(16))
        }
        step(Icon.USER, "Set your commit author", "Tap the profile at the top to sign in or set your commit author.")
        step(Icon.REPO, "Add a repository", "Open Repos and enter owner/name. Pick it after signing in, or type it yourself.")
        step(Icon.KEY, "Connect to GitHub", "On Repos, tap Sign in with GitHub. Or use a deploy key: Tap Copy key. In the repository’s GitHub settings, open Deploy keys, add the key and enable Allow write access.")
        step(Icon.COMMIT, "Make a commit", "On Commit, choose your repository and branch. Add files, a ZIP or write a file. Enter a message, preview changes and tap Commit & push.")
        step(Icon.SYNC, "Work locally", "Use Commit to local to save on this phone. Open Sync to push later, pull, compare branches or export a ZIP.")
        dialog("How to use EZyPush").setView(scrolling(list))
            .setPositiveButton("Got it") { _, _ -> prefs.edit().putBoolean("guided", true).apply() }.present()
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
            notifyUser("Update failed: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), true)
    }

    /** Keeps writes inside the repo and away from .git */
    private fun target(root: File, path: String): File {
        val f = File(root, path).canonicalFile
        val rel = f.path.removePrefix(root.canonicalPath + File.separator)
        require(rel != f.path && rel.split(File.separatorChar).none { it.equals(".git", true) }) { "Bad path: $path" }
        f.parentFile!!.mkdirs()
        return f
    }

    private fun nameOf(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "file"

    private fun retainReadPermission(uri: Uri, flags: Int) {
        if (flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION == 0) return
        val read = flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (read == 0) return
        try {
            contentResolver.takePersistableUriPermission(uri, read)
        } catch (_: SecurityException) {
            notifyUser("The selected file is available now but may not remain available after restarting.", true)
        }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (res != RESULT_OK || data == null) return
        if (req == 3) {
            data.data?.let(::exportTo)
            return
        }
        if (req == 2) {
            zip = data.data
            data.data?.let { retainReadPermission(it, data.flags) }
            showChosen()
            saveDraft()
            notifyUser("ZIP chosen. Hidden files are included.")
            return
        }
        val clip = data.clipData
        picked = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        renamedFiles = renamedFiles.filterKeys { it in picked }
        picked.forEach { retainReadPermission(it, data.flags) }
        showChosen()
        saveDraft()
        notifyUser("${picked.size} file(s) chosen")
    }
}
