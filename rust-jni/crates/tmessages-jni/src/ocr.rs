//! Pure-Rust Passport MRZ OCR pipeline, replacing `fast-edge.cpp`, `genann.c`,
//! and `secureid_ocr.cpp`.
//!
//! Safety & memory improvements over the original C/C++:
//! - Fixes out-of-bounds `g[-1]` / `g[w*h + ...]` reads in Canny non-max suppression.
//! - Replaces unbounded recursive `trace()` in hysteresis with an iterative workstack,
//!   preventing native thread stack overflow on noisy/dense images.
//! - Shrinks Canny scratch buffers by >60% (`u16` magnitude + `u8` direction).
//! - Replaces `genann.c`'s data-racy 32 KB static sigmoid table with a clean, immutable
//!   `Genann` forward pass using exact `f64::exp` clamping.

use core::f64::consts::PI;

const LOW_THRESHOLD_PERCENTAGE: f64 = 0.8;
const HIGH_THRESHOLD_PERCENTAGE: f64 = 0.10;

pub const MRZ_NN_INPUTS: usize = 150;
pub const MRZ_NN_HIDDEN: usize = 90;
pub const MRZ_NN_OUTPUTS: usize = 37;
pub const MRZ_NN_TOTAL_WEIGHTS: usize =
    (MRZ_NN_INPUTS + 1) * MRZ_NN_HIDDEN + (MRZ_NN_HIDDEN + 1) * MRZ_NN_OUTPUTS;
pub const MRZ_ALPHABET: &[u8; MRZ_NN_OUTPUTS] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890<";

// ---------------------------------------------------------------------------
// Canny edge detection (fast-edge.cpp replacement)
// ---------------------------------------------------------------------------

/// Runs Sobel gradient + bounds-safe NMS + histogram threshold + iterative hysteresis.
pub fn canny_edge_detect(gray: &[u8], width: usize, height: usize) -> Vec<u8> {
    let total = match width.checked_mul(height) {
        Some(n) if n > 0 && gray.len() >= n => n,
        _ => return Vec::new(),
    };
    let mut out = vec![0u8; total];
    if width < 8 || height < 8 {
        return out;
    }

    let mut grad = vec![0u16; total];
    let mut dir = vec![0u8; total];
    let mut nms = vec![0u8; total];

    // 1. Sobel gradient & quantized direction (0..=3)
    for y in 3..height - 3 {
        let row = y * width;
        for x in 3..width - 3 {
            let idx = row + x;
            let gx = 2 * gray[idx + 1] as i32
                + gray[idx - width + 1] as i32
                + gray[idx + width + 1] as i32
                - 2 * gray[idx - 1] as i32
                - gray[idx - width - 1] as i32
                - gray[idx + width - 1] as i32;
            let gy = 2 * gray[idx - width] as i32
                + gray[idx - width + 1] as i32
                + gray[idx - width - 1] as i32
                - 2 * gray[idx + width] as i32
                - gray[idx + width + 1] as i32
                - gray[idx + width - 1] as i32;

            let mag = ((gx * gx + gy * gy) as f64).sqrt();
            grad[idx] = mag.min(u16::MAX as f64) as u16;

            dir[idx] = if gx == 0 {
                2
            } else {
                let g_div = gy as f32 / gx as f32;
                if g_div < 0.0 {
                    if g_div < -2.414_213_7 {
                        0
                    } else if g_div < -0.414_213_57 {
                        1
                    } else {
                        2
                    }
                } else if g_div > 2.414_213_7 {
                    0
                } else if g_div > 0.414_213_57 {
                    3
                } else {
                    2
                }
            };
        }
    }

    // 2. Bounds-safe non-maximum suppression (interior pixels only)
    for y in 1..height - 1 {
        let row = y * width;
        for x in 1..width - 1 {
            let idx = row + x;
            let g = grad[idx];
            let is_max = match dir[idx] {
                0 => g > grad[idx - width] && g > grad[idx + width],
                1 => g > grad[idx - width - 1] && g > grad[idx + width + 1],
                2 => g > grad[idx - 1] && g > grad[idx + 1],
                _ => g > grad[idx - width + 1] && g > grad[idx + width - 1],
            };
            if is_max {
                nms[idx] = g.min(255) as u8;
            }
        }
    }

    // 3. Histogram-based threshold estimation
    let mut histogram = [0usize; 256];
    for &p in &nms {
        histogram[p as usize] += 1;
    }
    let non_zero = total.saturating_sub(histogram[0]);
    if non_zero == 0 {
        return out;
    }
    let target_pixels = (non_zero as f64 * HIGH_THRESHOLD_PERCENTAGE) as usize;
    let mut high_cutoff = 0usize;
    let mut hi_idx = 255isize;
    while hi_idx > 0 && high_cutoff < target_pixels {
        high_cutoff += histogram[hi_idx as usize];
        hi_idx -= 1;
    }
    let high = hi_idx.max(1) as u8;

    let mut lo_idx = 1usize;
    while lo_idx < 255 && histogram[lo_idx] == 0 {
        lo_idx += 1;
    }
    let low =
        (((high as usize + lo_idx) as f64) * LOW_THRESHOLD_PERCENTAGE).clamp(1.0, 255.0) as u8;

    // 4. Iterative hysteresis tracing (prevents native stack overflow)
    let mut stack = Vec::new();
    for y in 0..height {
        let row = y * width;
        for x in 0..width {
            let seed = row + x;
            if nms[seed] >= high && out[seed] == 0 {
                out[seed] = 0xff;
                stack.push(seed);
                while let Some(cur) = stack.pop() {
                    let cy = cur / width;
                    let cx = cur % width;
                    let y0 = cy.saturating_sub(1);
                    let y1 = (cy + 1).min(height - 1);
                    let x0 = cx.saturating_sub(1);
                    let x1 = (cx + 1).min(width - 1);
                    for ny in y0..=y1 {
                        let nrow = ny * width;
                        for nx in x0..=x1 {
                            let nidx = nrow + nx;
                            if out[nidx] == 0 && nms[nidx] >= low {
                                out[nidx] = 0xff;
                                stack.push(nidx);
                            }
                        }
                    }
                }
            }
        }
    }

    out
}

