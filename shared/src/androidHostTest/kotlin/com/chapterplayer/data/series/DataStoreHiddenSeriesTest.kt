package com.chapterplayer.data.series

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.chapterplayer.testing.InMemoryPreferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DataStoreHiddenSeriesTest {

    @Test
    fun `nothing is hidden at first`() = runTest {
        assertEquals(emptyMap(), DataStoreHiddenSeries(InMemoryPreferencesDataStore()).hidden.first())
    }

    @Test
    fun `a hidden series is saved and read back by a new instance`() = runTest {
        val store = InMemoryPreferencesDataStore()

        DataStoreHiddenSeries(store).hide("s1|saga", 5L)

        assertEquals(mapOf("s1|saga" to 5L), DataStoreHiddenSeries(store).hidden.first())
    }

    @Test
    fun `hiding again replaces the time`() = runTest {
        val hidden = DataStoreHiddenSeries(InMemoryPreferencesDataStore())

        hidden.hide("k", 5L)
        hidden.hide("k", 9L)

        assertEquals(mapOf("k" to 9L), hidden.hidden.first())
    }

    @Test
    fun `unhide removes only that series`() = runTest {
        val hidden = DataStoreHiddenSeries(InMemoryPreferencesDataStore())
        hidden.hide("a", 1L)
        hidden.hide("b", 2L)

        hidden.unhide("a")
        hidden.unhide("never hidden")

        assertEquals(mapOf("b" to 2L), hidden.hidden.first())
    }

    @Test
    fun `a disk read error reads as nothing hidden`() = runTest {
        val broken = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("disk") }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                error("not used")
        }

        assertEquals(emptyMap(), DataStoreHiddenSeries(broken).hidden.first())
    }

    @Test
    fun `a corrupt stored value reads as nothing hidden and the next hide repairs it`() = runTest {
        val store = InMemoryPreferencesDataStore()
        store.edit { it[stringPreferencesKey("continue_series_hidden")] = "{not json" }
        val hidden = DataStoreHiddenSeries(store)

        assertEquals(emptyMap(), hidden.hidden.first())

        hidden.hide("k", 1L)

        assertEquals(mapOf("k" to 1L), hidden.hidden.first())
    }
}
