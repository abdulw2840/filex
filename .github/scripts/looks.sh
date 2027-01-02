#!/usr/bin/env bash
# Takes pictures of filex's pages in the looks named in LOOKS, and collects them in out/.
set -u
mkdir -p out/shots

prepare() {
  # Blur behind windows is off on some emulators.
  adb shell settings put global disable_window_blurs 0
  adb shell wm disable-blur 0 || true
  # No lesson about leaving full screen over the video.
  adb shell settings put secure immersive_mode_confirmations confirmed
  if [ -n "${FONT:-}" ]; then adb shell settings put system font_scale "$FONT"; fi
  if [ -n "${SIZE:-}" ]; then adb shell wm size "$SIZE"; adb shell wm density "$DENSITY"; fi
  bash .github/scripts/emulator-setup.sh
  adb shell pm grant com.filex.app android.permission.POST_NOTIFICATIONS || true
}

# What's there so far, on top of what was fetched before.
pull() {
  timeout 60 adb exec-out run-as com.filex.app tar -C files -cf - shots > out/part.tar 2>/dev/null
  if [ -s out/part.tar ]; then tar -C out -xf out/part.tar 2>/dev/null; fi
  rm -f out/part.tar
}

# One look. Fails when the emulator doesn't answer any more: commands to one that died would wait forever.
tour() {
  timeout 1500 adb shell am instrument -w -r -e class com.filex.app.LooksTour -e looks "$1" -e pages "${PAGES:-all}" \
    com.filex.app.test/androidx.test.runner.AndroidJUnitRunner >> out/result.txt 2>&1 &
  local run=$! deaf=0 n=0
  while kill -0 $run 2>/dev/null; do
    sleep 10; n=$((n + 1))
    if timeout 20 adb shell true 2>/dev/null; then deaf=0; else deaf=$((deaf + 1)); fi
    if [ $deaf -ge 3 ]; then kill -9 $run 2>/dev/null; return 1; fi
    if [ $((n % 4)) -eq 0 ] && [ $deaf -eq 0 ]; then pull; fi
  done
  timeout 30 adb shell true 2>/dev/null || return 1
  pull
}

# Another emulator with the same disk. The tour goes on after the last page it finished there.
revive() {
  echo "the emulator died during $1" | tee -a out/result.txt
  pkill -9 -f qemu-system; sleep 3
  adb kill-server; adb start-server
  # shellcheck disable=SC2086
  nohup "$ANDROID_HOME/emulator/emulator" -port 5554 -avd test -no-snapshot $FLAGS >> out/emulator.txt 2>&1 &
  timeout 300 adb wait-for-device shell 'while [ -z "$(getprop sys.boot_completed)" ]; do sleep 1; done' || return 1
  sleep 10
  prepare
}

prepare
for look in ${LOOKS//,/ }; do
  for try in 1 2 3 4 5; do
    tour "$look" && break
    revive "$look" || break 2
  done
done
timeout 60 adb logcat -d -s LooksTour:W AndroidRuntime:E TestRunner:I > out/log.txt 2>/dev/null
find out/shots -name '*.jpg' | wc -l
tail -5 out/result.txt
