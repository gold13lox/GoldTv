#!/usr/bin/env bash
# Runs GoldTv on an Android TV emulator with a fake playlist and saves screenshots of each step.
set -u
exec 2>&1
# hard stop so the job can never hang
( sleep 1200; echo TIMEOUT; pkill -f 'http.server 8000'; kill -9 $$ ) </dev/null >/dev/null 2>&1 &
mkdir -p shots
N=0
shot() { N=$((N+1)); adb exec-out screencap -p > "shots/$(printf %02d $N)-$1.png"; echo "shot $N $1"; }
key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 0.6; done; }
# Go to a tab of the left menu by position (Home=1 … Live TV=5, Recordings=6, Settings=7).
tab() { key DPAD_LEFT DPAD_LEFT DPAD_LEFT DPAD_LEFT; for i in 1 2 3 4 5 6 7 8 9 10; do key DPAD_UP; done; for i in $(seq 1 "$1"); do key DPAD_DOWN; done; key DPAD_CENTER; }

(cd www && setsid nohup python3 -m http.server 8000 </dev/null >/dev/null 2>&1 &)
sleep 1; curl -sI -m 5 http://127.0.0.1:8000/test.m3u | head -1
adb reverse tcp:8000 tcp:8000
adb logcat -c || true
adb install -r GoldTv.apk
adb shell pm grant app.goldtv.tv android.permission.READ_EXTERNAL_STORAGE; adb shell pm grant app.goldtv.tv android.permission.WRITE_EXTERNAL_STORAGE
adb shell monkey -p app.goldtv.tv -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1
sleep 10; shot setup
adb forward tcp:8686 tcp:8686
curl -s -m 20 -o /dev/null -w "form post: %{http_code}\n" \
  --data-urlencode "type=m3u" --data-urlencode "name=Test" --data-urlencode "m3u=http://127.0.0.1:8000/test.m3u" \
  --data-urlencode "epg=" --data-urlencode "tmdb=" --data-urlencode "omdb=" http://127.0.0.1:8686/ || true
sleep 3; shot loading
sleep 75; shot profiles
key DPAD_CENTER; sleep 8; shot home
key DPAD_RIGHT; sleep 2; shot home-right
key DPAD_DOWN; sleep 2; shot home-down1
key DPAD_DOWN; sleep 2; shot home-down2

tab 3; sleep 6; shot movies
key DPAD_RIGHT; sleep 2; shot movies-right
key DPAD_DOWN; sleep 2; shot movies-down1
key DPAD_DOWN; sleep 2; shot movies-down2
key DPAD_DOWN; sleep 2; shot movies-down3

tab 5; sleep 1; shot live-1s
sleep 3; shot live-4s
sleep 6; shot live-10s
key DPAD_RIGHT; sleep 1; shot live-right
key DPAD_DOWN; sleep 1; shot live-down1
key DPAD_DOWN; sleep 1; shot live-down2
key DPAD_CENTER; sleep 2; shot live-ok-a
key DPAD_DOWN; sleep 1; shot live-down3
key DPAD_CENTER; sleep 2; shot live-ok-b
key DPAD_DOWN; sleep 1; key DPAD_CENTER; sleep 2; shot live-ok-c
key DPAD_RIGHT; sleep 2; shot live-chan-right
key DPAD_DOWN DPAD_DOWN; sleep 1; shot live-chan-down2
key DPAD_CENTER; sleep 9; shot live-preview
key DPAD_CENTER; sleep 10; shot live-fullscreen
key BACK; sleep 1; shot live-back-1s
sleep 3; shot live-back-4s
key DPAD_UP DPAD_UP DPAD_UP DPAD_UP; sleep 1; shot live-up-wrap

tab 6; sleep 3; shot recordings
tab 7; sleep 3; shot settings
adb shell input keyevent DPAD_RIGHT; sleep 1
# Settings -> profile: walk down to the Profiles card, press Edit, type in the name box, look around
for i in $(seq 1 40); do adb shell input keyevent DPAD_DOWN; sleep 0.25; done; sleep 1; shot settings-down40
for i in $(seq 1 12); do adb shell input keyevent DPAD_UP; sleep 0.25; done; sleep 1; shot settings-up12

# An update: the new version is installed over the running app, then opened a few times.
for n in 1 2 3 4; do
  adb install -r GoldTv.apk >/dev/null
  adb shell monkey -p app.goldtv.tv -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1
  sleep 6; shot update-open-$n
  adb shell pidof app.goldtv.tv > /dev/null && echo "open $n: running" | tee -a shots/update.txt || echo "open $n: NOT RUNNING" | tee -a shots/update.txt
  sleep 6
done
# Uninstall + reinstall (this is how the TV home icon gets refreshed): is the setup restored?
adb shell am force-stop app.goldtv.tv; sleep 2
adb shell uninstall app.goldtv.tv >/dev/null 2>&1 || adb uninstall app.goldtv.tv
adb install -r GoldTv.apk
adb shell pm grant app.goldtv.tv android.permission.READ_EXTERNAL_STORAGE; adb shell pm grant app.goldtv.tv android.permission.WRITE_EXTERNAL_STORAGE
adb shell monkey -p app.goldtv.tv -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1
sleep 12; shot reinstall-12s
adb shell ls -laR /sdcard/Music /sdcard/Download | tee shots/downloads.txt
# Cold start: how long until the app is usable again?
adb shell am force-stop app.goldtv.tv
adb shell am start -W -n app.goldtv.tv/app.reelbox.tv.MainActivity | grep -E "TotalTime|WaitTime" | tee shots/coldstart.txt
shot cold-0s; sleep 2; shot cold-2s; sleep 3; shot cold-5s; sleep 5; shot cold-10s

adb logcat -d -v time > shots/logcat.txt 2>/dev/null || true
grep -n "FATAL EXCEPTION" -A 25 shots/logcat.txt > shots/crashes.txt || echo "no crashes" > shots/crashes.txt
grep -i "ANR in\|Skipped [0-9]* frames" shots/logcat.txt | grep -v "( 13[0-9][0-9])" | tail -60 > shots/jank.txt || true
gzip -9 shots/logcat.txt
head -60 shots/crashes.txt
pkill -f 'http.server 8000' || true
exit 0
