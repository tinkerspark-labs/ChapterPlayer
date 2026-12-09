package com.chapterplayer.ui.recap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class RecapFileNameTest {
    @Test
    fun `shared file name has no title`() {
        val name = recapFileName(2026, 2)
        assertEquals("chapterplayer-recap-2026-2.png", name)
        assertFalse(' ' in name)
    }
}