// ---------------------------------------------------------------------------
// Hough line transform & MRZ corner detection
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy)]
struct Line {
    theta: f64,
    r: f64,
}

fn detect_lines(edges: &[u8], width: usize, height: usize, threshold: i32) -> Vec<Line> {
    const MAX_THETA: usize = 180;
    const NEIGHBORHOOD: isize = 4;

    let hough_height = ((2.0f64).sqrt() * width.max(height) as f64) as usize / 2;
    if hough_height <= NEIGHBORHOOD as usize {
        return Vec::new();
    }
    let double_height = hough_height * 2;
    let theta_step = PI / MAX_THETA as f64;

    let mut sin_cos = [(0.0f64, 0.0f64); MAX_THETA];
    for (t, sc) in sin_cos.iter_mut().enumerate() {
        let angle = t as f64 * theta_step;
        *sc = (angle.sin(), angle.cos());
    }

    let mut hough = vec![0i32; MAX_THETA * double_height];
    let center_x = (width / 2) as f64;
    let center_y = (height / 2) as f64;
    let mut num_points = 0usize;

    for y in 0..height {
        let dy = y as f64 - center_y;
        let row = &edges[y * width..(y + 1) * width];
        for (x, &p) in row.iter().enumerate() {
            if p == 0 {
                continue;
            }
            let dx = x as f64 - center_x;
            for (t, &(s, c)) in sin_cos.iter().enumerate() {
                let r = (dx * c + dy * s) as isize + hough_height as isize;
                if r >= 0 && (r as usize) < double_height {
                    hough[t * double_height + r as usize] += 1;
                }
            }
            num_points += 1;
        }
    }

    let mut lines = Vec::new();
    if num_points == 0 {
        return lines;
    }

    for t in 0..MAX_THETA {
        let base = t * double_height;
        for r in (NEIGHBORHOOD as usize)..(double_height - NEIGHBORHOOD as usize) {
            let peak = hough[base + r];
            if peak <= threshold {
                continue;
            }
            let mut is_local_max = true;
            'check: for dt_off in -NEIGHBORHOOD..=NEIGHBORHOOD {
                let dt = (t as isize + dt_off).rem_euclid(MAX_THETA as isize) as usize;
                let dt_base = dt * double_height;
                for dr_off in -NEIGHBORHOOD..=NEIGHBORHOOD {
                    let dr = (r as isize + dr_off) as usize;
                    if hough[dt_base + dr] > peak {
                        is_local_max = false;
                        break 'check;
                    }
                }
            }
            if is_local_max {
                lines.push(Line {
                    theta: t as f64 * theta_step,
                    r: r as f64 - hough_height as f64,
                });
            }
        }
    }

    lines
}

