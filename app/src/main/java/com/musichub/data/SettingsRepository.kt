package com.musichub.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@kotlinx.serialization.Serializable
enum class Quality(val label: String) {
    HIGH("Высокое"),
    NORMAL("Обычное"),
    LOW("Экономия трафика"),
}

@kotlinx.serialization.Serializable
enum class LikeTarget(val label: String) { UNISON("Только Unison"), YANDEX("Яндекс"), YOUTUBE("YouTube Music"), VK("ВК · Моя музыка") }

data class AppSettings(
    val yandexToken: String? = null,
    val yandexUid: Long? = null,
    val yandexLogin: String? = null,
    val vkToken: String? = null,
    val vkUserId: Long? = null,
    val vkName: String? = null,
    val vkModern: Boolean = false,
    val searchYoutube: Boolean = true,
    val searchVk: Boolean = true,
    val searchSoundcloud: Boolean = true,
    /** Если трек не играет в своём сервисе — искать замену в других. */
    val fallbackToOthers: Boolean = true,
    /** Обычная очередь доиграла — продолжить похожими треками на последний. */
    val autoContinueSimilar: Boolean = false,
    val radioFromSearch: Boolean = true,
    val likeTarget: LikeTarget = LikeTarget.UNISON,
    val mixYoutubeInWave: Boolean = false,
    val mixEvery: Int = 4,
    val quality: Quality = Quality.HIGH,
    val fadeSeconds: Int = 0,
    val crossfadeEnabled: Boolean = true,
    val autoCacheMb: Int = 4096,
    val waveMood: String = "all",
    val waveDiversity: String = "default",
    val waveSource: WaveSource = WaveSource.YANDEX,
    val waveLanguage: String = "any",
    /** YouTube через прокси (SOCKS5 / HTTP). */
    val ytProxyEnabled: Boolean = false,
    val ytProxyType: String = "SOCKS",
    val ytProxyHost: String = "127.0.0.1",
    val ytProxyPort: Int = 10808,
    /** Яндекс и ВК напрямую через Wi-Fi/мобильную сеть, мимо VPN. */
    val directBypassVpn: Boolean = false,
    /** Тема Liquid Glass: стекло с преломлением, плавающий бар, живой фон. */
    val liquidGlass: Boolean = true,
    /** Индекс палитры из ui.theme.Palettes. */
    val palette: Int = 0,
    /** Цвета экрана берутся из обложки текущего трека (поверх выбранной палитры). */
    val coverTheme: Boolean = true,
    /** Сфера Моей волны шевелится и пульсирует от басов. */
    val sphereMotion: Boolean = true,
    /** Сессия YouTube Music (cookie после входа) и имя аккаунта. */
    val ytCookie: String? = null,
    val ytAccountName: String? = null,
    /** Private Unison API endpoint and revocable session token. */
    val cloudServer: String = "https://unison-api.vexorter.duckdns.org",
    val cloudUsername: String? = null,
    val cloudToken: String? = null,
    val cloudSyncAt: Long = 0,
    val cloudAutoSync: Boolean = true,
) {
    val yandexLoggedIn: Boolean get() = yandexToken != null && yandexUid != null
    val vkLoggedIn: Boolean get() = vkToken != null && vkUserId != null
    val ytLoggedIn: Boolean get() = YtMusicSession.hasAuthCookie(ytCookie)
}

