//! Modular, zero-copy/stack-buffered JNI bindings for `tmessages-jni`.

use core::slice;

use jni::objects::{JByteArray, JByteBuffer, JString};
use jni::sys::{jbyte, jint};
use jni::JNIEnv;

pub mod crypto_fs;
pub mod fenix;
pub mod image;
pub mod ocr;
pub mod plugins;

#[inline]
pub(crate) fn throw(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new("java/lang/RuntimeException", msg);
}

/// Zero-copy reinterpret of `&[u8]` as `&[jbyte]`.
#[inline]
pub(crate) fn as_jbytes(bytes: &[u8]) -> &[jbyte] {
    const _: () = assert!(core::mem::size_of::<u8>() == core::mem::size_of::<jbyte>());
    unsafe { slice::from_raw_parts(bytes.as_ptr().cast::<jbyte>(), bytes.len()) }
}

/// Zero-copy reinterpret of `&mut [jbyte]` as `&mut [u8]`.
#[inline]
pub(crate) fn as_u8_mut(bytes: &mut [jbyte]) -> &mut [u8] {
    const _: () = assert!(core::mem::size_of::<u8>() == core::mem::size_of::<jbyte>());
    unsafe { slice::from_raw_parts_mut(bytes.as_mut_ptr().cast::<u8>(), bytes.len()) }
}

/// Reads exactly `N` bytes from a Java `byte[]` into a stack array (0 heap allocations).
#[inline]
pub(crate) fn read_exact_bytes<const N: usize>(
    env: &mut JNIEnv,
    arr: &JByteArray,
) -> Option<[u8; N]> {
    let len = match env.get_array_length(arr) {
        Ok(l) if l == N as i32 => l,
        _ => {
            throw(env, "invalid byte array length");
            return None;
        }
    };
    let mut out = [0u8; N];
    if len > 0 {
        let jbuf = unsafe { slice::from_raw_parts_mut(out.as_mut_ptr().cast::<jbyte>(), N) };
        if env.get_byte_array_region(arr, 0, jbuf).is_err() {
            throw(env, "failed to read byte array");
            return None;
        }
    }
    Some(out)
}

/// Writes `data` back into a Java `byte[]` at `offset` with zero intermediate allocations.
#[inline]
pub(crate) fn write_bytes_at(env: &mut JNIEnv, arr: &JByteArray, offset: i32, data: &[u8]) -> bool {
    if data.is_empty() {
        return true;
    }
    match env.set_byte_array_region(arr, offset, as_jbytes(data)) {
        Ok(()) => true,
        Err(_) => {
            throw(env, "failed to write byte array");
            false
        }
    }
}

/// Safely slices a direct `ByteBuffer` over `[offset .. offset + length]`, checking
/// non-null pointer and buffer capacity.
pub(crate) fn direct_buffer_slice<'a>(
    env: &mut JNIEnv,
    buf: &JByteBuffer,
    offset: jint,
    length: jint,
) -> Option<&'a mut [u8]> {
    if offset < 0 || length < 0 {
        throw(env, "invalid offset/length");
        return None;
    }
    let start = offset as usize;
    let len = length as usize;
    let end = match start.checked_add(len) {
        Some(v) => v,
        None => {
            throw(env, "offset/length overflow");
            return None;
        }
    };
    let addr = match env.get_direct_buffer_address(buf) {
        Ok(p) if !p.is_null() => p,
        _ => {
            throw(env, "buffer is not a direct ByteBuffer");
            return None;
        }
    };
    let cap = match env.get_direct_buffer_capacity(buf) {
        Ok(c) => c,
        Err(_) => {
            throw(env, "failed to query direct ByteBuffer capacity");
            return None;
        }
    };
    if end > cap {
        throw(env, "direct ByteBuffer range out of bounds");
        return None;
    }
    Some(unsafe { slice::from_raw_parts_mut(addr.add(start), len) })
}

#[inline]
pub(crate) fn get_rust_string(env: &mut JNIEnv, value: &JString) -> Option<String> {
    env.get_string(value).ok().map(|s| s.into())
}

/// Helper: runs `op` over `[offset .. offset + length]` of a Java `byte[]`, using a
/// 4 KB stack buffer for small slices and a single exact-sized `Vec` for larger ones.
pub(crate) fn with_byte_array_region<F>(
    env: &mut JNIEnv,
    arr: &JByteArray,
    offset: usize,
    length: usize,
    op: F,
) -> Result<(), crate::aes_modes::AesModeError>
where
    F: FnOnce(&mut [u8]) -> Result<(), crate::aes_modes::AesModeError>,
{
    let total = match env.get_array_length(arr) {
        Ok(l) if l >= 0 => l as usize,
        _ => {
            throw(env, "failed to read array length");
            return Ok(());
        }
    };
    let _end = match offset.checked_add(length) {
        Some(v) if v <= total => v,
        _ => {
            throw(env, "invalid offset/length");
            return Ok(());
        }
    };
    if length == 0 {
        return op(&mut []);
    }

    const STACK_CAP: usize = 4096;
    if length <= STACK_CAP {
        let mut stack = [0 as jbyte; STACK_CAP];
        let jslice = &mut stack[..length];
        if env
            .get_byte_array_region(arr, offset as i32, jslice)
            .is_err()
        {
            throw(env, "failed to read byte array");
            return Ok(());
        }
        op(as_u8_mut(jslice))?;
        if env
            .set_byte_array_region(arr, offset as i32, jslice)
            .is_err()
        {
            throw(env, "failed to write byte array");
        }
        Ok(())
    } else {
        let mut buf = vec![0 as jbyte; length];
        if env
            .get_byte_array_region(arr, offset as i32, &mut buf)
            .is_err()
        {
            throw(env, "failed to read byte array");
            return Ok(());
        }
        op(as_u8_mut(&mut buf))?;
        if env.set_byte_array_region(arr, offset as i32, &buf).is_err() {
            throw(env, "failed to write byte array");
        }
        Ok(())
    }
}
