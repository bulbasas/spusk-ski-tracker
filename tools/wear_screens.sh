#!/usr/bin/env bash
# Opens every page of the watch app in a running Wear OS emulator with made-up numbers, checks what is
# written on it and takes a picture.
#
#   tools/wear_screens.sh <release.apk> <debug.apk> <output folder>
#
# The pages are shown by the release build, as the owner will install it. The tile needs a debuggable app.
set -u
export LC_ALL=C.UTF-8

release=$1
debug=$2
out=$3
mkdir -p "$out"
activity=app.spusk/app.spusk.wear.MainActivity
failed=0

adb wait-for-device
adb shell settings put global stay_on_while_plugged_in 7
adb shell settings put system screen_off_timeout 600000
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm size | tee "$out/screen.txt"
adb shell getprop ro.build.version.release | tee -a "$out/screen.txt"

sleep 20 # the first minute of a watch belongs to its own windows
adb install -r -g "$release" || { echo "::error::The release build of the watch app is not installed"; exit 1; }

# name, demo, page, then the texts that must be on the screen
shot() {
  local name=$1 demo=$2 page=$3
  shift 3
  local try
  # A watch that has just booted may put its own screens over the app: then the page is opened again.
  for try in 1 2 3 4; do
    adb shell am force-stop app.spusk
    adb shell input keyevent KEYCODE_WAKEUP
    adb shell am start -W -n "$activity" --es demo "$demo" --ei page "$page" > /dev/null
    sleep 5
    adb exec-out screencap -p > "$out/$name.png"
    adb shell uiautomator dump /sdcard/window.xml > /dev/null 2>&1
    adb exec-out cat /sdcard/window.xml > "$out/$name.xml" 2> /dev/null
    grep -qF -- "$1" "$out/$name.xml" && break
    sleep 5
  done
  local text
  for text in "$@"; do
    if grep -qF -- "$text" "$out/$name.xml"; then
      echo "$name: «$text»"
    else
      echo "::error::$name: no «$text» on the screen"
      failed=1
    fi
  done
}

shot 01-speed-live    live    0 "Спуск 3" "47,3" "км/ч"
shot 02-speed-lost    lost    0 "Подъём" "нет связи"
shot 03-run           run     1 "Спуск 3" "52,6" "38,1" "за день 61,0"
shot 04-turns         turns   2 "Спуск 3" "24 поворота"
shot 05-idle          idle    0 "Начните запись на телефоне" "Запись на часах"
shot 06-idle-no-runs  idle    1 "Спусков ещё не было"
shot 07-after         after   1 "52,6" "38,1"
shot 08-own-speed     own     0 "Спуск 3" "47,3" "часы"
shot 09-own-gps       gps     0 "Ищу GPS"
shot 10-own-stop      stop    3 "Остановить"
shot 11-ambient       ambient 0 "52,6" "38,1"

adb logcat -d -t 2000 > "$out/logcat.txt" 2>&1
if adb logcat -d | grep -q "FATAL EXCEPTION"; then
  echo "::error::The watch app crashed, see logcat.txt"
  failed=1
fi

# The tile, with the run that the pages above have left. A picture only: the emulator may refuse it.
adb shell am force-stop app.spusk
adb install -r -g "$debug" && {
  adb shell am start -W -n "$activity" --es demo run > /dev/null
  sleep 3
  adb shell input keyevent KEYCODE_HOME
  sleep 2
  adb shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE --es operation add-tile \
    --ecn component app.spusk/app.spusk.wear.RunTileService | tee "$out/tile.txt"
  sleep 2
  adb shell am broadcast -a com.google.android.wearable.app.DEBUG_SYSUI --es operation show-tile --ei index 0 \
    | tee -a "$out/tile.txt"
  sleep 6
  adb exec-out screencap -p > "$out/12-tile.png"
} || echo "::warning::No picture of the tile"

exit $failed
