#!/usr/bin/env bash
# Runs GoldTv on an Android TV emulator with a fake playlist and saves screenshots of each step.
set -u
mkdir -p shots
N=0
shot() { N=$((N+1)); adb exec-out screencap -p > "shots/$(printf %02d $N)-$1.png"; echo "shot $N $1"; }
key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 0.7; done; }
adb logcat -c || true
adb install -r GoldTv.apk
adb shell monkey -p app.goldtv.tv -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1
sleep 10; shot setup
adb forward tcp:8686 tcp:8686
curl -s -m 20 -o /dev/null -w "form post: %{http_code}\n" \
  --data-urlencode "type=m3u" --data-urlencode "name=Test" --data-urlencode "m3u=http://10.0.2.2:8000/test.m3u" \
  --data-urlencode "epg=" --data-urlencode "tmdb=" --data-urlencode "omdb=" http://127.0.0.1:8686/ || true
sleep 5; shot loading
sleep 30; shot after-load
key DPAD_CENTER; sleep 4; shot after-ok
sleep 6; shot home
# Walk down the left menu, one screenshot per step (tabs may open on focus or on OK).
for i in 1 2 3 4; do key DPAD_DOWN; sleep 2; shot "menu-down-$i"; done
key DPAD_CENTER; sleep 6; shot "menu-ok"
key DPAD_RIGHT; sleep 3; shot "right-1"
for i in 1 2 3; do key DPAD_DOWN; sleep 1; done; shot "down-3"
key DPAD_CENTER; sleep 3; shot "ok-1"
key DPAD_DOWN DPAD_DOWN; sleep 1; shot "down-2"
key DPAD_CENTER; sleep 3; shot "ok-2"
key DPAD_RIGHT; sleep 2; shot "right-2"
key DPAD_DOWN DPAD_DOWN; sleep 1; shot "chan-down"
key DPAD_CENTER; sleep 8; shot "chan-ok-preview"
key DPAD_CENTER; sleep 10; shot "chan-ok-fullscreen"
key BACK; sleep 3; shot "back-from-fullscreen"
key BACK; sleep 2; shot "back-2"
key BACK; sleep 2; shot "back-3"
adb logcat -d -v time > shots/logcat.txt 2>/dev/null || true
grep -n "FATAL EXCEPTION" -A 25 shots/logcat.txt > shots/crashes.txt || echo "no crashes" > shots/crashes.txt
grep -i "ANR in\|Skipped [0-9]* frames" shots/logcat.txt | tail -40 > shots/jank.txt || true
head -60 shots/crashes.txt
