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
- Rust benchmark (host): seed 500 chats + 10k messages — 212.4 ms; 10 страниц
  диалогов — 0.95 ms; 10 страниц сообщений — 0.89 ms; 1000 вставок — 18.8 ms;
  поиск — 1.12 ms; 100× `quick_check` — 308.6 ms.

DB benchmark снят на хосте, не на Android; seeded 500-dialog БД на устройстве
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
