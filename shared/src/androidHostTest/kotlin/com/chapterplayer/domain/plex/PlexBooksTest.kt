package com.chapterplayer.domain.plex

import com.chapterplayer.data.remote.abs.fixture
import com.chapterplayer.data.remote.plex.PlexParsers
import com.chapterplayer.data.remote.plex.dto.PlexMetadataDto
import kotlin.test.Test
import kotlin.test.assertEquals

class PlexBooksTest {

    private fun albums() = PlexParsers.libraryItems(fixture("plex/library-albums.json")).mediaContainer.metadata.orEmpty()

    @Test
    fun `an album from the fixture becomes a book with its author and cover`() {
        val book = plexAlbumToBook(albums()[2], "http://plex.test:32400/", "srv", "4")

        assertEquals("plex_1019", book.id)
        assertEquals("Fixture title 10", book.title)
        assertEquals("Fixture parentTitle 2", book.author)
        assertEquals("http://plex.test:32400/library/metadata/1019/thumb/1700000000", book.coverUrl)
        assertEquals("http://plex.test:32400/library/metadata/1019/children", book.streamUrl)
    }

    @Test
    fun `a blank title or author reads as unknown`() {
        val book = plexAlbumToBook(PlexMetadataDto(ratingKey = "1", title = " ", author = ""), "http://p", "srv", "4")

        assertEquals("Unknown Title", book.title)
        assertEquals("Unknown Author", book.author)
    }

    @Test
    fun `a blank title falls back to the sort title and only then to unknown`() {
        val sorted = PlexMetadataDto(ratingKey = "1", title = "", titleSort = " Synthetic Sort Title ", author = "Synthetic Author")
        assertEquals("Synthetic Sort Title", plexAlbumToBook(sorted, "http://p", "srv", "4").title)
        // A real title always wins over the sort title.
        val both = PlexMetadataDto(ratingKey = "1", title = "Real Title", titleSort = "Sort Title")
        assertEquals("Real Title", plexAlbumToBook(both, "http://p", "srv", "4").title)
        // Both blank, or the sort title missing: unknown, as before.
        assertEquals("Unknown Title", plexAlbumTitle(PlexMetadataDto(ratingKey = "1", title = " ", titleSort = " ")))
        assertEquals("Unknown Title", plexAlbumTitle(PlexMetadataDto(ratingKey = "1", title = "")))
    }

    @Test
    fun `an artist or track with an empty title reads its sort title too`() {
        assertEquals("Synthetic Artist", plexTitleOrSort(PlexMetadataDto(ratingKey = "1", title = "", titleSort = "Synthetic Artist")))
        assertEquals("", plexTitleOrSort(PlexMetadataDto(ratingKey = "1", title = " ")))
        val track = PlexMetadataDto(ratingKey = "2", type = "track", title = "", titleSort = "Synthetic Track Name", media = null)
        val content = plexBookContent(listOf(track), emptyMap())
        assertEquals("Synthetic Track Name", content.tracks.single().title)
    }

    @Test
    fun `an album the server sent with an empty title and a sort title is read from the JSON`() {
        val json = """{"MediaContainer":{"size":1,"Metadata":[{"ratingKey":"9001","type":"album","title":"","titleSort":"Synthetic Book Of Tests","parentTitle":"Synthetic Author","year":2024,"addedAt":1700000000}]}}"""
        val album = PlexParsers.libraryItems(json).mediaContainer.metadata.orEmpty().single()
        assertEquals("Synthetic Book Of Tests", plexAlbumToBook(album, "http://p", "srv", "4").title)
    }

    @Test
    fun `entry kinds`() {
        assertEquals(PlexEntryKind.ALBUM, plexEntryKind(PlexMetadataDto(ratingKey = "1", type = "album")))
        assertEquals(PlexEntryKind.ALBUM, plexEntryKind(PlexMetadataDto(ratingKey = "1")))
        assertEquals(PlexEntryKind.ARTIST, plexEntryKind(PlexMetadataDto(ratingKey = "1", type = "artist")))
        assertEquals(PlexEntryKind.OTHER, plexEntryKind(PlexMetadataDto(ratingKey = "1", type = "track")))
    }

    @Test
    fun `addresses join the base and the path with one slash`() {
        assertEquals("http://p:1/a/b", plexUrl("http://p:1/", "/a/b"))
        assertEquals("http://p:1/a/b", plexUrl("http://p:1", "a/b"))
    }

    @Test
    fun `the rating key is the id without the prefix`() {
        assertEquals("1019", plexRatingKey("plex_1019"))
    }

    @Test
    fun `an album's year is the book's release year and a missing or negative one is unknown`() {
        fun year(value: Int?) = plexAlbumToBook(PlexMetadataDto(ratingKey = "1", title = "T", year = value), "http://p", "srv", "4").publishedYear
        assertEquals(2019, year(2019))
        assertEquals(0, year(null))
        assertEquals(0, year(-5))
    }
}
