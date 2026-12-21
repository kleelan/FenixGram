//! AES block-cipher modes used by the Telegram client, built on RustCrypto's `aes` crate.
//!
//! These match the exact OpenSSL semantics from the original `TMessagesProj/jni/jni.c`
//! and `TMessagesProj/jni/openssl/aes_ige.c`:
//!
//! - `AES_ige_encrypt`: 32-byte key (AES-256), 32-byte mutable IV (`c_{-1} || m_{-1}`).
//!   Updates `iv` in place after processing so multi-chunk streaming calls chain identically
//!   to a single-shot call.
//! - `AES_ctr128_encrypt`: standard 128-bit big-endian counter.
//! - Seekable CTR (`ctr_seek`): `AES_ECB(iv[0..12] || BE32(p / 16))[p % 16]`.
//! - `AES_cbc_encrypt`: operates over whole 16-byte blocks (any trailing partial block is
//!   left untouched, matching the low-level OpenSSL routine).

use aes::cipher::generic_array::GenericArray;
use aes::cipher::{BlockDecrypt, BlockEncrypt, KeyInit};
use aes::Aes256;

/// Error returned when inputs violate the preconditions of the cipher modes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AesModeError {
    /// AES-256 requires a 32-byte key.
    BadKeyLength,
    /// IGE requires a 32-byte IV (`iv1 || iv2`).
    BadIgeIvLength,
    /// CTR requires a 16-byte IV/counter.
    BadCtrIvLength,
    /// CBC requires a 16-byte IV.
    BadCbcIvLength,
    /// IGE operates on a whole number of 16-byte blocks.
    BadBlockLength,
}

impl core::fmt::Display for AesModeError {
    fn fmt(&self, f: &mut core::fmt::Formatter<'_>) -> core::fmt::Result {
        let s = match self {
            AesModeError::BadKeyLength => "AES-256 key must be 32 bytes",
            AesModeError::BadIgeIvLength => "AES-IGE IV must be 32 bytes",
            AesModeError::BadCtrIvLength => "AES-CTR IV must be 16 bytes",
            AesModeError::BadCbcIvLength => "AES-CBC IV must be 16 bytes",
            AesModeError::BadBlockLength => "data length must be a multiple of 16 bytes",
        };
        f.write_str(s)
    }
}

impl std::error::Error for AesModeError {}

#[inline]
fn new_cipher(key: &[u8]) -> Result<Aes256, AesModeError> {
    if key.len() != 32 {
        return Err(AesModeError::BadKeyLength);
    }
    Ok(Aes256::new_from_slice(key).expect("32-byte key is valid for AES-256"))
}

#[inline]
fn xor_block(dst: &mut [u8; 16], rhs: &[u8; 16]) {
    let a = u128::from_ne_bytes(*dst);
    let b = u128::from_ne_bytes(*rhs);
    *dst = (a ^ b).to_ne_bytes();
}

#[inline]
fn encrypt_block(cipher: &Aes256, block: &mut [u8; 16]) {
    cipher.encrypt_block(GenericArray::from_mut_slice(block));
}

#[inline]
fn decrypt_block(cipher: &Aes256, block: &mut [u8; 16]) {
    cipher.decrypt_block(GenericArray::from_mut_slice(block));
}

/// AES-IGE encryption matching `AES_ige_encrypt(..., AES_ENCRYPT)`.
///
/// `iv` is 32 bytes: `iv[0..16]` seeds `c_{-1}` and `iv[16..32]` seeds `m_{-1}`.
/// On success, `iv` is updated in place to `(c_{n-1}, m_{n-1})` so callers can
/// chain successive chunks identically to OpenSSL.
pub fn ige_encrypt(key: &[u8], iv: &mut [u8], data: &mut [u8]) -> Result<(), AesModeError> {
    let cipher = new_cipher(key)?;
    if iv.len() != 32 {
        return Err(AesModeError::BadIgeIvLength);
    }
    if !data.len().is_multiple_of(16) {
        return Err(AesModeError::BadBlockLength);
    }

    let mut c_prev = [0u8; 16];
    c_prev.copy_from_slice(&iv[0..16]);
    let mut m_prev = [0u8; 16];
    m_prev.copy_from_slice(&iv[16..32]);

    for chunk in data.as_chunks_mut::<16>().0 {
        let mut m = *chunk;

        xor_block(&mut m, &c_prev);
        encrypt_block(&cipher, &mut m);
        xor_block(&mut m, &m_prev);

        let orig = *chunk;
        *chunk = m;
        c_prev = m;
        m_prev = orig;
    }

    iv[0..16].copy_from_slice(&c_prev);
    iv[16..32].copy_from_slice(&m_prev);
    Ok(())
}

