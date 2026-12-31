package com.chapterplayer.domain.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateRulesTest {
    private val apkUrl = "$RELEASES_PAGE/download/v0.5.15/ChapterPlayer-0.5.15.apk"

    private fun offer(version: String, installed: String = "0.5.14", url: String = apkUrl, size: Long = 1234, notes: String = "notes") =
        updateFrom(version, notes, url, size, installed)

    @Test
    fun `a newer version is offered with its apk link and its download`() {
        assertEquals(AvailableUpdate("0.5.15", "notes", apkUrl, ApkAsset("ChapterPlayer-0.5.15.apk", apkUrl, 1234)), offer("0.5.15"))
    }

    @Test
    fun `the same or an older version offers nothing`() {
        assertNull(offer("0.5.14"))
        assertNull(offer("0.5.13"))
    }

    @Test
    fun `a debug build counts as its release version`() {
        assertNull(offer("0.5.14", installed = "0.5.14-debug.51"))
        assertEquals("0.5.15", offer("0.5.15", installed = "0.5.14-debug.51")?.version)
    }

    @Test
    fun `a link outside the releases page is never opened or downloaded`() {
        for (url in listOf("https://example.com/download/app.apk", "$RELEASES_PAGE/download/v0.5.15/app.aab", "")) {
            val u = offer("0.5.15", url = url)
            assertEquals(RELEASES_PAGE, u?.downloadUrl)
            assertNull(u?.apk)
        }
    }

    @Test
    fun `an apk with no size is not downloaded but the page link still works`() {
        val u = offer("0.5.15", size = 0)
        assertEquals(apkUrl, u?.downloadUrl)
        assertNull(u?.apk)
    }

    @Test
    fun `an unreadable version offers nothing`() {
        assertNull(offer(""))
        assertNull(offer("nightly"))
    }

    @Test
    fun `long notes are cut`() {
        assertEquals(4000, offer("0.5.15", notes = "x".repeat(9000))?.notes?.length)
    }

    @Test
    fun `the check is due after the gap and never inside it`() {
        assertTrue(updateDue(0L, 1_000_000L))
        assertFalse(updateDue(100_000L, 100_000L + UPDATE_CHECK_MIN_GAP_MS - 1))
        assertTrue(updateDue(100_000L, 100_000L + UPDATE_CHECK_MIN_GAP_MS))
    }

    @Test
    fun `the check is due when the clock went backwards`() {
        assertTrue(updateDue(10_000L, 5_000L))
    }

    @Test
    fun `a downloaded file is fine when it is our app and a higher version`() {
        assertNull(apkProblem("app.tinkerspark.chapterplayer", 25, "app.tinkerspark.chapterplayer", 24))
    }

    @Test
    fun `a downloaded file that is not ours or not newer is refused with a text`() {
        assertTrue(apkProblem(null, 0, "a.b", 1)!!.contains("could not be read"))
        assertTrue(apkProblem("x.y", 9, "a.b", 1)!!.contains("another app"))
        assertTrue(apkProblem("a.b", 1, "a.b", 1)!!.contains("not newer"))
        assertTrue(apkProblem("a.b", 0, "a.b", 1)!!.contains("not newer"))
    }
}
