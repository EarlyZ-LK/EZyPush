package com.repopush

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import org.eclipse.jgit.api.CheckoutCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.api.TransportConfigCallback
import org.eclipse.jgit.diff.DiffEntry
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.dircache.DirCacheIterator
import org.eclipse.jgit.treewalk.AbstractTreeIterator
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import java.io.ByteArrayOutputStream
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.SshTransport
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.transport.JschConfigSessionFactory
import org.eclipse.jgit.transport.OpenSshConfig
import org.eclipse.jgit.util.FS
import java.io.File

// Port 443 works on mobile networks that block port 22. Host key is GitHub's published ECDSA key.
private const val HOST_KEY = "[ssh.github.com]:443 ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBEmKSENjQEezOmxkZMy7opKgwFB9nkt5YRrYMjNuG5N87uRgg6CLrbo5wAdT/y6v0mKV0U2w0WZ2YB/++Tpockg="

/** Patch text per file from the latest preview or compare. */
val patches = java.util.concurrent.ConcurrentHashMap<String, String>()

class Repo(base: File, val name: String, private val github: GitHub) {
    // Sign-in covers this repo: use HTTPS. Otherwise fall back to its deploy key over SSH.
    private val signIn = github.covers(name)
    private val root = File(base, name.replace("/", "__"))
    private val key = File(root, "id_rsa")
    private val pub = File(root, "id_rsa.pub")
    val work = File(root, "work")

