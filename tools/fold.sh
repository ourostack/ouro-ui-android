#!/usr/bin/env bash
# Runs inside android-emulator-runner on CI, on a foldable: shuts, half opens and opens the phone while FoldTest listens.
set -uo pipefail
adb shell input keyevent KEYCODE_WAKEUP
adb shell svc power stayon true
adb shell wm dismiss-keyguard
adb shell dumpsys sensorservice | grep -i hinge || echo "no hinge is listed"
(while true; do for angle in 0 90 180; do adb emu sensor set hinge-angle0 $angle > /dev/null; sleep 10; done; done) &
folding=$!
./gradlew --no-daemon :ouro-app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=bot.ouro.ui.app.FoldTest
code=$?
kill "$folding"
results=(ouro-app/build/outputs/androidTest-results/connected/debug/*.xml)
# One of its two tests is for a phone with no hinge, and only that one is skipped here.
grep -q 'tests="2".*skipped="1"' "${results[@]}" || { echo "::error::FoldTest didn't run on a hinge"; cat "${results[@]}"; code=1; }
exit $code
