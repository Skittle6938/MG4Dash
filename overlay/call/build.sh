#!/usr/bin/env bash
# Builds the call banner overlays (gen.py) and platform-signs them into app/src/car/assets/overlay_call_*.apk.
set -euo pipefail
cd "$(dirname "$0")"
PY=python3; "$PY" -c "" 2>/dev/null || PY=python; "$PY" -c "" 2>/dev/null || PY="py -3"
$PY build.py
