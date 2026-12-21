//! JNI entry points for `com.exteragram.messenger.fenix.FenixNativeBridge`:
//! MD3 Expressive spring/layout math, sub-region 1D-scratch ARGB blur, and
//! Fenix Monochrome WCAG contrast & palette generation.

use jni::objects::{JClass, JFloatArray, JIntArray};
use jni::sys::{jboolean, jfloat, jint, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use crate::{md3_expressive, monochrome};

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
    match env.get_array_length(&out) {
        Ok(l) if l as usize >= required => {}
        _ => return JNI_FALSE,
    }

    // Zero-allocation stack path for up to 16 tabs (covers all real toolbars).
    const STACK_FLOATS: usize = 16 * 4 + 3;
    if required <= STACK_FLOATS {
        let mut buf = [0.0f32; STACK_FLOATS];
        let slice = &mut buf[..required];
        if !md3_expressive::compute_toolbar_layout(
            count,
            active_progress,
            expanded_width,
            collapsed_width,
            gap,
            compact != 0,
            slice,
        ) {
            return JNI_FALSE;
        }
        return if env.set_float_array_region(&out, 0, slice).is_ok() {
            JNI_TRUE
        } else {
            JNI_FALSE
        };
    }

    let mut buf = vec![0.0f32; required];
    if !md3_expressive::compute_toolbar_layout(
        count,
        active_progress,
        expanded_width,
        collapsed_width,
        gap,
        compact != 0,
        &mut buf,
    ) {
        return JNI_FALSE;
    }
    if env.set_float_array_region(&out, 0, &buf).is_ok() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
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
    if from_idx as usize >= len || to_idx as usize >= len {
        return JNI_FALSE;
    }

    // Zero-allocation stack path for up to 32 tabs.
    let result = if len <= 32 {
        let mut xs = [0.0f32; 32];
        let mut ws = [0.0f32; 32];
        if env
            .get_float_array_region(&tab_xs, 0, &mut xs[..len])
            .is_err()
            || env
                .get_float_array_region(&tab_widths, 0, &mut ws[..len])
                .is_err()
        {
            return JNI_FALSE;
        }
        md3_expressive::compute_chip_indicator(
            &xs[..len],
            &ws[..len],
            from_idx as usize,
            to_idx as usize,
            progress,
            pad_x,
        )
    } else {
        let mut xs = vec![0.0f32; len];
        let mut ws = vec![0.0f32; len];
        if env.get_float_array_region(&tab_xs, 0, &mut xs).is_err()
            || env.get_float_array_region(&tab_widths, 0, &mut ws).is_err()
        {
            return JNI_FALSE;
        }
        md3_expressive::compute_chip_indicator(
            &xs,
            &ws,
            from_idx as usize,
            to_idx as usize,
            progress,
            pad_x,
        )
    };

    match result {
        Some((x, w)) => {
            if env.set_float_array_region(&out, 0, &[x, w]).is_ok() {
                JNI_TRUE
            } else {
                JNI_FALSE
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
    let w = width as usize;
    let h = height as usize;
    let total = w.saturating_mul(h);
    match env.get_array_length(&pixels) {
        Ok(l) if l as usize >= total => {}
        _ => return,
    }

    let x0 = rx.max(0).min(width) as usize;
    let y0 = ry.max(0).min(height) as usize;
    let x1 = (rx.max(0) as usize).saturating_add(rw as usize).min(w);
    let y1 = (ry.max(0) as usize).saturating_add(rh as usize).min(h);
    if x1 <= x0 || y1 <= y0 {
        return;
    }

    // Copy only the active row band [y0..y1] instead of the entire screen buffer.
    let band_offset = (y0 * w) as i32;
    let band_len = (y1 - y0) * w;
    let mut band = vec![0i32; band_len];
    if env
        .get_int_array_region(&pixels, band_offset, &mut band)
        .is_err()
    {
        return;
    }
    md3_expressive::blur_argb_rows(&mut band, w, x0, x1 - x0, y1 - y0, radius as usize);
    let _ = env.set_int_array_region(&pixels, band_offset, &band);
}

// ---------------------------------------------------------------------------
// Fenix Monochrome Engine (register-only zero-allocation JNI)
// ---------------------------------------------------------------------------

#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeEnsureContrast<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    rgb_candidate: jint,
    alpha: jint,
    s0: jint,
    s1: jint,
    s2: jint,
    s3: jint,
    stop_count: jint,
    min_contrast_milli: jint,
) -> jint {
    let stops = [s0, s1, s2, s3];
    let n = (stop_count.clamp(0, 4)) as usize;
    let min_contrast = min_contrast_milli.max(1000) as f32 / 1000.0;
    monochrome::ensure_contrast(rgb_candidate, alpha, &stops[..n], min_contrast)
}

#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeBuildCustomPalette<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    custom_color: jint,
    is_dark: jboolean,
    out: JIntArray<'local>,
) -> jboolean {
    let palette = monochrome::build_custom_palette(custom_color, is_dark != 0);
    if env.set_int_array_region(&out, 0, &palette).is_ok() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeBuildAdaptivePalette<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    app_bg: jint,
    out: JIntArray<'local>,
) -> jboolean {
    let palette = monochrome::build_adaptive_palette(app_bg);
    if env.set_int_array_region(&out, 0, &palette).is_ok() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}
