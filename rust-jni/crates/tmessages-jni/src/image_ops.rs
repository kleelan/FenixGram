//! Pure-Rust pixel and bitmap pipeline replacing `TMessagesProj/jni/image.cpp`.
//!
//! Key memory & safety improvements over the C++ original:
//! - `stack_blur_rgba`: replaces 44+ MB of `r/g/b/a/dv` heap arrays and C VLAs with a
//!   single 1D line buffer (`max(w, h) * 4` bytes) and `(2*r+1)` ring stack (~10 KB total).
//! - `draw_dithered_gradient_rgba`: replaces the 165 MB float grid (and fixes its buggy
//!   `position + info.height` row-stride indexing and thread-unsafe `rand()`) with two
//!   rolling error rows (~26 KB for 1080 px width) and an inline Xorshift64* TPDF PRNG.
//! - `generate_gradient_rgba`: replaces unbounded per-thread `thread_local float *pixelCache`
//!   leaks with a bounded shared cache for small grids (`w * h <= 32_768`, max 256 KB total)
//!   and hoists point interpolation out of the pixel loop.
//! - `apply_soft_light_rgba`: replaces 128 KB of permanent static `.bss` LUTs with 768 bytes
//!   of pre-composited per-call stack LUTs (single lookup per channel, 0 KB static RAM).
//! - `need_invert_rgba`: guards against `0.0 / 0.0` `NaN` when all pixels are transparent.

use std::sync::{Arc, Mutex};

const MAX_SMALL_PIXELS: usize = 150 * 150;
const MAX_SWIRL_CACHE_PIXELS: usize = 32_768;
const MAX_REPLY_PERIOD: usize = 256;

pub const PG_ENHANCE_HIST_BINS: usize = 256;
pub const PG_ENHANCE_SEGMENTS: usize = 4;
const PG_TOTAL_SEGMENTS: usize = PG_ENHANCE_SEGMENTS * PG_ENHANCE_SEGMENTS;

// ---------------------------------------------------------------------------
// needInvert
// ---------------------------------------------------------------------------

/// Mirrors `Utilities.needInvert`, fixing the `total == 0` division-by-zero `NaN`.
pub fn need_invert_rgba(pixels: &[u8], width: u32, height: u32, stride: u32) -> i32 {
    if width == 0 || height == 0 || stride == 0 || stride != width.saturating_mul(4) {
        return 0;
    }
    let pixel_count = (width as usize).saturating_mul(height as usize);
    if pixel_count > MAX_SMALL_PIXELS {
        return 0;
    }
    let stride_u = stride as usize;
    if pixels.len() < (height as usize - 1) * stride_u + width as usize * 4 {
        return 0;
    }

    let mut has_alpha = false;
    let mut matching = 0u32;
    let mut total = 0u32;

    for y in 0..height as usize {
        let row = &pixels[y * stride_u..y * stride_u + width as usize * 4];
        for px in row.as_chunks::<4>().0.iter() {
            let a = px[3];
            let alpha = a as f32 / 255.0;

            let r = (px[0] as f32 * alpha) as u8;
            let g = (px[1] as f32 * alpha) as u8;
            let b = (px[2] as f32 * alpha) as u8;

            let cmax = r.max(g).max(b);
            let cmin = r.min(g).min(b);

            let brightness = cmax as f32 / 255.0;
            let saturation = if cmax != 0 {
                (cmax - cmin) as f32 / cmax as f32
            } else {
                0.0
            };

            if a < 255 {
                has_alpha = true;
            }
            if a > 0 {
                total += 1;
                if saturation < 0.1 && brightness < 0.25 {
                    matching += 1;
                }
            }
        }
    }

    if has_alpha && total > 0 && (matching as f32 / total as f32) > 0.85 {
        1
    } else {
        0
    }
}

// ---------------------------------------------------------------------------
// fastBlur / fastBlurMore (RGBA_8888 and RGB_565 thumbnails <= 150x150)
// ---------------------------------------------------------------------------

#[inline]
fn get_colors_rgba(p: &[u8]) -> u64 {
    p[0] as u64 | ((p[1] as u64) << 16) | ((p[2] as u64) << 32) | ((p[3] as u64) << 48)
}

#[inline]
fn get_colors_565(p: &[u8]) -> u64 {
    let val = u16::from_ne_bytes([p[0], p[1]]) as u64;
    let r = (((val & 0xF800) >> 11) * 255) / 31;
    let g = (((val & 0x07E0) >> 5) * 255) / 63;
    let b = ((val & 0x001F) * 255) / 31;
    r | (g << 16) | (b << 32)
}

