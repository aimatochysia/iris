#!/usr/bin/env bash
# try.sh APK OUT_DIR API WIDTH HEIGHT DENSITY
# Starts an emulator, installs the app and uses it the way a person would: opens every page, gets real notifications with the
# screen on, locked and off, turns the device, and keeps screenshots. Fails if the app crashes or an effect doesn't show or doesn't end.
set -euo pipefail
apk=$1 out=$2 api=$3 w=$4 h=$5 dpi=$6
id=io.github.aimatochysia.iris bad=0 button=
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
# send TITLE TEXT [KEY...]: a notification, after pressing these keys. Android 9 can't post one from the shell, so there the app's own test button does it
send() {
  local title=$1 text=$2 key; shift 2
  if [ "$api" -lt 29 ]; then sh am start -n "$id/$id.MainActivity" > /dev/null; sleep 2; button=${button:-$(where 'Test in 5 seconds')}; sh input tap $button; sleep 1; fi
  for key in "$@"; do sh input keyevent "$key"; sleep 1; done
  [ "$api" -lt 29 ] || { sleep 2; sh "cmd notification post -S bigtext -t '$title' 't$RANDOM' '$text'" > /dev/null; }
}
# where TEXT: the middle of the thing with this text. Looking pauses accessibility services for a moment, so it is only used inside the app
where() {
  # it gives up when the screen never holds still, which is not the same as the text not being there
  sh 'for i in 1 2 3 4 5; do rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml; [ ! -s /sdcard/ui.xml ] || break; sleep 1; done' > /dev/null 2>&1 || true
  adb exec-out cat /sdcard/ui.xml | python3 -c '
import re, sys
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    if any(f"{k}=\"{t}\"" in n for k in ("text", "content-desc") for t in (sys.argv[1], sys.argv[1].upper())): # buttons in dialogs are in capitals
        a, b, c, d = map(int, re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n).groups()); print((a + c) // 2, (b + d) // 2); break' "$1" || true
}
tap() {
  local at; for _ in 1 2 3 4; do at=$(where "$1"); [ -z "$at" ] || { sh input tap $at; sleep 1.5; return; }; sleep 1; done
  no "could not find \"$1\" on the screen, only: $(adb exec-out cat /sdcard/ui.xml | grep -oE '(text|content-desc)="[^"]+"' | cut -d'"' -f2 | head -n 40 | paste -sd'|')"
}
# reach TEXT: scrolls down until this is well on the screen
reach() {
  local at; for _ in 1 2 3 4 5 6; do at=$(where "$1"); [ -z "$at" ] || [ "${at#* }" -gt $((h * 3 / 4)) ] || return 0
    sh input swipe $((w * 3 / 4)) $((h * 9 / 10)) $((w * 3 / 4)) $((h * 11 / 20)) 600; sleep 1; done
}
# played NAME: something is drawn soon, and is gone again a while later
played() {
  local i n=0; for i in $(seq 20); do n=$(drawing); [ "$n" = 0 ] || break; sleep .5; done
  if [ "$n" = 0 ]; then no "$1: nothing was drawn"; shot "$1"; return; fi
  sleep 2; shot "$1"; ok "$1: drawn"
  for i in $(seq 30); do n=$(drawing); [ "$n" != 0 ] || { ok "$1: gone again"; return; }; sleep .5; done; no "$1: still on the screen"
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
tap 'Pixel clouds'; at=$(where 'Play full screen'); sleep 4; sh input tap $at; played 03-pixel-clouds; tap 'Drifting clouds' # the service needs a moment after a lookup
if [ "$api" -ge 29 ]; then # Android 9 hides dialogs from lookups
  tap 'Pixel clouds'; tap 'Use for all'; shot 03-use-for-all; tap 'Use it'; shot 03-used
  [ -n "$(where 'Plays for all, except special cases')" ] && ok 'one scene for all notifications' || no 'the scene was not used for all'; tap 'Drifting clouds'
fi
tap Edit; shot 04-edit; reach 'Add a layer'; tap 'Add a layer'; tap 'Surprise me'
for _ in 1 2 3; do sh input swipe $((w * 3 / 4)) $((h / 2)) $((w * 3 / 4)) $((h * 19 / 20)) 150; done; sleep 1; tap Undo; tap Undo
[ -n "$(where 'Opacity, 100%')" ] && ok 'scrolling leaves the sliders alone' || no 'scrolling moved a slider'
reach 'Add images'; shot 05-edit-more
# a picture of the user's own: a red ring on a see-through ground
python3 - "$out/cloud.png" << 'PNG'
import struct, sys, zlib
w, h = 400, 300; ring = lambda x, y: 60 ** 2 < (x - 200) ** 2 + (y - 150) ** 2 < 110 ** 2
rows = b''.join(b'\0' + b''.join(b'\xff\x30\x30\xff' if ring(x, y) else bytes(4) for x in range(w)) for y in range(h))
part = lambda t, d: struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d))
open(sys.argv[1], 'wb').write(b'\x89PNG\r\n\x1a\n' + part(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)) + part(b'IDAT', zlib.compress(rows)) + part(b'IEND', b''))
PNG
adb push "$out/cloud.png" /sdcard/Download/cloud.png > /dev/null; rm "$out/cloud.png"
if [ "$api" -ge 30 ]; then sh content call --uri content://media --method scan_volume --arg external_primary > /dev/null
else sh am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/cloud.png > /dev/null; fi; sleep 2
tap 'Add images'; sleep 3; shot 05-picker
x=$((80 * dpi / 160)) y=$((254 * dpi / 160)) # the first picture in Android's file picker, which has no text to look for on every version
for way in finger tap keys; do # Android 11's picker ignores "input tap", because it doesn't say that it is a finger
  case $way in
    finger) adb emu event mouse $x $y 0 1 > /dev/null; sleep .1; adb emu event mouse $x $y 0 0 > /dev/null ;;
    tap) sh input tap $x $y ;;
    keys) sh input keyevent KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN KEYCODE_ENTER ;;
  esac
  sleep 3; at=$(where 'Your picture'); [ -z "$at" ] || { echo "picked with: $way"; break; }
