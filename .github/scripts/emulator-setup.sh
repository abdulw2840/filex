#!/usr/bin/env bash
# Gets the running emulator ready: the debug app and its tests installed, nothing of the system's own in the way.
adb shell getprop ro.build.version.release > out/android.txt
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set com.filex.app MANAGE_EXTERNAL_STORAGE allow
bash .github/scripts/emulator-calm.sh
