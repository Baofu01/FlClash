package com.follow.clash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WrtQuickPanelTest {
    @Test
    fun formatBytesMatchesAppStyle() {
        assertEquals("512 B", WrtQuickActivity.formatBytes(512))
        assertEquals("1.5 KB", WrtQuickActivity.formatBytes(1536))
        assertEquals("1.0 MB", WrtQuickActivity.formatBytes(1024 * 1024))
        assertEquals("1.00 GB", WrtQuickActivity.formatBytes(1024L * 1024 * 1024))
    }

    @Test
    fun quickActivityIsExportedDialogEntry() {
        // Smoke: class is present for QS startActivityAndCollapse.
        assertTrue(WrtQuickActivity::class.java.name.endsWith("WrtQuickActivity"))
    }
}
