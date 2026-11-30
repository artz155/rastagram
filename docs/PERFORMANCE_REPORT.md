# Отчёт по производительности AyuRust

Статус: снятые данные на эмуляторе. Это **не** reference device и не
Macrobenchmark-отчёт.

## Условия

- Android 15, эмулятор x86_64, 2.5 GB RAM, GPU SwiftShader (software Vulkan).
- Benchmark/release сборки: non-debuggable, minify off.
- Macrobenchmark на эмуляторе отклоняется (`EMULATOR`), поэтому jank и старт
  нельзя сравнивать с физическим устройством.
- Данные ниже — единичная серия; разброс означает шум эмулятора, а не
  статистически значимый выигрыш.

## Cold start (am start -S -W)

| Сборка | Замеры, ms | Медиана |
|---|---|---|
| benchmark | 1671, 1778, 1740, 1792, 1899 | 1778 |
| release + profile до compile | 1409, 1751, 1701, 1633, 1927 | 1701 |
| release + profile после speed-profile | 1595, 1671, 1537, 1367, 1490 | 1537 |

Вывод: на эмуляторе профиль показывает ~1701 → ~1537 ms, но разброс
(1367–1671 ms) сопоставим с эффектом. Нужен физический девайс.

## Warm start

136, 173, 141, 139, 136 ms (медиана 139 ms).

## Память (PSS / RSS)

| Сценарий | PSS | RSS |
|---|---|---|
| release login | 33–40 MB | 133–138 MB |
| benchmark login | 52.75 MB | 151 MB |
| debug ChatScrollHarness, 150 чатов | 159 MB | 262 MB |

Debug-цифры включают harness/Compose-инструментацию и не являются бюджетом
релиза.

## Jank (debug harness, 150 чатов, 8 свайпов)

- 176 кадров, 102 janky (57.95%).
- 50th 48 ms, 90th 85 ms, 95th 93 ms, 99th 150 ms.
- Missed vsync 41, slow UI thread 94, slow draw 100.

Это SwiftShader-эмулятор; цифры не доказывают поведение на физическом GPU.

## Background idle 180 s

- 180 s idle: 0 alarms для `com.ayurust`, 0 wake locks, нет запущенных jobs.

## База данных

- После старта: `ayurust.db` 13 страниц × 4096 B (~53 KB), WAL, 0 messages,
  0 chats.
- Rust benchmark (host, после оптимизации v19): seed 500 chats + 10k messages —
  75 ms; 10 страниц диалогов — <1 ms; 10 страниц сообщений — <1 ms; 1000 вставок —
  8.6 ms; поиск — <2 ms. Предыдущая серия до индексов: 179 ms seed, 17.3 ms
  вставки; разница объясняется keyset-пагинацией, кэшем statements и
  индексами `idx_messages_chat_sent_at` / `idx_messages_deleted`.
- DB benchmark снят на хосте, не на Android; seeded 500-dialog БД на устройстве
  не проверялась.

## Baseline profile

- 833 app rules собраны вручную: `SKIP_FILE`, clear app profiles,
  speed-profile, `SAVE_PROFILE`, `pm dump-profiles` из benchmark build.
- Файл: `android/app/src/main/baseline-prof.txt`.
- В APK: `baseline.prof` 8011 B (+539 B к прежним 7450 B), `baseline.profm`
  1093 B.
- Проверка `profgen dumpProfile` (strict, с mapping) вернула 11 579 HRF-строк,
  включая `MainActivity`/`AyuAppKt`: профиль реально попал в release APK.
- Профиль применён через `cmd package compile -m speed-profile`.
- Это startup/HRF профиль, не полный Macrobenchmark journey. На физическом
  устройстве его нужно перегенерировать и проверить.

## 2026-11-30 recheck

- Release 0.1.4 (event callback + cache-first + profile galleries), five valid
  COLD starts: 929, 901, 904, 912, 889 ms, median 904 ms.
- Warm starts: 94, 96, 134, 74, 104 ms, median 96 ms.
- PSS 38,292 kB; RSS 131,048 kB.
- Idle 30 s: 0 alarms, 0 wake-lock lines, 0 running job lines for the package.
- The jank section is invalid on the login screen (0 frames recorded); run it on
  a seeded chat harness instead. `measure-performance.ps1` now force-stops the
  package and rejects a non-COLD launch state instead of reporting 0 ms; grant
  POST_NOTIFICATIONS once before a release-install series or the permission
  dialog becomes the launched activity.
- No new physical-device evidence. The next meaningful P00 result requires the
  owner's Redmi Note 13 Pro+ and a seeded account.

## 2026-11-30 0.1.7 recheck

- Release 0.1.7 universal, five COLD starts after granting POST_NOTIFICATIONS:
  920, 1023, 952, 963, 947 ms, median 952 ms.
- Warm starts: 154, 164, 51, 136, 75 ms, median 136 ms.
- Update install: 0.1.7 over 0.1.6 (both signed with the same test key) kept
  `firstInstallTime` 2026-11-30 08:14:34 and the app data directory; `versionCode`
  changed 7 → 8. The emulator has no authenticated account, so this proves data
  preservation, not a logged-in session.
- PSS on this build is still measured on the login screen only. It must not be
  quoted as the authorized-app budget: chats, media, plugins and animated sticker
  decoders were not loaded. 38.3 MB remains a startup baseline, not a final PSS.

## Ограничения


- Нет физического устройства; startup > бюджета 500 ms на эмуляторе.
- Jank p95 нестабилен (software rendering).
- Нет seeded 500-dialog DB на устройстве.
- DB benchmark host-only.
- Baseline validation ограничена одним startup-сценарием.

## Воспроизведение

```powershell
adb install -r benchmark.apk
adb shell am start -S -W -n com.ayurust.app/.MainActivity
adb shell dumpsys meminfo com.ayurust.app
adb shell dumpsys gfxinfo com.ayurust.app reset
adb shell input swipe 540 1600 540 600 120   # повторить 8 раз
adb shell dumpsys gfxinfo com.ayurust.app
adb shell dumpsys alarm
adb shell dumpsys power
adb shell dumpsys jobscheduler
adb shell cmd package compile -m speed-profile -f com.ayurust.app
```

Автоматизация: `scripts/measure-performance.ps1 -Serial emulator-5560
-Package com.ayurust.app -Runs 5` (JSON+Markdown в `tmp/performance`).
