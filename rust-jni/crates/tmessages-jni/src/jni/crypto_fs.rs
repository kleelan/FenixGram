//! JNI entry points for `org.telegram.messenger.Utilities` crypto, filesystem,
//! and symlink helpers (replacing `jni.c` and `readlink*` in `utilities.cpp`).

use std::path::Path;
use std::ptr;

use jni::objects::{JByteArray, JByteBuffer, JClass, JString};
use jni::sys::{jboolean, jbyte, jint, jlong, jstring};
use jni::JNIEnv;

use crate::jni::{
    direct_buffer_slice, get_rust_string, read_exact_bytes, throw, with_byte_array_region,
    write_bytes_at,
};
use crate::{aes_modes, crypto, fs_scan};

// ---------------------------------------------------------------------------
// AES-IGE (with streaming IV writeback)
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_aesIgeEncryption<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    buffer: JByteBuffer<'local>,
    key: JByteArray<'local>,
    iv: JByteArray<'local>,
    encrypt: jboolean,
    offset: jint,
    length: jint,
) {
    let Some(k) = read_exact_bytes::<32>(&mut env, &key) else {
        return;
    };
    let Some(mut v) = read_exact_bytes::<32>(&mut env, &iv) else {
        return;
    };
    let Some(data) = direct_buffer_slice(&mut env, &buffer, offset, length) else {
        return;
    };
    let result = if encrypt != 0 {
        aes_modes::ige_encrypt(&k, &mut v, data)
    } else {
        aes_modes::ige_decrypt(&k, &mut v, data)
    };
    match result {
        Ok(()) => {
            // Write updated IV back so multi-chunk streaming calls chain identically to OpenSSL.
            let _ = write_bytes_at(&mut env, &iv, 0, &v);
        }
        Err(e) => throw(&mut env, &e.to_string()),
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_aesIgeEncryptionByteArray<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    buffer: JByteArray<'local>,
    key: JByteArray<'local>,
    iv: JByteArray<'local>,
    encrypt: jboolean,
    offset: jint,
    length: jint,
) {
    if offset < 0 || length < 0 {
        throw(&mut env, "invalid offset/length");
        return;
    }
    let Some(k) = read_exact_bytes::<32>(&mut env, &key) else {
        return;
    };
    let Some(mut v) = read_exact_bytes::<32>(&mut env, &iv) else {
        return;
    };
    let result = with_byte_array_region(
        &mut env,
        &buffer,
        offset as usize,
        length as usize,
        |data| {
            if encrypt != 0 {
                aes_modes::ige_encrypt(&k, &mut v, data)
            } else {
                aes_modes::ige_decrypt(&k, &mut v, data)
            }
        },
    );
    match result {
        Ok(()) => {
            let _ = write_bytes_at(&mut env, &iv, 0, &v);
        }
        Err(e) => throw(&mut env, &e.to_string()),
    }
}

// ---------------------------------------------------------------------------
// PBKDF2-HMAC-SHA512 (zero-allocation stack fast-path)
// ---------------------------------------------------------------------------

fn read_small_or_vec<const S: usize>(
    env: &mut JNIEnv,
    arr: &JByteArray,
    stack: &mut [jbyte; S],
) -> Option<Option<Vec<jbyte>>> {
    let len = match env.get_array_length(arr) {
        Ok(l) if l >= 0 => l as usize,
        _ => {
            throw(env, "failed to read array length");
            return None;
        }
    };
    if len <= S {
        if len > 0
            && env
                .get_byte_array_region(arr, 0, &mut stack[..len])
                .is_err()
        {
            throw(env, "failed to read byte array");
            return None;
        }
        Some(None)
    } else {
        let mut v = vec![0 as jbyte; len];
        if env.get_byte_array_region(arr, 0, &mut v).is_err() {
            throw(env, "failed to read byte array");
            return None;
        }
        Some(Some(v))
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_pbkdf2<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    password: JByteArray<'local>,
    salt: JByteArray<'local>,
    dst: JByteArray<'local>,
    iterations: jint,
) -> jint {
    let mut p_stack = [0 as jbyte; 256];
    let p_len = match env.get_array_length(&password) {
        Ok(l) if l >= 0 => l as usize,
        _ => return 0,
    };
    let Some(p_vec) = read_small_or_vec(&mut env, &password, &mut p_stack) else {
        return 0;
    };

    let mut s_stack = [0 as jbyte; 256];
    let s_len = match env.get_array_length(&salt) {
        Ok(l) if l >= 0 => l as usize,
        _ => return 0,
    };
    let Some(s_vec) = read_small_or_vec(&mut env, &salt, &mut s_stack) else {
        return 0;
    };

    // Only query dst length — never copy uninitialized destination bytes from Java.
    let dk_len = match env.get_array_length(&dst) {
        Ok(l) if l >= 0 => l as usize,
        _ => {
            throw(&mut env, "failed to query dst array length");
            return 0;
        }
    };

    let p_bytes: &[u8] = match p_vec.as_ref() {
        Some(v) => unsafe { core::slice::from_raw_parts(v.as_ptr().cast::<u8>(), v.len()) },
        None => unsafe { core::slice::from_raw_parts(p_stack.as_ptr().cast::<u8>(), p_len) },
    };
    let s_bytes: &[u8] = match s_vec.as_ref() {
        Some(v) => unsafe { core::slice::from_raw_parts(v.as_ptr().cast::<u8>(), v.len()) },
        None => unsafe { core::slice::from_raw_parts(s_stack.as_ptr().cast::<u8>(), s_len) },
    };

    let iter = iterations.max(1) as u32;
    if dk_len <= 256 {
        let mut out_stack = [0u8; 256];
        let out = &mut out_stack[..dk_len];
        crypto::pbkdf2_hmac_sha512_into(p_bytes, s_bytes, iter, out);
        i32::from(write_bytes_at(&mut env, &dst, 0, out))
    } else {
        let out = crypto::pbkdf2_hmac_sha512(p_bytes, s_bytes, iter, dk_len);
        i32::from(write_bytes_at(&mut env, &dst, 0, &out))
    }
}

// ---------------------------------------------------------------------------
// AES-CTR
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_aesCtrDecryption<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    buffer: JByteBuffer<'local>,
    key: JByteArray<'local>,
    iv: JByteArray<'local>,
    offset: jint,
    length: jint,
) {
    let Some(k) = read_exact_bytes::<32>(&mut env, &key) else {
        return;
    };
    let Some(v) = read_exact_bytes::<16>(&mut env, &iv) else {
        return;
    };
    let Some(data) = direct_buffer_slice(&mut env, &buffer, offset, length) else {
        return;
    };
    if let Err(e) = aes_modes::ctr128(&k, &v, data) {
        throw(&mut env, &e.to_string());
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_aesCtrDecryptionByteArray<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    buffer: JByteArray<'local>,
    key: JByteArray<'local>,
    iv: JByteArray<'local>,
    offset: jint,
    length: jlong,
    file_offset: jint,
) {
    if offset < 0 || length < 0 {
        throw(&mut env, "invalid offset/length");
        return;
    }
    let Some(k) = read_exact_bytes::<32>(&mut env, &key) else {
        return;
    };
    let Some(v) = read_exact_bytes::<16>(&mut env, &iv) else {
        return;
    };
    let abs = file_offset.max(0) as u64;
    let result = with_byte_array_region(
        &mut env,
        &buffer,
        offset as usize,
        length as usize,
        |data| aes_modes::ctr_seek(&k, &v, abs, data),
    );
    if let Err(e) = result {
        throw(&mut env, &e.to_string());
    }
}

// ---------------------------------------------------------------------------
// AES-CBC
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_aesCbcEncryptionByteArray<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    buffer: JByteArray<'local>,
    key: JByteArray<'local>,
    iv: JByteArray<'local>,
    _offset: jint,
    length: jint,
    file_offset: jint,
    encrypt: jint,
) {
    if length < 0 {
        throw(&mut env, "invalid length");
        return;
    }
    let Some(k) = read_exact_bytes::<32>(&mut env, &key) else {
        return;
    };
    let Some(mut v) = read_exact_bytes::<16>(&mut env, &iv) else {
        return;
    };
    // The original C implementation ignores `offset` and operates from index 0 over `length`.
    let result = with_byte_array_region(&mut env, &buffer, 0, length as usize, |data| {
        if encrypt != 0 {
            aes_modes::cbc_encrypt(&k, &v, data)
        } else {
            if file_offset != 0 {
                let o = (file_offset as i64 + 15) / 16;
                v[12..16].copy_from_slice(&(o as u32).to_be_bytes());
            }
            aes_modes::cbc_decrypt(&k, &v, data)
        }
    });
    if let Err(e) = result {
        throw(&mut env, &e.to_string());
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_aesCbcEncryption<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    buffer: JByteBuffer<'local>,
    key: JByteArray<'local>,
    iv: JByteArray<'local>,
    offset: jint,
    length: jint,
    encrypt: jint,
) {
    let Some(k) = read_exact_bytes::<32>(&mut env, &key) else {
        return;
    };
    let Some(v) = read_exact_bytes::<16>(&mut env, &iv) else {
        return;
    };
    let Some(data) = direct_buffer_slice(&mut env, &buffer, offset, length) else {
        return;
    };
    let result = if encrypt != 0 {
        aes_modes::cbc_encrypt(&k, &v, data)
    } else {
        aes_modes::cbc_decrypt(&k, &v, data)
    };
    if let Err(e) = result {
        throw(&mut env, &e.to_string());
    }
}

// ---------------------------------------------------------------------------
// Filesystem & symlink helpers
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_getDirSize<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    doc_type: jint,
    subdirs: jboolean,
) -> jlong {
    let Some(s) = get_rust_string(&mut env, &path) else {
        throw(&mut env, "invalid path");
        return 0;
    };
    fs_scan::dir_size(&s, doc_type, subdirs != 0)
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_getLastUsageFileTime<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jlong {
    let Some(s) = get_rust_string(&mut env, &path) else {
        throw(&mut env, "invalid path");
        return 0;
    };
    fs_scan::last_usage_file_time(&s)
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_clearDir<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    doc_type: jint,
    time: jlong,
    subdirs: jboolean,
) {
    let Some(s) = get_rust_string(&mut env, &path) else {
        throw(&mut env, "invalid path");
        return;
    };
    fs_scan::clear_dir(&s, doc_type, time, subdirs != 0);
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_readlink<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jstring {
    let Some(s) = get_rust_string(&mut env, &path) else {
        return ptr::null_mut();
    };
    match fs_scan::read_symlink(Path::new(&s)) {
        Some(target) => env
            .new_string(target)
            .map(|js| js.into_raw())
            .unwrap_or(ptr::null_mut()),
        None => ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_readlinkFd<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    fd: jint,
) -> jstring {
    match fs_scan::read_fd_symlink(fd) {
        Some(target) => env
            .new_string(target)
            .map(|js| js.into_raw())
            .unwrap_or(ptr::null_mut()),
        None => ptr::null_mut(),
    }
}
