#!/usr/bin/env bash
# Films a back gesture that is held halfway, on a page whose brain has back and on one where back leaves the app.
set -uxo pipefail
EV="${EV:-evidence}"; mkdir -p "$EV"
adb shell getprop ro.build.version.release | tee "$EV/android-version.txt"
sleep 30
adb shell svc power stayon true; adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard
adb shell settings put global window_animation_scale 1; adb shell settings put global transition_animation_scale 1; adb shell settings put global animator_duration_scale 1
adb shell settings put system show_touches 1
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
sleep 5
adb install -r samples/list/build/outputs/apk/debug/list-debug.apk
adb shell am start -W -n bot.ouro.list/.MainActivity; sleep 6
size=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); W=${size%x*}; H=${size#*x}
drag() {
  y=$((H * 45 / 100))
  adb shell "input motionevent DOWN 2 $y; for x in 40 90 150 210 270 330 390 450 520 600; do input motionevent MOVE \$x $y; done; sleep 2; input motionevent UP 600 $y"
}
adb shell uiautomator dump /sdcard/u.xml; adb pull /sdcard/u.xml "$EV/list.xml"
at() { python3 - "$1" "$EV/u.xml" <<'P'
import re,sys
for n in re.findall(r'<node[^>]*>',open(sys.argv[2]).read()):
    if sys.argv[1] in n:
        a,b,c,d=map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups()); print((a+c)//2,(b+d)//2); break
P
}
dump() { adb shell uiautomator dump /sdcard/u.xml > /dev/null; adb pull /sdcard/u.xml "$EV/u.xml" > /dev/null; }
dump; adb shell input tap $(at 'EditText'); sleep 2; adb shell input text Bread; sleep 2
dump; adb shell input tap $(at 'text="Add"'); sleep 3
adb shell cmd statusbar collapse; adb shell input keyevent KEYCODE_ESCAPE; sleep 1
dump; cp "$EV/u.xml" "$EV/before.xml"
adb exec-out screencap -p > "$EV/thing.png"
adb shell screenrecord --time-limit 60 --size 540x1200 --bit-rate 6000000 /sdcard/back.mp4 & rec=$!
sleep 3; drag; sleep 3
dump; cp "$EV/u.xml" "$EV/after-first.xml"; sleep 1
drag; sleep 4
adb shell dumpsys activity activities | grep -E "topResumedActivity" | tee "$EV/after-second.txt"
adb shell pkill -INT screenrecord; wait $rec; sleep 2
adb pull /sdcard/back.mp4 "$EV/back.mp4"
adb logcat -d | grep -iE "BackAnimation|CoreBackPreview" | tail -100 > "$EV/back.txt"
adb logcat -b crash -d | tail -80 > "$EV/crash.txt"
command -v ffmpeg > /dev/null || { sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg > /dev/null; }
ffmpeg -hide_banner -loglevel error -y -i "$EV/back.mp4" -vf "fps=2,scale=180:-1,tile=12x6" -frames:v 1 "$EV/sheet.png"
grep -q "Back goes to the list" "$EV/before.xml" && grep -q "Add to the list" "$EV/after-first.xml" && ! grep -q "bot.ouro.list" "$EV/after-second.txt"
