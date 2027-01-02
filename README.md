# Iris

Notification effects for Android in pixel art, drawn by its own engine: clouds, rain, bubbles, sparkles, or your own pictures, in any direction, as many layers as you like.

- **Your pictures.** Use emojis or add transparent PNGs. Each layer picks from its pictures at random and gives every one its own size, speed, opacity and place.
- **All in pixel art.** Iris turns emojis and smooth pictures into dots as it draws, and shows real pixel art dot for dot. Choose how large the dots are, or none for a smooth scene.
- **Several effects at once.** A scene is a stack of layers. Each layer has its own pictures, movement, direction, amount, easing, colour and start. Speed, opacity and how unevenly pictures start and end can also be set for the whole scene.
- **The right scene at the right time.** Rules choose by word, person or app, and otherwise by time of day.
- **Everywhere.** Over any app, on the lock screen and with the screen off, on phones and tablets, upright or sideways.
- **Your phone's own pop-ups stay.** Iris only adds the effect, and the pop-up stays in front of it. If you like, Iris also reads messages aloud.

## Install

Android 9 or newer. Download `iris-x.y.z.apk` from [Releases](https://github.com/aimatochysia/iris/releases/latest) and open it. If the phone refuses, allow installs from your browser or file manager. On Samsung, also turn off **Auto Blocker** (Settings > Security and privacy).

Then open Iris and go through **Setup**. On Android 13 and newer, the two main permissions stay greyed out until you open **App info > ⋮ > Allow restricted settings**.

### When an effect doesn't play

**Setup > Lately** lists the last notifications and why each one did or didn't play. The usual reasons:

- **The phone put Iris to sleep.** Allow **Setup > Keep running**. On Samsung, also add Iris to **Never sleeping apps** (Settings > Battery > Background usage limits).
- **Accessibility was switched off.** Some battery savers do that, and without it nothing can be drawn on the lock screen. Iris tells you when it happens. After one command from a computer with [adb](https://developer.android.com/tools/adb), it turns Accessibility on again by itself:

  ```
  adb shell pm grant io.github.aimatochysia.iris android.permission.WRITE_SECURE_SETTINGS
  ```

- **The notification was silent**, or Do not disturb was on.

Iris starts with the phone and comes back by itself after a crash. Android wants a small notification for that, "Iris is on", which you can hide in the phone's settings. After a crash, Setup shows a report that you can copy or open as an [issue](https://github.com/aimatochysia/iris/issues) here. It leaves out what your notifications say and which apps they are from.

### Updates

When you open Iris, it looks at the releases page at most once a day, and it asks before it downloads anything. It installs an update only if the project's key signed it. To check a download yourself:

```
minisign -Vm iris-x.y.z.apk -P RWQyBWTBWGbF560GhVM+i8H4Z1fuckt6RHJMXwzHcqIrjyyhLB/4qQC1
```

### Privacy

Notifications are read on the device to choose and show an effect. What they say is never stored or sent. The list under Setup keeps only the time, the app and what Iris did, on the phone. Reading aloud is off until you turn it on, and uses the phone's own text-to-speech. The only connection Iris makes is to GitHub, for updates.

## How it works

Everything is Kotlin and Android's own libraries, with no dependencies and no native code, so one small APK runs on every ARM phone.

| File | What it does |
| --- | --- |
| `Gl.kt`, `Shaders.kt` | The engine. One thread draws all layers. The graphics chip works out where every picture is from its number and the time, so a frame costs the processor almost nothing, and nothing runs between effects. |
| `Services.kt`, `Alerts.kt`, `Player.kt` | Receive a notification, decide whether the phone alerts for it, and show the effect. |
| `Guard.kt`, `Crashes.kt`, `Diary.kt` | Keep Iris running, keep crash reports, and remember why an effect did or didn't play. |
| `Voice.kt` | Reads messages aloud. |
| `Model.kt`, `Presets.kt`, `Store.kt`, `Pics.kt` | Scenes, rules, settings and pictures. |
| `MainActivity.kt`, `Ui.kt`, `Pixel.kt` | The app's screens, and the dots they are made of. |
| `Updates.kt`, `Minisign.kt` | Finding, checking and installing a new version. |

`./gradlew testReleaseUnitTest assembleRelease` builds it with JDK 17 and the Android SDK.

## Releases

Every change that reaches `main` is built, signed and published as the next patch version. To raise the minor or major number, run **Actions > Release > Run workflow** and choose the step. Changes to documentation alone don't make a release.

Other branches and pull requests are built, tested, and tried on emulated phones and a tablet. The screenshots are attached to each run.

### Release keys

The release workflow needs these repository secrets:

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | The PKCS12 keystore, as base64 |
| `ANDROID_KEYSTORE_PASSWORD` | Its password, which is also the key's password |
| `ANDROID_KEY_ALIAS` | `iris` |
| `MINISIGN_SECRET_KEY` | The contents of `iris.key` |
| `MINISIGN_PASSWORD` | Its password |

The public half of the minisign key is in `gradle.properties`. Keep backups of both keys: phones that have Iris accept updates only from these.

## Credits

The app's letters are [Jersey 10](https://github.com/scfried/soft-type-jersey) by the Soft Type Project Authors, under the [SIL Open Font License](app/src/main/assets/jersey10-OFL.txt).
