#!/usr/bin/env bash
set -euo pipefail

# The emulator runner stops the virtual device as soon as this script exits.
# Collect its screenshots and logs here, including when a test fails.
api=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
variant=legacy
if (( api >= 33 )); then variant=modern; fi
base="dist/$variant-$abi"
mkdir -p screenshots
echo "API $api ($abi) running $variant"
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
if (( api >= 33 )); then adb shell am wait-for-broadcast-idle; fi
adb install -r -t "$base-release.apk"
check_release() {
    adb shell am start -W -n com.handfree.app/.MainActivity | tee screenshots/release-start.txt
    grep -q 'Status: ok' screenshots/release-start.txt
    adb shell rm -f /sdcard/release-window.xml
    adb shell uiautomator dump /sdcard/release-window.xml
    adb pull /sdcard/release-window.xml screenshots/release-window.xml
}
check_release
# Only recover the emulator launcher's own boot ANR. An app failure must fail the job.
if grep -Fq "Pixel Launcher isn't responding" screenshots/release-window.xml && grep -Fq 'resource-id="android:id/aerr_close"' screenshots/release-window.xml; then
    mv screenshots/release-window.xml screenshots/launcher-anr.xml
    adb shell am force-stop com.google.android.apps.nexuslauncher
    check_release
fi
grep -Fq 'package="com.handfree.app"' screenshots/release-window.xml
grep -q 'কথা শুরু করুন' screenshots/release-window.xml
adb shell am force-stop com.handfree.app
adb uninstall com.handfree.app
adb install -r -t "$base-debug.apk"
adb install -r -t "dist/$variant-test.apk"
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell input keyevent KEYCODE_HOME
adb shell dumpsys window | grep -E 'mCurrentFocus=|mFocusedApp=' || true
test_status=0
args=()
if (( api < 30 )); then
    # No takeScreenshot or ACTION_IME_ENTER before Android 11, no MediaStore.Downloads before 10.
    args=(-e class 'com.handfree.app.AppSmokeTest,com.handfree.app.SettingsStoreTest,com.handfree.app.WakeDetectorTest,com.handfree.app.AccessibilitySmokeTest#confirmedMultilineInsertionPreservesExistingText,com.handfree.app.AccessibilitySmokeTest#directPcmReachesAndroidAndQuietModeStaysSilent,com.handfree.app.AccessibilitySmokeTest#twelveCommandsAndRepeatedListenShareOneLiveSocket,com.handfree.app.AccessibilitySmokeTest#networkLossResumesOnceThenPauseRequiresCleanSetup')
fi
adb shell am instrument -w "${args[@]}" com.handfree.app.test/androidx.test.runner.AndroidJUnitRunner | tee instrumentation.txt || test_status=$?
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
