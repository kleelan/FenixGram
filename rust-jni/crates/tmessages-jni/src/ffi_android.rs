//! Safe RAII wrappers around Android NDK (`jnigraphics`, `android`) and `libyuv`
//! C entry points used by `tmessages-jni`.
//!
//! This module is only compiled for `target_os = "android"`. Host builds (`cargo test`)
//! exercise all pure-Rust pixel/OCR/monochrome logic directly without linking NDK libs.

use core::ffi::{c_char, c_int, c_void};
use core::ptr::NonNull;
use core::slice;

use jni::sys::{jobject, JNIEnv as RawJNIEnv};

pub const ANDROID_BITMAP_RESULT_SUCCESS: i32 = 0;

pub const ANDROID_BITMAP_FORMAT_RGBA_8888: i32 = 1;
pub const ANDROID_BITMAP_FORMAT_RGB_565: i32 = 4;
pub const ANDROID_BITMAP_FORMAT_RGBA_4444: i32 = 7;
pub const ANDROID_BITMAP_FORMAT_A_8: i32 = 8;
pub const ANDROID_BITMAP_FORMAT_RGBA_F16: i32 = 9;
pub const ANDROID_BITMAP_FORMAT_RGBA_1010102: i32 = 10;

pub const ANDROID_BITMAP_FLAGS_IS_HARDWARE: u32 = 1 << 31;

pub const AASSET_MODE_STREAMING: c_int = 2;

#[repr(C)]
#[derive(Debug, Clone, Copy, Default)]
pub struct AndroidBitmapInfo {
    pub width: u32,
    pub height: u32,
    pub stride: u32,
    pub format: i32,
    pub flags: u32,
}

#[repr(C)]
pub struct AAssetManager {
    _opaque: [u8; 0],
}

#[repr(C)]
pub struct AAsset {
    _opaque: [u8; 0],
}

extern "C" {
    pub fn AndroidBitmap_getInfo(
        env: *mut RawJNIEnv,
        jbitmap: jobject,
        info: *mut AndroidBitmapInfo,
    ) -> i32;
    pub fn AndroidBitmap_lockPixels(
        env: *mut RawJNIEnv,
        jbitmap: jobject,
        addr_ptr: *mut *mut c_void,
    ) -> i32;
    pub fn AndroidBitmap_unlockPixels(env: *mut RawJNIEnv, jbitmap: jobject) -> i32;

    pub fn AAssetManager_fromJava(
        env: *mut RawJNIEnv,
        asset_manager: jobject,
    ) -> *mut AAssetManager;
    pub fn AAssetManager_open(
        mgr: *mut AAssetManager,
        filename: *const c_char,
        mode: c_int,
    ) -> *mut AAsset;
    pub fn AAsset_read(asset: *mut AAsset, buf: *mut c_void, count: usize) -> c_int;
    pub fn AAsset_close(asset: *mut AAsset);

    pub fn ARGBScale(
        src_argb: *const u8,
        src_stride_argb: c_int,
        src_width: c_int,
        src_height: c_int,
        dst_argb: *mut u8,
        dst_stride_argb: c_int,
        dst_width: c_int,
        dst_height: c_int,
        filtering: c_int,
    ) -> c_int;

    pub fn NV12ToARGB(
        src_y: *const u8,
        src_stride_y: c_int,
        src_uv: *const u8,
        src_stride_uv: c_int,
        dst_argb: *mut u8,
        dst_stride_argb: c_int,
        width: c_int,
        height: c_int,
    ) -> c_int;
}

/// Returns bytes per pixel for a supported `AndroidBitmapFormat`, or `0` if unknown.
#[inline]
pub fn bitmap_bytes_per_pixel(format: i32) -> u32 {
    match format {
        ANDROID_BITMAP_FORMAT_A_8 => 1,
        ANDROID_BITMAP_FORMAT_RGB_565 | ANDROID_BITMAP_FORMAT_RGBA_4444 => 2,
        ANDROID_BITMAP_FORMAT_RGBA_8888 | ANDROID_BITMAP_FORMAT_RGBA_1010102 => 4,
        ANDROID_BITMAP_FORMAT_RGBA_F16 => 8,
        _ => 0,
    }
}

