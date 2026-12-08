package com.chapterplayer.data.series

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.chapterplayer.domain.browse.KnownBook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** The key of a series' saved list: the server whose copy gave the series, then the series key the groups use. */
fun seriesCatalogKey(serverId: String, seriesKey: String) = "$serverId|$seriesKey"

/** The books a series is known to hold, and when that was last asked (epoch ms; the lookup decides when it is stale). */
@Serializable
data class StoredSeries(val fetchedAtMs: Long, val books: List<KnownBook>)

/**
 * The saved lists of known series books, on this phone only, by `<server id>|<series key>`. The series page reads these
 * and never waits for the network.
 */
interface SeriesCatalogRepository {
    val lists: Flow<Map<String, StoredSeries>>
    suspend fun put(key: String, stored: StoredSeries)

    /** Forgets every saved list (the setting was turned off). */
    suspend fun clear()
}

/** Nothing saved (tests, previews). */
object NoSeriesCatalog : SeriesCatalogRepository {
    override val lists: Flow<Map<String, StoredSeries>> = flowOf(emptyMap())
    override suspend fun put(key: String, stored: StoredSeries) = Unit
    override suspend fun clear() = Unit
}

/** In memory, for tests and previews. */
class InMemorySeriesCatalog(initial: Map<String, StoredSeries> = emptyMap()) : SeriesCatalogRepository {
    val map = MutableStateFlow(initial)
    override val lists: Flow<Map<String, StoredSeries>> = map
    override suspend fun put(key: String, stored: StoredSeries) { map.value = map.value + (key to stored) }
    override suspend fun clear() { map.value = emptyMap() }
}

/** In the settings DataStore as one JSON object. A value that cannot be read, or a failed read, counts as nothing saved. */
class DataStoreSeriesCatalog(private val store: DataStore<Preferences>) : SeriesCatalogRepository {

    override val lists: Flow<Map<String, StoredSeries>> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { decode(it[KEY]) }
        .distinctUntilChanged()

    override suspend fun put(key: String, stored: StoredSeries) {
        store.edit { prefs -> prefs[KEY] = encode(decode(prefs[KEY]) + (key to stored)) }
    }

    override suspend fun clear() {
        store.edit { prefs -> prefs.remove(KEY) }
    }

    private companion object {
        val KEY = stringPreferencesKey("series_catalog")
        val SERIALIZER = MapSerializer(String.serializer(), StoredSeries.serializer())

        fun encode(map: Map<String, StoredSeries>): String = Json.encodeToString(SERIALIZER, map)

        // A SerializationException is an IllegalArgumentException: any unreadable text is treated as empty.
        fun decode(raw: String?): Map<String, StoredSeries> =
            if (raw.isNullOrBlank()) emptyMap() else try {
                Json.decodeFromString(SERIALIZER, raw)
            } catch (_: IllegalArgumentException) {
                emptyMap()
            }
    }
}
