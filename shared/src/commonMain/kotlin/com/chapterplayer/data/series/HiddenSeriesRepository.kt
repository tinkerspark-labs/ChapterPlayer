package com.chapterplayer.data.series

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * The series the person took off Home's Continue Series shelf, on this phone only (no server is told). Each is kept by
 * its `SeriesRemoval.key` with the series' latest listening time at the removal: the series stays off the shelf until
 * something in it is played or marked later than that.
 */
interface HiddenSeriesRepository {
    val hidden: Flow<Map<String, Long>>

    /** Hides [key], or replaces the time it was hidden at. */
    suspend fun hide(key: String, playedAtMs: Long)

    /** Shows [key] again; a series that is not hidden is left alone. */
    suspend fun unhide(key: String)
}

/** Nothing is ever hidden (tests, previews). */
object NoHiddenSeries : HiddenSeriesRepository {
    override val hidden: Flow<Map<String, Long>> = flowOf(emptyMap())
    override suspend fun hide(key: String, playedAtMs: Long) = Unit
    override suspend fun unhide(key: String) = Unit
}

/** In memory, for tests and previews. */
class InMemoryHiddenSeries(initial: Map<String, Long> = emptyMap()) : HiddenSeriesRepository {
    val map = MutableStateFlow(initial)
    override val hidden: Flow<Map<String, Long>> = map
    override suspend fun hide(key: String, playedAtMs: Long) { map.value = map.value + (key to playedAtMs) }
    override suspend fun unhide(key: String) { map.value = map.value - key }
}

/**
 * In the settings DataStore, as one JSON object of series key to time. A value that cannot be read, or a read that
 * fails, counts as nothing hidden.
 */
class DataStoreHiddenSeries(private val store: DataStore<Preferences>) : HiddenSeriesRepository {

    // A read that fails (as AppSettings treats it) counts as nothing hidden, so Home never fails over this list.
    override val hidden: Flow<Map<String, Long>> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { decode(it[KEY]) }
        .distinctUntilChanged()

    override suspend fun hide(key: String, playedAtMs: Long) {
        store.edit { prefs -> prefs[KEY] = encode(decode(prefs[KEY]) + (key to playedAtMs)) }
    }

    override suspend fun unhide(key: String) {
        store.edit { prefs ->
            val now = decode(prefs[KEY])
            if (key in now) prefs[KEY] = encode(now - key)
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("continue_series_hidden")
        val SERIALIZER = MapSerializer(String.serializer(), Long.serializer())

        fun encode(map: Map<String, Long>): String = Json.encodeToString(SERIALIZER, map)

        // A SerializationException is an IllegalArgumentException: any unreadable text is treated as empty.
        fun decode(raw: String?): Map<String, Long> =
            if (raw.isNullOrBlank()) emptyMap() else try {
                Json.decodeFromString(SERIALIZER, raw)
            } catch (_: IllegalArgumentException) {
                emptyMap()
            }
    }
}
