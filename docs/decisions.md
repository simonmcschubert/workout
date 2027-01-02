# Decisions

- **No internet permission.** Anyone can check it on the phone. It rules out
  uploads and crash reports; workouts leave the app only by copy, saved file or
  Health Connect, if allowed.
- **Health Connect through Android itself,** without a library, and only for writing.
  Each workout is one record per type with a fixed id, so writing it again
  replaces it. What fails is written the next time the app opens.
- **A workout can be synced again by hand,** also when it is already in Health Connect: the
  app cannot read whether it is still there. It is written as a newer version with the
  same ids, so it never appears twice.
- **Only what is missing in Health Connect is marked.** Syncing needs no attention
  while it works, so the history has no check marks. The time of the last sync is in the
  settings.
- **Health Connect gets the PM5's numbers:** distance, calories, power and speed
  without the rests. The heart rate is complete.
- **Every value in Health Connect names its device:** the PM5, or the strap by its name
  without the serial number. Other apps can then tell it from a watch that recorded the
  same row. If only the PM5 received the heart rate, it is the PM5's, because that does not
  say which strap it was. A corrected distance counts as typed in.
- **Health apps show the title of a workout, not its type,** so the title begins with
  "Rowing". As long as Health Connect is off, the summary says so.
- **The app sets the workout on the PM5,** which then leads: it starts with the
  first stroke, ends the rounds and measures the meters. The app follows, so
  both always show the same round. The PM5 keeps counting while the connection
  is lost or the phone is off.
- **The app carries on alone when it has to.** Without a connection it moves
  through the rounds by its own clock and finds the PM5's round again
  afterwards. If the PM5 does not take a workout, the app counts the rounds and
  the PM5 only measures, in Just Row.
- **A PM5 that is gone for a moment is waited for.** Before the start until it is
  back, or until the rower starts without it. At the finish up to 20 seconds,
  because only the PM5 knows the last meters. If it stays away, the distance is
  marked. If the row was stopped meanwhile, the PM5 is told once it is back, and
  counts until then.
- **Start means with a PM5.** If none is known, it asks to connect one. Rowing without it is for
  empty batteries or another machine, so it is a small button there and on the waiting screen.
- **After a dropout the app looks for the device all the time for 30 seconds,** then
  now and then, to save power. A connection without data is stuck: after 10
  seconds (PM5) or 30 (strap) the app hangs up and connects again.
- **The PM5's results win** over meters added up from the status packets. Meters
  rowed in a rest are left out, as on the PM5. If meters may be missing, the
  summary says so.
- **Intervals are set as "variable",** because fixed intervals go on until
  someone stops them.
- **Color means heart rate zone,** nothing else. Zone limits can be changed.
- **Always dark,** so the app looks the same before, while and after rowing. Only
  the rest is light, to show the change from the corner of the eye.
- **The screen is drawn once a second while rowing,** with the step of the clock. Meters and
  heart rate wait for it; a new round, the rest and a lost connection show at once. Drawing
  is most of the app's work, and nobody reads a number ten times a second.
- **The history is not read while rowing.** The database reports every save, which would
  read all workouts again every two seconds.
- **Three places, one way back.** Workouts, History and Settings are always in the
  bar below, except while rowing. Every other screen has a back arrow or Cancel,
  which does the same as Android's Back.
- **"Steady" in the app, "Zone 2" in the log entry.** The name says how to row at any length,
  and the zone depends on the heart rate. The workout log has always called these rows Zone 2.
- **Nothing is lost by a single tap.** Deleting and leaving with changes ask first.
  Before Android's file window opens, the app says what it is for.
- **Material 3 only for behavior:** sheets, the bar, switches and touch feedback.
  Shapes, colors and sizes are the app's own, in `Parts.kt`.
- **`core` has no Android code,** so protocol and interval logic run as fast
  tests on any machine.
- **Heart rate is kept twice.** Time per bpm gives average, maximum and zones, so
  old workouts adapt when the zone limits change. Every reading with its time is
  in a table of its own with the strokes, because the list of workouts is read often.
- **The app listens for 75 seconds after the end.** The heart rate one minute after
  shows how fast the heart recovers, and the PM5 then sends its summary again.
- **Watts or pace is only a way to show the speed.** Stored is the time and distance,
  so old workouts follow the setting. Watts come from the pace with Concept2's formula,
  averages from the average pace, as on the PM5.
- **Workouts are stored as JSON in the database,** the same as in the backup. A
  new field needs a default value, but no migration.
- **A backup is written and read one workout at a time.** All of them together do not fit
  into the memory of the app. Restoring reads the file twice: first to check all of it, then
  to add it, all or nothing. A file that could not be saved to its end is removed.
- **Saved every two seconds while rowing,** all the way onto the storage chip.
  Android's default keeps new data in memory for some seconds, where an empty
  battery would take it. The next start shows what was saved.
- **Raw packets of all workouts are kept,** compressed. A mistake in the decoding can
  then be fixed and checked against the same recording, and a later version can
  read more from it: `replay` does so for workouts without a heart rate curve, or that
  don't know which device measured it.
- **The phone's own condensed font** for the numbers. Nothing to bundle, and the
  digits fill the width.
- **A tap before the first connection.** In a gym there are several monitors and
  straps nearby; only remembered ones connect alone.
- **The favorite gets three seconds.** If another known device shows up first, it waits
  that long for the favorite, or without one for the device used last.
- **The favorite also takes over later,** when it shows up while another device is connected:
  some straps are worn all day and are always first. Not from the start of a workout until its
  last values are in, and not from a device picked by hand since the app was opened. It has
  to show up in a search.
- **The app does not search all the time,** to save power: for a minute after it is opened or
  Bluetooth is turned on, while a list of devices is open, and while a workout waits for the
  PM5. What was connected once still comes back by itself after a dropout.
- **The list of devices keeps its order:** known ones as they were first connected, then
  new ones as they showed up. A new name is only for the app; Health Connect gets the
  device's own.
- **Real recordings stay out of this repository.** They hold heart rate and the
  serial number of the monitor.
