#!/usr/bin/env bash
# Gets the running emulator ready: the debug app and its tests installed, nothing of the system's own in the way.
adb shell getprop ro.build.version.release > out/android.txt
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set com.filex.app MANAGE_EXTERNAL_STORAGE allow
# "Pixel Launcher isn't responding" and the like: the emulator's own trouble, right across the screenshots. The setting is
# only looked at when the screen's configuration changes, so that's done too; and nobody needs the launcher here.
adb shell settings put global hide_error_dialogs 1
adb shell cmd uimode night yes; adb shell cmd uimode night no
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher
# The same goes for the search app: on Android 8 it keeps crashing, and its message stays on top of everything.
adb shell pm disable-user --user 0 com.google.android.googlequicksearchbox || true
# Until all that has gone round: a screen that's opened too early is built again in the middle of a test.
sleep 8
# A system that has only just started is busy with itself for a while, and gives up on apps that don't get to begin.
for i in $(seq 1 40); do
  load=$(adb shell cut -d. -f1 /proc/loadavg | tr -d '\r')
  [ "${load:-99}" -lt 4 ] && break
  sleep 5
done
echo "load $load after $i rounds"
adb logcat -c
