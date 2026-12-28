#!/usr/bin/env bash
# Keeps the emulator's own trouble out of the way, and waits until it has really finished starting.
# "Pixel Launcher isn't responding" and the like come right across what's being tested. The setting is only looked at when
# the screen's configuration changes, so that's done too; and nobody needs the launcher here.
adb shell settings put global hide_error_dialogs 1
adb shell cmd uimode night yes; adb shell cmd uimode night no
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher
# The same goes for the search app: on Android 8 it keeps crashing, and its message stays on top of everything.
adb shell pm disable-user --user 0 com.google.android.googlequicksearchbox || true
# Until all that has gone round: a screen that's opened too early is built again in the middle of a test.
sleep 8
# A system that has only just started is busy with itself for a while, and gives up on apps that don't get to begin.
for i in $(seq 1 15); do
  # How much of the processor was in use during four seconds, in percent.
  busy=$(adb shell 'read n a b c d e f g h r < /proc/stat; sleep 4; read n A B C D E F G H r < /proc/stat; i=$((D+E-d-e)); t=$((A+B+C+D+E+F+G+H-a-b-c-d-e-f-g-h)); echo $((100-100*i/t))' | tr -d '\r')
  [ "${busy:-100}" -lt 35 ] && break
done
echo "$busy % busy after $i rounds"
adb shell top -b -n 1 -m 6 2>/dev/null | tail -7 || true
adb logcat -c
