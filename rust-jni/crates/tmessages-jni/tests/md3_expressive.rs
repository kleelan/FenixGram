use tmessages::{blur_argb_region, compute_chip_indicator, compute_toolbar_layout, step_spring};

#[test]
fn spring_converges_with_expressive_overshoot() {
    let mut val = 0.0f32;
    let mut vel = 0.0f32;
    let mut max_seen = 0.0f32;
    let mut settled = false;

    for _ in 0..240 {
        let (nv, nvel, s) = step_spring(val, 1.0, vel, 380.0, 0.72, 1.0 / 60.0);
        val = nv;
        vel = nvel;
        if val > max_seen {
            max_seen = val;
        }
        if s {
            settled = true;
            break;
        }
    }

    assert!(settled, "spring did not settle within 4s");
    assert!((val - 1.0).abs() < 1e-3);
    assert!(
        max_seen > 1.01,
        "expected slight expressive overshoot, got {max_seen}"
    );
}

#[test]
fn spring_handles_large_frame_hitch_stably() {
    let (val, vel, _) = step_spring(0.0, 1.0, 0.0, 800.0, 0.65, 1.5);
    assert!(val.is_finite() && vel.is_finite());
    assert!((0.0..=1.5).contains(&val));
}

#[test]
fn toolbar_layout_main_and_compact_invariants() {
    let mut main_out = vec![0.0f32; 3 * 4 + 3];
    assert!(compute_toolbar_layout(
        3,
        0.0,
        120.0,
        48.0,
        8.0,
        false,
        &mut main_out
    ));
    assert!((main_out[0] - 0.0).abs() < 1e-4);
    assert!((main_out[1] - 120.0).abs() < 1e-4);
    assert!((main_out[3] - 1.0).abs() < 1e-4);
    assert!((main_out[4] - 128.0).abs() < 1e-4);
    assert!((main_out[5] - 48.0).abs() < 1e-4);
    assert!((main_out[7] - 0.0).abs() < 1e-4);

    let mut compact_out = vec![0.0f32; 4 * 4 + 3];
    assert!(compute_toolbar_layout(
        4,
        1.0,
        40.0,
        40.0,
        4.0,
        true,
        &mut compact_out
    ));
    // Active index 1 should morph to squircle factor 0.30, inactive index 0 to circle 0.50
    assert!((compact_out[2] - 0.50).abs() < 1e-4);
    assert!((compact_out[4 + 2] - 0.30).abs() < 1e-4);
    assert!((compact_out[16] - 44.0).abs() < 1e-4);
}

#[test]
fn chip_indicator_stretches_mid_flight_and_lands_exact() {
    let xs = [10.0, 80.0, 160.0];
    let ws = [50.0, 60.0, 70.0];
    let start = compute_chip_indicator(&xs, &ws, 0, 2, 0.0, 12.0).unwrap();
    assert!((start.0 - (-2.0)).abs() < 1e-4);
    assert!((start.1 - 74.0).abs() < 1e-4);

    let mid = compute_chip_indicator(&xs, &ws, 0, 2, 0.5, 12.0).unwrap();
    let linear_w = (74.0 + 94.0) * 0.5;
    assert!(
        mid.1 > linear_w,
        "expected stretch mid-flight: {} > {}",
        mid.1,
        linear_w
    );

    let end = compute_chip_indicator(&xs, &ws, 0, 2, 1.0, 12.0).unwrap();
    assert!((end.0 - 148.0).abs() < 1e-4);
    assert!((end.1 - 94.0).abs() < 1e-4);
}

#[test]
fn blur_argb_region_leaves_outside_pixels_untouched() {
    let w = 16usize;
    let h = 16usize;
    let mut pixels = vec![0xFF000000u32 as i32; w * h];
    // Bright white square in the middle
    for y in 6..10 {
        for x in 6..10 {
            pixels[y * w + x] = 0xFFFFFFFFu32 as i32;
        }
    }
    blur_argb_region(&mut pixels, w, h, 4, 4, 8, 8, 2);

    // Outside corner untouched
    assert_eq!(pixels[0], 0xFF000000u32 as i32);
    // Border pixel inside blurred region picked up non-zero brightness
    let diffused = pixels[5 * w + 5] as u32;
    assert!((diffused & 0xFF) > 0 && (diffused & 0xFF) < 255);
}
