package com.repopush

import org.junit.Assert.assertEquals
import org.junit.Test

class BranchChangeTest {
    @Test fun renameIsNotTreatedAsCreateOrDelete() {
        assertEquals(BranchChange.CREATE, branchChange("new", false))
        assertEquals(BranchChange.RENAME, branchChange("new", true))
        assertEquals(BranchChange.DELETE, branchChange(null, true))
    }
}
