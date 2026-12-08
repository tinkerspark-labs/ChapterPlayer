package com.chapterplayer.domain.browse

import kotlin.test.Test
import kotlin.test.assertEquals

class AudibleLinkTest {
    @Test
    fun `title and author become one encoded search`() {
        assertEquals(
            "https://www.audible.com/search?keywords=Life+the+Universe+%26+Everything+Douglas+Adams",
            audibleSearchUrl("Life the Universe & Everything", "Douglas Adams")
        )
    }

    @Test
    fun `the chosen store sets the address`() {
        assertEquals("https://www.audible.co.uk/search?keywords=Dune", audibleSearchUrl("Dune", null, AudibleStore.UK))
        assertEquals(AudibleStore.UK, AudibleStore.fromCode("UK"))
        assertEquals(AudibleStore.US, AudibleStore.fromCode("nowhere"))
        assertEquals(AudibleStore.US, AudibleStore.fromCode(null))
    }

    @Test
    fun `a phone's region picks its store`() {
        assertEquals(AudibleStore.UK, AudibleStore.forRegion("GB"))
        assertEquals(AudibleStore.DE, AudibleStore.forRegion("at"))
        assertEquals(AudibleStore.US, AudibleStore.forRegion("BR"))
        assertEquals(AudibleStore.US, AudibleStore.forRegion(null))
    }

    @Test
    fun `no author and non ASCII letters are encoded as UTF-8`() {
        assertEquals("https://www.audible.com/search?keywords=Caf%C3%A9", audibleSearchUrl("Café", null))
    }
}
