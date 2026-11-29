# AyuRust beta readiness

Статус: engineering-часть в основном готова, публикация и физическая приёмка
остаются за владельцем. Это чек-лист фактов, а не обещание даты релиза.

## Сводка

| Область | Статус | Доказательство |
|---|---|---|
| Rust storage migrations | PASS | `cargo test -p ayu-storage`: 48 passed, включая v1→latest, v17→18 `media_waveform` и v18→19 hot-path indexes |
| Settings backup/restore | PASS | `SettingsBackupTest`: 18/18 на `emulator-5560` (E10); атомарный отказ, приватные ключи исключены, roundtrip типов |
| arm64 release build | PASS | `:app:assembleRelease :app:assembleDebug -Payu.buildRust=true -Payu.abiSplits=true -Payu.apiId=0 -Payu.apiHash=` → BUILD SUCCESSFUL |
| arm64 split APK | EVIDENCE | `app-arm64-v8a-release-unsigned.apk` 53,448,953 B; signed debug key 53,499,044 B |
| Signature | EVIDENCE | `apksigner verify` v2/v3 = true (debug key); release keystore отсутствует |
| ABI purity | EVIDENCE | split APK содержит только `lib/arm64-v8a/`; `libayu_ffi.so` ELF64 AArch64 |
| Universal/x86_64 artifacts | EVIDENCE | universal release unsigned 94,311,809 B, signed 94,365,996 B; x86_64 release 55,775,436 B; debug universal 116,367,814 B |
| Universal smoke | PASS | signed universal APK установлен и запущен на x86_64-эмуляторе без FATAL/UnsatisfiedLinkError/SQLiteException |
| Local CI equivalent | PASS | `:core:data` 72, `:app` 279, `:feature:chats` 617, lint app/chats/core-ui 0 errors; BUILD SUCCESSFUL |
| CI unit/lint coverage | PASS | workflow расширен тестами app/chats/core-data и lint app/chats/core-ui |
| CI release signing | BLOCKED (owner) | нет release keystore и `android/keystore.properties`; example есть |
| Physical arm64 install | BLOCKED (owner) | проверка split APK на реальном устройстве ещё не выполнена |
| Update URL/channel | BLOCKED (owner) | нужен выбранный канал, URL и подпись того же ключа |
| Play/upload | BLOCKED (owner) | нет release keystore, Play Console и решения о публикации |

## Engineering checks

### Rust

```powershell
cargo test -p ayu-storage
cargo fmt --all -- --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace
```

Ожидание: 46 storage-тестов, миграции v1→latest и v17→18 проверены;
`media_waveform` присутствует после миграции.

### Android unit/lint (CI)

```powershell
cd C:\AyuRust\android
.\gradlew --no-daemon :core:data:testDebugUnitTest :app:testDebugUnitTest `
  :feature:chats:testDebugUnitTest :app:lintDebug :feature:chats:lintDebug `
  :core:ui:lintDebug -Payu.apiId=0 -Payu.apiHash=
```

### Release artifacts

```powershell
cd C:\AyuRust\android
.\gradlew --no-daemon :app:assembleRelease :app:assembleDebug `
  -Payu.buildRust=true -Payu.abiSplits=true -Payu.apiId=0 -Payu.apiHash=
```

Результаты (unsigned release):

| Artifact | Bytes |
|---|---|
| `app-arm64-v8a-release-unsigned.apk` | 53,448,953 |
| signed arm64 (debug key) | 53,499,044 (SHA-256 `1E20A1C7…53FDEE`) |
| universal release unsigned | 94,311,809 |
| x86_64 release | 55,775,436 |
| universal debug | 116,367,814 |

Подпись debug-ключом и проверка:

```powershell
apksigner sign --ks debug.keystore --out AyuRust-arm64-debugkey.apk `
  app-arm64-v8a-release-unsigned.apk
apksigner verify --verbose --print-certs AyuRust-arm64-debugkey.apk
```

`apksigner verify` для v2/v3: `true`. Debug key SHA-256 (начало):
`d7788ece…`. Release keystore не создавался; `android/keystore.properties`
отсутствует, в репозитории только example.

### ABI и установка

```powershell
unzip -l app-arm64-v8a-release-unsigned.apk | Select-String "lib/"
# только lib/arm64-v8a/...
llvm-readelf -h lib/arm64-v8a/libayu_ffi.so
adb install -r app-arm64-v8a-release-unsigned.apk
adb uninstall com.ayurust.app.debug   # debug suffix, если ставился debug
```

Установка на физический arm64 — gate владельца; эмулятор x86_64 для arm64
APK не доказательство.

### Backup/restore

`SettingsBackupTest` (18/18, `emulator-5560`, E10) покрывает экспорт/импорт,
roundtrip типов, атомарный отказ при ошибке и исключение приватных ключей.
Повторить:

```powershell
adb -s emulator-5560 shell am instrument -w -r `
  -e class com.ayurust.app.SettingsBackupTest `
  com.ayurust.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

### CI

`.github/workflows/ci.yml` запускает:

1. Rust fmt, clippy, workspace tests;
2. Android setup;
3. `:core:data:testDebugUnitTest`, `:app:testDebugUnitTest`,
   `:feature:chats:testDebugUnitTest`, lint app/chats/core-ui;
4. `:app:assembleDebug -Payu.buildRust=true`.

CI не содержит секретов и не подписывает release; release CI без ключа не
собирает подписанный артефакт.

## Build presets

| Property | Назначение |
|---|---|
| `ayu.versionCode` / `ayu.versionName` | версия APK и manifest |
| `ayu.apiId` / `ayu.apiHash` | Telegram credentials; пустые → setup screen |
| `ayu.buildRust` | собрать `libayu_ffi.so` |
| `ayu.abiSplits` | per-ABI APK вместо universal |
| `ayu.updateUrl` | URL JSON-манифеста обновлений |

ABI filters: `arm64-v8a`, `x86_64`.

## Owner-only gates

1. Создать release keystore, сохранить вне репозитория в защищённом хранилище,
   заполнить `android/keystore.properties` локально (не коммитить).
2. Подписать release APK, проверить `apksigner verify` v2/v3 и SHA-256.
3. Установить arm64 split на физическое устройство, проверить запуск,
   звонки/медиа/фон и отсутствие x86-библиотек.
4. Выбрать канал обновлений, `ayu.updateUrl` и хостинг manifest+APK; подпись
   должна совпадать с установленной.
5. Решить вопрос Play Console/публикации и добавить CI-секреты только в
   защищённом окружении (никогда не печатать).
6. Перегенерировать baseline profile и performance evidence на физическом
   устройстве.

## Ограничения

- Все release-цифры — unsigned или debug-key, не production-подпись.
- Проверка подписи выполнялась на debug key; release key ещё не существует.
- Android-тесты/E10 сняты на эмуляторе; физический arm64 не проверен.
- CI-скрипт подготовлен, но полный прогон на GitHub Actions не выполнялся в
  этом инкременте.
- Публикация, Play, update channel и юридические решения не входят в код.
