package com.chapterplayer.domain.update

import com.chapterplayer.data.PlatformFeatures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class StoreInstallTest {

    @Test
    fun `a Play install is sent to Play and never to the releases page`() {
        val features = androidFeatures("com.android.vending", "com.chapterplayer")
        assertEquals(false, features.appUpdates)
        assertEquals("https://play.google.com/store/apps/details?id=com.chapterplayer", features.storePage)
    }

    @Test
    fun `any other install has every feature and the releases check`() {
        for (installer in listOf(null, "com.google.android.packageinstaller", "com.android.chrome")) {
            assertSame(PlatformFeatures.Full, androidFeatures(installer, "com.chapterplayer"))
        }
    }

    @Test
    fun `a phone without the sound effects is not offered them`() {
        assertEquals(false, androidFeatures(null, "com.chapterplayer", soundEffects = false).soundEffects)
        assertEquals(true, androidFeatures(null, "com.chapterplayer").soundEffects)
    }
}
