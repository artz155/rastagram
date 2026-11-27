# Media Enhancer prototype

Status: CPU baseline integrated into the full-size photo viewer. Android build and device tests are pending. This is not AI super-resolution or a third-party plugin.

- User-triggered 2x/4x bilinear scaling with mild sharpening.
- Original/enhanced toggle, no file overwrite, no network or background service.
- Output limited to 4 million pixels and 4096 pixels per edge; larger inputs are rejected rather than silently downsampled.
- Processing runs on Dispatchers.Default; cancellation is checked per row. No model or native dependency.
- Only existing full-size viewer files are processed; no payment or access-control changes.
- JPEG artifact removal and learned denoising are not implemented.

## Acceptance checks (pending)

1. Build the Android debug APK with the repository's Gradle wrapper.
2. Open an accessible small photo; verify 2x and 4x, toggle original, pinch and double tap.
3. Try a large photo and corrupt file; expect a visible error, no crash.
4. Close viewer during processing; verify no ongoing CPU activity after cancellation.
5. Check transparent PNG and EXIF-rotated JPEG.
6. Verify original bytes are unchanged and no network request originates from enhancement.
7. Profile peak PSS, processing time and idle CPU on a real device.

## Next milestone

Evaluate a licensed compact super-resolution model and NCNN Vulkan/CPU backend. Verify model provenance, ABI compatibility, model size, output quality, peak memory and cancellation. Keep model initialization lazy. Expose a narrow permission-checked media action to the plugin engine only after the host feature is stable. Do not claim neural enhancement until actual model inference is implemented and tested.
