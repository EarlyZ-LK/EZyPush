package com.repopush

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.RefUpdate
import org.eclipse.jgit.revwalk.RevCommit

internal data class BranchCommits(
    val incoming: List<RevCommit>,
    val outgoing: List<RevCommit>
)

internal enum class CommitAction { CREATE_COMMIT, PUSH_EXISTING, NO_CHANGES }

internal fun commitAction(hasChanges: Boolean, push: Boolean, existingCommitCount: Int): CommitAction =
    when {
        hasChanges -> CommitAction.CREATE_COMMIT
        push && existingCommitCount > 0 -> CommitAction.PUSH_EXISTING
        else -> CommitAction.NO_CHANGES
    }

internal fun reviewedCommitCount(existingCommitCount: Int, hasChanges: Boolean): Int =
    existingCommitCount + if (hasChanges) 1 else 0

internal fun branchCommits(git: Git, local: ObjectId?, remote: ObjectId?): BranchCommits {
    fun reachable(start: ObjectId?, exclude: ObjectId?): List<RevCommit> {
        if (start == null) return emptyList()
        val log = git.log().add(start)
        if (exclude != null) log.not(exclude)
        return log.call().toList()
    }

    return BranchCommits(
        incoming = reachable(remote, local),
        outgoing = reachable(local, remote)
    )
}

internal fun requireRemoteBranch(remote: ObjectId?, branch: String): ObjectId =
    checkNotNull(remote) { "Remote branch $branch is missing. Nothing was discarded." }

internal fun discardBranchCommits(git: Git, branch: String, remote: ObjectId) {
    val localRef = "refs/heads/$branch"
    check(git.repository.findRef(localRef) != null) { "Local branch $branch is not available." }
    if (git.repository.branch == branch) {
        check(git.status().call().isClean) {
            "Uncommitted file changes are present. Commit or remove them before discarding commits."
        }
        git.reset().setMode(org.eclipse.jgit.api.ResetCommand.ResetType.HARD)
            .setRef(remote.name).call()
        return
    }

    val update = git.repository.updateRef(localRef).apply {
        setNewObjectId(remote)
        setForceUpdate(true)
    }
    check(update.update() in setOf(
        RefUpdate.Result.NEW, RefUpdate.Result.FORCED, RefUpdate.Result.FAST_FORWARD,
        RefUpdate.Result.NO_CHANGE
    )) { "Could not update local branch $branch: ${update.result}" }
}

internal fun updateLocalBranchAfterRemoteChange(
    git: Git,
    from: String,
    to: String?,
    delete: Boolean,
    fallback: String?
) {
    val repository = git.repository
    if (to != null && delete && repository.findRef("refs/heads/$from") != null) {
        git.branchRename().setOldName(from).setNewName(to).call()
    } else if (delete && repository.findRef("refs/heads/$from") != null) {
        if (repository.branch == from) {
            val checkout = git.checkout().setName(checkNotNull(fallback))
            if (repository.findRef("refs/heads/$fallback") == null)
                checkout.setCreateBranch(true).setStartPoint("origin/$fallback")
            checkout.call()
        }
        git.branchDelete().setBranchNames(from).setForce(true).call()
    }
}

internal fun requireAvailableBranchRename(git: Git, from: String, to: String) {
    val repository = git.repository
    require(org.eclipse.jgit.lib.Repository.isValidRefName("refs/heads/$to")) {
        "That branch name is not allowed."
    }
    check(repository.findRef("refs/remotes/origin/$from") != null) {
        "Branch $from is not on GitHub."
    }
    check(repository.findRef("refs/remotes/origin/$to") == null) {
        "Branch $to already exists on GitHub."
    }
    check(repository.findRef("refs/heads/$to") == null) {
        "A local branch named $to already exists. Rename or delete it before continuing."
    }
    // Git cannot store both a branch and a sub-branch under the same ref path.
    check(!repository.refDatabase.isNameConflicting("refs/heads/$to") &&
          !repository.refDatabase.isNameConflicting("refs/remotes/origin/$to")) {
        "Branch $to conflicts with an existing branch path. Choose a different name."
    }
}

internal fun pushActionLabel(commitCount: Int, branch: String): String {
    val noun = if (commitCount == 1) "commit" else "commits"
    return "Push $commitCount $noun to $branch"
}

internal fun previewCommitSummary(existingCommitCount: Int, hasNewChanges: Boolean): String = when {
    existingCommitCount == 0 && !hasNewChanges -> "No changes to commit or push."
    existingCommitCount == 0 && hasNewChanges -> "New changes will create one commit."
    existingCommitCount > 0 && !hasNewChanges -> "Existing local commits: $existingCommitCount. No additional file changes detected."
    else -> "Existing local commits: $existingCommitCount plus 1 proposed new commit."
}

internal fun pushFailureMessage(detail: String, nonFastForward: Boolean): String =
    if (nonFastForward)
        "Committed locally. Push failed because the remote contains newer changes. $detail"
    else "Committed locally. Push failed: $detail"
