package com.musichub.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.StatFs
import android.webkit.CookieManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.musichub.App
import com.musichub.BuildConfig
import com.musichub.data.AppSettings
import com.musichub.data.Quality
import com.musichub.net.HappRouting
import com.musichub.ui.liquid.GlassPanel
import com.musichub.ui.liquid.LiquidSwitch
import com.musichub.ui.liquid.LocalBottomInset
import com.musichub.ui.liquid.liquidClickable
import com.musichub.ui.theme.Palettes
import com.musichub.update.UpdateState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ClearTarget { CACHE, DOWNLOADS }

private val cacheSizes = listOf(1024, 2048, 4096, 8192, 16384, 32768, 65536)

@Composable
fun SettingsScreen(nav: NavController) {
    val graph = App.graph
    val s by graph.settings.flow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun update(block: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(block) }

    var usage by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var usageReload by remember { mutableIntStateOf(0) }
    LaunchedEffect(usageReload) { usage = graph.engine.cacheUsage() }
    var diagnostics by remember { mutableStateOf<List<String>?>(null) }
    var confirmClear by remember { mutableStateOf<ClearTarget?>(null) }
    var secretTaps by remember { mutableIntStateOf(0) }
    var showPrivateAccount by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val r = runCatching { graph.backup.export(uri) }
            graph.engine.notify(r.fold({ "Копия сохранена" }, { "Не удалось сохранить: ${it.message}" }))
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val r = runCatching { graph.backup.restore(uri) }
            graph.engine.notify(
                r.fold(
                    { "Восстановлено: плейлистов ${it.playlists}, в «Любимом» ${it.favorites}, прослушиваний ${it.stats}" },
                    { "Не удалось восстановить: ${it.message}" },
                ),
            )
        }
    }
    var diagnosing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = LocalBottomInset.current)) {
        Text("Настройки", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))

        Section("Аккаунты") {
            AccountRow(
                title = "Яндекс Музыка",
                account = s.yandexLogin.takeIf { s.yandexLoggedIn },
                onLogin = { nav.navigate("login/ya") },
                onLogout = {
                    CookieManager.getInstance().removeAllCookies(null)
                    update { it.copy(yandexToken = null, yandexUid = null, yandexLogin = null) }
                },
            )
            AccountRow(
                title = "YouTube Music",
                account = s.ytAccountName.takeIf { s.ytLoggedIn },
                onLogin = { nav.navigate("login/yt") },
                onLogout = {
                    CookieManager.getInstance().removeAllCookies(null)
                    update { it.copy(ytCookie = null, ytAccountName = null) }
                },
            )
            AccountRow(
                title = "ВКонтакте",
                account = s.vkName.takeIf { s.vkLoggedIn },
                onLogin = { nav.navigate("login/vk") },
                onLogout = {
                    CookieManager.getInstance().removeAllCookies(null)
                    update { it.copy(vkToken = null, vkUserId = null, vkName = null, vkModern = false) }
                },
            )
        }

        Section("Оформление", initiallyExpanded = true) {
            SwitchRow(
                "Liquid Glass",
                "Стекло с преломлением, живой фон и плавающий бар-капсула",
                s.liquidGlass,
            ) { v -> update { it.copy(liquidGlass = v) } }
            SwitchRow(
                "Цвета из обложки",
                "Экран окрашивается в цвета трека, который играет. Без музыки — выбранная палитра",
                s.coverTheme,
            ) { v -> update { it.copy(coverTheme = v) } }
            SwitchRow(
                "Живая сфера в Моей волне",
                "Сфера за надписью медленно переливается и пульсирует от басов. Выключено — неподвижная картинка",
                s.sphereMotion,
            ) { v -> update { it.copy(sphereMotion = v) } }
            Text("Цвет: ${Palettes.getOrElse(s.palette) { Palettes[0] }.name}", modifier = Modifier.padding(start = 16.dp, top = 4.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Palettes.forEachIndexed { i, p ->
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(p.gradient)
                            .border(if (i == s.palette) 3.dp else 0.dp, Color.White, CircleShape)
                            .liquidClickable(pressedScale = 0.85f) { update { it.copy(palette = i) } },
                    )
                }
            }
        }

        Section("Поиск", initiallyExpanded = true) {
            SwitchRow("Искать на YouTube", null, s.searchYoutube) { v -> update { it.copy(searchYoutube = v) } }
            SwitchRow(
                "Искать на SoundCloud",
                "Ремиксы, slowed-версии и треки независимых авторов. Только онлайн, без скачивания",
                s.searchSoundcloud,
            ) { v -> update { it.copy(searchSoundcloud = v) } }
            SwitchRow("Искать во ВКонтакте", "Нужен вход во ВК", s.searchVk) { v -> update { it.copy(searchVk = v) } }
        }

        Section("Воспроизведение", initiallyExpanded = true) {
            Text("Лайки: добавлять в «Любимое Unison» и", modifier = Modifier.padding(start = 16.dp, top = 8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.musichub.data.LikeTarget.entries.forEach { target ->
                    FilterChip(selected = s.likeTarget == target, onClick = { update { it.copy(likeTarget = target) } }, label = { Text(target.label) })
                }
            }
            SwitchRow(
                "Замена из других сервисов",
                "Если трек не играет в своём сервисе (нет подписки, удалён, регион) — найти его в другом",
                s.fallbackToOthers,
            ) { v -> update { it.copy(fallbackToOthers = v) } }
            SwitchRow(
                "Похожие, когда очередь кончилась",
                "Плейлист доиграл — продолжить похожими треками на последний",
                s.autoContinueSimilar,
            ) { v -> update { it.copy(autoContinueSimilar = v) } }
            SwitchRow("Радио при выборе трека в поиске", "После выбранного трека будут играть похожие",
                s.radioFromSearch) { v -> update { it.copy(radioFromSearch = v) } }
            SwitchRow(
                "Подмешивать YouTube в Мою волну",
                "Похожие треки с YouTube между треками волны",
                s.mixYoutubeInWave,
            ) { v -> update { it.copy(mixYoutubeInWave = v) } }
            if (s.mixYoutubeInWave) {
                SliderRow("Каждый ${s.mixEvery}-й трек", s.mixEvery.toFloat(), 2f..10f, steps = 7) { v -> update { it.copy(mixEvery = v.toInt()) } }
            }
            Text("Качество", modifier = Modifier.padding(start = 16.dp, top = 8.dp))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Quality.entries.forEach { q ->
                    FilterChip(selected = s.quality == q, onClick = { update { it.copy(quality = q) } }, label = { Text(q.label) })
                }
            }
            val crossfadeOn = s.crossfadeEnabled && s.fadeSeconds > 0
            SwitchRow("Кроссфейд", "Следующий трек плавно начинается до окончания текущего", crossfadeOn) { enabled ->
                update { it.copy(crossfadeEnabled = enabled, fadeSeconds = if (enabled && it.fadeSeconds == 0) 4 else it.fadeSeconds) }
            }
            if (crossfadeOn) SliderRow("Длительность перехода: ${s.fadeSeconds} с", s.fadeSeconds.coerceIn(1, 12).toFloat(), 1f..12f, steps = 10) {
                v -> update { it.copy(fadeSeconds = v.toInt()) }
            }
            NavRow("Эквалайзер") { nav.navigate("equalizer") }
        }

        Section("Сеть и VPN") {
            GlassPanel(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Happ: Яндекс и ВК напрямую, YouTube через VPN", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Правило в самом Happ, работает для всего телефона. После добавления переподключитесь к серверу.\n\n" +
                            "Полный — Яндекс, ВК и все российские сайты напрямую. Happ сначала скачает геофайлы (~27 МБ); " +
                            "пока они не скачались, интернет через VPN может не работать.\n" +
                            "Простой — только Яндекс и ВК, работает сразу.\n\n" +
                            "Если интернет пропал — «Отключить в Happ» и переподключитесь.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { openHapp(context, HappRouting.simpleDeeplink) }) { Text("Простой") }
                        OutlinedButton(onClick = { openHapp(context, HappRouting.deeplink) }) { Text("Полный") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { openHapp(context, HappRouting.OFF_DEEPLINK) }) { Text("Отключить в Happ") }
                        TextButton(onClick = { copy(context, HappRouting.simpleDeeplink) }) { Text("Копировать простой") }
                    }
                }
            }
            SwitchRow(
                "YouTube через прокси",
                "Для случая, когда приложение исключено из VPN. В Happ: Настройки → Расширенные → «Разрешить LAN-подключения», порт SOCKS5 обычно 10808",
                s.ytProxyEnabled,
            ) { v -> update { it.copy(ytProxyEnabled = v) } }
            if (s.ytProxyEnabled) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("SOCKS", "HTTP").forEach { t ->
                        FilterChip(selected = s.ytProxyType == t, onClick = { update { it.copy(ytProxyType = t) } }, label = { Text(t) })
                    }
                }
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    var host by remember { mutableStateOf(s.ytProxyHost) }
                    var port by remember { mutableStateOf(s.ytProxyPort.toString()) }
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it.trim(); update { st -> st.copy(ytProxyHost = host.ifEmpty { "127.0.0.1" }) } },
                        label = { Text("Адрес") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { v ->
                            port = v.filter(Char::isDigit).take(5)
                            port.toIntOrNull()?.takeIf { it in 1..65535 }?.let { p -> update { st -> st.copy(ytProxyPort = p) } }
                        },
                        label = { Text("Порт") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(110.dp),
                    )
                }
            }
            SwitchRow(
                "Яндекс и ВК мимо VPN",
                "Только для VPN, которые разрешают обход. С Happ не работает и не нужен — используйте профиль Happ выше",
                s.directBypassVpn,
            ) { v -> update { it.copy(directBypassVpn = v) } }
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(enabled = !diagnosing, onClick = {
                    diagnosing = true
                    scope.launch {
                        diagnostics = graph.router.diagnose()
                        diagnosing = false
                    }
                }) { Text(if (diagnosing) "Проверяю…" else "Проверить маршруты") }
            }
            diagnostics?.forEach { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = if ("ошибка" in line) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
        }

        Section("Кеш и загрузки") {
            // Ближайший вариант к сохранённому (раньше были и другие размеры)
            val sizeIndex = cacheSizes.indices.minBy { kotlin.math.abs(cacheSizes[it] - s.autoCacheMb) }
            SliderRow(
                "Авто-кеш: до ${formatMb(s.autoCacheMb.toLong())}",
                sizeIndex.toFloat(), 0f..(cacheSizes.size - 1).toFloat(), steps = cacheSizes.size - 2,
            ) { v -> update { it.copy(autoCacheMb = cacheSizes[v.toInt()]) } }
            usage?.let { (auto, downloads) ->
                val free = remember(usage) { runCatching { StatFs(context.cacheDir.path).availableBytes }.getOrDefault(0L) }
                Text(
                    "Занято кешем: ${formatMb(auto / 1_048_576)} · скачано: ${formatMb(downloads / 1_048_576)} · " +
                        "свободно на телефоне: ${formatMb(free / 1_048_576)}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = { confirmClear = ClearTarget.CACHE },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(Icons.Rounded.CleaningServices, null, Modifier.size(18.dp))
                    Text("Очистить кеш", Modifier.padding(start = 6.dp))
                }
                OutlinedButton(
                    onClick = { confirmClear = ClearTarget.DOWNLOADS },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                ) {
                    Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp))
                    Text("Удалить скачанное", Modifier.padding(start = 6.dp))
                }
            }
            Text(
                "Кеш — то, что вы просто слушали; он чистится сам. Скачанное — то, что вы скачали для офлайна.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        Section("Резервная копия") {
            Text(
                "Свои плейлисты, «Любимое», статистика и настройки — в один файл. Входы в аккаунты в копию не попадают: " +
                    "после восстановления войдите заново.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                    exportLauncher.launch("unison-backup-$date.json")
                }) { Text("Сохранить копию") }
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
                    Text("Восстановить")
                }
            }
        }

        Section("Поддержать", initiallyExpanded = true) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .border(BorderStroke(1.dp, Color(0x66FF5A63)), RoundedCornerShape(20.dp))
                    .clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.donationalerts.com/r/nick556655".toUri()))
                        }.onFailure {
                            Toast.makeText(context, "Не удалось открыть DonationAlerts", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Color(0x22FF5A63)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color(0xFFFF5A63))
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("Поддержать Unison", fontWeight = FontWeight.SemiBold)
                    Text("Донат через DonationAlerts", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Открыть DonationAlerts", tint = Color(0xFFFF5A63))
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .border(BorderStroke(1.dp, Color(0x664788F4)), RoundedCornerShape(20.dp))
                    .clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, "https://pay.cloudtips.ru/p/87298c71".toUri()))
                        }.onFailure {
                            Toast.makeText(context, "Не удалось открыть CloudTips", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Color(0x224788F4)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color(0xFF4788F4))
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("Поддержать Unison", fontWeight = FontWeight.SemiBold)
                    Text("Донат через CloudTips", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Открыть CloudTips", tint = Color(0xFF4788F4))
            }
        }

        Section("Обновления") {
            val updater = graph.updater
            val updateState by updater.state.collectAsStateWithLifecycle()
            ListItem(
                headlineContent = { Text("Unison ${updater.currentVersion}") },
                supportingContent = {
                    Text(
                        when (val u = updateState) {
                            UpdateState.Checking -> "Проверяю…"
                            UpdateState.UpToDate -> "У вас последняя версия"
                            is UpdateState.Available -> "Доступна версия ${u.release.version}"
                            is UpdateState.Downloading -> "Скачиваю ${(u.progress * 100).toInt()}%"
                            is UpdateState.Installing -> "Устанавливаю…"
                            is UpdateState.Failed -> u.message
                            UpdateState.Idle -> "Обновления приходят с GitHub: ${updater.repo}"
                        },
                    )
                },
                trailingContent = {
                    TextButton(onClick = { updater.check() }, enabled = updateState !is UpdateState.Checking) { Text("Проверить") }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }

        Section("О приложении") {
            Text(
                "Unison ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp).clickable {
                    secretTaps++
                    if (secretTaps >= 7) { secretTaps = 0; showPrivateAccount = true }
                },
            )
            Text(
                "Unison — личный клиент для Яндекс Музыки, ВКонтакте и YouTube. Использует неофициальные API: " +
                    "что-то может перестать работать после обновлений сервисов. Тексты песен — LRCLIB.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    confirmClear?.let { target ->
        val sizeMb = usage?.let { (auto, downloads) -> (if (target == ClearTarget.CACHE) auto else downloads) / 1_048_576 } ?: 0
        AlertDialog(
            onDismissRequest = { confirmClear = null },
            title = { Text(if (target == ClearTarget.CACHE) "Очистить кеш?" else "Удалить всё скачанное?") },
            text = {
                Text(
                    if (target == ClearTarget.CACHE) {
                        "Освободится ${formatMb(sizeMb)}. Скачанные треки останутся, а прослушанные будут заново загружаться из сети."
                    } else {
                        "Освободится ${formatMb(sizeMb)}. Скачанные треки перестанут играть без интернета — " +
                            "их придётся скачать заново. Сами плейлисты и «Любимое» не пострадают."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = null
                    scope.launch {
                        if (target == ClearTarget.CACHE) {
                            graph.engine.clearAutoCache()
                            graph.engine.notify("Кеш очищен")
                        } else {
                            val n = graph.engine.clearDownloads()
                            graph.engine.notify(if (n > 0) "Удалено скачанных треков: $n" else "Скачанное очищено")
                        }
                        usageReload++
                    }
                }) {
                    Text(
                        if (target == ClearTarget.CACHE) "Очистить" else "Удалить",
                        color = if (target == ClearTarget.DOWNLOADS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = null }) { Text("Отмена") } },
        )
    }
    if (showPrivateAccount) PrivateAccountDialog(onDismiss = { showPrivateAccount = false })
}

/** Раскрывающаяся категория настроек: заголовок со стрелкой, содержимое — по нажатию. */
@Composable
private fun Section(title: String, initiallyExpanded: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    Column {
        ListItem(
            headlineContent = { Text(title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) },
            trailingContent = {
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (expanded) "Свернуть" else "Развернуть",
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable { expanded = !expanded },
        )
        if (expanded) content()
    }
}

private fun formatMb(mb: Long) = if (mb >= 1024) "%.1f ГБ".format(mb / 1024.0) else "$mb МБ"

private fun openHapp(context: Context, link: String) {
    val intent = Intent(Intent.ACTION_VIEW, link.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        // Happ также подхватывает ссылку из буфера обмена
        copy(context, link)
        Toast.makeText(context, "Happ не открылся — ссылка скопирована, вставьте её в Happ", Toast.LENGTH_LONG).show()
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Happ routing", text))
    Toast.makeText(context, "Скопировано", Toast.LENGTH_SHORT).show()
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = { LiquidSwitch(checked = checked, onCheckedChange = onChange) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { onChange(!checked) },
    )
}

@Composable
private fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, onChange: (Float) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(title)
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

@Composable
private fun NavRow(title: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun AccountRow(title: String, account: String?, onLogin: () -> Unit, onLogout: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(account?.let { "Вы вошли: $it" } ?: "Не подключено") },
        trailingContent = {
            if (account != null) TextButton(onClick = onLogout) { Text("Выйти") }
            else Button(onClick = onLogin) { Text("Войти") }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
