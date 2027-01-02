#!/usr/bin/env bash
# try.sh APK OUT_DIR API WIDTH HEIGHT DENSITY
# Starts an emulator, installs the app and uses it the way a person would: opens every page, gets real notifications with the
# screen on, locked and off, turns the device, restarts it, ends the app in several ways, and keeps screenshots.
# Fails if the app crashes or an effect doesn't show or doesn't end.
set -euo pipefail
apk=$1 out=$2 api=$3 w=$4 h=$5 dpi=$6
id=io.github.aimatochysia.iris bad=0 button=
mkdir -p "$out"
pics() { rm -f "$out"/ui.*; python3 -m pip install -q --break-system-packages pillow || true; python3 - "$out" "$api" <<'PY2' || true
import base64, io, os, sys
from PIL import Image, ImageDraw
out, api = sys.argv[1], sys.argv[2]
def put(tag, i, q):
    b = io.BytesIO(); i.save(b, 'WEBP', quality=q, method=6); d = base64.b64encode(b.getvalue()).decode()
    for k in range(0, len(d), 4000): print(tag, d[k:k + 4000])
im = []
for f in sorted(os.listdir(out)):
    if not f.endswith('.png'): continue
    try: i = Image.open(f'{out}/{f}').convert('RGB')
    except Exception: continue
    if api in ('34', '35') and f[:-4] in ('02-setup', '03-scenes', '04-edit', '05-edit-more', '06-rules', '09-own-pop-up', '10-home', '11-urgent', '14-screen-off', '23-crash-report-open', '30-locked', '03-use-for-all'): put('PIC ' + f[:-4], i, 90)
    i.thumbnail((330, 480)); ImageDraw.Draw(i).text((4, i.height - 14), f[:-4], fill=(255, 0, 0)); im.append(i)
rows = [im[k:k + 8] for k in range(0, len(im), 8)]
s = Image.new('RGB', (max(sum(i.width + 6 for i in r) for r in rows), sum(max(i.height for i in r) + 6 for r in rows))); y = 0
for r in rows:
    x = 0
    for i in r: s.paste(i, (x, y)); x += i.width + 6
    y += max(i.height for i in r) + 6
put('SHEET', s, 72)
PY2
}
trap pics EXIT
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
started() {
  local i; for i in $(seq 100); do
    [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" != 1 ] || { sleep 10; return; }
    kill -0 $emulator 2> /dev/null || break; sleep 3
  done
  echo "::error::The emulator did not start"; tail -n 30 "$out/emulator.txt"; exit 1
}
started

sh() { adb shell "$@" < /dev/null; }
shot() { adb exec-out screencap -p > "$out/$1.png"; }
ok() { echo "ok    $1"; }
# has PATTERN: whether it is in what comes in. It reads to the end, because stopping early would look like a failure of the command before it
has() { [ "$(grep -cE -- "$1")" != 0 ]; }
no() { echo "::error::$1"; bad=1; }
drawing() { sh dumpsys window windows | grep -cE 'Window #[0-9]+ Window\{[0-9a-f]+ u0 Iris\}' || true; }
# keep NAME: saves the log so far, and looks for crashes in it
keep() {
  local f="$out/$1.txt" read=; for _ in 1 2 3; do if adb logcat -d > "$f"; then read=1; break; fi; sleep 2; done # the connection is sometimes cut halfway, and half a log could hide a crash
  [ -n "$read" ] || no "the log could not be read: $1"
  if grep -A 25 -E "FATAL EXCEPTION|ANR in $id" "$f" | has "$id"; then grep -A 25 -E "FATAL EXCEPTION|ANR in $id" "$f" | head -60; no "the app crashed: $1"; else ok "no crash: $1"; fi
  grep -E ' [EWI] Iris ' "$f" | cut -c1-200 | tail -n 60 || true; adb logcat -c || true
}
running() { sh pidof "$id" | tr -d '\r' || true; }
guarded() {
  for _ in $(seq 10); do if sh dumpsys activity services "$id/.Guard" | has 'isForeground=true'; then ok "$1: in the background"; return; fi; sleep 1; done
  no "$1: not running in the background"; sh dumpsys activity services "$id" | cut -c1-160 | head -n 60 || true
}
# linked: whether Android has connected the accessibility service, and not only switched it on
linked() { sh dumpsys accessibility | has 'Service\[label=Iris'; }
# ticks: how long the app has worked so far, in hundredths of a second
ticks() { sh cat "/proc/$(running)/stat" | awk 'NR == 1 { print $14 + $15 }'; }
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
  sh 'for i in 1 2 3 4 5; do rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml; [ ! -s /sdcard/ui.xml ] || break; sleep 1; done' > "$out/ui.txt" 2>&1 || true
  adb exec-out cat /sdcard/ui.xml 2> /dev/null > "$out/ui.xml" || true; python3 -c '
import re, sys
for n in re.findall(r"<node [^>]*>", open(sys.argv[2], errors="ignore").read()):
    if any(f"{k}=\"{t}\"" in n for k in ("text", "content-desc") for t in (sys.argv[1], sys.argv[1].upper())): # buttons in dialogs are in capitals
        a, b, c, d = map(int, re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n).groups()); print((a + c) // 2, (b + d) // 2); break' "$1" "$out/ui.xml" || true
}
tap() {
  local at; for _ in 1 2 3 4; do at=$(where "$1"); [ -z "$at" ] || { sh input tap $at; sleep 1.5; return; }; sleep 1; done
  no "could not find \"$1\" on the screen, only: $(grep -oE '(text|content-desc)="[^"]+"' "$out/ui.xml" | cut -d'"' -f2 | head -n 40 | paste -sd'|') $(tail -n 1 "$out/ui.txt")"
}
# reach TEXT [up]: scrolls down, or up, until this is well on the screen, and then the other way in case it went past it
reach() {
  local at was= i blind=0 way=${2:-down}
  for i in $(seq 24); do
    at=$(where "$1"); if [ -n "$at" ]; then { [ "${at#* }" -gt $((h * 3 / 4)) ] && [ "$at" != "$was" ]; } || return 0; was=$at; slide 17 13; continue; fi
    if ! grep -q '<node' "$out/ui.xml"; then blind=$((blind + 1)); [ $blind -lt 4 ] || return 0; sleep 2; continue; fi # nothing could be looked up, so it may well be there
    [ "$i" != 13 ] || { [ $way = down ] && way=up || way=down; }
    if [ $way = down ]; then slide 18 11; else slide 11 18; fi
  done
}
slide() { sh input swipe $((w * 3 / 4)) $((h * $1 / 20)) $((w * 3 / 4)) $((h * $2 / 20)) 700; sleep 1; }
# shown TAB: whether the picture on the screen has this tab in use. What a lookup finds can be newer than the picture
shown() {
  where "$1" > /dev/null; adb exec-out screencap | python3 -c '
import re, struct, sys
d = sys.stdin.buffer.read(); w, h = struct.unpack("<II", d[:8]); start = len(d) - w * h * 4
n = next((n for n in re.findall(r"<node [^>]*>", open(sys.argv[2], errors="ignore").read()) if f"=\"{sys.argv[1]}\"" in n), None)
if not n: sys.exit(1)
a, t, c, b = map(int, re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n).groups()); x, y = a + (c - a) // 12, (t + b) // 2
sys.exit(sum(d[start + (y * w + x) * 4:][:3]) > 480) # the tab in use is dark' "$1" "$out/ui.xml"
}
# redrawn WHEN TAB: the app's window still draws
redrawn() {
  sh am start -n "$id/$id.MainActivity" > /dev/null; sleep 2; tap "$2"; sleep 1; if shown "$2"; then ok "$1: the window shows what was tapped"; return; fi
  local why="$1: the window shows an older picture"; shot "older-picture-$2"; if [ "$api" -ge 29 ]; then no "$why"; else echo "note  $why"; fi
  sh dumpsys activity "$id/.MainActivity" | grep -E 'mResumed|mTraversalScheduled|mFrameScheduled|mLastFrameTime' | head -n 8 || true
  for _ in 1 2; do sh dumpsys gfxinfo "$id" | grep -m1 'Total frames' || true; sleep 1; done
  sh dumpsys SurfaceFlinger --list | grep -iE "$id|snapshot|starting" | head -n 12 || true; sh dumpsys display | grep -m3 -E 'mState=|mGlobalDisplayState=' || true
  sh input keyevent KEYCODE_HOME; sleep 1; sh am start -n "$id/$id.MainActivity" > /dev/null; sleep 3; shown "$2" && echo 'note  after leaving and opening the app it is right again' || echo 'note  leaving and opening the app does not help'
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
sh appops set "$id" SYSTEM_ALERT_WINDOW allow
[ "$api" -lt 33 ] || sh pm grant "$id" android.permission.POST_NOTIFICATIONS
sh dumpsys deviceidle whitelist "+$id" > /dev/null
tap Setup; shot 02-setup
guarded 'after the first start'
reach 'Read messages aloud'; tap 'Read messages aloud'; reach 'Try the voice'; tap 'Try the voice'; shot 02-voice; reach 'Read messages aloud' up; tap 'Read messages aloud'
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

tap 'Test in 5 seconds'; sh input keyevent KEYCODE_HOME; played 09-own-pop-up # this one pops up, and the effect belongs behind it
sleep 4 # the accessibility service comes back after the lookups above
send Maya 'Are you close? We got the table by the window.' KEYCODE_HOME; played 10-home
if [ "$api" -ge 29 ]; then
  send Office 'This is urgent, please call'; played 11-urgent
  sh settings put system user_rotation 1; sleep 3; send Leo 'See you at eight'; played 12-turned; sh settings put system user_rotation 0; sleep 2
  send Ana 'Turning while it plays'; sleep 2; sh settings put system user_rotation 1; played 13-turned-while-playing; sh settings put system user_rotation 0; sleep 2
fi
if [ "$api" -ge 29 ]; then
  # the same notification again, the way chat apps add a message
  for n in One Two; do sh "cmd notification post -S messaging --conversation Family --message 'Maya:$n' chat '$n'" > /dev/null; played "13-chat-$n"; done
  sh cmd battery unplug; sh settings put global low_power 1; sleep 2; send Ana 'With battery saver on'; played 13-battery-saver; sh settings put global low_power 0; sh cmd battery reset
fi
sh am start -n "$id/$id.MainActivity" > /dev/null; sleep 3; sh input keyevent KEYCODE_HOME; sleep 5; was=$(ticks); sleep 10; used=$(($(ticks) - was))
[ "$used" -lt 50 ] && ok "rests behind other apps: ${used}0 ms of work in 10 s" || no "works behind other apps: ${used}0 ms in 10 s"
dark() { # dark NAME: an effect with the screen off, after which it goes off again
  send Maya 'With the screen off' KEYCODE_SLEEP; played "$1"
  sleep 2; now=$(awake); [ "$now" = Awake ] && no "$1: the screen stayed on afterwards" || ok "$1: screen off again, $now"
  sh input keyevent KEYCODE_WAKEUP; sleep 1; sh wm dismiss-keyguard; sleep 2
}
sh input keyevent KEYCODE_SLEEP; sleep 4; sh input keyevent KEYCODE_WAKEUP; sleep 1; sh wm dismiss-keyguard; sleep 2; redrawn 'after the screen was off' Rules
sh input keyevent KEYCODE_HOME; sleep 4; dark 14-screen-off; redrawn 'after an effect with the screen off' Scenes; sh input keyevent KEYCODE_HOME; sleep 4
send Maya 'Touched while it plays' KEYCODE_SLEEP; for i in $(seq 30); do [ "$(drawing)" = 0 ] || [ "$(awake)" != Awake ] || break; sleep .3; done; sleep 1; sh input tap $((w / 2)) $((h / 2)); played 14-touched
now=$(awake); [ "$now" = Awake ] && ok 'the screen stays on after a touch' || no "the screen went off although it was touched: $now"; sh wm dismiss-keyguard; sleep 2

keep log-1; sh dumpsys meminfo "$id" > "$out/memory.txt" || true; grep -m1 -E 'TOTAL( PSS)?:? ' "$out/memory.txt" || true
# nobody opens the app from here on
sh input keyevent KEYCODE_HOME; adb reboot; sleep 20; adb wait-for-device; started; sleep 15; sh wm dismiss-keyguard; sh input keyevent KEYCODE_HOME
[ -n "$(running)" ] && ok 'started with the phone' || no 'did not start with the phone'; guarded 'after a restart'
if [ "$api" -ge 29 ]; then send Maya 'After a restart'; played 20-restarted; fi; dark 20-restarted-screen-off
was=$(running); sh su 0 kill -9 "$was" || true; sleep 12; [ -n "$(running)" ] && [ "$(running)" != "$was" ] && ok 'came back after it was stopped' || no 'did not come back after it was stopped'
guarded 'after it was stopped'; dark 21-stopped
keep log-2
was=$(running); sh am crash "$id"; sleep 12; [ -n "$(running)" ] && [ "$(running)" != "$was" ] && ok 'came back after a crash' || no 'did not come back after a crash'
guarded 'after a crash'; dark 22-crashed; adb logcat -d | grep -E ' [EWI] Iris ' | cut -c1-200 | tail -n 20 || true; adb logcat -c || true
sh am start -n "$id/$id.MainActivity" > /dev/null; sleep 3; redrawn 'after a crash' Setup; reach 'Open a GitHub issue'; shot 23-crash-report
[ -n "$(where 'Open a GitHub issue')" ] && ok 'the crash report is there' || no 'there is no crash report'; reach 'Show it'; tap 'Show it'; sleep 1; shot 23-crash-report-open; sh input keyevent KEYCODE_BACK
# a battery saver that force-stops the app also switches its accessibility service off
sh pm grant "$id" android.permission.WRITE_SECURE_SETTINGS; sh am force-stop "$id"; sleep 2; echo "after a force stop: $(sh settings get secure enabled_accessibility_services)"
sh am start -n "$id/$id.MainActivity" --ez setup true > /dev/null; sleep 30; for _ in $(seq 20); do ! linked || break; sleep 2; done
linked && ok 'switched accessibility on again' || no 'left accessibility switched off'; sh dumpsys accessibility | grep -iE '(bound|enabled|binding|crashed)? ?services:' | cut -c1-200 || true
shot 24-setup; reach 'Show all'; shot 24-lately; sh input keyevent KEYCODE_HOME; sleep 2

sh locksettings set-pin 1234 > /dev/null
send Maya 'A secret on the lock screen' KEYCODE_SLEEP KEYCODE_WAKEUP; played 30-locked; [ "$api" -lt 29 ] || dark 30-locked-screen-off
keep log-3
adb emu kill > /dev/null 2>&1 || true
exit $bad
