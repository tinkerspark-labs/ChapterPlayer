package com.chapterplayer.domain.browse

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.model.ServerSource
import kotlin.test.Test
import kotlin.time.measureTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MergeSuggestionsTest {

    private val hour = 3_600_000L

    private fun item(
        id: String,
        server: String,
        title: String,
        author: String = "Some Author",
        durationMs: Long = 10 * hour,
    ) = BrowseItem(
        AudioBook(
            id = id, title = title, author = author, narrator = "", durationMs = durationMs, chapters = emptyList(),
            streamUrl = "", coverUrl = null, source = ServerSource.ABS, serverId = server,
        ),
        null,
        DownloadState.NOT_DOWNLOADED,
    )

    private fun ids(list: List<MergeSuggestion>) = list.map { it.entry.book.id }

    // ---- titles ---------------------------------------------------------------------------------------------------

    @Test
    fun `the same title once the article - edition mark - accents and punctuation are gone is a full match`() {
        assertEquals(1.0, titleSimilarity("The Hobbit (Unabridged)", "hobbit"))
        assertEquals(1.0, titleSimilarity("Les Misérables", "Les Miserables"))
        assertEquals(1.0, titleSimilarity("Project: Hail Mary!", "project hail mary"))
    }

    @Test
    fun `a subtitle or a series prefix still reads as the same book`() {
        assertTrue(titleSimilarity("Harbour Lights Saga", "Harbour Lights Saga: A Harbour Story") >= 0.8)
        assertTrue(titleSimilarity("Harbour Lights Saga", "Harbour Lights Saga: Book 1") >= 0.8)
        // A series prefix with the volume number on one side only.
        assertTrue(titleSimilarity("The Last Lantern", "Harbour Lights Saga 2: The Last Lantern") >= 0.8)
    }

    @Test
    fun `another volume of a series never reads as a likely match`() {
        assertTrue(titleSimilarity("Harbour Lights Saga", "Harbour Lights Saga 2") <= 0.55)
        assertTrue(titleSimilarity("Harbour Lights Saga 2", "Harbour Lights Saga 3") <= 0.55)
        assertTrue(titleSimilarity("Book 1: The Beginning", "Book 2: The Ending") <= 0.55)
        // Both numbered and different: a prefix of the other's words does not excuse it.
        assertTrue(titleSimilarity("Book 1", "Book 2: More Words") <= 0.55)
    }

    @Test
    fun `a year in a title is not a volume number`() {
        assertTrue(titleSimilarity("Name (2019 Edition)", "Name") >= 0.8)
        assertTrue(titleSimilarity("Book of the Year 2020", "Book of the Year") >= 0.7)
    }

    @Test
    fun `a title that only starts like another is not a subtitle of it`() {
        // No colon, dash or bracket: "Dune Messiah" is a different book from "Dune", and "Art" is not in "Heart of Darkness".
        assertTrue(titleSimilarity("Dune", "Dune Messiah") < 0.7)
        assertTrue(titleSimilarity("Art", "Heart of Darkness") < 0.4)
        assertTrue(titleSimilarity("Ring", "Boring Stories: A Collection") < 0.4)
    }

    @Test
    fun `the next book of a series by the same author is possible but not likely`() {
        val current = item("a", "abs1", "Dune", "Frank Herbert", 21 * hour)
        val sequel = item("b", "plex1", "Dune Messiah", "Frank Herbert", 11 * hour)
        val ranked = rankedMergeCandidates(listOf(current, sequel), current, "")
        assertEquals(listOf("b"), ids(ranked))
        assertTrue(ranked[0].possible)
        assertFalse(ranked[0].likely)
    }

    @Test
    fun `a small difference in the words still reads as close and an unrelated title does not`() {
        assertTrue(titleSimilarity("Harry Potter and the Philosopher's Stone", "Harry Potter and the Sorcerer's Stone") >= 0.7)
        assertTrue(titleSimilarity("Project Hail Mary", "Project Hale Mary") >= 0.7)
        assertTrue(titleSimilarity("The Hobbit", "Project Hail Mary") < 0.4)
        assertEquals(0.0, titleSimilarity("", "Anything"))
    }

    // ---- ranking --------------------------------------------------------------------------------------------------

    @Test
    fun `the likeliest books come first - then the others by title`() {
        val current = item("a", "abs1", "Harbour Lights Saga", "Ada Example")
        val all = listOf(
            current,
            item("zebra", "plex1", "Zebra Crossing", "Someone Else", 3 * hour),
            item("volume2", "plex1", "Harbour Lights Saga 2", "Ada Example"),
            item("same", "plex1", "Harbour Lights Saga (Unabridged)", "Ada Example"),
            item("apple", "plex1", "Apple Orchard", "Someone Else", 3 * hour),
            item("onSameServer", "abs1", "Harbour Lights Saga", "Ada Example"),
        )
        val ranked = rankedMergeCandidates(all, current, "")
        // The same title first (likely), then the other volume (possible, never likely), then the rest by title.
        assertEquals(listOf("onSameServer", "same", "volume2", "apple", "zebra"), ids(ranked))
        assertTrue(ranked[0].likely)
        assertTrue(ranked[1].likely)
        assertFalse(ranked[2].likely)
        assertTrue(ranked[2].possible)
        assertFalse(ranked[3].possible)
    }

    @Test
    fun `a typed search still narrows the list and the best match of those comes first`() {
        val current = item("a", "abs1", "Project Hail Mary", "Andy Weir")
        val all = listOf(
            current,
            item("p1", "plex1", "Mary Poppins", "P. Travers", 5 * hour),
            item("p2", "plex1", "Project Hail Mary (Unabridged)", "Andy Weir"),
            item("p3", "plex1", "Hail to the Thief", "Someone", 5 * hour),
        )
        assertEquals(listOf("p2", "p1"), ids(rankedMergeCandidates(all, current, "mary")))
        assertEquals(emptyList(), ids(rankedMergeCandidates(all, current, "nothing like it")))
    }

    @Test
    fun `a merged candidate counts by its best matching copy`() {
        val current = item("a", "abs1", "Project Hail Mary", "Andy Weir")
        val first = item("x", "plex1", "Something Else Entirely", "Andy Weir", 2 * hour)
        val second = item("y", "jf1", "Project Hail Mary", "Andy Weir")
        val mergedOther = first.copy(sources = listOf(first, second))
        val ranked = rankedMergeCandidates(listOf(current, mergedOther, item("z", "plex2", "Another", "Zed", hour)), current, "")
        assertEquals(listOf("x", "z"), ids(ranked))
        assertTrue(ranked[0].likely)
        // The row shows the first copy's title, so the note says which copy matched.
        assertEquals("Likely the same book · matches \"Project Hail Mary\" · same author · similar length", ranked[0].note)
    }

    @Test
    fun `the same author at the same length is worth a look even when the titles differ - but is not called likely`() {
        val current = item("a", "abs1", "HP 1", "J. K. Rowling", 8 * hour)
        val other = item("b", "plex1", "The Boy Who Lived", "J. K. Rowling", 8 * hour + 10 * 60_000L)
        val unrelated = item("c", "plex1", "Another Story", "Someone Else", 8 * hour)
        val ranked = rankedMergeCandidates(listOf(current, unrelated, other), current, "")
        assertEquals(listOf("b", "c"), ids(ranked))
        assertTrue(ranked[0].possible)
        assertFalse(ranked[0].likely)
        assertNull(ranked[0].note)
    }

    @Test
    fun `a different author lowers the score and the note says why a book is likely`() {
        val current = item("a", "abs1", "Project Hail Mary", "Andy Weir", 10 * hour)
        val sameAuthorAndLength = item("b", "plex1", "Project Hail Mary", "Weir, Andy", 10 * hour + 60_000L)
        val sameAuthorOtherLength = item("c", "plex1", "Project Hail Mary", "Andy Weir", 6 * hour)
        val otherAuthor = item("d", "plex1", "Project Hail Mary", "Somebody Else", 6 * hour)
        val ranked = rankedMergeCandidates(listOf(current, otherAuthor, sameAuthorOtherLength, sameAuthorAndLength), current, "")
        assertEquals(listOf("b", "c", "d"), ids(ranked))
        assertEquals("Likely the same book · same author · similar length", ranked[0].note)
        assertEquals("Likely the same book · same author", ranked[1].note)
        // The same title by another author is still likely, but says nothing about the author.
        assertEquals("Likely the same book", ranked[2].note)
        assertTrue(ranked[0].score > ranked[1].score && ranked[1].score > ranked[2].score)
    }

    @Test
    fun `a library of five thousand books is ranked quickly`() {
        val current = item("a", "abs1", "The Way of Kings: Book One of the Stormlight Archive", "Brandon Sanderson")
        val words = listOf("storm", "light", "crown", "ash", "river", "night", "glass", "iron", "silver", "winter", "garden", "ocean")
        val all = List(5_000) { i ->
            item("b$i", "plex1", "${words[i % 12]} ${words[(i / 12) % 12]} ${words[(i / 144) % 12]} $i", "Author ${i % 300}", (3 + i % 20) * hour)
        } + current
        var ranked = emptyList<MergeSuggestion>()
        val took = measureTime { ranked = rankedMergeCandidates(all, current, "") }
        assertEquals(5_000, ranked.size)
        // Generous: it ran in well under a second when written; this only catches an accidental quadratic step.
        assertTrue(took.inWholeMilliseconds < 5_000, "took $took")
        println("ranked 5000 books in $took")
    }

    @Test
    fun `a duplicate on the same server is offered`() {
        val current = item("a", "abs1", "Anything")
        assertEquals(listOf("b"), ids(rankedMergeCandidates(listOf(current, item("b", "abs1", "Anything")), current, "")))
    }
}
