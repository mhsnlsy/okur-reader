#!/bin/bash
# Runs the note tests of DeviceTest on the connected emulator (used by .github/workflows/android.yml).
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class app.okur.DeviceTest#t01_epubOpens,app.okur.DeviceTest#t13_colors,app.okur.DeviceTest#t25_notesOpenOverThePage app.papyrio.reader.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
mkdir -p shots && adb pull /sdcard/Android/data/app.papyrio.reader/files/. shots/ || true
mv shots/*/*.png shots/ 2>/dev/null || true
grep -q "^OK (" result.txt
