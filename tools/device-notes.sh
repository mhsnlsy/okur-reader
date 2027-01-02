#!/bin/bash
# Runs the note tests of DeviceTest on the connected emulator (used by .github/workflows/android.yml).
# the system's own messages (full screen tip, "not responding") would lie over the page and take the touches
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put global hide_error_dialogs 1
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
APP=app.papyrio.reader; RUN="$APP.test/androidx.test.runner.AndroidJUnitRunner"; T=app.okur.DeviceTest
pictures() { mkdir -p "shots/$1"; adb pull /sdcard/Android/data/$APP/files/. "shots/$1/" || true; adb shell rm -f "/sdcard/Android/data/$APP/files/*.png"; }
# Turkish: the phone's per-app language setting, then English and Spanish
adb shell cmd locale set-app-locales $APP --locales tr
timeout 900 adb shell am instrument -w -e class $T#t01_epubOpens,$T#t13_colors,$T#t25_notesOpenOverThePage,$T#t26_topOpensTheMenu,$T#t27_languageOfThePhone,$T#t28_storePictures,$T#t29_bookMap,$T#t30_placeFromAnotherDevice,$T#t31_pdfPageModes,$T#t32_anotherLanguage $RUN | tee result-tr.txt
adb logcat -d -s PLACES:I | tail -80
pictures tr
adb shell cmd locale set-app-locales $APP --locales en
timeout 900 adb shell am instrument -w -e class $T#t27_languageOfThePhone,$T#t28_storePictures $RUN | tee result-en.txt
pictures en
adb shell cmd locale set-app-locales $APP --locales es
timeout 900 adb shell am instrument -w -e class $T#t27_languageOfThePhone,$T#t28_storePictures $RUN | tee result-es.txt
pictures es
for L in tr en es; do for F in shots/$L/*.png; do mv "$F" "shots/$L-$(basename "$F")"; done; done; ls shots
grep -q "^OK (" result-tr.txt && grep -q "^OK (" result-en.txt && grep -q "^OK (" result-es.txt
