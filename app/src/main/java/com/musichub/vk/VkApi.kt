package com.musichub.vk

import com.musichub.data.SettingsRepository
import com.musichub.BuildConfig
import com.musichub.data.model.Source
import com.musichub.data.model.Track
import com.musichub.util.arr
import com.musichub.util.long
import com.musichub.util.obj
import com.musichub.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.util.UUID

class VkException(val code: Int, message: String) : IOException(message)

data class VkPlaylist(
    val ownerId: Long,
    val id: Long,
    val accessKey: String?,
    val title: String,
    val count: Int,
    val coverUrl: String?,
)

/**
 * Аудио ВКонтакте. Официально VK не даёт аудио сторонним приложениям, поэтому используем
 * client_id и User-Agent Kate Mobile — как делают все неофициальные клиенты. Может сломаться
 * в любой момент и формально нарушает правила VK.
 */
class VkApi(private val http: Call.Factory, private val settings: SettingsRepository, private val decryptModern: (String) -> String = { it }) {

    companion object {
        private const val API = "https://api.vk.com/method/"
        private const val VERSION = "5.131"
        private const val CLIENT_ID = "2685278"
        const val USER_AGENT =
            "KateMobileAndroid/56 lite-460 (Android 4.4.2; SDK 19; x86; unknown Android SDK built for x86; en)"
        const val OAUTH_URL = "https://oauth.vk.com/authorize?client_id=$CLIENT_ID&scope=audio,offline" +
            "&redirect_uri=https://oauth.vk.com/blank.html&display=mobile&response_type=token&revoke=1"
        private const val PAGE = 200
        private const val MAX_TRACKS = 3000
        /** Минимальный интервал между запросами к VK — защита от flood control. */
        private const val MIN_INTERVAL_MS = 350L
    }

    private val uid: String
        get() = settings.current.vkUserId?.toString() ?: throw VkException(5, "Войдите во ВКонтакте в настройках")

    private val throttleLock = Any()
    @Volatile private var lastCallAt = 0L

    /**
     * VK ограничивает частоту запросов (≈3 в секунду): если ломиться чаще, включается
     * «flood control» (код 9) и музыка перестаёт отвечать на 10–60 минут. Поэтому все
     * вызовы идут с минимальным интервалом.
     */
    private fun throttle() = synchronized(throttleLock) {
        val wait = lastCallAt + MIN_INTERVAL_MS - System.currentTimeMillis()
        if (wait > 0) Thread.sleep(wait)
        lastCallAt = System.currentTimeMillis()
    }

    private fun call(method: String, params: Map<String, String> = emptyMap(), token: String? = settings.current.vkToken, modern: Boolean = settings.current.vkModern): JsonElement {
        return try { callInternal(method, params, token, modern) }
        catch (e: VkException) { throw e }
        catch (e: IOException) { throw VkException(-1, "ВК: ошибка соединения") }
    }

    private fun callInternal(method: String, params: Map<String, String>, token: String?, modern: Boolean): JsonElement {
        token ?: throw VkException(5, "Войдите во ВКонтакте в настройках")
        val requestToken = if (modern && token.startsWith("encrypted-v1:")) {
            runCatching { decryptModern(token) }.getOrElse { throw VkException(5, "Не удалось прочитать сессию ВК — войдите заново") }
        } else token
        val body = FormBody.Builder().apply {
            params.forEach { (k, v) -> add(k, v) }
            add("access_token", requestToken)
            add("v", VERSION)
        }.build()
        val request = if (modern) {
            if (BuildConfig.VK_TEST_CLIENT_SECRET.isBlank()) throw VkException(5, "Тестовый вход ВК недоступен в этой сборке")
            val url = (API + method).toHttpUrl().newBuilder()
                .addQueryParameter("v", VkModernAuth.VERSION)
                .addQueryParameter("access_token", requestToken)
                .addQueryParameter("device_id", UUID.randomUUID().toString().replace("-", ""))
            params.forEach { (key, value) -> url.addQueryParameter(key, value) }
            val unsigned = url.build()
            val signature = vkRequestSignature(unsigned.encodedPath, unsigned.encodedQuery.orEmpty(), BuildConfig.VK_TEST_CLIENT_SECRET)
            Request.Builder().url(url.addQueryParameter("sig", signature).build()).header("User-Agent", VkModernAuth.USER_AGENT).get().build()
        } else Request.Builder().url(API + method).header("User-Agent", USER_AGENT).post(body).build()
        throttle()
        repeat(4) { attempt ->
            http.newCall(request).execute().use { resp ->
                val root = Json.parseToJsonElement(resp.body?.string().orEmpty()).obj()
                    ?: throw VkException(-1, "ВК: пустой ответ")
                val e = root["error"].obj() ?: return root["response"] ?: JsonNull
                val code = e.long("error_code")?.toInt() ?: -1
                // Код 9 — долгий flood control: повторять запрос здесь только продлевает ограничение.
                if (code == 6 && attempt < 3) {
                    Thread.sleep(500L * (attempt + 1))
                    throttle()
                    return@use
                }
                throw VkException(code, friendlyError(code, if (modern) null else e.str("error_msg")))
            }
        }
        throw VkException(6, "ВК: слишком много запросов, попробуйте чуть позже")
    }

