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

/**
 * Evens out loud and quiet while a book plays (Settings, Playback, "Level volume"; Android 9 or later): everything above [thresholdDb] is
 * squeezed by [ratio], then the whole book is lifted by [makeUpDb].
 */
enum class LevelVolume(val label: String, val thresholdDb: Float, val ratio: Float, val makeUpDb: Float) {
    OFF("Off", 0f, 1f, 0f),
    LIGHT("Light", -24f, 2f, 4f),
    STRONG("Strong", -32f, 4f, 10f);

    companion object {
        fun fromName(name: String?): LevelVolume = entries.firstOrNull { it.name == name } ?: OFF
    }
}

/** The upper edge of each equaliser band, in hertz. */
val EQUALISER_BANDS_HZ: List<Float> = listOf(150f, 400f, 1500f, 4000f, 20000f)

/** The equaliser presets (Settings, Playback, "Equaliser"; Android 9 or later): the decibels added to each of [EQUALISER_BANDS_HZ]. */
enum class Equaliser(val label: String, val gainsDb: List<Float>) {
    OFF("Off", listOf(0f, 0f, 0f, 0f, 0f)),
    CLEARER_VOICE("Clearer voice", listOf(-4f, -2f, 0f, 4f, 0f)),
    LESS_BASS("Less bass", listOf(-8f, -4f, 0f, 0f, 0f)),
    LESS_HISS("Less hiss", listOf(0f, 0f, 0f, -3f, -9f));

    companion object {
        fun fromName(name: String?): Equaliser = entries.firstOrNull { it.name == name } ?: OFF
    }
}
