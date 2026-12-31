#!/usr/bin/env bash
# try.sh APK OUT_DIR API WIDTH HEIGHT DENSITY
# Starts an emulator, installs the app and uses it the way a person would: opens every page, gets real notifications with the
# screen on, locked and off, turns the device, and keeps screenshots. Fails if the app crashes or an effect doesn't show or doesn't end.
set -euo pipefail
apk=$1 out=$2 api=$3 w=$4 h=$5 dpi=$6
id=io.github.aimatochysia.iris bad=0
mkdir -p "$out"
sdk=$ANDROID_HOME; export PATH="$sdk/platform-tools:$sdk/emulator:$sdk/cmdline-tools/latest/bin:$PATH"
export ANDROID_AVD_HOME=$(mktemp -d) # avdmanager and the emulator look in different places by default

image="system-images;android-$api;google_apis;x86_64"
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules > /dev/null
sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm
(yes || true) | sdkmanager --licenses > /dev/null 2>&1 || true
sdkmanager "$image" emulator platform-tools > /dev/null
echo no | avdmanager create avd -n try -k "$image" --force > /dev/null
printf 'hw.lcd.width=%s\nhw.lcd.height=%s\nhw.lcd.density=%s\nhw.ramSize=3072\nhw.keyboard=yes\ndisk.dataPartition.size=4G\n' "$w" "$h" "$dpi" >> "$ANDROID_AVD_HOME/try.avd/config.ini"
emulator -avd try -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect > "$out/emulator.txt" 2>&1 &
emulator=$!
for i in $(seq 100); do
  [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" != 1 ] || break
  kill -0 $emulator 2> /dev/null && [ "$i" != 100 ] || { echo "::error::The emulator did not start"; tail -n 30 "$out/emulator.txt"; exit 1; }
  sleep 3
done
sleep 10

sh() { adb shell "$@" < /dev/null; }
shot() { adb exec-out screencap -p > "$out/$1.png"; }
ok() { echo "ok    $1"; }
no() { echo "::error::$1"; bad=1; }
drawing() { sh dumpsys window windows | grep -cE 'Window #[0-9]+ Window\{[0-9a-f]+ u0 Iris\}' || true; }
awake() { sh dumpsys power | grep -oE 'mWakefulness=[A-Za-z]+' | cut -d= -f2; }
notify() { sh "cmd notification post -S bigtext -t '$2' '$1' '$3'" > /dev/null; }
# taps the thing with this text; looking the text up pauses accessibility services for a moment, so it is only used inside the app
tap() {
  local at; for _ in 1 2 3; do
    sh uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || true
    at=$(adb exec-out cat /sdcard/ui.xml | python3 -c '
import re,sys
want=sys.argv[1]
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    if f"text=\"{want}\"" in n or f"content-desc=\"{want}\"" in n:
        a,b,c,d=map(int,re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"",n).groups()); print((a+c)//2,(b+d)//2); break' "$1") || true
    [ -n "$at" ] && { sh input tap $at; sleep 1.5; return; }; sleep 1
  done; no "could not find \"$1\" on the screen"
}
# played NAME: something is drawn soon after a notification, and is gone again a while later
played() {
  sleep 2.5; shot "$1"; local n; n=$(drawing)
  if [ "$n" -gt 0 ]; then ok "$1: drawn ($n windows)"; else no "$1: nothing was drawn"; fi
  sleep 14; n=$(drawing); if [ "$n" = 0 ]; then ok "$1: gone again"; else no "$1: still on the screen after 16 seconds"; fi
}

adb install -r "$apk" > /dev/null
adb logcat -c || true
sh wm density "$dpi"; sh settings put system accelerometer_rotation 0; sh settings put system screen_off_timeout 600000
sh am start -W -n "$id/$id.MainActivity" | grep -E 'TotalTime|Status'; sleep 4; shot 01-first-start

sh cmd notification allow_listener "$id/$id.Listener"
sh settings put secure enabled_accessibility_services "$id/$id.Access"; sh settings put secure accessibility_enabled 1
sh pm grant "$id" android.permission.WRITE_SECURE_SETTINGS
[ "$api" -lt 33 ] || sh pm grant "$id" android.permission.POST_NOTIFICATIONS
sh dumpsys deviceidle whitelist "+$id" > /dev/null
tap Setup; shot 02-setup
tap 'Silence them'; [ "$(sh settings get global heads_up_notifications_enabled)" = 0 ] && ok 'stock pop-ups are off' || no 'stock pop-ups stayed on'
tap Scenes; sleep 3; shot 03-scenes
tap Edit; shot 04-edit; sh input swipe $((w * 3 / 4)) $((h * 9 / 10)) $((w * 3 / 4)) $((h * 11 / 20)) 300; sleep 1; shot 05-edit-more
tap Rules; shot 06-rules
sh settings put system user_rotation 1; sleep 4; shot 07-rules-turned; tap Scenes; sleep 2; shot 08-scenes-turned; sh settings put system user_rotation 0; sleep 3

sh input keyevent KEYCODE_HOME; sleep 4 # the accessibility service comes back after the lookups above
notify a Maya 'Are you close? We got the table by the window.'; played 10-home
notify b Office 'This is urgent, please call'; played 11-urgent
sh settings put system user_rotation 1; sleep 3; notify c Leo 'See you at eight'; played 12-turned; sh settings put system user_rotation 0; sleep 2
notify d Ana 'Turning while it plays'; sleep 1.5; sh settings put system user_rotation 1; sleep 2; shot 13-turned-while-playing; sleep 14; sh settings put system user_rotation 0; sleep 2

sh locksettings set-pin 1234 > /dev/null; sh input keyevent KEYCODE_SLEEP; sleep 2; sh input keyevent KEYCODE_WAKEUP; sleep 2
notify e Maya 'A secret on the lock screen'; played 14-locked
if [ "$w" -lt "$h" ]; then # off by default on tablets
  sh input keyevent KEYCODE_SLEEP; sleep 3; echo "before: $(awake)"
  notify f Maya 'With the screen off'; played 15-screen-off
  sleep 2; now=$(awake); [ "$now" = Awake ] && no 'the screen stayed on after a screen-off effect' || ok "screen off again: $now"
fi
sh input keyevent KEYCODE_WAKEUP; sh locksettings clear --old 1234 > /dev/null; sh input keyevent KEYCODE_MENU; sleep 1

sh dumpsys meminfo "$id" > "$out/memory.txt" || true
adb logcat -d > "$out/logcat.txt"
if grep -A 25 -E "FATAL EXCEPTION|ANR in $id" "$out/logcat.txt" | grep -q "$id"; then grep -A 25 -E "FATAL EXCEPTION|ANR in $id" "$out/logcat.txt" | head -60; no 'the app crashed'; else ok 'no crash'; fi
grep -E ' [EWI] Iris ' "$out/logcat.txt" | sort | uniq -c | head -30 || true
adb emu kill > /dev/null 2>&1 || true
exit $bad
