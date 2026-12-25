package com.chapterplayer.domain.update

import com.chapterplayer.data.PlatformFeatures

private const val PLAY_STORE = "com.android.vending"

/**
 * What the Android build offers, by who installed it. A store updates its own installs, and Google Play forbids an app to
 * update itself any other way, so there the releases check goes and Settings, About opens the store page instead.
 */
fun androidFeatures(installer: String?, appId: String, soundEffects: Boolean = true): PlatformFeatures {
    val features = if (installer == PLAY_STORE) {
        PlatformFeatures.Full.copy(appUpdates = false, storePage = "https://play.google.com/store/apps/details?id=$appId")
    } else {
        PlatformFeatures.Full
    }
    return if (soundEffects) features else features.copy(soundEffects = false)
}
