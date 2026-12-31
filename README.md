# Workout

An Android app for rowing on a Concept2 with a PM5 monitor: pick a workout, row
with one clear screen, copy the finished entry into a workout log. No account,
no cloud, no ads.

**State:** 0.3 is a pre-release with a new design. The PM5 part follows Concept2's
documentation and is tested against a simulated PM5; the check against a real
one is under way.

## Use

1. The first steps ask for Bluetooth and connect the PM5 and the heart rate strap
   once. The app remembers both.
2. Pick a workout and tap **Start**. The app sets it on the PM5, and the time
   starts with the first stroke.
3. Row. The screen may be off, and a lost connection comes back by itself.
4. **Copy log entry**, then **Done**. The menu at the top right corrects the
   distance, saves the raw data or deletes the workout.

- **Workouts:** 4 x 4 min, 4 x 3 min, Zone 2, free row, and your own.
- **Without a PM5** the app keeps time and heart rate, and the distance is typed
  in at the end.
- **Before the first stroke,** Cancel goes back.
- **To stop early,** hold "Hold to end" for a second, or press Menu on the PM5.
- **Settings:** heart rate zones, watts or pace per 500 m, sound, devices, backup and restore in one file.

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
- Workouts stay on the phone until you copy or save them, and are left out of Android's cloud backups.
- No analytics and no crash reports.

## Build

Needs JDK 21 and the Android SDK (`ANDROID_HOME`).

```bash
./gradlew :core:test :app:lintDebug :app:assembleDebug
```

On the Android emulator, the debug build shows a fake rower and a fake strap.

- `core`: PM5 protocol, intervals, log entry and backup, plain Kotlin, tested without Android
- `app`: Bluetooth, database, workout service, screens
- [How the PM5 data is read](docs/pm5.md), [decisions](docs/decisions.md)

**Release:** raise `versionCode` and `versionName` in `app/build.gradle.kts`,
merge, then push the tag `v<versionName>`. GitHub Actions builds, signs and
publishes the APK. A version with a hyphen, such as `0.3.0-beta.1`, becomes a
pre-release, which Obtainium only offers with "Include prereleases" on.
