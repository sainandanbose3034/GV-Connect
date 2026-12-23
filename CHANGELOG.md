# GV-Connect changelog

## 1.1.3

- Fixed a crash when Android Auto built the trip notification. Its View and Pause/Resume actions now use separate car service intents.
- Trips checkpoint every five seconds while vehicle speed samples arrive. After a process exit, GV-Connect restores the last saved checkpoint into History. **Resume Previous Trip** continues the latest trip for the active driver under its original trip ID.
- Live distance includes the latest vehicle-speed interval and counts up to five seconds per reading. Missing readings break the interval. Paused time is excluded from trip duration.
- Trips pause after two minutes of continuous near-zero vehicle speed and resume on motion. AndroidX Car App 1.4.0 does not expose projected parking brake or gear state, so prolonged stops can also trigger this pause. Trips finish when Android Auto disconnects. Manual pause is also available.
- The phone layout accounts for reported display corners, cutouts, and system bars. The full-height pill clipping reported on 1.1.2 still needs reproduction.

## 1.1.2 field reports

- Confirmed repeated Start Trip crashes during notification updates. A reused pending-intent target caused `InvalidParameterException`.
- Reported active trip disappearing after parking and trip metrics stalling while live speed continued.
- Reported the title and first tab clipping inside a pill-shaped phone window. Current device geometry reports standard rounded corners and a camera cutout. The source of the full-window mask is unconfirmed.
