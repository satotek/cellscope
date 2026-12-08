#!/usr/bin/env bash
# Builds the release APK and packages the KSU/Magisk priv-app module zip. The packaging itself is
# the :app:packagePrivappModule Gradle task, so the module's version comes from the same place as
# the APK's; this only insists on the release key and says where the files are.
set -euo pipefail
cd "$(dirname "$0")"
./gradlew :app:packagePrivappModule --console=plain -q -Pcellscope.requireReleaseSigning "$@"
VERSION=$(sed -n 's/^cellscope\.versionName=//p' gradle.properties)
echo "module: dist/cellscope-privapp-v$VERSION.zip"
echo "apk:    app/build/outputs/apk/release/app-release.apk"
