package com.chapterplayer.data.merge

import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.testing.FakeBookRepository
import com.chapterplayer.testing.FakeDownloadStates
import com.chapterplayer.testing.testBook
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The merged list gives each book the time its download finished, for the Date downloaded sort. */
class DownloadedAtTest {

    @Test
    fun `a book carries when its download finished and the others carry none`() = runTest {
        val repo = FakeBookRepository(listOf(testBook("a"), testBook("b")))
        val states = FakeDownloadStates(mapOf("a" to DownloadState.DOWNLOADED))
        states.downloadedAt.value = mapOf("a" to 700L)

        val items = mergedBrowseItems(repo, states).first()

        assertEquals(700L, items.first { it.book.id == "a" }.downloadedAt)
        assertEquals(0L, items.first { it.book.id == "b" }.downloadedAt)
    }

    @Test
    fun `a later download shows in the next list`() = runTest {
        val repo = FakeBookRepository(listOf(testBook("a"), testBook("b")))
        val states = FakeDownloadStates(mapOf("a" to DownloadState.DOWNLOADED))
        states.downloadedAt.value = mapOf("a" to 700L)
        states.states.value = mapOf("a" to DownloadState.DOWNLOADED, "b" to DownloadState.DOWNLOADED)
        states.downloadedAt.value = mapOf("a" to 700L, "b" to 900L)

        assertEquals(900L, mergedBrowseItems(repo, states).first().first { it.book.id == "b" }.downloadedAt)
    }
}
