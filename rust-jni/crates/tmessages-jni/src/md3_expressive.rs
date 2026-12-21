//! High-performance MD3 Expressive spring physics, layout math, and low-RAM
//! 1D-scratch ARGB box blur exposed to FenixGram via JNI.

/// Maximum single integration sub-step (seconds) for unconditional spring stability.
const MAX_SUBSTEP_DT: f32 = 0.004;
/// Maximum clamped frame delta (seconds) to absorb frame hitches cleanly.
const MAX_FRAME_DT: f32 = 0.05;
const VALUE_EPSILON: f32 = 0.001;
const VELOCITY_EPSILON: f32 = 0.005;

/// Advances a damped harmonic oscillator `(value, velocity)` toward `target`
/// over `dt` seconds using fixed-cap sub-stepping.
///
/// Returns `(next_value, next_velocity, settled)`.
#[inline]
pub fn step_spring(
    mut value: f32,
    target: f32,
    mut velocity: f32,
    stiffness: f32,
    damping_ratio: f32,
    dt: f32,
) -> (f32, f32, bool) {
    if !value.is_finite() || !target.is_finite() || !velocity.is_finite() {
        return (target, 0.0, true);
    }
    if stiffness <= 0.0 || dt <= 0.0 {
        let settled = (target - value).abs() < VALUE_EPSILON && velocity.abs() < VELOCITY_EPSILON;
        return (
            if settled { target } else { value },
            if settled { 0.0 } else { velocity },
            settled,
        );
    }

    let clamped_dt = dt.min(MAX_FRAME_DT);
    let damping = 2.0 * damping_ratio.max(0.05) * stiffness.sqrt();
    let steps = ((clamped_dt / MAX_SUBSTEP_DT).ceil() as usize).max(1);
    let sub_dt = clamped_dt / (steps as f32);

    for _ in 0..steps {
        let displacement = value - target;
        let accel = -stiffness * displacement - damping * velocity;
        velocity += accel * sub_dt;
        value += velocity * sub_dt;
    }

    let settled = (target - value).abs() < VALUE_EPSILON && velocity.abs() < VELOCITY_EPSILON;
    if settled {
        (target, 0.0, true)
    } else {
        (value, velocity, false)
    }
}

/// Computes per-tab `[x, width, corner_radius_factor, label_alpha]` and the
/// active indicator pill `[pill_x, pill_width, pill_radius_factor]` for
/// MD3 Expressive bottom toolbars in a single allocation-free pass.
///
/// `out` must have length `>= tab_count * 4 + 3`.
/// Returns `true` if `out` was populated, `false` on invalid arguments.
pub fn compute_toolbar_layout(
    tab_count: usize,
    active_progress: f32,
    expanded_width: f32,
    collapsed_width: f32,
    gap: f32,
    compact: bool,
    out: &mut [f32],
) -> bool {
    if tab_count == 0 || out.len() < tab_count * 4 + 3 {
        return false;
    }

    let clamped_progress = active_progress.clamp(0.0, (tab_count - 1) as f32);
    let mut cursor_x = 0.0f32;
    let mut pill_x = 0.0f32;
    let mut pill_w = 0.0f32;
    let mut pill_radius_factor = if compact { 0.30 } else { 0.50 };

    for i in 0..tab_count {
        let dist = (clamped_progress - i as f32).abs().min(1.0);
        let w = 1.0 - dist;
        let weight = w * w * (3.0 - 2.0 * w);

        let item_w = if compact {
            collapsed_width
        } else {
            collapsed_width + (expanded_width - collapsed_width) * weight
        };
        let corner_factor = if compact { 0.50 - 0.20 * weight } else { 0.50 };
        let label_alpha = if compact { 0.0 } else { weight };

        let base = i * 4;
        out[base] = cursor_x;
        out[base + 1] = item_w;
        out[base + 2] = corner_factor;
        out[base + 3] = label_alpha;

        pill_x += cursor_x * weight;
        pill_w += item_w * weight;
        if compact {
            pill_radius_factor = 0.30 + 0.20 * (1.0 - weight).min(0.5);
        }

        cursor_x += item_w + gap;
    }

    let tail = tab_count * 4;
    out[tail] = pill_x;
    out[tail + 1] = pill_w.max(collapsed_width);
    out[tail + 2] = pill_radius_factor;
    true
}

/// Computes the MD3 Expressive chip indicator `[x, width]` transitioning between
/// `from_idx` and `to_idx` at normalized `progress` (supports slight spring overshoot).
pub fn compute_chip_indicator(
    tab_xs: &[f32],
    tab_widths: &[f32],
    from_idx: usize,
    to_idx: usize,
    progress: f32,
    pad_x: f32,
) -> Option<(f32, f32)> {
    let len = tab_xs.len().min(tab_widths.len());
    if len == 0 || from_idx >= len || to_idx >= len {
        return None;
    }

    let x0 = tab_xs[from_idx] - pad_x;
    let w0 = tab_widths[from_idx] + pad_x * 2.0;
    let x1 = tab_xs[to_idx] - pad_x;
    let w1 = tab_widths[to_idx] + pad_x * 2.0;

    let base_x = x0 + (x1 - x0) * progress;
    let base_w = w0 + (w1 - w0) * progress;

    let clamped_t = progress.clamp(0.0, 1.0);
    let mid_bell = 4.0 * clamped_t * (1.0 - clamped_t);
    let stretch = if from_idx != to_idx {
        ((x1 - x0).abs() * 0.10).min(14.0) * mid_bell
    } else {
        0.0
    };

    Some((base_x - stretch * 0.5, (base_w + stretch).max(1.0)))
}

