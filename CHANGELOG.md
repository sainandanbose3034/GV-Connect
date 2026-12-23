# GV-Connect changelog

## 1.1.4

- Added a **45°-chamfered transparent glass panel** design with clean typography sitting directly on the glass for the Android Auto HUD, the phone **Live Trip** screen, and the home-screen widget.
- Added a **resizable home-screen widget** (`GvTripWidgetProvider`) that follows the phone's Material You theme (or the chosen HUD accent theme) and exposes a Start/Pause/Resume action.
- Added **HUD & card theme** presets under **Settings → Appearance**: `Sage` (default), `Ocean`, `Amber`, `Crimson`, and `Graphite`.
- Added **Auto-pause delay** selector under **Settings → Sensors & alerts** (`15 seconds`, `30 seconds`, `1 minute`, `2 minutes (default)`, `Off`).
- Added **Auto-start trip above 15 km/h** toggle under **Settings → Sensors & alerts**.
- Added **Ask for driver on Android Auto connect** prompt (with Settings toggle, default on) on both Android Auto and the phone, returning straight to the home screen after selection.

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
