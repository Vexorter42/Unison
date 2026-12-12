<div align="center">

<img src="docs/logo.png" width="112" alt="Unison logo" />

# Unison

**Яндекс Музыка, YouTube Music, SoundCloud, ВКонтакте и ваши файлы — в одном плеере.**<br/>
Моя волна, единый поиск, офлайн, синхронные тексты и Liquid Glass.

[![Release](https://img.shields.io/github/v/release/Vexorter42/Unison?style=flat-square&label=release&labelColor=0d0d10&color=7a4dff)](https://github.com/Vexorter42/Unison/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Vexorter42/Unison/total?style=flat-square&labelColor=0d0d10&color=4d71ff)](https://github.com/Vexorter42/Unison/releases)
[![Поддержать Unison на DonationAlerts](https://img.shields.io/badge/DonationAlerts-Поддержать%20Unison-F57D07?style=flat-square&logo=heart&logoColor=white)](https://www.donationalerts.com/r/nick556655)
[![Поддержать Unison на CloudTips](https://img.shields.io/badge/CloudTips-Поддержать%20Unison-4788F4?style=flat-square&logo=heart&logoColor=white)](https://pay.cloudtips.ru/p/87298c71)
![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=flat-square&labelColor=0d0d10&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.3-7f52ff?style=flat-square&labelColor=0d0d10&logo=kotlin&logoColor=white)
![Compose](https://img.shields.io/badge/Jetpack%20Compose-1.10-4285f4?style=flat-square&labelColor=0d0d10&logo=jetpackcompose&logoColor=white)
[![License](https://img.shields.io/badge/license-GPL--3.0-2ec4b6?style=flat-square&labelColor=0d0d10)](LICENSE)

[**Скачать APK**](https://github.com/Vexorter42/Unison/releases/latest) · [Возможности](#возможности) · [Установка](#установка) · [VPN и Happ](#vpn-и-happ) · [Сборка](#сборка-из-исходников)

<br/>

<table>
  <tr>
    <td><img src="docs/screenshots/home.jpg" width="200" alt="Главная" /></td>
    <td><img src="docs/screenshots/player.jpg" width="200" alt="Плеер" /></td>
    <td><img src="docs/screenshots/library.jpg" width="200" alt="Медиатека" /></td>
    <td><img src="docs/screenshots/settings.jpg" width="200" alt="Настройки" /></td>
  </tr>
  <tr align="center">
    <td><sub><b>Моя волна</b></sub></td>
    <td><sub><b>Плеер</b></sub></td>
    <td><sub><b>Медиатека</b></sub></td>
    <td><sub><b>11 палитр</b></sub></td>
  </tr>
</table>

</div>

---

## Возможности

| | |
|---|---|
| **Моя волна** | Рекомендации Яндекса с настроением и характером. Лайки и пропуски уходят в Яндекс и учат волну |
| **Единый поиск** | Ищет треки и авторов в разных сервисах; близкие совпадения поднимаются выше. История запросов и выбор одного из исполнителей |
| **Умная замена** | Нет подписки, трек удалён или недоступен в регионе — играет копия из другого сервиса |
| **Микс в волне** | По желанию подмешивает похожие треки с YouTube в Мою волну |
| **Радио по треку** | Бесконечное «похожее» от любой песни из любого сервиса |
| **Любимое Unison** | Свой плейлист лайков: можно взять за основу любой плейлист, а в Яндекс или YouTube лайки уходят только по кнопке |
| **Аккаунт YouTube Music** | Ваши лайки, плейлисты и загруженные песни |
| **Файлы на телефоне** | MP3, FLAC и другие файлы — в той же медиатеке, поиске и плейлистах |
| **Свои плейлисты** | Треки из любых сервисов в одном плейлисте + плейлисты Яндекса, YouTube и ВК |
| **Перенос** | Перед сохранением можно проверить найденные совпадения, выбрать другой вариант или пропустить трек |
| **Синхронизация для друзей** | Закрытые аккаунты и личная копия медиатеки на сервере Unison; в окне аккаунта виден результат, а запуск синхронизации можно отключить |
| **Ссылки** | «Поделиться» плейлистом или треком и открыть в Unison ссылку из Яндекса, YouTube или ВК |
| **Офлайн** | Авто-кеш и скачивание доступных треков; карточки плейлистов показывают размер и позволяют удалить их, сохраняя общие файлы. SoundCloud и HLS-потоки доступны онлайн |
| **Переходы и очередь** | Кроссфейд с настройкой длительности, управление очередью и её восстановление с позицией после запуска |
| **Тексты** | Синхронные тексты песен с автопрокруткой, тап по строке — перемотка |
| **Статистика** | Минуты, топ треков и исполнителей, «Итоги года» и полная история прослушивания с датами и повторами |
| **Мелочи** | Плавные переходы, таймер сна, эквалайзер, выбор качества, управление с экрана блокировки |
| **Резервная копия** | Свои плейлисты, «Любимое», статистика и настройки — в один файл |
| **OTA** | Приложение само находит новую версию на GitHub и обновляется |

### Liquid Glass

Тема в духе iOS 26 — включается одной кнопкой-каплей на главной:

- **настоящее стекло** с преломлением и бликами у плавающего бара и мини-плеера — сквозь них видно контент;
- **пузырь-индикатор** в баре перетекает между вкладками: в полёте вытягивается, на месте «оседает» пружиной;
- **переключатели-капли**: при нажатии бегунок раздувается и становится прозрачной линзой;
- **живой фон** из медленно плавающих цветных пятен, **11 палитр** на выбор — или **цвета из обложки** текущего трека;
- плеер **смахивается вниз** в мини-плеер, обложка в мини-плеере крутится как пластинка.

Дизайн вдохновлён [Liner](https://github.com/tryliner/desktop): цвет экрану даёт обложка, а вся обвязка — нейтральное стекло.

## Установка

1. Скачайте `Unison-x.y.z.apk` из [последнего релиза](https://github.com/Vexorter42/Unison/releases/latest).
2. Откройте файл на телефоне и разрешите установку из этого источника.
3. Настройки → **Аккаунты** → войдите в Яндекс и/или ВКонтакте.

Дальше обновления приходят сами: приложение раз в 12 часов проверяет GitHub Releases и предлагает обновиться (или вручную: Настройки → Обновления → «Проверить»).

> **Яндекс Музыка:** полные треки — с подпиской Плюс. Без неё Яндекс отдаёт превью, и Unison автоматически играет трек с YouTube.
>
> **ВКонтакте:** доступен альтернативный неофициальный вход без Kate Mobile. Логин, пароль и код подтверждения вводятся в Unison и отправляются ВК; пароль не сохраняется, а токен сессии защищён Android Keystore. ВК может ограничивать доступ к аудио; HLS-потоки воспроизводятся онлайн и не скачиваются.

## VPN и Happ

Нужно, чтобы Яндекс и ВК шли напрямую, а YouTube — через VPN? Лучший способ — правило маршрутизации в самом [Happ](https://www.happ.su):

1. Настройки → **Сеть и VPN** → **«Добавить в Happ»**.
2. В Happ переподключитесь к серверу.

Профиль отправляет `geosite:yandex`, `geosite:vk`, `geosite:category-ru` и российские IP напрямую, а YouTube и Google — через туннель. Работает для всего телефона.

<details>
<summary>Запасной вариант, если Happ не даёт добавить профиль (JSON-подписка)</summary>

1. В Happ: Настройки → Расширенные → «Разрешить LAN-подключения» — появится SOCKS5-порт (обычно `10808`).
2. Исключите Unison из VPN, если в вашей версии Happ есть раздельное туннелирование по приложениям.
3. В Unison включите «YouTube через прокси» с адресом `127.0.0.1` и этим портом.
4. «Проверить маршруты» покажет, как идёт каждый сервис.

</details>

## Архитектура

```mermaid
flowchart LR
    UI["Jetpack Compose UI<br/>Liquid Glass"] --> Engine["PlaybackEngine<br/>ExoPlayer · кеш · волна · статистика"]
    UI --> Search["SearchRepository<br/>склейка дублей"]
    Engine --> Resolver["StreamResolver<br/>mh://ya|vk|yt → URL"]
    Resolver -->|"не играет?"| Fallback["замена из другого сервиса"]
    Search & Resolver --> Router["NetworkRouter<br/>прокси / мимо VPN"]
    Router --> Y["Яндекс Музыка"]
    Router --> V["ВКонтакте"]
    Router --> T["YouTube<br/>NewPipe Extractor"]
```

Треки в плеере имеют адрес вида `mh://ya/123:456`, а ссылка на файл получается в момент воспроизведения. Поэтому кеш хранится по стабильному ключу, скачанное играет без интернета, а замена источника происходит прозрачно для плеера.

<details>
<summary>Структура проекта</summary>

```
app/src/main/java/com/musichub/
├── yandex/      API Яндекс Музыки: поиск, лайки, плейлисты, Моя волна
├── vk/          API ВКонтакте (аудио)
├── youtube/     YouTube через NewPipe Extractor
├── search/      объединённый поиск и сопоставление треков между сервисами
├── playback/    плеер (Media3), кеш, загрузки, замена источника, эквалайзер
├── net/         маршрутизация трафика по сервисам, профиль для Happ
├── lyrics/      тексты (LRCLIB)
├── transfer/    перенос плейлистов
├── update/      OTA-обновления через GitHub Releases
├── data/        настройки и база: статистика, свои плейлисты, загрузки
└── ui/          экраны, Liquid Glass, свои иконки
```

</details>

## Сборка из исходников

Нужны JDK 17+ и Android SDK 36.

```bash
git clone https://github.com/Vexorter42/Unison.git
cd Unison
./gradlew assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

Для альтернативного входа ВК сборке нужен параметр клиента в игнорируемом `local.properties` под ключом `vk.testClientSecret`. Без него этот способ входа недоступен. Параметр включается в APK, поэтому любой получатель сборки может его извлечь; не используйте здесь личные пароли или токены аккаунтов.

### Выпуск обновления

Релизы подписываются одним ключом — иначе OTA-обновление не встанет поверх. Ключ хранится вне репозитория, путь и пароли — в `keystore.properties` или в файле, путь к которому задан переменной `UNISON_SIGNING_CONFIG`:

```properties
storeFile=C:/path/to/unison-release.jks
storePassword=…
keyAlias=unison
keyPassword=…
```

Затем одна команда поднимает версию, собирает подписанный APK и публикует GitHub Release:

```bash
./scripts/release.sh 0.3.0 "Что нового в этой версии"
```

## Стек

[Kotlin](https://kotlinlang.org) · [Jetpack Compose](https://developer.android.com/compose) · [Media3 ExoPlayer](https://developer.android.com/media/media3) · [Room](https://developer.android.com/training/data-storage/room) · [OkHttp](https://square.github.io/okhttp/) · [Coil](https://coil-kt.github.io/coil/) · [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) · [Kyant Backdrop (Liquid Glass)](https://github.com/Kyant0/AndroidLiquidGlass) · [LRCLIB](https://lrclib.net)

## Дисклеймер

Unison — неофициальный личный проект и не связан с Яндексом, VK или Google. Он использует неофициальные API, поэтому после обновлений сервисов что-то может перестать работать. Музыку вы слушаете со своих аккаунтов и подписок; приложение не распространяет контент.

## Лицензия

[GPL-3.0](LICENSE) — так же, как у [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), на котором работает YouTube.
