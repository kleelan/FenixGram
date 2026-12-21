//! JNI entry points for the 15 `org.telegram.messenger.Utilities` bitmap/pixel
//! operations formerly implemented in `TMessagesProj/jni/image.cpp`.

use jni::objects::{JByteBuffer, JClass, JFloatArray, JIntArray, JObject};
#[cfg(target_os = "android")]
use jni::sys::JNI_TRUE;
use jni::sys::{jboolean, jfloat, jint, JNI_FALSE};
use jni::JNIEnv;

use crate::image_ops;

#[cfg(target_os = "android")]
use crate::ffi_android::{
    bitmap_bytes_per_pixel, get_bitmap_info, ARGBScale, BitmapGuard, ANDROID_BITMAP_FORMAT_A_8,
    ANDROID_BITMAP_FORMAT_RGBA_8888, ANDROID_BITMAP_FORMAT_RGB_565,
};

#[cfg(target_os = "android")]
#[inline]
fn lock_rgba(env: &JNIEnv, bitmap: &JObject) -> Option<BitmapGuard> {
    let raw = env.get_raw();
    let info = get_bitmap_info(raw, bitmap.as_raw())?;
    if info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 {
        return None;
    }
    BitmapGuard::lock(raw, bitmap.as_raw(), info)
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_needInvert<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
) -> jint {
    #[cfg(target_os = "android")]
    {
        let raw = env.get_raw();
        let Some(info) = get_bitmap_info(raw, bitmap.as_raw()) else {
            return 0;
        };
        let Some(guard) = BitmapGuard::lock(raw, bitmap.as_raw(), info) else {
            return 0;
        };
        image_ops::need_invert_rgba(guard.as_slice(), info.width, info.height, info.stride)
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap);
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_blurBitmap<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
    radius: jint,
) {
    #[cfg(target_os = "android")]
    {
        let raw = env.get_raw();
        let Some(info) = get_bitmap_info(raw, bitmap.as_raw()) else {
            return;
        };
        if info.format != ANDROID_BITMAP_FORMAT_RGBA_8888
            && info.format != ANDROID_BITMAP_FORMAT_RGB_565
        {
            return;
        }
        let Some(mut guard) = BitmapGuard::lock(raw, bitmap.as_raw(), info) else {
            return;
        };
        image_ops::blur_bitmap_small(
            guard.as_mut_slice(),
            info.width,
            info.height,
            info.stride,
            radius,
        );
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap, radius);
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_calcCDT<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    hsv_buffer: JByteBuffer<'local>,
    width: jint,
    height: jint,
    buffer: JByteBuffer<'local>,
    calc_buffer: JByteBuffer<'local>,
) {
    if width <= 0 || height <= 0 {
        return;
    }
    let (Ok(hsv_ptr), Ok(hsv_cap)) = (
        env.get_direct_buffer_address(&hsv_buffer),
        env.get_direct_buffer_capacity(&hsv_buffer),
    ) else {
        return;
    };
    let (Ok(res_ptr), Ok(res_cap)) = (
        env.get_direct_buffer_address(&buffer),
        env.get_direct_buffer_capacity(&buffer),
    ) else {
        return;
    };
    let (Ok(calc_ptr), Ok(calc_cap)) = (
        env.get_direct_buffer_address(&calc_buffer),
        env.get_direct_buffer_capacity(&calc_buffer),
    ) else {
        return;
    };
    if hsv_ptr.is_null() || res_ptr.is_null() || calc_ptr.is_null() {
        return;
    }
    let hsv_slice = unsafe { core::slice::from_raw_parts(hsv_ptr, hsv_cap) };
    let res_slice = unsafe { core::slice::from_raw_parts_mut(res_ptr, res_cap) };
    let calc_u32_len = calc_cap / core::mem::size_of::<u32>();
    let calc_slice =
        unsafe { core::slice::from_raw_parts_mut(calc_ptr.cast::<u32>(), calc_u32_len) };

    image_ops::calc_cdt(
        hsv_slice,
        width as u32,
        height as u32,
        res_slice,
        calc_slice,
    );
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_stackBlurBitmap<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
    radius: jint,
) {
    #[cfg(target_os = "android")]
    {
        if radius < 1 {
            return;
        }
        let Some(mut guard) = lock_rgba(&env, &bitmap) else {
            return;
        };
        let info = guard.info();
        image_ops::stack_blur_rgba(
            guard.as_mut_slice(),
            info.width,
            info.height,
            info.stride,
            radius,
        );
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap, radius);
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_drawDitheredGradient<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
    colors: JIntArray<'local>,
    start_x: jint,
    start_y: jint,
    end_x: jint,
    end_y: jint,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        let mut cols = [0i32; 2];
        if env.get_int_array_region(&colors, 0, &mut cols).is_err() {
            return JNI_FALSE;
        }
        let Some(mut guard) = lock_rgba(&env, &bitmap) else {
            return JNI_FALSE;
        };
        let info = guard.info();
        let seed = (cols[0] as u64)
            ^ ((cols[1] as u64).rotate_left(17))
            ^ ((info.width as u64) << 32)
            ^ (info.height as u64);
        if image_ops::draw_dithered_gradient_rgba(
            guard.as_mut_slice(),
            info.width,
            info.height,
            info.stride,
            &cols,
            start_x,
            start_y,
            end_x,
            end_y,
            seed,
        ) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap, colors, start_x, start_y, end_x, end_y);
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_generateGradient<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
    phase: jint,
    progress: jfloat,
    colors: JIntArray<'local>,
) {
    #[cfg(target_os = "android")]
    {
        let mut cols = [0i32; 4];
        if env.get_int_array_region(&colors, 0, &mut cols).is_err() {
            return;
        }
        let mut color_bytes = [0u8; 16];
        for (i, &c) in cols.iter().enumerate() {
            color_bytes[i * 4..(i + 1) * 4].copy_from_slice(&c.to_ne_bytes());
        }
        let Some(mut guard) = lock_rgba(&env, &bitmap) else {
            return;
        };
        let info = guard.info();
        image_ops::generate_gradient_rgba(
            guard.as_mut_slice(),
            info.width,
            info.height,
            info.stride,
            phase,
            progress,
            &color_bytes,
        );
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap, phase, progress, colors);
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_generateQrBackdrop<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
    ring_bitmap: JObject<'local>,
    cell: jfloat,
    count: jint,
    geom: JFloatArray<'local>,
    colors: JIntArray<'local>,
    wave: JFloatArray<'local>,
) {
    #[cfg(target_os = "android")]
    {
        if count < 1 || bitmap.is_null() || geom.is_null() || colors.is_null() {
            return;
        }
        let waving = count > 1 && !wave.is_null();
        let req_geom = if count > 1 { 14 } else { 7 };
        let req_colors = if waving { 7 } else { 3 };
        let mut g_buf = [0.0f32; 14];
        let mut c_buf = [0i32; 7];
        let mut w_buf = [0.0f32; 15];

        if env
            .get_float_array_region(&geom, 0, &mut g_buf[..req_geom])
            .is_err()
            || env
                .get_int_array_region(&colors, 0, &mut c_buf[..req_colors])
                .is_err()
        {
            return;
        }
        let wave_slice = if waving {
            if env.get_float_array_region(&wave, 0, &mut w_buf).is_err() {
                return;
            }
            Some(&w_buf[..])
        } else {
            None
        };

        let Some(mut guard) = lock_rgba(&env, &bitmap) else {
            return;
        };
        let info = guard.info();
        let mut ring_guard = if waving && !ring_bitmap.is_null() {
            let rg = lock_rgba(&env, &ring_bitmap);
            rg.filter(|r| r.info().width == info.width && r.info().height == info.height)
        } else {
            None
        };
        let ring_arg = ring_guard.as_mut().map(|rg| {
            let rs = rg.info().stride;
            (rg.as_mut_slice(), rs)
        });

        image_ops::generate_qr_backdrop_rgba(
            guard.as_mut_slice(),
            info.width,
            info.height,
            info.stride,
            ring_arg,
            cell,
            count,
            &g_buf[..req_geom],
            &c_buf[..req_colors],
            wave_slice,
        );
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap, ring_bitmap, cell, count, geom, colors, wave);
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_copyBitmaps<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    src: JObject<'local>,
    dst: JObject<'local>,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        if src.is_null() || dst.is_null() {
            return JNI_FALSE;
        }
        if env.is_same_object(&src, &dst).unwrap_or(false) {
            return JNI_TRUE;
        }
        let raw = env.get_raw();
        let (Some(s_info), Some(d_info)) = (
            get_bitmap_info(raw, src.as_raw()),
            get_bitmap_info(raw, dst.as_raw()),
        ) else {
            return JNI_FALSE;
        };
        if s_info.width != d_info.width
            || s_info.height != d_info.height
            || s_info.format != d_info.format
        {
            return JNI_FALSE;
        }
        let bpp = bitmap_bytes_per_pixel(s_info.format);
        if bpp == 0 {
            return JNI_FALSE;
        }
        let Some(s_guard) = BitmapGuard::lock(raw, src.as_raw(), s_info) else {
            return JNI_FALSE;
        };
        let Some(mut d_guard) = BitmapGuard::lock(raw, dst.as_raw(), d_info) else {
            return JNI_FALSE;
        };
        if image_ops::copy_bitmap_pixels(
            s_guard.as_slice(),
            s_info.stride,
            d_guard.as_mut_slice(),
            d_info.stride,
            s_info.width,
            s_info.height,
            bpp,
        ) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, src, dst);
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_applySoftLight<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    input_bitmap: JObject<'local>,
    output_bitmap: JObject<'local>,
    color: jint,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        if input_bitmap.is_null()
            || output_bitmap.is_null()
            || env
                .is_same_object(&input_bitmap, &output_bitmap)
                .unwrap_or(true)
        {
            return JNI_FALSE;
        }
        let Some(s_guard) = lock_rgba(&env, &input_bitmap) else {
            return JNI_FALSE;
        };
        let Some(mut d_guard) = lock_rgba(&env, &output_bitmap) else {
            return JNI_FALSE;
        };
        let (si, di) = (s_guard.info(), d_guard.info());
        if si.width != di.width || si.height != di.height {
            return JNI_FALSE;
        }
        if image_ops::apply_soft_light_rgba(
            s_guard.as_slice(),
            si.stride,
            d_guard.as_mut_slice(),
            di.stride,
            si.width,
            si.height,
            color,
        ) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, input_bitmap, output_bitmap, color);
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_applyAlphaInvert<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    input_bitmap: JObject<'local>,
    output_bitmap: JObject<'local>,
    intensity: jint,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        if input_bitmap.is_null()
            || output_bitmap.is_null()
            || env
                .is_same_object(&input_bitmap, &output_bitmap)
                .unwrap_or(true)
        {
            return JNI_FALSE;
        }
        let raw = env.get_raw();
        let (Some(si), Some(di)) = (
            get_bitmap_info(raw, input_bitmap.as_raw()),
            get_bitmap_info(raw, output_bitmap.as_raw()),
        ) else {
            return JNI_FALSE;
        };
        let in_is_rgba = si.format == ANDROID_BITMAP_FORMAT_RGBA_8888;
        let in_is_a8 = si.format == ANDROID_BITMAP_FORMAT_A_8;
        if (!in_is_rgba && !in_is_a8)
            || di.format != ANDROID_BITMAP_FORMAT_RGBA_8888
            || si.width != di.width
            || si.height != di.height
        {
            return JNI_FALSE;
        }
        let Some(s_guard) = BitmapGuard::lock(raw, input_bitmap.as_raw(), si) else {
            return JNI_FALSE;
        };
        let Some(mut d_guard) = BitmapGuard::lock(raw, output_bitmap.as_raw(), di) else {
            return JNI_FALSE;
        };
        if image_ops::apply_alpha_invert(
            s_guard.as_slice(),
            si.stride,
            in_is_rgba,
            d_guard.as_mut_slice(),
            di.stride,
            si.width,
            si.height,
            intensity,
        ) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, input_bitmap, output_bitmap, intensity);
        JNI_FALSE
    }
}

