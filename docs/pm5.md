# PM5 over Bluetooth

Source: Concept2's
[PM CSAFE Communication Definition](https://cms.concept2.com/sites/default/files/2026-03/Concept2%20PM%20CSAFE%20Communication%20Definition.pdf),
revision 0.31. Hardware notes come from
[ergarcade/pm5-base](https://github.com/ergarcade/pm5-base/blob/main/docs/ble.md).

- Ids: `ce06XXXX-43e5-11e4-916c-0800200c9a66`. Rowing service `0030`.
- Some firmware does not advertise the discovery service `0000`. The app also
  accepts the device information service `0010` and names starting with "PM5".
- Status packets come every 500 ms by default. The app asks for 250 ms (`0034`).
- The app subscribes to every rowing characteristic except the force curve
  (`003d`) and the combined channel (`0080`), which only repeats the others.

| Id | Content | Decoded |
| --- | --- | --- |
| `0031` | time, distance, workout state, drag factor | yes |
| `0032` | pace, stroke rate, heart rate, rest distance and time | yes |
| `0033`, `0035`, `0036`, `0038`, `003a` | averages, strokes, more results | recorded only |
| `0037` | result of each split or interval | meters and number |
| `0039` | summary at the end | total distance |

## Setting a workout

Commands are CSAFE frames, written to `0021` in pieces of 20 bytes; answers come
from `0022`. Over Bluetooth the PM5 takes them without authentication. Numbers
in them are big-endian.

| Workout | PM5 type | Ends |
| --- | --- | --- |
| Free row | Just Row (1) | when stopped |
| One round | fixed time with splits (5) | by itself |
| Several rounds | variable interval (8), last rest 0 | by itself |

1. A running workout is ended first.
2. The frames set the workout and open its screen. A frame holds up to four
   rounds, because it may have 120 bytes.
3. The status packets must then show the type and time 0. They count
   more than the answer to the command.

The document's example for ending a workout has the checksum `62`. By its own
rule it is `60`, which the app sends.

## Recording format

One line per packet or note, separated by tabs: milliseconds since the start,
source (`pm5`, `strap`, `app` for commands), channel, bytes as hex. Notes have the channel
`note`. Notes from before the start have a negative time.

## To check on real devices

The app handles both answers to the first two; `FakePm5` simulates them.

- Do time and distance start again with each interval, or go on?
- Is the number of an interval result counted from 0 or 1, and does it come
  before or after the rest?
- Does the summary include meters rowed in a rest? The app then ignores it and
  adds up the rounds.
- Does the PM5 take variable intervals without a target pace?
- Does Just Row go on after three minutes without a stroke?
- Can the strap serve the PM5 and the phone at the same time?
