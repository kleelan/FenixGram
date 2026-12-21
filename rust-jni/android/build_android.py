#!/usr/bin/env python3
"""Cross-platform builder for FenixGram's Rust JNI staticlibs.

Builds `tmessages-jni` in release mode for each requested Android ABI via
`cargo ndk`, stages `android/prebuilt/<abi>/libtmessages.a`, and localizes
`rust_eh_personality` with `llvm-objcopy` so it cannot clash with other Rust
staticlibs linked into `libtmessages.49.so` (such as `tlottie` / `wallet-engine`).
"""

from __future__ import annotations

import argparse
import os
import platform
import shutil
import subprocess
import sys
from pathlib import Path

ABI_TO_TRIPLE = {
    "arm64-v8a": "aarch64-linux-android",
    "armeabi-v7a": "armv7-linux-androideabi",
    "x86": "i686-linux-android",
    "x86_64": "x86_64-linux-android",
}

DEFAULT_NDK_VERSION = "29.0.14206865"


def find_cargo() -> str:
    cargo = shutil.which("cargo")
    if cargo:
        return cargo
    exe = "cargo.exe" if os.name == "nt" else "cargo"
    candidate = Path.home() / ".cargo" / "bin" / exe
    if candidate.is_file():
        return str(candidate)
    sys.exit("error: `cargo` not found on PATH or in ~/.cargo/bin")


def find_ndk(explicit: str | None) -> Path:
    candidates: list[str] = []
    if explicit:
        candidates.append(explicit)
    for var in ("ANDROID_NDK_HOME", "ANDROID_NDK_ROOT"):
        val = os.environ.get(var)
        if val:
            candidates.append(val)
    for var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = os.environ.get(var)
        if val:
            candidates.append(str(Path(val) / "ndk" / DEFAULT_NDK_VERSION))
    if os.name == "nt":
        local = os.environ.get("LOCALAPPDATA")
        if local:
            candidates.append(str(Path(local) / "Android" / "Sdk" / "ndk" / DEFAULT_NDK_VERSION))
    else:
        candidates.append(str(Path.home() / "Android" / "Sdk" / "ndk" / DEFAULT_NDK_VERSION))

    for c in candidates:
        p = Path(c)
        if p.is_dir():
            return p
    sys.exit(
        "error: Android NDK not found. Pass --ndk <path> or set ANDROID_NDK_HOME / ANDROID_NDK_ROOT."
    )


def find_llvm_objcopy(ndk_root: Path) -> Path:
    explicit_tag = os.environ.get("ANDROID_NDK_HOST_TAG")
    system = platform.system().lower()
    if explicit_tag:
        tags = [explicit_tag]
    elif system == "windows":
        tags = ["windows-x86_64"]
    elif system == "darwin":
        tags = ["darwin-x86_64", "darwin-arm64"]
    else:
        tags = ["linux-x86_64"]

    exe = "llvm-objcopy.exe" if os.name == "nt" else "llvm-objcopy"
    for tag in tags:
        p = ndk_root / "toolchains" / "llvm" / "prebuilt" / tag / "bin" / exe
        if p.is_file():
            return p
    sys.exit(f"error: llvm-objcopy not found under {ndk_root}/toolchains/llvm/prebuilt/")


def main() -> int:
    parser = argparse.ArgumentParser(description="Build Rust JNI staticlibs for Android.")
    parser.add_argument(
        "--abis",
        default=os.environ.get("ABIS", " ".join(ABI_TO_TRIPLE.keys())),
        help="Comma- or space-separated list of Android ABIs (default: all four).",
    )
    parser.add_argument(
        "--ndk",
        default=None,
        help="Path to the Android NDK root.",
    )
    args = parser.parse_args()

    raw_abis = args.abis.replace(",", " ").split()
    abis: list[str] = []
    for abi in raw_abis:
        if abi not in ABI_TO_TRIPLE:
            sys.exit(f"error: unknown ABI '{abi}' (expected one of {', '.join(ABI_TO_TRIPLE)})")
        if abi not in abis:
            abis.append(abi)

    here = Path(__file__).resolve().parent
    workspace_root = here.parent
    out_dir = here / "prebuilt"
    out_dir.mkdir(parents=True, exist_ok=True)

    cargo = find_cargo()
    ndk_root = find_ndk(args.ndk)
    llvm_objcopy = find_llvm_objcopy(ndk_root)

    env = os.environ.copy()
    cargo_bin = str(Path(cargo).parent)
    env["PATH"] = cargo_bin + os.pathsep + env.get("PATH", "")
    env["ANDROID_NDK_HOME"] = str(ndk_root)

    for abi in abis:
        triple = ABI_TO_TRIPLE[abi]
        print(f">> building {abi} ({triple})", flush=True)
        cmd = [cargo, "ndk", "-t", abi, "build", "--release", "--lib"]
        subprocess.run(cmd, cwd=workspace_root, env=env, check=True)

        src = workspace_root / "target" / triple / "release" / "libtmessages.a"
        dst_dir = out_dir / abi
        dst_dir.mkdir(parents=True, exist_ok=True)
        dst = dst_dir / "libtmessages.a"
        shutil.copy2(src, dst)

        subprocess.run(
            [str(llvm_objcopy), "--localize-symbol=rust_eh_personality", str(dst)],
            check=True,
        )

    print(f"Done. Staged staticlibs in {out_dir}/<abi>/libtmessages.a")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
