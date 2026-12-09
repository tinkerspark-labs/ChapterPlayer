package com.chapterplayer.domain.browse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JellyfinSeriesTagsTest {
    private val saga = "Series: Test Saga"

    @Test
    fun `a name alone is a series without a number`() {
        assertEquals(ParsedSeries("Test Saga", null), jellyfinSeries(listOf("Other", saga)))
    }

    @Test
    fun `the position is kept as written`() {
        assertEquals(ParsedSeries("Test Saga", "3.5"), jellyfinSeries(listOf(saga, "Series Position: 3.5")))
        assertEquals(ParsedSeries("Test Saga", "2"), jellyfinSeries(listOf(saga, "Series Position: 2")))
    }

    @Test
    fun `a box set reads as first to last`() {
        assertEquals(ParsedSeries("Test Saga", "1-3"), jellyfinSeries(listOf(saga, "Series Position: 1", "Series Position End: 3")))
    }

    @Test
    fun `an end that does not count is ignored`() {
        assertEquals(ParsedSeries("Test Saga", null), jellyfinSeries(listOf(saga, "Series Position End: 3")))
        assertEquals(ParsedSeries("Test Saga", "1"), jellyfinSeries(listOf(saga, "Series Position: 1", "Series Position End: 1")))
        assertEquals(ParsedSeries("Test Saga", "2"), jellyfinSeries(listOf(saga, "Series Position: 2", "Series Position End: 1")))
        assertEquals(ParsedSeries("Test Saga", "1"), jellyfinSeries(listOf(saga, "Series Position: 1", "Series Position End: x")))
        assertEquals(ParsedSeries("Test Saga", "1"), jellyfinSeries(listOf(saga, "Series Position: 1", "Series Position End: 40")))
        assertEquals(ParsedSeries("Test Saga", "1.5"), jellyfinSeries(listOf(saga, "Series Position: 1.5", "Series Position End: 3")))
    }

    @Test
    fun `a position that is not a number is dropped`() {
        assertEquals(ParsedSeries("Test Saga", null), jellyfinSeries(listOf(saga, "Series Position: three")))
    }

    @Test
    fun `two different names mean the tags are stale`() {
        assertNull(jellyfinSeries(listOf(saga, "Series: Another Saga", "Series Position: 1")))
    }

    @Test
    fun `the same name twice is fine whatever the case`() {
        assertEquals(ParsedSeries("Test Saga", null), jellyfinSeries(listOf(saga, saga)))
        assertEquals(ParsedSeries("Test Saga", null), jellyfinSeries(listOf(saga, "Series: test saga")))
    }

    @Test
    fun `no name or a blank name is no series`() {
        assertNull(jellyfinSeries(emptyList()))
        assertNull(jellyfinSeries(listOf("Series Position: 1")))
        assertNull(jellyfinSeries(listOf("Series:   ")))
    }

    @Test
    fun `a hash or a comma inside the name stays`() {
        assertEquals(ParsedSeries("Test #1 Saga, Part 2", "4"), jellyfinSeries(listOf("Series:  Test #1 Saga, Part 2 ", "Series Position: 4")))
    }

    @Test
    fun `a very long name is cut`() {
        assertEquals(200, jellyfinSeries(listOf("Series: " + "a".repeat(500)))?.name?.length)
    }
}
