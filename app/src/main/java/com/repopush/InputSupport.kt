package com.repopush

import java.io.File

internal data class DraftKey(val repository: String, val branch: String?)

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

internal fun missingWrittenFilePath(content: String, path: String): Boolean =
    content.isNotEmpty() && path.isBlank()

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
