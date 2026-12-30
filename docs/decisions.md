# Decisions

- **No internet permission.** Anyone can check it on the phone. It rules out
  uploads and crash reports; workouts leave the app only by copy or saved file.
- **The PM5 is only read.** The app sends it no commands. Programming its
  workouts is left out of version 1.
- **The app keeps the interval time** and starts with the first stroke. The PM5
  runs in Just Row and supplies distance, pace and stroke rate.
- **Color means heart rate zone,** nothing else. Zone limits can be changed.
- **`core` has no Android code,** so protocol and interval logic run as fast
  tests on any machine.
- **Raw packets are recorded, not decoded values.** A mistake in the decoding can
  then be fixed later and checked against the same recording.
- **A tap before the first connection.** In a gym there are several monitors and
  straps nearby; only remembered ones connect alone.
- **Real recordings stay out of this repository.** They hold heart rate and the
  serial number of the monitor.
