# Workout

An Android app for rowing on a Concept2 with a PM5 monitor: pick a workout, row
with one clear screen, copy the finished entry into a workout log, and pass it on
to your health app. No account, no cloud, no ads.

**State:** 0.3 is a pre-release with a new design. The PM5 part follows Concept2's
documentation and was checked against recordings of a free row and of intervals
on a real PM5.

## Use

1. The first steps ask for Bluetooth and connect the PM5 and the heart rate strap
   once. The app remembers them.
2. Pick a workout and tap **Start**. The app sets it on the PM5, and the time
   starts with the first stroke.
3. Row. The screen may be off, and a lost connection comes back by itself. The app
   saves every two seconds, so an empty battery costs only the last moments.
4. **Copy log entry**, then **Done**. The menu at the top right corrects the
   distance, syncs the workout to Health Connect, saves the raw data or deletes the
   workout.
5. Keep the strap on for one more minute, and the summary also shows how far your
   heart rate has dropped by then.

- **Workouts:** 4 x 4 min, 4 x 3 min, Steady (5 to 120 min, swipe the card to
  change it), free row, and your own.
- **Without a PM5** the app keeps time and heart rate, and the distance is typed
  in at the end. **Start** asks to connect one first and has "Row without PM5" below.
- **Before the first stroke,** Cancel goes back.
- **To stop early,** hold "Hold to end" for a second, or press Menu on the PM5.
- **Several devices:** Settings > Devices lists every PM5 and strap you have connected.
  The menu next to each renames it, makes it the favorite of its kind or forgets it.
  If several are nearby, the favorite connects, otherwise the one used last. A favorite
  that is found later takes over, but never during a workout.
- **Searching:** the app searches for a minute when you open it, and as long as
  Settings > Devices is open. If you put the strap on later, tap "No heart rate".
- **Settings:** heart rate zones, watts or pace per 500 m, sound, devices, Health
  Connect, backup and restore in one file.

## What is saved

- **From the strap:** every heart rate reading, about one per second, from Start
  to a minute after the end.
- **From the PM5:** time, meters, pace, power, stroke rate, calories and drag factor,
  for the workout, each round and each stroke.
- **Raw data:** everything both sent, one file per workout, up to 1 MB per hour.
  Workouts from older versions get their heart rate curve and strokes from it, if
  it is still there. It is not part of the backup.

**Health Connect** is the place on the phone where Android's health apps share data.
Turn it on in Settings > Health Connect, or in the summary after a row. Each workout
then goes there as "Rowing: 4 × 4 min", with its rounds and rests, the full heart rate,
distance, calories, power and speed, and the device that measured each, also the workouts whose raw data the phone still
has. Corrected and deleted workouts change there too. The settings show when the
last workout was synced, and the history marks workouts that are not synced.
This happens by itself; the menu of a workout syncs it at once, or again. That replaces it
in Health Connect and never adds a second one.
The app only writes; it cannot read your health data.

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
- Health Connect gets them only if you allow it. What other health apps do with them is up
  to those apps.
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
