package com.musichub.playback

import com.musichub.data.model.Source
import com.musichub.data.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class RadioRefillTest {
    private fun track(id: String) = Track(Source.YANDEX, "$id:1", id, "artist")

    @Test fun `played tracks outside recent history can be suggested again`() {
        val result = uniqueRadioTracks(listOf(track("old"), track("next"), track("recent"), track("old")),
            queued = listOf(track("next").key), recent = listOf(track("recent").key))
        assertEquals(listOf("old"), result.map { it.title })
    }

    @Test fun `retry duplicate batch with updated cursor and return its batch id`() = runBlocking {
        val cursors = mutableListOf<String?>()
        val result = fetchRadioCandidates("first", { listOf(track("seen").key) }, { emptyList() }, { true },
            fetch = { cursor ->
                cursors += cursor
                if (cursors.size == 1) RadioBatch(listOf(track("seen")), "batch1")
                else RadioBatch(listOf(track("new")), "batch2")
            }, wait = {})
        assertEquals(listOf<String?>("first", "seen"), cursors)
        assertEquals(listOf("new"), result.tracks.map { it.title })
        assertEquals("batch2", result.batchId)
    }

    @Test fun `stale session cannot return tracks after a delayed request`() = runBlocking {
        var current = true
        val result = fetchRadioCandidates(null, { emptyList() }, { emptyList() }, { current },
            fetch = { current = false; RadioBatch(listOf(track("new")), "batch") }, wait = {})
        assertTrue(result.tracks.isEmpty())
    }

    @Test fun `temporary failure is retried and recovery returns tracks`() = runBlocking {
        var calls = 0
        val result = fetchRadioCandidates(null, { emptyList() }, { emptyList() }, { true },
            fetch = { if (++calls == 1) error("network") else RadioBatch(listOf(track("new"))) }, wait = {})
        assertEquals(2, calls)
        assertEquals("new", result.tracks.single().title)
    }

    @Test fun `empty results have a bounded number of retries`() = runBlocking {
        var calls = 0
        val result = fetchRadioCandidates(null, { emptyList() }, { emptyList() }, { true },
            fetch = { calls++; RadioBatch(emptyList()) }, wait = {})
        assertEquals(3, calls)
        assertTrue(result.tracks.isEmpty())
    }

    @Test fun `last retry can repeat an older track but not upcoming or very recent ones`() = runBlocking {
        val history = (1..25).map { track(it.toString()).key }
        var calls = 0
        val result = fetchRadioCandidates(null, { listOf(track("2").key) }, { history }, { true },
            fetch = { calls++; RadioBatch(listOf(track("1"), track("2"), track("25"))) }, wait = {})
        assertEquals(3, calls)
        assertEquals(listOf("1"), result.tracks.map { it.title })
    }
}
