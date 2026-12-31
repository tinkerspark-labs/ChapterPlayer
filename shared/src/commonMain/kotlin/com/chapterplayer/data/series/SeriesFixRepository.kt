package com.chapterplayer.data.series

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.chapterplayer.domain.browse.SeriesFix
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.io.IOException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** The series corrections, by book id (one per copy). */
interface SeriesFixRepository {
    val all: Flow<Map<String, SeriesFix>>
    suspend fun set(bookIds: List<String>, fix: SeriesFix)
    suspend fun remove(bookIds: List<String>)
}

/** No corrections (tests, previews). */
object NoSeriesFixes : SeriesFixRepository {
    override val all: Flow<Map<String, SeriesFix>> = MutableStateFlow(emptyMap())
    override suspend fun set(bookIds: List<String>, fix: SeriesFix) = Unit
    override suspend fun remove(bookIds: List<String>) = Unit
}

/** In memory, for tests. */
class InMemorySeriesFixes : SeriesFixRepository {
    private val map = MutableStateFlow(emptyMap<String, SeriesFix>())
    override val all: Flow<Map<String, SeriesFix>> = map
    override suspend fun set(bookIds: List<String>, fix: SeriesFix) { map.value = map.value + bookIds.associateWith { fix } }
    override suspend fun remove(bookIds: List<String>) { map.value = map.value - bookIds.toSet() }
}

/** In the settings DataStore as JSON, so the full backup carries it. An unreadable value counts as no corrections. */
class DataStoreSeriesFixes(private val store: DataStore<Preferences>) : SeriesFixRepository {
    private val prefKey = stringPreferencesKey("series_fixes")

    override val all: Flow<Map<String, SeriesFix>> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { decode(it[prefKey]) }
        .distinctUntilChanged()

    override suspend fun set(bookIds: List<String>, fix: SeriesFix) {
        store.edit { it[prefKey] = Json.encodeToString(SERIALIZER, decode(it[prefKey]) + bookIds.associateWith { fix }) }
    }

    override suspend fun remove(bookIds: List<String>) {
        store.edit { it[prefKey] = Json.encodeToString(SERIALIZER, decode(it[prefKey]) - bookIds.toSet()) }
    }

    private companion object {
        val SERIALIZER = MapSerializer(String.serializer(), SeriesFix.serializer())

        fun decode(raw: String?): Map<String, SeriesFix> =
            if (raw.isNullOrBlank()) emptyMap() else try {
                Json.decodeFromString(SERIALIZER, raw)
            } catch (_: IllegalArgumentException) {
                emptyMap()
            }
    }
}
