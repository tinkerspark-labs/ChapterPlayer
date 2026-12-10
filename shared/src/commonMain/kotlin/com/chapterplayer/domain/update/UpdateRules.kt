package com.chapterplayer.domain.update

import com.chapterplayer.domain.whatsnew.isNewerVersion
import com.chapterplayer.domain.whatsnew.releaseVersion

/** The public releases page: where a release's files live, and where the Download button goes when no APK is listed. */
const val RELEASES_PAGE = "https://github.com/tinkerspark-labs/ChapterPlayer/releases"

/** The automatic check runs at most this often (once a day). */
const val UPDATE_CHECK_EVERY_MS = 24L * 60 * 60 * 1000

private const val MAX_NOTES_CHARS = 4000

/** A release newer than the installed app: its [version] ("0.5.15"), its [notes] (markdown) and the link the Download button opens. */
data class AvailableUpdate(val version: String, val notes: String, val downloadUrl: String)

/**
 * The update a release offers, or null when it is not newer than [installed] (a debug suffix is ignored). The link is the
 * release's APK when it lives under [RELEASES_PAGE], otherwise the releases page: nothing else the answer holds is ever opened.
 */
fun updateFrom(tag: String, notes: String, assetUrls: List<String>, installed: String): AvailableUpdate? {
    val version = tag.trim().removePrefix("v")
    if (!isNewerVersion(version, releaseVersion(installed))) return null
    val apk = assetUrls.firstOrNull { it.startsWith("$RELEASES_PAGE/download/") && it.endsWith(".apk") }
    return AvailableUpdate(version, notes.take(MAX_NOTES_CHARS), apk ?: RELEASES_PAGE)
}

/** Whether the automatic check is due: never run (0), a day or more ago, or the clock went backwards. */
fun updateDue(lastCheckMs: Long, nowMs: Long): Boolean = nowMs < lastCheckMs || nowMs - lastCheckMs >= UPDATE_CHECK_EVERY_MS
