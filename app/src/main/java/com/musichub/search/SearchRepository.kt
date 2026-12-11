package com.musichub.search

import com.musichub.data.SettingsRepository
import com.musichub.data.model.Track
import com.musichub.data.model.TrackRef
import com.musichub.local.LocalMusic
import com.musichub.soundcloud.SoundCloudApi
import com.musichub.vk.VkApi
import com.musichub.yandex.YandexApi
import com.musichub.youtube.YouTubeApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Единый поиск: Яндекс + ВК + YouTube, одинаковые треки склеиваются в один. */
class SearchRepository(
    private val yandex: YandexApi,
    private val vk: VkApi,
    private val youtube: YouTubeApi,
    private val soundcloud: SoundCloudApi,
    private val local: LocalMusic,
    private val settings: SettingsRepository,
) {
    suspend fun search(query: String, category: SearchCategory = SearchCategory.TRACKS, onPartial: (SearchResult) -> Unit = {}): SearchResult = coroutineScope {
        val s = settings.current
        when (category) {
            SearchCategory.TRACKS -> searchTracks(query, s, onPartial)
            SearchCategory.ARTISTS -> {
                val sources: List<Pair<String, suspend () -> List<ArtistSearchResult>>> = listOf(
                    "Яндекс" to { yandex.searchArtists(query) },
                    "YouTube" to { if (s.searchYoutube) youtube.searchArtists(query) else emptyList() },
                )
                searchSources(sources, onPartial) { results ->
                SearchResult(
                    artists = SearchRelevance.rank(query, results.flatMap { it.second.getOrDefault(emptyList()) }.distinctBy { "${it.source}:${it.id}" }) { it.name },
                    errors = results.mapNotNull { (name, r) -> r.exceptionOrNull()?.let { "$name: ${it.message}" } },
                )
                }
            }
            SearchCategory.ALBUMS -> {
                val sources: List<Pair<String, suspend () -> List<CollectionSearchResult>>> = listOf(
                    "Яндекс" to { yandex.searchAlbums(query) },
                    "YouTube" to { if (s.searchYoutube) youtube.searchAlbums(query) else emptyList() },
                )
                searchSources(sources, onPartial) { results ->
                SearchResult(
                    albums = results.flatMap { it.second.getOrDefault(emptyList()) }.distinctBy { "${it.source}:${it.id}" },
                    errors = results.mapNotNull { (name, r) -> r.exceptionOrNull()?.let { "$name: ${it.message}" } },
                )
                }
            }
            SearchCategory.PLAYLISTS -> {
                val sources: List<Pair<String, suspend () -> List<CollectionSearchResult>>> = listOf(
                    "Яндекс" to { yandex.searchPlaylists(query) },
                    "YouTube" to { if (s.searchYoutube) youtube.searchPlaylists(query) else emptyList() },
                )
                searchSources(sources, onPartial) { results ->
                SearchResult(
                    playlists = results.flatMap { it.second.getOrDefault(emptyList()) }.distinctBy { "${it.source}:${it.id}" },
                    errors = results.mapNotNull { (name, r) -> r.exceptionOrNull()?.let { "$name: ${it.message}" } },
                )
                }
            }
        }
    }

    private suspend fun <T> searchSources(
        sources: List<Pair<String, suspend () -> T>>,
        onPartial: (SearchResult) -> Unit,
        combine: (List<Pair<String, Result<T>>>) -> SearchResult,
    ): SearchResult = combine(collectSearchSources(sources) { onPartial(combine(it)) })

    private suspend fun searchTracks(query: String, s: com.musichub.data.AppSettings, onPartial: (SearchResult) -> Unit): SearchResult {
        fun combine(all: List<Pair<String, Result<List<Track>>>>): SearchResult {
        val files = all.firstOrNull { it.first == "Файлы" }?.second?.getOrDefault(emptyList()).orEmpty()
        val results = all.filter { it.first != "Файлы" }
        var merged = emptyList<Track>()
        for ((_, r) in results) merged = merge(merged, r.getOrDefault(emptyList()))
        return SearchResult(
            tracks = SearchRelevance.rankTracks(query, files + merged),
            errors = results.mapNotNull { (name, r) -> r.exceptionOrNull()?.let { "$name: ${it.message}" } },
        )
        }
        val sources: List<Pair<String, suspend () -> List<Track>>> = listOf(
            "Файлы" to { local.search(query) },
            "Яндекс" to { yandex.search(query) },
            "ВК" to { if (s.searchVk && s.vkLoggedIn) vk.search(query) else emptyList() },
            "YouTube" to { if (s.searchYoutube) youtube.search(query) else emptyList() },
            "SoundCloud" to { if (s.searchSoundcloud) soundcloud.search(query) else emptyList() },
        )
        return combine(collectSearchSources(sources) { onPartial(combine(it)) })
    }

    suspend fun loadCollection(item: CollectionSearchResult): List<Track> = when (item.source) {
        com.musichub.data.model.Source.YANDEX -> when (item.kind) {
            CollectionKind.ALBUM -> yandex.albumTracks(item.id)
            CollectionKind.PLAYLIST -> item.id.split(':').let { yandex.playlistTracks(it[0], it[1].toLong()) }
        }
        com.musichub.data.model.Source.YOUTUBE -> youtube.playlist(item.url ?: item.id).second
        else -> emptyList()
    }

    private fun merge(base: List<Track>, extra: List<Track>): List<Track> {
        val result = base.toMutableList()
        val added = mutableListOf<Track>()
        for (t in extra) {
            val idx = result.indexOfFirst { existing ->
                existing.source != t.source && existing.alternates.none { it.source == t.source } && TrackMatcher.canMerge(existing, t)
            }
            if (idx >= 0) {
                val e = result[idx]
                result[idx] = e.copy(alternates = e.alternates + TrackRef(t.source, t.sourceId))
            } else {
                added += t
            }
        }
        return result + added
    }
}
