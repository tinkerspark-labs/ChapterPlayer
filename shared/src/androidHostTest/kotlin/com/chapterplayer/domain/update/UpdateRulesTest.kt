package com.chapterplayer.domain.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateRulesTest {
    private val apkUrl = "$RELEASES_PAGE/download/v0.5.15/ChapterPlayer-0.5.15.apk"
    private val apiUrl = "$RELEASE_ASSET_API/101"
    private val apk = ReleaseAsset("ChapterPlayer-0.5.15.apk", apkUrl, apiUrl, 1234)
    private val bundle = ReleaseAsset("ChapterPlayer-0.5.15.aab", "$RELEASES_PAGE/download/v0.5.15/ChapterPlayer-0.5.15.aab", "$RELEASE_ASSET_API/100", 99)

    @Test
    fun `a newer tag is offered with its apk link and its download`() {
        val u = updateFrom("v0.5.15", "notes", listOf(bundle, apk), "0.5.14")
        assertEquals(AvailableUpdate("0.5.15", "notes", apkUrl, ApkAsset("ChapterPlayer-0.5.15.apk", apiUrl, 1234)), u)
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
    fun `a link outside the releases page is never opened or downloaded`() {
        val other = ReleaseAsset("app.apk", "https://example.com/download/app.apk", "https://example.com/assets/1", 5)
        val u = updateFrom("v0.5.15", "", listOf(other), "0.5.14")
        assertEquals(RELEASES_PAGE, u?.downloadUrl)
        assertNull(u?.apk)
    }

    @Test
    fun `an asset address outside this repository is not downloaded but the page link still works`() {
        val strange = apk.copy(apiUrl = "https://api.github.com/repos/someone/else/releases/assets/101")
        val u = updateFrom("v0.5.15", "", listOf(strange), "0.5.14")
        assertEquals(apkUrl, u?.downloadUrl)
        assertNull(u?.apk)
    }

    @Test
    fun `an asset with no size is not downloaded`() {
        assertNull(updateFrom("v0.5.15", "", listOf(apk.copy(size = 0)), "0.5.14")?.apk)
    }

    @Test
    fun `no apk falls back to the releases page`() {
        val u = updateFrom("v0.5.15", "", listOf(bundle), "0.5.14")
        assertEquals(RELEASES_PAGE, u?.downloadUrl)
        assertNull(u?.apk)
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
