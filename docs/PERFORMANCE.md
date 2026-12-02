# Performance measurements

All numbers below come from the `ayutest` emulator (x86_64, API 35, software
GPU, headless, 1080×2400). They are useful for detecting regressions and for
comparing before/after on the same machine, but they do **not** predict a
physical phone: the emulator uses SwiftShader for rendering and its CPU is the
host CPU. The target numbers in the plan are goals for a device run.

## Environment

* Build: 0.1.14 code with the 2026-12-02 dialog/draft/sticker fixes
  (`versionCode 15`, signed test build installed with `adb install -r`).
* Emulator: `ayutest`, `-gpu swiftshader_indirect -no-window -no-audio`.
* Method: `adb shell am start -W` after `am force-stop` (cold) or `KEYCODE_HOME`
  (warm), three runs each; `dumpsys meminfo` after launch; `dumpsys gfxinfo`
  reset, five full-height list swipes, then the stats.

## Results (2026-12-02)

| Metric | Result |
|---|---|
| Cold start (TotalTime) | 802 / 755 / 799 ms (median 799) |
| Warm start (TotalTime) | 835 / 183 / 141 ms (the first run reattached the activity; median 183) |
| PSS after launch | 76,650 KiB (≈74.9 MiB) |
| RSS after launch | 180,504 KiB |
| Native heap | 40,740 KiB |
| Java heap | 6,368 KiB |
| Frames sampled (5 swipes) | 86 |
| Janky frames | 27 (31.4%) |
| Frame time p50 / p90 / p95 / p99 | 30 / 46 / 53 / 69 ms |
| Missed vsync | 2 |
| Slow UI thread | 8 |
| Slow issue draw commands | 27 |

The independent 0.1.14 report previously recorded cold 1887 ms, PSS ≈74 MiB and
77.59% janky frames on a small 58-frame sample. The cold-start and jank figures
improved, but the samples and the emulator state differ; treat this as a
same-machine checkpoint, not a proven optimization.

## Observations

* Cold start is now below the 1 s target on this emulator and is dominated by
  process start plus the first SQLite page, not by a network wait (the list is
  cache-first).
* Jank remains draw-command bound (`Slow issue draw commands` = the number of
  janky frames), which is expected with SwiftShader; the UI thread itself was
  slow in 8 frames.
* PSS is stable across launches; there is no evidence of a leak in this short
  run. A 30-minute foreground/background soak is still required (no device).

## Open measurements

* Physical device cold/warm start, 120 Hz frame pacing and memory under a real
  GPU.
* 10k-dialog account: first-page time, `loadMore` time, full-cache search.
* Media playback memory with the ExoPlayer pool saturated.
* Camera pipeline: open/switch latency, 30 fps stability, A/V skew — see
  `docs/CAMERA_ARCHITECTURE.md`.
