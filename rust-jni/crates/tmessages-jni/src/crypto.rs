//! HMAC-SHA512 and PBKDF2-HMAC-SHA512 matching `PKCS5_PBKDF2_HMAC(..., EVP_sha512(), ...)`
//! in the original `TMessagesProj/jni/jni.c`.
//!
//! PBKDF2 precomputes the inner (`ipad`) and outer (`opad`) SHA-512 midstates once per key
//! and clones them across iterations, eliminating 2× redundant compression blocks per round
//! and removing all per-block heap allocations.

use sha2::{Digest, Sha512};

const SHA512_OUT: usize = 64;
const SHA512_BLOCK: usize = 128;

#[derive(Clone)]
struct HmacSha512State {
    inner: Sha512,
    outer: Sha512,
}

impl HmacSha512State {
    fn new(key: &[u8]) -> Self {
        let mut key_block = [0u8; SHA512_BLOCK];
        if key.len() > SHA512_BLOCK {
            key_block[..SHA512_OUT].copy_from_slice(&sha512(key));
        } else {
            key_block[..key.len()].copy_from_slice(key);
        }

        let mut ipad = [0x36u8; SHA512_BLOCK];
        let mut opad = [0x5cu8; SHA512_BLOCK];
        for i in 0..SHA512_BLOCK {
            ipad[i] ^= key_block[i];
            opad[i] ^= key_block[i];
        }

        let mut inner = Sha512::new();
        inner.update(ipad);
        let mut outer = Sha512::new();
        outer.update(opad);

        Self { inner, outer }
    }

    #[inline]
    fn compute(&self, msg: &[u8]) -> [u8; SHA512_OUT] {
        let mut inner = self.inner.clone();
        inner.update(msg);
        let inner_digest = inner.finalize();

        let mut outer = self.outer.clone();
        outer.update(inner_digest);
        outer.finalize().into()
    }

    #[inline]
    fn compute_two(&self, a: &[u8], b: &[u8]) -> [u8; SHA512_OUT] {
        let mut inner = self.inner.clone();
        inner.update(a);
        inner.update(b);
        let inner_digest = inner.finalize();

        let mut outer = self.outer.clone();
        outer.update(inner_digest);
        outer.finalize().into()
    }
}

/// One-shot SHA-512.
pub fn sha512(data: &[u8]) -> [u8; SHA512_OUT] {
    Sha512::digest(data).into()
}

/// HMAC-SHA512 (RFC 2104) with the standard 128-byte block size.
pub fn hmac_sha512(key: &[u8], msg: &[u8]) -> [u8; SHA512_OUT] {
    HmacSha512State::new(key).compute(msg)
}

/// Zero-allocation PBKDF2-HMAC-SHA512 (RFC 8018) writing directly into `out`.
///
/// `iterations` is clamped to at least 1, matching `PKCS5_PBKDF2_HMAC`.
pub fn pbkdf2_hmac_sha512_into(password: &[u8], salt: &[u8], iterations: u32, out: &mut [u8]) {
    if out.is_empty() {
        return;
    }
    let iterations = iterations.max(1);
    let hmac = HmacSha512State::new(password);

    for (idx, chunk) in out.chunks_mut(SHA512_OUT).enumerate() {
        let block_index = (idx as u32).wrapping_add(1);
        let mut u = hmac.compute_two(salt, &block_index.to_be_bytes());
        let mut t = u;

        for _ in 1..iterations {
            u = hmac.compute(&u);
            for (dst, &src) in t.iter_mut().zip(u.iter()) {
                *dst ^= src;
            }
        }

        chunk.copy_from_slice(&t[..chunk.len()]);
    }
}

/// PBKDF2-HMAC-SHA512 (RFC 8018), returning a `Vec<u8>` of length `dk_len`.
pub fn pbkdf2_hmac_sha512(password: &[u8], salt: &[u8], iterations: u32, dk_len: usize) -> Vec<u8> {
    let mut out = vec![0u8; dk_len];
    pbkdf2_hmac_sha512_into(password, salt, iterations, &mut out);
    out
}
