package com.chapterplayer.ui.settings

import com.chapterplayer.data.update.UpdateState
import com.chapterplayer.domain.update.ApkAsset
import com.chapterplayer.domain.update.AvailableUpdate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppUpdatesTextTest {
    private val update = AvailableUpdate("0.5.21", "", "https://example.invalid/a", ApkAsset("a.apk", "https://example.invalid/1", 10))

    @Test
    fun `every state has a line for the person`() {
        assertEquals("", updateStatusText(UpdateState.Idle, "0.5.20"))
        assertEquals("Checking…", updateStatusText(UpdateState.Checking, "0.5.20"))
        assertEquals("You're up to date (version 0.5.20).", updateStatusText(UpdateState.UpToDate, "0.5.20"))
        assertEquals("Version 0.5.21 is available.", updateStatusText(UpdateState.Available(update), "0.5.20"))
        assertEquals("Downloading 0.5.21… 45%", updateStatusText(UpdateState.Downloading(update, 45), "0.5.20"))
        assertEquals("Version 0.5.21 is downloaded and ready.", updateStatusText(UpdateState.Ready(update, false), "0.5.20"))
        assertEquals(
            "Version 0.5.21 is downloaded. Allow installs from this app to continue.",
            updateStatusText(UpdateState.Ready(update, true), "0.5.20"),
        )
        assertEquals("Installing 0.5.21…", updateStatusText(UpdateState.Installing(update), "0.5.20"))
        assertEquals("cut short", updateStatusText(UpdateState.Failed("cut short", update), "0.5.20"))
    }

    @Test
    fun `only an available or ready state has an update to install`() {
        assertEquals(update, updateOf(UpdateState.Available(update)))
        assertEquals(update, updateOf(UpdateState.Ready(update, false)))
        assertNull(updateOf(UpdateState.Downloading(update, 1)))
        assertNull(updateOf(UpdateState.UpToDate))
    }
}
