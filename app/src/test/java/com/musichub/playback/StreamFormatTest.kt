package com.musichub.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamFormatTest {
    @Test fun recognizesHlsWithoutMistakingQueriesForPaths() {
        assertTrue(isHlsStream("https://example.org/a/INDEX.M3U8?token=abc"))
        assertFalse(isHlsStream("https://example.org/audio.mp3?name=index.m3u8"))
        assertFalse(isHlsStream("https://example.org/a.mp3"))
        assertFalse(isHlsStream("not a url"))
    }
}