/// Finds the 4 perspective corner points `[tl_x, tl_y, tr_x, tr_y, bl_x, bl_y, br_x, br_y]`
/// of a document inside an `RGBA_8888` image, matching `MrzRecognizer.findCornerPoints`.
pub fn find_corner_points_rgba(
    pixels: &[u8],
    width: usize,
    height: usize,
    stride: usize,
) -> Option<[i32; 8]> {
    if width < 8 || height < 8 || stride < width * 4 {
        return None;
    }
    if pixels.len() < (height - 1) * stride + width * 4 {
        return None;
    }

    let mut gray = Vec::with_capacity(width * height);
    for y in 0..height {
        let row = &pixels[y * stride..y * stride + width * 4];
        for px in row.as_chunks::<4>().0 {
            gray.push(((px[0] as u16 + px[1] as u16 + px[2] as u16) / 3) as u8);
        }
    }

    let edges = canny_edge_detect(&gray, width, height);
    let lines = detect_lines(&edges, width, height, 100);

    let mut parallel_groups: Vec<Vec<Line>> = vec![Vec::new(); 36];
    let mut left: Option<Line> = None;
    let mut right: Option<Line> = None;

    for l in lines {
        let is_horiz = l.theta > PI * 0.4 && l.theta < PI * 0.6;
        let is_vert = l.theta < PI * 0.1 || l.theta > PI * 0.9;
        if !is_horiz && !is_vert {
            continue;
        }
        if is_vert && (l.r as i32).abs() < (height / 4) as i32 {
            continue;
        }
        if is_vert {
            let rk = if l.theta < 0.5 { 1.0 } else { -1.0 };
            if left.is_none_or(|cur| cur.r > l.r * rk) {
                left = Some(l);
            }
            if right.is_none_or(|cur| cur.r < l.r * rk) {
                right = Some(l);
            }
        }
        let bucket = ((l.theta / PI * 36.0).floor() as usize).min(35);
        parallel_groups[bucket].push(l);
    }

    let largest = parallel_groups
        .iter()
        .max_by_key(|g| g.len())
        .map(Vec::as_slice)?;

    let mut top: Option<Line> = None;
    let mut bottom: Option<Line> = None;
    for &l in largest {
        if width > height {
            if top.is_none_or(|cur| cur.r > l.r) {
                top = Some(l);
            }
        } else if top.is_none_or(|cur| l.r.abs() < cur.r.abs()) {
            top = Some(l);
        }
        if bottom.is_none_or(|cur| cur.r < l.r) {
            bottom = Some(l);
        }
    }

    let (top, bottom, left, right) = (top?, bottom?, left?, right?);
    if !(bottom.theta > 1.65 || bottom.theta < 1.55) {
        return None;
    }

    let center_x = width as f64 / 2.0;
    let center_y = height as f64 / 2.0;
    let (lt_sin, lt_cos) = left.theta.sin_cos();
    let (rt_sin, rt_cos) = right.theta.sin_cos();
    let (tt_sin, tt_cos) = top.theta.sin_cos();
    let (bt_sin, bt_cos) = bottom.theta.sin_cos();

    let mut points = [0i32; 8];
    let (mut found_tl, mut found_tr, mut found_bl, mut found_br) = (false, false, false, false);

    let y_start = -(height as i32) / 4;
    for y in y_start..(height as i32) {
        let dy = y as f64 - center_y;
        let lx = (((left.r - (dy * lt_sin)) / lt_cos) + center_x) as i32;
        let ty = (((top.r - ((lx as f64 - center_x) * tt_cos)) / tt_sin) + center_y) as i32;
        if ty == y {
            points[0] = lx;
            points[1] = y;
            found_tl = true;
            if found_tr {
                break;
            }
        }
        let rx = (((right.r - (dy * rt_sin)) / rt_cos) + center_x) as i32;
        let ty_r = (((top.r - ((rx as f64 - center_x) * tt_cos)) / tt_sin) + center_y) as i32;
        if ty_r == y {
            points[2] = rx;
            points[3] = y;
            found_tr = true;
            if found_tl {
                break;
            }
        }
    }

    let y_bottom = (height + height / 3) as i32;
    for y in (0..=y_bottom).rev() {
        let dy = y as f64 - center_y;
        let lx = (((left.r - (dy * lt_sin)) / lt_cos) + center_x) as i32;
        let by = (((bottom.r - ((lx as f64 - center_x) * bt_cos)) / bt_sin) + center_y) as i32;
        if by == y {
            points[4] = lx;
            points[5] = y;
            found_bl = true;
            if found_br {
                break;
            }
        }
        let rx = (((right.r - (dy * rt_sin)) / rt_cos) + center_x) as i32;
        let by_r = (((bottom.r - ((rx as f64 - center_x) * bt_cos)) / bt_sin) + center_y) as i32;
        if by_r == y {
            points[6] = rx;
            points[7] = y;
            found_br = true;
            if found_bl {
                break;
            }
        }
    }

    if found_tl && found_tr && found_bl && found_br {
        Some(points)
    } else {
        None
    }
}

