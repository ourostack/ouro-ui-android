#!/usr/bin/env bash
# Runs inside android-emulator-runner on CI: the X-ray on the emulator, pictures of each screen, a short film of the ring turning,
# and what Android itself lists for the app's AppFunctions. Everything goes to $EV.
set -uo pipefail
EV="${EV:-evidence}"
mkdir -p "$EV"
adb shell getprop ro.build.version.release > "$EV/android-version.txt"
adb shell getprop ro.build.version.sdk >> "$EV/android-version.txt"
adb shell cmd app_function help > "$EV/cmd-app-function-help.txt" 2>&1 || true
# Booted is not settled: wait until the package manager and activity manager answer, then a little longer.
for _ in $(seq 1 60); do
  adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN > /dev/null 2>&1 && break
  sleep 2
done
sleep 20

# One module at a time: they share the one emulator.
./gradlew --no-parallel --continue :samples:shop:connectedDebugAndroidTest :ouro-app:connectedDebugAndroidTest :samples:list:connectedDebugAndroidTest
code=$?
# These film every frame and judge it at a pixel per 4 dp, so the screen has as many dp as before and a quarter of the pixels.
adb shell wm size 540x1200
adb shell wm density 210
./gradlew :ouro-feel:connectedDebugAndroidTest || code=$?
adb shell wm size reset
adb shell wm density reset
cp -r samples/shop/build/outputs/androidTest-results "$EV/" 2>/dev/null || true
cp -r samples/shop/build/reports/androidTests "$EV/" 2>/dev/null || true
find samples/shop/build/outputs/connected_android_test_additional_output -name list.android.json -exec cp {} "$EV/" \; 2>/dev/null || true
# The host and the list app, the same way: their results, and the pictures and frames the list's test drew.
for module in ouro-app ouro-feel samples/list; do
  mkdir -p "$EV/$module"
  cp -r "$module/build/outputs/androidTest-results" "$module/build/reports/androidTests" "$EV/$module/" 2>/dev/null || true
done
cp -r samples/list/build/outputs/connected_android_test_additional_output "$EV/samples/list/drawn" 2>/dev/null || true
# A run where Android fell over before any test started passes Gradle with zero tests; that is not a pass.
for module in samples/shop ouro-app ouro-feel samples/list; do
  ran=$(grep -ho 'tests="[0-9]*"' "$module"/build/outputs/androidTest-results/connected/debug/*.xml 2>/dev/null | head -1 | tr -dc 0-9)
  if [ "${ran:-0}" -eq 0 ]; then echo "::error::$module ran no tests on the emulator"; code=1; fi
done

adb install -r samples/shop/build/outputs/apk/debug/shop-debug.apk
# Android indexes a newly installed app's AppFunctions in the background; wait up to two minutes for them.
for _ in $(seq 1 24); do
  adb shell cmd app_function list-app-functions --package bot.ouro.shop > "$EV/cmd-app-function-list.txt" 2>&1 || true
  grep -q addShoppingListItem "$EV/cmd-app-function-list.txt" && break
  sleep 5
done
adb shell dumpsys app_function > "$EV/dumpsys-app-function.txt" 2>&1 || true

# The test image boots with the screen off, which photographs black: wake it, keep it on, and drop the keyguard.
adb shell svc power stayon true
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell dumpsys power | grep -iE "wakefulness|mWakefulness" > "$EV/power.txt" 2>&1 || true

shot() {
  local name="$1"; shift
  adb shell am force-stop bot.ouro.shop
  adb shell run-as bot.ouro.shop rm -f files/photo.png
  adb shell am start -W -n bot.ouro.shop/.MainActivity --ez photo true "$@" > /dev/null
  # The app puts the picture there whole, once it is drawn.
  for _ in $(seq 1 60); do
    adb shell run-as bot.ouro.shop ls files/photo.png > /dev/null 2>&1 && break
    sleep 0.25
  done
  # The app draws its own window: the host has no screenshot of the test image, and screencap aborts in it.
  adb exec-out run-as bot.ouro.shop cat files/photo.png > "$EV/$name.png"
  [ "$(head -c 4 "$EV/$name.png" | tail -c 3)" = "PNG" ] || echo "::warning::no picture of $name"
}
shot shop-light --ez dark false
shot gallery-light --es screen gallery --ez dark false --ez contrast false
shot gallery-dark --es screen gallery --ez dark true --ez contrast false
shot gallery-contrast --es screen gallery --ez dark false --ez contrast true
shot gallery-contrast-dark --es screen gallery --ez dark true --ez contrast true
shot gallery-cookbook --es screen gallery --es theme cookbook --ez dark false
shot agent-console --es screen agent --ez dark false
shot composed-light --es screen composed --ez dark false --ez contrast false
shot composed-dark --es screen composed --ez dark true --ez contrast false
shot list-light --es screen list --ez dark false --ez contrast false
shot a2ui-light --es screen a2ui --ez dark false --ez contrast false
adb shell settings put system font_scale 2.0
shot gallery-large-text --es screen gallery --ez dark false --ez contrast false
adb shell settings put system font_scale 1.0
# RingFilmTest saves what the app drew on each frame, as real touches turned the ring: screenrecord can't film the test image.
film=$(find samples/shop/build/outputs/connected_android_test_additional_output -name ring-film.txt | head -1)
# CI has been installing ffmpeg since before the emulator started; this waits for that to end.
[ -z "${RUNNER_TEMP:-}" ] || flock "$RUNNER_TEMP/ffmpeg.lock" true
command -v ffmpeg > /dev/null || { sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg > /dev/null; }
if [ -n "$film" ] && ffmpeg -hide_banner -loglevel error -y -f concat -safe 0 -i "$film" -vf "fps=60,pad=ceil(iw/2)*2:ceil(ih/2)*2" -c:v libx264 -pix_fmt yuv420p "$EV/ring.mp4"; then
  cp "$film" "$EV/ring-film.txt"
else
  echo "::error::there is no film of the ring turning on the CI emulator"
  code=1
fi
adb logcat -d | grep -iE "appfunction|appsearch.*(index|app_?fun)" | tail -300 > "$EV/logcat-appfunctions.txt" || true
adb logcat -b crash -d > "$EV/logcat-crash.txt" 2>&1 || true
exit $code
