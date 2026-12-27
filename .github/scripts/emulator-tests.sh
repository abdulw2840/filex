#!/usr/bin/env bash
# Installs the debug app and its tests on the running emulator, runs them, and collects the results in out/.
set -u
mkdir -p out
adb shell getprop ro.build.version.release > out/android.txt
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set com.filex.app MANAGE_EXTERNAL_STORAGE allow
# "Pixel Launcher isn't responding" and the like: the emulator's own trouble, right across the screenshots. The setting is
# only looked at when the screen's configuration changes, so that's done too; and nobody needs the launcher here.
adb shell settings put global hide_error_dialogs 1
adb shell cmd uimode night yes; adb shell cmd uimode night no
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher
# Until all that has gone round: a screen that's opened too early is built again in the middle of a test.
sleep 8
adb logcat -c
ONLY=()
if [ -n "${TESTS:-}" ]; then ONLY=(-e class "$TESTS"); fi
timeout 1200 adb shell am instrument -w -r ${ONLY[@]+"${ONLY[@]}"} com.filex.app.test/androidx.test.runner.AndroidJUnitRunner > out/result.txt 2>&1
adb exec-out run-as com.filex.app tar -C files -cf - shots > out/shots.tar 2>/dev/null
adb logcat -d > out/logcat.txt 2>/dev/null
# "OK (12 tests)" is the only good ending; a crash or a failure prints something else.
if grep -qE '^OK \([0-9]+ tests?\)' out/result.txt; then
  grep -E '^OK ' out/result.txt
else
  echo "::error::Emulator tests failed"
  grep -vE '^INSTRUMENTATION_STATUS: (id|numtests|current)' out/result.txt | tail -150
  exit 1
fi
