#!/usr/bin/env bash
set -uo pipefail
EV="${EV:-evidence}"; mkdir -p "$EV"
for _ in $(seq 1 60); do adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN > /dev/null 2>&1 && break; sleep 2; done
sleep 20
adb install -r -g "$RUNNER_TEMP/talkback.apk" > "$EV/install-talkback.txt" 2>&1
adb install -r samples/shop/build/outputs/apk/debug/shop-debug.apk > "$EV/install-shop.txt" 2>&1
adb shell pm list packages | grep -iE "talkback" > "$EV/packages.txt" 2>&1
adb shell pm list packages -f com.android.talkback >> "$EV/packages.txt" 2>&1
adb shell settings put secure tts_default_synth bot.ouro.shop
adb shell svc power stayon true; adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard
adb shell am start -W -n bot.ouro.shop/.MainActivity --es screen table > /dev/null
sleep 5
adb logcat -c
SVC=com.android.talkback/com.google.android.marvin.talkback.TalkBackService
adb shell settings put secure enabled_accessibility_services "$SVC:bot.ouro.shop/bot.ouro.shop.speech.SwipeService"
adb shell settings put secure accessibility_enabled 1
spoken() { adb logcat -d | grep OuroSpoken | sed 's/.*OuroSpoken: //'; }
sleep 45
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell am start -W -n bot.ouro.shop/.MainActivity --es screen table > /dev/null
sleep 5
# a UI dump switches TalkBack off and on, which is what makes it start speaking
adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; sleep 20
{ adb shell dumpsys window | grep -E "mCurrentFocus|mFocusedApp"; adb shell dumpsys activity activities | grep -E "topResumedActivity|ResumedActivity"; } > "$EV/focus.txt" 2>&1
focus() { # <case> <content-desc prefix>
  adb logcat -c
  adb shell am broadcast -a bot.ouro.shop.FOCUS -p bot.ouro.shop --es name "'$2'" > /dev/null; sleep 5
  spoken > "$EV/speech-$1.txt"; adb logcat -d | grep -E OuroFocus >> "$EV/focus-calls.txt"
}
# the toggle leaves focus on the header, so read it last, after focus has moved away
focus sorted Serves; focus row "Herb salad"; focus header Recipe
# TalkBack's own next and previous: a swipe the debug accessibility service dispatches, which TalkBack reads as a finger's
focus other "Herb salad"; focus start Recipe
swipe() { # <n> <next|previous>
  adb logcat -c; adb shell am broadcast -a bot.ouro.shop.SWIPE -p bot.ouro.shop --es dir "$2" > /dev/null; sleep 4
  spoken > "$EV/nav-$1.txt"; adb logcat -d | grep OuroSwipe >> "$EV/focus-calls.txt"
}
steps=(next next next next next previous previous)
for i in "${!steps[@]}"; do swipe "$((i + 1))" "${steps[$i]}"; done
# what TalkBack says as a dialog opens: one whose text box takes focus, and one it reads from the top
panel() { # <case> <button> [touch]: by keyboard unless touch, when nothing has focus as the panel opens
  adb shell am force-stop bot.ouro.shop; sleep 1
  adb shell am start -W -n bot.ouro.shop/.MainActivity --es screen overlays > /dev/null; sleep 6
  if [ "${3:-}" != touch ]; then adb shell input keyevent KEYCODE_TAB; sleep 2; fi
  adb logcat -c
  adb shell am broadcast -a bot.ouro.shop.FOCUS -p bot.ouro.shop --es click "'$2'" > /dev/null; sleep 6
  spoken > "$EV/speech-$1.txt"; adb logcat -d | grep -E OuroFocus >> "$EV/focus-calls.txt"
}
adb logcat -G 16M
pass=0; fail=0; extra=0
want="Edit recipe"$'\n'"Editing, Lemon orzo, Edit box, Title"$'\n'"Change the title and the notes."
for i in $(seq -w 1 100); do
  panel dialog "Edit recipe"
  adb logcat -d -v threadtime | gzip > "$EV/dialog-$i.log.gz"
  cp "$EV/speech-dialog.txt" "$EV/speech-dialog-$i.txt"
  if [ "$(head -3 "$EV/speech-dialog.txt")" = "$want" ]; then pass=$((pass + 1)); r=ok; else fail=$((fail + 1)); r=BAD; fi
  n=$(adb logcat -d | grep -c "TYPE_VIEW_FOCUSED.*ClassName: null" || true); extra=$((extra + n))
  echo "run $i $r extra=$n: $(head -3 "$EV/speech-dialog.txt" | paste -sd'|')"
