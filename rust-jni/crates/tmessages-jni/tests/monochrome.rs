//! Tests for the WCAG 2.1 contrast and monochrome palette engine (`monochrome.rs`).

use tmessages::monochrome::{
    build_adaptive_palette, build_custom_palette, composite_over, contrast_ratio, ensure_contrast,
    hsl_to_rgb, relative_luminance, rgb_to_hsl,
};

#[test]
fn luminance_and_contrast_match_wcag_reference() {
    let black = 0xFF000000u32 as i32;
    let white = 0xFFFFFFFFu32 as i32;
    assert_eq!(relative_luminance(black), 0.0);
    assert!((relative_luminance(white) - 1.0).abs() < 1e-6);
    assert!((contrast_ratio(black, white) - 21.0).abs() < 1e-3);
    assert!((contrast_ratio(white, black) - 21.0).abs() < 1e-3);
    assert!((contrast_ratio(0xFF4285F4u32 as i32, 0xFF4285F4u32 as i32) - 1.0).abs() < 1e-6);
}

#[test]
fn composite_and_hsl_roundtrip() {
    assert_eq!(composite_over(0xFF0000, 255, 0x00FF00), 0xFFFF0000);
    assert_eq!(composite_over(0xFF0000, 0, 0x00FF00), 0xFF00FF00);
    let mid = composite_over(0xFFFFFF, 128, 0x000000);
    assert!((127..=129).contains(&((mid >> 16) & 0xFF)));

    for color in [
        0xFF336699u32 as i32,
        0xFFE63946u32 as i32,
        0xFF2A9D8Fu32 as i32,
    ] {
        let (h, s, l) = rgb_to_hsl(color);
        let back = hsl_to_rgb(h, s, l) as u32;
        let orig = color as u32;
        assert!(((back >> 16) & 0xFF).abs_diff((orig >> 16) & 0xFF) <= 1);
        assert!(((back >> 8) & 0xFF).abs_diff((orig >> 8) & 0xFF) <= 1);
        assert!((back & 0xFF).abs_diff(orig & 0xFF) <= 1);
    }
}

#[test]
fn ensure_contrast_dark_light_alpha_boost_and_opposing_stops() {
    let dark_bg = [0xFF121212u32 as i32];
    let resolved_dark = ensure_contrast(0xFF202020u32 as i32, 255, &dark_bg, 4.5);
    assert!(contrast_ratio(resolved_dark, dark_bg[0]) >= 4.5);

    let light_bg = [0xFFF5F5F5u32 as i32];
    let resolved_light = ensure_contrast(0xFFE0E0E0u32 as i32, 255, &light_bg, 4.5);
    assert!(contrast_ratio(resolved_light, light_bg[0]) >= 4.5);

    // Low alpha should be boosted so composited foreground meets 4.5:1.
    let boosted = ensure_contrast(0xFF888888u32 as i32, 64, &dark_bg, 4.5);
    let eff_alpha = ((boosted as u32) >> 24) as u8;
    assert!(eff_alpha > 64);
    let composited = composite_over(boosted as u32, eff_alpha, dark_bg[0] as u32) as i32;
    assert!(contrast_ratio(composited, dark_bg[0]) >= 4.5);

    // Opposing gradient stops fall back to high alpha extreme.
    let opposing = [0xFF000000u32 as i32, 0xFFFFFFFFu32 as i32];
    let fallback = ensure_contrast(0xFF808080u32 as i32, 128, &opposing, 4.5);
    assert!(((fallback as u32) >> 24) >= 235);
}

#[test]
fn palette_builders_return_opaque_colors_matching_surface_polarity() {
    let custom_dark = build_custom_palette(0xFF3366CCu32 as i32, true);
    let custom_light = build_custom_palette(0xFF3366CCu32 as i32, false);
    assert!(custom_dark.iter().all(|&c| ((c as u32) >> 24) == 255));
    assert!(custom_light.iter().all(|&c| ((c as u32) >> 24) == 255));
    assert!(relative_luminance(custom_dark[1]) > relative_luminance(custom_light[1]));

    let adapt_dark = build_adaptive_palette(0xFF101216u32 as i32);
    let adapt_light = build_adaptive_palette(0xFFF4F6F8u32 as i32);
    assert!(adapt_dark.iter().all(|&c| ((c as u32) >> 24) == 255));
    assert!(adapt_light.iter().all(|&c| ((c as u32) >> 24) == 255));
    assert!(relative_luminance(adapt_dark[0]) > relative_luminance(adapt_light[0]));
}
