# Проект звонков AyuRust

Статус: design + pure-Kotlin state machines. Реализации сигналинга, медиа, UI и
разрешений в этом инкременте нет. Любые цифры сроков ниже — оценки для
планирования, а не обязательства.

## 1. Scope

### Входит

- 1:1 аудиозвонки: исходящий, входящий, принятие, отклонение, завершение,
  повторное подключение, mute/speaker, длительность.
- Групповые звонки и видеочаты (мегагруппы/каналы): join/leave, список
  участников, локальный mute, восстановление соединения, лимит участников.
- MTProto signaling, выбор media transport, NAT/relay, аудио- и видеотреки.
- Foreground service, audio focus, runtime permissions, состояния UI.

### Не входит в первый прототип

- Запись звонков, транскрипция, шумоподавление на ML.
- Демонстрация экрана и совместный просмотр.
- Звонки в secret chats (в Telegram их нет), SIP/PSTN-шлюзы.
- Плагинные хуки на звонки, кастомные эффекты, эмодзи-анимации.
- Полная замена системного аудиостека и собственный кодек.

## 2. MTProto signaling

### 1:1

1. Инициатор: `phone.requestCall` с `inputUser`, `random_id`, `g_a_hash` и
   `protocol` (слои и кодеки). Сервер возвращает `phone.PhoneCall` с
   `PhoneCall` (`id`, `access_hash`, `admin_id`, `participant_id`, `g_a_or_b`,
   `key_fingerprint`, `protocol`, `connections`).
2. Получатель: `updatePhoneCall` с входящим `PhoneCall`. UI показывает
   Ringing; accept отправляет `phone.acceptCall`, decline —
   `phone.discardCall`.
3. После accept обе стороны считают DH: `g_a`/`g_b`, общий ключ, SHA-256
   fingerprint. `phone.confirmCall` подтверждает ключ и `protocol`.
4. `phone.sendSignalingData` передаёт непрозрачные данные медиастека
   (`PhoneCallProtocol`/signaling bytes): ICE-кандидаты, relay-параметры,
   смену кодека.
5. `updatePhoneCall` также приносит `PhoneCallDiscarded` с `reason`
   (`missed`, `busy`, `disconnect`, `hangup`, `timeout`) и `PhoneCallWaiting`/
   `PhoneCallRequested` до accept.

Эмодзи-верификация DH: четыре эмодзи выводятся из общего ключа; пользователь
сравнивает их с собеседником. Это защита от MITM, а не UI-украшение.

### Групповые

1. `phone.getGroupCall`/`phone.joinGroupCall` с `inputGroupCall`,
   `params` (JSON media params), `muted`, `video_stopped`.
2. Сервер отвечает `phone.GroupCall` (`id`, `access_hash`, `participants`,
   `join_muted`, `can_change_join_muted`, `schedule_date`) и
   `Updates`/`updateGroupCallConnection` с media-параметрами SFU.
3. `phone.editGroupCallParticipant` меняет mute/volume; `leaveGroupCall`
   выходит. `updateGroupCallParticipants` — дельта участников.
4. Форум/мегагруппа использует тот же `inputGroupCall`; отдельного протокола
   для форума нет.

### Disconnect reasons

`PhoneCallDiscarded.reason` и `GroupCallDiscarded` нужно отображать
локализованно и различать: временный `disconnect` → Reconnecting; `hangup`/
`busy`/`missed`/`timeout` → Ended с разным текстом. Для группы `connection`
loss не равен `left`: сначала Reconnecting, затем либо Joined, либо Ended.

## 3. Media transport

- Транспорт: UDP с STUN/TURN-подобными relay-кандидатами из
  `phone.PhoneConnection`; TCP fallback только как аварийный режим.
- Шифрование: SRTP-профиль поверх ключей, выведенных из DH; signaling-байты
  защищены MTProto. Ключи никогда не попадают в логи.
- Аудио: Opus 48 kHz, mono для речи, битрейт адаптивен (16–32 kbps),
  packet loss concealment, jitter buffer 40–120 ms, PLC/FEC.
- Эхо: AEC3/WebRTC AEC, noise suppression и AGC; на Android — `AudioRecord`/
  `AudioTrack` в VOICE_COMMUNICATION, audio focus и mode MODE_IN_COMMUNICATION.
- NAT: ICE/STUN/TURN; relay выбирается по RTT и доступности. Для групп —
  SFU: клиент отправляет один upstream, получает N downstream; сервер
  микширует/пересылает выбранные потоки.
- Видео (вторая фаза): VP8/VP9/H.264, simulcast, аппаратные кодеки.

Почему нативный движок: Opus, SRTP, ICE, AEC, jitter buffer и видеокодеки
требуют реального времени и платформенных API; JVM/Kotlin не подходит для
обработки 20–50 ms аудио-кадров. signaling при этом остаётся в Rust/MTProto,
а media — в отдельном нативном модуле.

## 4. Варианты интеграции

### A. tgcalls/libwebrtc + JNI

