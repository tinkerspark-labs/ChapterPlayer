package com.chapterplayer.domain.update

import com.chapterplayer.domain.whatsnew.isNewerVersion
import com.chapterplayer.domain.whatsnew.releaseVersion
import kotlinx.serialization.Serializable

/** The public releases page: where a release's files live, and where the Download button goes when no APK is listed. */
const val RELEASES_PAGE = "https://github.com/tinkerspark-labs/ChapterPlayer/releases"

/**
 * The newest release's small description (release.yml writes it). A plain file download, so it does not count against
 * GitHub's 60 API requests an hour for one address.
 */
const val LATEST_JSON_URL = "$RELEASES_PAGE/latest/download/latest.json"

/** An automatic check waits at least this long after the last one (on open, on resume and in the background). */
const val UPDATE_CHECK_MIN_GAP_MS = 6 * 60 * 60 * 1000L

private const val MAX_NOTES_CHARS = 4000

/** The APK a release offers: where it is downloaded from, and the size the download is checked against. */
@Serializable
data class ApkAsset(val name: String, val url: String, val size: Long)

/**
 * A release newer than the installed app: its [version] ("0.5.15"), its [notes] (markdown), the link the browser opens
 * ([downloadUrl]) and, when the release has an APK this app may download itself, that file ([apk]).
 */
@Serializable
data class AvailableUpdate(val version: String, val notes: String, val downloadUrl: String, val apk: ApkAsset? = null)

/**
 * The update a release offers, or null when it is not newer than [installed] (a debug suffix is ignored). Only an APK under
 * [RELEASES_PAGE] is opened or downloaded, and downloaded only when its size is known; otherwise the link is the releases page.
 */
fun updateFrom(version: String, notes: String, apkUrl: String, size: Long, installed: String): AvailableUpdate? {
    if (!isNewerVersion(version, releaseVersion(installed))) return null
    val url = apkUrl.takeIf { it.startsWith("$RELEASES_PAGE/download/") && it.endsWith(".apk") }
    val apk = url?.takeIf { size > 0 }?.let { ApkAsset(it.substringAfterLast('/'), it, size) }
    return AvailableUpdate(version, notes.take(MAX_NOTES_CHARS), url ?: RELEASES_PAGE, apk)
}

/** Whether the automatic check is due: never run (0), the gap has passed, or the clock went backwards. */
fun updateDue(lastCheckMs: Long, nowMs: Long): Boolean =
    lastCheckMs == 0L || nowMs < lastCheckMs || nowMs - lastCheckMs >= UPDATE_CHECK_MIN_GAP_MS

/**
 * Why a downloaded file must not be installed, or null when it may be: it must read as an app, be this app, and have a higher
 * version code than the one running (Android refuses a downgrade anyway, but the person is told why).
 */
fun apkProblem(archivePackage: String?, archiveVersionCode: Long, ownPackage: String, ownVersionCode: Long): String? = when {
    archivePackage == null -> "The downloaded file could not be read as an app. Try again."
    archivePackage != ownPackage -> "The downloaded file is for another app, so it was not installed."
    archiveVersionCode <= ownVersionCode -> "The downloaded version is not newer than this one, so it was not installed."
    else -> null
}
