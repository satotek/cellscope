#!/usr/bin/env bash
# Installs over adb. Default: the debug app (dev.satotek.cellscope.debug, debug key), which sits
# next to a release install. `./install.sh release` installs the release-key build instead, which
# can update a release priv-app in place. Use make-module.sh + KSU Manager to create the priv-app.
# With several devices attached, set ANDROID_SERIAL to pick one; Gradle installs to all otherwise.
set -euo pipefail
cd "$(dirname "$0")"
case "${1:-debug}" in
    debug)
        ./gradlew :app:installDebug --console=plain -q
        PKG=dev.satotek.cellscope.debug ;;
    release)
        ./gradlew :app:installRelease --console=plain -q -Pcellscope.requireReleaseSigning
        PKG=dev.satotek.cellscope ;;
    *) echo "usage: $0 [debug|release]" >&2; exit 2 ;;
esac
adb shell am start -n "$PKG/dev.satotek.cellscope.MainActivity"
