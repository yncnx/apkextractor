#!/usr/bin/env bash
set -euo pipefail
umask 077

: "${APK_RELEASE_KEYSTORE_B64:?未配置仓库 Secret APK_RELEASE_KEYSTORE_B64}"
: "${APK_RELEASE_KEYSTORE_PASSWORD:?未配置仓库 Secret APK_RELEASE_KEYSTORE_PASSWORD}"
tools="${ANDROID_HOME:?}/build-tools/30.0.3"
input="${RUNNER_TEMP:?}/release-input/app-release-unsigned.apk"
tag=${GITHUB_REF_NAME:?}
[[ "$tag" =~ ^v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]]

badging=$("$tools/aapt" dump badging "$input")
package_line=${badging%%$'\n'*}
if [[ "$package_line" != "package: name='io.github.yncnx.apkextractor' "* \
      || "$package_line" != *" versionName='${tag#v}'"* ]]; then
    printf '%s\n' 'APK 包名或 versionName 与发布标签不一致。' >&2
    exit 1
fi

scratch=$(mktemp -d "$RUNNER_TEMP/apk-signing.XXXXXX")
trap 'rm -f -- "$scratch/release.p12" "$scratch/aligned.apk"; rmdir -- "$scratch"' EXIT
printf '%s' "$APK_RELEASE_KEYSTORE_B64" | base64 --decode > "$scratch/release.p12"
unset APK_RELEASE_KEYSTORE_B64
out="$RUNNER_TEMP/release-output"
mkdir -p "$out"
name="APK-Kit-$tag.apk"

"$tools/zipalign" -f 4 "$input" "$scratch/aligned.apk"
"$tools/apksigner" sign --ks "$scratch/release.p12" --ks-type PKCS12 --ks-key-alias apk-kit-fork \
    --ks-pass env:APK_RELEASE_KEYSTORE_PASSWORD --key-pass env:APK_RELEASE_KEYSTORE_PASSWORD \
    --v1-signing-enabled true --v2-signing-enabled true --v4-signing-enabled false \
    --out "$out/$name" "$scratch/aligned.apk"
unset APK_RELEASE_KEYSTORE_PASSWORD
"$tools/apksigner" verify --verbose --print-certs "$out/$name"
"$tools/zipalign" -c 4 "$out/$name"
(cd "$out" && sha256sum "$name" > SHA256SUMS.txt)
