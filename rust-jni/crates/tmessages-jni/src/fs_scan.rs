//! Iterative directory scanning / cleanup and symlink resolution helpers,
//! ported from `listdir()`, `getDirSize()`, `clearDir()`, `getLastUsageFileTime()`
//! in `jni.c` and `readlink()` / `readlinkFd()` in `utilities.cpp`.
//!
//! Uses an explicit heap stack instead of recursion (immune to call-stack overflow
//! on deep trees) and inspects raw filename bytes directly without UTF-8 conversion
//! allocations or skipping non-UTF-8 Linux/Android paths.

use std::fs;
use std::path::{Path, PathBuf};

// Document-type constants matching the original C implementation.
pub const DOCTYPE_ALL: i32 = 0;
pub const DOCTYPE_OTHER_THAN_MUSIC: i32 = 1;
pub const DOCTYPE_MUSIC: i32 = 2;
pub const DOCTYPE_EMOJI: i32 = 3;
pub const DOCTYPE_TEMP: i32 = 4;
pub const DOCTYPE_OTHER: i32 = 5;

const MODE_SIZE: i32 = 0;
const MODE_CLEAN: i32 = 1;

/// Total size in bytes of the regular files under `path`, honoring the
/// document-type filter and optional recursion.
pub fn dir_size(path: &str, doc_type: i32, subdirs: bool) -> i64 {
    scan(Path::new(path), MODE_SIZE, doc_type, 0, subdirs)
}

/// Delete regular files older than `time` (unix seconds) under `path`.
pub fn clear_dir(path: &str, doc_type: i32, time: i64, subdirs: bool) {
    let _ = scan(Path::new(path), MODE_CLEAN, doc_type, time, subdirs);
}

/// Last access time (falling back to modification time) of `path`, in unix
/// seconds. Returns 0 if the path cannot be stat'ed.
pub fn last_usage_file_time(path: &str) -> i64 {
    match fs::metadata(path) {
        Ok(m) => {
            let at = atime_secs(&m);
            if at > 316_000_000 {
                at
            } else {
                mtime_secs(&m)
            }
        }
        Err(_) => 0,
    }
}

/// Resolves a symlink target path, returning `None` if reading fails.
pub fn read_symlink(path: &Path) -> Option<String> {
    let target = fs::read_link(path).ok()?;
    Some(target.to_string_lossy().into_owned())
}

/// Resolves the path referenced by an open Unix file descriptor via `/proc/self/fd/<fd>`.
#[cfg(unix)]
pub fn read_fd_symlink(fd: i32) -> Option<String> {
    let mut path_buf = [0u8; 32];
    let prefix = b"/proc/self/fd/";
    let mut len = prefix.len();
    path_buf[..len].copy_from_slice(prefix);

    let mut digits = [0u8; 12];
    let mut dlen = 0usize;
    let mut n = if fd < 0 {
        path_buf[len] = b'-';
        len += 1;
        (fd as i64).unsigned_abs()
    } else {
        fd as u64
    };
    if n == 0 {
        digits[0] = b'0';
        dlen = 1;
    } else {
        while n > 0 {
            digits[dlen] = b'0' + (n % 10) as u8;
            dlen += 1;
            n /= 10;
        }
    }
    for i in (0..dlen).rev() {
        path_buf[len] = digits[i];
        len += 1;
    }

    let path_str = core::str::from_utf8(&path_buf[..len]).ok()?;
    read_symlink(Path::new(path_str))
}

#[cfg(not(unix))]
pub fn read_fd_symlink(_fd: i32) -> Option<String> {
    None
}

#[inline]
fn ends_with_ext_ci(bytes: &[u8], ext: &[u8]) -> bool {
    let ext_len = ext.len();
    bytes.len() > ext_len + 1
        && bytes[bytes.len() - ext_len - 1] == b'.'
        && bytes[bytes.len() - ext_len..]
            .iter()
            .zip(ext.iter())
            .all(|(&a, &b)| {
                if b.is_ascii_alphabetic() {
                    (a | 0x20) == b
                } else {
                    a == b
                }
            })
}

#[inline]
fn should_skip_doctype(bytes: &[u8], doc_type: i32) -> bool {
    if doc_type <= 0 || bytes.len() <= 4 {
        return false;
    }
    let is_music = ends_with_ext_ci(bytes, b"mp3") || ends_with_ext_ci(bytes, b"m4a");
    let is_emoji = ends_with_ext_ci(bytes, b"tgs") || ends_with_ext_ci(bytes, b"webm");
    let is_temp = ends_with_ext_ci(bytes, b"tmp")
        || ends_with_ext_ci(bytes, b"temp")
        || ends_with_ext_ci(bytes, b"preload");

    (is_music && doc_type == DOCTYPE_OTHER_THAN_MUSIC)
        || (!is_music && doc_type == DOCTYPE_MUSIC)
        || (is_emoji && doc_type == DOCTYPE_OTHER)
        || (!is_emoji && doc_type == DOCTYPE_EMOJI)
        || (is_temp && doc_type == DOCTYPE_OTHER)
        || (!is_temp && doc_type == DOCTYPE_TEMP)
}

fn scan(root: &Path, mode: i32, doc_type: i32, time: i64, subdirs: bool) -> i64 {
    let mut value: i64 = 0;
    let mut stack: Vec<PathBuf> = vec![root.to_path_buf()];

    while let Some(dir) = stack.pop() {
        let reader = match fs::read_dir(&dir) {
            Ok(r) => r,
            Err(_) => continue,
        };

        for entry in reader.flatten() {
            let name_os = entry.file_name();
            let bytes = name_os.as_encoded_bytes();

            if bytes.first() == Some(&b'.') {
                continue;
            }
            if should_skip_doctype(bytes, doc_type) {
                continue;
            }

            let full = entry.path();
            // Mirror readdir's d_type check (does not follow symlinks).
            let is_dir_entry = entry.file_type().map(|t| t.is_dir()).unwrap_or(false);

            if is_dir_entry {
                if subdirs {
                    stack.push(full);
                }
            } else if mode == MODE_SIZE {
                // Mirror stat(2) (follows symlinks).
                if let Ok(m) = fs::metadata(&full) {
                    value += m.len() as i64;
                }
            } else if mode == MODE_CLEAN {
                if let Ok(m) = fs::metadata(&full) {
                    let at = atime_secs(&m);
                    let mt = mtime_secs(&m);
                    let stale = if at != 0 { at < time } else { mt < time };
                    if stale {
                        let _ = fs::remove_file(&full);
                    }
                }
            }
        }
    }

    value
}

#[cfg(unix)]
fn atime_secs(m: &fs::Metadata) -> i64 {
    use std::os::unix::fs::MetadataExt;
    m.atime()
}

#[cfg(unix)]
fn mtime_secs(m: &fs::Metadata) -> i64 {
    use std::os::unix::fs::MetadataExt;
    m.mtime()
}

#[cfg(windows)]
fn atime_secs(m: &fs::Metadata) -> i64 {
    use std::os::windows::fs::MetadataExt;
    filetime_to_unix(m.last_access_time())
}

#[cfg(windows)]
fn mtime_secs(m: &fs::Metadata) -> i64 {
    use std::os::windows::fs::MetadataExt;
    filetime_to_unix(m.last_write_time())
}

/// Convert a Windows FILETIME (100ns since 1601-01-01) to unix seconds.
#[cfg(windows)]
fn filetime_to_unix(filetime: u64) -> i64 {
    const FILETIME_UNIX_EPOCH: u64 = 11_644_473_600;
    (filetime / 10_000_000) as i64 - FILETIME_UNIX_EPOCH as i64
}
