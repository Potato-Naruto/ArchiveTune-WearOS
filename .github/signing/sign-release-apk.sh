#!/usr/bin/env bash
# Signs a release APK with the current key and the proof-of-rotation lineage from the historical
# key. Both signatures travel in the APK: Android 12 and older validate the v2 signature (the
# historical key), Android 13 and newer validate the v3 signature and its lineage (the current
# key). That is what keeps existing installs updating in place.
#
# Every release APK must go through here. A build signed with one key alone is rejected by the
# in-app updater on the installs carrying the other identity, which is the force-reinstall the
# fork's signing rules exist to avoid.
#
# SIGNING_IDENTITY=local signs with a developer's own key (KEYSTORE_LOCAL / KEY_ALIAS_LOCAL /
# KEYSTORE_PASSWORD_LOCAL / KEY_PASSWORD_LOCAL) instead of the historical/current pair. It exists
# because an APK installed from that developer's machine carries a single-signer identity, and
# Android cannot rotate a multi-signer app: such an install only ever accepts builds signed with
# that same key. Only the channel feeding those installs may set it.
#
# usage: sign-release-apk.sh <apk> <out.apk>
set -euo pipefail

APK="${1:?usage: sign-release-apk.sh <apk> <out.apk>}"
OUT="${2:?usage: sign-release-apk.sh <apk> <out.apk>}"
REPO_ROOT="${GITHUB_WORKSPACE:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
LINEAGE="$REPO_ROOT/.github/signing/release-lineage.bin"

[ -f "$APK" ] || { echo "::error::missing $APK"; exit 1; }

BUILD_TOOLS="$(ls -d "${ANDROID_HOME:?ANDROID_HOME is not set}"/build-tools/* | sort -V | tail -n 1)"
APKSIGNER="$BUILD_TOOLS/apksigner"
# Windows has no extension-less wrapper; GitHub's Ubuntu runners do.
[ -f "$APKSIGNER" ] || APKSIGNER="$BUILD_TOOLS/apksigner.bat"

if [ "${SIGNING_IDENTITY:-history}" = "local" ]; then
  LOCAL_KEYSTORE="$(mktemp)"
  trap 'rm -f "$LOCAL_KEYSTORE"' EXIT
  printf '%s' "${KEYSTORE_LOCAL:?KEYSTORE_LOCAL is not set}" | base64 -d > "$LOCAL_KEYSTORE"

  "$APKSIGNER" sign \
    --ks "$LOCAL_KEYSTORE" \
    --ks-key-alias "${KEY_ALIAS_LOCAL:?KEY_ALIAS_LOCAL is not set}" \
    --ks-pass "pass:${KEYSTORE_PASSWORD_LOCAL:?KEYSTORE_PASSWORD_LOCAL is not set}" \
    --key-pass "pass:${KEY_PASSWORD_LOCAL:?KEY_PASSWORD_LOCAL is not set}" \
    --v1-signing-enabled false \
    --out "$OUT" "$APK"

  "$APKSIGNER" verify --min-sdk-version 26 "$OUT" > /dev/null
  echo "Signed $OUT with the local developer key. Installs carrying the historical/current pair must reinstall once."
  exit 0
fi

[ -f "$LINEAGE" ] || { echo "::error::missing $LINEAGE"; exit 1; }

OLD_KEYSTORE="$(mktemp)"
NEW_KEYSTORE="$(mktemp)"
trap 'rm -f "$OLD_KEYSTORE" "$NEW_KEYSTORE"' EXIT
printf '%s' "${KEYSTORE:?KEYSTORE is not set}" | base64 -d > "$OLD_KEYSTORE"
printf '%s' "${KEYSTORE_NEW:?KEYSTORE_NEW is not set}" | base64 -d > "$NEW_KEYSTORE"

"$APKSIGNER" sign \
  --ks "$OLD_KEYSTORE" \
  --ks-key-alias "${KEY_ALIAS:?}" \
  --ks-pass "pass:${KEYSTORE_PASSWORD:?}" \
  --key-pass "pass:${KEY_PASSWORD:?}" \
  --next-signer \
  --ks "$NEW_KEYSTORE" \
  --ks-key-alias "${KEY_ALIAS_NEW:?}" \
  --ks-pass "pass:${KEYSTORE_PASSWORD_NEW:?}" \
  --key-pass "pass:${KEY_PASSWORD_NEW:?}" \
  --lineage "$LINEAGE" \
  --v1-signing-enabled false \
  --out "$OUT" "$APK"

# Both platform paths must verify, so a broken lineage fails here instead of at a user's installer.
"$APKSIGNER" verify --min-sdk-version 26 --max-sdk-version 32 "$OUT" > /dev/null
"$APKSIGNER" verify --min-sdk-version 33 "$OUT" > /dev/null
echo "Signed $OUT (v2: historical key, v3: current key + lineage)."
