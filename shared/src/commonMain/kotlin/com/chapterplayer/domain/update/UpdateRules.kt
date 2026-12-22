package com.chapterplayer.domain.update

import com.chapterplayer.domain.whatsnew.isNewerVersion
import com.chapterplayer.domain.whatsnew.releaseVersion

/** The public releases page: where a release's files live, and where the Download button goes when no APK is listed. */
const val RELEASES_PAGE = "https://github.com/tinkerspark-labs/ChapterPlayer/releases"

/** The automatic check waits at least this long after the last one, so coming to the front twice in a row asks once. */
const val UPDATE_CHECK_MIN_GAP_MS = 30_000L

/** Where this repository's release files are served by the API; a download from anywhere else is refused. */
const val RELEASE_ASSET_API = "https://api.github.com/repos/tinkerspark-labs/ChapterPlayer/releases/assets"

private const val MAX_NOTES_CHARS = 4000

/** A release file as the API lists it: its name, the page link, the API address a download uses, and its size in bytes. */
data class ReleaseAsset(val name: String, val browserUrl: String, val apiUrl: String, val size: Long)

/** The APK a release offers, by the address and size the download is checked against. */
data class ApkAsset(val name: String, val apiUrl: String, val size: Long)

/**
 * A release newer than the installed app: its [version] ("0.5.15"), its [notes] (markdown), the link the browser opens
 * ([downloadUrl]) and, when the release lists an APK this app may download itself, that file ([apk]).
 */
data class AvailableUpdate(val version: String, val notes: String, val downloadUrl: String, val apk: ApkAsset? = null)

/**
 * The update a release offers, or null when it is not newer than [installed] (a debug suffix is ignored). The browser link is
 * the release's APK when it lives under [RELEASES_PAGE], otherwise the releases page. The app downloads only an APK whose API
 * address is under [RELEASE_ASSET_API] and whose size is known; nothing else the answer holds is ever opened or fetched.
 */
fun updateFrom(tag: String, notes: String, assets: List<ReleaseAsset>, installed: String): AvailableUpdate? {
    val version = tag.trim().removePrefix("v")
    if (!isNewerVersion(version, releaseVersion(installed))) return null
    val apk = assets.firstOrNull { it.browserUrl.startsWith("$RELEASES_PAGE/download/") && it.name.endsWith(".apk") }
    val download = apk?.takeIf { it.apiUrl.startsWith("$RELEASE_ASSET_API/") && it.size > 0 }
        ?.let { ApkAsset(it.name, it.apiUrl, it.size) }
    return AvailableUpdate(version, notes.take(MAX_NOTES_CHARS), apk?.browserUrl ?: RELEASES_PAGE, download)
}

/** Whether the automatic check is due: never run (0), the gap has passed, or the clock went backwards. */
fun updateDue(lastCheckMs: Long, nowMs: Long): Boolean = nowMs < lastCheckMs || nowMs - lastCheckMs >= UPDATE_CHECK_MIN_GAP_MS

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
