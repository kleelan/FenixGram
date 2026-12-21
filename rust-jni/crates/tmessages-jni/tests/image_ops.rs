//! Tests for the pure-Rust image and pixel pipeline (`image_ops.rs`).

use tmessages::image_ops::{
    apply_alpha_invert, apply_soft_light_rgba, average_bitmap_color_rgba, blur_bitmap_small,
    calc_cdt, copy_bitmap_pixels, draw_dithered_gradient_rgba, draw_reply_line_pattern_rgba,
    expand_alpha8_to_rgba, extract_alpha_rgba, generate_gradient_rgba, generate_qr_backdrop_rgba,
    need_invert_rgba, stack_blur_rgba, PG_ENHANCE_HIST_BINS, PG_ENHANCE_SEGMENTS,
};

#[test]
fn need_invert_handles_transparent_dark_and_opaque() {
    // All transparent: must NOT NaN or return 1 (fixes C++ 0.0 / 0.0 bug).
    let transparent = vec![0u8; 8 * 8 * 4];
    assert_eq!(need_invert_rgba(&transparent, 8, 8, 32), 0);

    // Half transparent, half dark low-saturation: should invert.
    let mut mixed = vec![0u8; 8 * 8 * 4];
    for (i, px) in mixed.as_chunks_mut::<4>().0.iter_mut().enumerate() {
        if i % 2 == 0 {
            px.copy_from_slice(&[10, 10, 10, 255]);
        } else {
            px.copy_from_slice(&[0, 0, 0, 0]);
        }
    }
    assert_eq!(need_invert_rgba(&mixed, 8, 8, 32), 1);

    // Fully opaque dark: has_alpha is false -> 0.
    let mut opaque = vec![0u8; 8 * 8 * 4];
    for px in opaque.as_chunks_mut::<4>().0.iter_mut() {
        px.copy_from_slice(&[5, 5, 5, 255]);
    }
    assert_eq!(need_invert_rgba(&opaque, 8, 8, 32), 0);
}

#[test]
fn stack_blur_constant_invariance_and_stride_padding() {
    let w = 24u32;
    let h = 18u32;
    let stride = w * 4 + 16; // padded rows
    let mut img = vec![0xCCu8; (stride * h) as usize];
    for y in 0..h as usize {
        let row = &mut img[y * stride as usize..y * stride as usize + (w * 4) as usize];
        for px in row.as_chunks_mut::<4>().0.iter_mut() {
            px.copy_from_slice(&[42, 128, 200, 255]);
        }
    }
    stack_blur_rgba(&mut img, w, h, stride, 5);
    for y in 0..h as usize {
        let row = &img[y * stride as usize..];
        for px in row[..(w * 4) as usize].as_chunks::<4>().0.iter() {
            assert_eq!(px, &[42, 128, 200, 255]);
        }
        assert!(row[(w * 4) as usize..stride as usize]
            .iter()
            .all(|&b| b == 0xCC));
    }
}

#[test]
fn stack_blur_smooths_impulse() {
    let w = 16u32;
    let h = 16u32;
    let mut img = vec![0u8; (w * h * 4) as usize];
    let center = ((8 * w + 8) * 4) as usize;
    img[center..center + 4].copy_from_slice(&[255, 255, 255, 255]);

    stack_blur_rgba(&mut img, w, h, w * 4, 2);
    assert!(img[center] < 255);
    assert!(img[center] > 0);
    // Neighboring pixels should receive blurred energy.
    assert!(img[center + 4] > 0);
    assert!(img[center - (w * 4) as usize] > 0);
}

#[test]
fn blur_bitmap_small_rgba_and_rgb565() {
    let mut rgba = vec![0u8; 16 * 16 * 4];
    for px in rgba.as_chunks_mut::<4>().0.iter_mut() {
        px.copy_from_slice(&[64, 128, 192, 255]);
    }
    blur_bitmap_small(&mut rgba, 16, 16, 64, 1);
    assert_eq!(&rgba[0..4], &[64, 128, 192, 255]);

    let mut impulse_565 = vec![0u8; 16 * 16 * 2];
    let c = (8 * 16 + 8) * 2;
    impulse_565[c] = 0xFF;
    impulse_565[c + 1] = 0xFF;
    blur_bitmap_small(&mut impulse_565, 16, 16, 32, 3);
    assert!(impulse_565[c + 2] > 0 || impulse_565[c + 3] > 0);
}