done
echo "dialog case: $pass passed, $fail failed, $extra focus events from the window itself"
exit $((fail > 0))
panel dialog "Edit recipe"; panel confirm "Delete recipe"; panel confirm-touch "Delete recipe" touch; panel sheet "Save to cookbook"
adb shell am force-stop bot.ouro.shop; sleep 1
adb shell am start -W -n bot.ouro.shop/.MainActivity --es screen gallery > /dev/null; sleep 6
focus turn-turn "Size"
adjust() { # <case> <next|previous>
  adb logcat -c
  adb shell am broadcast -a bot.ouro.shop.FOCUS -p bot.ouro.shop --es adjust "$2" > /dev/null; sleep 4
  spoken > "$EV/speech-turn-$1.txt"; adb logcat -d | grep -E OuroFocus >> "$EV/focus-calls.txt"
}
adjust next next; adjust next-again next; adjust previous previous
# a screen an app draws from its tree: its button, and where the app moves the focus when a press takes that button away
adb shell am force-stop bot.ouro.shop; sleep 1
adb shell am start -W -n bot.ouro.shop/.MainActivity --es screen photos > /dev/null; sleep 6
focus screen-button "Delete 3 photos"
adb logcat -c
adb shell am broadcast -a bot.ouro.shop.FOCUS -p bot.ouro.shop --es click "'Delete 3 photos'" > /dev/null; sleep 6
spoken > "$EV/speech-screen-focus.txt"; adb logcat -d | grep -E OuroFocus >> "$EV/focus-calls.txt"
adb logcat -d | grep -iE "talkback|accessib" | cut -c1-240 > "$EV/tb-log.txt"
status=0
if grep -qE "no node|no root" "$EV/focus-calls.txt"; then echo "TalkBack focus hook found no node"; status=1; fi
check() { # <case> <expected phrase>
  if grep -qF "$2" "$EV/speech-$1.txt"; then echo "TalkBack case $1: PASS expected \"$2\""
  else echo "TalkBack case $1: FAIL expected \"$2\""; status=1; fi
}
check header "Recipe, Column heading"
check sorted "Serves, sorted descending"
check row "Herb salad, 10 min, 2, Row 3"
check screen-button "Delete 3 photos, Button"
check screen-focus "Undo, Button"
# the title is said first, and the description once, second or, when a text box takes focus, after that box
checkpanel() { # <case> <title> <description> [text box]
  if [ "$(head -"$([ -n "${4:-}" ] && echo 3 || echo 2)" "$EV/speech-$1.txt")" = "$2"$'\n'"${4:+$4$'\n'}$3" ] && [ "$(grep -cF "$3" "$EV/speech-$1.txt")" = 1 ]; then echo "TalkBack case $1: PASS expected \"$2\", ${4:+then \"$4\", }then \"$3\" once"
  else echo "TalkBack case $1: FAIL expected \"$2\", ${4:+then \"$4\", }then \"$3\" once"; status=1; fi
}
checkpanel dialog "Edit recipe" "Change the title and the notes." "Editing, Lemon orzo, Edit box, Title"
checkpanel confirm "Delete recipe?" "This can't be undone."
checkpanel confirm-touch "Delete recipe?" "This can't be undone."
checkpanel sheet "Save to cookbook" "It stays there until you take it out."
checkturn() { # <case> <expected selection>
  if [ "$(grep -cF "$2" "$EV/speech-turn-$1.txt")" = 1 ]; then echo "TalkBack Turn case $1: PASS expected \"$2\" once"
  else echo "TalkBack Turn case $1: FAIL expected \"$2\" once"; status=1; fi
}
checkturn turn "M, 3 of 7"
checkturn next "L, 4 of 7"
checkturn next-again "XL, 5 of 7"
checkturn previous "L, 4 of 7"
# reading order: header cells, then the rows, newest sort first
checknav() { # <n> <expected phrase>
  if grep -qF "$2" "$EV/nav-$1.txt"; then echo "TalkBack case swipe-$1 (${steps[$(($1 - 1))]}): PASS expected \"$2\""
  else echo "TalkBack case swipe-$1 (${steps[$(($1 - 1))]}): FAIL expected \"$2\""; status=1; fi
}
checknav 1 "Time, Column heading"
checknav 2 "Serves, sorted descending"
checknav 3 "Rye bread, 18 h, 8, Row 2"
checknav 4 "Herb salad, 10 min, 2, Row 3"
checknav 5 "Braised short ribs"
checknav 6 "Herb salad, 10 min, 2, Row 3"
checknav 7 "Rye bread, 18 h, 8, Row 2"
for f in header sorted row dialog confirm confirm-touch sheet screen-button screen-focus; do echo "== $f"; cat "$EV/speech-$f.txt"; done
adb logcat -d > "$EV/logcat-full.txt" 2>&1
adb shell dumpsys input | grep -iE "keyboard|Device [0-9-]+:" | head -30 > "$EV/a11y.txt"; adb shell dumpsys activity service com.android.talkback/com.google.android.marvin.talkback.TalkBackService | head -80 >> "$EV/a11y.txt"; adb shell dumpsys accessibility | head -30 >> "$EV/a11y.txt" 2>&1
exit $status