/// Blurs small `RGBA_8888` or `RGB_565` bitmaps (`w * h <= 150 * 150`) using the
/// exact 64-bit packed quadratic filter from `image.cpp`.
pub fn blur_bitmap_small(pixels: &mut [u8], width: u32, height: u32, stride: u32, radius: i32) {
    if width == 0 || height == 0 || stride == 0 || !(1..=15).contains(&radius) {
        return;
    }
    let w = width as usize;
    let h = height as usize;
    let st = stride as usize;
    let r = radius as usize;
    let div = r * 2 + 1;
    if div >= w || div >= h || w.saturating_mul(h) > MAX_SMALL_PIXELS {
        return;
    }

    let is_565 = st == w * 2;
    let bpp = if is_565 { 2 } else { 4 };
    if st != w * bpp {
        return;
    }
    if pixels.len() < (h - 1) * st + w * bpp {
        return;
    }

    let shift: u32 = match radius {
        1 => 2,
        3 => 4,
        // fastBlurMore always shifts by 6 for radius > 3.
        _ if radius > 3 => 6,
        _ => return,
    };

    let r1 = r + 1;
    let r_u64 = r as u64;
    let r1_u64 = r1 as u64;
    let tri = (r1_u64 * (r1_u64 + 1)) >> 1;
    let mut rgb = vec![0u64; w * h];

    let read_px = |row: &[u8], x: usize| -> u64 {
        if is_565 {
            get_colors_565(&row[x * 2..x * 2 + 2])
        } else {
            get_colors_rgba(&row[x * 4..x * 4 + 4])
        }
    };

    // Horizontal pass
    let we = w - r1;
    for y in 0..h {
        let row = &pixels[y * st..y * st + w * bpp];
        let mut cur = read_px(row, 0);
        let mut rgballsum = 0u64.wrapping_sub(r_u64.wrapping_mul(cur));
        let mut rgbsum = cur.wrapping_mul(tri);

        for i in 1..=r {
            cur = read_px(row, i);
            rgbsum = rgbsum.wrapping_add(cur.wrapping_mul((r1 - i) as u64));
            rgballsum = rgballsum.wrapping_add(cur);
        }

        for x in 0..w {
            let start = x.saturating_sub(r1);
            let end = if x < we { x + r1 } else { w - 1 };
            rgb[y * w + x] = (rgbsum >> shift) & 0x00FF_00FF_00FF_00FF;
            let p_s = read_px(row, start);
            let p_m = read_px(row, x);
            let p_e = read_px(row, end);
            rgballsum = rgballsum
                .wrapping_add(p_s)
                .wrapping_sub(p_m.wrapping_mul(2))
                .wrapping_add(p_e);
            rgbsum = rgbsum.wrapping_add(rgballsum);
        }
    }

    // Vertical pass
    let he = h - r1;
    for x in 0..w {
        let mut rgballsum = 0u64.wrapping_sub(r_u64.wrapping_mul(rgb[x]));
        let mut rgbsum = rgb[x].wrapping_mul(tri);
        for i in 1..=r {
            let v = rgb[i * w + x];
            rgbsum = rgbsum.wrapping_add(v.wrapping_mul((r1 - i) as u64));
            rgballsum = rgballsum.wrapping_add(v);
        }

        for y in 0..h {
            let res = rgbsum >> shift;
            let yi = y * st + x * bpp;
            if is_565 {
                pixels[yi] = (((res >> 13) & 0xe0) | ((res >> 35) & 0x1f)) as u8;
                pixels[yi + 1] = ((res & 0xf8) | ((res >> 21) & 0x7)) as u8;
            } else {
                pixels[yi] = res as u8;
                pixels[yi + 1] = (res >> 16) as u8;
                pixels[yi + 2] = (res >> 32) as u8;
                pixels[yi + 3] = (res >> 48) as u8;
            }
            let start = y.saturating_sub(r1);
            let end = if y < he { y + r1 } else { h - 1 };
            rgballsum = rgballsum
                .wrapping_add(rgb[x + start * w])
                .wrapping_sub(rgb[x + y * w].wrapping_mul(2))
                .wrapping_add(rgb[x + end * w]);
            rgbsum = rgbsum.wrapping_add(rgballsum);
        }
    }
}

// ---------------------------------------------------------------------------
// calcCDT (4x4 tile CLAHE)
// ---------------------------------------------------------------------------

/// Computes the 4×4 tile CLAHE CDF lookup texture used by Telegram's photo enhancer.
pub fn calc_cdt(
    hsv_bytes: &[u8],
    width: u32,
    height: u32,
    result: &mut [u8],
    calc_u32: &mut [u32],
) {
    let w = width as usize;
    let h = height as usize;
    let req_hsv = match w.checked_mul(h).and_then(|v| v.checked_mul(4)) {
        Some(n) if n > 0 => n,
        _ => return,
    };
    let req_calc = PG_TOTAL_SEGMENTS * 2 + PG_TOTAL_SEGMENTS * PG_ENHANCE_HIST_BINS * 2;
    let req_res = PG_TOTAL_SEGMENTS * PG_ENHANCE_HIST_BINS * 4;
    if hsv_bytes.len() < req_hsv || calc_u32.len() < req_calc || result.len() < req_res {
        return;
    }

    let image_w = width as f32;
    let image_h = height as f32;
    let tile_area = ((image_w / PG_ENHANCE_SEGMENTS as f32).floor()
        * (image_h / PG_ENHANCE_SEGMENTS as f32).floor()) as u32;
    if tile_area == 0 {
        return;
    }
    let clip_limit = (1.25f32 * tile_area as f32 / PG_ENHANCE_HIST_BINS as f32).max(1.0) as u32;
    let scale = 255.0f32 / tile_area as f32;

    let (cdfs_min, rest) = calc_u32.split_at_mut(PG_TOTAL_SEGMENTS);
    let (cdfs_max, rest) = rest.split_at_mut(PG_TOTAL_SEGMENTS);
    let (cdfs, hist) = rest.split_at_mut(PG_TOTAL_SEGMENTS * PG_ENHANCE_HIST_BINS);
    hist[..PG_TOTAL_SEGMENTS * PG_ENHANCE_HIST_BINS].fill(0);

    let x_mul = PG_ENHANCE_SEGMENTS as f32 / image_w;
    let y_mul = PG_ENHANCE_SEGMENTS as f32 / image_h;

    for i in 0..h {
        let ty = ((i as f32 * y_mul) as usize).min(PG_ENHANCE_SEGMENTS - 1);
        let row_off = i * w * 4;
        for j in 0..w {
            let tx = ((j as f32 * x_mul) as usize).min(PG_ENHANCE_SEGMENTS - 1);
            let t = ty * PG_ENHANCE_SEGMENTS + tx;
            let bin = hsv_bytes[row_off + j * 4 + 2] as usize;
            hist[t * PG_ENHANCE_HIST_BINS + bin] += 1;
        }
    }

    for i in 0..PG_TOTAL_SEGMENTS {
        let base = i * PG_ENHANCE_HIST_BINS;
        let tile_hist = &mut hist[base..base + PG_ENHANCE_HIST_BINS];
        let tile_cdf = &mut cdfs[base..base + PG_ENHANCE_HIST_BINS];

        if clip_limit > 0 {
            let mut clipped = 0u32;
            for bin in tile_hist.iter_mut() {
                if *bin > clip_limit {
                    clipped += *bin - clip_limit;
                    *bin = clip_limit;
                }
            }
            let redist = clipped / PG_ENHANCE_HIST_BINS as u32;
            let residual = clipped - redist * PG_ENHANCE_HIST_BINS as u32;
            for (j, bin) in tile_hist.iter_mut().enumerate() {
                *bin += redist + u32::from((j as u32) < residual);
            }
        }

        tile_cdf.copy_from_slice(tile_hist);

        let mut h_min = PG_ENHANCE_HIST_BINS - 1;
        for (j, &v) in tile_cdf.iter().enumerate() {
            if v != 0 {
                h_min = j;
                break;
            }
        }

        let mut cdf = 0u32;
        for slot in &mut tile_cdf[h_min..PG_ENHANCE_HIST_BINS] {
            cdf += *slot;
            *slot = (cdf as f32 * scale).min(255.0) as u32;
        }

        cdfs_min[i] = tile_cdf[h_min];
        cdfs_max[i] = tile_cdf[PG_ENHANCE_HIST_BINS - 1];
    }

    for j in 0..PG_TOTAL_SEGMENTS {
        let y_off = j * PG_ENHANCE_HIST_BINS * 4;
        let c_min = cdfs_min[j] as u8;
        let c_max = cdfs_max[j] as u8;
        let tile_cdf = &cdfs[j * PG_ENHANCE_HIST_BINS..(j + 1) * PG_ENHANCE_HIST_BINS];
        for (i, &c) in tile_cdf.iter().enumerate() {
            let idx = y_off + i * 4;
            result[idx] = c as u8;
            result[idx + 1] = c_min;
            result[idx + 2] = c_max;
            result[idx + 3] = 255;
        }
    }
}

