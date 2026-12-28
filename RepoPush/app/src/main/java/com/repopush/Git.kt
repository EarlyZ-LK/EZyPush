package com.repopush

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.api.TransportConfigCallback
import org.eclipse.jgit.diff.DiffEntry
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.SshTransport
import org.eclipse.jgit.transport.JschConfigSessionFactory
import org.eclipse.jgit.transport.OpenSshConfig
import org.eclipse.jgit.util.FS
import java.io.File

// Port 443 works on mobile networks that block port 22. Host key is GitHub's published ECDSA key.
private const val HOST_KEY = "[ssh.github.com]:443 ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBEmKSENjQEezOmxkZMy7opKgwFB9nkt5YRrYMjNuG5N87uRgg6CLrbo5wAdT/y6v0mKV0U2w0WZ2YB/++Tpockg="

class Repo(base: File, val name: String) {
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

    private val ssh = TransportConfigCallback { transport ->
        (transport as SshTransport).sshSessionFactory = object : JschConfigSessionFactory() {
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

    private val url = "ssh://git@ssh.github.com:443/$name.git"

    fun branches(): List<String> {
        publicKey()
        return Git.lsRemoteRepository().setRemote(url).setHeads(true).setTransportConfigCallback(ssh)
            .call().map { it.name.removePrefix("refs/heads/") }.sorted()
    }

    /** Returns the APK from the "apk" branch if it is newer than the installed app. */
    fun fetchUpdate(dir: File, installed: Int): File? {
        publicKey()
        dir.deleteRecursively()
        Git.cloneRepository().setURI(url).setDirectory(dir).setCloneAllBranches(false)
            .setBranchesToClone(listOf("refs/heads/apk")).setBranch("refs/heads/apk")
            .setTransportConfigCallback(ssh).call().close()
        val apk = File(dir, "RepoPush.apk")
        check(apk.exists()) { "No build found on the apk branch yet" }
        return apk.takeIf { File(dir, "version.txt").readText().trim().toInt() > installed }
    }

    /** Clones if needed, then makes the local copy match GitHub. */
    private fun sync(wanted: String?): Git {
        publicKey()
        if (!File(work, ".git/config").exists()) {
            work.deleteRecursively()
            Git.cloneRepository().setURI(url)
                .setDirectory(work).setTransportConfigCallback(ssh).call().close()
        }
        val git = Git.open(work)
        try {
            git.fetch().setTransportConfigCallback(ssh).setRemoveDeletedRefs(true).call()
            if (wanted != null && wanted != git.repository.branch) {
                checkNotNull(git.repository.resolve("refs/remotes/origin/$wanted")) { "Branch $wanted is not on GitHub. Choose another." }
                git.reset().setMode(ResetCommand.ResetType.HARD).call()
                git.clean().setForce(true).setCleanDirectories(true).setIgnore(false).call()
                git.checkout().setName(wanted)
                    .setCreateBranch(git.repository.findRef("refs/heads/$wanted") == null)
                    .setStartPoint("origin/$wanted").call()
            }
            git.repository.resolve("refs/remotes/origin/${git.repository.branch}")?.let {
                git.reset().setMode(ResetCommand.ResetType.HARD).setRef(it.name).call()
                git.clean().setForce(true).setCleanDirectories(true).setIgnore(false).call()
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
        val before = if (!File(work, ".git/config").exists()) null else Git.open(work).use {
            it.repository.resolve("refs/remotes/origin/${wanted ?: it.repository.branch}")
        }
        sync(wanted).use { git ->
            val head = git.repository.resolve("HEAD") ?: return "The repository is empty."
            val log = git.log().add(head).setMaxCount(30)
            if (before != null) log.not(before)
            val found = lines(log.call())
            val title = if (before == null) "Latest commits" else "New commits"
            return "Branch ${git.repository.branch}\n" +
                if (found.isEmpty()) "Already up to date." else "$title (up to 30):\n$found"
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

    /** Applies the changes to the local copy, lists them, then undoes them. */
    fun preview(wanted: String?, apply: (File) -> Unit): String {
        sync(wanted).use { git ->
            val branch = git.repository.branch
            try {
                apply(work)
                git.add().addFilepattern(".").call()
                val state = git.status().call()
                val found = (state.added.map { "\u2795 $it" } + state.changed.map { "\u270F\uFE0F $it" })
                    .sortedBy { it.substringAfter(' ') }
                return "Branch $branch\n\u2795 ${state.added.size} new   \u270F\uFE0F ${state.changed.size} modified\n\n" +
                    found.joinToString("\n").ifEmpty { "Nothing would change." }
            } finally {
                if (git.repository.resolve("HEAD") == null) work.deleteRecursively()
                else {
                    git.reset().setMode(ResetCommand.ResetType.HARD).call()
                    git.clean().setForce(true).setCleanDirectories(true).setIgnore(false).call()
                }
            }
        }
    }

    /** Fresh copy of the remote, apply changes, commit, push. */
    fun commitAndPush(message: String, author: String, email: String, wanted: String?, apply: (File) -> Unit): String {
        sync(wanted).use { git ->
            val branch = git.repository.branch
            apply(work)
            git.add().addFilepattern(".").call()
            if (git.status().call().isClean) return "Nothing changed, so nothing to commit."
            val commit = git.commit().setMessage(message).setAuthor(author, email)
                .setCommitter(author, email).call()
            for (result in git.push().setTransportConfigCallback(ssh).add("HEAD").call())
                for (u in result.remoteUpdates)
                    check(u.status == RemoteRefUpdate.Status.OK) { "Push rejected: ${u.status} ${u.message ?: ""}" }
            return "Pushed ${commit.name.take(7)} to $branch"
        }
    }
}
