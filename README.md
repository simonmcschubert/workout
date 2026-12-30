# Workout

An Android app for rowing on a Concept2 with a PM5 monitor: pick a workout, row
with one clear screen, copy the finished entry into a workout log. No account,
no cloud, no ads.

**State:** 0.1 is a test recorder. It connects to the PM5 and a Bluetooth chest
strap, shows their values and saves the raw data. The workout screens follow
once the protocol code is checked against real recordings.

## Use the test recorder

1. Allow Bluetooth.
2. Tap the PM5 and the strap once. The app remembers both.
3. **Start recording**, row, **Stop and save**. The screen may be off meanwhile.
4. **Save to files** copies a recording out of the app.

## Requirements

Android 14 or newer. No Google Play services needed. Built for a Pixel with
GrapheneOS.

## Install

Add this repository to [Obtainium](https://github.com/ImranR98/Obtainium), or
install the APK from the [releases](https://github.com/simonmcschubert/workout/releases).
Signing certificate, SHA-256:

```text
D1:D9:77:98:CD:12:6F:AA:EF:62:86:DA:6A:F5:3B:5F:52:4D:55:83:09:97:06:E9:25:9E:82:9C:F0:DC:0D:70
```

## Privacy

- **No internet:** the app does not ask for Android's `INTERNET` permission, so
  Android blocks every connection.
  [`scripts/check-apk.sh`](scripts/check-apk.sh) checks each build.
- Workouts stay on the phone and are left out of Android's cloud backups.
- No analytics and no crash reports.

## Build

Needs JDK 21 and the Android SDK (`ANDROID_HOME`).

```bash
./gradlew :core:test :app:lintDebug :app:assembleDebug
```

On the Android emulator, the debug build shows a fake rower and a fake strap.

- `core`: protocol and recording format, plain Kotlin, tested without Android
- `app`: Bluetooth, recording service, screens
- [How the PM5 data is read](docs/pm5.md), [decisions](docs/decisions.md)

**Release:** raise `versionCode` and `versionName` in `app/build.gradle.kts`,
merge, then push the tag `v<versionName>`. GitHub Actions builds, signs and
publishes the APK.
