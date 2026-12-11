package com.musichub.search

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchProgressTest {
    @Test fun `one failing service does not hide another service`() = runBlocking {
        val result = collectSearchSources<String>(listOf("error" to { error("offline") }, "vk" to { "track" })) { }
        assertTrue(result[0].second.isFailure)
        assertEquals("track", result[1].second.getOrThrow())
    }
    @Test fun `fast source is visible before a slow source finishes`() = runBlocking {
        val slow = CompletableDeferred<List<String>>()
        val first = CompletableDeferred<List<Pair<String, Result<List<String>>>>>()
        val task = async {
            collectSearchSources(listOf("slow" to { slow.await() }, "fast" to { listOf("vk") })) {
                if (!first.isCompleted) first.complete(it)
            }
        }
        assertEquals("vk", withTimeout(2000) { first.await() }.single().second.getOrThrow().single())
        slow.complete(listOf("other"))
        assertEquals(listOf("slow", "fast"), task.await().map { it.first })
    }
}
