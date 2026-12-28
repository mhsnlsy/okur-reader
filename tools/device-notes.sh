#!/bin/bash
# Runs the note tests of DeviceTest on the connected emulator (used by .github/workflows/android.yml).
# the system's own messages (full screen tip, "not responding") would lie over the page and take the touches
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put global hide_error_dialogs 1
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class app.okur.DeviceTest#t01_epubOpens,app.okur.DeviceTest#t13_colors,app.okur.DeviceTest#t25_notesOpenOverThePage,app.okur.DeviceTest#t26_topOpensTheMenu app.papyrio.reader.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
mkdir -p shots && adb pull /sdcard/Android/data/app.papyrio.reader/files/. shots/ || true
find shots -mindepth 2 -name '*.png' -exec mv {} shots/ \; ; ls shots
grep -q "^OK (" result.txt
