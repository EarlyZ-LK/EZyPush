package com.repopush

import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import org.eclipse.jgit.api.Git

internal data class DraftKey(val repository: String, val branch: String?)
internal data class StagedFile(val path: String, val source: File)

internal const val UNASSIGNED_DRAFT_KEY = "__unassigned_draft__"

internal class DraftVault<T> {
    private val drafts = mutableMapOf<DraftKey, T>()

    fun save(repository: String, branch: String?, draft: T) {
        drafts[DraftKey(repository, branch)] = draft
    }

    fun load(repository: String, branch: String?): T? = drafts[DraftKey(repository, branch)]

    fun removeRepository(repository: String) {
        drafts.keys.removeAll { it.repository == repository }
    }

    fun renameRepository(from: String, to: String) {
        val moved = drafts.filterKeys { it.repository == from }
        removeRepository(from)
        moved.forEach { (key, draft) -> drafts[DraftKey(to, key.branch)] = draft }
    }

    fun renameBranch(repository: String, from: String, to: String) {
        val draft = drafts[DraftKey(repository, from)] ?: return
        drafts.remove(DraftKey(repository, from))
        drafts[DraftKey(repository, to)] = draft
    }

    fun removeBranch(repository: String, branch: String) {
        drafts.remove(DraftKey(repository, branch))
    }
}

internal fun missingWrittenFilePath(content: String, path: String, included: Boolean = true): Boolean =
    included && content.isNotEmpty() && path.isBlank()

internal fun ignoredRequestedPaths(requested: List<String>, ignored: Set<String>): List<String> {
    val normalized = ignored.map { it.replace('\\', '/').trimEnd('/') }.toSet()
    return requested.distinct().filter { requestedPath ->
        val path = requestedPath.replace('\\', '/').trimStart('/')
        normalized.any { ignoredPath ->
            path == ignoredPath || path.startsWith("$ignoredPath/")
        }
    }
}

internal fun ignoredRequestedPaths(git: Git, requested: List<String>): List<String> {
    if (requested.isEmpty()) return emptyList()
    val ignored = git.checkIgnore().addPath(*requested.toTypedArray()).call()
        .map { it.path }.toSet()
    return ignoredRequestedPaths(requested, ignored)
}

internal fun captureInputSnapshot(destination: File, openInput: () -> InputStream?, errorMessage: String) {
    val input = openInput() ?: error(errorMessage)
    input.use { source ->
        destination.outputStream().use { output -> source.copyTo(output) }
    }
}

internal fun <T> activeOrSavedDraft(isActiveBranch: Boolean, liveDraft: T, savedDraft: T?): T? =
    if (isActiveBranch) liveDraft else savedDraft

internal data class DraftTransfer(val targetKey: String, val serializedDraft: String, val sourceKey: String)

internal fun draftTransfer(repository: String, branch: String?, serializedDraft: String): DraftTransfer =
    DraftTransfer("draft:$repository:${branch.orEmpty()}", serializedDraft, "draft:$UNASSIGNED_DRAFT_KEY:")

internal fun stageZipSnapshot(
    zipSnapshot: File,
    sources: File,
    folder: String,
    stripTop: Boolean,
    validatePath: (String) -> Unit
): List<StagedFile> {
    fun zipEntries(action: (String, ZipInputStream) -> Unit) {
        ZipInputStream(zipSnapshot.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val parts = entry.name.split("/")
                if (!entry.isDirectory && parts[0] != "__MACOSX" && parts.none { it.equals(".git", true) })
                    action(entry.name, zip)
            }
        }
    }

    val names = mutableListOf<String>()
    zipEntries { name, _ -> names += name }
    require(names.isNotEmpty()) { "No files found in that zip" }
    val top = names[0].substringBefore('/') + "/"
    val prefix = if (stripTop && !top.startsWith(".") && names.all { it.startsWith(top) }) top else ""
    val result = mutableListOf<StagedFile>()
    zipEntries { name, zip ->
        val path = listOf(folder, name.removePrefix(prefix)).filter { it.isNotEmpty() }.joinToString("/")
        validatePath(path)
        val source = File(sources, "zip-entry-${result.size}")
        source.outputStream().use { zip.copyTo(it) }
        result += StagedFile(path, source)
    }
    return result
}

internal fun cleanupStaging(directory: File) {
    directory.deleteRecursively()
}

internal fun duplicateDestinations(root: File, paths: List<String>): List<String> {
    val base = root.canonicalPath + File.separator
    return paths.groupBy { File(root, it).canonicalPath }
        .filterValues { it.size > 1 }
        .keys.map { canonical ->
            if (canonical.startsWith(base)) canonical.removePrefix(base)
            else paths.first { File(root, it).canonicalPath == canonical }
        }.sorted()
}

internal fun validRepositoryName(value: String): Boolean =
    Regex("[\\w.-]+/[\\w.-]+").matches(value)

internal fun githubSetupValidationError(clientId: String): String? =
    if (clientId.isBlank()) "Enter the GitHub App Client ID to continue." else null

internal fun branchTargetLabel(target: String, checkedOut: String?): String =
    if (checkedOut == null || checkedOut == target) "Branch: $target"
    else "Target: $target · Checked out: $checkedOut"

internal fun accessLabel(signedIn: Boolean, coversRepository: Boolean): String =
    if (signedIn && coversRepository) "Access: GitHub sign-in" else "Access: deploy key"

internal enum class BranchChange { CREATE, RENAME, DELETE }

/** A rename is sent as "create the new name and delete the old one". */
internal fun branchChange(to: String?, delete: Boolean): BranchChange = when {
    to == null -> BranchChange.DELETE
    delete -> BranchChange.RENAME
    else -> BranchChange.CREATE
}
