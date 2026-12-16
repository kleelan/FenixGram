//! JNI entry points that replace the ten `Utilities` natives previously defined
//! in `TMessagesProj/jni/jni.c`.
//!
//! Symbol names and parameter order match the `native` declarations in
//! `org.telegram.messenger.Utilities` exactly, so the Java app keeps working
//! unchanged once these replace the C implementations in the shared library.
//!
//! `JNI_OnLoad` / `JNI_OnUnload` are intentionally *not* reimplemented here;
//! they stay in a small C shim (`integration/jni_onload_stub.c`) because they
//! only fan out to the tgnet / video / ffmpeg / voip registration routines that
//! still live in C++. Keeping the VM plumbing in C avoids fragile raw-JVMTI
//! FFI and keeps this crate focused on the crypto/FS leaves.

use jni::objects::{
    JByteArray, JByteBuffer, JClass, JFloatArray, JIntArray, JObject, JObjectArray, JString,
};
use jni::sys::{jboolean, jbyte, jfloat, jint, jlong, jobjectArray, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use std::path::Path;
use std::ptr;

use crate::{aes_modes, crypto, fs_scan, md3_expressive, plugin_hash, plugin_meta};

#[inline]
fn throw(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new("java/lang/RuntimeException", msg);
}

#[inline]
fn to_jbytes(bytes: &[u8]) -> Vec<jbyte> {
    bytes.iter().map(|&b| b as jbyte).collect()
}

/// Read a whole Java byte[] into a Vec<u8>, throwing on failure.
fn read_bytes(env: &mut JNIEnv, arr: &JByteArray) -> Option<Vec<u8>> {
    match env.convert_byte_array(arr) {
        Ok(v) => Some(v),
        Err(_) => {
            throw(env, "failed to read byte array");
            None
        }
    }
}

/// Write a Vec<u8> back into a Java byte[].
fn write_bytes(env: &mut JNIEnv, arr: &JByteArray, bytes: &[u8]) -> bool {
    let signed = to_jbytes(bytes);
    match env.set_byte_array_region(arr, 0, &signed) {
        Ok(()) => true,
        Err(_) => {
            throw(env, "failed to write byte array");
            false
        }
    }
}

// ---------------------------------------------------------------------------
// AES-IGE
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
    let k = match read_bytes(&mut env, &key) {
        Some(v) => v,
        None => return,
    };
    let v = match read_bytes(&mut env, &iv) {
        Some(v) => v,
        None => return,
    };
    if offset < 0 || length < 0 {
        throw(&mut env, "invalid offset/length");
        return;
    }
    let addr = match env.get_direct_buffer_address(&buffer) {
        Ok(p) if !p.is_null() => p,
        _ => {
            throw(&mut env, "buffer is not a direct ByteBuffer");
            return;
        }
    };
    let data =
        unsafe { core::slice::from_raw_parts_mut(addr.add(offset as usize), length as usize) };
    let result = if encrypt != 0 {
        aes_modes::ige_encrypt(&k, &v, data)
    } else {
        aes_modes::ige_decrypt(&k, &v, data)
    };
    if let Err(e) = result {
        throw(&mut env, &e.to_string());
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
    let mut buf = match read_bytes(&mut env, &buffer) {
        Some(v) => v,
        None => return,
    };
    let k = match read_bytes(&mut env, &key) {
        Some(v) => v,
        None => return,
    };
    let v = match read_bytes(&mut env, &iv) {
        Some(v) => v,
        None => return,
    };
    if offset < 0 || length < 0 || (offset as usize + length as usize) > buf.len() {
        throw(&mut env, "invalid offset/length");
        return;
    }
    let start = offset as usize;
    let end = start + length as usize;
    let result = if encrypt != 0 {
        aes_modes::ige_encrypt(&k, &v, &mut buf[start..end])
    } else {
        aes_modes::ige_decrypt(&k, &v, &mut buf[start..end])
    };
    match result {
        Ok(()) => {
            write_bytes(&mut env, &buffer, &buf);
        }
        Err(e) => throw(&mut env, &e.to_string()),
    }
}

// ---------------------------------------------------------------------------
// PBKDF2-HMAC-SHA512
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_pbkdf2<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    password: JByteArray<'local>,
    salt: JByteArray<'local>,
    dst: JByteArray<'local>,
    iterations: jint,
) -> jint {
    let p = match read_bytes(&mut env, &password) {
        Some(v) => v,
        None => return 0,
    };
    let s = match read_bytes(&mut env, &salt) {
        Some(v) => v,
        None => return 0,
    };
    let d = match read_bytes(&mut env, &dst) {
        Some(v) => v,
        None => return 0,
    };
    let out = crypto::pbkdf2_hmac_sha512(&p, &s, iterations as u32, d.len());
    if write_bytes(&mut env, &dst, &out) {
        1
    } else {
        0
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
    let k = match read_bytes(&mut env, &key) {
        Some(v) => v,
        None => return,
    };
    let v = match read_bytes(&mut env, &iv) {
        Some(v) => v,
        None => return,
    };
    if offset < 0 || length < 0 {
        throw(&mut env, "invalid offset/length");
        return;
    }
    let addr = match env.get_direct_buffer_address(&buffer) {
        Ok(p) if !p.is_null() => p,
        _ => {
            throw(&mut env, "buffer is not a direct ByteBuffer");
            return;
        }
    };
    let data =
        unsafe { core::slice::from_raw_parts_mut(addr.add(offset as usize), length as usize) };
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
    let mut buf = match read_bytes(&mut env, &buffer) {
        Some(v) => v,
        None => return,
    };
    let k = match read_bytes(&mut env, &key) {
        Some(v) => v,
        None => return,
    };
    let v = match read_bytes(&mut env, &iv) {
        Some(v) => v,
        None => return,
    };
    if offset < 0 || length < 0 || (offset as i64 + length) > buf.len() as i64 {
        throw(&mut env, "invalid offset/length");
        return;
    }
    let start = offset as usize;
    let end = start + length as usize;
    let abs = file_offset.max(0) as u64;
    match aes_modes::ctr_seek(&k, &v, abs, &mut buf[start..end]) {
        Ok(()) => {
            write_bytes(&mut env, &buffer, &buf);
        }
        Err(e) => throw(&mut env, &e.to_string()),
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
    let mut buf = match read_bytes(&mut env, &buffer) {
        Some(v) => v,
        None => return,
    };
    let k = match read_bytes(&mut env, &key) {
        Some(v) => v,
        None => return,
    };
    let mut v = match read_bytes(&mut env, &iv) {
        Some(v) => v,
        None => return,
    };
    if length < 0 || length as usize > buf.len() {
        throw(&mut env, "invalid length");
        return;
    }
    if v.len() != 16 {
        throw(&mut env, "IV must be 16 bytes");
        return;
    }
    // The C code ignores `offset` and operates from index 0 over `length`.
    let slice = &mut buf[0..length as usize];
    let result = if encrypt != 0 {
        aes_modes::cbc_encrypt(&k, &v, slice)
    } else {
        if file_offset != 0 {
            // Rewrite the low 32 bits of the IV with ceil(fileOffset / 16).
            let o = (file_offset as i64 + 15) / 16;
            v[12..16].copy_from_slice(&(o as u32).to_be_bytes());
        }
        aes_modes::cbc_decrypt(&k, &v, slice)
    };
    match result {
        Ok(()) => {
            write_bytes(&mut env, &buffer, &buf);
        }
        Err(e) => throw(&mut env, &e.to_string()),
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
    let k = match read_bytes(&mut env, &key) {
        Some(v) => v,
        None => return,
    };
    let v = match read_bytes(&mut env, &iv) {
        Some(v) => v,
        None => return,
    };
    if offset < 0 || length < 0 {
        throw(&mut env, "invalid offset/length");
        return;
    }
    let addr = match env.get_direct_buffer_address(&buffer) {
        Ok(p) if !p.is_null() => p,
        _ => {
            throw(&mut env, "buffer is not a direct ByteBuffer");
            return;
        }
    };
    let data =
        unsafe { core::slice::from_raw_parts_mut(addr.add(offset as usize), length as usize) };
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
// Filesystem helpers
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_getDirSize<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    doc_type: jint,
    subdirs: jboolean,
) -> jlong {
    let s: String = match env.get_string(&path) {
        Ok(s) => s.into(),
        Err(_) => {
            throw(&mut env, "invalid path");
            return 0;
        }
    };
    fs_scan::dir_size(&s, doc_type, subdirs != 0)
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_getLastUsageFileTime<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jlong {
    let s: String = match env.get_string(&path) {
        Ok(s) => s.into(),
        Err(_) => {
            throw(&mut env, "invalid path");
            return 0;
        }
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
    let s: String = match env.get_string(&path) {
        Ok(s) => s.into(),
        Err(_) => {
            throw(&mut env, "invalid path");
            return;
        }
    };
    fs_scan::clear_dir(&s, doc_type, time, subdirs != 0);
}

// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------
// FenixGram MD3 Expressive & Screenshot Privacy helpers
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeStepSpring<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    state_in_out: JFloatArray<'local>,
    target: jfloat,
    stiffness: jfloat,
    damping_ratio: jfloat,
    dt: jfloat,
) -> jboolean {
    let mut state = [0.0f32; 2];
    if env
        .get_float_array_region(&state_in_out, 0, &mut state)
        .is_err()
    {
        return JNI_TRUE;
    }
    let (next_val, next_vel, settled) =
        md3_expressive::step_spring(state[0], target, state[1], stiffness, damping_ratio, dt);
    state[0] = next_val;
    state[1] = next_vel;
    let _ = env.set_float_array_region(&state_in_out, 0, &state);
    if settled {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeComputeToolbarLayout<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    tab_count: jint,
    active_progress: jfloat,
    expanded_width: jfloat,
    collapsed_width: jfloat,
    gap: jfloat,
    compact: jboolean,
    out: JFloatArray<'local>,
) -> jboolean {
    if tab_count <= 0 {
        return JNI_FALSE;
    }
    let count = tab_count as usize;
    let required = count * 4 + 3;
    let len = match env.get_array_length(&out) {
        Ok(l) if l as usize >= required => l as usize,
        _ => return JNI_FALSE,
    };
    let mut buf = vec![0.0f32; len];
    let ok = md3_expressive::compute_toolbar_layout(
        count,
        active_progress,
        expanded_width,
        collapsed_width,
        gap,
        compact != 0,
        &mut buf,
    );
    if !ok {
        return JNI_FALSE;
    }
    if env
        .set_float_array_region(&out, 0, &buf[..required])
        .is_err()
    {
        return JNI_FALSE;
    }
    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeComputeChipIndicator<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    tab_xs: JFloatArray<'local>,
    tab_widths: JFloatArray<'local>,
    from_idx: jint,
    to_idx: jint,
    progress: jfloat,
    pad_x: jfloat,
    out: JFloatArray<'local>,
) -> jboolean {
    if from_idx < 0 || to_idx < 0 {
        return JNI_FALSE;
    }
    let len_x = match env.get_array_length(&tab_xs) {
        Ok(l) if l > 0 => l as usize,
        _ => return JNI_FALSE,
    };
    let len_w = match env.get_array_length(&tab_widths) {
        Ok(l) if l > 0 => l as usize,
        _ => return JNI_FALSE,
    };
    let len = len_x.min(len_w);
    let mut xs = vec![0.0f32; len];
    let mut ws = vec![0.0f32; len];
    if env.get_float_array_region(&tab_xs, 0, &mut xs).is_err()
        || env.get_float_array_region(&tab_widths, 0, &mut ws).is_err()
    {
        return JNI_FALSE;
    }
    match md3_expressive::compute_chip_indicator(
        &xs,
        &ws,
        from_idx as usize,
        to_idx as usize,
        progress,
        pad_x,
    ) {
        Some((x, w)) => {
            let pair = [x, w];
            if env.set_float_array_region(&out, 0, &pair).is_err() {
                JNI_FALSE
            } else {
                JNI_TRUE
            }
        }
        None => JNI_FALSE,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeBlurArgbRegion<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JIntArray<'local>,
    width: jint,
    height: jint,
    rx: jint,
    ry: jint,
    rw: jint,
    rh: jint,
    radius: jint,
) {
    if width <= 0 || height <= 0 || rw <= 0 || rh <= 0 || radius <= 0 {
        return;
    }
    let total = (width as usize).saturating_mul(height as usize);
    let len = match env.get_array_length(&pixels) {
        Ok(l) if (l as usize) >= total => l as usize,
        _ => return,
    };
    let mut buf = vec![0i32; len];
    if env.get_int_array_region(&pixels, 0, &mut buf).is_err() {
        return;
    }
    md3_expressive::blur_argb_region(
        &mut buf,
        width as usize,
        height as usize,
        rx.max(0) as usize,
        ry.max(0) as usize,
        rw.max(0) as usize,
        rh.max(0) as usize,
        radius.max(1) as usize,
    );
    let _ = env.set_int_array_region(&pixels, 0, &buf);
}

// ---------------------------------------------------------------------------
// Plugin-system bridge (`com.exteragram.messenger.plugins.utils.RustPluginBridge`)
//
// These entry points accelerate the Python plugin engine's hot startup paths:
// metadata parsing for every `.py` plugin and SHA-256 verification of fetched
// SDK archives. Every method is *advisory*: on any doubt it returns null and the
// Kotlin/Python caller keeps using its original implementation.
// ---------------------------------------------------------------------------

/// Build a `java.lang.String[]` from a slice of Rust strings.
fn string_array<'a>(
    env: &mut JNIEnv<'a>,
    items: &[String],
) -> jni::errors::Result<JObjectArray<'a>> {
    let string_class = env.find_class("java/lang/String")?;
    let array = env.new_object_array(items.len() as i32, string_class, JObject::null())?;
    for (index, item) in items.iter().enumerate() {
        let value = env.new_string(item)?;
        env.set_object_array_element(&array, index as i32, JObject::from(value))?;
    }
    Ok(array)
}

fn get_rust_string(env: &mut JNIEnv, value: &JString) -> Option<String> {
    env.get_string(value).ok().map(|s| s.into())
}

/// Parse plugin metadata in Rust. Returns a flat `[key0, value0, key1, ...]`
/// array, or null to signal "fall back to the Python parser".
#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_plugins_utils_RustPluginBridge_nativeParseMetadata<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jobjectArray {
    let Some(path) = get_rust_string(&mut env, &path) else {
        return ptr::null_mut();
    };
    let Some(metadata) = plugin_meta::parse_file_cached(Path::new(&path)) else {
        return ptr::null_mut();
    };

    let mut flat: Vec<String> = Vec::with_capacity(metadata.len() * 2);
    for (key, value) in metadata {
        flat.push(key);
        flat.push(value);
    }

    match string_array(&mut env, &flat) {
        Ok(array) => array.into_raw(),
        Err(_) => ptr::null_mut(),
    }
}

/// SHA-256 of a file as lowercase hex, or null on error.
#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_plugins_utils_RustPluginBridge_nativeSha256File<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jstring {
    let Some(path) = get_rust_string(&mut env, &path) else {
        return ptr::null_mut();
    };
    let Some(digest) = plugin_hash::sha256_file(Path::new(&path)) else {
        return ptr::null_mut();
    };
    match env.new_string(digest) {
        Ok(value) => value.into_raw(),
        Err(_) => ptr::null_mut(),
    }
}

/// Identifies the Rust layer. Useful for logging / diagnostics from Kotlin and
/// from Python via the Chaquopy bridge.
#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_plugins_utils_RustPluginBridge_nativeVersion<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    match env.new_string("tmessages-jni/0.2.0") {
        Ok(value) => value.into_raw(),
        Err(_) => ptr::null_mut(),
    }
}
