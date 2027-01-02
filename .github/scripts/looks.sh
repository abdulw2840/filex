#!/usr/bin/env bash
# Takes pictures of filex's pages in the looks named in LOOKS, and collects them in out/.
set -u
mkdir -p out
# Blur behind windows is off on some emulators.
adb shell settings put global disable_window_blurs 0
adb shell wm disable-blur 0 || true
if [ -n "${FONT:-}" ]; then adb shell settings put system font_scale "$FONT"; fi
if [ -n "${SIZE:-}" ]; then adb shell wm size "$SIZE"; adb shell wm density "$DENSITY"; fi
# A tidy status bar: always the same clock, no notifications.
adb shell settings put global sysui_demo_allowed 1
bash .github/scripts/emulator-setup.sh
adb shell am broadcast -a com.android.systemui.demo -e command enter > /dev/null
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 0930 > /dev/null
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false > /dev/null
adb shell pm grant com.filex.app android.permission.POST_NOTIFICATIONS || true
timeout 1500 adb shell am instrument -w -r -e class com.filex.app.LooksTour -e looks "$LOOKS" -e pages "${PAGES:-all}" \
  com.filex.app.test/androidx.test.runner.AndroidJUnitRunner > out/result.txt 2>&1
adb exec-out run-as com.filex.app tar -C files -cf - shots > out/shots.tar 2>/dev/null
mkdir -p out/shots && tar -C out -xf out/shots.tar && rm out/shots.tar
adb logcat -d -s LooksTour:W AndroidRuntime:E TestRunner:I > out/log.txt 2>/dev/null
find out/shots -name '*.jpg' | wc -l
tail -5 out/result.txt
