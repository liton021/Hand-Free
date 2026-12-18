#!/usr/bin/env bash
set -uo pipefail

# The emulator runner stops the virtual device as soon as this script exits.
# Collect its screenshots and logs here, including when a test fails.
test_status=0
./gradlew :app:connectedDebugAndroidTest --no-daemon --stacktrace || test_status=$?
mkdir -p screenshots
adb pull /sdcard/Android/data/com.handfree.app/files/screenshots/. screenshots/ || true
adb logcat -d -s AndroidRuntime HandFree TestRunner > screenshots/device-logcat.txt || true
exit "$test_status"