#[test]
fn calc_cdt_produces_monotonic_cdfs() {
    let w = 16u32;
    let h = 16u32;
    let mut hsv = vec![0u8; (w * h * 4) as usize];
    for (i, px) in hsv.as_chunks_mut::<4>().0.iter_mut().enumerate() {
        px[2] = (i % 256) as u8;
    }
    let segs = PG_ENHANCE_SEGMENTS * PG_ENHANCE_SEGMENTS;
    let mut result = vec![0u8; segs * PG_ENHANCE_HIST_BINS * 4];
    let mut calc = vec![0u32; segs * 2 + segs * PG_ENHANCE_HIST_BINS * 2];
    calc_cdt(&hsv, w, h, &mut result, &mut calc);

    for seg in 0..segs {
        let off = seg * PG_ENHANCE_HIST_BINS * 4;
        let mut prev = 0u8;
        for bin in 0..PG_ENHANCE_HIST_BINS {
            let v = result[off + bin * 4];
            assert!(v >= prev, "CDF must be non-decreasing");
            prev = v;
            assert_eq!(result[off + bin * 4 + 3], 255);
        }
    }
}

#[test]
fn dithered_gradient_is_deterministic_and_bounded() {
    let w = 32u32;
    let h = 24u32;
    let mut a = vec![0u8; (w * h * 4) as usize];
    let mut b = vec![0u8; (w * h * 4) as usize];
    let colors = [0xFF102030u32 as i32, 0xFFE0D0C0u32 as i32];
    assert!(draw_dithered_gradient_rgba(
        &mut a,
        w,
        h,
        w * 4,
        &colors,
        0,
        0,
        31,
        23,
        42
    ));
    assert!(draw_dithered_gradient_rgba(
        &mut b,
        w,
        h,
        w * 4,
        &colors,
        0,
        0,
        31,
        23,
        42
    ));
    assert_eq!(a, b);
    // Start corner should be much darker than end corner.
    assert!(a[0] < a[((h - 1) * w + (w - 1)) as usize * 4]);
    assert!(a.as_chunks::<4>().0.iter().all(|px| px[3] == 255));
}

#[test]
fn generate_gradient_small_cached_and_large_uncached() {
    let colors: [u8; 16] = [
        0x10, 0x20, 0x80, 0xFF, 0x30, 0x90, 0x40, 0xFF, 0xE0, 0x50, 0x20, 0xFF, 0, 0, 0, 0,
    ];
    let mut small1 = vec![0u8; 16 * 16 * 4];
    let mut small2 = vec![0u8; 16 * 16 * 4];
    generate_gradient_rgba(&mut small1, 16, 16, 64, 1, 0.5, &colors);
    generate_gradient_rgba(&mut small2, 16, 16, 64, 1, 0.5, &colors);
    assert_eq!(small1, small2);
    assert!(small1.as_chunks::<4>().0.iter().all(|px| px[3] == 255));

    // > 32_768 pixels bypasses the shared swirl cache.
    let lw = 200u32;
    let lh = 170u32;
    let mut large = vec![0u8; (lw * lh * 4) as usize];
    generate_gradient_rgba(&mut large, lw, lh, lw * 4, 2, 0.25, &colors);
    assert!(large.as_chunks::<4>().0.iter().all(|px| px[3] == 255));
    assert_ne!(&large[0..4], &large[4..8]);
}

