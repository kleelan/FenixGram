//! JNI entry points for `com.exteragram.messenger.plugins.utils.RustPluginBridge`.

use std::path::Path;
use std::ptr;

use jni::objects::{JClass, JObject, JObjectArray, JString};
use jni::sys::{jobjectArray, jstring};
use jni::JNIEnv;

use crate::jni::get_rust_string;
use crate::{plugin_hash, plugin_meta};

fn string_array<'a>(
    env: &mut JNIEnv<'a>,
    items: &[String],
) -> jni::errors::Result<JObjectArray<'a>> {
    let string_class = env.find_class("java/lang/String")?;
    let array = env.new_object_array(items.len() as i32, string_class, JObject::null())?;
    for (index, item) in items.iter().enumerate() {
        let value = env.new_string(item)?;
        env.set_object_array_element(&array, index as i32, &value)?;
        let _ = env.delete_local_ref(value);
    }
    Ok(array)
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
    env.new_string(digest)
        .map(|v| v.into_raw())
        .unwrap_or(ptr::null_mut())
}

/// Identifies the linked Rust JNI layer.
#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_plugins_utils_RustPluginBridge_nativeVersion<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    env.new_string("tmessages-jni/0.3.0")
        .map(|v| v.into_raw())
        .unwrap_or(ptr::null_mut())
}