/// Applies a 3-pass separable box blur in-place over `[x0..x0+region_w, 0..region_h]`
/// inside a pre-sliced contiguous band of `rows` with row stride `width`.
///
/// Uses a single 1D scratch line buffer (`max(region_w, region_h) * 4` bytes) instead
/// of a full 2D region copy.
pub fn blur_argb_rows(
    rows: &mut [i32],
    width: usize,
    x0: usize,
    region_w: usize,
    region_h: usize,
    radius: usize,
) {
    if width == 0
        || region_w == 0
        || region_h == 0
        || radius == 0
        || x0.saturating_add(region_w) > width
        || rows.len() < region_h.saturating_mul(width)
    {
        return;
    }

    let r = radius.min(region_w.max(region_h)).max(1);
    let mut line = vec![0i32; region_w.max(region_h)];

    for _pass in 0..3 {
        // Horizontal pass: copy each row slice into 1D scratch, write averaged pixels back.
        for row in 0..region_h {
            let row_start = row * width + x0;
            let row_slice = &mut rows[row_start..row_start + region_w];
            line[..region_w].copy_from_slice(row_slice);

            let mut sum_a = 0i32;
            let mut sum_r = 0i32;
            let mut sum_g = 0i32;
            let mut sum_b = 0i32;
            let mut count = 0i32;

            let init_end = (r + 1).min(region_w);
            for &p in &line[..init_end] {
                sum_a += (p >> 24) & 0xff;
                sum_r += (p >> 16) & 0xff;
                sum_g += (p >> 8) & 0xff;
                sum_b += p & 0xff;
                count += 1;
            }

            for (col, dst) in row_slice.iter_mut().enumerate() {
                *dst = ((sum_a / count) << 24)
                    | ((sum_r / count) << 16)
                    | ((sum_g / count) << 8)
                    | (sum_b / count);

                let add_col = col + r + 1;
                if add_col < region_w {
                    let p = line[add_col];
                    sum_a += (p >> 24) & 0xff;
                    sum_r += (p >> 16) & 0xff;
                    sum_g += (p >> 8) & 0xff;
                    sum_b += p & 0xff;
                    count += 1;
                }
                if col >= r {
                    let p = line[col - r];
                    sum_a -= (p >> 24) & 0xff;
                    sum_r -= (p >> 16) & 0xff;
                    sum_g -= (p >> 8) & 0xff;
                    sum_b -= p & 0xff;
                    count -= 1;
                }
            }
        }

        // Vertical pass: copy each column into 1D scratch, write averaged pixels back.
        for col in 0..region_w {
            let px = x0 + col;
            for (row, slot) in line[..region_h].iter_mut().enumerate() {
                *slot = rows[row * width + px];
            }

            let mut sum_a = 0i32;
            let mut sum_r = 0i32;
            let mut sum_g = 0i32;
            let mut sum_b = 0i32;
            let mut count = 0i32;

            let init_end = (r + 1).min(region_h);
            for &p in &line[..init_end] {
                sum_a += (p >> 24) & 0xff;
                sum_r += (p >> 16) & 0xff;
                sum_g += (p >> 8) & 0xff;
                sum_b += p & 0xff;
                count += 1;
            }

            for row in 0..region_h {
                rows[row * width + px] = ((sum_a / count) << 24)
                    | ((sum_r / count) << 16)
                    | ((sum_g / count) << 8)
                    | (sum_b / count);

                let add_row = row + r + 1;
                if add_row < region_h {
                    let p = line[add_row];
                    sum_a += (p >> 24) & 0xff;
                    sum_r += (p >> 16) & 0xff;
                    sum_g += (p >> 8) & 0xff;
                    sum_b += p & 0xff;
                    count += 1;
                }
                if row >= r {
                    let p = line[row - r];
                    sum_a -= (p >> 24) & 0xff;
                    sum_r -= (p >> 16) & 0xff;
                    sum_g -= (p >> 8) & 0xff;
                    sum_b -= p & 0xff;
                    count -= 1;
                }
            }
        }
    }
}

/// Applies a fast 3-pass separable box blur (Gaussian approximation) in-place
/// over the clamped `[rx, ry, rw, rh]` rectangle of an `ARGB_8888` pixel buffer.
#[allow(clippy::too_many_arguments)]
pub fn blur_argb_region(
    pixels: &mut [i32],
    width: usize,
    height: usize,
    rx: usize,
    ry: usize,
    rw: usize,
    rh: usize,
    radius: usize,
) {
    if width == 0 || height == 0 || radius == 0 || pixels.len() < width.saturating_mul(height) {
        return;
    }
    let x0 = rx.min(width);
    let y0 = ry.min(height);
    let x1 = rx.saturating_add(rw).min(width);
    let y1 = ry.saturating_add(rh).min(height);
    if x1 <= x0 || y1 <= y0 {
        return;
    }

    let start = y0 * width;
    let end = y1 * width;
    blur_argb_rows(&mut pixels[start..end], width, x0, x1 - x0, y1 - y0, radius);
}
