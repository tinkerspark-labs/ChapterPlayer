package com.chapterplayer.domain.playback

import kotlin.math.sqrt

/** How much a shake or a tap adds to a running sleep timer. */
const val SLEEP_EXTEND_MINUTES = 10

/** The volume falls over the last this-many milliseconds before the timer ends (Settings, Playback, "Fade out"). */
const val SLEEP_FADE_MS = 20_000L

/** A shake extends the timer in its last minute and for a minute after it ended. */
const val SHAKE_WINDOW_MS = 60_000L

/** The two sleep timer extras of Settings, Playback; both on until the person turns them off. */
data class SleepOptions(val shakeToExtend: Boolean = true, val fadeOut: Boolean = true)

/**
 * The player volume (0 to 1) while a sleep timer runs: full until [fadeMs] remain, then falling in a straight line to silence at the end.
 * Full when no timer runs (null) so a stray fade can never leave the book quiet.
 */
fun sleepFadeGain(remainingMs: Long?, fadeMs: Long = SLEEP_FADE_MS): Float {
    if (remainingMs == null || fadeMs <= 0L || remainingMs >= fadeMs) return 1f
    return (remainingMs.coerceAtLeast(0L).toFloat() / fadeMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * Whether a shake may extend the timer now: it runs with at most [windowMs] left ([remainingMs]), or it ended at most [windowMs] ago
 * ([sinceEndedMs], null when it has not). The phone is only listened to inside these windows, to save the battery.
 */
fun shakeMayExtend(remainingMs: Long?, sinceEndedMs: Long?, windowMs: Long = SHAKE_WINDOW_MS): Boolean =
    (remainingMs != null && remainingMs <= windowMs) || (sinceEndedMs != null && sinceEndedMs in 0..windowMs)

/**
 * Finds a shake in accelerometer samples (metres per second squared, gravity included): [minPeaks] jolts of at least [thresholdG] times
 * gravity, each at least [minGapMs] apart, inside [windowMs]. After a shake it ignores samples for [cooldownMs], so one shake is one event.
 */
class ShakeDetector(
    private val thresholdG: Float = 2.3f,
    private val minPeaks: Int = 3,
    private val windowMs: Long = 1_200L,
    private val minGapMs: Long = 120L,
    private val cooldownMs: Long = 2_000L,
) {
    private val peaks = ArrayDeque<Long>()
    private var lastShakeAt: Long? = null

    /** True when this sample completes a shake. Times are any steady clock in milliseconds. */
    fun onSample(x: Float, y: Float, z: Float, timeMs: Long): Boolean {
        val g = sqrt(x * x + y * y + z * z) / GRAVITY
        lastShakeAt?.let { if (timeMs - it < cooldownMs) return false }
        while (peaks.isNotEmpty() && timeMs - peaks.first() > windowMs) peaks.removeFirst()
        if (g < thresholdG) return false
        val last = peaks.lastOrNull()
        if (last != null && timeMs - last < minGapMs) return false
        peaks.addLast(timeMs)
        if (peaks.size < minPeaks) return false
        peaks.clear()
        lastShakeAt = timeMs
        return true
    }

    /** Forgets everything seen so far (the listener is switched on again). */
    fun reset() {
        peaks.clear()
        lastShakeAt = null
    }

    private companion object {
        const val GRAVITY = 9.80665f
    }
}
