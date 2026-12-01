#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 1 || $# -gt 2 ]]; then
    echo "Usage: KEYSTORE_PATH=... KEY_ALIAS=... KEYSTORE_PASSWORD=... KEY_PASSWORD=... $0 unsigned.apk [signed.apk]" >&2
    exit 2
fi

: "${KEYSTORE_PATH:?Set KEYSTORE_PATH to your local keystore file}"
: "${KEY_ALIAS:?Set KEY_ALIAS to the key alias in the keystore}"
: "${KEYSTORE_PASSWORD:?Set KEYSTORE_PASSWORD in the environment}"
: "${KEY_PASSWORD:?Set KEY_PASSWORD in the environment}"

INPUT="$1"
OUTPUT="${2:-${INPUT%.apk}-signed.apk}"
APKSIGNER="${APKSIGNER:-apksigner}"

[[ -f "$INPUT" ]] || { echo "APK not found: $INPUT" >&2; exit 1; }
[[ -f "$KEYSTORE_PATH" ]] || { echo "Keystore not found: $KEYSTORE_PATH" >&2; exit 1; }
command -v "$APKSIGNER" >/dev/null 2>&1 || { echo "apksigner was not found in PATH" >&2; exit 1; }

"$APKSIGNER" sign \
    --ks "$KEYSTORE_PATH" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass env:KEYSTORE_PASSWORD \
    --key-pass env:KEY_PASSWORD \
    --out "$OUTPUT" \
    "$INPUT"

"$APKSIGNER" verify --verbose "$OUTPUT"
printf 'Signed APK: %s\n' "$OUTPUT"