    fun publicKey(): String {
        if (!pub.exists()) {
            root.mkdirs()
            val pair = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 4096)
            pair.writePrivateKey(key.path)
            pair.writePublicKey(pub.path, "repopush")
            pair.dispose()
        }
        return pub.readText().trim()
    }

    private val auth = TransportConfigCallback { transport ->
        if (signIn) transport.credentialsProvider = UsernamePasswordCredentialsProvider("x-access-token", github.token())
        else if (transport is SshTransport) transport.sshSessionFactory = object : JschConfigSessionFactory() {
            override fun createDefaultJSch(fs: FS) = JSch().apply {
                addIdentity(key.path)
                setKnownHosts(HOST_KEY.byteInputStream())
            }
            override fun configure(hc: OpenSshConfig.Host, session: Session) {
                session.setConfig("StrictHostKeyChecking", "yes")
                session.setConfig("server_host_key", "ecdsa-sha2-nistp256")
                session.setConfig("PreferredAuthentications", "publickey")
            }
        }
    }

    private val url = if (signIn) "https://github.com/$name.git" else "ssh://git@ssh.github.com:443/$name.git"

    private fun prepare() {
        if (!signIn) publicKey()
    }

    fun branches(): List<String> {
        prepare()
        return Git.lsRemoteRepository().setRemote(url).setHeads(true).setTransportConfigCallback(auth)
            .call().map { it.name.removePrefix("refs/heads/") }.sorted()
    }

    /** Clones if needed, then makes the local copy match GitHub. */
    private fun sync(wanted: String?, fetch: Boolean = true): Git {
        prepare()
        if (!File(work, ".git/config").exists()) {
            check(!work.exists() || work.listFiles().isNullOrEmpty()) {
                "The local repository folder contains files but is not a Git checkout. Move them before cloning."
            }
            Git.cloneRepository().setURI(url)
                .setDirectory(work).setTransportConfigCallback(auth).call().close()
        }
        val git = Git.open(work)
        try {
            // The sign-in method can change after cloning
            git.repository.config.apply {
                setString("remote", "origin", "url", url)
                save()
            }
            if (fetch) git.fetch().setTransportConfigCallback(auth).setRemoveDeletedRefs(true).call()
            if (wanted != null && wanted != git.repository.branch) {
                checkNotNull(git.repository.resolve("refs/remotes/origin/$wanted")) {
                    "Branch $wanted is not on GitHub. Choose another."
                }
                check(git.status().call().isClean) {
                    "Uncommitted file changes are present. Commit them before switching branches."
                }
                val localExists = git.repository.findRef("refs/heads/$wanted") != null
                val checkout = git.checkout().setName(wanted)
                if (!localExists) checkout.setCreateBranch(true).setStartPoint("origin/$wanted")
                checkout.call()
            }
            // Fast-forward a clean local branch, but never overwrite uncommitted files or commits.
            val remote = git.repository.resolve("refs/remotes/origin/${git.repository.branch}")
            check(git.status().call().isClean) {
                "Uncommitted file changes are present. Commit them before syncing."
            }
            if (remote != null && unpushed(git).isEmpty()) {
                git.reset().setMode(ResetCommand.ResetType.HARD).setRef(remote.name).call()
            }
        } catch (e: Throwable) {
            git.close()
            throw e
        }
        return git
    }

    private fun lines(commits: Iterable<RevCommit>) =
        commits.joinToString("\n") { "${it.name.take(7)} ${it.shortMessage} (${it.authorIdent.name})" }

    fun pull(wanted: String?): String {
        val branch = wanted ?: if (File(work, ".git/config").exists())
            Git.open(work).use { it.repository.branch } else null
        val before = if (branch == null || !File(work, ".git/config").exists()) null else Git.open(work).use {
            it.repository.resolve("refs/heads/$branch")
        }
        sync(wanted).use { git ->
            val head = git.repository.resolve("HEAD") ?: return "The repository is empty."
            val remote = git.repository.resolve("refs/remotes/origin/${git.repository.branch}")
            val comparison = branchCommits(git, before ?: head, remote)
            val incoming = lines(comparison.incoming.take(30)).ifEmpty { "none" }
            val outgoing = lines(comparison.outgoing.take(30)).ifEmpty { "none" }
            val merge = if (comparison.incoming.isNotEmpty() && comparison.outgoing.isNotEmpty())
                "Yes — local and remote branches have diverged."
            else if (comparison.incoming.isNotEmpty()) "No — incoming commits were fast-forwarded."
            else "No."
            return "Branch ${git.repository.branch}\n" +
                "Incoming changes (${comparison.incoming.size}):\n$incoming\n\n" +
                "Outgoing changes (${comparison.outgoing.size}):\n$outgoing\n\n" +
                "Merge required: $merge"
        }
    }

    fun compare(wanted: String?, other: String): String {
        sync(wanted).use { git ->
            val repo = git.repository
            val mine = checkNotNull(repo.resolve("HEAD")) { "The repository is empty." }
            val theirs = checkNotNull(repo.resolve("refs/remotes/origin/$other")) { "Branch $other not found" }
            val ahead = git.log().add(mine).not(theirs).call().toList()
            val behind = git.log().add(theirs).not(mine).call().toList()
            val files = repo.newObjectReader().use { reader ->
                fun tree(id: ObjectId) = CanonicalTreeParser(null, reader, repo.resolve(id.name + "^{tree}"))
                git.diff().setOldTree(tree(theirs)).setNewTree(tree(mine)).setShowNameAndStatusOnly(true).call()
                    .joinToString("\n") {
                        it.changeType.name.take(1) + "  " + if (it.changeType == DiffEntry.ChangeType.DELETE) it.oldPath else it.newPath
                    }
            }
            return "${repo.branch} compared with $other\n${ahead.size} ahead, ${behind.size} behind\n\n" +
                "Files that differ (A added, M modified, D deleted):\n${files.ifEmpty { "none" }}\n\n" +
                "Only in ${repo.branch}:\n${lines(ahead.take(30)).ifEmpty { "none" }}\n\n" +
                "Only in $other:\n${lines(behind.take(30)).ifEmpty { "none" }}"
        }
    }

    /** Set by preview(); set expectedState to refuse a commit if the branch moved since that review. */
    var reviewedState: String? = null
    var expectedState: String? = null

    private fun state(git: Git) = "${git.repository.branch}|${git.repository.resolve("HEAD")?.name}|" +
        git.repository.resolve("refs/remotes/origin/${git.repository.branch}")?.name

    /** Applies the changes to the local copy, lists them, then undoes them. */
    fun preview(wanted: String?, paths: List<String>, apply: (File) -> Unit): String {
        sync(wanted).use { git ->
            reviewedState = state(git)
            val branch = git.repository.branch
            val backupRoot = java.nio.file.Files.createTempDirectory(
                work.parentFile.toPath(), ".preview-"
            ).toFile()
            val snapshots = linkedMapOf<String, Pair<File, File?>>()
            val base = work.canonicalPath + File.separator
            var failure: Throwable? = null
            try {
                paths.forEachIndexed { index, path ->
                    val file = File(work, path).canonicalFile
                    val relative = file.path.removePrefix(base)
                    require(file.path.startsWith(base) &&
                        relative.split(File.separatorChar).none { it.equals(".git", true) }) {
                        "Bad path: $path"
                    }
                    if (file.path !in snapshots) {
                        val backup = if (file.exists()) {
                            check(file.isFile) { "$path is not a file." }
                            File(backupRoot, index.toString()).also {
                                file.copyTo(it)
                            }
                        } else null
                        snapshots[file.path] = file to backup
                    }
                }
                apply(work)
                git.add().addFilepattern(".").call()
                git.add().setUpdate(true).addFilepattern(".").call()
                val repo = git.repository
                val remote = repo.resolve("refs/remotes/origin/$branch")
                val head = repo.resolve("HEAD")
                val additionalCommit = if (git.status().call().isClean) 0 else 1
                val outgoing = branchCommits(git, head, remote).outgoing
                val count = reviewedCommitCount(outgoing.size, additionalCommit > 0)
                val files = changes(git, remote, DirCacheIterator(repo.readDirCache()))
                val incoming = branchCommits(git, head, remote).incoming
                val pushLine = if (count > 0) "${pushActionLabel(count, branch)}\n" else ""
                val commitSummary = when {
                    outgoing.isEmpty() && additionalCommit == 0 ->
                        "No changes to commit or push."
                    outgoing.isEmpty() && additionalCommit > 0 ->
                        "New changes will create one commit."
                    outgoing.isNotEmpty() && additionalCommit == 0 ->
                        "Existing local commits:\n${lines(outgoing)}\nNo additional file changes detected."
                    else ->
                        "Existing local commits:\n${lines(outgoing)}\n+ 1 proposed new commit."
                }
                val fileHint = if (files.isEmpty()) "No file differences." else
                    "Affected files:\n${files}"
                val tapHint = if (files.isEmpty()) "" else "\n\nTap a file to see its changes."
                return "Destination: $branch\n" +
                    pushLine +
                    "Outgoing commits: $count\n" +
                    "Incoming commits: ${incoming.size}\n\n" +
                    "Commits to publish:\n$commitSummary\n\n" +
                    "$fileHint$tapHint"
            } catch (error: Throwable) {
                failure = error
                throw error
            } finally {
                var restoreError: Throwable? = null
                fun remember(error: Throwable) {
                    if (restoreError == null) restoreError = error else restoreError!!.addSuppressed(error)
                }
                try {
                    if (git.repository.resolve("HEAD") == null) File(git.repository.directory, "index").delete()
                    else git.reset().setMode(ResetCommand.ResetType.HARD).call()
                } catch (error: Throwable) {
                    remember(error)
                }
                snapshots.values.forEach { (file, backup) ->
                    try {
                        if (file.exists()) check(file.delete()) { "Could not clean preview file ${file.path}." }
                        if (backup != null) check(backup.renameTo(file)) {
                            "Could not restore ${file.path} after preview."
                        }
                        var parent = file.parentFile
                        while (parent != work && parent.exists() && parent.list().isNullOrEmpty()) {
                            parent.delete()
                            parent = parent.parentFile
                        }
                    } catch (error: Throwable) {
                        remember(error)
                    }
                }
                try {
                    if (backupRoot.list().isNullOrEmpty())
                        check(backupRoot.delete()) { "Could not remove temporary preview data." }
                } catch (error: Throwable) {
                    remember(error)
                }
                if (restoreError != null) {
                    val recovery = IllegalStateException(
                        "Could not restore preview inputs. Recovery copies remain at ${backupRoot.path}.",
                        restoreError
                    )
                    if (failure != null) failure.addSuppressed(recovery) else throw recovery
                }
            }
        }
    }

    private fun unpushed(git: Git): List<RevCommit> {
        val head = git.repository.resolve("HEAD") ?: return emptyList()
        val log = git.log().add(head)
        git.repository.resolve("refs/remotes/origin/${git.repository.branch}")?.let { log.not(it) }
        return log.call().toList()
    }

    private fun behind(git: Git): Int {
        val remote = git.repository.resolve("refs/remotes/origin/${git.repository.branch}") ?: return 0
        val log = git.log().add(remote)
        git.repository.resolve("HEAD")?.let { log.not(it) }
        return log.call().count()
    }

    private fun summary(git: Git) =
        "Branch ${git.repository.branch}: ${unpushed(git).size} to push, ${behind(git)} behind"

    /** Reads the phone's copy only, without using the network. Null if not cloned. */
    fun localStatus(): String? {
        if (!File(work, ".git/config").exists()) return null
        return Git.open(work).use { git ->
            val fetched = File(work, ".git/FETCH_HEAD")
            val time = if (!fetched.exists()) "not yet"
                else java.text.DateFormat.getDateTimeInstance(3, 3).format(java.util.Date(fetched.lastModified()))
            "Checked out: ${git.repository.branch}\n${unpushed(git).size} commits ahead · ${behind(git)} behind\nLast fetched: $time"
        }
    }

    fun cloneLocal(wanted: String?): String {
        val had = File(work, ".git/config").exists()
        sync(wanted, fetch = false).use {
            return (if (had) "Already cloned. " else "Cloned. ") + summary(it)
        }
    }

    fun fetch(wanted: String?): String = sync(wanted).use { "Fetched. " + summary(it) }

    fun ignoredDestinations(wanted: String?, paths: List<String>): List<String> =
        sync(wanted, fetch = false).use { git ->
            ignoredRequestedPaths(git, paths)
        }

    /** Local commits and changed files compared with GitHub. */
    fun pending(wanted: String?): String = sync(wanted).use { git ->
        val repo = git.repository
        val remote = repo.resolve("refs/remotes/origin/${repo.branch}")
        val head = repo.resolve("HEAD") ?: return@use "Nothing committed yet."
        val comparison = branchCommits(git, head, remote)
        val files = repo.newObjectReader().use { reader ->
            changes(git, remote, CanonicalTreeParser(null, reader, repo.resolve(head.name + "^{tree}")))
        }

        val merge = comparison.incoming.isNotEmpty() && comparison.outgoing.isNotEmpty()
        "Destination: ${repo.branch}\n" +
            "Outgoing commits: ${comparison.outgoing.size}\n" +
            "Incoming commits: ${comparison.incoming.size}\n" +
            "Merge required: ${if (merge) "Yes — branches have diverged." else "No."}\n\n" +
            "Outgoing commits:\n${lines(comparison.outgoing).ifEmpty { "none" }}\n\n" +
            "Incoming commits:\n${lines(comparison.incoming).ifEmpty { "none" }}\n\n" +
            "Affected files:\n${files.ifEmpty { "No file differences." }}"
    }

    /** Lists what differs from the old commit and keeps each file's patch for viewing. */
    private fun changes(git: Git, old: ObjectId?, new: AbstractTreeIterator): String {
        val repo = git.repository
        patches.clear()
        return repo.newObjectReader().use { reader ->
            val before = if (old == null) EmptyTreeIterator()
                else CanonicalTreeParser(null, reader, repo.resolve(old.name + "^{tree}"))
            val entries = git.diff().setOldTree(before).setNewTree(new).setShowNameAndStatusOnly(true).call()
            val out = ByteArrayOutputStream()
            DiffFormatter(out).use { formatter ->
                formatter.setRepository(repo)
                entries.mapIndexed { i, e ->
                    val path = if (e.changeType == DiffEntry.ChangeType.DELETE) e.oldPath else e.newPath
                    if (i < 300) {
                        out.reset()
                        formatter.format(e)
                        formatter.flush()
                        patches[path] = out.toString("UTF-8").take(30_000)
                    }
                    e.changeType.name.take(1) + "\t" + path
                }.joinToString("\n")
            }
        }
    }

    class Commit(val id: String, val subject: String, val author: String, val time: Long, val parents: List<String>)

    /** Newest first, with every child listed before its parents so the graph can be drawn. */
    fun history(wanted: String?): List<Commit> = sync(wanted).use { git ->
        val head = git.repository.resolve("HEAD") ?: return@use emptyList<Commit>()
        org.eclipse.jgit.revwalk.RevWalk(git.repository).use { walk ->
            walk.sort(org.eclipse.jgit.revwalk.RevSort.TOPO)
            walk.sort(org.eclipse.jgit.revwalk.RevSort.COMMIT_TIME_DESC, true)
            walk.markStart(walk.parseCommit(head))
            walk.asSequence().take(100).map { c ->
                Commit(c.name, c.shortMessage, c.authorIdent.name, c.authorIdent.getWhen().time,
                    c.parents.map { it.name })
            }.toList()
        }
    }

    /** Changed files of one commit, compared with its first parent. */
    fun commitChanges(wanted: String?, id: String): String = sync(wanted, fetch = false).use { git ->
        val repo = git.repository
        org.eclipse.jgit.revwalk.RevWalk(repo).use { walk ->
            val commit = walk.parseCommit(repo.resolve(id))
            val message = commit.fullMessage.trim()
            repo.newObjectReader().use { reader ->
                val tree = CanonicalTreeParser(null, reader, repo.resolve("$id^{tree}"))
                val parent = if (commit.parentCount > 0) commit.getParent(0) else null
                message + "\n" + changes(git, parent, tree)
            }
        }
    }

    /** Creates, renames (to != null and delete) or deletes a branch on GitHub. */
    fun editBranch(wanted: String?, from: String, to: String?, delete: Boolean): String {
        sync(wanted).use { git ->
            val repo = git.repository
            val wasCheckedOut = repo.branch == from
            val fallback = if (delete && wasCheckedOut) {
                val names = repo.refDatabase.getRefsByPrefix("refs/remotes/origin/")
                    .map { it.name.removePrefix("refs/remotes/origin/") }
                    .filter { it.isNotBlank() && it != "HEAD" && it != from }
                check(names.isNotEmpty()) { "Create another remote branch before deleting the checked-out branch." }
                wanted?.takeIf { it in names } ?: names.firstOrNull { it == "main" } ?: names.first()
            } else null
            if (delete) {
                // The local copy is rebuilt afterwards, so refuse if that would lose commits
                val remotes = repo.refDatabase.getRefsByPrefix("refs/remotes/origin/").mapNotNull { it.objectId }
                for (local in repo.refDatabase.getRefsByPrefix("refs/heads/")) {
                    val log = git.log().add(local.objectId)
                    remotes.forEach { log.not(it) }
                    check(!log.call().iterator().hasNext()) {
                        "Push or discard the local commits on ${local.name.removePrefix("refs/heads/")} first."
                    }
                }
            }
            val specs = mutableListOf<RefSpec>()
            if (to != null) {
                check(org.eclipse.jgit.lib.Repository.isValidRefName("refs/heads/$to")) { "That branch name is not allowed." }
                check(repo.resolve("refs/remotes/origin/$to") == null) { "Branch $to already exists." }
                check(repo.resolve("refs/remotes/origin/$from") != null) { "Branch $from is not on GitHub." }
                specs.add(RefSpec("refs/remotes/origin/$from:refs/heads/$to"))
            }
            if (delete) specs.add(RefSpec(":refs/heads/$from"))
            // Atomic, so a rename never stops half way
            val push = git.push().setTransportConfigCallback(auth).setRefSpecs(specs).setAtomic(specs.size > 1)
            for (result in push.call()) for (u in result.remoteUpdates)
                check(u.status == RemoteRefUpdate.Status.OK) { "GitHub refused: ${u.status} ${u.message ?: ""}" }
            updateLocalBranchAfterRemoteChange(git, from, to, delete, fallback)
        }
        return if (!delete) "Created $to." else if (to != null) "Renamed $from to $to." else "Deleted $from."
    }

    private fun startMerge(git: Git) {
        val repo = git.repository
        val remote = repo.resolve("refs/remotes/origin/${repo.branch}")
        check(remote != null && unpushed(git).isNotEmpty() && behind(git) > 0) {
            "Nothing to merge. Tap Fetch, then Push if you have local commits."
        }
        val result = git.merge().include(remote).setCommit(false).call()
        check(result.mergeStatus.isSuccessful || git.status().call().conflicting.isNotEmpty()) {
            "Merge failed: ${result.mergeStatus}"
        }
    }

    private fun abort(git: Git) {
        git.reset().setMode(ResetCommand.ResetType.HARD).call()
    }

    /** Tries the merge, records each conflicting file with its markers, then undoes it. */
    fun conflicts(wanted: String?): Map<String, String> = sync(wanted).use { git ->
        try {
            startMerge(git)
            git.status().call().conflicting.sorted().associateWith { path ->
                val file = File(work, path)
                val text = if (file.isFile && file.length() < 100_000) file.readText() else ""
                if (text.isEmpty() || text.contains('\u0000')) "No text preview for this file." else text
            }
        } finally {
            abort(git)
        }
    }

    /** Merges GitHub into the local branch using the person's choice for each conflict. */
    fun merge(wanted: String?, keepMine: Map<String, Boolean>, author: String, email: String): String =
        sync(wanted).use { git ->
            try {
                startMerge(git)
                for (path in git.status().call().conflicting) {
                    val mine = checkNotNull(keepMine[path]) { "New conflicts appeared. Start again." }
                    val cache = git.repository.readDirCache()
                    val wantedStage = if (mine) 2 else 3
                    val exists = (0 until cache.entryCount).map { cache.getEntry(it) }
                        .any { it.pathString == path && it.stage == wantedStage }
                    if (exists) {
                        git.checkout().setStage(if (mine) CheckoutCommand.Stage.OURS else CheckoutCommand.Stage.THEIRS)
                            .addPath(path).call()
                        git.add().addFilepattern(path).call()
                    } else git.rm().addFilepattern(path).call()
                }
                git.commit().setMessage("Merge changes from GitHub").setAuthor(author, email)
                    .setCommitter(author, email).call()
                "Merged. Check View files, then tap Push commits."
            } catch (e: Throwable) {
                abort(git)
                throw e
            }
        }

    private fun send(git: Git): String {
        for (result in git.push().setTransportConfigCallback(auth).add("HEAD").call())
            for (u in result.remoteUpdates)
                check(u.status == RemoteRefUpdate.Status.OK || u.status == RemoteRefUpdate.Status.UP_TO_DATE) {
                    "Push rejected: ${u.status} ${u.message ?: ""}. If GitHub has newer commits, use Sync > Merge."
                }
        return "Pushed to ${git.repository.branch}"
    }

    fun push(wanted: String?): String = sync(wanted).use { git ->
        if (unpushed(git).isEmpty()) "Nothing to push." else sendAfterCommit(git)
    }

    private fun sendAfterCommit(git: Git, commit: RevCommit? = null): String = try {
        send(git) + (commit?.let { " (${it.name.take(7)})" } ?: "")
    } catch (error: Exception) {
        val detail = error.message ?: error.javaClass.simpleName
        val rejected = detail.contains("NONFASTFORWARD", true) ||
            detail.contains("non-fast-forward", true)
        throw IllegalStateException(pushFailureMessage(detail, rejected), error)
    }

    data class DiscardPlan(
        val branch: String,
        val checkedOutBranch: String,
        val localId: String?,
        val remoteId: String,
        val commits: List<String>,
        val files: List<String>
    )

    fun prepareDiscard(wanted: String?): DiscardPlan {
        prepare()
        check(File(work, ".git/config").exists()) { "No local repository is available to discard from." }
        Git.open(work).use { git ->
            git.fetch().setTransportConfigCallback(auth).setRemoveDeletedRefs(true).call()
            val branch = wanted ?: git.repository.branch
            val remote = requireRemoteBranch(
                git.repository.resolve("refs/remotes/origin/$branch"), branch
            )
            val local = git.repository.resolve("refs/heads/$branch")
            if (local == null) {
                return DiscardPlan(branch, git.repository.branch, null, remote.name, emptyList(), emptyList())
            }
            if (git.repository.branch == branch) {
                check(git.status().call().isClean) {
                    "Uncommitted file changes are present. Commit or remove them before discarding commits."
                }
            }
            val commits = branchCommits(git, local, remote).outgoing
            val files = git.repository.newObjectReader().use { reader ->
                changes(git, remote, CanonicalTreeParser(
                    null, reader, git.repository.resolve(local.name + "^{tree}")
                )).lineSequence().filter { it.isNotBlank() }.toList()
            }
            return DiscardPlan(
                branch, git.repository.branch, local.name, remote.name,
                commits.map { "${it.name.take(7)} ${it.shortMessage} (${it.authorIdent.name})" },
                files
            )
        }
    }

    fun discard(plan: DiscardPlan): String {
        prepare()
        check(File(work, ".git/config").exists()) { "No local repository is available to discard from." }
        Git.open(work).use { git ->
            git.fetch().setTransportConfigCallback(auth).setRemoveDeletedRefs(true).call()
            val remote = requireRemoteBranch(
                git.repository.resolve("refs/remotes/origin/${plan.branch}"), plan.branch
            )
            check(remote.name == plan.remoteId) {
                "GitHub’s branch changed after review. Review the discard again before continuing."
            }
            val local = git.repository.resolve("refs/heads/${plan.branch}")
            check(local?.name == plan.localId) {
                "The local branch changed after review. Review the discard again before continuing."
            }
            if (local == null || local.name == remote.name) return "No local commits to discard."
            discardBranchCommits(git, plan.branch, remote)
            return "Discarded ${plan.commits.size} local commit(s) from ${plan.branch}. Other branches were preserved."
        }
    }

    fun commitAndPush(message: String, author: String, email: String, wanted: String?, push: Boolean,
                      destinations: List<String>, apply: (File) -> Unit): String {
        sync(wanted, fetch = push).use { git ->
            check(expectedState == null || expectedState == state(git)) {
                "The branch changed since your review. Review again."
            }
            val backupRoot = java.nio.file.Files.createTempDirectory(work.parentFile.toPath(), ".ezypush-import-").toFile()
            val snapshots = linkedMapOf<String, File?>()
            val base = work.canonicalPath + java.io.File.separator
            // Only staging and committing roll back. A rejected push keeps the commit and its files.
            val commit: RevCommit? = try {
                destinations.distinct().forEachIndexed { index, relative ->
                    val file = java.io.File(work, relative).canonicalFile
                    require(file.path.startsWith(base) &&
                        file.path.removePrefix(base).split(java.io.File.separatorChar)
                            .none { it.equals(".git", true) }) { "Bad import path: $relative" }
                    snapshots[file.path] = if (file.exists()) {
                        check(file.isFile) { "Could not replace $relative because it is a directory." }
                        java.io.File(backupRoot, index.toString()).also {
                            file.copyTo(it, overwrite = true)
                        }
                    } else null
                }
                apply(work)
                git.add().addFilepattern(".").call()
                git.add().setUpdate(true).addFilepattern(".").call()
                val ignored = ignoredRequestedPaths(
                    destinations,
                    git.status().call().ignoredNotInIndex
                )
                check(ignored.isEmpty()) {
                    "Git ignored these requested files: ${ignored.joinToString(", ")}. Nothing was committed."
                }
                val changed = !git.status().call().isClean
                val existing = unpushed(git)
                val action = commitAction(changed, push, existing.size)
                if (action == CommitAction.NO_CHANGES)
                    throw IllegalStateException("Nothing changed, so nothing to commit.")
                val made = if (action == CommitAction.PUSH_EXISTING) null
                    else git.commit().setMessage(message).setAuthor(author, email)
                        .setCommitter(author, email).call()
                backupRoot.deleteRecursively()
                made
            } catch (error: Throwable) {
                var restoreError: Throwable? = null
                fun remember(value: Throwable) {
                    if (restoreError == null) restoreError = value else restoreError!!.addSuppressed(value)
                }
                try {
                    git.reset().setMode(ResetCommand.ResetType.MIXED).setRef("HEAD").call()
                } catch (value: Throwable) { remember(value) }
                snapshots.forEach { (path, backup) ->
                    try {
                        val file = java.io.File(path)
                        if (file.exists()) check(file.delete()) { "Could not remove failed import $path." }
                        if (backup != null) check(backup.copyTo(file, overwrite = true).exists()) {
                            "Could not restore $path after failed import."
                        }
                    } catch (value: Throwable) { remember(value) }
                }
                backupRoot.deleteRecursively()
                if (restoreError != null) {
                    error.addSuppressed(IllegalStateException(
                        "Automatic restoration was incomplete. Review the repository before retrying.",
                        restoreError
                    ))
                }
                if (error is IllegalStateException &&
                    error.message.orEmpty().startsWith("Nothing changed")) return error.message.orEmpty()
                throw error
            }
            if (!push) return "Committed ${commit?.name?.take(7)} locally. " + summary(git)
            return sendAfterCommit(git, commit)
        }
    }
}
