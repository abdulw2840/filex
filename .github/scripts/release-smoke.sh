#!/usr/bin/env bash
# The release build (shrunken like the one people get), used through the screen the way a person would.
set -u
mkdir -p out
python3 -m pip install -q pymupdf
adb root; sleep 3; adb wait-for-device
adb install -r -g app/build/outputs/apk/release/app-release.apk || exit 1
adb shell appops set com.filex.app MANAGE_EXTERNAL_STORAGE allow
adb shell settings put system accelerometer_rotation 0
# The welcome tour has been seen.
U=$(adb shell stat -c %u /data/data/com.filex.app | tr -d '\r')
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" '<map><boolean name="done" value="true" /><boolean name="setupDoneShown" value="true" /></map>' > onboarding.xml
adb shell mkdir -p /data/data/com.filex.app/shared_prefs
adb push onboarding.xml /data/data/com.filex.app/shared_prefs/onboarding.xml
adb shell "chown -R $U:$U /data/data/com.filex.app/shared_prefs; chmod 771 /data/data/com.filex.app/shared_prefs; chmod 660 /data/data/com.filex.app/shared_prefs/onboarding.xml; restorecon -R /data/data/com.filex.app"
curl -sSfL --retry 6 --retry-all-errors -o paper.pdf https://raw.githubusercontent.com/mozilla/pdf.js/master/web/compressed.tracemonkey-pldi-09.pdf || exit 1
ls -la paper.pdf
adb push paper.pdf /sdcard/Download/paper.pdf
bash .github/scripts/emulator-calm.sh
python3 .github/scripts/release_smoke.py; r=$?
adb logcat -d > out/logcat.txt
if grep -A 25 "FATAL EXCEPTION" out/logcat.txt | grep -q "com.filex.app"; then echo "::error::filex crashed"; grep -A 25 "FATAL EXCEPTION" out/logcat.txt | head -60; exit 1; fi
exit $r
