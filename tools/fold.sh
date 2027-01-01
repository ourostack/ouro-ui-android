#!/usr/bin/env bash
# Runs inside android-emulator-runner on CI, on a foldable: shuts and opens the phone while FoldTest listens.
set -uo pipefail
adb shell input keyevent KEYCODE_WAKEUP
adb shell svc power stayon true
adb shell wm dismiss-keyguard
adb shell dumpsys sensorservice | grep -i hinge || echo "no hinge is listed"
(while true; do for angle in 0 180; do adb emu sensor set hinge-angle0 $angle > /dev/null; sleep 6; done; done) &
folding=$!
./gradlew --no-daemon :ouro-app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=bot.ouro.ui.app.FoldTest
code=$?
kill "$folding"
results=(ouro-app/build/outputs/androidTest-results/connected/debug/*.xml)
grep -q 'tests="1".*skipped="0"' "${results[@]}" || { echo "::error::FoldTest didn't run"; cat "${results[@]}"; code=1; }
exit $code
