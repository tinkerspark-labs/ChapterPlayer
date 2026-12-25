package com.chapterplayer.data.playback

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import androidx.annotation.RequiresApi
import com.chapterplayer.domain.playback.EQUALISER_BANDS_HZ
import com.chapterplayer.domain.playback.Equaliser
import com.chapterplayer.domain.playback.LevelVolume
import com.chapterplayer.domain.playback.VolumeBoost

/**
 * The sound settings of Settings, Playback on the player's audio session. With only "Volume boost" chosen this is Android's loudness
 * enhancer. With "Level volume" or the equaliser on (Android 9 or later) it is one dynamics processing effect that carries the boost too,
 * before its limiter, because the order of two effects on a session is not ours to choose. Nothing is created while everything is off,
 * and the effect is rebuilt on every change. A phone that cannot make an effect says so through [report] (the playback journal).
 */
class SoundEffects(private val report: (String) -> Unit) {
    private var enhancer: LoudnessEnhancer? = null
    private var dynamics: DynamicsProcessing? = null
    private var sessionId = 0
    private var boost = VolumeBoost.OFF
    private var level = LevelVolume.OFF
    private var equaliser = Equaliser.OFF

    /** The player's audio session changed (or became known). */
    fun setSession(id: Int) {
        if (id == sessionId) return
        sessionId = id
        apply()
    }

    fun setBoost(value: VolumeBoost) {
        boost = value
        apply()
    }

    fun setLevel(value: LevelVolume) {
        level = value
        apply()
    }

    fun setEqualiser(value: Equaliser) {
        equaliser = value
        apply()
    }

    fun release() {
        try {
            enhancer?.release()
            dynamics?.release()
        } catch (_: RuntimeException) {
            // Already gone.
        }
        enhancer = null
        dynamics = null
    }

    private fun apply() {
        release()
        if (sessionId == 0) return
        val shaping = level != LevelVolume.OFF || equaliser != Equaliser.OFF
        if (shaping && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                dynamics = dynamicsProcessing()
                return
            } catch (e: RuntimeException) {
                // The boost below still applies.
                report("level volume and equaliser unavailable: ${e::class.simpleName}")
                release()
            }
        }
        if (boost == VolumeBoost.OFF) return
        try {
            enhancer = LoudnessEnhancer(sessionId).also {
                it.setTargetGain(boost.millibels)
                it.enabled = true
            }
        } catch (e: RuntimeException) {
            report("volume boost unavailable: ${e::class.simpleName}")
            release()
        }
    }

    // Equaliser, then one compressor band (its post gain is the make-up and the boost), then the limiter.
    @RequiresApi(Build.VERSION_CODES.P)
    private fun dynamicsProcessing(): DynamicsProcessing {
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            CHANNELS,
            true, EQUALISER_BANDS_HZ.size,
            true, 1,
            false, 0,
            true,
        ).build()
        val effect = DynamicsProcessing(0, sessionId, config)
        dynamics = effect
        val preEq = DynamicsProcessing.Eq(true, true, EQUALISER_BANDS_HZ.size)
        EQUALISER_BANDS_HZ.forEachIndexed { i, hz ->
            preEq.setBand(i, DynamicsProcessing.EqBand(true, hz, equaliser.gainsDb[i]))
        }
        effect.setPreEqAllChannelsTo(preEq)
        val compressor = DynamicsProcessing.Mbc(true, true, 1)
        compressor.setBand(
            0,
            DynamicsProcessing.MbcBand(
                true, EQUALISER_BANDS_HZ.last(), ATTACK_MS, RELEASE_MS, level.ratio, level.thresholdDb, KNEE_DB,
                NOISE_GATE_DB, 1f, 0f, level.makeUpDb + boost.decibels,
            ),
        )
        effect.setMbcAllChannelsTo(compressor)
        effect.setLimiterAllChannelsTo(
            DynamicsProcessing.Limiter(true, true, 0, LIMITER_ATTACK_MS, LIMITER_RELEASE_MS, LIMITER_RATIO, LIMITER_THRESHOLD_DB, 0f),
        )
        effect.enabled = true
        return effect
    }

    private companion object {
        const val CHANNELS = 2
        const val ATTACK_MS = 10f
        const val RELEASE_MS = 200f
        const val KNEE_DB = 6f
        const val NOISE_GATE_DB = -90f
        const val LIMITER_ATTACK_MS = 1f
        const val LIMITER_RELEASE_MS = 60f
        const val LIMITER_RATIO = 10f
        const val LIMITER_THRESHOLD_DB = -1f
    }
}