// ---------------------------------------------------------------------------
// Low-RAM separable StackBlur (RGBA_8888)
// ---------------------------------------------------------------------------

/// Separable StackBlur using ~`max(w, h) * 4 + (2*r+1) * 16` bytes instead of
/// the original C++ implementation's `16 * w * h + 1024 * divsum` bytes (~44 MB+).
pub fn stack_blur_rgba(pixels: &mut [u8], width: u32, height: u32, stride: u32, radius: i32) {
    if radius < 1 || width == 0 || height == 0 {
        return;
    }
    let w = width as usize;
    let h = height as usize;
    let st = stride as usize;
    if st < w * 4 {
        return;
    }
    if pixels.len() < (h - 1) * st + w * 4 {
        return;
    }

    let r = radius as usize;
    let wm = w - 1;
    let hm = h - 1;
    let div = r + r + 1;
    let r1 = (r + 1) as i32;
    let divsum_i = ((div + 1) >> 1) as i64;
    let divsum = (divsum_i * divsum_i) as i32;

    let mut stack = vec![[0i32; 4]; div];
    // 1D line scratch prevents in-place horizontal/vertical read-after-write aliasing.
    let mut line = vec![[0u8; 4]; w.max(h)];

    // Horizontal pass
    for y in 0..h {
        let row_base = y * st;
        for (x, dst) in line[..w].iter_mut().enumerate() {
            let off = row_base + x * 4;
            *dst = [
                pixels[off],
                pixels[off + 1],
                pixels[off + 2],
                pixels[off + 3],
            ];
        }

        let mut sum = [0i32; 4];
        let mut insum = [0i32; 4];
        let mut outsum = [0i32; 4];

        for i in -(r as isize)..=(r as isize) {
            let px = line[i.clamp(0, wm as isize) as usize];
            let sir = [px[0] as i32, px[1] as i32, px[2] as i32, px[3] as i32];
            stack[(i + r as isize) as usize] = sir;
            let rbs = r1 - i.unsigned_abs() as i32;
            for c in 0..4 {
                sum[c] += sir[c] * rbs;
                if i > 0 {
                    insum[c] += sir[c];
                } else {
                    outsum[c] += sir[c];
                }
            }
        }

        let mut sp = r;
        for x in 0..w {
            let off = row_base + x * 4;
            pixels[off] = (sum[0] / divsum) as u8;
            pixels[off + 1] = (sum[1] / divsum) as u8;
            pixels[off + 2] = (sum[2] / divsum) as u8;
            pixels[off + 3] = (sum[3] / divsum) as u8;

            for c in 0..4 {
                sum[c] -= outsum[c];
            }

            let stackstart = (sp + div - r) % div;
            for c in 0..4 {
                outsum[c] -= stack[stackstart][c];
            }

            let next_idx = (x + r + 1).min(wm);
            let px = line[next_idx];
            let sir = [px[0] as i32, px[1] as i32, px[2] as i32, px[3] as i32];
            stack[stackstart] = sir;
            for c in 0..4 {
                insum[c] += sir[c];
                sum[c] += insum[c];
            }

            sp = (sp + 1) % div;
            let out_sir = stack[sp];
            for c in 0..4 {
                outsum[c] += out_sir[c];
                insum[c] -= out_sir[c];
            }
        }
    }

    // Vertical pass
    for x in 0..w {
        for (y, dst) in line[..h].iter_mut().enumerate() {
            let off = y * st + x * 4;
            *dst = [
                pixels[off],
                pixels[off + 1],
                pixels[off + 2],
                pixels[off + 3],
            ];
        }

        let mut sum = [0i32; 4];
        let mut insum = [0i32; 4];
        let mut outsum = [0i32; 4];

        for i in -(r as isize)..=(r as isize) {
            let px = line[i.clamp(0, hm as isize) as usize];
            let sir = [px[0] as i32, px[1] as i32, px[2] as i32, px[3] as i32];
            stack[(i + r as isize) as usize] = sir;
            let rbs = r1 - i.unsigned_abs() as i32;
            for c in 0..4 {
                sum[c] += sir[c] * rbs;
                if i > 0 {
                    insum[c] += sir[c];
                } else {
                    outsum[c] += sir[c];
                }
            }
        }

        let mut sp = r;
        for y in 0..h {
            let off = y * st + x * 4;
            pixels[off] = (sum[0] / divsum) as u8;
            pixels[off + 1] = (sum[1] / divsum) as u8;
            pixels[off + 2] = (sum[2] / divsum) as u8;
            pixels[off + 3] = (sum[3] / divsum) as u8;

            for c in 0..4 {
                sum[c] -= outsum[c];
            }

            let stackstart = (sp + div - r) % div;
            for c in 0..4 {
                outsum[c] -= stack[stackstart][c];
            }

            let next_idx = (y + r + 1).min(hm);
            let px = line[next_idx];
            let sir = [px[0] as i32, px[1] as i32, px[2] as i32, px[3] as i32];
            stack[stackstart] = sir;
            for c in 0..4 {
                insum[c] += sir[c];
                sum[c] += insum[c];
            }

            sp = (sp + 1) % div;
            let out_sir = stack[sp];
            for c in 0..4 {
                outsum[c] += out_sir[c];
                insum[c] -= out_sir[c];
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Rolling-row Floyd-Steinberg dithered gradient
// ---------------------------------------------------------------------------

#[inline]
fn xorshift64star(state: &mut u64) -> u64 {
    let mut x = *state;
    x ^= x >> 12;
    x ^= x << 25;
    x ^= x >> 27;
    *state = x;
    x.wrapping_mul(0x2545_F491_4F6C_DD1D)
}

#[inline]
fn tpdf_noise(state: &mut u64) -> f32 {
    let a = (xorshift64star(state) >> 40) as f32 * (1.0 / 16_777_216.0);
    let b = (xorshift64star(state) >> 40) as f32 * (1.0 / 16_777_216.0);
    (a - b) / 255.0
}

/// Draws a Floyd-Steinberg + TPDF dithered linear gradient into an `RGBA_8888` bitmap.
/// Uses two rolling error rows (`2 * (w + 2) * 12` bytes) instead of a full-image float buffer.
#[allow(clippy::too_many_arguments)]
pub fn draw_dithered_gradient_rgba(
    pixels: &mut [u8],
    width: u32,
    height: u32,
    stride: u32,
    colors: &[i32; 2],
    start_x: i32,
    start_y: i32,
    end_x: i32,
    end_y: i32,
    seed: u64,
) -> bool {
    let w = width as usize;
    let h = height as usize;
    let st = stride as usize;
    if w == 0 || h == 0 || st < w * 4 || pixels.len() < (h - 1) * st + w * 4 {
        return false;
    }

    // Java 0xAARRGGBB -> RGBA_8888 memory bytes [R, G, B, A].
    let c0 = [
        ((colors[0] as u32 >> 16) & 0xff) as f32 / 255.0,
        ((colors[0] as u32 >> 8) & 0xff) as f32 / 255.0,
        (colors[0] as u32 & 0xff) as f32 / 255.0,
    ];
    let c1 = [
        ((colors[1] as u32 >> 16) & 0xff) as f32 / 255.0,
        ((colors[1] as u32 >> 8) & 0xff) as f32 / 255.0,
        (colors[1] as u32 & 0xff) as f32 / 255.0,
    ];
    let dc = [c1[0] - c0[0], c1[1] - c0[1], c1[2] - c0[2]];

    let vx = (end_x - start_x) as f32;
    let vy = (end_y - start_y) as f32;
    let v_sq = vx * vx + vy * vy;
    let inv_v_sq = if v_sq > 0.0 { 1.0 / v_sq } else { 0.0 };

    let mut err_cur = vec![[0.0f32; 3]; w + 2];
    let mut err_next = vec![[0.0f32; 3]; w + 2];
    let mut rng = if seed == 0 {
        0x9E37_79B9_7F4A_7C15
    } else {
        seed
    };

    for y in 0..h {
        let row_off = y * st;
        let fy = (y as i32 - start_y) as f32 * vy;
        for x in 0..w {
            let ex = x + 1;
            let noise = tpdf_noise(&mut rng);
            let fraction = ((x as i32 - start_x) as f32 * vx + fy) * inv_v_sq;
            let px = row_off + x * 4;
            pixels[px + 3] = 255;

            for ch in 0..3 {
                let val = (c0[ch] + fraction * dc[ch] + noise + err_cur[ex][ch]).clamp(0.0, 1.0);
                let q = (val * 255.0).round();
                pixels[px + ch] = q as u8;
                let err = val - q / 255.0;
                err_cur[ex + 1][ch] += err * (7.0 / 16.0);
                err_next[ex - 1][ch] += err * (3.0 / 16.0);
                err_next[ex][ch] += err * (5.0 / 16.0);
                err_next[ex + 1][ch] += err * (1.0 / 16.0);
            }
        }
        core::mem::swap(&mut err_cur, &mut err_next);
        err_next.fill([0.0; 3]);
    }
    true
}

// ---------------------------------------------------------------------------
// Swirl mesh gradient (bounded shared cache)
// ---------------------------------------------------------------------------

const GRADIENT_POSITIONS: [(f32, f32); 8] = [
    (0.80, 0.10),
    (0.60, 0.20),
    (0.35, 0.25),
    (0.25, 0.60),
    (0.20, 0.90),
    (0.40, 0.80),
    (0.65, 0.75),
    (0.75, 0.40),
];

struct SwirlCache {
    width: u32,
    height: u32,
    coords: Arc<Vec<[f32; 2]>>,
}

static SWIRL_CACHE: Mutex<Option<SwirlCache>> = Mutex::new(None);

#[inline]
fn swirl_coord(x: u32, y: u32, width: u32, height: u32) -> [f32; 2] {
    let dx = x as f32 / width as f32 - 0.5;
    let dy = y as f32 / height as f32 - 0.5;
    let dist = (dx * dx + dy * dy).sqrt();
    let swirl = 0.35 * dist;
    let theta = swirl * swirl * 0.8 * 8.0;
    let (s, c) = theta.sin_cos();
    [
        (0.5 + dx * c - dy * s).clamp(0.0, 1.0),
        (0.5 + dx * s + dy * c).clamp(0.0, 1.0),
    ]
}

#[inline]
fn gather_positions(phase: i32) -> [(f32, f32); 4] {
    let mut out = [(0.0f32, 0.0f32); 4];
    for (i, slot) in out.iter_mut().enumerate() {
        let pos = (phase + (i as i32) * 2).rem_euclid(8) as usize;
        let (px, py) = GRADIENT_POSITIONS[pos];
        *slot = (px, 1.0 - py);
    }
    out
}

/// Renders Telegram's animated swirl mesh gradient into an `RGBA_8888` bitmap.
/// Preserves the original B/G/R byte order from `image.cpp` (colors come from `jint[]`).
pub fn generate_gradient_rgba(
    pixels: &mut [u8],
    width: u32,
    height: u32,
    stride: u32,
    phase: i32,
    progress: f32,
    colors_bytes: &[u8; 16],
) {
    let w = width as usize;
    let h = height as usize;
    let st = stride as usize;
    if w == 0 || h == 0 || st < w * 4 || pixels.len() < (h - 1) * st + w * 4 {
        return;
    }

    let prev_phase = if phase + 1 > 7 { 0 } else { phase + 1 };
    let previous = gather_positions(prev_phase);
    let current = gather_positions(phase);

    let colors_count = if colors_bytes[12] == 0
        && colors_bytes[13] == 0
        && colors_bytes[14] == 0
        && colors_bytes[15] == 0
    {
        3
    } else {
        4
    };

    // Hoist point interpolation & float color conversion out of the pixel loop.
    let mut pts = [[0.0f32; 2]; 4];
    let mut cols = [[0.0f32; 3]; 4];
    for i in 0..colors_count {
        pts[i][0] = previous[i].0 + (current[i].0 - previous[i].0) * progress;
        pts[i][1] = previous[i].1 + (current[i].1 - previous[i].1) * progress;
        cols[i][0] = colors_bytes[i * 4] as f32 / 255.0;
        cols[i][1] = colors_bytes[i * 4 + 1] as f32 / 255.0;
        cols[i][2] = colors_bytes[i * 4 + 2] as f32 / 255.0;
    }

    let use_cache = w.saturating_mul(h) <= MAX_SWIRL_CACHE_PIXELS;
    let cached_coords = if use_cache {
        if let Ok(mut guard) = SWIRL_CACHE.lock() {
            let needs_rebuild = match guard.as_ref() {
                Some(c) => c.width != width || c.height != height,
                None => true,
            };
            if needs_rebuild {
                let mut coords = Vec::with_capacity(w * h);
                for y in 0..height {
                    for x in 0..width {
                        coords.push(swirl_coord(x, y, width, height));
                    }
                }
                *guard = Some(SwirlCache {
                    width,
                    height,
                    coords: Arc::new(coords),
                });
            }
            guard.as_ref().map(|c| Arc::clone(&c.coords))
        } else {
            None
        }
    } else {
        None
    };

    for y in 0..h {
        let row_off = y * st;
        for x in 0..w {
            let [px, py] = match cached_coords.as_ref() {
                Some(c) => c[y * w + x],
                None => swirl_coord(x as u32, y as u32, width, height),
            };
            let mut dist_sum = 0.0f32;
            let mut r = 0.0f32;
            let mut g = 0.0f32;
            let mut b = 0.0f32;

            for i in 0..colors_count {
                let dx = px - pts[i][0];
                let dy = py - pts[i][1];
                let mut d = (0.9 - (dx * dx + dy * dy).sqrt()).max(0.0);
                let d2 = d * d;
                d = d2 * d2;
                dist_sum += d;
                r += d * cols[i][0];
                g += d * cols[i][1];
                b += d * cols[i][2];
            }

            let out = row_off + x * 4;
            if dist_sum > 0.0 {
                pixels[out] = (b / dist_sum * 255.0) as u8;
                pixels[out + 1] = (g / dist_sum * 255.0) as u8;
                pixels[out + 2] = (r / dist_sum * 255.0) as u8;
            } else {
                pixels[out] = 0;
                pixels[out + 1] = 0;
                pixels[out + 2] = 0;
            }
            pixels[out + 3] = 0xff;
        }
    }
}

// ---------------------------------------------------------------------------
// QR share backdrop
// ---------------------------------------------------------------------------

#[derive(Default, Clone, Copy)]
struct QrScene {
    is_radial: bool,
    px: f32,
    py: f32,
    dx: f32,
    dy: f32,
    scale: f32,
    mid: f32,
    c: [[f32; 3]; 3],
}

impl QrScene {
    fn from_slices(g: &[f32], colors: &[i32]) -> Self {
        let mut c = [[0.0f32; 3]; 3];
        for i in 0..3 {
            let v = colors[i] as u32;
            c[i][0] = ((v >> 16) & 0xff) as f32;
            c[i][1] = ((v >> 8) & 0xff) as f32;
            c[i][2] = (v & 0xff) as f32;
        }
        Self {
            is_radial: (g[0] as i32) == 1,
            px: g[1],
            py: g[2],
            dx: g[3],
            dy: g[4],
            scale: g[5],
            mid: g[6],
            c,
        }
    }

    #[inline]
    fn color_at(&self, x: f32, y: f32) -> [f32; 3] {
        let t = if self.is_radial {
            let ox = x - self.px;
            let oy = y - self.py;
            (ox * ox + oy * oy).sqrt() * self.scale
        } else {
            ((x - self.px) * self.dx + (y - self.py) * self.dy) * self.scale
        }
        .clamp(0.0, 1.0);

        let (a, b, k) = if t < self.mid {
            (
                self.c[0],
                self.c[1],
                if self.mid > 0.0 { t / self.mid } else { 1.0 },
            )
        } else {
            (
                self.c[1],
                self.c[2],
                if self.mid < 1.0 {
                    (t - self.mid) / (1.0 - self.mid)
                } else {
                    1.0
                },
            )
        };
        [
            a[0] + (b[0] - a[0]) * k,
            a[1] + (b[1] - a[1]) * k,
            a[2] + (b[2] - a[2]) * k,
        ]
    }
}

#[inline]
fn qr_ring_alpha(pos: &[f32], alpha: &[f32], d: f32) -> f32 {
    if d <= pos[0] || d >= pos[5] {
        return 0.0;
    }
    for i in 1..6 {
        if d <= pos[i] {
            let span = pos[i] - pos[i - 1];
            let k = if span > 0.0 {
                (d - pos[i - 1]) / span
            } else {
                1.0
            };
            return alpha[i - 1] + (alpha[i] - alpha[i - 1]) * k;
        }
    }
    0.0
}

#[inline]
fn qr_byte(v: f32) -> u8 {
    (v + 0.5).clamp(0.0, 255.0) as u8
}

#[allow(clippy::too_many_arguments)]
pub fn generate_qr_backdrop_rgba(
    pixels: &mut [u8],
    width: u32,
    height: u32,
    stride: u32,
    mut ring_pixels: Option<(&mut [u8], u32)>,
    cell: f32,
    count: i32,
    geom: &[f32],
    colors: &[i32],
    wave: Option<&[f32]>,
) {
    let w = width as usize;
    let h = height as usize;
    let st = stride as usize;
    if count < 1 || w == 0 || h == 0 || st < w * 4 || pixels.len() < (h - 1) * st + w * 4 {
        return;
    }
    let waving = count > 1 && wave.is_some();
    if geom.len() < if count > 1 { 14 } else { 7 } || colors.len() < if waving { 7 } else { 3 } {
        return;
    }
    let wv = if waving {
        let slice = wave.unwrap();
        if slice.len() < 15 {
            return;
        }
        Some(slice)
    } else {
        None
    };

    let scene_a = QrScene::from_slices(&geom[0..7], &colors[0..3]);
    let scene_b = wv.map(|_| QrScene::from_slices(&geom[7..14], &colors[3..6]));
    let ring_rgb = if let Some(_w) = wv {
        let rc = colors[6] as u32;
        [
            ((rc >> 16) & 0xff) as f32,
            ((rc >> 8) & 0xff) as f32,
            (rc & 0xff) as f32,
        ]
    } else {
        [0.0; 3]
    };
    let h4 = cell * 0.25;

    for j in 0..h {
        let y = j as f32 * cell;
        let row_off = j * st;
        for i in 0..w {
            let x = i as f32 * cell;
            let mut c0 = scene_a.color_at(x, y);
            let mut ra = 0.0f32;

            if let (Some(wslice), Some(ref sb)) = (wv, &scene_b) {
                let ox = x - wslice[0];
                let oy = y - wslice[1];
                let d = (ox * ox + oy * oy).sqrt();
                let k = ((wslice[2] - d) / cell + 0.5).clamp(0.0, 1.0);
                if k > 0.0 {
                    let c1 = sb.color_at(x, y);
                    c0[0] += (c1[0] - c0[0]) * k;
                    c0[1] += (c1[1] - c0[1]) * k;
                    c0[2] += (c1[2] - c0[2]) * k;
                }
                if ring_pixels.is_some() {
                    let pos = &wslice[3..9];
                    let alpha = &wslice[9..15];
                    ra = 0.25
                        * (qr_ring_alpha(pos, alpha, d - 1.5 * h4)
                            + qr_ring_alpha(pos, alpha, d - 0.5 * h4)
                            + qr_ring_alpha(pos, alpha, d + 0.5 * h4)
                            + qr_ring_alpha(pos, alpha, d + 1.5 * h4));
                }
            }

            let o = row_off + i * 4;
            pixels[o] = qr_byte(c0[0]);
            pixels[o + 1] = qr_byte(c0[1]);
            pixels[o + 2] = qr_byte(c0[2]);
            pixels[o + 3] = 0xff;

            if let Some((ref mut rbuf, rstride)) = ring_pixels {
                let q = j * rstride as usize + i * 4;
                if q + 4 <= rbuf.len() {
                    rbuf[q] = qr_byte(ring_rgb[0] * ra);
                    rbuf[q + 1] = qr_byte(ring_rgb[1] * ra);
                    rbuf[q + 2] = qr_byte(ring_rgb[2] * ra);
                    rbuf[q + 3] = qr_byte(255.0 * ra);
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Copy / Soft-Light / Alpha-Invert / Average / Alpha expand & extract / Reply stripes
// ---------------------------------------------------------------------------

pub fn copy_bitmap_pixels(
    src: &[u8],
    src_stride: u32,
    dst: &mut [u8],
    dst_stride: u32,
    width: u32,
    height: u32,
    bpp: u32,
) -> bool {
    let row_bytes = match (width as usize).checked_mul(bpp as usize) {
        Some(n) if n > 0 && height > 0 => n,
        _ => return false,
    };
    let s_st = src_stride as usize;
    let d_st = dst_stride as usize;
    let h = height as usize;
    if s_st < row_bytes || d_st < row_bytes {
        return false;
    }
    if src.len() < (h - 1) * s_st + row_bytes || dst.len() < (h - 1) * d_st + row_bytes {
        return false;
    }

    if s_st == row_bytes && d_st == row_bytes {
        let total = row_bytes * h;
        dst[..total].copy_from_slice(&src[..total]);
    } else {
        for y in 0..h {
            dst[y * d_st..y * d_st + row_bytes]
                .copy_from_slice(&src[y * s_st..y * s_st + row_bytes]);
        }
    }
    true
}

#[inline]
fn build_soft_light_channel_lut(cs_u8: u8, color_a: u8) -> [u8; 256] {
    let cs = cs_u8 as f32 / 255.0;
    let a = color_a as u32;
    let inv_a = 255 - a;
    let mut lut = [0u8; 256];
    for (cb_i, slot) in lut.iter_mut().enumerate() {
        let cb = cb_i as f32 / 255.0;
        let result = if cs <= 0.5 {
            cb * (1.0 + (2.0 * cs - 1.0) * (1.0 - cb))
        } else {
            let g = if cb <= 0.25 {
                (16.0 * cb * cb + 4.0 * cb) * (cb - 1.0) + 7.0 * cb
            } else {
                cb.sqrt() - cb
            };
            cb + (2.0 * cs - 1.0) * g
        }
        .clamp(0.0, 1.0);

        let sl = (result * 255.0 + 0.5) as u32;
        *slot = if color_a == 255 {
            sl as u8
        } else {
            ((a * sl) / 255 + (inv_a * cb_i as u32) / 255) as u8
        };
    }
    lut
}

/// Applies Android/Skia Soft-Light blending for an opaque destination using
/// 768 bytes of per-call pre-composited stack LUTs (0 bytes of static `.bss`).
#[allow(clippy::too_many_arguments)]
pub fn apply_soft_light_rgba(
    src: &[u8],
    src_stride: u32,
    dst: &mut [u8],
    dst_stride: u32,
    width: u32,
    height: u32,
    argb: i32,
) -> bool {
    let w = width as usize;
    let h = height as usize;
    let s_st = src_stride as usize;
    let d_st = dst_stride as usize;
    let row_bytes = w * 4;
    if w == 0
        || h == 0
        || s_st < row_bytes
        || d_st < row_bytes
        || src.len() < (h - 1) * s_st + row_bytes
        || dst.len() < (h - 1) * d_st + row_bytes
    {
        return false;
    }

    let u = argb as u32;
    let color_a = (u >> 24) as u8;
    if color_a == 0 {
        return copy_bitmap_pixels(src, src_stride, dst, dst_stride, width, height, 4);
    }

    let lut_r = build_soft_light_channel_lut((u >> 16) as u8, color_a);
    let lut_g = build_soft_light_channel_lut((u >> 8) as u8, color_a);
    let lut_b = build_soft_light_channel_lut(u as u8, color_a);

    for y in 0..h {
        let s_row = &src[y * s_st..y * s_st + row_bytes];
        let d_row = &mut dst[y * d_st..y * d_st + row_bytes];
        for (sp, dp) in s_row
            .as_chunks::<4>()
            .0
            .iter()
            .zip(d_row.as_chunks_mut::<4>().0.iter_mut())
        {
            dp[0] = lut_r[sp[0] as usize];
            dp[1] = lut_g[sp[1] as usize];
            dp[2] = lut_b[sp[2] as usize];
            dp[3] = 0xff;
        }
    }
    true
}

/// Applies alpha-invert: writes `RGBA(0, 0, 0, clamp(255 - a * intensity / 255, 0, 255))`.
#[allow(clippy::too_many_arguments)]
pub fn apply_alpha_invert(
    src: &[u8],
    src_stride: u32,
    src_is_rgba: bool,
    dst: &mut [u8],
    dst_stride: u32,
    width: u32,
    height: u32,
    intensity: i32,
) -> bool {
    let w = width as usize;
    let h = height as usize;
    let in_bpp = if src_is_rgba { 4 } else { 1 };
    let s_st = src_stride as usize;
    let d_st = dst_stride as usize;
    if w == 0
        || h == 0
        || s_st < w * in_bpp
        || d_st < w * 4
        || src.len() < (h - 1) * s_st + w * in_bpp
        || dst.len() < (h - 1) * d_st + w * 4
    {
        return false;
    }

    let mut lut = [0u32; 256];
    let inten = intensity as i64;
    for (a, slot) in lut.iter_mut().enumerate() {
        let v = (255 - (a as i64 * inten) / 255).clamp(0, 255) as u32;
        *slot = v << 24;
    }

    for y in 0..h {
        let s_row = &src[y * s_st..y * s_st + w * in_bpp];
        let d_row = &mut dst[y * d_st..y * d_st + w * 4];
        if src_is_rgba {
            for (sp, dp) in s_row
                .as_chunks::<4>()
                .0
                .iter()
                .zip(d_row.as_chunks_mut::<4>().0.iter_mut())
            {
                dp.copy_from_slice(&lut[sp[3] as usize].to_le_bytes());
            }
        } else {
            for (&a, dp) in s_row.iter().zip(d_row.as_chunks_mut::<4>().0.iter_mut()) {
                dp.copy_from_slice(&lut[a as usize].to_le_bytes());
            }
        }
    }
    true
}

/// Computes the average ARGB color (`0xAARRGGBB`) of `[left..right, top..bottom]`.
#[allow(clippy::too_many_arguments)]
pub fn average_bitmap_color_rgba(
    pixels: &[u8],
    width: u32,
    height: u32,
    stride: u32,
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
) -> i32 {
    if width == 0
        || height == 0
        || left < 0
        || top < 0
        || right <= left
        || bottom <= top
        || right > width as i32
        || bottom > height as i32
        || stride < width * 4
        || pixels.len() < (height as usize - 1) * stride as usize + width as usize * 4
    {
        return 0;
    }

    let (l, t, r, b) = (left as usize, top as usize, right as usize, bottom as usize);
    let st = stride as usize;
    let mut sum_r = 0u64;
    let mut sum_g = 0u64;
    let mut sum_b = 0u64;
    let mut sum_a = 0u64;

    for y in t..b {
        let row = &pixels[y * st + l * 4..y * st + r * 4];
        for px in row.as_chunks::<4>().0.iter() {
            sum_r += px[0] as u64;
            sum_g += px[1] as u64;
            sum_b += px[2] as u64;
            sum_a += px[3] as u64;
        }
    }

    let count = ((r - l) as u64) * ((b - t) as u64);
    let avg_r = (sum_r / count) as u32;
    let avg_g = (sum_g / count) as u32;
    let avg_b = (sum_b / count) as u32;
    let avg_a = (sum_a / count) as u32;
    ((avg_a << 24) | (avg_r << 16) | (avg_g << 8) | avg_b) as i32
}

/// Expands `ALPHA_8` into `RGBA_8888` as `RGBA(0, 0, 0, a)`.
pub fn expand_alpha8_to_rgba(
    src: &[u8],
    src_stride: u32,
    dst: &mut [u8],
    dst_stride: u32,
    width: u32,
    height: u32,
) -> bool {
    let w = width as usize;
    let h = height as usize;
    let s_st = src_stride as usize;
    let d_st = dst_stride as usize;
    if w == 0
        || h == 0
        || s_st < w
        || d_st < w * 4
        || src.len() < (h - 1) * s_st + w
        || dst.len() < (h - 1) * d_st + w * 4
    {
        return false;
    }

    for y in 0..h {
        let s_row = &src[y * s_st..y * s_st + w];
        let d_row = &mut dst[y * d_st..y * d_st + w * 4];
        for (&a, dp) in s_row.iter().zip(d_row.as_chunks_mut::<4>().0.iter_mut()) {
            dp[0] = 0;
            dp[1] = 0;
            dp[2] = 0;
            dp[3] = a;
        }
    }
    true
}

/// Extracts the alpha byte from `RGBA_8888` into `ALPHA_8`.
pub fn extract_alpha_rgba(
    src: &[u8],
    src_stride: u32,
    dst: &mut [u8],
    dst_stride: u32,
    width: u32,
    height: u32,
) -> bool {
    let w = width as usize;
    let h = height as usize;
    let s_st = src_stride as usize;
    let d_st = dst_stride as usize;
    if w == 0
        || h == 0
        || s_st < w * 4
        || d_st < w
        || src.len() < (h - 1) * s_st + w * 4
        || dst.len() < (h - 1) * d_st + w
    {
        return false;
    }

    if s_st == w * 4 && d_st == w {
        let total = w * h;
        for (sp, dp) in src[..total * 4]
            .as_chunks::<4>()
            .0
            .iter()
            .zip(dst[..total].iter_mut())
        {
            *dp = sp[3];
        }
    } else {
        for y in 0..h {
            let s_row = &src[y * s_st..y * s_st + w * 4];
            let d_row = &mut dst[y * d_st..y * d_st + w];
            for (sp, dp) in s_row.as_chunks::<4>().0.iter().zip(d_row.iter_mut()) {
                *dp = sp[3];
            }
        }
    }
    true
}

#[inline]
fn argb_to_native_premul(argb: u32) -> u32 {
    let rgba = (argb & 0xFF00_FF00) | ((argb >> 16) & 0xFF) | ((argb & 0xFF) << 16);
    let a = rgba >> 24;
    if a == 0xff {
        return rgba;
    }
    if a == 0 {
        return 0;
    }
    let r = (rgba & 0xff) * a / 255;
    let g = ((rgba >> 8) & 0xff) * a / 255;
    let b = ((rgba >> 16) & 0xff) * a / 255;
    r | (g << 8) | (b << 16) | (a << 24)
}

#[inline]
fn avg_color_swar(p: u32, q: u32) -> u32 {
    (p & q) + (((p ^ q) >> 1) & 0x7F7F_7F7F)
}

/// Fills an `RGBA_8888` bitmap with Telegram's 45° reply-line stripe pattern.
#[allow(clippy::too_many_arguments)]
pub fn draw_reply_line_pattern_rgba(
    pixels: &mut [u8],
    width: u32,
    height: u32,
    stride: u32,
    color1: i32,
    color2: i32,
    color3: i32,
    bar_height: i32,
    has_color3: bool,
) -> bool {
    let w = width as usize;
    let h = height as usize;
    let st = stride as usize;
    if w == 0
        || h == 0
        || h > MAX_REPLY_PERIOD
        || w > h
        || st < w * 4
        || bar_height <= 0
        || (bar_height as usize) > h
        || pixels.len() < (h - 1) * st + w * 4
    {
        return false;
    }

    let c1 = argb_to_native_premul(color1 as u32);
    let c2 = argb_to_native_premul(color2 as u32);
    let c3 = if has_color3 {
        argb_to_native_premul(color3 as u32)
    } else {
        0
    };

    let period = h;
    let bh = bar_height as usize;
    let bars_total = if has_color3 { bh.saturating_mul(2) } else { bh };
    let gap_size = period.saturating_sub(bars_total);
    let bar2_end = gap_size + bh;

    let mut ref_col = [0u32; MAX_REPLY_PERIOD];
    for (i, slot) in ref_col[..period].iter_mut().enumerate() {
        let ci = if i < gap_size {
            c1
        } else if i < bar2_end {
            c2
        } else {
            c3
        };
        let ni = if i + 1 < period { i + 1 } else { 0 };
        let cn = if ni < gap_size {
            c1
        } else if ni < bar2_end {
            c2
        } else {
            c3
        };
        *slot = if ci != cn { avg_color_swar(ci, cn) } else { ci };
    }

    for y in 0..h {
        let row = &mut pixels[y * st..y * st + w * 4];
        for (x, dp) in row.as_chunks_mut::<4>().0.iter_mut().enumerate() {
            let idx = if y + x < period {
                y + x
            } else {
                y + x - period
            };
            dp.copy_from_slice(&ref_col[idx].to_le_bytes());
        }
    }
    true
}
