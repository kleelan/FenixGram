//! Fast, low-RAM, streaming reimplementation of the exteraGram plugins SDK
//! metadata parser (`plugins-pysdk/src/extera_utils/metadata_parser.py`).
//!
//! Unlike the initial port, this scanner operates directly on UTF-8 `&str` bytes:
//! it never allocates a `Vec<char>` copy of the source file and never collects
//! tokens for non-metadata lines. Only column-0 statements beginning with an
//! `ALLOWED_KEYS` identifier allocate tokens for literal extraction.
//!
//! Correctness strategy: **conservative fallback**. Whenever the source uses a
//! construct this parser cannot reproduce exactly (`b`/`f`-strings, floats,
//! complex numbers, nested lists, non-literal elements, unicode identifiers,
//! malformed tokens, unbalanced brackets, etc.), it returns `None` so the caller
//! falls back to Python.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};

/// Mirrors `metadata_parser.MAX_SOURCE_BYTES`.
const MAX_SOURCE_BYTES: u64 = 64 * 1024 * 1024;
/// Mirrors `metadata_parser.MAX_STATEMENT_CHARS`.
const MAX_STATEMENT_CHARS: usize = 64 * 1024;
/// Bounded cache size to avoid unbounded memory growth over app lifetime.
const MAX_CACHE_ENTRIES: usize = 256;

/// The `ALLOWED_KEYS` set from the Python parser.
const ALLOWED_KEYS: &[&str] = &[
    "__id__",
    "__name__",
    "__description__",
    "__author__",
    "__version__",
    "__icon__",
    "__min_version__",
    "__requirements__",
    "__app_version__",
    "__sdk_version__",
    "__category__",
];

#[inline]
fn is_allowed(key: &str) -> bool {
    ALLOWED_KEYS.contains(&key)
}

#[inline]
fn strip_dunder(key: &str) -> &str {
    &key[2..key.len() - 2]
}

// ---------------------------------------------------------------------------
// Tokens (materialized only for candidate metadata statements)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
enum Tok {
    Name(String),
    Num(String),
    Str(String),
    Op(String),
}

// ---------------------------------------------------------------------------
// UTF-8 streaming helpers
// ---------------------------------------------------------------------------

#[inline]
fn is_ident_start_byte(b: u8) -> bool {
    b.is_ascii_alphabetic() || b == b'_'
}

#[inline]
fn is_ident_continue_byte(b: u8) -> bool {
    b.is_ascii_alphanumeric() || b == b'_'
}

#[inline]
fn is_op_byte(b: u8) -> bool {
    matches!(
        b,
        b'+' | b'-'
            | b'*'
            | b'/'
            | b'%'
            | b'&'
            | b'|'
            | b'^'
            | b'~'
            | b'<'
            | b'>'
            | b'='
            | b'@'
            | b':'
            | b','
            | b'.'
            | b';'
            | b'!'
    )
}

#[inline]
fn is_string_prefix_lower(s: &[u8]) -> bool {
    matches!(
        s,
        b"r" | b"R"
            | b"u"
            | b"U"
            | b"b"
            | b"B"
            | b"f"
            | b"F"
            | b"br"
            | b"bR"
            | b"Br"
            | b"BR"
            | b"rb"
            | b"rB"
            | b"Rb"
            | b"RB"
            | b"fr"
            | b"fR"
            | b"Fr"
            | b"FR"
            | b"rf"
            | b"rF"
            | b"Rf"
            | b"RF"
    )
}

#[inline]
fn is_bad_string_prefix(s: &[u8]) -> bool {
    s.iter()
        .any(|&b| b == b'b' || b == b'B' || b == b'f' || b == b'F')
}

#[inline]
fn is_raw_string_prefix(s: &[u8]) -> bool {
    s.iter().any(|&b| b == b'r' || b == b'R')
}

/// Decodes the next UTF-8 `char` starting at byte index `i` in `src`.
#[inline]
fn next_char(src: &str, i: usize) -> (char, usize) {
    let ch = src[i..].chars().next().expect("valid UTF-8 boundary");
    (ch, i + ch.len_utf8())
}

