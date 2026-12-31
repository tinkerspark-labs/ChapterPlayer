package com.chapterplayer.data.update

import com.chapterplayer.data.AppInfo
import com.chapterplayer.domain.update.ApkAsset
import com.chapterplayer.domain.update.AvailableUpdate
import com.chapterplayer.domain.update.UPDATE_CHECK_MIN_GAP_MS
import com.chapterplayer.testing.FakeAppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeInstaller : ApkInstaller {
    override var appVisible = true
    override var onEvent: (InstallEvent) -> Unit = {}
    var allowed = true
    var failure: Exception? = null
    var hold: CompletableDeferred<Unit>? = null
    var fetches = 0
    var commits = mutableListOf<String>()
    var cleaned = 0
    var permissionOpened = 0
    override fun canInstall() = allowed
    override fun openInstallPermission() { permissionOpened++ }
    override suspend fun fetch(update: AvailableUpdate, onProgress: (Long, Long) -> Unit) {
        fetches++
        onProgress(50, 100)
        hold?.await()
        failure?.let { throw it }
    }
    override fun commit(update: AvailableUpdate) { commits += update.version }
    override fun cleanUp(keepVersion: String?) { cleaned++ }
}

class UpdateControllerTest {
    private val newer = AvailableUpdate("0.5.15", "notes", "https://example.invalid/app.apk", ApkAsset("a.apk", "https://example.invalid/1", 100))
    private val noApk = AvailableUpdate("0.5.15", "notes", "https://example.invalid/releases")
    private val settings = FakeAppSettings()
    private val installer = FakeInstaller()
    private var now = 10 * UPDATE_CHECK_MIN_GAP_MS
    private var answer: AvailableUpdate? = newer
    private var fails = false
    private var calls = 0

    private fun TestScope.controller(scope: CoroutineScope = this) = UpdateController(
        checker = { calls++; if (fails) error("offline") else answer },
        settings = settings,
        appInfo = object : AppInfo { override val versionName = "0.5.14" },
        installer = installer,
        scope = scope,
        clock = { now },
    )

    @Test
    fun `the first start checks and offers the update`() = runTest {
        val c = controller()
        c.checkIfDue()
        assertEquals(UpdateState.Available(newer), c.state.value)
        assertEquals(now, settings.lastUpdateCheckMsFlow.value)
        assertEquals(0, installer.fetches)
    }

    @Test
    fun `a second start inside the gap does not ask again but one after it does`() = runTest {
        controller().checkIfDue()
        now += UPDATE_CHECK_MIN_GAP_MS - 1
        controller().checkIfDue()
        assertEquals(1, calls)
        now += 1
        controller().checkIfDue()
        assertEquals(2, calls)
    }

    @Test
    fun `with the check switched off nothing is asked`() = runTest {
        settings.updateCheckEnabledFlow.value = false
        controller().checkIfDue()
        assertEquals(0, calls)
    }

    @Test
    fun `an automatic check that fails changes nothing and is tried again`() = runTest {
        fails = true
        val c = controller()
        c.checkIfDue()
        assertEquals(UpdateState.Idle, c.state.value)
        fails = false
        controller().checkIfDue()
        assertEquals(1, calls)
        now += UPDATE_CHECK_MIN_GAP_MS
        controller().checkIfDue()
        assertEquals(2, calls)
    }

    @Test
    fun `a manual check that fails says so`() = runTest {
        fails = true
        val c = controller()
        c.checkNow()
        assertEquals(UpdateState.Failed("Could not reach the releases page. Check your connection and try again.", null), c.state.value)
    }

    @Test
    fun `up to date is reported and old downloads are cleaned`() = runTest {
        answer = null
        val c = controller()
        c.checkNow()
        assertEquals(UpdateState.UpToDate, c.state.value)
        assertEquals(1, installer.cleaned)
    }

    @Test
    fun `with the background download on an automatic check fetches the file and is ready`() = runTest {
        settings.updateDownloadInBackgroundFlow.value = true
        val c = controller()
        c.checkIfDue()
        assertEquals(UpdateState.Ready(newer, needsPermission = false), c.state.value)
        assertEquals(1, installer.fetches)
        assertTrue(installer.commits.isEmpty())
    }

    @Test
    fun `a manual check and a skipped version never download in the background`() = runTest {
        settings.updateDownloadInBackgroundFlow.value = true
        controller().checkNow()
        assertEquals(0, installer.fetches)
        settings.skippedUpdateFlow.value = "0.5.15"
        controller().checkIfDue()
        assertEquals(0, installer.fetches)
    }

