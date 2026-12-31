# Iris

Notification effects for Android, drawn by its own engine: clouds, rain, bubbles, sparkles, or your own pictures, in any direction, as many layers as you like.

- **Your pictures.** Use emojis or add transparent PNGs. Each layer picks from its pictures at random and gives every one its own size, speed, opacity and place. Pixel art stays sharp at any size.
- **Several effects at once.** A scene is a stack of layers. Each layer has its own pictures, movement, direction, amount, easing, colour and start. Speed, opacity and how unevenly pictures start and end can also be set for the whole scene.
- **The right scene at the right time.** Rules choose by word, person or app, and otherwise by time of day.
- **Everywhere.** Over any app, on the lock screen and with the screen off, on phones and tablets, upright or sideways.

## Install

Android 9 or newer. Download `iris-x.y.z.apk` from [Releases](https://github.com/aimatochysia/iris/releases/latest) and open it. If the phone refuses, allow installs from your browser or file manager. On Samsung, also turn off **Auto Blocker** (Settings > Security and privacy).

Then open Iris and go through **Setup**. On Android 13 and newer, the two main permissions stay greyed out until you open **App info > ⋮ > Allow restricted settings**.

### Turning off the phone's own pop-ups

Iris can switch them off while it is running. Android only allows that after one command from a computer with [adb](https://developer.android.com/tools/adb):

```
adb shell pm grant io.github.aimatochysia.iris android.permission.WRITE_SECURE_SETTINGS
```

Then turn on **Setup > Silence them**. Turn it off again before you uninstall Iris, or the pop-ups stay off. If that happens, this brings them back:

```
adb shell settings put global heads_up_notifications_enabled 1
```

### Updates

When you open Iris, it looks at the releases page at most once a day, and it asks before it downloads anything. It installs an update only if the project's key signed it. To check a download yourself:

```
minisign -Vm iris-x.y.z.apk -P RWQyBWTBWGbF560GhVM+i8H4Z1fuckt6RHJMXwzHcqIrjyyhLB/4qQC1
```

### Privacy

Notifications are read on the device to choose and show an effect. They are never stored or sent. The only connection Iris makes is to GitHub, for updates.

## How it works

Everything is Kotlin and Android's own libraries, with no dependencies and no native code, so one small APK runs on every ARM phone.

| File | What it does |
| --- | --- |
| `Gl.kt`, `Shaders.kt` | The engine. One thread draws all layers. The graphics chip works out where every picture is from its number and the time, so a frame costs the processor almost nothing, and nothing runs between effects. |
| `Services.kt`, `Player.kt`, `CardView.kt` | Receive a notification, choose a scene, and show the effect and the message. |
| `Model.kt`, `Presets.kt`, `Store.kt`, `Pics.kt` | Scenes, rules, settings and pictures. |
| `MainActivity.kt`, `Ui.kt` | The app's screens. |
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
