# PM5 over Bluetooth

Source: Concept2's
[PM CSAFE Communication Definition](https://cms.concept2.com/sites/default/files/2026-03/Concept2%20PM%20CSAFE%20Communication%20Definition.pdf),
revision 0.31. Hardware notes come from
[ergarcade/pm5-base](https://github.com/ergarcade/pm5-base/blob/main/docs/ble.md).

- Ids: `ce06XXXX-43e5-11e4-916c-0800200c9a66`. Rowing service `0030`.
- Some firmware does not advertise the discovery service `0000`. The app also
  accepts the device information service `0010` and names starting with "PM5".
- Status packets come every 500 ms by default. The app asks for 250 ms (`0034`).
- The app subscribes to every rowing characteristic except the combined channel
  (`0080`), which only repeats the others.

| Id | Content | Decoded |
| --- | --- | --- |
| `0031` | time, distance, workout state, drag factor | yes |
| `0032` | speed, pace, stroke rate, heart rate, rest distance and time | yes |
| `0033` | averages so far | recorded only |
| `0035` | each stroke: length, drive and recovery time, distance, forces, work, count | yes |
| `0036` | each stroke: power, calories per hour, count | power and count |
| `0037`, `0038` | result of each split or interval | time, meters, rest meters, stroke rate, calories, power, drag factor |
| `0039`, `003a` | summary at the end | the same for the workout, recovery heart rate |
| `003d` | force curve of each stroke | recorded only |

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
Some notes of the app say how the workout began and when the rower ended it. `replay`
needs their exact text, see `Recording`.

## Seen on a real PM5

Firmware 459.037, one free row and one 4 x 4 min with 3 min rest.

- Time and distance start again with each interval. The distance goes on in the rest.
- Interval results count from 1 and come after the rest, the last one at the end.
- The summary leaves out meters rowed in a rest; `003a` has them separately.
- The summary begins with the minute in which the workout ended, by the PM5's clock. It is
  what tells it from the one of the workout before, which may still come a minute later.
- The PM5 takes variable intervals without a target pace.
- The rest clock (`0032`) runs in whole seconds and shows 0.8 to 2.1 s too much. The app
  counts the rest itself and only follows the PM5 when they are more than 1.5 s apart.
- `0035` comes twice per stroke.
- The strap serves the PM5 and the phone at the same time, and both show the same heart
  rate. The PM5's own heart rate results were all 0, so the app uses the strap's.

Not checked yet: does Just Row go on after three minutes without a stroke?
