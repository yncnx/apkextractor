#!/usr/bin/env bash
# 签名完成后生成发行记录、复制软件物料清单，并重算覆盖全部资产的校验文件。
set -euo pipefail
umask 077

sbom=${1:?需要软件物料清单路径}
out="${RUNNER_TEMP:?}/release-output"
tag=${GITHUB_REF_NAME:?}
tools="${ANDROID_HOME:?}/build-tools/30.0.3"
repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
apk="$out/APK-Kit-$tag.apk"
name="APK-Kit-$tag.sbom.cdx.json"
properties="$repo_root/gradle/wrapper/gradle-wrapper.properties"
test -s "$apk" && test -s "$sbom" && test -f "$properties"

certificate=$("$tools/apksigner" verify --print-certs "$apk" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
test -n "$certificate"
cp "$sbom" "$out/$name"
{
    printf 'APK Kit %s 发行记录\n' "$tag"
    printf 'source_commit=%s\n' "$(git -C "$repo_root" rev-parse HEAD)"
    printf 'tag=%s\n' "$tag"
    printf 'runner=%s %s\n' "${ImageOS:-unknown}" "${ImageVersion:-unknown}"
    printf 'jdk=%s\n' "$("${JAVA_HOME:?}/bin/java" -version 2>&1 | sed -n '1p')"
    printf 'gradle_distribution=%s\n' "$(sed -n 's/^distributionUrl=//p' "$properties" | tr -d '\\')"
    printf 'gradle_distribution_sha256=%s\n' "$(sed -n 's/^distributionSha256Sum=//p' "$properties")"
    printf 'gradle_wrapper_sha256=%s\n' "$(sha256sum "$repo_root/gradle/wrapper/gradle-wrapper.jar" | cut -d' ' -f1)"
    printf 'android_build_tools=%s\n' '30.0.3'
    printf 'signing_certificate_sha256=%s\n' "$certificate"
    printf 'apk_sha256=%s\n' "$(sha256sum "$apk" | cut -d' ' -f1)"
    printf 'sbom_sha256=%s\n' "$(sha256sum "$out/$name" | cut -d' ' -f1)"
} > "$out/BUILD-INFO.txt"
(cd "$out" && sha256sum "APK-Kit-$tag.apk" "$name" BUILD-INFO.txt > SHA256SUMS.txt)