done
[ -n "$at" ] && ok 'own picture added' || no 'the picture was not added'; shot 05-own-picture
tap Rules; shot 06-rules
sh settings put system user_rotation 1; sleep 4; shot 07-rules-turned; tap Scenes; sleep 2; shot 08-scenes-turned; sh settings put system user_rotation 0; sleep 3

sh input keyevent KEYCODE_HOME; sleep 4 # the accessibility service comes back after the lookups above
send Maya 'Are you close? We got the table by the window.' KEYCODE_HOME; played 10-home
if [ "$api" -ge 29 ]; then
  send Office 'This is urgent, please call'; played 11-urgent
  sh settings put system user_rotation 1; sleep 3; send Leo 'See you at eight'; played 12-turned; sh settings put system user_rotation 0; sleep 2
  send Ana 'Turning while it plays'; sleep 2; sh settings put system user_rotation 1; played 13-turned-while-playing; sh settings put system user_rotation 0; sleep 2
fi
if [ "$w" -lt "$h" ]; then # off by default on tablets
  send Maya 'With the screen off' KEYCODE_SLEEP; played 14-screen-off
  sleep 2; now=$(awake); [ "$now" = Awake ] && no 'the screen stayed on after a screen-off effect' || ok "screen off again: $now"
  sh input keyevent KEYCODE_WAKEUP; sleep 1; sh wm dismiss-keyguard; sleep 2
fi
sh locksettings set-pin 1234 > /dev/null
send Maya 'A secret on the lock screen' KEYCODE_SLEEP KEYCODE_WAKEUP; played 15-locked

sh dumpsys meminfo "$id" > "$out/memory.txt" || true; grep -m1 -E 'TOTAL( PSS)?:? ' "$out/memory.txt" || true
# the connection for the log is sometimes cut halfway, and half a log could hide a crash
read=; for _ in 1 2 3; do if adb logcat -d > "$out/logcat.txt"; then read=1; break; fi; sleep 2; done; [ -n "$read" ] || no 'the log could not be read'
if grep -A 25 -E "FATAL EXCEPTION|ANR in $id" "$out/logcat.txt" | grep -q "$id"; then grep -A 25 -E "FATAL EXCEPTION|ANR in $id" "$out/logcat.txt" | head -60; no 'the app crashed'; else ok 'no crash'; fi
grep -E ' [EWI] Iris ' "$out/logcat.txt" | sort | uniq -c | head -30 || true
adb emu kill > /dev/null 2>&1 || true
exit $bad