// ---------------------------------------------------------------------------
// Tiled Otsu binarization & MRZ character boxes
// ---------------------------------------------------------------------------

#[allow(clippy::too_many_arguments)]
fn binarize_bitmap_part(
    in_rgba: &[u8],
    out_a8: &mut [u8],
    x0: usize,
    y0: usize,
    part_w: usize,
    part_h: usize,
    in_stride: usize,
    out_stride: usize,
) {
    let mut histogram = [0u32; 256];
    let mut intensity_sum = 0u64;
    let total_px = (part_w * part_h) as f64;
    if total_px == 0.0 {
        return;
    }

    for dy in 0..part_h {
        let y = y0 + dy;
        let in_row = &in_rgba[y * in_stride + x0 * 4..y * in_stride + (x0 + part_w) * 4];
        let out_row = &mut out_a8[y * out_stride + x0..y * out_stride + x0 + part_w];
        for (px, dst) in in_row.as_chunks::<4>().0.iter().zip(out_row.iter_mut()) {
            let l = ((px[0] as u16 + px[1] as u16 + px[2] as u16) / 3) as usize;
            *dst = l as u8;
            histogram[l] += 1;
            intensity_sum += l as u64;
        }
    }

    let mut threshold = 0u8;
    let mut best_sigma = 0.0f64;
    let mut first_count = 0u64;
    let mut first_sum = 0u64;

    for (thresh, &h) in histogram[..255].iter().enumerate() {
        first_count += h as u64;
        first_sum += (thresh as u64) * (h as u64);
        if first_count == 0 || first_count as f64 >= total_px {
            continue;
        }
        let first_prob = first_count as f64 / total_px;
        let second_prob = 1.0 - first_prob;
        let first_mean = first_sum as f64 / first_count as f64;
        let second_mean = (intensity_sum - first_sum) as f64 / (total_px - first_count as f64);
        let delta = first_mean - second_mean;
        let sigma = first_prob * second_prob * delta * delta;
        if sigma > best_sigma {
            best_sigma = sigma;
            threshold = thresh as u8;
        }
    }

    for dy in 0..part_h {
        let y = y0 + dy;
        let in_row = &in_rgba[y * in_stride + x0 * 4..y * in_stride + (x0 + part_w) * 4];
        let out_row = &mut out_a8[y * out_stride + x0..y * out_stride + x0 + part_w];
        for (px, dst) in in_row.as_chunks::<4>().0.iter().zip(out_row.iter_mut()) {
            *dst = if best_sigma > 0.0
                && px[0] <= threshold
                && px[1] <= threshold
                && px[2] <= threshold
            {
                255
            } else {
                0
            };
        }
    }
}

