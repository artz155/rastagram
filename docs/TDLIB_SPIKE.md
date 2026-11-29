# TDLib spike (этап 0)

Цель этапа — не менять продукт, а получить три цифры и один факт:

1. сколько добавляет APK официальная библиотека Telegram;
2. сколько памяти процесс занимает в трёх состояниях;
3. как быстро открывается чат и уходит сообщение;
4. работает ли на устройстве вход/чаты/отправка через TDLib.

Решение о миграции принимается по этим цифрам, а не по ожиданиям.

## Что собрано

| Компонент | Значение |
|---|---|
| TDLib | `tdlib/td`, коммит `1b9efe84d6e9a2e2f6eadeeea32b0726d2b8c25d` (2026-11-23) |
| Интерфейс | JSON (`-DTD_ANDROID_JSON=ON`, `libtdjson.so`) |
| ABI | `arm64-v8a` (spike), API 26, `c++_static` |
| NDK | 27.2.12479018 |
| CMake / Ninja | 3.30.5 из Android SDK |
| OpenSSL | 1.1.1w, статически, `no-shared no-tests` |
| Размер `libtdjson.so` | 17.96 МБ (stripped), 17.13 МБ внутри APK |
| Прирост debug APK | 81.73 → 98.88 МБ (+17.13 МБ), только `arm64-v8a` |
| Выравнивание сегментов | `0x4000` (16 КБ) — проверено `llvm-readelf -l` |
| Хост-инструменты | gperf 3.3 (MSYS2), MinGW clang для генерации TL |

`libtdjson.so` копируется в `app/build/tdlibJniLibs/arm64-v8a/` только для debug
и только при `-Payu.tdlibSpike=true`; в репозиторий бинарник не попадает.

### Как пересобрать

```powershell
# 1. OpenSSL для Android (один раз)
powershell -ExecutionPolicy Bypass -File .tools\build-openssl-android.sh

# 2. TDLib (один раз, ~20-40 минут)
powershell -ExecutionPolicy Bypass -File .tools\build-tdlib-android.sh

# 3. APK со spike-экраном
cd android
.\gradlew.bat --no-daemon :app:assembleDebug `
  -Payu.buildRust=true -Payu.tdlibSpike=true `
  -Payu.apiId=<id> -Payu.apiHash=<hash>
```

Запуск экрана:

```powershell
adb shell am start -n com.ayurust.app/.debug.TdSpikeActivity
```

На экране: «Старт» → номер → код → пароль 2FA (если есть) → «Чаты» → тап по
чату отправляет тестовое сообщение. Внизу — лог и текущий PSS процесса.

## Что измерить

### 1. Размер APK

```powershell
# без TDLib
.\gradlew.bat :app:assembleDebug -Payu.buildRust=true "-Payu.apiId=0" "-Payu.apiHash="
(Get-Item app\build\outputs\apk\debug\app-debug.apk).Length

# со spike
.\gradlew.bat :app:assembleDebug -Payu.buildRust=true -Payu.tdlibSpike=true ...
```

Ожидание: прирост в основном за счёт одного `libtdjson.so` на ABI.

### 2. Память

Три состояния, по 15 минут в каждом, приложение в фоне:

```powershell
adb shell dumpsys meminfo com.ayurust.app | Select-String "TOTAL PSS"
```

- открытый чат (TDLib готов, история загружена);
- список чатов (чат закрыт);
- свёрнуто 15 минут (`input keyevent KEYCODE_HOME`).

Записать `TOTAL PSS`, `Java Heap`, `Native Heap` для каждого состояния.
Целевой ориентир для приёмки: свёрнутый процесс не растёт во времени и не
превышает разумный бюджет на фоне (ориентир — не более ~150 МБ PSS; цифра
уточняется по факту).

### 3. Скорость

- время от «Старт» до `authorizationStateReady` при уже сохранённой сессии;
- время от `getChats` до списка с заголовками;
- RTT `sendMessage` (показывает экран — `RTT: N мс`);
- время открытия чата в штатном приложении до/после (сравнивать на одном устройстве).

## Ограничения spike

- Только `arm64-v8a`; x86_64/эмулятор не собирались.
- Интерфейс JSON, не Java: Java-биндинги (`TdApi.java`) не генерировались.
- OpenSSL 1.1.1w снят с поддержки — перед релизом обязателен переход на 3.5 LTS
  (сборка статическая, API TDLib не меняется).
- Выравнивание 16 КБ под Android 15+: проверено на собранной библиотеке
  (`LOAD ... Align 0x4000`). При обновлении TDLib проверку повторить.
- Собран только `arm64-v8a`; на x86_64/эмуляторе spike-код упадёт на загрузке
  библиотеки — это ожидаемо.
- UI-экран — debug-only, в релиз не попадает; в нём нет обработки всех
  состояний авторизации (только телефон/код/2FA).
- Никаких сетевых запросов, кроме самого TDLib; ключи API берутся из
  `BuildConfig`, в логи не пишутся.

## Лицензии

TDLib — Boost Software License 1.0; OpenSSL — Apache 2.0; обе совместимы с
GPL-3.0-or-later. При распространении APK нужны уведомления об авторских правах
TDLib и OpenSSL.

## Критерий завершения этапа

Получены и записаны: прирост APK, три значения PSS, RTT отправки, время до
готовности сессии; вход и отправка подтверждены на устройстве. После этого
фиксируется решение: миграция на TDLib (этапы 1–6 из плана) или продолжение на
grammers с точечным закрытием пробелов.
