# Decisions

- **No internet permission.** Anyone can check it on the phone. It rules out
  uploads and crash reports; workouts leave the app only by copy or saved file.
- **The app sets the workout on the PM5,** which then leads: it starts with the
  first stroke, ends the rounds and measures the meters. The app follows, so
  both always show the same round. The PM5 keeps counting while the connection
  is lost or the phone is off.
- **The app carries on alone when it has to.** Without a connection it moves
  through the rounds by its own clock and finds the PM5's round again
  afterwards. If the PM5 does not take a workout, the app counts the rounds and
  the PM5 only measures, in Just Row.
- **The PM5's results win** over meters added up from the status packets. Meters
  rowed in a rest are left out, as on the PM5. If meters may be missing, the
  summary says so.
- **Intervals are set as "variable",** because fixed intervals go on until
  someone stops them.
- **Color means heart rate zone,** nothing else. Zone limits can be changed.
- **Always dark,** so the app looks the same before, while and after rowing. Only
  the rest is light, to show the change from the corner of the eye.
- **Three places, one way back.** Workouts, History and Settings are always in the
  bar below, except while rowing. Every other screen has a back arrow or Cancel,
  which does the same as Android's Back.
- **Nothing is lost by a single tap.** Deleting and leaving with changes ask first.
  Before Android's file window opens, the app says what it is for.
- **Material 3 only for behavior:** sheets, the bar, switches and touch feedback.
  Shapes, colors and sizes are the app's own, in `Parts.kt`.
- **`core` has no Android code,** so protocol and interval logic run as fast
  tests on any machine.
- **Heart rate is kept as time per bpm.** Average, maximum and zones follow from
  it, so old workouts adapt when the zone limits change.
- **Watts or pace is only a way to show the speed.** Stored is the time and distance,
  so old workouts follow the setting. Watts come from the pace with Concept2's formula,
  averages from the average pace, as on the PM5.
- **Workouts are stored as JSON in the database,** the same as in the backup. A
  new field needs a default value, but no migration.
- **Raw packets of the last ten workouts are kept,** not decoded values. A mistake
  in the decoding can then be fixed and checked against the same recording.
- **The phone's own condensed font** for the numbers. Nothing to bundle, and the
  digits fill the width.
- **A tap before the first connection.** In a gym there are several monitors and
  straps nearby; only remembered ones connect alone.
- **Real recordings stay out of this repository.** They hold heart rate and the
  serial number of the monitor.