@kotlinx.serialization.Serializable
enum class WaveSource(val label: String) {
    YANDEX("Яндекс"), YOUTUBE("YouTube"), VK("ВК"),
}

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val yaToken = stringPreferencesKey("ya_token")
        val yaUid = longPreferencesKey("ya_uid")
        val yaLogin = stringPreferencesKey("ya_login")
        val vkToken = stringPreferencesKey("vk_token")
        val vkUid = longPreferencesKey("vk_uid")
        val vkName = stringPreferencesKey("vk_name")
        val vkModern = booleanPreferencesKey("vk_modern")
        val searchYt = booleanPreferencesKey("search_yt")
        val searchVk = booleanPreferencesKey("search_vk")
        val searchSc = booleanPreferencesKey("search_sc")
        val fallback = booleanPreferencesKey("fallback")
        val autoContinue = booleanPreferencesKey("auto_continue")
        val crossfadeEnabled = booleanPreferencesKey("crossfade_enabled")
        val radioFromSearch = booleanPreferencesKey("radio_from_search")
        val likeTarget = stringPreferencesKey("like_target")
        val mix = booleanPreferencesKey("mix_yt")
        val mixEvery = intPreferencesKey("mix_every")
        val quality = stringPreferencesKey("quality")
        val fade = intPreferencesKey("fade")
        val cacheMb = intPreferencesKey("cache_mb")
        val mood = stringPreferencesKey("wave_mood")
        val diversity = stringPreferencesKey("wave_diversity")
        val waveSource = stringPreferencesKey("wave_source")
        val waveLanguage = stringPreferencesKey("wave_language")
        val proxyOn = booleanPreferencesKey("yt_proxy_on")
        val proxyType = stringPreferencesKey("yt_proxy_type")
        val proxyHost = stringPreferencesKey("yt_proxy_host")
        val proxyPort = intPreferencesKey("yt_proxy_port")
        val bypass = booleanPreferencesKey("direct_bypass_vpn")
        val liquid = booleanPreferencesKey("liquid_glass")
        val palette = intPreferencesKey("palette")
        val coverTheme = booleanPreferencesKey("cover_theme")
        val sphereMotion = booleanPreferencesKey("sphere_motion")
        val ytCookie = stringPreferencesKey("yt_cookie")
        val ytName = stringPreferencesKey("yt_name")
        val cloudServer = stringPreferencesKey("unison_api_server")
        val cloudSyncAt = longPreferencesKey("unison_sync_at")
        val cloudAutoSync = booleanPreferencesKey("unison_auto_sync")
        val legacyCloudServer = stringPreferencesKey("cloud_server")
        val cloudUsername = stringPreferencesKey("cloud_username")
        val cloudToken = stringPreferencesKey("cloud_token")
        val legacyCloudAppPassword = stringPreferencesKey("cloud_app_password")
    }

    // Читаем один раз при старте: настройки нужны синхронно (например, при получении ссылки на поток)
    private val state = MutableStateFlow(runBlocking {
        context.dataStore.edit { p ->
            p.remove(Keys.legacyCloudServer)
            p.remove(Keys.legacyCloudAppPassword)
        }
        read(context.dataStore.data.first())
    })
    val flow: StateFlow<AppSettings> = state.asStateFlow()
    val current: AppSettings get() = state.value

    suspend fun update(block: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val next = block(read(p))
            write(p, next)
            state.value = next
        }
    }

    private fun read(p: Preferences) = AppSettings(
        yandexToken = p[Keys.yaToken],
        yandexUid = p[Keys.yaUid],
        yandexLogin = p[Keys.yaLogin],
        vkToken = p[Keys.vkToken],
        vkUserId = p[Keys.vkUid],
        vkName = p[Keys.vkName],
        vkModern = p[Keys.vkModern] ?: false,
        searchYoutube = p[Keys.searchYt] ?: true,
        searchVk = p[Keys.searchVk] ?: true,
        searchSoundcloud = p[Keys.searchSc] ?: true,
        fallbackToOthers = p[Keys.fallback] ?: true,
        autoContinueSimilar = p[Keys.autoContinue] ?: false,
        radioFromSearch = p[Keys.radioFromSearch] ?: true,
        likeTarget = p[Keys.likeTarget]?.let { runCatching { LikeTarget.valueOf(it) }.getOrNull() } ?: LikeTarget.UNISON,
        mixYoutubeInWave = p[Keys.mix] ?: false,
        mixEvery = p[Keys.mixEvery] ?: 4,
        quality = p[Keys.quality]?.let { runCatching { Quality.valueOf(it) }.getOrNull() } ?: Quality.HIGH,
        fadeSeconds = p[Keys.fade] ?: 0,
        crossfadeEnabled = p[Keys.crossfadeEnabled] ?: true,
        autoCacheMb = p[Keys.cacheMb] ?: 4096,
        waveMood = p[Keys.mood] ?: "all",
        waveDiversity = p[Keys.diversity] ?: "default",
        waveSource = p[Keys.waveSource]?.let { runCatching { WaveSource.valueOf(it) }.getOrNull() } ?: WaveSource.YANDEX,
        waveLanguage = p[Keys.waveLanguage] ?: "any",
        ytProxyEnabled = p[Keys.proxyOn] ?: false,
        ytProxyType = p[Keys.proxyType] ?: "SOCKS",
        ytProxyHost = p[Keys.proxyHost] ?: "127.0.0.1",
        ytProxyPort = p[Keys.proxyPort] ?: 10808,
        directBypassVpn = p[Keys.bypass] ?: false,
        liquidGlass = p[Keys.liquid] ?: true,
        palette = p[Keys.palette] ?: 0,
        coverTheme = p[Keys.coverTheme] ?: true,
        sphereMotion = p[Keys.sphereMotion] ?: true,
        ytCookie = p[Keys.ytCookie],
        ytAccountName = p[Keys.ytName],
        cloudServer = p[Keys.cloudServer] ?: "https://unison-api.vexorter.duckdns.org",
        cloudSyncAt = p[Keys.cloudSyncAt] ?: 0L,
        cloudAutoSync = p[Keys.cloudAutoSync] ?: true,
        cloudUsername = p[Keys.cloudUsername],
        cloudToken = p[Keys.cloudToken],
    )

    private fun write(p: MutablePreferences, s: AppSettings) {
        p.putOrRemove(Keys.yaToken, s.yandexToken)
        p.putOrRemove(Keys.yaUid, s.yandexUid)
        p.putOrRemove(Keys.yaLogin, s.yandexLogin)
        p.putOrRemove(Keys.vkToken, s.vkToken)
        p.putOrRemove(Keys.vkUid, s.vkUserId)
        p.putOrRemove(Keys.vkName, s.vkName)
        p[Keys.vkModern] = s.vkModern
        p[Keys.searchYt] = s.searchYoutube
        p[Keys.searchVk] = s.searchVk
        p[Keys.searchSc] = s.searchSoundcloud
        p[Keys.fallback] = s.fallbackToOthers
        p[Keys.autoContinue] = s.autoContinueSimilar
        p[Keys.radioFromSearch] = s.radioFromSearch
        p[Keys.likeTarget] = s.likeTarget.name
        p[Keys.mix] = s.mixYoutubeInWave
        p[Keys.mixEvery] = s.mixEvery
        p[Keys.quality] = s.quality.name
        p[Keys.fade] = s.fadeSeconds
        p[Keys.crossfadeEnabled] = s.crossfadeEnabled
        p[Keys.cacheMb] = s.autoCacheMb
        p[Keys.mood] = s.waveMood
        p[Keys.diversity] = s.waveDiversity
        p[Keys.waveSource] = s.waveSource.name
        p[Keys.waveLanguage] = s.waveLanguage
        p[Keys.proxyOn] = s.ytProxyEnabled
        p[Keys.proxyType] = s.ytProxyType
        p[Keys.proxyHost] = s.ytProxyHost
        p[Keys.proxyPort] = s.ytProxyPort
        p[Keys.bypass] = s.directBypassVpn
        p[Keys.liquid] = s.liquidGlass
        p[Keys.palette] = s.palette
        p[Keys.coverTheme] = s.coverTheme
        p[Keys.sphereMotion] = s.sphereMotion
        p.putOrRemove(Keys.ytCookie, s.ytCookie)
        p.putOrRemove(Keys.ytName, s.ytAccountName)
        p[Keys.cloudServer] = s.cloudServer
        p[Keys.cloudSyncAt] = s.cloudSyncAt
        p[Keys.cloudAutoSync] = s.cloudAutoSync
        p.putOrRemove(Keys.cloudUsername, s.cloudUsername)
        p.putOrRemove(Keys.cloudToken, s.cloudToken)
    }

    private fun <T> MutablePreferences.putOrRemove(key: Preferences.Key<T>, value: T?) {
        if (value == null) remove(key) else this[key] = value
    }
}
