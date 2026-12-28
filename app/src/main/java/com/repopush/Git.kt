package com.repopush

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.api.TransportConfigCallback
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

    /** Fresh copy of the remote, apply changes, commit, push. */
    fun commitAndPush(message: String, author: String, email: String, wanted: String?, apply: (File) -> Unit): String {
        publicKey()
        if (!File(work, ".git/config").exists()) {
            work.deleteRecursively()
            Git.cloneRepository().setURI(url)
                .setDirectory(work).setTransportConfigCallback(ssh).call().close()
        }
        Git.open(work).use { git ->
            git.fetch().setTransportConfigCallback(ssh).setRemoveDeletedRefs(true).call()
            if (wanted != null && wanted != git.repository.branch) {
                checkNotNull(git.repository.resolve("refs/remotes/origin/$wanted")) { "Branch $wanted is not on GitHub. Choose another." }
                git.reset().setMode(ResetCommand.ResetType.HARD).call()
                git.clean().setForce(true).setCleanDirectories(true).call()
                git.checkout().setName(wanted)
                    .setCreateBranch(git.repository.findRef("refs/heads/$wanted") == null)
                    .setStartPoint("origin/$wanted").call()
            }
            val branch = git.repository.branch
            git.repository.resolve("refs/remotes/origin/$branch")?.let {
                git.reset().setMode(ResetCommand.ResetType.HARD).setRef(it.name).call()
                git.clean().setForce(true).setCleanDirectories(true).call()
            }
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
