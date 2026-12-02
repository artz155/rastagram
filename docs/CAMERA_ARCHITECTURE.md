# Camera and video-note architecture

Status: research + decision, 2026-12-02. Device camera measurements are still
missing (no physical phone), so the numbers below are targets, not results.

## What the current recorder does

`android/feature/recorder` records with CameraX `Recorder` at 4:3, then
re-encodes with Media3 `Transformer`:

1. `VideoCapture.withOutput(Recorder)` writes `note_<ts>.mp4` (4:3, H.264/AAC).
2. Switching the lens calls `Recorder.stop()`, keeps the finished file as a
   segment, flips the selector, rebinds the camera and starts a new segment.
3. `startSquareVideoNoteTransform` concatenates all segments and applies
   `Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP` at 512×512, re-encoding video
   and audio into `note_<ts>_square.mp4`.
4. If the transform fails and there is a single segment, the **raw 4:3 file is
   sent as a video note**. That file does not satisfy Telegram's round-video
   shape and is not guaranteed to be accepted or rendered as a note.
5. Leaving the screen during recording stops and deletes the partial file.

Consequences, all visible in the code rather than measured on hardware:

* Two full encodes per note (camera then transformer), so the user waits for a
  post-processing step whose duration is roughly the clip length.
* Audio and video are split at every lens switch and joined afterwards; the
  concatenation cannot guarantee sample-continuous audio, and the switch itself
  is a visible gap in the recording.
* The square crop is a post-process; the preview and the stored file have
  different geometry, and a transform failure breaks the note.
* The raw fallback is a correctness hole: it is better to retry than to send a
  video that is not a video note.

## Requirements

* One encode per note: camera frames → GPU crop → MediaCodec H.264 → MP4.
* 512×512 (or another Telegram-compatible square) from the first frame.
* Audio path independent of the video path: AudioRecord → AAC → the same MP4;
  switching the camera must not touch audio.
* Camera switch without stopping the encoder or the muxer.
* Partial recording survives recoverable errors (finalize what was written).
* No mandatory long post-processing; the file is ready when the user stops.
* Existing Compose UI and permission flow stay, with no visual regression.
* Targets for a later physical-device run: camera open < 500 ms cold / < 200 ms
  warm, switch < 300 ms, stable 30 fps, A/V skew ≤ 40 ms.

## Options

### A. CameraX Recorder + Media3 transform (current)

Pros: small, supported, already integrated. Cons: 4:3 only, post-encode,
segment concatenation, lens switch stops recording, invalid raw fallback. The
CameraX 1.4 `Recorder` API deliberately exposes only 4:3/16:9 and owns the
encoder, so there is no supported way to feed it a 1:1 surface.

### B. CameraX with a custom `SurfaceProcessor` effect

CameraX 1.4 effects can crop/scale frames before the Recorder, but the Recorder
still chooses the output aspect ratio and owns the encoder; a 1:1 file is not
produced, so a transform would still be required. It also does not solve the
lens-switch stop. Rejected: same post-processing tail with more moving parts.

### C. Camera2 + EGL + MediaCodec + MediaMuxer (chosen)

Camera2 gives the repeating request and the `Surface`; EGL/OpenGL ES applies the
center-crop and orientation; `MediaCodec` encodes H.264 from its input surface;
`AudioRecord` + a second `MediaCodec` encode AAC; `MediaMuxer` writes both
tracks. This is the only option that meets "one encode, square from the first
frame, continuous audio across a lens switch".

Cost: a custom recorder (camera session, EGL renderer, encoder, muxer, audio
thread), 1.5–2k lines, and behaviour that must be validated on a real camera.
The emulator (`ayutest`, virtual scene camera) is enough to validate file
structure, frame size, duration and A/V sync roughly, but not focus, exposure,
sensor orientation or front-camera mirroring.

## Design for option C

```
Camera2 (SurfaceTexture) ──► EGL renderer (crop/scale/mirror)
                                  ├─► preview Surface (TextureView)
                                  └─► MediaCodec H.264 input Surface ─┐
AudioRecord (44.1 kHz mono) ──► MediaCodec AAC ───────────────────────┤
                                                                      ▼
                                                               MediaMuxer .mp4
```

* **Session**: one `VideoNoteSession` owned by the screen, with states
  `Preparing → Recording → Finalizing → Ready/Error`. The UI observes a
  `StateFlow`; no MediaCodec/EGL objects leak into Compose.
* **Video**: encoder configured 512×512, 30 fps, ~2.5 Mbps, keyframe every 1 s.
  Presentation timestamps come from `SurfaceTexture.getTimestamp()` converted to
  microseconds, so the file never invents frame times.
* **Crop**: a vertex/fragment shader maps the sensor buffer to a centered square
  (`max` of the two scale factors) and applies the sensor orientation matrix;
  the same renderer draws to the preview and the encoder surface.
* **Camera switch**: close the old `CameraCaptureSession`/device, open the new
  one, and keep the encoder and muxer running. Frames simply pause for the
  switch; audio continues, so no audio gap. If the switch is slow, the renderer
  keeps the last frame as a still (optional, behind a flag) instead of leaving a
  hole in the video track.
* **Audio**: independent thread, 44.1 kHz mono PCM → AAC 96 kbps; timestamps
  start at the first video frame minus a small lead so the first audio sample is
  not negative. If the mic is unavailable, record video only and mark the note
  as silent (Telegram accepts video notes without an audio track).
* **Muxer**: start on the first sample of either track; use `MediaCodec`
  `INFO_OUTPUT_FORMAT_CHANGED` for each track, add tracks, then write samples
  in timestamp order. Stop on `stop()`, drain both codecs, write the MP4 moov.
* **Errors**: if the camera dies, finalize the samples already written; a clip
  of at least 1 s is offered to the user instead of deleting it. If the encoder
  fails, delete the partial MP4 and surface the existing `RecorderFailure` UI.
* **Cleanup**: all temp files live under `cacheDir/video_notes`; stale files are
  purged as today. The old CameraX/Media3 path stays behind a build flag until
  the new pipeline passes the emulator matrix, so the recorder never regresses.

## Migration plan

1. Add `SquareVideoNoteEncoder` + `Mp4Muxer` and a JVM/instrumentation test that
   encodes synthetic frames to a 512×512 file and checks tracks/duration.
2. Add the EGL renderer and camera2 preview, then record with the back camera.
3. Add the audio track and an A/V skew check (compare first video PTS with the
   first audio PTS; instrumentation asserts ≤ 40 ms on the emulator).
4. Add the lens switch while the encoder stays open; test a 3 s clip with a
   switch at 1.5 s.
5. Wire the Compose screen, keep the current UI; delete the Media3 transformer
   usage only after the emulator matrix and a physical-device pass.
6. Only then build LipSync on top of the same session: music playback capture
   (AudioPlaybackCapture, user consent) mixed with the microphone before the AAC
   encoder, never capturing the screen.

## Open questions

* Telegram's `video_note` upload path currently accepts any square MP4 from the
  app; confirm the server keeps the note round when the audio track is absent.
* Does the target device expose a 512×512 or larger sensor mode at 30 fps? If
  not, scale from the nearest mode rather than requesting an unsupported size.
* Front-camera mirroring: Telegram mirrors the preview, not necessarily the
  stored note; decide once and keep preview and file consistent.