/// Note: preserves the upstream Java spelling `nLibyuvARGBSaleBitmap` (`Sale`, not `Scale`).
#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_nLibyuvARGBSaleBitmap<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    input_bitmap: JObject<'local>,
    output_bitmap: JObject<'local>,
    filter_mode: jint,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        if !(0..=3).contains(&filter_mode) {
            return JNI_FALSE;
        }
        let Some(s_guard) = lock_rgba(&env, &input_bitmap) else {
            return JNI_FALSE;
        };
        let Some(mut d_guard) = lock_rgba(&env, &output_bitmap) else {
            return JNI_FALSE;
        };
        let (si, di) = (s_guard.info(), d_guard.info());
        if si.width > (i32::MAX / 4) as u32
            || di.width > (i32::MAX / 4) as u32
            || si.height > i32::MAX as u32
            || di.height > i32::MAX as u32
            || si.stride > i32::MAX as u32
            || di.stride > i32::MAX as u32
        {
            return JNI_FALSE;
        }
        let rc = unsafe {
            ARGBScale(
                s_guard.as_ptr(),
                si.stride as i32,
                si.width as i32,
                si.height as i32,
                d_guard.as_mut_ptr(),
                di.stride as i32,
                di.width as i32,
                di.height as i32,
                filter_mode,
            )
        };
        if rc == 0 {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, input_bitmap, output_bitmap, filter_mode);
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_averageBitmapColor<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
    left: jint,
    top: jint,
    right: jint,
    bottom: jint,
) -> jint {
    #[cfg(target_os = "android")]
    {
        let Some(guard) = lock_rgba(&env, &bitmap) else {
            return 0;
        };
        let info = guard.info();
        image_ops::average_bitmap_color_rgba(
            guard.as_slice(),
            info.width,
            info.height,
            info.stride,
            left,
            top,
            right,
            bottom,
        )
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap, left, top, right, bottom);
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_expandAlphaToBlack<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    src_bitmap: JObject<'local>,
    dst_bitmap: JObject<'local>,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        if src_bitmap.is_null()
            || dst_bitmap.is_null()
            || env.is_same_object(&src_bitmap, &dst_bitmap).unwrap_or(true)
        {
            return JNI_FALSE;
        }
        let raw = env.get_raw();
        let (Some(si), Some(di)) = (
            get_bitmap_info(raw, src_bitmap.as_raw()),
            get_bitmap_info(raw, dst_bitmap.as_raw()),
        ) else {
            return JNI_FALSE;
        };
        if si.format != ANDROID_BITMAP_FORMAT_A_8
            || di.format != ANDROID_BITMAP_FORMAT_RGBA_8888
            || si.width != di.width
            || si.height != di.height
        {
            return JNI_FALSE;
        }
        let Some(s_guard) = BitmapGuard::lock(raw, src_bitmap.as_raw(), si) else {
            return JNI_FALSE;
        };
        let Some(mut d_guard) = BitmapGuard::lock(raw, dst_bitmap.as_raw(), di) else {
            return JNI_FALSE;
        };
        if image_ops::expand_alpha8_to_rgba(
            s_guard.as_slice(),
            si.stride,
            d_guard.as_mut_slice(),
            di.stride,
            si.width,
            si.height,
        ) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, src_bitmap, dst_bitmap);
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_extractAlpha<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    src_bitmap: JObject<'local>,
    dst_bitmap: JObject<'local>,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        if src_bitmap.is_null()
            || dst_bitmap.is_null()
            || env.is_same_object(&src_bitmap, &dst_bitmap).unwrap_or(true)
        {
            return JNI_FALSE;
        }
        let raw = env.get_raw();
        let (Some(si), Some(di)) = (
            get_bitmap_info(raw, src_bitmap.as_raw()),
            get_bitmap_info(raw, dst_bitmap.as_raw()),
        ) else {
            return JNI_FALSE;
        };
        if si.format != ANDROID_BITMAP_FORMAT_RGBA_8888
            || di.format != ANDROID_BITMAP_FORMAT_A_8
            || si.width != di.width
            || si.height != di.height
        {
            return JNI_FALSE;
        }
        let Some(s_guard) = BitmapGuard::lock(raw, src_bitmap.as_raw(), si) else {
            return JNI_FALSE;
        };
        let Some(mut d_guard) = BitmapGuard::lock(raw, dst_bitmap.as_raw(), di) else {
            return JNI_FALSE;
        };
        if image_ops::extract_alpha_rgba(
            s_guard.as_slice(),
            si.stride,
            d_guard.as_mut_slice(),
            di.stride,
            si.width,
            si.height,
        ) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, src_bitmap, dst_bitmap);
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_Utilities_drawReplyLinePattern<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    bitmap: JObject<'local>,
    color1: jint,
    color2: jint,
    color3: jint,
    bar_height: jint,
    has_color3: jboolean,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        let Some(mut guard) = lock_rgba(&env, &bitmap) else {
            return JNI_FALSE;
        };
        let info = guard.info();
        if image_ops::draw_reply_line_pattern_rgba(
            guard.as_mut_slice(),
            info.width,
            info.height,
            info.stride,
            color1,
            color2,
            color3,
            bar_height,
            has_color3 != 0,
        ) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, bitmap, color1, color2, color3, bar_height, has_color3);
        JNI_FALSE
    }
}
