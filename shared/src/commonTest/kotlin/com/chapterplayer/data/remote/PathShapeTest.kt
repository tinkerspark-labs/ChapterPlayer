package com.chapterplayer.data.remote

import kotlin.test.Test
import kotlin.test.assertEquals

class PathShapeTest {
    @Test
    fun `plain words stay and ids and numbers become a placeholder`() {
        assertEquals("/api/items/{x}/play", pathShape("/api/items/li_abc123def456/play"))
        assertEquals("/library/metadata/{x}", pathShape("/library/metadata/48213"))
        assertEquals("/Items/{x}/PlaybackInfo", pathShape("/Items/0a1b2c3d4e5f60718293a4b5c6d7e8f9/PlaybackInfo"))
    }

    @Test
    fun `a long word or a title is never kept`() {
        assertEquals("/api/{x}", pathShape("/api/AVeryLongSegmentNameHere"))
        assertEquals("/{x}", pathShape("/My%20Book"))
        assertEquals("/", pathShape(""))
    }
}
