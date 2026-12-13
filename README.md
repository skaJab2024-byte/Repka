# Tor VPN Bridge (Android)

Приложение для Android: системный VPN-туннель (VpnService), через который весь трафик устройства
идёт в Tor. Поддерживает подключение через мосты (bridges) с pluggable-транспортами
**obfs4 / webtunnel / snowflake**.

## Возможности

- **Вкладки**: Подключение / Статистика / Приложения / Настройки (нижняя навигация).
- **Статистика трафика**: живой график скорости (загрузка/отдача), скорость в секунду, объём за сессию и суммарно.
- **Туннелирование по приложениям**: белый список (через VPN — только выбранные) или чёрный список (выбранные идут мимо VPN).
- **Выбор метода маскировки трафика (анти-DPI)**: прямой Tor, obfs4, webtunnel (маскировка под обычный HTTPS-трафик —
  лучший вариант для мобильных сетей, где DPI режет Tor), snowflake.
- **Автоотключение VPN**: если процесс Tor умирает или отключается — Android VPN-соединение закрывается автоматически
  (трафик не остаётся без защиты).
- **Остановка VPN при закрытии приложения** (тумблер в настройках).
- **Мосты**: вставка строк obfs4/webtunnel/snowflake, автофильтрация по выбранному транспорту, живой прогресс
  bootstrap-хендшейка в цветной карточке статуса.

## Как это работает

```
[приложения устройства]
        │ tun (VpnService, routes 0.0.0.0/1 + 128.0.0.0/1)
        ▼
[hev-socks5-tunnel]  ── mapdns: локальный DNS → фейковые IP, имена передаются дальше
        │ SOCKS5 (TCP)
        ▼
[Tor (libtor.so) :9050]  ── опционально через IPtProxy (obfs4/snowflake) :auto
        ▼
[сеть Tor]
```

- **Tor** запускается как процесс из `libtor.so` (библиотека `info.guardianproject:tor-android`),
  управление — по control port 9051 с cookie-аутентификацией (`TorController`).
- **Мосты**: строки мостов вставляются в сгенерированный `torrc`; транспорт obfs4/snowflake
  поднимается внутри процесса через `IPtProxy.Controller` (`TorController.startPluggableTransports`).
- **VPN-туннель**: `TunnelVpnService` создаёт tun-интерфейс и передаёт его дескриптор
  `hev-socks5-tunnel` (tun2socks), который направляет TCP-сессии в локальный SOCKS5-порт Tor.
- **DNS**: в tun прописан фиктивный DNS `198.18.0.2` (mapdns из hev-socks5-tunnel) — имена хостов
  не резолвятся на устройстве, а передаются в Tor через SOCKS5 (домены не утекают провайдеру).
- **Защита от петли**: собственный пакет исключён из VPN через `addDisallowedApplication`, поэтому
  исходящие соединения самого Tor идут напрямую в сеть.

## Структура

```
app/src/main/java/dev/torbridge/vpn/
├── MainActivity.kt      # ViewPager2 + нижняя навигация (4 вкладки)
├── ConnectFragment.kt   # статус, мосты, выбор транспорта
├── StatsFragment.kt     # статистика трафика + график скорости
├── AppsFragment.kt      # белый/чёрный список приложений
├── SettingsFragment.kt  # автоостановка VPN, версия, настройки Android VPN
├── SpeedGraphView.kt    # кастомный график скорости
├── TorBridgeApp.kt      # Application + TrafficMonitor (общий счётчик трафика)
├── TorController.kt     # libtor.so + torrc + control port + плагины транспорта
└── TunnelVpnService.kt  # VpnService + hev-socks5-tunnel (tun2socks) + фильтр приложений
```

## Сборка

Проект уже собран: `app/build/outputs/apk/debug/app-debug.apk` (debug-подпись, ставится на устройство
напрямую, если разрешена установка из неизвестных источников).

Для самостоятельной пересборки нужны JDK 17 и Android SDK (platform 34, build-tools 34):

1. `hev-socks5-tunnel-2.21.0.aar` уже лежит в `app/libs/` (скачан с
   https://github.com/heiher/hev-socks5-tunnel/releases).
2. Собери APK:

   ```bash
   ./gradlew :app:assembleDebug
   # результат: app/build/outputs/apk/debug/app-debug.apk
   ```

3. В `local.properties` укажи путь к своему SDK: `sdk.dir=/path/to/android-sdk`.

Требования сборки: AGP 8.5.2, Gradle 8.14 (wrapper в комплекте), Kotlin 2.3.0, compileSdk 34,
minSdk 29 (Android 10+, ограничение hev-socks5-tunnel).

## Где взять мосты

- Официальный сайт мост-браузера: https://bridges.torproject.org (выбери obfs4)
- Бот @GetBridgesBot в Telegram: отправь `/bridges`

## Известные ограничения

- UDP-трафик (например, QUIC/HTTP3) через Tor не проходит: Tor работает только с TCP. Приложения автоматически
  переключаются на TCP. Блокировка UDP в tun также защищает от утечек WebRTC.
- IPv6-маршруты добавлены, чтобы не было утечек, но реальный исходящий трафик всё равно идёт
  через IPv4-сеть Tor.
- Android 13+: подтвердить разрешение на уведомления (запрашивается автоматически).
- Приложение-образец: перед использованием сверь практики безопасности Tor
  (https://community.torproject.org/) — особенно отсутствие утечек DNS в целевых сценариях.
