package com.chapterplayer.data.update

import android.content.pm.PackageInstaller
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstallEventTest {
    @Test
    fun `the system answers become events and the confirm screen is not one`() {
        assertNull(installEventFor(PackageInstaller.STATUS_PENDING_USER_ACTION, null))
        assertEquals(InstallEvent.Success, installEventFor(PackageInstaller.STATUS_SUCCESS, null))
        assertEquals(InstallEvent.Aborted, installEventFor(PackageInstaller.STATUS_FAILURE_ABORTED, null))
    }

    @Test
    fun `a different signing key and a full phone are explained`() {
        val conflict = assertIs<InstallEvent.Failed>(installEventFor(PackageInstaller.STATUS_FAILURE_CONFLICT, null))
        assertTrue(conflict.message.contains("signed differently"))
        assertEquals(conflict, installEventFor(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, "x"))
        assertTrue(assertIs<InstallEvent.Failed>(installEventFor(PackageInstaller.STATUS_FAILURE_STORAGE, null)).message.contains("space"))
    }

    @Test
    fun `any other failure keeps the system's words`() {
        val failed = assertIs<InstallEvent.Failed>(installEventFor(PackageInstaller.STATUS_FAILURE, "INSTALL_FAILED_X"))
        assertEquals("The update could not be installed. Android said: INSTALL_FAILED_X", failed.message)
        assertEquals("The update could not be installed.", assertIs<InstallEvent.Failed>(installEventFor(PackageInstaller.STATUS_FAILURE, " ")).message)
    }
}