/// Binarizes `in_rgba` into `out_a8` using 120×120 tiled Otsu thresholding and
/// returns MRZ lines of `[left, top, right, bottom]` character boxes (top-to-bottom order).
pub fn binarize_and_find_characters(
    in_rgba: &[u8],
    in_stride: usize,
    out_a8: &mut [u8],
    out_stride: usize,
    width: usize,
    height: usize,
) -> Vec<Vec<[i32; 4]>> {
    if width < 4 || height < 4 || in_stride < width * 4 || out_stride < width {
        return Vec::new();
    }
    if in_rgba.len() < (height - 1) * in_stride + width * 4
        || out_a8.len() < (height - 1) * out_stride + width
    {
        return Vec::new();
    }

    let mut y = 0;
    while y < height {
        let part_h = (height - y).min(120);
        let mut x = 0;
        while x < width {
            let part_w = (width - x).min(120);
            binarize_bitmap_part(in_rgba, out_a8, x, y, part_w, part_h, in_stride, out_stride);
            x += 120;
        }
        y += 120;
    }

    // Remove isolated noise pixels in the lower half (MRZ region).
    for y in (height / 2).max(1)..height.saturating_sub(1) {
        let prev = (y - 1) * out_stride;
        let cur = y * out_stride;
        let next = (y + 1) * out_stride;
        for x in 1..width - 1 {
            let count = (out_a8[prev + x - 1] != 0) as u8
                + (out_a8[prev + x] != 0) as u8
                + (out_a8[prev + x + 1] != 0) as u8
                + (out_a8[cur + x - 1] != 0) as u8
                + (out_a8[cur + x] != 0) as u8
                + (out_a8[cur + x + 1] != 0) as u8
                + (out_a8[next + x - 1] != 0) as u8
                + (out_a8[next + x] != 0) as u8
                + (out_a8[next + x + 1] != 0) as u8;
            if count < 3 {
                out_a8[cur + x] = 0;
            }
        }
    }

    // Find horizontal bands of mostly empty rows from the bottom up.
    let mut empty_ys: Vec<(usize, usize)> = Vec::new();
    let mut consecutive_empty_rows = 0usize;
    let empty_row_thresh = (width / 10) * 8;
    for y in (height / 2..height).rev() {
        let mut consecutive_empty = 0usize;
        let mut max_empty = 0usize;
        let row = &out_a8[y * out_stride..y * out_stride + width];
        for &p in row {
            if p == 0 {
                consecutive_empty += 1;
            } else {
                max_empty = max_empty.max(consecutive_empty);
                consecutive_empty = 0;
            }
        }
        max_empty = max_empty.max(consecutive_empty);
        if max_empty > empty_row_thresh {
            consecutive_empty_rows += 1;
        } else if consecutive_empty_rows > 0 {
            empty_ys.push((y, y + consecutive_empty_rows));
            consecutive_empty_rows = 0;
        }
    }

    let mut lines: Vec<Vec<[i32; 4]>> = Vec::new();
    for pair in empty_ys.windows(2) {
        let p_first = pair[0].0;
        let next_second = pair[1].1;
        if p_first <= next_second {
            continue;
        }
        let line_height = p_first - next_second;
        if line_height < 10 {
            continue;
        }

        let mut empty_xs: Vec<(usize, usize)> = Vec::new();
        let mut consecutive_empty_cols = 0usize;
        for x in 0..width {
            let mut consecutive_empty = 0usize;
            let mut bottom_filled = 0usize;
            for y in next_second..p_first {
                if out_a8[y * out_stride + x] == 0 {
                    consecutive_empty += 1;
                } else {
                    consecutive_empty = 0;
                    if y > p_first.saturating_sub(3) {
                        bottom_filled += 1;
                    }
                }
            }
            if line_height.saturating_sub(consecutive_empty) <= line_height / 15
                && bottom_filled == 0
            {
                consecutive_empty_cols += 1;
            } else if consecutive_empty_cols > 0 {
                empty_xs.push((x - consecutive_empty_cols, x));
                consecutive_empty_cols = 0;
            }
        }
        if consecutive_empty_cols > 0 {
            empty_xs.push((width - consecutive_empty_cols, width));
        }

        if empty_xs.len() <= 30 {
            continue;
        }

        let mut found_left_padding = false;
        let mut rects: Vec<[i32; 4]> = Vec::new();
        for i in 0..empty_xs.len() {
            let h = empty_xs[i];
            if !found_left_padding && h.1 - h.0 > width / 35 {
                found_left_padding = true;
            } else if found_left_padding && h.1 - h.0 > width / 30 {
                if rects.len() >= 30 {
                    break;
                }
                rects.clear();
            }

            if found_left_padding && i + 1 < empty_xs.len() {
                let next_h = empty_xs[i + 1];
                let mut top = next_second;
                let mut bottom = p_first;
                'trim_top: for y in top..bottom {
                    for x in h.1..next_h.0 {
                        if out_a8[y * out_stride + x] != 0 {
                            top = y;
                            break 'trim_top;
                        }
                    }
                }
                'trim_bottom: for y in (top + 1..=bottom).rev() {
                    for x in h.1..next_h.0 {
                        if out_a8[y * out_stride + x] != 0 {
                            bottom = y;
                            break 'trim_bottom;
                        }
                    }
                }
                if bottom.saturating_sub(top) < line_height / 4 {
                    continue;
                }
                if rects.len() < 44 {
                    rects.push([h.1 as i32, top as i32, next_h.0 as i32, bottom as i32]);
                }
            }
        }

        let last_len = rects.len();
        lines.push(rects);
        if (last_len >= 44 && lines.len() == 2) || (last_len >= 30 && lines.len() == 3) {
            break;
        }
    }

    lines.reverse();
    lines
}

