#!/usr/bin/env bash
# Installs the debug app and its tests on the running emulator, runs them, and collects the results in out/.
set -u
mkdir -p out
bash .github/scripts/emulator-setup.sh
ONLY=()
if [ -n "${TESTS:-}" ]; then ONLY=(-e class "$TESTS"); fi
run() { timeout 1200 adb shell am instrument -w -r ${ONLY[@]+"${ONLY[@]}"} com.filex.app.test/androidx.test.runner.AndroidJUnitRunner > out/result.txt 2>&1; }
run
# Ended by the system before the first test began: once more. A crash in a test isn't tried again.
if ! grep -q 'INSTRUMENTATION_STATUS: class' out/result.txt; then cp out/result.txt out/result-0.txt; sleep 30; run; fi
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
