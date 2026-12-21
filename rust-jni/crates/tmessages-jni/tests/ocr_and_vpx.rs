//! Tests for the pure-Rust OCR (`ocr.rs`) and `libvpx` allocator guard (`vpx_alloc.rs`).

use tmessages::ocr::{
    binarize_and_find_characters, canny_edge_detect, find_corner_points_rgba, recognize_mrz_glyphs,
    Genann, MRZ_ALPHABET, MRZ_NN_HIDDEN, MRZ_NN_INPUTS, MRZ_NN_OUTPUTS, MRZ_NN_TOTAL_WEIGHTS,
};
use tmessages::vpx_alloc::{
    allow_vpx_calloc, allow_vpx_malloc, allow_vpx_memalign, VPX_MALLOC_LIMIT,
};

#[test]
fn canny_handles_blank_tiny_step_edge_and_dense_checkerboard() {
    // Tiny image: no panic, all zeros.
    assert_eq!(canny_edge_detect(&[128u8; 4 * 4], 4, 4), vec![0u8; 16]);

    // Blank image: no edges.
    assert!(canny_edge_detect(&vec![40u8; 32 * 32], 32, 32)
        .iter()
        .all(|&b| b == 0));

    // Vertical ramp edge at x = 15..16 (avoids exact 2-column gradient tie in strict NMS).
    let (w, h) = (32, 32);
    let mut step = vec![0u8; w * h];
    for y in 0..h {
        for x in 0..w {
            step[y * w + x] = if x == 15 {
                80
            } else if x >= 16 {
                255
            } else {
                0
            };
        }
    }
    let edges = canny_edge_detect(&step, w, h);
    let edge_count: usize = edges.iter().filter(|&&b| b == 0xFF).count();
    assert!(
        edge_count > 10,
        "expected vertical edge pixels, got {edge_count}"
    );

    // Dense 128x128 smooth-wave grid stresses iterative hysteresis with strict NMS peaks
    // (would overflow recursive C trace on dense images).
    const WAVE: [u16; 6] = [0, 0, 128, 255, 255, 128];
    let (cw, ch) = (128, 128);
    let mut checker = vec![0u8; cw * ch];
    for y in 0..ch {
        for x in 0..cw {
            checker[y * cw + x] = ((WAVE[x % 6] + WAVE[y % 6]) / 2) as u8;
        }
    }
    let checker_edges = canny_edge_detect(&checker, cw, ch);
    assert_eq!(checker_edges.len(), cw * ch);
    assert!(checker_edges.contains(&0xFF));
}

#[test]
fn find_corner_points_rejects_invalid_and_blank() {
    assert!(find_corner_points_rgba(&[0u8; 16], 4, 4, 16).is_none());
    let blank = vec![200u8; 64 * 48 * 4];
    assert!(find_corner_points_rgba(&blank, 64, 48, 64 * 4).is_none());
}

#[test]
fn binarize_produces_binary_alpha_mask() {
    let (w, h) = (64, 64);
    let mut rgba = vec![240u8; w * h * 4];
    // Dark rectangle in the lower half.
    for y in 40..56 {
        for x in 16..48 {
            let off = (y * w + x) * 4;
            rgba[off] = 10;
            rgba[off + 1] = 10;
            rgba[off + 2] = 10;
            rgba[off + 3] = 255;
        }
    }
    let mut out = vec![0u8; w * h];
    let _lines = binarize_and_find_characters(&rgba, w * 4, &mut out, w, w, h);
    assert!(out.iter().all(|&v| v == 0 || v == 255));
    assert_eq!(out[48 * w + 32], 255);
    assert_eq!(out[10 * w + 10], 0);
}

#[test]
fn genann_forward_pass_and_mrz_recognize() {
    // Reject wrong weight length.
    assert!(Genann::new(2, 2, 1, &[0.0; 3]).is_none());

    // Exact 2 -> 1 -> 1 check: bias = -1, so weight[0] = 0 gives sigmoid(x0 + x1).
    let weights = [0.0f64, 1.0, 1.0, 0.0, 2.0];
    let ann = Genann::new(2, 1, 1, &weights).unwrap();
    let mut hidden = [0.0f64; 1];
    let mut out = [0.0f64; 1];
    ann.run(&[0.5, -0.5], &mut hidden, &mut out);
    assert!((hidden[0] - 0.5).abs() < 1e-12);
    let expected = 1.0 / (1.0 + (-1.0f64).exp());
    assert!((out[0] - expected).abs() < 1e-12);

    // Construct weights that bias output index 36 ('<') highest for any glyph.
    let mut mrz_w = vec![0.0f64; MRZ_NN_TOTAL_WEIGHTS];
    let out_base = (MRZ_NN_INPUTS + 1) * MRZ_NN_HIDDEN;
    let target_idx = MRZ_NN_OUTPUTS - 1;
    // bias term is multiplied by -1.0, so negative bias produces positive activation.
    mrz_w[out_base + target_idx * (MRZ_NN_HIDDEN + 1)] = -10.0;
    let a8 = vec![128u8; 20 * 30];
    let text = recognize_mrz_glyphs(&a8, 20, 30, 20, 2, 2, &mrz_w).unwrap();
    let expected_ch = MRZ_ALPHABET[target_idx] as char;
    assert_eq!(
        text,
        format!("{expected_ch}{expected_ch}\n{expected_ch}{expected_ch}")
    );

    // Too small buffer returns None.
    assert!(recognize_mrz_glyphs(&[0u8; 10], 20, 30, 20, 2, 2, &mrz_w).is_none());
}

#[test]
fn vpx_alloc_enforces_limit_and_rejects_overflow() {
    assert!(allow_vpx_malloc(0));
    assert!(allow_vpx_malloc(VPX_MALLOC_LIMIT));
    assert!(!allow_vpx_malloc(VPX_MALLOC_LIMIT + 1));
    assert!(!allow_vpx_malloc(usize::MAX));

    assert!(allow_vpx_memalign(16, 1024));
    assert!(!allow_vpx_memalign(64, VPX_MALLOC_LIMIT));
    assert!(!allow_vpx_memalign(usize::MAX, 16));
    assert!(!allow_vpx_memalign(16, usize::MAX));

    assert!(allow_vpx_calloc(3840, 3840 * 4));
    assert!(!allow_vpx_calloc(usize::MAX, 2));
    assert!(!allow_vpx_calloc(VPX_MALLOC_LIMIT / 2 + 1, 2));
}
