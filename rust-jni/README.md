# FenixGram — Rust JNI layer (`tmessages-jni` v0.3.0)

This directory contains the **from-scratch Rust reimplementation of FenixGram's
app-owned native code**. Native algorithms that previously lived in
`TMessagesProj/jni/*.{c,cpp}` have been rewritten in safe, low-allocation Rust
and linked directly into `libtmessages.49.so` without changing upstream Java/Kotlin
JNI contracts.

The **plugin system is enabled**. The `full` flavor keeps its Python/Chaquopy
plugin runtime and its native Xposed-style hook runtime (`EXTERA_HOOK_EMBEDDED`);
this crate provides Rust fast paths for metadata parsing and artifact hashing,
plus the MD3 Expressive and WCAG 2.1 Monochrome UI engines.

> **Status:** v0.3.0 complete — 45 exported symbols across `Utilities` (crypto,
> filesystem, symlinks, image/pixel pipeline), `MrzRecognizer` (Canny edge
> detector, Hough corners, Otsu binarization, `Genann` neural net),
> `FenixNativeBridge` (MD3 Expressive + Monochrome), `RustPluginBridge`
> (metadata parser + SHA-256), and overflow-safe `libvpx` allocator wrappers.
> See [`PORTING_STATUS.md`](PORTING_STATUS.md) for the full breakdown.

## Architecture & modules

| Module | Replaces / Accelerates | Key improvements |
|---|---|---|
| `aes_modes.rs` | `jni.c` AES-IGE / CTR / CBC | `u128` XOR blocks, in-place IV writeback matching OpenSSL `AES_ige_encrypt` |
| `crypto.rs` | `jni.c` PBKDF2-HMAC-SHA512 | Precomputed `HmacSha512State` midstates + zero-alloc `pbkdf2_hmac_sha512_into` |
| `fs_scan.rs` | `jni.c` dir scan + `utilities.cpp` `readlink*` | Iterative `Vec<PathBuf>` stack, raw byte extension matching, symlink helpers |
| `image_ops.rs` | `TMessagesProj/jni/image.cpp` (15 natives) | 1D-line `stack_blur_rgba` (~10 KB vs 44+ MB), rolling-row dithered gradient (~26 KB vs 165 MB, stride bug fixed), bounded `Arc`-shared swirl cache, 768 B stack soft-light LUTs, NaN-safe `need_invert_rgba` |
| `ocr.rs` | `fast-edge.cpp`, `genann.c`, `secureid_ocr.cpp` | Bounds-safe NMS, iterative hysteresis (no stack overflow), `u16`/`u8` scratch buffers, race-free clamped-sigmoid `Genann` forward pass |
| `vpx_alloc.rs` | `TMessagesProj/jni/vpx_mem_wrapper.c` | Checked-arithmetic 60 MiB cap on `__wrap_vpx_{malloc,memalign,calloc,free}` |
| `md3_expressive.rs` | `FenixNativeBridge` MD3 engine | 1D-line scratch in `blur_argb_region` + row-band-only JNI copy |
| `monochrome.rs` | `FenixMonochromeManager` WCAG engine | `OnceLock<[f32; 256]>` sRGB-to-linear LUT, zero-alloc `ensure_contrast`, 9-slot palette builders |
| `plugin_meta.rs` | `extera_utils/metadata_parser.py` | Streaming UTF-8 `&str` scanner, bounded cache (`MAX_CACHE_ENTRIES = 256`), conservative Python fallback |
| `plugin_hash.rs` | `SignedArtifact.sha256Hex` | Streaming SHA-256 with stack `[u8; 64]` hex formatting |
| `ffi_android.rs` | NDK bitmap/asset/libyuv FFI | `#[cfg(target_os = "android")]` RAII `BitmapGuard` & `AssetGuard` |
| `jni/*.rs` | Modular JNI layer | Split into `crypto_fs`, `image`, `ocr`, `fenix`, `plugins`; zero-copy slices & 4 KB stack fast-paths |

`JNI_OnLoad` / `JNI_OnUnload` remain in
[`integration/jni_onload_stub.c`](integration/jni_onload_stub.c) to fan out to
C++ engines (`tgnet`, video, ffmpeg, voip, `EXTERA_HOOK_EMBEDDED`).
`TMessagesProj/jni/utilities.cpp` is slimmed to Breakpad's
`setupNativeCrashesListener`.

## Layout

```text
rust-jni/
├── Cargo.toml                         workspace
├── rust-toolchain.toml                pins stable + Android targets
├── crates/tmessages-jni/              staticlib + rlib crate (v0.3.0)
│   ├── src/
│   │   ├── lib.rs
│   │   ├── aes_modes.rs
│   │   ├── crypto.rs
│   │   ├── ffi_android.rs
│   │   ├── fs_scan.rs
│   │   ├── image_ops.rs
│   │   ├── md3_expressive.rs
│   │   ├── monochrome.rs
│   │   ├── ocr.rs
│   │   ├── plugin_hash.rs
│   │   ├── plugin_meta.rs
│   │   ├── vpx_alloc.rs
│   │   └── jni/{mod,crypto_fs,image,ocr,fenix,plugins}.rs
│   └── tests/{crypto_vectors,fs_scan,image_ops,md3_expressive,monochrome,ocr_and_vpx,plugin_hash,plugin_meta_vectors}.rs
├── tools/gen_plugin_meta_fixtures.py  differential fixtures from Python parser
├── integration/
│   ├── jni_onload_stub.c              JNI_OnLoad / JNI_OnUnload shim
│   └── rust_link.cmake                links libtmessages.a with exact -Wl,-u exports
└── android/
    ├── build_android.py               cross-platform cargo-ndk + llvm-objcopy builder
    └── build-android.sh               thin wrapper delegating to build_android.py
```

## Host verification

```bash
cd rust-jni
cargo fmt --all --check
cargo clippy --all-targets -- -D warnings
cargo test --all-targets
```

## Building for Android

Gradle builds `libtmessages.a` automatically via
`TMessagesProj/gradle/fenix-rust.gradle` (`BuildRustJniTask`) before CMake
configures/builds. You can also run the builder directly on Windows, macOS, or Linux:

```bash
# one-time
rustup target add aarch64-linux-android armv7-linux-androideabi \
                  x86_64-linux-android i686-linux-android
cargo install cargo-ndk

# build all 4 ABIs & localize rust_eh_personality -> android/prebuilt/<abi>/libtmessages.a
python rust-jni/android/build_android.py --ndk /path/to/android-ndk
```

`build_android.py` localizes `rust_eh_personality` via `llvm-objcopy` so it never
collides with other Rust staticlibs (`tlottie`, `wallet-engine`).
`integration/rust_link.cmake` links the crate with explicit `-Wl,-u,<symbol>`
entries (all 45 symbols) instead of `--whole-archive`, keeping final binary
size minimal.

## Crate type note

`crates/tmessages-jni/Cargo.toml` builds `["staticlib", "rlib"]` (no `cdylib`)
because Android NDK (`libjnigraphics`, `libandroid`), `libyuv`, and `libvpx`
symbols are intentionally resolved when CMake links `libtmessages.49.so`.
