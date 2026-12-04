package com.musichub.search

import com.musichub.data.model.Source
import com.musichub.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchRequestTest {
    @Test fun trackTitleOpensTrackSearchWithArtists() {
        val track = Track(Source.YANDEX, "123:1", "MONTAGEM ZETORIA XST", "XST, DJ K3YVE, ZxK")
        val request = SearchRequest.forTrack(track)
        assertEquals(SearchCategory.TRACKS, request.category)
        assertEquals("MONTAGEM ZETORIA XST XST, DJ K3YVE, ZxK", request.query)
    }

    @Test fun artistSelectionOpensArtistSearch() {
        val request = SearchRequest.forArtist("XST")
        assertEquals(SearchCategory.ARTISTS, request.category)
        assertEquals("XST", request.query)
    }
}
