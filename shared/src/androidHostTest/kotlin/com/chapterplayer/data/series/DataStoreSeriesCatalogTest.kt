package com.chapterplayer.data.series

import com.chapterplayer.domain.browse.KnownBook
import com.chapterplayer.testing.InMemoryPreferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DataStoreSeriesCatalogTest {
    private val saved = StoredSeries(5L, listOf(KnownBook(1.0, "One"), KnownBook(2.5, "Two and a half")))

    @Test
    fun `a saved list is read back by a new instance and clear forgets it`() = runTest {
        val store = InMemoryPreferencesDataStore()
        DataStoreSeriesCatalog(store).put("s1|saga", saved)

        assertEquals(mapOf("s1|saga" to saved), DataStoreSeriesCatalog(store).lists.first())

        DataStoreSeriesCatalog(store).clear()
        assertEquals(emptyMap(), DataStoreSeriesCatalog(store).lists.first())
    }
}
