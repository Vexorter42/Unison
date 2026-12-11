package com.musichub.playback

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import com.musichub.AppGraph
import com.musichub.data.db.DownloadedTrack
import com.musichub.data.db.PlayEvent
import com.musichub.data.model.Source
import com.musichub.data.model.Track
import com.musichub.data.WaveSource
import com.musichub.search.TrackMatcher
import com.musichub.util.hiResCover
import com.musichub.yandex.YandexApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** Прогресс пачки загрузок: сколько всего, сколько готово и как идёт текущий трек. */
data class DownloadBatch(
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    val currentTitle: String? = null,
    val currentProgress: Float = 0f,
) {
    val finished: Int get() = done + failed
    val active: Boolean get() = finished < total
    val progress: Float get() = if (total == 0) 0f else ((finished + currentProgress) / total).coerceIn(0f, 1f)
}

data class PlayerState(
    val track: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val error: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val hasNext: Boolean = false,
    val waveMode: Boolean = false,
    val waveSource: WaveSource? = null,
    /** «Моя волна», «Радио: …» или null, если играет обычная очередь. */
    val radioTitle: String? = null,
    val viaFallback: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val sleepAtMs: Long? = null,
    val sleepEndOfTrack: Boolean = false,
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
)

/**
 * Сердце приложения: ExoPlayer + кеш + Моя волна + статистика + таймер сна + плавные переходы.
 * Живёт всё время, пока живёт процесс; сервис уведомлений только оборачивает [player].
 */
@OptIn(UnstableApi::class)
class PlaybackEngine(context: Context, private val graph: AppGraph) {

    private val appContext: Context = context.applicationContext
    private val lastPlayback = appContext.getSharedPreferences("last_playback", Context.MODE_PRIVATE)

    private val scope = graph.scope
    val resolver = StreamResolver(graph)

    // ---------- Кеш: авто (LRU, то что слушали) + загрузки (не вытесняются) ----------

    private val dbProvider = StandaloneDatabaseProvider(context)
    private val autoCache = SimpleCache(
        File(context.cacheDir, "media_auto"),
        // Лимит читается из настроек на лету — менять размер можно без перезапуска
        DynamicLruEvictor { graph.settings.current.autoCacheMb * 1024L * 1024L },
        dbProvider,
    )
    private val downloadCache = SimpleCache(File(context.filesDir, "media_downloads"), NoOpCacheEvictor(), dbProvider)

    private val keyFactory = CacheKeyFactory { spec ->
        if (spec.uri.scheme == StreamResolver.SCHEME) StreamResolver.cacheKey(spec.uri) else spec.key ?: spec.uri.toString()
    }
    private val network = ResolvingDataSource.Factory(OkHttpDataSource.Factory(graph.router.callFactory)) { spec ->
        if (spec.uri.scheme == StreamResolver.SCHEME) spec.withUri(resolver.resolve(spec.uri)) else spec
    }
    private val autoCacheFactory = CacheDataSource.Factory()
        .setCache(autoCache)
        .setCacheKeyFactory(keyFactory)
        .setUpstreamDataSourceFactory(network)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    // Сначала смотрим в загрузки (только чтение), потом в авто-кеш, потом в сеть
    private val playbackFactory = CacheDataSource.Factory()
        .setCache(downloadCache)
        .setCacheKeyFactory(keyFactory)
        .setUpstreamDataSourceFactory(autoCacheFactory)
        .setCacheWriteDataSinkFactory(null)
    private val downloadFactory = CacheDataSource.Factory()
        .setCache(downloadCache)
        .setCacheKeyFactory(keyFactory)
        .setUpstreamDataSourceFactory(network)

    /** Сила басов для сферы Моей волны: копия звука до громкости, сам звук не меняется. */
    val bassMeter = BassMeter()

