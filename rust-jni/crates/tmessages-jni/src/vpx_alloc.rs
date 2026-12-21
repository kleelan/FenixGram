//! Overflow-safe `libvpx` allocator guard, replacing `TMessagesProj/jni/vpx_mem_wrapper.c`.
//!
//! Enforces a 60 MB ceiling (covering 3840×3840×4 = 58,982,400 bytes) using checked
//! arithmetic so 32-bit `num * size` or `size + align - 1 + sizeof(size_t)` wraparound
//! cannot bypass the limit.

/// 60 MiB hard cap per `libvpx` allocation.
pub const VPX_MALLOC_LIMIT: usize = 60 * 1024 * 1024;

#[inline]
pub fn allow_vpx_malloc(size: usize) -> bool {
    size <= VPX_MALLOC_LIMIT
}

#[inline]
pub fn allow_vpx_memalign(align: usize, size: usize) -> bool {
    size.checked_add(align.saturating_sub(1))
        .and_then(|v| v.checked_add(core::mem::size_of::<usize>()))
        .is_some_and(|total| total <= VPX_MALLOC_LIMIT)
}

#[inline]
pub fn allow_vpx_calloc(num: usize, size: usize) -> bool {
    num.checked_mul(size)
        .is_some_and(|total| total <= VPX_MALLOC_LIMIT)
}

#[cfg(target_os = "android")]
mod android_wraps {
    use core::ffi::c_void;

    use super::{allow_vpx_calloc, allow_vpx_malloc, allow_vpx_memalign};

    extern "C" {
        fn __real_vpx_malloc(size: usize) -> *mut c_void;
        fn __real_vpx_memalign(align: usize, size: usize) -> *mut c_void;
        fn __real_vpx_calloc(num: usize, size: usize) -> *mut c_void;
        fn __real_vpx_free(ptr: *mut c_void);
    }

    /// # Safety
    /// Linker-wrapped replacement for `vpx_malloc`; delegates to `__real_vpx_malloc` when safe.
    #[no_mangle]
    pub unsafe extern "C" fn __wrap_vpx_malloc(size: usize) -> *mut c_void {
        if !allow_vpx_malloc(size) {
            return core::ptr::null_mut();
        }
        unsafe { __real_vpx_malloc(size) }
    }

    /// # Safety
    /// Linker-wrapped replacement for `vpx_memalign`; delegates to `__real_vpx_memalign` when safe.
    #[no_mangle]
    pub unsafe extern "C" fn __wrap_vpx_memalign(align: usize, size: usize) -> *mut c_void {
        if !allow_vpx_memalign(align, size) {
            return core::ptr::null_mut();
        }
        unsafe { __real_vpx_memalign(align, size) }
    }

    /// # Safety
    /// Linker-wrapped replacement for `vpx_calloc`; delegates to `__real_vpx_calloc` when safe.
    #[no_mangle]
    pub unsafe extern "C" fn __wrap_vpx_calloc(num: usize, size: usize) -> *mut c_void {
        if !allow_vpx_calloc(num, size) {
            return core::ptr::null_mut();
        }
        unsafe { __real_vpx_calloc(num, size) }
    }

    /// # Safety
    /// Linker-wrapped replacement for `vpx_free`; delegates to `__real_vpx_free`.
    #[no_mangle]
    pub unsafe extern "C" fn __wrap_vpx_free(ptr: *mut c_void) {
        unsafe { __real_vpx_free(ptr) }
    }
}
