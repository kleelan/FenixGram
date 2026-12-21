//! JNI entry points for `org.telegram.messenger.MrzRecognizer`
//! (replacing `fast-edge.cpp`, `genann.c`, and `secureid_ocr.cpp`).

use core::ptr;

use jni::objects::{JByteArray, JClass, JObject};
use jni::sys::{jint, jintArray, jobjectArray, jstring};
use jni::JNIEnv;

#[cfg(target_os = "android")]
use jni::objects::JValue;

#[cfg(target_os = "android")]
use crate::ffi_android::{
    get_bitmap_info, AssetGuard, BitmapGuard, NV12ToARGB, ANDROID_BITMAP_FORMAT_A_8,
    ANDROID_BITMAP_FORMAT_RGBA_8888,
};
#[cfg(target_os = "android")]
use crate::ocr;

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_MrzRecognizer_findCornerPoints<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
) -> jintArray {
    #[cfg(target_os = "android")]
    {
        let raw = env.get_raw();
        let Some(info) = get_bitmap_info(raw, bitmap.as_raw()) else {
            return ptr::null_mut();
        };
        if info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 {
            return ptr::null_mut();
        }
        let Some(guard) = BitmapGuard::lock(raw, bitmap.as_raw(), info) else {
            return ptr::null_mut();
        };
        let Some(points) = ocr::find_corner_points_rgba(
            guard.as_slice(),
            info.width as usize,
            info.height as usize,
            info.stride as usize,
        ) else {
            return ptr::null_mut();
        };
        drop(guard);

        let Ok(arr) = env.new_int_array(8) else {
            return ptr::null_mut();
        };
        if env.set_int_array_region(&arr, 0, &points).is_err() {
            return ptr::null_mut();
        }
        arr.into_raw()
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap);
        ptr::null_mut()
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_MrzRecognizer_binarizeAndFindCharacters<
    'local,
>(
    #[cfg_attr(not(target_os = "android"), allow(unused_mut))] mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    in_bmp: JObject<'local>,
    out_bmp: JObject<'local>,
) -> jobjectArray {
    #[cfg(target_os = "android")]
    {
        let raw = env.get_raw();
        let (Some(in_info), Some(out_info)) = (
            get_bitmap_info(raw, in_bmp.as_raw()),
            get_bitmap_info(raw, out_bmp.as_raw()),
        ) else {
            return ptr::null_mut();
        };
        if in_info.width != out_info.width
            || in_info.height != out_info.height
            || in_info.format != ANDROID_BITMAP_FORMAT_RGBA_8888
            || out_info.format != ANDROID_BITMAP_FORMAT_A_8
        {
            return ptr::null_mut();
        }
        let Some(in_guard) = BitmapGuard::lock(raw, in_bmp.as_raw(), in_info) else {
            return ptr::null_mut();
        };
        let Some(mut out_guard) = BitmapGuard::lock(raw, out_bmp.as_raw(), out_info) else {
            return ptr::null_mut();
        };

        let lines = ocr::binarize_and_find_characters(
            in_guard.as_slice(),
            in_info.stride as usize,
            out_guard.as_mut_slice(),
            out_info.stride as usize,
            in_info.width as usize,
            in_info.height as usize,
        );
        drop(out_guard);
        drop(in_guard);

        if lines.is_empty() {
            return ptr::null_mut();
        }

        let Ok(rect_class) = env.find_class("android/graphics/Rect") else {
            return ptr::null_mut();
        };
        let Ok(rect_array_class) = env.find_class("[Landroid/graphics/Rect;") else {
            return ptr::null_mut();
        };
        let Ok(outer) =
            env.new_object_array(lines.len() as i32, &rect_array_class, JObject::null())
        else {
            return ptr::null_mut();
        };

        for (line_idx, line) in lines.iter().enumerate() {
            let Ok(row_arr) = env.new_object_array(line.len() as i32, &rect_class, JObject::null())
            else {
                return ptr::null_mut();
            };
            for (i, &[l, t, r, b]) in line.iter().enumerate() {
                let Ok(rect) = env.new_object(
                    &rect_class,
                    "(IIII)V",
                    &[
                        JValue::Int(l),
                        JValue::Int(t),
                        JValue::Int(r),
                        JValue::Int(b),
                    ],
                ) else {
                    return ptr::null_mut();
                };
                if env
                    .set_object_array_element(&row_arr, i as i32, &rect)
                    .is_err()
                {
                    return ptr::null_mut();
                }
                let _ = env.delete_local_ref(rect);
            }
            if env
                .set_object_array_element(&outer, line_idx as i32, &row_arr)
                .is_err()
            {
                return ptr::null_mut();
            }
            let _ = env.delete_local_ref(row_arr);
        }
        outer.into_raw()
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, in_bmp, out_bmp);
        ptr::null_mut()
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_MrzRecognizer_performRecognition<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
    num_rows: jint,
    num_cols: jint,
    asset_manager: JObject<'local>,
) -> jstring {
    #[cfg(target_os = "android")]
    {
        if num_rows < 0 || num_cols < 0 || bitmap.is_null() || asset_manager.is_null() {
            return ptr::null_mut();
        }
        let raw = env.get_raw();
        let Some(mut asset) = AssetGuard::open(raw, asset_manager.as_raw(), c"secureid_ocr_nn.dat")
        else {
            return ptr::null_mut();
        };

        let weight_bytes_len = ocr::MRZ_NN_TOTAL_WEIGHTS * core::mem::size_of::<f64>();
        let mut raw_bytes = vec![0u8; weight_bytes_len];
        if !asset.read_exact(&mut raw_bytes) {
            return ptr::null_mut();
        }
        drop(asset);

        let mut weights = Vec::with_capacity(ocr::MRZ_NN_TOTAL_WEIGHTS);
        for chunk in raw_bytes.chunks_exact(8) {
            weights.push(f64::from_le_bytes(chunk.try_into().unwrap()));
        }

        let Some(info) = get_bitmap_info(raw, bitmap.as_raw()) else {
            return ptr::null_mut();
        };
        if info.format != ANDROID_BITMAP_FORMAT_A_8 {
            return ptr::null_mut();
        }
        let Some(guard) = BitmapGuard::lock(raw, bitmap.as_raw(), info) else {
            return ptr::null_mut();
        };
        let text = ocr::recognize_mrz_glyphs(
            guard.as_slice(),
            info.width as usize,
            info.height as usize,
            info.stride as usize,
            num_rows as usize,
            num_cols as usize,
            &weights,
        );
        drop(guard);

        match text {
            Some(s) => env
                .new_string(s)
                .map(|js| js.into_raw())
                .unwrap_or(ptr::null_mut()),
            None => ptr::null_mut(),
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap, num_rows, num_cols, asset_manager);
        ptr::null_mut()
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_MrzRecognizer_setYuvBitmapPixels<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
    jpixels: JByteArray<'local>,
) {
    #[cfg(target_os = "android")]
    {
        let raw = env.get_raw();
        let Some(info) = get_bitmap_info(raw, bitmap.as_raw()) else {
            return;
        };
        if info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 {
            return;
        }
        let w = info.width as usize;
        let h = info.height as usize;
        let y_len = match w.checked_mul(h) {
            Some(n) => n,
            None => return,
        };
        let Some(min_nv12) = y_len.checked_add(w.saturating_mul(h.div_ceil(2))) else {
            return;
        };
        let arr_len = match env.get_array_length(&jpixels) {
            Ok(l) if l >= 0 && (l as usize) >= min_nv12 => l as usize,
            _ => return,
        };
        let mut yuv = vec![0i8; arr_len];
        if env.get_byte_array_region(&jpixels, 0, &mut yuv).is_err() {
            return;
        }
        let yuv_u8 = unsafe { core::slice::from_raw_parts(yuv.as_ptr().cast::<u8>(), yuv.len()) };

        let Some(mut guard) = BitmapGuard::lock(raw, bitmap.as_raw(), info) else {
            return;
        };
        unsafe {
            let _ = NV12ToARGB(
                yuv_u8.as_ptr(),
                info.width as i32,
                yuv_u8.as_ptr().add(y_len),
                info.width as i32,
                guard.as_mut_ptr(),
                info.stride as i32,
                info.width as i32,
                info.height as i32,
            );
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap, jpixels);
    }
}
