package com.chapterplayer.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals

class JournalPackageTest {

    @Test
    fun `an app name survives the redaction`() {
        for (name in listOf("com.chapterplayer.debug", "com.google.android.projection.gearhead", "com.android.bluetooth")) {
            val line = "play/pause asked by ${journalPackage(name)}"
            assertEquals(line, redact(line))
        }
    }
}
