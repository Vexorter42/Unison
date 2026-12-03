package com.musichub.playback

import com.musichub.data.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicLong

internal class RadioSession {
    private val generation = AtomicLong()
    fun next(): Long = generation.incrementAndGet()
    fun current(): Long = generation.get()
    fun isCurrent(token: Long): Boolean = token == generation.get()
}

internal fun uniqueRadioTracks(fresh: List<Track>, queued: Collection<String>, recent: Collection<String>): List<Track> {
    val known = HashSet<String>(queued.size + recent.size + fresh.size).apply { addAll(queued); addAll(recent) }
    return fresh.filter { known.add(it.key) }
}

internal data class RadioBatch(val tracks: List<Track>, val batchId: String? = null)

internal suspend fun fetchRadioCandidates(
    initialCursor: String?,
    queued: () -> Collection<String>,
    recent: () -> Collection<String>,
    isCurrent: () -> Boolean,
    fetch: suspend (String?) -> RadioBatch,
    wait: suspend (Int) -> Unit = { attempt -> delay(attempt * 1500L) },
): RadioBatch {
    var cursor = initialCursor
    var failure: Exception? = null
    repeat(3) { attempt ->
        if (!isCurrent()) return RadioBatch(emptyList())
        try {
            val batch = fetch(cursor)
            if (!isCurrent()) return RadioBatch(emptyList())
            // Если сервис возвращает только уже слышанное, на последней попытке
            // разрешаем более старые повторы, сохраняя защиту ближайших 20 треков.
            val recentToSkip = if (attempt == 2) recent().toList().takeLast(20) else recent()
            val tracks = uniqueRadioTracks(batch.tracks, queued(), recentToSkip)
            if (tracks.isNotEmpty()) return batch.copy(tracks = tracks)
            cursor = batch.tracks.lastOrNull { it.yandexId != null }?.yandexId ?: cursor
            failure = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        }
        if (attempt < 2 && isCurrent()) wait(attempt + 1)
    }
    if (isCurrent()) failure?.let { throw it }
    return RadioBatch(emptyList())
}
