#!/usr/bin/env bash
set -euo pipefail

sdk=${ANDROID_HOME:?未设置 Android SDK 路径}
build_tools="$sdk/build-tools/30.0.3"
if [[ -x "$build_tools/apksigner" && -x "$build_tools/zipalign" && -x "$build_tools/aapt" && -x "$build_tools/aapt2" ]]; then
    if [[ $# -eq 0 || -f "$sdk/platforms/android-32/android.jar" ]]; then exit 0; fi
fi

# Command-line Tools 使用 Runner 的 JDK 21；Gradle 构建步骤另用 JDK 11。
export JAVA_HOME="${JAVA_HOME_21_X64:?需要 Runner 提供 JDK 21}"
export PATH="$JAVA_HOME/bin:$PATH"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
if [[ ! -x "$sdkmanager" ]]; then sdkmanager=$(command -v sdkmanager); fi
# sdkmanager 退出后 yes 收到 SIGPIPE，只判定 sdkmanager 的退出值。
(set +o pipefail; yes | "$sdkmanager" --sdk_root="$sdk" --licenses >/dev/null)
"$sdkmanager" --sdk_root="$sdk" --install 'build-tools;30.0.3' "$@"
test -x "$build_tools/apksigner"
test -x "$build_tools/zipalign"
test -x "$build_tools/aapt"
test -x "$build_tools/aapt2"
if [[ $# -gt 0 ]]; then test -s "$sdk/platforms/android-32/android.jar"; fi
