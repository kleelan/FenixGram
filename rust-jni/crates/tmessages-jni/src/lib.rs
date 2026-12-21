//! # tmessages-jni
//!
//! Rust reimplementation of FenixGram's app-owned native JNI layer (`TMessagesProj/jni`).
//!
//! Modules:
//! - [`aes_modes`] & [`crypto`]: AES-IGE/CTR/CBC (with streaming IGE IV writeback) and
//!   zero-allocation midstate-cached PBKDF2-HMAC-SHA512.
//! - [`fs_scan`]: iterative, raw-byte directory sizing/cleanup and symlink resolution.
//! - [`image_ops`]: pure-Rust pixel/bitmap pipeline (low-RAM separable StackBlur, rolling-row
//!   Floyd-Steinberg gradient dithering, Soft-Light stack LUTs, CLAHE CDT, QR backdrop, alpha ops).
//! - [`ocr`]: safe Rust Canny edge detector (iterative hysteresis), Hough corner finder, tiled
//!   Otsu binarization, and `Genann` MRZ neural-network classifier.
//! - [`vpx_alloc`]: overflow-safe `libvpx` allocator size guard.
//! - [`monochrome`]: WCAG 2.1 LUT luminance, HSL, monochrome palette generation, and contrast solver.
//! - [`md3_expressive`]: spring physics, toolbar/chip layout math, and 1D-scratch ARGB box blur.
//! - [`plugin_meta`] & [`plugin_hash`]: streaming UTF-8 plugin metadata parser and SHA-256 hasher.
//! - [`jni`]: modular, zero-copy/stack-buffered JNI bindings matching Java/Kotlin declarations.

pub mod aes_modes;
pub mod crypto;
#[cfg(target_os = "android")]
pub mod ffi_android;
pub mod fs_scan;
pub mod image_ops;
pub mod jni;
pub mod md3_expressive;
pub mod monochrome;
pub mod ocr;
pub mod plugin_hash;
pub mod plugin_meta;
pub mod vpx_alloc;

// Re-export pure helpers for host-side testing and ergonomic use.
pub use aes_modes::{cbc_decrypt, cbc_encrypt, ctr128, ctr_seek, ige_decrypt, ige_encrypt};
pub use crypto::{hmac_sha512, pbkdf2_hmac_sha512, pbkdf2_hmac_sha512_into, sha512};
pub use fs_scan::{clear_dir, dir_size, last_usage_file_time, read_fd_symlink, read_symlink};
pub use md3_expressive::{
    blur_argb_region, blur_argb_rows, compute_chip_indicator, compute_toolbar_layout, step_spring,
};
pub use monochrome::{
    build_adaptive_palette, build_custom_palette, contrast_ratio, ensure_contrast,
    relative_luminance,
};
pub use plugin_hash::{sha256_bytes, sha256_file};
pub use plugin_meta::{parse_file_cached, parse_metadata};