// ---------------------------------------------------------------------------
// Minimal feed-forward neural network (genann.c replacement)
// ---------------------------------------------------------------------------

#[inline]
fn sigmoid(a: f64) -> f64 {
    if a < -45.0 {
        0.0
    } else if a > 45.0 {
        1.0
    } else {
        1.0 / (1.0 + (-a).exp())
    }
}

/// Immutable 3-layer (`inputs -> hidden -> outputs`) feed-forward network matching `genann`.
pub struct Genann<'a> {
    inputs: usize,
    hidden: usize,
    outputs: usize,
    weights: &'a [f64],
}

impl<'a> Genann<'a> {
    pub fn new(inputs: usize, hidden: usize, outputs: usize, weights: &'a [f64]) -> Option<Self> {
        let expected = (inputs + 1) * hidden + (hidden + 1) * outputs;
        if inputs == 0 || hidden == 0 || outputs == 0 || weights.len() != expected {
            return None;
        }
        Some(Self {
            inputs,
            hidden,
            outputs,
            weights,
        })
    }

    /// Runs a forward pass into caller-supplied scratch buffers (`hidden_out` & `out`).
    pub fn run(&self, input: &[f64], hidden_out: &mut [f64], out: &mut [f64]) {
        debug_assert_eq!(input.len(), self.inputs);
        debug_assert_eq!(hidden_out.len(), self.hidden);
        debug_assert_eq!(out.len(), self.outputs);

        let mut w_off = 0usize;
        let h_stride = self.inputs + 1;
        for h in hidden_out.iter_mut() {
            let mut sum = -self.weights[w_off];
            let row = &self.weights[w_off + 1..w_off + h_stride];
            for (&w, &x) in row.iter().zip(input.iter()) {
                sum += w * x;
            }
            *h = sigmoid(sum);
            w_off += h_stride;
        }

        let o_stride = self.hidden + 1;
        for o in out.iter_mut() {
            let mut sum = -self.weights[w_off];
            let row = &self.weights[w_off + 1..w_off + o_stride];
            for (&w, &x) in row.iter().zip(hidden_out.iter()) {
                sum += w * x;
            }
            *o = sigmoid(sum);
            w_off += o_stride;
        }
    }
}

/// Recognizes a grid of `num_rows × num_cols` 10×15 `ALPHA_8` glyphs into MRZ text.
pub fn recognize_mrz_glyphs(
    a8_pixels: &[u8],
    width: usize,
    height: usize,
    stride: usize,
    num_rows: usize,
    num_cols: usize,
    weights: &[f64],
) -> Option<String> {
    let ann = Genann::new(MRZ_NN_INPUTS, MRZ_NN_HIDDEN, MRZ_NN_OUTPUTS, weights)?;
    if num_rows == 0 || num_cols == 0 {
        return Some(String::new());
    }
    let req_w = num_cols.checked_mul(10)?;
    let req_h = num_rows.checked_mul(15)?;
    if width < req_w || height < req_h || stride < width {
        return None;
    }
    if a8_pixels.len() < (req_h - 1) * stride + req_w {
        return None;
    }

    let mut input = [0.0f64; MRZ_NN_INPUTS];
    let mut hidden = [0.0f64; MRZ_NN_HIDDEN];
    let mut output = [0.0f64; MRZ_NN_OUTPUTS];
    let mut res = String::with_capacity(num_rows * (num_cols + 1));

    for row in 0..num_rows {
        let off_y = row * 15;
        for col in 0..num_cols {
            let off_x = col * 10;
            for y in 0..15 {
                let row_slice = &a8_pixels[(off_y + y) * stride + off_x..][..10];
                for (x, &p) in row_slice.iter().enumerate() {
                    input[y * 10 + x] = p as f64 / 255.0;
                }
            }
            ann.run(&input, &mut hidden, &mut output);
            let mut best = 0usize;
            for i in 1..MRZ_NN_OUTPUTS {
                if output[i] > output[best] {
                    best = i;
                }
            }
            res.push(MRZ_ALPHABET[best] as char);
        }
        if row + 1 < num_rows {
            res.push('\n');
        }
    }

    Some(res)
}
