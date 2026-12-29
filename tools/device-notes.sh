#!/bin/bash
# Runs the note tests of DeviceTest on the connected emulator (used by .github/workflows/android.yml).
# the system's own messages (full screen tip, "not responding") would lie over the page and take the touches
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put global hide_error_dialogs 1
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
APP=app.papyrio.reader; RUN="$APP.test/androidx.test.runner.AndroidJUnitRunner"; T=app.okur.DeviceTest
pictures() { mkdir -p "shots/$1"; adb pull /sdcard/Android/data/$APP/files/. "shots/$1/" || true; adb shell rm -f "/sdcard/Android/data/$APP/files/*.png"; }
# Turkish: the phone's per-app language setting; then English, the language of the emulator
adb shell cmd locale set-app-locales $APP --locales tr
timeout 900 adb shell am instrument -w -e class $T#t29_bookMap $RUN | tee result-tr.txt
adb logcat -d -s PLACES:I chromium:I AndroidRuntime:E | tail -150
pictures tr
for L in tr; do for F in shots/$L/*.png; do mv "$F" "shots/$L-$(basename "$F")"; done; done; ls shots
grep -q "^OK (" result-tr.txt
