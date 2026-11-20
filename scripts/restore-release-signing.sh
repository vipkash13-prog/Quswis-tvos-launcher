#!/usr/bin/env bash
# Run locally with the original release keystore and a repository-owner GitHub CLI session.
set -euo pipefail
set +x

repo=vipkash13-prog/Quswis-tvos-launcher
expected=542cbe09cd342ce1d3b7caa373913d6e343b7888892ab3ecc96a7628d729612e
if [[ $# != 1 || ! -r "$1" ]]; then
  echo "Usage: bash scripts/restore-release-signing.sh /path/to/existing-release.keystore" >&2
  exit 1
fi
gh secret list --repo "$repo" >/dev/null
read -rsp 'Existing release keystore password: ' signing_password
printf '\n' >&2
trap 'unset signing_password' EXIT

certificate=$(
  QUSWIS_STORE_PASS="$signing_password" keytool -exportcert -alias tvos-release \
    -keystore "$1" -storepass:env QUSWIS_STORE_PASS |
    sha256sum | cut -d ' ' -f1
)
if [[ "$certificate" != "$expected" ]]; then
  echo "The keystore certificate differs from the published v1.0.224 APK." >&2
  exit 1
fi
if (( ($(wc -c < "$1") + 2) / 3 * 4 > 49152 )); then
  echo "The base64 keystore exceeds GitHub Actions' 48 KB secret limit." >&2
  exit 1
fi

base64 < "$1" | tr -d '\r\n' | gh secret set RELEASE_KEYSTORE_B64 --repo "$repo"
printf '%s' "$signing_password" | gh secret set RELEASE_KEYSTORE_PASS --repo "$repo"
echo "Release signing secrets updated."