Плюсы: полноценные 1:1 и группы, зрелый AEC/Opus/SFU, совместимость с
Telegram. Минусы: большой бинарник (десятки MB), сложная сборка WebRTC под
каждую ABI, JNI-мост, версионная привязка к Telegram. Лицензии: WebRTC —
BSD-3-Clause; tgcalls требует отдельной юридической проверки. Сроки: 6–10
недель до прототипа, высокий риск сборки. Android ABI: `arm64-v8a`,
`x86_64` (эмулятор), при необходимости `armeabi-v7a`.

### B. TDLib call API + tgcalls

Плюсы: TDLib берёт signaling/состояния, tgcalls — медиа; меньше собственного
MTProto-кода для звонков. Минусы: второй тяжёлый движок и его lifecycle,
TDLib уже не основной транспорт AyuRust, риск конфликта сессий. TDLib —
Apache-2.0, tgcalls — проверить. Сроки: 5–8 недель, риск дублирования сессий.

### C. libtgvoip только 1:1 + отдельный group transport

Плюсы: минимальный путь к 1:1, меньше 1:1-кода. Минусы: libtgvoip не покрывает
современные группы/SFU, нужен второй стек; лицензия и поддержка требуют
проверки. Сроки: 3–4 недели для 1:1, группы +4–6 недель.

### D. Собственный Rust media stack

Плюсы: единый язык с signaling, контроль памяти и логирования, малый
бинарник при опоре на системные Opus/OpenSSL. Минусы: ICE/SRTP/AEC/jitter/
видео — месяцы, высокий риск несовместимости с Telegram. Сроки: 3–6 месяцев
до стабильных групп. Для прототипа не рекомендуется.

**Рекомендация:** A для полного охвата; C как быстрый 1:1-пилот, если размер
и срок A критичны. Решение — за владельцем после spike-сборки ABI и замера
размера APK.

## 5. Архитектура AyuRust

- Rust core (`ayu-mtproto`): signaling, DH, `PhoneCall`/`GroupCall` state,
  relay-параметры; не трогает аудио.
- Kotlin `CallService` (foreground service): владеет нативным media engine,
  audio focus, wake lock, notification, lifecycle; получает события из Rust
  через FFI.
- `CallStateMachine`/`GroupCallStateMachine`: чистые состояния для UI и
  тестов; сервис — единственный источник переходов.
- UI: экран звонка (имя, аватар, таймер, mute/speaker, end), входящий
  full-screen notification, группа — список участников с mute/говорящий.
- Permissions: `RECORD_AUDIO` обязателен, `CAMERA` только для видео,
  `POST_NOTIFICATIONS` для входящего UI; отказ → звонок не начинается, UI
  объясняет причину.
- Audio focus: `AUDIOFOCUS_GAIN_TRANSIENT` на 1:1, duck/pause музыки;
  потеря фокуса → mute или пауза по политике; Bluetooth/headset route.
- Lifecycle: service стартует из `startForegroundService`, завершение —
  `stopSelf`; при убийстве процесса звонок завершается на сервере.

## 6. Безопасность и приватность

- DH-ключи и SRTP-секреты только в памяти; zeroize после звонка.
- Запрещено логировать `g_a`, `g_b`, fingerprints, signaling bytes, номера и
  IP-адреса; допустимы id звонка, тип события, причина.
- Permission model: плагины не получают доступ к звонкам и микрофону.
- Запись и транскрипция выключены по умолчанию и требуют отдельного
  явного согласия; в прототип не входят.
- Медиа не сохраняется на диск; cache не используется.

## 7. Тест-план

- JVM: state machines (>=20 тестов), invalid transitions, таймер, cap
  участников, reconnect, leave/reset.
- Fake signaling/transport: детерминированные события, без сети; проверка
  порядка participant join/leave и повторных пакетов.
- Audio loopback на эмуляторе: два экземпляра приложения или fake transport,
  запись/воспроизведение 1 kHz, замер задержки и дрейфа.
- Two-device matrix: Android 10/13/15, arm64, Wi-Fi/LTE, Bluetooth/headset,
  screen off, background, rotation.
- Network loss: 5/30 s, переключение Wi-Fi↔LTE, relay failover, повторный
  join группы, отсутствие «зависшего» Active.
- Permission denial: микрофон запрещён, отзыв во время звонка, входящий при
  заблокированном экране.
- Group: mute/unmute, 100+ участников, дубликаты, leave во время reconnect.

## 8. Rollout и decision gates

1. **Gate 1 — engine spike:** собрать A и C под `arm64-v8a`/`x86_64`,
   измерить APK delta, PSS, задержку, лицензии. Владелец выбирает A или C.
2. **Gate 2 — 1:1 signaling:** request/accept/DH/confirm, state machines,
   fake transport; без реального аудио.
3. **Gate 3 — 1:1 audio:** loopback и два устройства, AEC, NAT/relay.
4. **Gate 4 — group:** SFU, participants, mute, reconnect; cap и moderator
   actions.
5. **Gate 5 — beta:** feature flag, только debug/release-канал, сбор
   crash/telemetry без ключей; откат флага.

Критерии приёмки прототипа: 1:1 audio на двух устройствах ≥5 минут без
разрыва; reconnect ≤3 s; group join ≤5 s; 100 участников без OOM; mute и
audio focus работают; нет утечек ключей/микрофона; APK delta и PSS в
согласованном бюджете; лицензии проверены.
