#!/bin/bash
# Runs the walk through the app and prints the pictures into the log.
adb logcat -G 16M; adb logcat -c
adb shell "setprop persist.sys.locale tr-TR; cmd locale set-app-locales app.papyrio.dil --locales tr-TR" || true
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell cmd locale set-app-locales app.papyrio.dil --user 0 --locales tr-TR
adb shell settings put global hide_error_dialogs 1
sleep 25
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell am instrument -w app.papyrio.dil.test/androidx.test.runner.AndroidJUnitRunner | tee /tmp/r.txt
echo SHOTS-BEGIN; adb logcat -d -s DILSHOT:I -v raw | grep '^[0-9]*-'; echo SHOTS-END
grep -q "^OK (" /tmp/r.txt || { echo CRASH-BEGIN; adb logcat -d -b crash | tail -60; adb logcat -d | grep -iE "papyrio|dalvik|libc  |DEBUG  |lowmemory|am_crash|ActivityManager: Process|TestRunner|art     " | tail -60; exit 1; }
