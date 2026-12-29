package com.repopush

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.PersonIdent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RegressionTest {
    private fun repository(): Pair<File, Git> {
        val directory = Files.createTempDirectory("ezypush-test").toFile()
        return directory to Git.init().setDirectory(directory).call()
    }

    private fun commit(git: Git, name: String, content: String): String {
        File(git.repository.workTree, name).writeText(content)
        git.add().addFilepattern(name).call()
        return git.commit().setMessage(name).setAuthor(PersonIdent("Test", "test@example.com"))
            .setCommitter(PersonIdent("Test", "test@example.com")).call().name
    }

    @Test fun discardMovesOnlyTheNamedBranchAndPreservesSharedCommitOnOtherBranch() {
        val (directory, git) = repository()
        try {
            val base = commit(git, "base.txt", "base")
            val outgoing = commit(git, "local.txt", "local")
            val branch = git.repository.branch
            git.branchCreate().setName("keep").call()
            git.repository.updateRef("refs/remotes/origin/$branch").apply {
                setNewObjectId(git.repository.resolve(base))
            }.update()

            discardBranchCommits(git, branch, git.repository.resolve(base))

            assertEquals(base, git.repository.resolve("refs/heads/$branch").name)
            assertEquals(outgoing, git.repository.resolve("refs/heads/keep").name)
        } finally {
            git.close()
            directory.deleteRecursively()
        }
    }

    @Test fun missingRemoteBranchBlocksDiscardWithoutChangingLocalBranch() {
        val (directory, git) = repository()
        try {
            val local = commit(git, "local.txt", "local")
            val branch = git.repository.branch
            val error = runCatching { requireRemoteBranch(null, "feature") }.exceptionOrNull()
            assertTrue(error?.message.orEmpty().contains("Nothing was discarded"))
            assertEquals(local, git.repository.resolve("refs/heads/$branch").name)
        } finally {
            git.close()
            directory.deleteRecursively()
        }
    }

    @Test fun discardProtectsUncommittedFiles() {
        val (directory, git) = repository()
        try {
            val base = commit(git, "base.txt", "base")
            commit(git, "local.txt", "local")
            val branch = git.repository.branch
            git.repository.updateRef("refs/remotes/origin/$branch").apply {
                setNewObjectId(git.repository.resolve(base))
            }.update()
            val unsaved = File(git.repository.workTree, "base.txt")
            unsaved.writeText("unsaved")

            val error = runCatching { discardBranchCommits(git, branch, git.repository.resolve(base)) }
                .exceptionOrNull()

            assertTrue(error?.message.orEmpty().contains("Uncommitted file changes"))
            assertEquals("unsaved", unsaved.readText())
        } finally {
            git.close()
            directory.deleteRecursively()
        }
    }

    @Test fun branchComparisonSeparatesIncomingAndOutgoingCommitsAfterDivergence() {
        val (directory, git) = repository()
        try {
            val base = commit(git, "base.txt", "base")
            val local = commit(git, "local.txt", "local")
            git.branchCreate().setName("remote-main").setStartPoint(base).call()
            git.checkout().setName("remote-main").call()
            val remote = commit(git, "remote.txt", "remote")
            git.repository.updateRef("refs/remotes/origin/main").apply {
                setNewObjectId(git.repository.resolve("HEAD"))
            }.update()

            val result = branchCommits(
                git, git.repository.resolve(local), git.repository.resolve(remote)
            )

            assertEquals(listOf("remote.txt"), result.incoming.map { it.shortMessage })
            assertEquals(listOf("local.txt"), result.outgoing.map { it.shortMessage })
        } finally {
            git.close()
            directory.deleteRecursively()
        }
    }

    @Test fun commitReviewCountsPreviouslyUnpushedAndNewChanges() {
        assertEquals(3, reviewedCommitCount(2, true))
        assertEquals(2, reviewedCommitCount(2, false))
        assertEquals("Push 3 commits to main", pushActionLabel(3, "main"))
        assertEquals("Push 1 commit to feature", pushActionLabel(1, "feature"))
    }

    @Test fun pushFailureExplainsLocalCommitAndRemoteRecovery() {
        assertEquals(CommitAction.PUSH_EXISTING, commitAction(false, true, 2))
        assertEquals(CommitAction.NO_CHANGES, commitAction(false, true, 0))
        assertEquals(CommitAction.CREATE_COMMIT, commitAction(true, true, 2))
        assertEquals(
            "Committed locally. Push failed because the remote contains newer changes. rejected",
            pushFailureMessage("rejected", true)
        )
    }

    @Test fun draftVaultKeepsInputsSeparateByRepositoryAndBranch() {
        val drafts = DraftVault<String>()
        drafts.save("owner/one", "main", "main draft")
        drafts.save("owner/one", "feature", "feature draft")
        drafts.save("owner/two", "main", "other repo draft")
        assertEquals("main draft", drafts.load("owner/one", "main"))
        assertEquals("feature draft", drafts.load("owner/one", "feature"))
        assertEquals("other repo draft", drafts.load("owner/two", "main"))
        assertNull(drafts.load("owner/two", "feature"))
        drafts.renameRepository("owner/two", "owner/renamed")
        assertNull(drafts.load("owner/two", "main"))
        assertEquals("other repo draft", drafts.load("owner/renamed", "main"))
        drafts.removeRepository("owner/one")
        assertNull(drafts.load("owner/one", "main"))
    }

    @Test fun writtenContentRequiresItsOwnPath() {
        assertTrue(missingWrittenFilePath("text", ""))
        assertFalse(missingWrittenFilePath("", ""))
        assertFalse(missingWrittenFilePath("text", "notes.txt"))
    }

    @Test fun duplicateDestinationsIncludeCanonicalEquivalentPaths() {
        val root = Files.createTempDirectory("ezypush-path-test").toFile()
        try {
            val conflicts = duplicateDestinations(root, listOf("same.txt", "dir/../same.txt", "other.txt"))
            assertEquals(listOf("same.txt"), conflicts)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun branchAndAuthenticationLabelsExposeActualState() {
        assertEquals("Target: feature · Checked out: main", branchTargetLabel("feature", "main"))
        assertEquals("Branch: main", branchTargetLabel("main", "main"))
        assertEquals("Access: deploy key", accessLabel(false, false))
        assertEquals("Access: GitHub sign-in", accessLabel(true, true))
    }

    @Test fun invalidUpdateSourceAndEmptyGitHubSetupAreRejected() {
        assertFalse(validRepositoryName("example/"))
        assertTrue(validRepositoryName("owner/repository"))
        assertNotNull(githubSetupValidationError(""))
        assertNull(githubSetupValidationError("client-id"))
    }

    @Test fun unassignedDraftAndBranchDraftOperationsRemainIsolated() {
        val drafts = DraftVault<String>()
        drafts.save(UNASSIGNED_DRAFT_KEY, null, "before first repository")
        assertEquals("before first repository", drafts.load(UNASSIGNED_DRAFT_KEY, null))
        drafts.save("owner/repo", "main", "main draft")
        drafts.renameBranch("owner/repo", "main", "feature")
        assertNull(drafts.load("owner/repo", "main"))
        assertEquals("main draft", drafts.load("owner/repo", "feature"))
        drafts.removeBranch("owner/repo", "feature")
        assertNull(drafts.load("owner/repo", "feature"))
    }

    @Test fun previewSeparatesEmptyExistingAndProposedCommitStates() {
        assertEquals("No changes to commit or push.", previewCommitSummary(0, false))
        assertEquals("New changes will create one commit.", previewCommitSummary(0, true))
        assertEquals(
            "Existing local commits: 2. No additional file changes detected.",
            previewCommitSummary(2, false)
        )
        assertEquals(
            "Existing local commits: 2 plus 1 proposed new commit.",
            previewCommitSummary(2, true)
        )
    }
}