#[inline]
fn scan_ident(bytes: &[u8], start: usize) -> usize {
    let mut j = start + 1;
    while j < bytes.len() && is_ident_continue_byte(bytes[j]) {
        j += 1;
    }
    j
}

fn scan_number(bytes: &[u8], start: usize) -> usize {
    let n = bytes.len();
    let mut j = start;
    if bytes[j] == b'0' && j + 1 < n {
        let p = bytes[j + 1];
        let (digit_ok, radix): (fn(u8) -> bool, u32) = match p {
            b'x' | b'X' => (|b: u8| b.is_ascii_hexdigit() || b == b'_', 16),
            b'o' | b'O' => (|b: u8| (b'0'..=b'7').contains(&b) || b == b'_', 8),
            b'b' | b'B' => (|b: u8| b == b'0' || b == b'1' || b == b'_', 2),
            _ => (|_: u8| false, 10),
        };
        if radix != 10 {
            let mut k = j + 2;
            while k < n && digit_ok(bytes[k]) {
                k += 1;
            }
            return k;
        }
    }
    while j < n && (bytes[j].is_ascii_digit() || bytes[j] == b'_') {
        j += 1;
    }
    if j < n && bytes[j] == b'.' {
        let is_attr = j + 1 < n && is_ident_start_byte(bytes[j + 1]);
        if !is_attr {
            j += 1;
            while j < n && (bytes[j].is_ascii_digit() || bytes[j] == b'_') {
                j += 1;
            }
        }
    }
    if j < n && (bytes[j] == b'e' || bytes[j] == b'E') {
        let mut k = j + 1;
        if k < n && (bytes[k] == b'+' || bytes[k] == b'-') {
            k += 1;
        }
        if k < n && bytes[k].is_ascii_digit() {
            j = k;
            while j < n && (bytes[j].is_ascii_digit() || bytes[j] == b'_') {
                j += 1;
            }
        }
    }
    if j < n && (bytes[j] == b'j' || bytes[j] == b'J') {
        j += 1;
    }
    j
}

fn scan_op(bytes: &[u8], start: usize) -> usize {
    let n = bytes.len();
    if start + 3 <= n {
        const THREE: [&[u8]; 4] = [b"**=", b"//=", b"<<=", b">>="];
        if THREE.contains(&&bytes[start..start + 3]) {
            return start + 3;
        }
    }
    if start + 2 <= n {
        const TWO: [&[u8]; 20] = [
            b"**", b"//", b"<<", b">>", b"<=", b">=", b"==", b"!=", b"->", b":=", b"+=", b"-=",
            b"*=", b"/=", b"%=", b"&=", b"|=", b"^=", b"@=", b"..",
        ];
        if TWO.contains(&&bytes[start..start + 2]) {
            return start + 2;
        }
    }
    start + 1
}

fn int_to_decimal(raw: &str) -> Option<String> {
    let mut cleaned = String::with_capacity(raw.len());
    for b in raw.bytes() {
        if b != b'_' {
            cleaned.push(b as char);
        }
    }
    let value = if let Some(h) = cleaned
        .strip_prefix("0x")
        .or_else(|| cleaned.strip_prefix("0X"))
    {
        u128::from_str_radix(h, 16).ok()?
    } else if let Some(o) = cleaned
        .strip_prefix("0o")
        .or_else(|| cleaned.strip_prefix("0O"))
    {
        u128::from_str_radix(o, 8).ok()?
    } else if let Some(b) = cleaned
        .strip_prefix("0b")
        .or_else(|| cleaned.strip_prefix("0B"))
    {
        u128::from_str_radix(b, 2).ok()?
    } else {
        cleaned.parse::<u128>().ok()?
    };
    Some(value.to_string())
}

fn is_integer_literal(raw: &str) -> bool {
    let bytes = raw.as_bytes();
    if bytes.last().is_some_and(|&b| b == b'j' || b == b'J') {
        return false;
    }
    if bytes.len() >= 2
        && bytes[0] == b'0'
        && matches!(bytes[1], b'x' | b'X' | b'o' | b'O' | b'b' | b'B')
    {
        return true;
    }
    !bytes.iter().any(|&b| b == b'.' || b == b'e' || b == b'E')
}

