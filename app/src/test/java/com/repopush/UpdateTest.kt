package com.repopush

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class UpdateTest {
    private fun release(tag: String, asset: String = "a.apk") =
        """{"tag_name":"$tag","assets":[{"name":"$asset","url":"api","browser_download_url":"web"}]}"""

    @Test fun releaseResponses() {
        assertThrows(IllegalStateException::class.java) { latestRelease(404, "", "3.14", false) }
        assertThrows(IllegalStateException::class.java) { latestRelease(200, release("v3.15", "a.txt"), "3.14", false) }
        assertNull(latestRelease(200, release("v3.14"), "3.14", false))
        assertEquals("web", latestRelease(200, release("v3.15"), "3.14", false)?.url)
    }

    @Test fun failedCheckKeepsSourceUntilRetrySucceeds() {
        var saved = "old/repo"
        assertThrows(IOException::class.java) {
            saveAfterCheck<Unit>({ throw IOException("offline") }) { saved = "new/repo" }
        }
        assertEquals("old/repo", saved)
        saveAfterCheck({ }) { saved = "new/repo" }
        assertEquals("new/repo", saved)
    }
}
