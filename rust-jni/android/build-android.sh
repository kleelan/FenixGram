#!/usr/bin/env bash
# Delegates to the cross-platform Python builder (build_android.py).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
if command -v python3 >/dev/null 2>&1; then
    exec python3 "$here/build_android.py" "$@"
else
    exec python "$here/build_android.py" "$@"
fi