    private fun friendlyError(code: Int, raw: String?): String = when (code) {
        5 -> "ВК: вход устарел или отозван — войдите заново"
        6 -> "ВК: слишком много запросов, попробуйте чуть позже"
        9 -> "ВК временно ограничил запросы к музыке (flood control). Обычно это проходит через 10–60 минут — не входите повторно, просто подождите"
        25 -> "ВК требует подтвердить вход — войдите заново через страницу VK"
        29 -> "ВК: исчерпан лимит запросов на сегодня — попробуйте завтра"
        else -> raw?.let { "ВК: $it" } ?: "ВК: ошибка $code"
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun parse(o: JsonObject): Track? {
        val id = o.long("id") ?: return null
        val owner = o.long("owner_id") ?: return null
        val album = o["album"].obj()
        val thumb = album?.get("thumb").obj()?.let { it.str("photo_300") ?: it.str("photo_270") ?: it.str("photo_600") }
        return Track(
            source = Source.VK,
            sourceId = listOfNotNull("${owner}_$id", o.str("access_key")).joinToString("_"),
            title = o.str("title") ?: return null,
            artists = o.str("artist").orEmpty().ifEmpty { "Неизвестный исполнитель" },
            album = album?.str("title"),
            durationMs = (o.long("duration") ?: 0) * 1000,
            coverUrl = thumb,
            available = o.str("url")?.isNotEmpty() ?: true,
        )
    }

    private fun items(r: JsonElement) = r.obj()?.get("items").arr().mapNotNull { it.obj()?.let(::parse) }

    private fun pageAll(fetch: (offset: Int) -> JsonElement): List<Track> {
        val result = mutableListOf<Track>()
        var offset = 0
        while (offset < MAX_TRACKS) {
            val r = fetch(offset)
            val rawCount = r.obj()?.get("items").arr().size
            val page = items(r)
            result += page
            offset += rawCount
            val total = r.obj()?.long("count") ?: 0
            if (rawCount == 0 || offset >= total) break
        }
        return result
    }

    suspend fun profile(token: String, modern: Boolean = false): Pair<Long, String> = io {
        val u = call("users.get", token = token, modern = modern).arr().firstOrNull().obj() ?: throw VkException(-1, "ВК: нет профиля")
        // Аудио здесь не дёргаем: при «flood control» вход не должен срываться — ограничение VK временное
        val id = u.long("id") ?: throw VkException(-1, "ВК: нет id")
        id to listOfNotNull(u.str("first_name"), u.str("last_name")).joinToString(" ")
    }

    suspend fun search(query: String): List<Track> = io {
        items(call("audio.search", mapOf("q" to query, "count" to "50", "auto_complete" to "1", "sort" to "2")))
    }

    suspend fun myAudios(): List<Track> = io {
        val owner = uid
        pageAll { off -> call("audio.get", mapOf("owner_id" to owner, "count" to "$PAGE", "offset" to "$off")) }
    }

    suspend fun recommendations(): List<Track> = io { items(call("audio.getRecommendations", mapOf("count" to "100"))) }

    suspend fun playlists(): List<VkPlaylist> = io {
        val result = mutableListOf<VkPlaylist>()
        var offset = 0
        while (offset < 1000) {
            val response = call("audio.getPlaylists", mapOf("owner_id" to uid, "count" to "100", "offset" to "$offset")).obj()
            val raw = response?.get("items").arr()
            result += raw.mapNotNull { el ->
            val o = el.obj() ?: return@mapNotNull null
            val cover = o["photo"].obj()?.str("photo_300")
                ?: o["thumbs"].arr().firstOrNull().obj()?.str("photo_300")
            VkPlaylist(
                ownerId = o.long("owner_id") ?: return@mapNotNull null,
                id = o.long("id") ?: return@mapNotNull null,
                accessKey = o.str("access_key"),
                title = o.str("title") ?: "Без названия",
                count = o.long("count")?.toInt() ?: 0,
                coverUrl = cover,
            )
            }
            offset += raw.size
            if (raw.isEmpty() || offset >= (response?.long("count") ?: 0)) break
        }
        result
    }

    suspend fun playlistTracks(p: VkPlaylist): List<Track> = io {
        pageAll { off ->
            call("audio.get", buildMap {
                put("owner_id", p.ownerId.toString())
                put("album_id", p.id.toString())
                put("count", "$PAGE")
                put("offset", "$off")
                p.accessKey?.let { put("access_key", it) }
            })
        }
    }

    /** Добавить трек в «Мою музыку». */
    suspend fun add(track: Track) = io {
        val parts = track.sourceId.split('_')
        call("audio.add", mapOf("owner_id" to parts[0], "audio_id" to parts[1]))
        Unit
    }

    fun streamUrlBlocking(sourceId: String): String {
        val o = call("audio.getById", mapOf("audios" to sourceId)).arr().firstOrNull().obj()
            ?: throw VkException(-1, "ВК: трек не найден")
        val url = o.str("url")?.takeIf { it.isNotEmpty() } ?: throw VkException(-1, "ВК: трек недоступен")
        if (BuildConfig.DEBUG && BuildConfig.VK_TEST_CLIENT_SECRET.isNotBlank()) {
            android.util.Log.i("UnisonVkFormat", if (com.musichub.playback.isHlsStream(url)) "HLS" else "progressive")
        }
        return url
    }

}
