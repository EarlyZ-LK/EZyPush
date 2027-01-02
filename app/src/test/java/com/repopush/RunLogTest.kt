package com.repopush

import org.junit.Assert.assertEquals
import org.junit.Test

class RunLogTest {
    @Test fun keepsLinesBeforeLastError() {
        val log = sequenceOf("2026-12-31T08:00:00.1Z a", "2026-12-31T08:00:01.2Z b", "##[error]boom", "cleanup")
        assertEquals("b\n##[error]boom", errorExcerpt(log, 2))
    }
}
