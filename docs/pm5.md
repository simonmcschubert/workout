# PM5 over Bluetooth

Source: Concept2's
[PM CSAFE Communication Definition](https://cms.concept2.com/sites/default/files/2026-03/Concept2%20PM%20CSAFE%20Communication%20Definition.pdf),
revision 0.31. Hardware notes come from
[ergarcade/pm5-base](https://github.com/ergarcade/pm5-base/blob/main/docs/ble.md).

- Ids: `ce06XXXX-43e5-11e4-916c-0800200c9a66`. Rowing service `0030`.
- Some firmware does not advertise the discovery service `0000`. The app also
  accepts the device information service `0010` and names starting with "PM5".
- Status packets come every 500 ms by default. The app does not change that.
- The app subscribes to every rowing characteristic except the force curve
  (`003d`) and the combined channel (`0080`), which only repeats the others.

| Id | Content | Decoded |
| --- | --- | --- |
| `0031` | time, distance, workout state, drag factor | yes |
| `0032` | pace, stroke rate, heart rate, rest distance and time | yes |
| `0033`, `0035`, `0036` | averages, stroke data | recorded only |
| `0037`, `0038` | result of each split or interval | recorded only |
| `0039`, `003a` | summary at the end | recorded only |

## Recording format

One line per packet or note, separated by tabs: milliseconds since the start,
source (`pm5`, `strap`, `app`), channel, bytes as hex. Notes have the channel
`note`. Notes from before the start have a negative time.

## To check on real devices

- Does the total distance include meters rowed during rest?
- Does Just Row go on after three minutes without a stroke?
- Can the strap serve the PM5 and the phone at the same time?