    @Test
    fun `a failed background download leaves the update offered`() = runTest {
        settings.updateDownloadInBackgroundFlow.value = true
        installer.failure = UpdateFailure("cut short")
        val c = controller()
        c.checkIfDue()
        assertEquals(UpdateState.Available(newer), c.state.value)
    }

    @Test
    fun `update now downloads then installs once`() = runTest {
        val c = controller()
        c.checkIfDue()
        c.install(newer)
        advanceUntilIdle()
        assertEquals(UpdateState.Installing(newer), c.state.value)
        assertEquals(listOf("0.5.15"), installer.commits)
    }

    @Test
    fun `without the install permission the update waits as ready`() = runTest {
        installer.allowed = false
        val c = controller()
        c.install(newer)
        advanceUntilIdle()
        assertEquals(UpdateState.Ready(newer, needsPermission = true), c.state.value)
        assertTrue(installer.commits.isEmpty())
        c.openInstallPermission()
        assertEquals(1, installer.permissionOpened)
        installer.allowed = true
        c.install(newer)
        advanceUntilIdle()
        assertEquals(UpdateState.Installing(newer), c.state.value)
    }

    @Test
    fun `a download that fails after a tap shows why and keeps the update`() = runTest {
        installer.failure = UpdateFailure("The download was cut short. Try again.")
        val c = controller()
        c.install(newer)
        advanceUntilIdle()
        assertEquals(UpdateState.Failed("The download was cut short. Try again.", newer), c.state.value)
        c.clearFailure()
        assertEquals(UpdateState.Available(newer), c.state.value)
    }

    @Test
    fun `an unexpected download error is shown without its details`() = runTest {
        installer.failure = IllegalStateException("secret detail")
        val c = controller()
        c.install(newer)
        advanceUntilIdle()
        val failed = assertIs<UpdateState.Failed>(c.state.value)
        assertEquals("The download failed. Check your connection and try again.", failed.message)
    }

    @Test
    fun `a release with no apk is not downloaded`() = runTest {
        val c = controller()
        c.install(noApk)
        advanceUntilIdle()
        assertEquals(0, installer.fetches)
        assertEquals(UpdateState.Idle, c.state.value)
    }

