# Porting status — app-owned native → Rust (`tmessages-jni` v0.3.0)

Scope: app-owned native glue, algorithms, and hot paths. Vendored third-party
C/C++ engines (`tgnet`, `td`, FFmpeg, OpenSSL/BoringSSL, `rlottie`, `sqlite`,
`libvpx`, `libyuv`, Breakpad, etc.) are linked as-is.

Status legend: **Done** (reimplemented + tested) · **Slimmed** · **Planned** ·
**Keep (C/C++)** · **Skip**.

## App-owned sources (in `TMessagesProj/jni/` & Kotlin bridges)

| Source | Native surface | Status | Notes |
|---|---|---|---|
| `jni.c` | 10 × `Utilities` (AES IGE/CTR/CBC, PBKDF2, dir size/clear) | **Done** | In-place IGE IV writeback, PBKDF2 midstates + stack fast-paths. `JNI_OnLoad` in `integration/jni_onload_stub.c` preserves `EXTERA_HOOK_EMBEDDED`. |
| `utilities.cpp` | `readlink`, `readlinkFd` | **Done** | Ported to `fs_scan.rs` + `jni/crypto_fs.rs`. |
| `utilities.cpp` | `setupNativeCrashesListener` | **Slimmed (C++)** | Breakpad-only with null checks. |
| `image.cpp` | 15 × `Utilities` bitmap/pixel helpers | **Done** | `image_ops.rs` + `ffi_android.rs` + `jni/image.rs`; keeps `nLibyuvARGBSaleBitmap` ABI spelling. |
| `fast-edge.cpp` | Canny edge detector | **Done** | `ocr.rs`: bounds-safe NMS, iterative hysteresis, `u16`/`u8` scratch buffers. |
| `genann.c` | 3-layer feed-forward NN | **Done** | `ocr.rs`: immutable `Genann` forward pass, exact clamped sigmoid. |
| `secureid_ocr.cpp` | 4 × `MrzRecognizer` | **Done** | `ocr.rs` + `jni/ocr.rs`: validated NV12 length, local-ref cleanup in loops. |
| `vpx_mem_wrapper.c` | 4 × `__wrap_vpx_*` allocator guards | **Done** | `vpx_alloc.rs`: checked-arithmetic 60 MiB ceiling. |
| `FenixNativeBridge` MD3 | 4 × MD3 Expressive natives | **Done** | `md3_expressive.rs` + `jni/fenix.rs`: 1D line scratch + row-band JNI copy. |
| `FenixMonochromeManager` | 3 × WCAG 2.1 contrast & palette natives | **Done** | `monochrome.rs` + `jni/fenix.rs`: `OnceLock` sRGB LUT, zero-alloc `ensure_contrast`. |
| `metadata_parser.py` | `RustPluginBridge.nativeParseMetadata` | **Done** | `plugin_meta.rs`: streaming UTF-8 scanner, 256-entry cache, Python fallback. |
| `SignedArtifact.sha256Hex` | `RustPluginBridge.nativeSha256File` | **Done** | `plugin_hash.rs`: streaming SHA-256, stack hex buffer. |
| `SqliteWrapper.cpp` | `SQLiteDatabase/Cursor/PreparedStatement` | **Keep (C++)** | Fixed dangling `sqlite3_temp_directory = 0;` after `sqlite3_free`. Not scheduled for rewrite. |
| `lottie.cpp` | `RLottieNative` | **Keep (C++)** | Thin wrapper over vendored `tlottie`; not scheduled for rewrite. |
| `audio.c` | `MediaController`, `AudioRecorderNative`, `AudioNoiseSuppressor`, `FfmpegAudioWaveformLoader` | Planned | Opus, FFmpeg, rnnoise. |
| `webm_encoder.c` | `WebmEncoder` | Planned | libwebm / libvpx. |
| `gifvideo.cpp` | `AnimatedFileNative` | Planned | FFmpeg. |
| `ffmpeg_jni.cc` | media3 FFmpeg decoders | Planned | FFmpeg. |
| `TgNetWrapper.cpp` | `registerNativeTgNetFunctions` | Planned | tgnet. |
| `tde2e/bridge.cpp` | TDLib E2E crypto bridge | Planned | TDLib (`td`). |
| `intro/IntroRenderer.c` | `Intro` GLES renderer | Planned | OpenGL ES / EGL. |
| `prisma/bridge/*.cpp` | `PrismaHighlighter` | Planned | prisma engine. |
| `twidget/*` | HTML widget sandbox | Planned | Separate `libtwidget.so`. |
| `native_crash_handler.cpp` | `NativeCrashHandler.init` | Keep (C++) | Plugin hook crash handler. |
| `tests.cpp` | native test helpers | Skip | Dev/test only. |

## Exported symbols summary (45 total)

- `Utilities` crypto, FS & symlinks: **12**
- `Utilities` image & pixel pipeline: **15**
- `MrzRecognizer` OCR: **4**
- `FenixNativeBridge` MD3 & Monochrome: **7**
- `RustPluginBridge`: **3**
- `libvpx` linker wraps (`__wrap_vpx_*`): **4**
