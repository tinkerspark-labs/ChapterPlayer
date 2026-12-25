package com.chapterplayer.data

/**
 * What this platform's build can do. The shared screens disable or hide the rest with a reason, never crash: Android
 * Auto and the home screen widgets are Android only, and only Android lets the user choose where downloads go (an SD
 * card). Android has everything ([Full]); the iPhone build streams and downloads ([IosFull]).
 */
data class PlatformFeatures(
    val playback: Boolean = true,
    val downloads: Boolean = true,
    /** Android Auto (its settings page). */
    val car: Boolean = true,
    /** The download location choice in Settings (internal storage or an SD card); iOS has one place. */
    val downloadLocation: Boolean = true,
    /** Home screen widgets (Android only). */
    val widgets: Boolean = true,
    /**
     * The listening options of Settings, Playback that only Android applies: the rewind on resume level, the sleep timer's shake and fade, skip
     * silence and volume boost (Media3 and Android's loudness enhancer, read by the playback service).
     */
    val listeningOptions: Boolean = true,
    /** Level volume and the equaliser (Android's dynamics processing, Android 9 or later); shown with the other listening options. */
    val soundEffects: Boolean = true,
    /** Checking the public releases for a newer APK (Settings, About, and the daily check); the iPhone build is not updated that way. */
    val appUpdates: Boolean = true,
    /** The store's page for this app when a store installed it (see androidFeatures); null otherwise. */
    val storePage: String? = null,
) {
    companion object {
        val Full = PlatformFeatures()

        /** No player, downloads or car: what a screen assumes when nobody said (fails closed). */
        val None = PlatformFeatures(playback = false, downloads = false, car = false, downloadLocation = false, widgets = false, listeningOptions = false, appUpdates = false)

        /** The iPhone build of Stage 5 step 2: browsing and sync only (kept for tests of a build without a player). */
        val IosBrowsingOnly = PlatformFeatures(playback = false, downloads = false, car = false, downloadLocation = false, widgets = false, listeningOptions = false, appUpdates = false)

        /** The iPhone build of Stage 5 step 4: browsing, sync and streaming playback; no downloads, no car (kept for tests). */
        val IosStreaming = PlatformFeatures(playback = true, downloads = false, car = false, downloadLocation = false, widgets = false, listeningOptions = false, appUpdates = false)

        /** The iPhone build from Stage 5 step 5: streaming and downloads with offline playback; no car, one download place. */
        val IosFull = PlatformFeatures(playback = true, downloads = true, car = false, downloadLocation = false, widgets = false, listeningOptions = false, appUpdates = false)
    }
}