/// Query `AndroidBitmapInfo` safely, returning `None` if `jbitmap` is null or query fails.
pub fn get_bitmap_info(env: *mut RawJNIEnv, jbitmap: jobject) -> Option<AndroidBitmapInfo> {
    if jbitmap.is_null() {
        return None;
    }
    let mut info = AndroidBitmapInfo::default();
    let rc = unsafe { AndroidBitmap_getInfo(env, jbitmap, &mut info) };
    if rc == ANDROID_BITMAP_RESULT_SUCCESS {
        Some(info)
    } else {
        None
    }
}

/// RAII lock guard over Android `Bitmap` pixel memory. Automatically unlocks on drop.
pub struct BitmapGuard {
    env: *mut RawJNIEnv,
    jbitmap: jobject,
    ptr: *mut u8,
    len: usize,
    info: AndroidBitmapInfo,
}

impl BitmapGuard {
    /// Lock `jbitmap` pixels using `AndroidBitmap_lockPixels`.
    /// Validates non-zero dimensions, supported format, non-hardware flag, and overflow-safe byte length.
    pub fn lock(env: *mut RawJNIEnv, jbitmap: jobject, info: AndroidBitmapInfo) -> Option<Self> {
        if jbitmap.is_null()
            || info.width == 0
            || info.height == 0
            || (info.flags & ANDROID_BITMAP_FLAGS_IS_HARDWARE) != 0
        {
            return None;
        }
        let bpp = bitmap_bytes_per_pixel(info.format);
        if bpp == 0 {
            return None;
        }
        let row_bytes = (info.width as usize).checked_mul(bpp as usize)?;
        let stride = info.stride as usize;
        if stride < row_bytes {
            return None;
        }
        let len = (info.height as usize - 1)
            .checked_mul(stride)?
            .checked_add(row_bytes)?;

        let mut raw: *mut c_void = core::ptr::null_mut();
        let rc = unsafe { AndroidBitmap_lockPixels(env, jbitmap, &mut raw) };
        if rc != ANDROID_BITMAP_RESULT_SUCCESS || raw.is_null() {
            return None;
        }
        Some(Self {
            env,
            jbitmap,
            ptr: raw.cast::<u8>(),
            len,
            info,
        })
    }

    #[inline]
    pub fn info(&self) -> AndroidBitmapInfo {
        self.info
    }

    #[inline]
    pub fn as_slice(&self) -> &[u8] {
        unsafe { slice::from_raw_parts(self.ptr, self.len) }
    }

    #[inline]
    pub fn as_mut_slice(&mut self) -> &mut [u8] {
        unsafe { slice::from_raw_parts_mut(self.ptr, self.len) }
    }

    #[inline]
    pub fn as_ptr(&self) -> *const u8 {
        self.ptr
    }

    #[inline]
    pub fn as_mut_ptr(&mut self) -> *mut u8 {
        self.ptr
    }
}

impl Drop for BitmapGuard {
    fn drop(&mut self) {
        unsafe {
            let _ = AndroidBitmap_unlockPixels(self.env, self.jbitmap);
        }
    }
}

/// RAII guard over an open NDK `AAsset*`. Automatically calls `AAsset_close` on drop.
pub struct AssetGuard {
    asset: NonNull<AAsset>,
}

impl AssetGuard {
    pub fn open(
        env: *mut RawJNIEnv,
        j_asset_manager: jobject,
        filename: &core::ffi::CStr,
    ) -> Option<Self> {
        if j_asset_manager.is_null() {
            return None;
        }
        let mgr = unsafe { AAssetManager_fromJava(env, j_asset_manager) };
        if mgr.is_null() {
            return None;
        }
        let asset = unsafe { AAssetManager_open(mgr, filename.as_ptr(), AASSET_MODE_STREAMING) };
        NonNull::new(asset).map(|asset| Self { asset })
    }

    /// Reads exactly `dst.len()` bytes from the asset, looping over short reads.
    /// Returns `false` on EOF or error before `dst` is completely filled.
    pub fn read_exact(&mut self, mut dst: &mut [u8]) -> bool {
        while !dst.is_empty() {
            let n = unsafe { AAsset_read(self.asset.as_ptr(), dst.as_mut_ptr().cast(), dst.len()) };
            if n <= 0 {
                return false;
            }
            dst = &mut dst[n as usize..];
        }
        true
    }
}

impl Drop for AssetGuard {
    fn drop(&mut self) {
        unsafe {
            AAsset_close(self.asset.as_ptr());
        }
    }
}
