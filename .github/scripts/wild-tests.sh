#!/usr/bin/env bash
# Live editing with several hundred odd PDFs: the test files of Mozilla's pdf.js, one part of them ($SHARD of $SHARDS).
# A file that takes the whole app down (Android's own PDF library can crash) is noted, and the rest goes on after it.
set -u
mkdir -p out wild
git clone -q --depth 1 --filter=blob:none --sparse https://github.com/mozilla/pdf.js pdfjs
git -C pdfjs sparse-checkout set test/pdfs
ls pdfjs/test/pdfs/*.pdf | awk -v n="$SHARDS" -v k="$SHARD" 'NR % n == k' | xargs cp -t wild/
ls wild | sort > out/files.txt
wc -l < out/files.txt
bash .github/scripts/emulator-setup.sh
adb push wild/. /sdcard/Download/filex-wild/ | tail -1
for i in $(seq 1 60); do
  timeout 1500 adb shell am instrument -w -r -e class com.filex.app.LiveWildTest com.filex.app.test/androidx.test.runner.AndroidJUnitRunner > out/result.txt 2>&1
  grep -qE '^OK \(' out/result.txt && break
done
adb exec-out run-as com.filex.app tar -C files -cf - shots > out/shots.tar 2>/dev/null
adb logcat -d > out/logcat.txt 2>/dev/null
tar -xOf out/shots.tar shots/begun.txt | sort > out/begun.txt
tar -xOf out/shots.tar shots/wild.txt | sort > out/wild.txt
cut -f1 out/wild.txt | sort > out/ended.txt
echo "begun $(wc -l < out/begun.txt), ended $(wc -l < out/ended.txt)"
echo "took the app down:"; comm -23 out/begun.txt out/ended.txt | tee out/crashed.txt
echo "failed:"; grep -P '\t(FAILED|TOO SLOW|HANGS)' out/wild.txt
[ "$(wc -l < out/begun.txt)" = "$(wc -l < out/files.txt)" ]
