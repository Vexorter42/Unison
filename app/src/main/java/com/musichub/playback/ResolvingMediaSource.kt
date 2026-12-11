package com.musichub.playback

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.IOException
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal fun isHlsStream(url: String): Boolean = runCatching {
    URI(url).path?.endsWith(".m3u8", ignoreCase = true) == true
}.getOrDefault(false)

/** Resolves VK URLs on a worker before Media3 decides between HLS and progressive media. */
@OptIn(UnstableApi::class)
internal class ResolvingMediaSourceFactory(
    private val delegate: MediaSource.Factory,
    private val resolve: (Uri) -> Uri,
    private val isDownloaded: (MediaItem) -> Boolean,
) : MediaSource.Factory {
    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration?.uri
        return if (uri?.scheme == StreamResolver.SCHEME && uri.authority == "vk" && !isDownloaded(mediaItem)) {
            ResolvingMediaSource(mediaItem, delegate, resolve)
        } else delegate.createMediaSource(mediaItem)
    }

    override fun getSupportedTypes(): IntArray = delegate.supportedTypes
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = apply {
        delegate.setDrmSessionManagerProvider(provider)
    }
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = apply {
        delegate.setLoadErrorHandlingPolicy(policy)
    }
}

@OptIn(UnstableApi::class)
private class ResolvingMediaSource(
    private val item: MediaItem,
    private val factory: MediaSource.Factory,
    private val resolve: (Uri) -> Uri,
) : CompositeMediaSource<Int>() {
    private var child: MediaSource? = null
    private var task: Future<*>? = null
    private var generation = 0
    private var error: IOException? = null

    override fun getMediaItem(): MediaItem = item

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        val handler = Handler(checkNotNull(Looper.myLooper()))
        val requestGeneration = ++generation
        error = null
        task = executor.submit {
            val result = runCatching { resolve(checkNotNull(item.localConfiguration).uri) }
            handler.post {
                if (requestGeneration != generation) return@post
                result.onSuccess { uri ->
                    val resolved = item.buildUpon().setUri(uri)
                        .setMimeType(if (isHlsStream(uri.toString())) MimeTypes.APPLICATION_M3U8 else null)
                        .build()
                    try {
                        val source = factory.createMediaSource(resolved)
                        child = source
                        prepareChildSource(0, source)
                    } catch (e: Exception) {
                        error = IOException("Не удалось подготовить поток ВК", e)
                    }
                }.onFailure { error = if (it is IOException) it else IOException("Не удалось загрузить поток ВК", it) }
            }
        }
    }

    override fun maybeThrowSourceInfoRefreshError() {
        error?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }

    override fun onChildSourceInfoRefreshed(id: Int, mediaSource: MediaSource, timeline: Timeline) = refreshSourceInfo(timeline)
    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        checkNotNull(child).createPeriod(id, allocator, startPositionUs)
    override fun releasePeriod(mediaPeriod: MediaPeriod) = checkNotNull(child).releasePeriod(mediaPeriod)
    override fun releaseSourceInternal() {
        generation++
        task?.cancel(true)
        task = null
        super.releaseSourceInternal()
        child = null
        error = null
    }

    private companion object {
        val executor = Executors.newCachedThreadPool { runnable -> Thread(runnable, "vk-stream-resolver").apply { isDaemon = true } }
    }
}