    private val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context)
                .setAudioProcessorChain(DefaultAudioSink.DefaultAudioProcessorChain(TeeAudioProcessor(bassMeter)))
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
    }

    private fun mediaSourceFactory(): ResolvingMediaSourceFactory = ResolvingMediaSourceFactory(
        DefaultMediaSourceFactory(
            SchemeRoutingDataSource.Factory(playbackFactory, DefaultDataSource.Factory(appContext), network),
            DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true),
        ),
        resolver::resolve,
        { item -> downloadCache.isCached(item.mediaId, 0, 1) },
    )

    val player: ExoPlayer = ExoPlayer.Builder(context, renderers)
        .setMediaSourceFactory(mediaSourceFactory())
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()
        // Предзагрузка следующего трека: пока играет текущий, следующий уже резолвится и кешируется,
        // поэтому переключение — без паузы (работает и в Моей волне)
        .apply { preloadConfiguration = ExoPlayer.PreloadConfiguration(30_000_000L) }

    // ---------- Состояние для UI ----------

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()
    val currentKey: StateFlow<String?> = state.map { it.track?.key }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _downloading = MutableStateFlow<Map<String, Float>>(emptyMap())
    val downloading: StateFlow<Map<String, Float>> = _downloading.asStateFlow()

    /** Общий прогресс текущей пачки загрузок (null — ничего не качается). */
    private val _downloadBatch = MutableStateFlow<DownloadBatch?>(null)
    val downloadBatch: StateFlow<DownloadBatch?> = _downloadBatch.asStateFlow()
    private val pendingDownloads = ArrayDeque<Track>()
    private var downloadWorker: Job? = null
    @Volatile private var currentWriter: CacheWriter? = null
    @Volatile private var cancelRequested = false
    private var removingOfflinePlaylist = false
    val downloadedKeys: StateFlow<Set<String>> = graph.db.downloads().observeAll()
        .map { list -> list.map { it.trackKey }.toSet() }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    // ---------- Моя волна ----------

    private var waveMode = false
    private val radioSession = RadioSession()
    private var radioProvider: WaveSource? = null
    private var waveSource: WaveSource? = null
    /** Станция Яндекса текущего радио (null — радио из похожих на YouTube) и его название. */
    private var radioStation: String? = null
    private var radioTitle: String? = null
    private var waveBatchId: String? = null
    private var waveLoadingToken: Long? = null
    private var waveWaiting = false
    private val waveBatches = mutableMapOf<String, String?>()
    private var waveCounter = 0
    private val recentKeys = ArrayDeque<String>()

    // ---------- Текущее прослушивание (статистика и отзывы волне) ----------

    private var cur: Track? = null
    private var curEventId = 0L
    private var curStartedAt = 0L
    private var curPlayedMs = 0L
    private var curFromWave = false
    /** Станция Яндекса, на которой начался текущий трек (для отзывов «дослушал / пропустил»). */
    private var curStation: String? = null
    private var curBatchId: String? = null
    private var lastStatsFlush = 0L
    private var consecutiveErrors = 0
    private var queueCache: List<Track> = emptyList()
    private var playbackError: String? = null
    private var restoringPlayback = false
    private val snapshotRevision = AtomicLong()
    private val snapshotWriteLock = Mutex()
    private var fadePlayer: ExoPlayer? = null
    private var fadeNextId: String? = null
    private var fadeFailedId: String? = null
    private var fadeStarted = false
    private var fadeStartRemaining = 0L

    private var sleepAt: Long? = null
    private var sleepEndOfTrack = false

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val incoming = fadePlayer
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && fadeStarted && incoming != null && incoming.playbackState != Player.STATE_ENDED && mediaItem?.mediaId == fadeNextId) {
                val position = incoming.currentPosition.coerceAtLeast(0)
                cancelCrossfade()
                player.seekTo(position)
            } else cancelCrossfade()
            fadeFailedId = null
            playbackError = null
            if (!restoringPlayback) finishCurrent()
            mediaItem?.track?.let { track -> lastPlayback.edit().putString("track", track.toJson()).apply() }
            if (!restoringPlayback) {
                waveWaiting = false
                beginCurrent(mediaItem?.track)
                maybeRefillWave()
            }
            publish()
            savePlayback()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (fadePlayer != null && player.nextMediaItemIndex.let { it == C.INDEX_UNSET || player.getMediaItemAt(it).mediaId != fadeNextId }) cancelCrossfade()
            queueCache = List(player.mediaItemCount) { player.getMediaItemAt(it).track }.filterNotNull()
            publish()
            savePlayback()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) consecutiveErrors = 0 else flushStats()
            if (isPlaying) {
                if (cur == null) beginCurrent(player.currentMediaItem?.track)
                maybeRefillWave()
            }
            if (!isPlaying) fadePlayer?.pause()
            publish()
            if (!isPlaying) savePlayback()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) { cancelCrossfade(); fadeFailedId = null }
            savePlayback()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                finishCurrent()
                if (waveMode && player.playWhenReady) {
                    waveWaiting = true
                    maybeRefillWave()
                }
                maybeAutoContinue()
            }
            publish()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) waveWaiting = false
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && sleepEndOfTrack) {
                sleepEndOfTrack = false
                player.pauseAtEndOfMediaItems = false
            }
            publish()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { publish(); savePlayback() }
        override fun onRepeatModeChanged(repeatMode: Int) { publish(); savePlayback() }

        override fun onPlayerError(error: PlaybackException) {
            cancelCrossfade()
            val reason = generateSequence<Throwable>(error) { it.cause }.joinToString(" ") { "${it.javaClass.simpleName} ${it.message.orEmpty()}" }
            playbackError = playbackProblem(reason)
            _messages.tryEmit("Не удалось воспроизвести «${player.currentMediaItem?.track?.title}»: ${playbackError}")
            // Пропускаем битый трек, но не бесконечно (например, без интернета)
            if (++consecutiveErrors < 5 && player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
                player.prepare()
                player.play()
            } else publish()
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) = graph.equalizer.attach(audioSessionId)
    }

    init {
        player.addListener(listener)
        restoringPlayback = true
        val saved = lastPlayback.getString("snapshot", null)?.let {
            runCatching { snapshotJson.decodeFromString(PlaybackSnapshot.serializer(), it) }.getOrNull()
        }
        if (saved != null && saved.tracks.isNotEmpty()) {
            waveMode = saved.waveMode && saved.provider != null
            radioProvider = saved.provider
            waveSource = saved.waveSource
            radioStation = saved.station
            radioTitle = saved.title
            waveBatchId = saved.batchId
            player.shuffleModeEnabled = saved.shuffle
            player.repeatMode = saved.repeatMode.coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
            player.setMediaItems(saved.tracks.map(::toMediaItem), saved.index.coerceIn(saved.tracks.indices), saved.positionMs.coerceAtLeast(0))
        } else lastPlayback.getString("track", null)?.let { savedTrack ->
            runCatching { Track.fromJson(savedTrack) }.getOrNull()?.let { player.setMediaItem(toMediaItem(it)) }
        }
        restoringPlayback = false
        publish()
        graph.equalizer.attach(player.audioSessionId)
        scope.launch { tickLoop() }
        scope.launch { resolver.fallbackKeys.collect { publish() } }
    }

    /** Показать сообщение внизу экрана. */
    fun notify(message: String) {
        _messages.tryEmit(message)
    }

    private val MediaItem.track: Track? get() = localConfiguration?.tag as? Track

    private fun toMediaItem(t: Track): MediaItem = MediaItem.Builder()
        .setMediaId(t.key)
        // SoundCloud отдаёт HLS — плееру надо знать это заранее, по адресу mh://sc/… не понять
        .apply { if (t.source == Source.SOUNDCLOUD) setMimeType(MimeTypes.APPLICATION_M3U8) }
        .setUri(StreamResolver.uriFor(t))
        .setTag(t)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artists)
                .setAlbumTitle(t.album)
                .setArtworkUri(hiResCover(t.coverUrl)?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .build(),
        )
        .build()

    private fun queueKeys(): Set<String> = queueCache.mapTo(HashSet()) { it.key }

    private fun savePlayback() {
        if (restoringPlayback || player.mediaItemCount == 0) return
        val tracks = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).track }
        if (tracks.size != player.mediaItemCount) return
        val snapshot = PlaybackSnapshot(tracks, player.currentMediaItemIndex, player.currentPosition.coerceAtLeast(0),
            waveMode, radioProvider, waveSource, radioStation, radioTitle, waveBatchId,
            player.shuffleModeEnabled, player.repeatMode)
        val revision = snapshotRevision.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            snapshotWriteLock.withLock {
                if (revision != snapshotRevision.get()) return@withLock
                val encoded = runCatching { snapshotJson.encodeToString(PlaybackSnapshot.serializer(), snapshot) }.getOrNull() ?: return@withLock
                if (revision == snapshotRevision.get()) lastPlayback.edit().putString("snapshot", encoded).commit()
            }
        }
    }

    // ---------- Управление ----------

    fun playTracks(tracks: List<Track>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        radioSession.next()
        waveMode = false
        waveWaiting = false
        waveBatches.clear()
        radioProvider = null
        waveSource = null
        radioStation = null
        radioTitle = null
        player.shuffleModeEnabled = shuffle
        val start = if (shuffle) tracks.indices.random() else startIndex.coerceIn(tracks.indices)
        player.setMediaItems(tracks.map(::toMediaItem), start, 0)
        player.prepare()
        player.play()
    }

    fun playNext(t: Track) {
        if (player.mediaItemCount == 0) return playTracks(listOf(t))
        player.addMediaItem(player.currentMediaItemIndex + 1, toMediaItem(t))
        _messages.tryEmit("Следующим: ${t.title}")
    }

    fun playFromSource(original: Track, selected: Track) {
        if (player.currentMediaItem?.track?.key == original.key) {
            val index = player.currentMediaItemIndex
            player.replaceMediaItem(index, toMediaItem(selected))
            player.seekTo(index, 0)
            player.prepare()
            player.play()
        } else playTracks(listOf(selected))
    }

    fun enqueue(t: Track) {
        if (player.mediaItemCount == 0) return playTracks(listOf(t))
        player.addMediaItem(toMediaItem(t))
        _messages.tryEmit("Добавлено в очередь: ${t.title}")
    }

    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
            return
        }
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.playbackState == Player.STATE_ENDED && waveMode && !player.hasNextMediaItem()) {
            player.playWhenReady = true
            waveWaiting = true
            maybeRefillWave()
            return
        }
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.play()
    }

    fun retryPlayback() {
        playbackError = null
        player.prepare()
        player.play()
        publish()
    }

    fun next() = player.seekToNextMediaItem()

    fun previous() {
        if (player.currentPosition > 3000 || !player.hasPreviousMediaItem()) player.seekTo(0)
        else player.seekToPreviousMediaItem()
    }

    /** Для свайпа: всегда на предыдущий трек (а если его нет — в начало текущего). */
    fun previousTrack() {
        if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem() else player.seekTo(0)
    }

    fun seekTo(ms: Long) = player.seekTo(ms)

    fun skipTo(index: Int) = player.seekTo(index, 0)

    fun moveQueueItem(from: Int, to: Int) {
        if (from !in 0 until player.mediaItemCount || to !in 0 until player.mediaItemCount || from == to) return
        player.moveMediaItem(from, to)
        savePlayback()
    }

    fun removeQueueItem(index: Int) {
        if (index !in 0 until player.mediaItemCount || index == player.currentMediaItemIndex) return
        player.removeMediaItem(index)
        savePlayback()
    }

    fun toggleShuffle() {
        player.shuffleModeEnabled = !player.shuffleModeEnabled
    }

    fun cycleRepeat() {
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    // ---------- Моя волна и радио ----------

    fun startWave() {
        val token = radioSession.next()
        when (graph.settings.current.waveSource) {
            WaveSource.YANDEX -> startYandexStation(YandexApi.WAVE, "Моя волна", seed = null, token = token, personalWave = true)
            WaveSource.YOUTUBE -> scope.launch { startYoutubeWave(token) }
            WaveSource.VK -> startVkWave(token)
        }
    }

    /**
     * Бесконечное радио «похожее на этот трек» из любого сервиса. Для Яндекса — его станция по треку
     * (учится на пропусках), для остального трек сначала ищется в Яндексе, иначе — похожие с YouTube.
     */
    fun startRadio(track: Track) {
        playTracks(listOf(track))
        val token = radioSession.next()
        scope.launch {
            val title = "Радио: ${track.title}"
            val yandexLoggedIn = graph.settings.current.yandexLoggedIn
            val yandexId = when {
                track.source == Source.YANDEX -> track.yandexId
                !yandexLoggedIn -> null
                else -> track.alternates.firstOrNull { it.source == Source.YANDEX }?.sourceId?.substringBefore(':')
                    ?: findOnYandex(track)?.yandexId
            }
            if (!radioSession.isCurrent(token)) return@launch
            if (yandexId != null && yandexLoggedIn) startYandexStation("track:$yandexId", title, seed = track, token = token)
            else startYoutubeRadio(track, title, token)
        }
    }

    private fun startYandexStation(station: String, title: String, seed: Track?, token: Long, personalWave: Boolean = false) {
        scope.launch {
            if (!graph.settings.current.yandexLoggedIn) {
                _messages.emit("Войдите в Яндекс в настройках, чтобы включить ${if (seed == null) "Мою волну" else "радио"}")
                return@launch
            }
            try {
                if (personalWave) {
                    val s = graph.settings.current
                    graph.yandex.setWaveSettings(s.waveMood, s.waveDiversity, s.waveLanguage)
                }
                if (!radioSession.isCurrent(token)) return@launch
                val batch = graph.yandex.stationTracks(station, seed?.yandexId)
                if (!radioSession.isCurrent(token)) return@launch
                if (batch.tracks.isEmpty()) {
                    _messages.emit("Станция вернула пустой список")
                    return@launch
                }
                val keepSeed = seed != null && !personalWave
                if (keepSeed && !canAttachRadioSeed(seed.key, player.currentMediaItem?.track?.key, player.mediaItemCount, radioSession.isCurrent(token))) return@launch
                beginRadio(WaveSource.YANDEX, station, title, batch.batchId, personalWave, token)
                batch.tracks.forEach { waveBatches[it.key] = batch.batchId }
                launch { graph.yandex.waveFeedback("radioStarted", batch.batchId, station = station) }
                val tracks = listOfNotNull(seed) + batch.tracks.filter { it.key != seed?.key }
                setRadioQueue(tracks, keepSeed)
                if (personalWave && station == YandexApi.WAVE) scheduleMix(batch.tracks, token)
            } catch (e: Exception) {
                _messages.emit("Не удалось запустить радио: ${e.message}")
            }
        }
    }

    private suspend fun startYoutubeRadio(seed: Track, title: String, token: Long, personalWave: Boolean = false) {
        try {
            val videoId = if (seed.source == Source.YOUTUBE) seed.sourceId
            else seed.alternates.firstOrNull { it.source == Source.YOUTUBE }?.sourceId ?: graph.youtube.findMatch(seed)?.sourceId
            val related = videoId?.let { graph.youtube.related(it) }.orEmpty()
            if (!radioSession.isCurrent(token)) return
            if (related.isEmpty()) {
                _messages.emit("Не нашёл похожих треков для радио")
                return
            }
            val keepSeed = !personalWave
            if (keepSeed && !canAttachRadioSeed(seed.key, player.currentMediaItem?.track?.key, player.mediaItemCount, radioSession.isCurrent(token))) return
            beginRadio(WaveSource.YOUTUBE, station = null, title = title, batchId = null, personalWave = personalWave, token = token)
            setRadioQueue(listOf(seed) + related.filter { it.key != seed.key }.distinctBy { it.key }, keepSeed)
        } catch (e: Exception) {
            _messages.emit("Не удалось запустить радио: ${e.message}")
        }
    }

    private suspend fun startYoutubeWave(token: Long) {
        val seed = state.value.track ?: graph.db.stats().recent(1).first().firstOrNull()
            ?.let { runCatching { Track.fromJson(it.trackJson) }.getOrNull() }
        if (seed == null) {
            if (radioSession.isCurrent(token)) _messages.emit("Чтобы запустить волну YouTube, сначала включите любой трек")
            return
        }
        startYoutubeRadio(seed, "Моя волна", token, personalWave = true)
    }

    private fun startVkWave(token: Long) {
        if (!graph.settings.current.vkLoggedIn) {
            _messages.tryEmit("Войдите во ВКонтакте, чтобы включить его рекомендации")
            return
        }
        scope.launch {
            try {
                val fresh = graph.vk.recommendations()
                if (!radioSession.isCurrent(token)) return@launch
                if (fresh.isEmpty()) { _messages.emit("ВК не вернул рекомендации"); return@launch }
                val tracks = uniqueRadioTracks(fresh, emptyList(), recentKeys)
                if (tracks.isEmpty()) { _messages.emit("ВК пока не дал новых рекомендаций"); return@launch }
                beginRadio(WaveSource.VK, null, "Моя волна", null, personalWave = true, token = token)
                setRadioQueue(tracks)
            } catch (e: Exception) {
                if (radioSession.isCurrent(token)) _messages.emit("Волна ВК: ${e.message}")
            }
        }
    }

    private fun beginRadio(provider: WaveSource, station: String?, title: String, batchId: String?, personalWave: Boolean, token: Long) {
        if (!radioSession.isCurrent(token)) return
        waveMode = true
        radioProvider = provider
        waveSource = provider.takeIf { personalWave }
        radioStation = station
        radioTitle = title
        waveBatchId = batchId
        waveBatches.clear()
        waveWaiting = false
        waveCounter = 0
    }

    private fun setRadioQueue(tracks: List<Track>, keepSeed: Boolean = false) {
        val seedEnded = keepSeed && player.playbackState == Player.STATE_ENDED && player.playWhenReady
        player.shuffleModeEnabled = false
        player.repeatMode = Player.REPEAT_MODE_OFF
        if (keepSeed) {
            player.addMediaItems(tracks.drop(1).map(::toMediaItem))
            if (seedEnded && tracks.size > 1) { player.seekToNextMediaItem(); player.prepare(); player.play() }
        } else {
            player.setMediaItems(tracks.map(::toMediaItem))
            player.prepare()
            player.play()
        }
        publish()
    }

    /** Обычная очередь доиграла до конца — по желанию продолжаем похожими на последний трек. */
    private fun maybeAutoContinue() {
        if (waveMode || !graph.settings.current.autoContinueSimilar) return
        val last = queueCache.lastOrNull() ?: return
        _messages.tryEmit("Очередь кончилась — играю похожие на «${last.title}»")
        startRadio(last)
    }

    private fun maybeRefillWave() {
        if (!waveMode || player.mediaItemCount - player.currentMediaItemIndex > 3) return
        val token = radioSession.current()
        if (waveLoadingToken == token) return
        waveLoadingToken = token
        val provider = radioProvider
        val station = radioStation
        val initialCursor = when (provider) {
            WaveSource.YANDEX -> queueCache.lastOrNull { it.source == Source.YANDEX }?.yandexId
            WaveSource.YOUTUBE -> queueCache.lastOrNull { it.source == Source.YOUTUBE }?.sourceId
            else -> null
        }
        scope.launch {
            try {
                val batch = fetchRadioCandidates(initialCursor,
                    queued = { queueCache.drop(player.currentMediaItemIndex.coerceAtLeast(0)).map { it.key } },
                    recent = { recentKeys }, isCurrent = { waveMode && radioSession.isCurrent(token) },
                    fetch = { cursor -> when (provider) {
                        WaveSource.YANDEX -> station?.let { graph.yandex.stationTracks(it, cursor) }
                            ?.let { RadioBatch(it.tracks, it.batchId) } ?: RadioBatch(emptyList())
                        WaveSource.YOUTUBE -> RadioBatch(cursor?.let { graph.youtube.related(it).take(10) }.orEmpty())
                        WaveSource.VK -> RadioBatch(graph.vk.recommendations())
                        null -> RadioBatch(emptyList())
                    } })
                if (!waveMode || !radioSession.isCurrent(token)) return@launch
                val add = batch.tracks
                if (add.isEmpty()) { waveWaiting = false; _messages.emit("Радио: не удалось получить новые треки. Нажмите воспроизведение, чтобы повторить."); return@launch }
                if (provider == WaveSource.YANDEX) {
                    waveBatchId = batch.batchId ?: waveBatchId
                    add.forEach { waveBatches[it.key] = batch.batchId ?: waveBatchId }
                }
                val oldIndex = player.currentMediaItemIndex
                val resume = waveWaiting && player.playbackState == Player.STATE_ENDED && player.playWhenReady
                player.addMediaItems(add.map(::toMediaItem))
                if (resume && waveWaiting && player.playWhenReady && player.currentMediaItemIndex == oldIndex) {
                    waveWaiting = false
                    player.seekTo(oldIndex + 1, 0)
                    player.prepare()
                    player.play()
                }
                if (waveSource == WaveSource.YANDEX && radioStation == YandexApi.WAVE) scheduleMix(add, token)
            } catch (e: Exception) {
                if (radioSession.isCurrent(token)) { waveWaiting = false; _messages.emit("Радио: ${e.message}. Нажмите воспроизведение, чтобы повторить.") }
            } finally {
                if (waveLoadingToken == token) waveLoadingToken = null
            }
        }
    }

    private suspend fun findOnYandex(t: Track): Track? {
        val q = TrackMatcher.splitYoutube(t)
        val results = runCatching { graph.yandex.search("${q.artists} ${q.title}") }.getOrNull() ?: return null
        return TrackMatcher.best(q, results, threshold = 0.65)
    }

    /** Подмешивание YouTube в волну: после каждого N-го трека — похожий трек с YouTube. */
    private fun scheduleMix(batch: List<Track>, token: Long) {
        val s = graph.settings.current
        if (!s.mixYoutubeInWave) return
        val seeds = batch.filter { ++waveCounter % s.mixEvery.coerceAtLeast(2) == 0 }
        if (seeds.isEmpty()) return
        scope.launch {
            for (seed in seeds) {
                val extra = runCatching { youtubeNeighbour(seed) }.getOrNull() ?: continue
                if (!waveMode || !radioSession.isCurrent(token)) return@launch
                val idx = queueCache.indexOfFirst { it.key == seed.key }
                if (idx < player.currentMediaItemIndex) continue
                player.addMediaItem(idx + 1, toMediaItem(extra.copy(mixed = true)))
            }
        }
    }

    private suspend fun youtubeNeighbour(seed: Track): Track? {
        val match = withContext(Dispatchers.IO) { graph.youtube.findMatchBlocking(seed) } ?: return null
        val related = graph.youtube.related(match.sourceId)
        val skip = queueKeys() + recentKeys
        return related.firstOrNull { it.key !in skip }
    }

    // ---------- Лайки ----------

    /** Сердечко всегда обновляет «Любимое Unison» и по желанию отправляет новый лайк в сервис. */
    fun toggleLike(track: Track? = null) {
        val t = track ?: player.currentMediaItem?.track ?: return
        scope.launch {
            val added = graph.favorites.toggle(t)
            _messages.emit(if (added) "Добавлено в «Любимое»" else "Убрано из «Любимого»")
            if (added) {
                val target = graph.settings.current.likeTarget
                if (target != com.musichub.data.LikeTarget.UNISON) {
                    val loggedIn = when (target) {
                        com.musichub.data.LikeTarget.YANDEX -> graph.settings.current.yandexLoggedIn
                        com.musichub.data.LikeTarget.YOUTUBE -> graph.settings.current.ytLoggedIn
                        com.musichub.data.LikeTarget.VK -> graph.settings.current.vkLoggedIn
                        com.musichub.data.LikeTarget.UNISON -> true
                    }
                    if (!loggedIn || !graph.favorites.syncLike(t, target)) _messages.emit("Лайк сохранён в Unison, но не отправлен в ${target.label}")
                }
            }
        }
    }

    fun dislike() {
        val t = player.currentMediaItem?.track ?: return
        if (t.source == Source.YANDEX && graph.settings.current.yandexLoggedIn) {
            scope.launch { runCatching { graph.yandex.dislike(t) } }
        }
        next()
    }

    // ---------- Таймер сна ----------

    fun setSleepTimer(minutes: Int?) {
        sleepAt = minutes?.let { System.currentTimeMillis() + it * 60_000L }
        sleepEndOfTrack = false
        player.pauseAtEndOfMediaItems = false
        publish()
    }

    fun setSleepEndOfTrack() {
        sleepAt = null
        sleepEndOfTrack = true
        player.pauseAtEndOfMediaItems = true
        publish()
    }

    // ---------- Загрузки и кеш ----------

    /**
     * Ставит треки в очередь загрузки. Очередь одна на всё приложение: можно добавлять плейлисты,
     * пока скачивается другой, — общий прогресс считается по всем.
     */
    fun download(tracks: List<Track>) = enqueueDownloads(tracks, independent = true)

    private fun enqueueDownloads(tracks: List<Track>, independent: Boolean, knownDownloaded: Set<String> = downloadedKeys.value) {
        if (removingOfflinePlaylist) { notify("Дождитесь удаления скачанного плейлиста"); return }
        val queued = pendingDownloads.mapTo(HashSet()) { it.key }
        val todo = tracks.distinctBy { it.key }
            .filter { it.source != Source.LOCAL && it.source != Source.SOUNDCLOUD } // файлы и так на телефоне; SoundCloud — только онлайн
            .filter { it.key !in knownDownloaded && it.key !in _downloading.value && it.key !in queued }
        if (todo.isEmpty()) {
            if (tracks.size > 1) notify("Всё уже скачано")
            return
        }
        if (independent) graph.offlinePlaylists.keepIndependent(todo.mapTo(HashSet()) { it.key })
        pendingDownloads.addAll(todo)
        _downloading.update { m -> m + todo.associate { it.key to 0f } }
        _downloadBatch.update { b ->
            val base = b?.takeIf { it.active } ?: DownloadBatch()
            base.copy(total = base.total + todo.size)
        }
        DownloadService.start(appContext)
        if (downloadWorker?.isActive != true) downloadWorker = scope.launch { runDownloadQueue() }
    }

    fun downloadPlaylist(id: String, title: String, tracks: List<Track>) {
        if (removingOfflinePlaylist) { notify("Дождитесь удаления скачанного плейлиста"); return }
        scope.launch {
            val existing = graph.db.downloads().observeAll().first().mapTo(HashSet()) { it.trackKey }
            if (removingOfflinePlaylist) { notify("Дождитесь удаления скачанного плейлиста"); return@launch }
            graph.offlinePlaylists.register(id, title, tracks, existing + _downloading.value.keys)
            enqueueDownloads(tracks, independent = false, knownDownloaded = existing)
        }
    }

    suspend fun removeOfflinePlaylist(id: String) {
        check(_downloadBatch.value?.active != true) { "Дождитесь завершения загрузок" }
        check(!removingOfflinePlaylist) { "Удаление уже выполняется" }
        removingOfflinePlaylist = true
        try {
            val (remaining, keys) = graph.offlinePlaylists.removalPlan(id)
            withContext(Dispatchers.IO) { keys.forEach { downloadCache.removeResource(it) } }
            keys.forEach { graph.db.downloads().delete(it) }
            graph.offlinePlaylists.applyRemoval(remaining)
        } finally {
            removingOfflinePlaylist = false
        }
    }

    /** Отменяет текущую и все ожидающие загрузки (уже скачанное остаётся). */
    fun cancelDownloads() {
        if (_downloadBatch.value?.active != true) return
        cancelRequested = true
        val dropped = pendingDownloads.map { it.key }.toSet()
        pendingDownloads.clear()
        _downloading.update { it - dropped }
        currentWriter?.cancel()
    }

    private suspend fun runDownloadQueue() {
        while (true) {
            val t = pendingDownloads.removeFirstOrNull() ?: break
            _downloadBatch.update { it?.copy(currentTitle = t.title, currentProgress = 0f) }
            var ok = false
            try {
                val bytes = withContext(Dispatchers.IO) {
                    if (t.source == Source.VK && isHlsStream(resolver.resolve(StreamResolver.uriFor(t)).toString())) {
                        throw IOException("Скачивание HLS-потоков ВК пока не поддерживается")
                    }
                    var total = 0L
                    val writer = CacheWriter(downloadFactory.createDataSource(), DataSpec(StreamResolver.uriFor(t)), null) { length, cached, _ ->
                        total = cached
                        if (length > 0) {
                            val f = cached.toFloat() / length
                            _downloading.update { it + (t.key to f) }
                            _downloadBatch.update { it?.copy(currentProgress = f) }
                        }
                    }
                    currentWriter = writer
                    if (cancelRequested) writer.cancel()
                    writer.cache()
                    total
                }
                graph.db.downloads().put(DownloadedTrack(t.key, t.toJson(), System.currentTimeMillis(), bytes))
                ok = true
            } catch (e: Exception) {
                // Недокачанный кусок не нужен — иначе он занимает место, а трек всё равно не скачан
                withContext(Dispatchers.IO) { runCatching { downloadCache.removeResource(t.key) } }
                if (!cancelRequested) _messages.emit("Не скачалось «${t.title}»: ${e.message}")
            } finally {
                currentWriter = null
                _downloading.update { it - t.key }
            }
            if (cancelRequested) break
            _downloadBatch.update { b -> b?.copy(done = b.done + if (ok) 1 else 0, failed = b.failed + if (ok) 0 else 1, currentProgress = 0f) }
        }

        val b = _downloadBatch.value
        when {
            cancelRequested -> _messages.emit("Загрузка отменена")
            b != null && b.total > 1 -> _messages.emit(if (b.failed == 0) "Скачано треков: ${b.done}" else "Скачано: ${b.done}, не удалось: ${b.failed}")
        }
        if (cancelRequested) {
            // После отмены плашку убираем сразу — показывать «Скачано N из N» тут нечего
            cancelRequested = false
            _downloadBatch.value = null
            return
        }
        // Даём полоске показать 100%, потом убираем (если за это время не добавили новых)
        _downloadBatch.update { it?.copy(currentTitle = null) }
        scope.launch {
            delay(1500)
            if (downloadWorker?.isActive != true && pendingDownloads.isEmpty()) _downloadBatch.value = null
        }
    }

    fun removeDownload(t: Track) {
        scope.launch {
            withContext(Dispatchers.IO) { downloadCache.removeResource(t.key) }
            graph.db.downloads().delete(t.key)
        }
    }

    /** (авто-кеш, загрузки) в байтах */
    suspend fun cacheUsage(): Pair<Long, Long> = withContext(Dispatchers.IO) { autoCache.cacheSpace to downloadCache.cacheSpace }

    suspend fun clearAutoCache() = withContext(Dispatchers.IO) {
        autoCache.keys.toList().forEach { autoCache.removeResource(it) }
    }

    /** Удаляет всё скачанное для офлайна (идущие загрузки сначала отменяются). Возвращает, сколько треков удалено. */
    suspend fun clearDownloads(): Int {
        check(!removingOfflinePlaylist) { "Дождитесь удаления скачанного плейлиста" }
        cancelDownloads()
        downloadWorker?.join()
        val count = graph.db.downloads().observeAll().first().size
        withContext(Dispatchers.IO) { downloadCache.keys.toList().forEach { downloadCache.removeResource(it) } }
        graph.db.downloads().deleteAll()
        graph.offlinePlaylists.clear()
        return count
    }

    // ---------- Внутреннее ----------

    private fun beginCurrent(t: Track?) {
        cur = t
        curStartedAt = System.currentTimeMillis()
        // Свой id, чтобы обновлять одну и ту же запись, пока трек играет
        curEventId = curStartedAt * 1000 + (0 until 1000).random()
        curPlayedMs = 0
        curFromWave = waveMode
        curStation = radioStation
        if (t == null) return
        curBatchId = waveBatches[t.key] ?: waveBatchId
        recentKeys.addLast(t.key)
        if (recentKeys.size > 200) recentKeys.removeFirst()
        // Заранее ищем ссылку на поток следующего трека — переключение будет мгновенным
        val nextIndex = player.currentMediaItemIndex + 1
        if (nextIndex < player.mediaItemCount) {
            player.getMediaItemAt(nextIndex).track
                ?.takeIf { it.source != Source.LOCAL }
                ?.let { next -> scope.launch(Dispatchers.IO) { runCatching { resolver.resolve(StreamResolver.uriFor(next)) } } }
        }
        val station = curStation
        if (curFromWave && station != null && t.source == Source.YANDEX) {
            val batch = curBatchId
            scope.launch { graph.yandex.waveFeedback("trackStarted", batch, t.sourceId, station = station) }
        }
    }

    private fun isSkip(t: Track, played: Long) = played < 30_000 && (t.durationMs <= 0 || played < t.durationMs / 2)

    /**
     * Сохраняет текущее прослушивание. Вызывается по ходу (каждые 10 с и на паузе), а не только
     * в конце трека — иначе прослушивание терялось бы, если приложение закрыли посреди песни.
     */
    private fun flushStats() {
        val t = cur ?: return
        val played = curPlayedMs
        if (played < 5_000) return
        lastStatsFlush = SystemClock.elapsedRealtime()
        val event = PlayEvent(
            id = curEventId,
            trackKey = t.key,
            title = t.title,
            artists = t.artists,
            source = t.source.name,
            startedAt = curStartedAt,
            playedMs = played,
            durationMs = t.durationMs,
            skipped = isSkip(t, played),
            fromWave = curFromWave,
            trackJson = t.copy(alternates = emptyList(), mixed = false).toJson(),
        )
        scope.launch(Dispatchers.IO) { graph.db.stats().upsert(event) }
    }

    private fun finishCurrent() {
        val t = cur ?: return
        flushStats()
        cur = null
        val played = curPlayedMs
        val skipped = isSkip(t, played)
        val station = curStation
        if (curFromWave && station != null && t.source == Source.YANDEX) {
            val type = if (skipped) "skip" else "trackFinished"
            val batch = curBatchId
            scope.launch { graph.yandex.waveFeedback(type, batch, t.sourceId, played / 1000.0, station) }
        }
    }

    private suspend fun tickLoop() {
        var last = SystemClock.elapsedRealtime()
        var lastSnapshot = last
        while (true) {
            delay(50)
            val now = SystemClock.elapsedRealtime()
            if (player.isPlaying) curPlayedMs += now - last
            last = now
            if (player.isPlaying && now - lastStatsFlush > 10_000) flushStats()
            if (player.isPlaying && now - lastSnapshot >= 5_000) { savePlayback(); lastSnapshot = now }
            applyVolume()
            sleepAt?.let {
                if (System.currentTimeMillis() >= it) {
                    sleepAt = null
                    player.pause()
                    player.volume = 1f
                    _messages.tryEmit("Таймер сна: музыка на паузе")
                    publish()
                }
            }
            if (player.isPlaying) {
                _state.update {
                    it.copy(
                        positionMs = player.currentPosition.coerceAtLeast(0),
                        durationMs = player.duration.takeIf { d -> d != C.TIME_UNSET } ?: it.durationMs,
                    )
                }
            }
        }
    }

    /** Наложение следующего трека и затухание перед таймером сна. */
    private fun applyVolume() {
        var v = 1f
        val fadeSettings = graph.settings.current
        val fadeMs = if (fadeSettings.crossfadeEnabled) fadeSettings.fadeSeconds.coerceIn(0, 12) * 1000L else 0L
        val dur = player.duration
        sleepAt?.let {
            val left = it - System.currentTimeMillis()
            if (left < SLEEP_FADE_MS) v = minOf(v, left.toFloat() / SLEEP_FADE_MS)
        }
        val base = v.coerceIn(0f, 1f)
        val remaining = if (dur == C.TIME_UNSET) Long.MAX_VALUE else (dur - player.currentPosition).coerceAtLeast(0)
        val nextIndex = player.nextMediaItemIndex
        val eligible = fadeMs > 0 && dur != C.TIME_UNSET && dur > fadeMs * 2 && !sleepEndOfTrack &&
            player.repeatMode != Player.REPEAT_MODE_ONE && nextIndex != C.INDEX_UNSET
        if (!eligible || (fadePlayer != null && player.getMediaItemAt(nextIndex).mediaId != fadeNextId)) cancelCrossfade()
        if (eligible && player.isPlaying && remaining <= fadeMs + 5_000 && fadePlayer == null && player.getMediaItemAt(nextIndex).mediaId != fadeFailedId) {
            val next = player.getMediaItemAt(nextIndex)
            fadeNextId = next.mediaId
            fadePlayer = ExoPlayer.Builder(appContext)
                .setMediaSourceFactory(mediaSourceFactory())
                .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                .build().apply {
                    if (player.audioSessionId != 0) setAudioSessionId(player.audioSessionId)
                    volume = 0f
                    setMediaItem(next)
                    prepare()
                }
        }
        val incoming = fadePlayer
        if (incoming != null && (incoming.playerError != null || incoming.playbackState == Player.STATE_ENDED ||
                (incoming.playbackState == Player.STATE_READY && incoming.duration != C.TIME_UNSET && incoming.duration <= remaining && remaining <= fadeMs))) {
            fadeFailedId = fadeNextId
            cancelCrossfade()
            if (player.volume != base) player.volume = base
            return
        }
        if (incoming != null && player.isPlaying && remaining <= fadeMs && incoming.playbackState == Player.STATE_READY) {
            if (!fadeStarted) { fadeStarted = true; fadeStartRemaining = remaining.coerceAtLeast(1) }
            if (!incoming.playWhenReady) incoming.play()
        }
        val fraction = if (fadeStarted && incoming != null && fadeStartRemaining > 0)
            (1f - remaining.toFloat() / fadeStartRemaining).coerceIn(0f, 1f) else 0f
        if (incoming != null) incoming.volume = base * fraction
        val target = base * (1f - fraction)
        if (player.volume != target) player.volume = target
    }

    private fun cancelCrossfade() {
        fadePlayer?.release()
        fadePlayer = null
        fadeNextId = null
        fadeStarted = false
        fadeStartRemaining = 0L
    }

    private fun publish() {
        val t = player.currentMediaItem?.track
        _state.value = PlayerState(
            track = t,
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            error = playbackError,
            positionMs = player.currentPosition.coerceAtLeast(0),
            durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: (t?.durationMs ?: 0),
            hasNext = player.hasNextMediaItem(),
            waveMode = waveMode,
            waveSource = waveSource,
            radioTitle = radioTitle,
            viaFallback = t != null && t.key in resolver.fallbackKeys.value,
            shuffle = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            sleepAtMs = sleepAt,
            sleepEndOfTrack = sleepEndOfTrack,
            queue = queueCache,
            index = player.currentMediaItemIndex,
        )
    }

    private companion object {
        const val SLEEP_FADE_MS = 15_000L
    }
}
