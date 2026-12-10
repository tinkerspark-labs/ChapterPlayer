package com.chapterplayer.data.update

import com.chapterplayer.data.AppInfo
import com.chapterplayer.domain.update.AvailableUpdate
import com.chapterplayer.domain.update.UPDATE_CHECK_EVERY_MS
import com.chapterplayer.testing.FakeAppSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdateControllerTest {
    private val newer = AvailableUpdate("0.5.15", "notes", "https://example.invalid/app.apk")
    private val settings = FakeAppSettings()
    private var now = 10 * UPDATE_CHECK_EVERY_MS
    private var answer: AvailableUpdate? = newer
    private var fails = false
    private var calls = 0

    private fun controller() = UpdateController(
        checker = { calls++; if (fails) error("offline") else answer },
        settings = settings,
        appInfo = object : AppInfo { override val versionName = "0.5.14" },
        clock = { now },
    )

    @Test
    fun `the first start checks and holds the update for the dialog`() = runTest {
        val c = controller()
        c.checkIfDue()
        assertEquals(newer, c.available.value)
        assertEquals(now, settings.lastUpdateCheckMsFlow.value)
    }

    @Test
    fun `a second start within a day does not ask again`() = runTest {
        controller().checkIfDue()
        now += UPDATE_CHECK_EVERY_MS - 1
        controller().checkIfDue()
        assertEquals(1, calls)
    }

    @Test
    fun `a start after a day asks again`() = runTest {
        controller().checkIfDue()
        now += UPDATE_CHECK_EVERY_MS
        controller().checkIfDue()
        assertEquals(2, calls)
    }

    @Test
    fun `switched off nothing is asked`() = runTest {
        settings.updateCheckEnabledFlow.value = false
        val c = controller()
        c.checkIfDue()
        assertEquals(0, calls)
        assertNull(c.available.value)
    }

    @Test
    fun `Later keeps the daily check quiet about that version`() = runTest {
        val c = controller()
        c.checkIfDue()
        c.dismiss()
        assertNull(c.available.value)
        now += UPDATE_CHECK_EVERY_MS
        c.checkIfDue()
        assertNull(c.available.value)
    }

    @Test
    fun `a newer version after Later is shown again`() = runTest {
        val c = controller()
        c.checkIfDue()
        c.dismiss()
        answer = AvailableUpdate("0.5.16", "", "https://example.invalid/b.apk")
        now += UPDATE_CHECK_EVERY_MS
        c.checkIfDue()
        assertEquals("0.5.16", c.available.value?.version)
    }

    @Test
    fun `a manual check shows a version that was dismissed`() = runTest {
        val c = controller()
        c.checkIfDue()
        c.dismiss()
        assertEquals(UpdateResult.Available(newer), c.checkNow())
        assertEquals(newer, c.available.value)
    }

    @Test
    fun `a manual check on the newest version says so`() = runTest {
        answer = null
        val c = controller()
        assertEquals(UpdateResult.UpToDate, c.checkNow())
        assertNull(c.available.value)
    }

    @Test
    fun `a failed check is reported and not counted so the next start retries`() = runTest {
        fails = true
        val c = controller()
        assertEquals(UpdateResult.Failed, c.checkNow())
        c.checkIfDue()
        assertEquals(0L, settings.lastUpdateCheckMsFlow.value)
        assertEquals(2, calls)
    }
}
