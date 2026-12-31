package com.repopush

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.lib.PersonIdent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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

    @Test fun textOnlyDraftIsMeaningfulAndBranchRenameNeverOverwritesAnotherDraft() {
        assertTrue(hasDraftContent(0, false, "", "", "draft body", ""))
        assertTrue(hasDraftContent(0, false, "", "", "", "commit message"))
        assertFalse(hasStoredDraftContent(0, false, "", "", "", ""))
        assertTrue(hasStoredDraftContent(0, false, "", "", "body", ""))
        assertTrue(hasStoredDraftContent(0, false, "", "", " ", ""))

        val drafts = DraftVault<String>()
        drafts.save("owner/repo", "feature", "source draft")
        drafts.save("owner/repo", "renamed", "destination draft")
        val error = runCatching { drafts.renameBranch("owner/repo", "feature", "renamed") }
            .exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("draft already exists"))
        assertEquals("source draft", drafts.load("owner/repo", "feature"))
        assertEquals("destination draft", drafts.load("owner/repo", "renamed"))

        drafts.save("owner/repo", "old-name", "current draft")
        drafts.save("owner/repo", "new-name", "")
        drafts.renameBranch("owner/repo", "old-name", "new-name", replaceEmptyDestination = true)
        assertNull(drafts.load("owner/repo", "old-name"))
        assertEquals("current draft", drafts.load("owner/repo", "new-name"))
    }

    @Test fun branchRenameRejectsBothRefPathConflictDirectionsAndAllowsSiblingNames() {
        val (directory, git) = repository()
        try {
            val head = git.repository.resolve("HEAD")
            git.repository.updateRef("refs/remotes/origin/feature").apply {
                setNewObjectId(head)
                setForceUpdate(true)
            }.update()

            fun update(ref: String) {
                git.repository.updateRef(ref).apply {
                    setNewObjectId(head)
                    setForceUpdate(true)
                }.update()
            }
            fun delete(ref: String) {
                git.repository.updateRef(ref).delete()
            }
            fun conflict(to: String): Throwable? =
                runCatching { requireAvailableBranchRename(git, "feature", to) }.exceptionOrNull()

            update("refs/heads/release")
            assertTrue(conflict("release/v2")?.message.orEmpty().contains("conflicts with an existing branch path"))
            delete("refs/heads/release")
            update("refs/heads/release/v1")
            assertTrue(conflict("release")?.message.orEmpty().contains("conflicts with an existing branch path"))
            delete("refs/heads/release/v1")

            update("refs/remotes/origin/release")
            assertTrue(conflict("release/v2")?.message.orEmpty().contains("conflicts with an existing branch path"))
            delete("refs/remotes/origin/release")
            update("refs/remotes/origin/release/v2")
            assertTrue(conflict("release")?.message.orEmpty().contains("conflicts with an existing branch path"))
            update("refs/heads/release/v1")
            update("refs/heads/release/v2")
            update("refs/remotes/origin/release/v1")
            assertNull(conflict("release/v3"))

        } finally {
            git.close()
            directory.deleteRecursively()
        }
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

    @Test fun transferredDraftIsWrittenToRepositoryKeyBeforeUnassignedKeyIsRemoved() {
        val serialized = """{"path":"notes.txt","content":"body","message":"change","files":["content://selected/file.txt"]}"""
        val transfer = draftTransfer("owner/repo", "main", serialized)
        assertEquals("draft:owner/repo:main", transfer.targetKey)
        assertEquals("draft:__unassigned_draft__:", transfer.sourceKey)
        assertEquals(serialized, transfer.serializedDraft)
        val savedPreferences = mutableMapOf(transfer.sourceKey to transfer.serializedDraft)
        savedPreferences[transfer.targetKey] = transfer.serializedDraft
        savedPreferences.remove(transfer.sourceKey)
        assertEquals(transfer.serializedDraft, savedPreferences[transfer.targetKey])
        assertFalse(savedPreferences.containsKey(transfer.sourceKey))
    }

    @Test fun ignoreRulesRespectTrackedPathsParentsNestedNegationsAndExcludes() {
        val (directory, git) = repository()
        try {
            File(directory, "tracked.tmp").writeText("tracked")
            git.add().addFilepattern("tracked.tmp").call()
            File(directory, ".gitignore").writeText(
                "*.tmp\n!keep.tmp\nignored-dir/\nnested/*.log\n"
            )
            File(directory, "nested").mkdirs()
            File(directory, "nested/.gitignore").writeText("!keep.log\n")
            git.add().addFilepattern(".gitignore").addFilepattern("nested/.gitignore")
                .call()
            git.commit().setMessage("ignore tmp").setAuthor(PersonIdent("Test", "test@example.com"))
                .setCommitter(PersonIdent("Test", "test@example.com")).call()
            val exclude = File(git.repository.directory, "info/exclude")
            Files.createDirectories(exclude.toPath().parent)
            exclude.writeText("excluded.dat\n")
            val global = File(directory, "global-ignore").apply { writeText("global.dat\n") }
            git.repository.config.setString("core", null, "excludesFile", global.absolutePath)
            git.repository.config.save()

            assertEquals(
                listOf("new.tmp", "ignored-dir/keep.txt", "nested/a.log", "excluded.dat", "global.dat"),
                ignoredRequestedPaths(git, listOf(
                    "tracked.tmp", "keep.tmp", "new.tmp", "ignored-dir/keep.txt",
                    "nested/a.log", "nested/keep.log", "excluded.dat", "global.dat", "normal.txt"
                ))
            )
        } finally {
            git.close()
            directory.deleteRecursively()
        }
    }

    @Test fun ignoredSelectionStillAllowsExplicitNonIgnoredSubsetAndKeepsIgnoredInput() {
        val requested = listOf("save.txt", "notes.tmp")
        val ignored = ignoredRequestedPaths(requested, setOf("notes.tmp"))
        assertEquals(listOf("notes.tmp"), ignored)
        assertEquals(listOf("save.txt"), requested - ignored.toSet())
    }

    @Test fun pushAndPreviewRefreshRefsButLocalCommitDoesNot() {
        assertTrue(shouldRefreshRefsForCommit(push = true, preview = false))
        assertTrue(shouldRefreshRefsForCommit(push = false, preview = true))
        assertFalse(shouldRefreshRefsForCommit(push = false, preview = false))
    }

    @Test fun branchRenameCollisionOnLocalOnlyBranchDoesNotChangeLocalRemoteRefs() {
        val remoteDirectory = Files.createTempDirectory("ezypush-remote").toFile()
        val seedDirectory = Files.createTempDirectory("ezypush-seed").toFile()
        val cloneDirectory = Files.createTempDirectory("ezypush-clone").toFile()
        val remote = Git.init().setDirectory(remoteDirectory).setBare(true).call()
        val seed = Git.init().setDirectory(seedDirectory).call()
        var clone: Git? = null
        try {
            val base = commit(seed, "base.txt", "base")
            val main = seed.repository.branch
            seed.branchCreate().setName("feature").setStartPoint(base).call()
            seed.push().setRemote(remoteDirectory.toURI().toString()).setRefSpecs(
                RefSpec("refs/heads/$main:refs/heads/$main"),
                RefSpec("refs/heads/feature:refs/heads/feature")
            ).call()
            val checkout = Git.cloneRepository().setURI(remoteDirectory.toURI().toString())
                .setDirectory(cloneDirectory).call()
            clone = checkout
            checkout.checkout().setCreateBranch(true).setName("feature").setStartPoint("origin/feature").call()
            checkout.branchCreate().setName("renamed").setStartPoint("feature").call()

            val featureId = checkout.repository.resolve("refs/heads/feature").name
            val conflictingLocalId = checkout.repository.resolve("refs/heads/renamed").name
            val beforeRemoteFeature = remote.repository.resolve("refs/heads/feature").name
            val error = runCatching { requireAvailableBranchRename(checkout, "feature", "renamed") }
                .exceptionOrNull()

            assertTrue(error?.message.orEmpty().contains("local branch named renamed"))
            assertEquals(featureId, checkout.repository.resolve("refs/heads/feature").name)
            assertEquals(conflictingLocalId, checkout.repository.resolve("refs/heads/renamed").name)
            assertEquals(beforeRemoteFeature, remote.repository.resolve("refs/heads/feature").name)
            assertNull(remote.repository.resolve("refs/heads/renamed"))

            checkout.branchDelete().setBranchNames("renamed").call()
            seed.branchCreate().setName("renamed").setStartPoint(base).call()
            seed.push().setRemote(remoteDirectory.toURI().toString())
                .setRefSpecs(RefSpec("refs/heads/renamed:refs/heads/renamed")).call()
            checkout.fetch().call()
            val beforeRemoteRename = remote.repository.resolve("refs/heads/renamed").name
            val remoteConflict = runCatching {
                requireAvailableBranchRename(checkout, "feature", "renamed")
            }.exceptionOrNull()
            assertTrue(remoteConflict?.message.orEmpty().contains("already exists on GitHub"))
            assertNull(checkout.repository.resolve("refs/heads/renamed"))
            assertEquals(featureId, checkout.repository.resolve("refs/heads/feature").name)
            assertEquals(beforeRemoteFeature, remote.repository.resolve("refs/heads/feature").name)
            assertEquals(beforeRemoteRename, remote.repository.resolve("refs/heads/renamed").name)
        } finally {
            clone?.close()
            seed.close()
            remote.close()
            cloneDirectory.deleteRecursively()
            seedDirectory.deleteRecursively()
            remoteDirectory.deleteRecursively()
        }
    }

    @Test fun activeBranchDeletionWarningUsesLiveDraftAndCancelKeepsIt() {
        val live = "draft typed while branch is active"
        val saved = "older saved draft"
        assertEquals(live, activeOrSavedDraft(true, live, saved))
        assertEquals(saved, activeOrSavedDraft(false, live, saved))
    }

    @Test fun zipImportOpensChangingProviderOnceAndUsesCapturedBytesForDestinationsAndContent() {
        val root = Files.createTempDirectory("ezypush-zip-snapshot").toFile()
        try {
            fun zipBytes(value: String): ByteArray {
                val output = java.io.ByteArrayOutputStream()
                ZipOutputStream(output).use { zip ->
                    zip.putNextEntry(ZipEntry("package/notes.txt"))
                    zip.write(value.toByteArray())
                    zip.closeEntry()
                }
                return output.toByteArray()
            }
            val snapshot = File(root, "snapshot.zip")
            var opens = 0
            val providerVersions = listOf("reviewed bytes", "changed bytes", "third-open bytes").map { zipBytes(it) }
            captureInputSnapshot(snapshot, {
                ByteArrayInputStream(providerVersions[opens++])
            }, "provider unavailable")
            val staged = stageZipSnapshot(snapshot, File(root, "sources").apply { mkdirs() }, "", true) {}

            assertEquals(listOf("notes.txt"), staged.map { it.path })
            assertEquals("reviewed bytes", staged.single().source.readText())
            assertEquals(listOf("notes.txt"), duplicateDestinations(root, staged.map { it.path } + "notes.txt"))
            assertEquals(1, opens)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun removingWrittenPathExcludesTextFromValidationButKeepsNormalValidation() {
        assertFalse(missingWrittenFilePath("kept separately", "", included = false))
        assertTrue(missingWrittenFilePath("active content", ""))
        assertFalse(missingWrittenFilePath("active content", "notes/draft.txt"))
    }

    @Test fun interruptedOperationCanRemoveItsStagingDirectory() {
        val staging = Files.createTempDirectory("ezypush-staging").toFile()
        File(staging, "partial").writeText("incomplete")
        cleanupStaging(staging)
        assertFalse(staging.exists())
    }

    @Test fun deletingCheckedOutBranchKeepsRepositoryAndChecksOutFallback() {
        val (directory, git) = repository()
        try {
            commit(git, "base.txt", "base")
            val fallback = git.repository.branch
            git.branchCreate().setName("feature").call()
            git.checkout().setName("feature").call()

            updateLocalBranchAfterRemoteChange(git, "feature", null, true, fallback)

            assertEquals(fallback, git.repository.branch)
            assertNull(git.repository.findRef("refs/heads/feature"))
            assertTrue(File(directory, ".git").isDirectory)
            assertEquals("base", File(directory, "base.txt").readText())
        } finally {
            git.close()
            directory.deleteRecursively()
        }
    }

    @Test fun renamingCheckedOutBranchPreservesItsWorkingCopy() {
        val (directory, git) = repository()
        try {
            commit(git, "base.txt", "base")
            git.branchCreate().setName("feature").call()
            git.checkout().setName("feature").call()
            File(directory, "feature.txt").writeText("feature work")

            updateLocalBranchAfterRemoteChange(git, "feature", "renamed", true, null)

            assertEquals("renamed", git.repository.branch)
            assertNull(git.repository.findRef("refs/heads/feature"))
            assertNotNull(git.repository.findRef("refs/heads/renamed"))
            assertEquals("feature work", File(directory, "feature.txt").readText())
            assertTrue(File(directory, ".git").isDirectory)
        } finally {
            git.close()
            directory.deleteRecursively()
        }
    }
}