#[test]
fn qr_backdrop_single_and_wave_ring() {
    let w = 16u32;
    let h = 16u32;
    let mut bg = vec![0u8; (w * h * 4) as usize];
    let geom_single = [0.0f32, 0.0, 0.0, 1.0, 0.0, 1.0 / 16.0, 0.5];
    let colors_single = [
        0xFF000000u32 as i32,
        0xFF808080u32 as i32,
        0xFFFFFFFFu32 as i32,
    ];
    generate_qr_backdrop_rgba(
        &mut bg,
        w,
        h,
        w * 4,
        None,
        1.0,
        1,
        &geom_single,
        &colors_single,
        None,
    );
    assert_eq!(bg[3], 255);
    assert!(bg[0] < bg[(w as usize - 1) * 4]);

    let mut ring = vec![0u8; (w * h * 4) as usize];
    let geom_two = [
        0.0f32,
        0.0,
        0.0,
        1.0,
        0.0,
        1.0 / 16.0,
        0.5,
        1.0,
        8.0,
        8.0,
        0.0,
        0.0,
        1.0 / 12.0,
        0.5,
    ];
    let colors_two = [
        0xFF101010u32 as i32,
        0xFF404040u32 as i32,
        0xFF808080u32 as i32,
        0xFFFF0000u32 as i32,
        0xFF00FF00u32 as i32,
        0xFF0000FFu32 as i32,
        0xFFFFFFFFu32 as i32,
    ];
    let wave = [
        8.0f32, 8.0, 5.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 0.0, 0.5, 1.0, 1.0, 0.5, 0.0,
    ];
    generate_qr_backdrop_rgba(
        &mut bg,
        w,
        h,
        w * 4,
        Some((&mut ring, w * 4)),
        1.0,
        2,
        &geom_two,
        &colors_two,
        Some(&wave),
    );
    assert!(ring.as_chunks::<4>().0.iter().any(|px| px[3] > 0));
}

#[test]
fn soft_light_alpha_ops_copy_average_and_reply_pattern() {
    let src = vec![50, 100, 200, 180, 10, 20, 30, 255];
    let mut dst = vec![0u8; 8];

    // Transparent soft-light falls back to exact copy.
    assert!(apply_soft_light_rgba(
        &src, 8, &mut dst, 8, 2, 1, 0x00FF8040
    ));
    assert_eq!(dst, src);

    // Opaque & translucent soft-light always output alpha = 255.
    assert!(apply_soft_light_rgba(
        &src,
        8,
        &mut dst,
        8,
        2,
        1,
        0xFFFF8040u32 as i32
    ));
    assert_eq!(dst[3], 255);
    assert_eq!(dst[7], 255);
    assert!(apply_soft_light_rgba(
        &src,
        8,
        &mut dst,
        8,
        2,
        1,
        0x8020C060u32 as i32
    ));
    assert_eq!(dst[3], 255);
    assert_eq!(dst[7], 255);

    // Alpha invert (RGBA & A8).
    let mut inv = vec![0u8; 8];
    assert!(apply_alpha_invert(&src, 8, true, &mut inv, 8, 2, 1, 255));
    assert_eq!(inv, vec![0, 0, 0, 75, 0, 0, 0, 0]);
    assert!(apply_alpha_invert(
        &[100u8, 255],
        2,
        false,
        &mut inv,
        8,
        2,
        1,
        255
    ));
    assert_eq!(inv, vec![0, 0, 0, 155, 0, 0, 0, 0]);

    // Expand / extract alpha roundtrip.
    let mut a8 = vec![0u8; 2];
    assert!(extract_alpha_rgba(&src, 8, &mut a8, 2, 2, 1));
    assert_eq!(a8, vec![180, 255]);
    let mut expanded = vec![0xFFu8; 8];
    assert!(expand_alpha8_to_rgba(&a8, 2, &mut expanded, 8, 2, 1));
    assert_eq!(expanded, vec![0, 0, 0, 180, 0, 0, 0, 255]);

    // Copy with mismatched strides.
    let mut padded = vec![0u8; 16];
    assert!(copy_bitmap_pixels(&src, 8, &mut padded, 16, 2, 1, 4));
    assert_eq!(&padded[..8], &src[..]);

    // Average color.
    let avg = average_bitmap_color_rgba(&src, 2, 1, 8, 0, 0, 2, 1) as u32;
    assert_eq!(avg, (217 << 24) | (30 << 16) | (60 << 8) | 115);

    // Reply line stripes.
    let mut stripes = vec![0u8; 4 * 16 * 4];
    assert!(draw_reply_line_pattern_rgba(
        &mut stripes,
        4,
        16,
        16,
        0xFFFF0000u32 as i32,
        0xFF00FF00u32 as i32,
        0xFF0000FFu32 as i32,
        4,
        true
    ));
    assert!(stripes.as_chunks::<4>().0.iter().all(|px| px[3] == 255));
}