    @Test
    fun `two taps fetch and commit once`() = runTest {
        installer.hold = CompletableDeferred()
        val c = controller()
        c.install(newer)
        c.install(newer)
        runCurrent()
        assertIs<UpdateState.Downloading>(c.state.value)
        installer.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, installer.fetches)
        assertEquals(1, installer.commits.size)
    }

    @Test
    fun `a check during a download does not disturb it`() = runTest {
        installer.hold = CompletableDeferred()
        val c = controller()
        c.install(newer)
        runCurrent()
        c.checkNow()
        assertEquals(0, calls)
        installer.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(UpdateState.Installing(newer), c.state.value)
    }

    @Test
    fun `the system results move the state`() = runTest {
        val c = controller()
        c.install(newer)
        advanceUntilIdle()
        installer.onEvent(InstallEvent.Aborted)
        assertEquals(UpdateState.Ready(newer, needsPermission = false), c.state.value)
        c.install(newer)
        advanceUntilIdle()
        installer.onEvent(InstallEvent.NeedsVisibleApp)
        assertEquals(UpdateState.Ready(newer, needsPermission = false), c.state.value)
        c.install(newer)
        advanceUntilIdle()
        installer.onEvent(InstallEvent.Failed("not enough space"))
        assertEquals(UpdateState.Failed("not enough space", newer), c.state.value)
        c.install(newer)
        advanceUntilIdle()
        installer.onEvent(InstallEvent.Success)
        assertEquals(UpdateState.Idle, c.state.value)
    }

    @Test
    fun `later hides the version until the app is next opened`() = runTest {
        val c = controller()
        c.checkIfDue()
        c.postpone(newer)
        assertEquals(UpdateState.Idle, c.dialog.first())
        now += UPDATE_CHECK_MIN_GAP_MS
        c.checkIfDue()
        assertEquals(UpdateState.Available(newer), c.dialog.first())
    }

    @Test
    fun `skip hides the version for good but a newer one is offered`() = runTest {
        val c = controller()
        c.checkIfDue()
        c.skip(newer)
        assertEquals(UpdateState.Idle, c.dialog.first())
        now += UPDATE_CHECK_MIN_GAP_MS
        c.checkIfDue()
        assertEquals(UpdateState.Idle, c.dialog.first())
        answer = AvailableUpdate("0.5.16", "", "https://example.invalid/b.apk", newer.apk)
        now += UPDATE_CHECK_MIN_GAP_MS
        c.checkIfDue()
        assertEquals("0.5.16", (c.dialog.first() as UpdateState.Available).update.version)
    }

    @Test
    fun `a manual check failure is not a dialog but an install failure is`() = runTest {
        fails = true
        val c = controller()
        c.checkNow()
        assertEquals(UpdateState.Idle, c.dialog.first())
        fails = false
        installer.failure = UpdateFailure("cut short")
        c.install(newer)
        advanceUntilIdle()
        assertIs<UpdateState.Failed>(c.dialog.first())
    }

    @Test
    fun `a download that is cancelled leaves the update offered and the app usable`() = runTest {
        installer.hold = CompletableDeferred()
        val appScope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val c = controller(appScope)
        c.install(newer)
        runCurrent()
        assertIs<UpdateState.Downloading>(c.state.value)
        appScope.cancel()
        runCurrent()
        assertEquals(UpdateState.Available(newer), c.state.value)
        val again = controller()
        again.checkNow()
        assertEquals(UpdateState.Available(newer), again.state.value)
    }

    @Test
    fun `a check that is cancelled does not stay checking`() = runTest {
        val gateOpen = CompletableDeferred<Unit>()
        val slow = UpdateController(
            checker = { gateOpen.await(); newer },
            settings = settings, appInfo = object : AppInfo { override val versionName = "0.5.14" },
            installer = installer, scope = this, clock = { now },
        )
        val job = launch { slow.checkNow() }
        runCurrent()
        assertEquals(UpdateState.Checking, slow.state.value)
        job.cancel()
        runCurrent()
        assertEquals(UpdateState.Idle, slow.state.value)
    }

    @Test
    fun `a download nobody asked for shows no pop-up but one started by a tap does`() = runTest {
        settings.updateDownloadInBackgroundFlow.value = true
        installer.hold = CompletableDeferred()
        val c = controller()
        launch { c.checkIfDue() }
        runCurrent()
        assertEquals(UpdateState.Downloading(newer, 50, byTap = false), c.state.value)
        assertEquals(UpdateState.Idle, c.dialog.first())
        c.install(newer)
        runCurrent()
        assertEquals(UpdateState.Downloading(newer, 50, byTap = true), c.dialog.first())
        installer.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(UpdateState.Installing(newer), c.state.value)
        assertEquals(1, installer.commits.size)
    }

    @Test
    fun `closing an install that never answered offers the update again`() = runTest {
        val c = controller()
        c.install(newer)
        advanceUntilIdle()
        assertEquals(UpdateState.Installing(newer), c.state.value)
        c.cancelInstall()
        assertEquals(UpdateState.Ready(newer, needsPermission = false), c.state.value)
    }

    @Test
    fun `automatic checks are six hours apart across restarts and the background`() = runTest {
        assertEquals(6 * 60 * 60 * 1000L, UPDATE_CHECK_MIN_GAP_MS)
        controller().checkIfDue()
        now += UPDATE_CHECK_MIN_GAP_MS - 1
        controller().checkAutomatically()
        controller().checkIfDue()
        assertEquals(1, calls)
        now += 1
        controller().checkAutomatically()
        assertEquals(2, calls)
    }

    @Test
    fun `check now ignores the gap`() = runTest {
        val c = controller()
        c.checkIfDue()
        c.checkNow()
        assertEquals(2, calls)
    }

    @Test
    fun `an update already found is offered again after a restart without asking`() = runTest {
        controller().checkIfDue()
        val restarted = controller()
        restarted.checkIfDue()
        assertEquals(UpdateState.Available(newer), restarted.state.value)
        assertEquals(1, calls)
    }

    @Test
    fun `a stored update is dropped once it is installed or no longer offered`() = runTest {
        controller().checkIfDue()
        val updated = UpdateController(
            checker = { calls++; null }, settings = settings, appInfo = object : AppInfo { override val versionName = "0.5.15" },
            installer = installer, scope = this, clock = { now },
        )
        updated.checkIfDue()
        assertEquals(UpdateState.Idle, updated.state.value)
        answer = null
        controller().checkNow()
        assertNull(settings.foundUpdateFlow.value)
    }

    @Test
    fun `the background worker checks only when switched on`() = runTest {
        settings.updateCheckEnabledFlow.value = false
        controller().checkAutomatically()
        assertEquals(0, calls)
    }
}
