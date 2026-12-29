#!/usr/bin/env bash
set -euo pipefail

# The emulator runner stops the virtual device as soon as this script exits.
# Collect its screenshots and logs here, including when a test fails.
adb install -r -t dist/hand-free-debug.apk
adb install -r -t dist/instrumentation.apk
adb shell am wait-for-broadcast-idle
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell input keyevent KEYCODE_HOME
adb shell dumpsys window | grep -E 'mCurrentFocus=|mFocusedApp=' || true
test_status=0
adb shell am instrument -w com.handfree.app.test/androidx.test.runner.AndroidJUnitRunner | tee instrumentation.txt || test_status=$?
if ! grep -Eq '^OK \([1-9][0-9]* tests?\)' instrumentation.txt; then
    test_status=1
fi
mkdir -p screenshots
adb pull /sdcard/Download/hand-free-screenshots/. screenshots/ || true
adb logcat -d -s AndroidRuntime HandFree TestRunner > screenshots/device-logcat.txt || true
if [ "$test_status" != 0 ]; then
    adb shell dumpsys window > screenshots/windows.txt || true
    adb logcat -d -s ActivityManager WindowManager ActivityTaskManager > screenshots/system-log.txt || true
fi
exit "$test_status"
