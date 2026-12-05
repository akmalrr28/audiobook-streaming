package com.example.audiobookstreamer.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class AppThemeTest {

    @Test
    fun resolvesKnownStorageIds() {
        assertEquals(AppTheme.SYSTEM, AppTheme.fromStorageId("system"))
        assertEquals(AppTheme.MIDNIGHT_AMBER, AppTheme.fromStorageId("midnight_amber"))
        assertEquals(AppTheme.WARM_PAPER, AppTheme.fromStorageId("warm_paper"))
    }

    @Test
    fun fallsBackToDefaultOnUnknownOrNullId() {
        assertEquals(AppTheme.DEFAULT, AppTheme.fromStorageId(null))
        assertEquals(AppTheme.DEFAULT, AppTheme.fromStorageId(""))
        assertEquals(AppTheme.DEFAULT, AppTheme.fromStorageId("nonexistent_theme"))
    }
}
