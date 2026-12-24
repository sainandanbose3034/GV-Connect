# GV-Connect changelog

## 1.1.5

- Added **local driving-safety scoring** using Android Auto car sensors only (`CarHardwareManager`: speed, accelerometer, gyroscope at `UPDATE_RATE_NORMAL` with graceful fallback when a sensor is omitted or unsupported).
- Added compound safety metrics and alerts: **Harsh Braking (`HB`)**, **Harsh Acceleration (`HA`)**, **Harsh Turn (`HT`)**, **Acceleration Before Turn (`ABT`)**, **Braking After Turn (`BAT`)**, **Over Speed Limit (`OSL`)** (configurable `Off`/`60`/`80`/`90`/`100`/`120 km/h` with hysteresis and duration), **Frequent Acceleration & Braking (`FAB`)**, **Prolonged Driving (`PD`)** (> 3 h continuous driving, resets after ≥ 15 min break), and offline local time-of-day **Peak Hrs / Leisure Hrs** weighting (`08:00–11:00` and `17:00–21:00`).
- Updated **TripStore** and **CSV export** with backward-compatible defaults (`score = N/A` below `2 km`, rating bands `Excellent`/`Good`/`Fair`/`Needs Focus`, compact `Car IMU` / `Speed only` badge, and **"Exclude trips < 1 km"** filter in Reports).
- Added **Fleet live network** (`Fleet.kt`): AES-256-GCM encrypted **on-demand** sync over MQTT 3.1.1 over TLS (`broker.emqx.io:8883` default, custom broker editable) with LAN UDP broadcast (`45777`) fallback. Live speed, Car IMU status, and GPS are never shared. Added `INTERNET` and `ACCESS_NETWORK_STATE` permissions only (no location permission).
- Moved phone navigation to a floating **45°-chamfered glass bottom tab bar** with an overflowing draggable flat-glass slider pebble (no gradients).
- Extended the **App & HUD theme** presets (`Sage`, `Ocean`, `Amber`, `Crimson`, `Graphite`) and Material You dynamic colors consistently across the **entire phone app** (surfaces, cards, buttons, switches, inputs, dropdown spinners, filter chips, report chart, system bars, and tab bar), plus HUD and widget.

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
