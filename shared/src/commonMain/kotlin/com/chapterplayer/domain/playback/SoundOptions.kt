package com.chapterplayer.domain.playback

/**
 * How much louder than the file the book plays (Settings, Playback, "Volume boost"): off, or 3, 6 or 9 decibels more. Android only; it
 * helps quiet recordings in a noisy car and can distort loud passages.
 */
enum class VolumeBoost(val decibels: Int, val label: String) {
    OFF(0, "Off"),
    LOW(3, "Low (+3 dB)"),
    MEDIUM(6, "Medium (+6 dB)"),
    HIGH(9, "High (+9 dB)");

    /** The gain in millibels, the unit Android's loudness enhancer takes. */
    val millibels: Int get() = decibels * 100

    companion object {
        /** The boost saved under [name]; [OFF] when there is none or it is not one of these. */
        fun fromName(name: String?): VolumeBoost = entries.firstOrNull { it.name == name } ?: OFF
    }
}
