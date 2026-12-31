package com.chapterplayer.data.series

import com.chapterplayer.data.merge.BookMergeRepository
import com.chapterplayer.domain.browse.MergeOverrides
import com.chapterplayer.domain.browse.SeriesFix
import com.chapterplayer.domain.browse.SeriesNotMatchedException
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SeriesCorrectorTest {
    private val fixes = InMemorySeriesFixes()
    private val writes = mutableListOf<Triple<String, List<String>, SeriesFix>>()
    private var failure: Exception? = null
    private var refuse: String? = null
    private val merged = mutableListOf<List<Collection<String>>>()

    private val merges = object : BookMergeRepository {
        override val overrides = emptyFlow<MergeOverrides>()
        override suspend fun split(bookId: String, otherIds: Collection<String>) = Unit
        override suspend fun merge(bookId: String, otherId: String, group: Collection<String>, otherGroup: Collection<String>) {
            merged += listOf(listOf(bookId), listOf(otherId), group, otherGroup)
        }
        override suspend fun forgetBooks(bookIds: Collection<String>) = Unit
    }

    private fun corrector() = SeriesCorrector(
        fixes,
        object : SeriesServers {
            override suspend fun syncedName(bookId: String) = if (bookId.startsWith("abs")) "Old name" else null
            override suspend fun write(bookId: String, replaced: List<String>, fix: SeriesFix): Boolean {
                failure?.let { throw it }
                check(bookId != refuse)
                if (!bookId.startsWith("abs")) return false
                writes += Triple(bookId, replaced, fix)
                return true
            }
        },
        merges,
    )

    @Test
    fun `every copy moves and only audiobookshelf is written`() = runTest {
        val message = corrector().save(listOf("abs_1", "jf_1"), " Harbour ", " 3 ")
        assertEquals(mapOf("abs_1" to SeriesFix("Harbour", "3"), "jf_1" to SeriesFix("Harbour", "3")), fixes.all.first())
        assertEquals(listOf(Triple("abs_1", listOf("Old name"), SeriesFix("Harbour", "3"))), writes)
        assertEquals("Saved to Audiobookshelf.", message)
    }

    @Test
    fun `a second rename also replaces the name of the first`() = runTest {
        corrector().save(listOf("abs_1"), "Harbour", "3")
        corrector().save(listOf("abs_1"), "Harbour Two", "")
        assertEquals(Triple("abs_1", listOf("Harbour", "Old name"), SeriesFix("Harbour Two", null)), writes.last())
    }

    @Test
    fun `a failed or impossible write still keeps the change and says so`() = runTest {
        failure = IllegalStateException("offline")
        assertTrue(corrector().save(listOf("abs_1"), "Harbour", "3").startsWith("Saved in the app only"))
        assertEquals(SeriesFix("Harbour", "3"), fixes.all.first()["abs_1"])
        failure = null
        assertEquals("Saved in the app. No Audiobookshelf copy to update.", corrector().save(listOf("jf_1"), "Harbour", "3"))
    }

    @Test
    fun `using the server's removes the correction of every copy`() = runTest {
        corrector().save(listOf("abs_1", "jf_1"), "Harbour", "3")
        corrector().reset(listOf("abs_1", "jf_1"))
        assertEquals(emptyMap(), fixes.all.first())
    }

    @Test
    fun `a series the server does not list is named to the person`() = runTest {
        failure = SeriesNotMatchedException(listOf("Harbour", "Picks"))
        assertEquals(
            "Saved in the app only: Audiobookshelf lists this book under Harbour; Picks. Save again with one of those names.",
            corrector().save(listOf("abs_1"), "Harbour, Picks", "3"),
        )
    }

    @Test
    fun `one copy written and one refused says both`() = runTest {
        refuse = "abs_2"
        assertTrue(corrector().save(listOf("abs_1", "abs_2"), "Harbour", "3").startsWith("Saved to Audiobookshelf, but not for every copy"))
    }

    @Test
    fun `merging a duplicate joins the two and writes only this book`() = runTest {
        val message = corrector().merge(listOf("abs_1", "jf_1"), listOf("abs_2"), "Harbour", "3")
        assertEquals(listOf(listOf("abs_1"), listOf("abs_2"), listOf("abs_1", "jf_1"), listOf("abs_2")), merged.single())
        assertEquals(listOf("abs_1"), writes.map { it.first })
        assertEquals("Merged. Saved to Audiobookshelf.", message)
    }
}
