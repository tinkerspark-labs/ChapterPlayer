package com.chapterplayer.data.playback

import android.media.audiofx.LoudnessEnhancer
import com.chapterplayer.domain.playback.VolumeBoost

/**
 * Plays the book louder than the file (Settings, Playback, "Volume boost") through Android's loudness enhancer on the player's audio
 * session. The effect is created only while a boost is chosen and is rebuilt when the player's audio session changes; a phone that cannot
 * make it leaves the sound as it is and says so through [report] (the playback journal), never a crash.
 */
class VolumeBooster(private val report: (String) -> Unit) {
    private var enhancer: LoudnessEnhancer? = null
    private var sessionId = 0
    private var gainMb = 0

    /** The player's audio session changed (or became known). */
    fun setSession(id: Int) {
        if (id == sessionId) return
        release()
        sessionId = id
        apply()
    }

    fun setBoost(boost: VolumeBoost) {
        gainMb = boost.millibels
        apply()
    }

    fun release() {
        try {
            enhancer?.release()
        } catch (_: RuntimeException) {
            // Already gone.
        }
        enhancer = null
    }

    private fun apply() {
        if (sessionId == 0) return
        if (gainMb <= 0) {
            release()
            return
        }
        try {
            val effect = enhancer ?: LoudnessEnhancer(sessionId).also { enhancer = it }
            effect.setTargetGain(gainMb)
            effect.enabled = true
        } catch (e: RuntimeException) {
            report("volume boost unavailable: ${e::class.simpleName}")
            release()
        }
    }
}