/// AES-IGE decryption matching `AES_ige_encrypt(..., AES_DECRYPT)`.
///
/// On success, `iv` is updated in place to `(c_{n-1}, m_{n-1})` so callers can
/// chain successive chunks identically to OpenSSL.
pub fn ige_decrypt(key: &[u8], iv: &mut [u8], data: &mut [u8]) -> Result<(), AesModeError> {
    let cipher = new_cipher(key)?;
    if iv.len() != 32 {
        return Err(AesModeError::BadIgeIvLength);
    }
    if !data.len().is_multiple_of(16) {
        return Err(AesModeError::BadBlockLength);
    }

    let mut c_prev = [0u8; 16];
    c_prev.copy_from_slice(&iv[0..16]);
    let mut m_prev = [0u8; 16];
    m_prev.copy_from_slice(&iv[16..32]);

    for chunk in data.as_chunks_mut::<16>().0 {
        let c = *chunk;

        let mut x = c;
        xor_block(&mut x, &m_prev);
        decrypt_block(&cipher, &mut x);
        xor_block(&mut x, &c_prev);

        *chunk = x;
        c_prev = c;
        m_prev = x;
    }

    iv[0..16].copy_from_slice(&c_prev);
    iv[16..32].copy_from_slice(&m_prev);
    Ok(())
}

#[inline]
fn increment_be128(counter: &mut [u8; 16]) {
    let next = u128::from_be_bytes(*counter).wrapping_add(1);
    *counter = next.to_be_bytes();
}

/// Standard AES-256-CTR with a 128-bit big-endian counter, matching
/// `AES_ctr128_encrypt` when invoked with `num = 0` and a zeroed `count`.
pub fn ctr128(key: &[u8], iv: &[u8], data: &mut [u8]) -> Result<(), AesModeError> {
    let cipher = new_cipher(key)?;
    if iv.len() != 16 {
        return Err(AesModeError::BadCtrIvLength);
    }

    let mut counter = [0u8; 16];
    counter.copy_from_slice(iv);

    let (chunks, rem) = data.as_chunks_mut::<16>();
    for chunk in chunks {
        let mut ks = counter;
        encrypt_block(&cipher, &mut ks);
        increment_be128(&mut counter);
        xor_block(chunk, &ks);
    }

    if !rem.is_empty() {
        let mut ks = counter;
        encrypt_block(&cipher, &mut ks);
        for (dst, &k) in rem.iter_mut().zip(ks.iter()) {
            *dst ^= k;
        }
    }
    Ok(())
}

/// "Seekable" CTR used by `aesCtrDecryptionByteArray`.
///
/// The keystream byte for absolute file position `p` is
/// `AES_ECB(iv[0..12] || BE32(p / 16))[p % 16]`. `data` covers absolute
/// positions `file_offset .. file_offset + data.len()`.
pub fn ctr_seek(
    key: &[u8],
    iv: &[u8],
    file_offset: u64,
    data: &mut [u8],
) -> Result<(), AesModeError> {
    let cipher = new_cipher(key)?;
    if iv.len() != 16 {
        return Err(AesModeError::BadCtrIvLength);
    }

    let mut nonce = [0u8; 16];
    nonce[0..12].copy_from_slice(&iv[0..12]);

    let mut abs = file_offset;
    let mut i = 0usize;
    while i < data.len() {
        let block_index = (abs / 16) as u32;
        let within = (abs % 16) as usize;

        let mut ks = nonce;
        ks[12..16].copy_from_slice(&block_index.to_be_bytes());
        encrypt_block(&cipher, &mut ks);

        let take = (16 - within).min(data.len() - i);
        for (dst, &k) in data[i..i + take]
            .iter_mut()
            .zip(ks[within..within + take].iter())
        {
            *dst ^= k;
        }
        i += take;
        abs += take as u64;
    }
    Ok(())
}

/// AES-256-CBC encryption over whole 16-byte blocks.
pub fn cbc_encrypt(key: &[u8], iv: &[u8], data: &mut [u8]) -> Result<(), AesModeError> {
    let cipher = new_cipher(key)?;
    if iv.len() != 16 {
        return Err(AesModeError::BadCbcIvLength);
    }

    let mut prev = [0u8; 16];
    prev.copy_from_slice(iv);

    for chunk in data.as_chunks_mut::<16>().0 {
        xor_block(chunk, &prev);
        encrypt_block(&cipher, chunk);
        prev = *chunk;
    }
    Ok(())
}

/// AES-256-CBC decryption over whole 16-byte blocks.
pub fn cbc_decrypt(key: &[u8], iv: &[u8], data: &mut [u8]) -> Result<(), AesModeError> {
    let cipher = new_cipher(key)?;
    if iv.len() != 16 {
        return Err(AesModeError::BadCbcIvLength);
    }

    let mut prev = [0u8; 16];
    prev.copy_from_slice(iv);

    for chunk in data.as_chunks_mut::<16>().0 {
        let ciphertext = *chunk;
        decrypt_block(&cipher, chunk);
        xor_block(chunk, &prev);
        prev = ciphertext;
    }
    Ok(())
}
