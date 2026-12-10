package com.chapterplayer.domain.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateRulesTest {
    private val apk = "$RELEASES_PAGE/download/v0.5.15/chapterplayer-0.5.15.apk"

    @Test
    fun `a newer tag is offered with its apk link`() {
        val u = updateFrom("v0.5.15", "notes", listOf("$RELEASES_PAGE/download/v0.5.15/app.aab", apk), "0.5.14")
        assertEquals(AvailableUpdate("0.5.15", "notes", apk), u)
    }

    @Test
    fun `the same or an older version offers nothing`() {
        assertNull(updateFrom("v0.5.14", "", listOf(apk), "0.5.14"))
        assertNull(updateFrom("v0.5.13", "", listOf(apk), "0.5.14"))
    }

    @Test
    fun `a debug build counts as its release version`() {
        assertNull(updateFrom("v0.5.14", "", listOf(apk), "0.5.14-debug.51"))
        assertEquals("0.5.15", updateFrom("v0.5.15", "", listOf(apk), "0.5.14-debug.51")?.version)
    }

    @Test
    fun `a link outside the releases page is never opened`() {
        val u = updateFrom("v0.5.15", "", listOf("https://example.com/download/app.apk"), "0.5.14")
        assertEquals(RELEASES_PAGE, u?.downloadUrl)
    }

    @Test
    fun `no apk falls back to the releases page`() {
        assertEquals(RELEASES_PAGE, updateFrom("v0.5.15", "", emptyList(), "0.5.14")?.downloadUrl)
    }

    @Test
    fun `an unreadable tag offers nothing`() {
        assertNull(updateFrom("", "", listOf(apk), "0.5.14"))
        assertNull(updateFrom("nightly", "", listOf(apk), "0.5.14"))
    }

    @Test
    fun `long notes are cut`() {
        assertEquals(4000, updateFrom("v0.5.15", "x".repeat(9000), emptyList(), "0.5.14")?.notes?.length)
    }

    @Test
    fun `the check is due the first time and after a day`() {
        val day = UPDATE_CHECK_EVERY_MS
        assertTrue(updateDue(0L, 5 * day))
        assertTrue(updateDue(1_000L, 1_000L + day))
        assertFalse(updateDue(1_000L, 1_000L + day - 1))
    }

    @Test
    fun `the check is due when the clock went backwards`() {
        assertTrue(updateDue(10_000L, 5_000L))
    }
}