/// Scans a string literal directly over UTF-8 `&str`.
///
/// When `out` is `Some(buf)`, appends the unescaped literal text into `buf`.
/// When `out` is `None`, validates/skips the string with zero allocations.
///
/// Returns `(next_byte_idx, next_col_chars, next_char_pos)`.
fn scan_string(
    src: &str,
    quote_idx: usize,
    mut col: usize,
    mut char_pos: usize,
    prefix: &[u8],
    mut out: Option<&mut String>,
) -> Result<(usize, usize, usize), ()> {
    let bytes = src.as_bytes();
    let n = bytes.len();
    let quote = bytes[quote_idx];
    let triple =
        quote_idx + 2 < n && bytes[quote_idx + 1] == quote && bytes[quote_idx + 2] == quote;
    let raw = is_raw_string_prefix(prefix);
    let bad = is_bad_string_prefix(prefix);

    let mut i = quote_idx + 1;
    col += 1;
    char_pos += 1;
    if triple {
        i += 2;
        col += 2;
        char_pos += 2;
    }

    loop {
        if i >= n {
            return Err(()); // unterminated
        }
        let b = bytes[i];

        if b == quote {
            if triple {
                if i + 2 < n && bytes[i + 1] == quote && bytes[i + 2] == quote {
                    i += 3;
                    col += 3;
                    char_pos += 3;
                    break;
                }
                if let Some(ref mut s) = out {
                    s.push(quote as char);
                }
                i += 1;
                col += 1;
                char_pos += 1;
                continue;
            }
            i += 1;
            col += 1;
            char_pos += 1;
            break;
        }

        if !triple && (b == b'\n' || b == b'\r') {
            return Err(()); // newline in a single-quoted string
        }

        if b == b'\\' && raw {
            if i + 1 >= n {
                return Err(());
            }
            let (esc_ch, next_i) = next_char(src, i + 1);
            if esc_ch == '\r' {
                i = next_i;
                char_pos += 2;
                if i < n && bytes[i] == b'\n' {
                    i += 1;
                    char_pos += 1;
                }
                if let Some(ref mut s) = out {
                    s.push('\\');
                    s.push('\n');
                }
                col = 0;
            } else if esc_ch == '\n' {
                if let Some(ref mut s) = out {
                    s.push('\\');
                    s.push('\n');
                }
                i = next_i;
                col = 0;
                char_pos += 2;
            } else {
                if let Some(ref mut s) = out {
                    s.push('\\');
                    s.push(esc_ch);
                }
                i = next_i;
                col += 2;
                char_pos += 2;
            }
            continue;
        }

        if b == b'\\' {
            if i + 1 >= n {
                return Err(());
            }
            let (esc, next_esc) = next_char(src, i + 1);
            match esc {
                '\n' => {
                    i = next_esc;
                    col = 0;
                    char_pos += 2;
                }
                '\r' => {
                    i = next_esc;
                    char_pos += 2;
                    if i < n && bytes[i] == b'\n' {
                        i += 1;
                        char_pos += 1;
                    }
                    col = 0;
                }
                'n' => {
                    if let Some(ref mut s) = out {
                        s.push('\n');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                't' => {
                    if let Some(ref mut s) = out {
                        s.push('\t');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                'r' => {
                    if let Some(ref mut s) = out {
                        s.push('\r');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                '\\' => {
                    if let Some(ref mut s) = out {
                        s.push('\\');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                '\'' => {
                    if let Some(ref mut s) = out {
                        s.push('\'');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                '"' => {
                    if let Some(ref mut s) = out {
                        s.push('"');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                'a' => {
                    if let Some(ref mut s) = out {
                        s.push('\x07');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                'b' => {
                    if let Some(ref mut s) = out {
                        s.push('\x08');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                'f' => {
                    if let Some(ref mut s) = out {
                        s.push('\x0c');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                'v' => {
                    if let Some(ref mut s) = out {
                        s.push('\x0b');
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
                '0'..='7' => {
                    let mut val: u32 = 0;
                    let mut k = i + 1;
                    let mut count = 0;
                    while k < n && count < 3 && (b'0'..=b'7').contains(&bytes[k]) {
                        val = val * 8 + (bytes[k] - b'0') as u32;
                        k += 1;
                        count += 1;
                    }
                    let ch = char::from_u32(val).ok_or(())?;
                    if let Some(ref mut s) = out {
                        s.push(ch);
                    }
                    col += k - i;
                    char_pos += k - i;
                    i = k;
                }
                'x' => {
                    if i + 4 > n {
                        return Err(());
                    }
                    let hex_str = src.get(i + 2..i + 4).ok_or(())?;
                    let ch = char::from_u32(u32::from_str_radix(hex_str, 16).map_err(|_| ())?)
                        .ok_or(())?;
                    if let Some(ref mut s) = out {
                        s.push(ch);
                    }
                    i += 4;
                    col += 4;
                    char_pos += 4;
                }
                'u' => {
                    if i + 6 > n {
                        return Err(());
                    }
                    let hex_str = src.get(i + 2..i + 6).ok_or(())?;
                    let ch = char::from_u32(u32::from_str_radix(hex_str, 16).map_err(|_| ())?)
                        .ok_or(())?;
                    if let Some(ref mut s) = out {
                        s.push(ch);
                    }
                    i += 6;
                    col += 6;
                    char_pos += 6;
                }
                'U' => {
                    if i + 10 > n {
                        return Err(());
                    }
                    let hex_str = src.get(i + 2..i + 10).ok_or(())?;
                    let ch = char::from_u32(u32::from_str_radix(hex_str, 16).map_err(|_| ())?)
                        .ok_or(())?;
                    if let Some(ref mut s) = out {
                        s.push(ch);
                    }
                    i += 10;
                    col += 10;
                    char_pos += 10;
                }
                'N' => return Err(()), // \N{...} unsupported -> fall back to Python
                other => {
                    if let Some(ref mut s) = out {
                        s.push('\\');
                        s.push(other);
                    }
                    i = next_esc;
                    col += 2;
                    char_pos += 2;
                }
            }
            continue;
        }

        if b == b'\n' {
            if let Some(ref mut s) = out {
                s.push('\n');
            }
            i += 1;
            col = 0;
            char_pos += 1;
        } else if b == b'\r' {
            if let Some(ref mut s) = out {
                s.push('\n');
            }
            i += 1;
            char_pos += 1;
            if i < n && bytes[i] == b'\n' {
                i += 1;
                char_pos += 1;
            }
            col = 0;
        } else if b < 0x80 {
            if let Some(ref mut s) = out {
                s.push(b as char);
            }
            i += 1;
            col += 1;
            char_pos += 1;
        } else {
            let (ch, next_i) = next_char(src, i);
            if let Some(ref mut s) = out {
                s.push(ch);
            }
            i = next_i;
            col += 1;
            char_pos += 1;
        }
    }

    if bad {
        return Err(());
    }
    Ok((i, col, char_pos))
}

// ---------------------------------------------------------------------------
// Value parsing
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
enum Val {
    Const(String),
    List(Vec<String>),
}

enum Outcome {
    Lit(Val),
    Ignore,
    Fallback,
}

fn parse_value(tokens: &[Tok], p: &mut usize, end: usize) -> Outcome {
    if *p >= end {
        return Outcome::Ignore;
    }
    match &tokens[*p] {
        Tok::Op(o) if o == "(" => {
            *p += 1;
            match parse_value(tokens, p, end) {
                Outcome::Lit(v) => {
                    if *p < end {
                        if let Tok::Op(close) = &tokens[*p] {
                            if close == ")" {
                                *p += 1;
                                return Outcome::Lit(v);
                            }
                        }
                    }
                    Outcome::Ignore
                }
                other => other,
            }
        }
        Tok::Op(o) if o == "[" => {
            *p += 1;
            let mut items: Vec<String> = Vec::new();
            loop {
                if *p >= end {
                    return Outcome::Fallback;
                }
                if let Tok::Op(close) = &tokens[*p] {
                    if close == "]" {
                        *p += 1;
                        return Outcome::Lit(Val::List(items));
                    }
                }
                match parse_value(tokens, p, end) {
                    Outcome::Lit(Val::Const(s)) => items.push(s),
                    Outcome::Lit(Val::List(_)) | Outcome::Ignore | Outcome::Fallback => {
                        return Outcome::Fallback;
                    }
                }
                if *p < end {
                    if let Tok::Op(sep) = &tokens[*p] {
                        if sep == "," {
                            *p += 1;
                            continue;
                        }
                        if sep == "]" {
                            *p += 1;
                            return Outcome::Lit(Val::List(items));
                        }
                    }
                }
                return Outcome::Fallback;
            }
        }
        Tok::Str(_) => {
            let mut acc = String::new();
            while *p < end {
                if let Tok::Str(s) = &tokens[*p] {
                    acc.push_str(s);
                    *p += 1;
                } else {
                    break;
                }
            }
            Outcome::Lit(Val::Const(acc))
        }
        Tok::Num(raw) => {
            *p += 1;
            if is_integer_literal(raw) {
                match int_to_decimal(raw) {
                    Some(d) => Outcome::Lit(Val::Const(d)),
                    None => Outcome::Fallback,
                }
            } else {
                Outcome::Fallback
            }
        }
        Tok::Name(n) => match n.as_str() {
            "True" => {
                *p += 1;
                Outcome::Lit(Val::Const("True".to_string()))
            }
            "False" => {
                *p += 1;
                Outcome::Lit(Val::Const("False".to_string()))
            }
            "None" => {
                *p += 1;
                Outcome::Lit(Val::Const("None".to_string()))
            }
            _ => Outcome::Ignore,
        },
        _ => Outcome::Ignore,
    }
}

fn parse_line(tokens: &[Tok], meta: &mut HashMap<String, String>) -> Result<(), ()> {
    let end = tokens.len();
    let mut j = 0usize;
    while j < end {
        if let Tok::Op(o) = &tokens[j] {
            if o == ";" {
                j += 1;
                continue;
            }
        }
        match parse_assignment(tokens, j, end) {
            Ok(Some((targets, value, next))) => {
                if let Some(v) = value {
                    let rendered = match v {
                        Val::Const(s) => s,
                        Val::List(items) => items.join(","),
                    };
                    for t in targets {
                        if is_allowed(&t) {
                            meta.insert(strip_dunder(&t).to_string(), rendered.clone());
                        }
                    }
                }
                j = next;
            }
            Ok(None) => {
                while j < end {
                    if let Tok::Op(o) = &tokens[j] {
                        if o == ";" {
                            break;
                        }
                    }
                    j += 1;
                }
            }
            Err(()) => return Err(()),
        }
    }
    Ok(())
}

#[allow(clippy::type_complexity)]
fn parse_assignment(
    tokens: &[Tok],
    j: usize,
    end: usize,
) -> Result<Option<(Vec<String>, Option<Val>, usize)>, ()> {
    let first = match &tokens[j] {
        Tok::Name(n) => n.clone(),
        _ => return Ok(None),
    };
    let mut targets = vec![first];
    let mut k = j + 1;

    loop {
        match tokens.get(k) {
            Some(Tok::Op(o)) if o == "=" => {}
            _ => return Ok(None),
        }
        k += 1;
        if k >= end {
            return Ok(None);
        }
        if let Tok::Name(n) = &tokens[k] {
            if k + 1 < end {
                if let Tok::Op(o) = &tokens[k + 1] {
                    if o == "=" {
                        targets.push(n.clone());
                        k += 1;
                        continue;
                    }
                }
            }
        }
        let vend = {
            let mut v = k;
            while v < end {
                if let Tok::Op(o) = &tokens[v] {
                    if o == ";" {
                        break;
                    }
                }
                v += 1;
            }
            v
        };
        let mut p = k;
        match parse_value(tokens, &mut p, vend) {
            Outcome::Fallback => return Err(()),
            Outcome::Ignore => return Ok(Some((targets, None, vend))),
            Outcome::Lit(v) => {
                if p != vend {
                    return Ok(Some((targets, None, vend)));
                }
                return Ok(Some((targets, Some(v), vend)));
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Public streaming API
// ---------------------------------------------------------------------------

/// Parse plugin metadata directly from UTF-8 source text without allocating
/// a `Vec<char>` or retaining tokens for non-metadata lines.
///
/// Returns `None` when the source uses a construct that must be handled by Python.
pub fn parse_metadata(source: &str) -> Option<HashMap<String, String>> {
    let bytes = source.as_bytes();
    let n = bytes.len();
    let mut meta: HashMap<String, String> = HashMap::new();

    let mut i = 0usize;
    let mut col = 0usize;
    let mut char_pos = 0usize;
    let mut depth: i32 = 0;

    // Statement buffer reused across the entire file; active only when the current
    // top-level logical line begins at column 0 with an ALLOWED_KEYS identifier.
    let mut stmt_tokens: Vec<Tok> = Vec::new();
    let mut collecting = false;
    let mut stmt_start_char = 0usize;
    let mut seen_token_in_stmt = false;

    while i < n {
        let b = bytes[i];
        match b {
            b' ' | b'\t' | 0x0b | 0x0c => {
                i += 1;
                col += 1;
                char_pos += 1;
            }
            b'\r' | b'\n' => {
                let nl_char_pos = char_pos;
                if b == b'\r' {
                    i += 1;
                    char_pos += 1;
                    if i < n && bytes[i] == b'\n' {
                        i += 1;
                        char_pos += 1;
                    }
                } else {
                    i += 1;
                    char_pos += 1;
                }
                col = 0;
                if depth == 0 {
                    if collecting {
                        let char_len = nl_char_pos.saturating_sub(stmt_start_char);
                        if char_len <= MAX_STATEMENT_CHARS {
                            parse_line(&stmt_tokens, &mut meta).ok()?;
                        }
                        stmt_tokens.clear();
                        collecting = false;
                    }
                    seen_token_in_stmt = false;
                }
            }
            b'#' => {
                while i < n && bytes[i] != b'\n' && bytes[i] != b'\r' {
                    if bytes[i] < 0x80 {
                        i += 1;
                    } else {
                        let (_, next_i) = next_char(source, i);
                        i = next_i;
                    }
                    col += 1;
                    char_pos += 1;
                }
            }
            b'\\' => {
                if i + 1 < n && (bytes[i + 1] == b'\n' || bytes[i + 1] == b'\r') {
                    i += 1;
                    char_pos += 1;
                    if bytes[i] == b'\r' && i + 1 < n && bytes[i + 1] == b'\n' {
                        i += 2;
                        char_pos += 2;
                    } else {
                        i += 1;
                        char_pos += 1;
                    }
                    col = 0;
                } else {
                    return None;
                }
            }
            b'\'' | b'"' => {
                seen_token_in_stmt = true;
                let mut str_buf = if collecting {
                    Some(String::new())
                } else {
                    None
                };
                let (end, nc, ncp) =
                    scan_string(source, i, col, char_pos, b"", str_buf.as_mut()).ok()?;
                if let Some(s) = str_buf {
                    stmt_tokens.push(Tok::Str(s));
                }
                i = end;
                col = nc;
                char_pos = ncp;
            }
            _ if b.is_ascii_digit()
                || (b == b'.' && i + 1 < n && bytes[i + 1].is_ascii_digit()) =>
            {
                seen_token_in_stmt = true;
                let ni = scan_number(bytes, i);
                if collecting {
                    stmt_tokens.push(Tok::Num(source[i..ni].to_string()));
                }
                let len = ni - i;
                col += len;
                char_pos += len;
                i = ni;
            }
            _ if is_ident_start_byte(b) => {
                let ni = scan_ident(bytes, i);
                let ident_bytes = &bytes[i..ni];
                if ni < n && (bytes[ni] == b'\'' || bytes[ni] == b'"') {
                    if !is_string_prefix_lower(ident_bytes) {
                        return None;
                    }
                    seen_token_in_stmt = true;
                    let quote_col = col + (ni - i);
                    let quote_char_pos = char_pos + (ni - i);
                    let mut str_buf = if collecting {
                        Some(String::new())
                    } else {
                        None
                    };
                    let (end, nc, ncp) = scan_string(
                        source,
                        ni,
                        quote_col,
                        quote_char_pos,
                        ident_bytes,
                        str_buf.as_mut(),
                    )
                    .ok()?;
                    if let Some(s) = str_buf {
                        stmt_tokens.push(Tok::Str(s));
                    }
                    i = end;
                    col = nc;
                    char_pos = ncp;
                } else {
                    let ident_str = &source[i..ni];
                    if depth == 0 && !seen_token_in_stmt && col == 0 && is_allowed(ident_str) {
                        collecting = true;
                        stmt_start_char = char_pos;
                        stmt_tokens.clear();
                    }
                    seen_token_in_stmt = true;
                    if collecting {
                        stmt_tokens.push(Tok::Name(ident_str.to_string()));
                    }
                    let len = ni - i;
                    col += len;
                    char_pos += len;
                    i = ni;
                }
            }
            b'(' | b'[' | b'{' => {
                seen_token_in_stmt = true;
                depth += 1;
                if collecting {
                    stmt_tokens.push(Tok::Op((b as char).to_string()));
                }
                i += 1;
                col += 1;
                char_pos += 1;
            }
            b')' | b']' | b'}' => {
                seen_token_in_stmt = true;
                depth -= 1;
                if depth < 0 {
                    return None;
                }
                if collecting {
                    stmt_tokens.push(Tok::Op((b as char).to_string()));
                }
                i += 1;
                col += 1;
                char_pos += 1;
            }
            _ if is_op_byte(b) => {
                seen_token_in_stmt = true;
                let ni = scan_op(bytes, i);
                if collecting {
                    stmt_tokens.push(Tok::Op(source[i..ni].to_string()));
                }
                let len = ni - i;
                col += len;
                char_pos += len;
                i = ni;
            }
            _ => return None,
        }
    }

    if depth != 0 {
        return None;
    }

    if collecting {
        let char_len = char_pos.saturating_sub(stmt_start_char);
        if char_len <= MAX_STATEMENT_CHARS {
            parse_line(&stmt_tokens, &mut meta).ok()?;
        }
    }

    if let Some(min_version) = meta.remove("min_version") {
        meta.entry("app_version".to_string())
            .or_insert_with(|| format!(">={min_version}"));
    }

    Some(meta)
}

// ---------------------------------------------------------------------------
// Bounded cache (mtime + size keyed)
// ---------------------------------------------------------------------------

struct CacheEntry {
    mtime_ms: u64,
    size: u64,
    metadata: HashMap<String, String>,
}

fn cache() -> &'static Mutex<HashMap<PathBuf, CacheEntry>> {
    static CACHE: OnceLock<Mutex<HashMap<PathBuf, CacheEntry>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

fn file_stamp(path: &Path) -> Option<(u64, u64)> {
    let meta = std::fs::metadata(path).ok()?;
    if !meta.is_file() {
        return None;
    }
    let size = meta.len();
    if size > MAX_SOURCE_BYTES {
        return None;
    }
    let mtime_ms = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0);
    Some((mtime_ms, size))
}

/// Parse a plugin file using a bounded `(mtime, size)` cache (max 256 entries).
/// Returns `None` to signal "fall back to Python".
pub fn parse_file_cached(path: &Path) -> Option<HashMap<String, String>> {
    let (mtime_ms, size) = file_stamp(path)?;

    if let Ok(guard) = cache().lock() {
        if let Some(entry) = guard.get(path) {
            if entry.mtime_ms == mtime_ms && entry.size == size {
                return Some(entry.metadata.clone());
            }
        }
    }

    let source = std::fs::read_to_string(path).ok()?;
    let metadata = parse_metadata(&source)?;

    if let Ok(mut guard) = cache().lock() {
        if guard.len() >= MAX_CACHE_ENTRIES && !guard.contains_key(path) {
            guard.clear();
        }
        guard.insert(
            path.to_path_buf(),
            CacheEntry {
                mtime_ms,
                size,
                metadata: metadata.clone(),
            },
        );
    }
    Some(metadata)
}
