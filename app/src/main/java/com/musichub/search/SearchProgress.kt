package com.musichub.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal suspend fun <T> collectSearchSources(
    sources: List<Pair<String, suspend () -> T>>,
    onUpdate: (List<Pair<String, Result<T>>>) -> Unit,
): List<Pair<String, Result<T>>> = coroutineScope {
    val channel = Channel<Pair<Int, Result<T>>>(sources.size)
    val completed = mutableMapOf<Int, Result<T>>()
    sources.forEachIndexed { index, (_, search) ->
        launch {
            val result = try { Result.success(search()) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Result.failure(e) }
            channel.send(index to result)
        }
    }
    repeat(sources.size) {
        val (index, result) = channel.receive()
        completed[index] = result
        onUpdate(sources.indices.mapNotNull { i -> completed[i]?.let { sources[i].first to it } })
    }
    sources.indices.map { sources[it].first to completed.getValue(it) }
}
