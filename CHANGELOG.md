# GV-Connect changelog

This document tracks the full evolution of **GV-Connect** (`com.telesync.sensorprobe`) — how it started from diagnosing the Grand Vitara head unit and grew into a full local trip logger, safety scorer, and encrypted fleet viewer.

---

## 1.1.6

- **Settings → App updates** adds a GitHub APK update check, a Google Play shortcut, and install source diagnostics.
- The GitHub flow downloads a single APK to private cache, checks the asset size and SHA-256 digest when available, and verifies the package name, signing certificate, and version code before opening Android's system installer for confirmation.
- Diagnostics show Android's installing and initiating package names and the installer result when available. A GitHub APK update can change the recorded install source. Use Google Play for Play-delivered updates.
- Version code **8**. The debug APK was built and checked against the installed 1.1.5 APK for matching package name and signing certificate. The existing 23 unit tests passed with the updater code. The GitHub Releases request returned HTTP 404 during verification, so the live download and install flow remains unverified.

## Journey at a glance

| Version | Milestone |
| --- | --- |
| `0.1.0` | **SensorProbe** — Diagnostic app built on Zorin OS to probe Android Auto sensors on the Maruti Suzuki Grand Vitara SmartPlay Pro+ (`Clarion DA2-M20E`, firmware `0750`, part `3A102-76T00`). |
| `1.0` | **Grand Vitara Trip Logger** — Original standalone recorder saving basic trip metrics on-device. |
| `1.1.0` | **GV-Connect** — Added car connection gate, multi-driver profiles, offline history, reports, CSV export, and compact Android Auto HUD. |
| `1.1.2` | Field drive surfaced a Start Trip notification crash (`InvalidParameterException`), parked/frozen metric reports, and an unconfirmed pill-mask clipping report. |
| `1.1.3` | **Trip reliability** — Fixed notification intent crash, added 5 s atomic checkpoint recovery, Resume Previous Trip, Pause/Resume controls, capped 5 s integration, 120 s inferred auto-pause, and corner/cutout insets. |
| `1.1.4` | **Glass UI & controls** — 45°-chamfered glass HUD/cards, 5 theme presets, resizable 50%-opacity home-screen widget, configurable auto-pause delay, auto-start (> 15 km/h), and connect-time driver prompt. |
| `1.1.5` (released `7f98a7a`) | **Safety scoring, Fleet & full theming** — Car-sensor 3-axis IMU safety scoring (`HB`, `HA`, `HT`, `ABT`, `BAT`, `OSL`, `FAB`, `PD`, Peak/Leisure hours), AES-256-GCM encrypted Fleet sync (TLS MQTT + LAN UDP), bottom slider tab bar, and consistent full phone-app theming. |
| `1.1.5` (post-release commit `465e935`) | **Material 3 polish** — Simplified Fleet screen to just **Fleet Code** + **Join/Leave** with automatic requests only while viewing; changed bottom slider to a solid overflowing Material 3 pill with magnified active text. |
| `1.1.6` | **App updates** — GitHub APK verification, system installer handoff, and install source diagnostics. |

---

## 1.1.5 post-release changes (commit `465e935`)

Changes in `GlassPill.kt` and `MainActivity.kt`:

- **Simplified Material 3 Fleet screen (`MainActivity.kt`):**
  - Replaced the cluttered multi-field setup card (device name, broker, toggle switch, Generate/Save/Request/Publish buttons, long description) with a single clean Material 3 card containing **only** an outlined **Fleet Code** field (`TextInputLayout`) and a **Join / Leave** button.
  - **Auto-request only while viewing:** Opening the **Fleet** tab (or tapping **Join**) triggers an immediate encrypted request and refreshes every 5 s only while the Fleet tab is visible and resumed. Leaving the tab or closing the app stops requests immediately.
  - Peer cards and completed fleet trip cards render cleanly underneath using Material 3 cards only once joined and data arrives.
  - Backend encryption (`AES-256-GCM`), MQTT 3.1.1 over TLS (`broker.emqx.io:8883`), and LAN UDP (`45777`) fallback remain automatic in `Fleet.kt`.
- **Material 3 solid pill bottom slider (`GlassPill.kt`, `MainActivity.kt`):**
  - Replaced the translucent glass slider bar and pebble with a solid Material 3 pill track (`surfaceContainer`) and solid overflowing active pill (`primary`, subtle drop shadow, no gradients or glass transparency).
  - Kept the active tab label magnified (`+16%`, medium weight, `onPrimary`) inside the moving pill while inactive labels stay muted (`onSurfaceMuted`).

---

## 1.1.5 (committed `7f98a7a`, released as `v1.1.5`)

- **Local driving-safety scoring (`TripEngine.kt`, car sensors only):**
  - Upgraded `CarHardwareManager` car accelerometer and gyroscope listeners from `UPDATE_RATE_UI` to `UPDATE_RATE_NORMAL` with graceful fallback when a host omits or restricts IMU sensors (`SecurityException`, `UnsupportedOperationException`, or non-`STATUS_SUCCESS`).
  - Full 3-axis `(x, y, z)` capture with orientation-agnostic gravity low-pass filtering, gyro yaw-rate magnitude, and 15 s rolling ring buffers. No phone IMU, phone GPS, location permission, maps, or cloud APIs.
  - Added top-level `SafetyConfig` threshold block and new metrics:
    - **Harsh Braking (`HB`)** & **Harsh Acceleration (`HA`)** (3 s cooldown, corroborated by speed `dv/dt` and car IMU when available)
    - **Harsh Turn (`HT`)** (gyro yaw magnitude while moving, 3 s cooldown)
    - **Acceleration Before Turn (`ABT`)** & **Braking After Turn (`BAT`)** (compound sequence within 4 s of a turn)
    - **Over Speed Limit (`OSL`)** (configurable `Off` / `60` / `80` / `90` / `100` / `120 km/h`, 4 km/h hysteresis, episode count + `overSpeedMs` duration)
    - **Frequent Acceleration & Braking (`FAB`)** (3+ HA/HB within 45 s window, 45 s cooldown)
    - **Prolonged Driving (`PD`)** (> 3 h continuous driving alert, resets after ≥ 15 min rest)
    - **Peak Hrs / Leisure Hrs** offline local time-of-day weighting (`08:00–11:00` and `17:00–21:00`, `1.25x`, toggleable in Settings)
  - Distance-normalized 0–100 `safetyScore(...)` (`N/A` below `2 km`, rating bands `85–100 Excellent`, `68–84 Good`, `50–67 Fair`, `< 50 Needs Focus`).
  - Live alert badge (`OSL` / `PD 3h+`) surfaced compactly on `CarHud.kt`, `GvTripWidgetProvider.kt`, and the trip notification.
- **Persistence & Reports (`TripStore.kt`, `Reports.kt`):**
  - Extended `Trip` and `TripJson` with backward-compatible defaults (`accelBeforeTurnCount`, `brakeAfterTurnCount`, `overSpeedCount`, `overSpeedMs`, `frequentAccelBrakeCount`, `prolongedDrivingCount`, `peakHoursEventCount`, `carImuAvailable`).
  - Appended 9 new columns to CSV export without breaking existing column order.
  - Added `Car IMU` / `Speed only` badge, full event breakdown in Trip Detail/Reports, and **"Exclude trips < 1 km"** filter toggle.
- **Fleet live network (`Fleet.kt`, `AndroidManifest.xml`):**
  - Added `INTERNET` and `ACCESS_NETWORK_STATE` permissions only (no location permission).
  - Pure-Kotlin MQTT 3.1.1 over TLS client (`MqttCodec`, `MqttTlsFleetTransport`, default `broker.emqx.io:8883`, SHA-256 hashed topic) + `LanFleetTransport` (UDP broadcast `45777`).
  - End-to-end **AES-256-GCM** encryption keyed by the shared Fleet Code.
  - On-demand request/reply sync plus retained completed trip summaries (`fleet-trips.json`, deduped by `tripId`, max 100). Live speed, Car IMU status, and GPS are never shared.
- **Bottom navigation & full phone theming (`GlassPill.kt`, `Reports.kt`, `MainActivity.kt`):**
  - Moved navigation tabs to the bottom inside a draggable overflowing slider bar (with gradients removed).
  - Added `AppPalette` light/dark tokens to all 5 presets (`Sage`, `Ocean`, `Amber`, `Crimson`, `Graphite`) and wired both preset and Material You colors consistently across the phone app (root, system bars, header, Live, Fleet, History chips, Reports chart, Settings, switches, buttons, cards, text inputs, dialogs, dropdown spinners), HUD, and widget.
  - Expanded unit test suite to **23 tests** in `TripTest.kt`.

---

## 1.1.4 (committed `793679f` + `ef9deb6`, released as `v1.1.4`)

- Added **45°-chamfered transparent glass panel** design with clean typography sitting directly on the glass for the Android Auto HUD, phone **Live Trip** screen, and home-screen widget.
- Added **resizable home-screen widget** (`GvTripWidgetProvider`) with **50% opacity** (`0x80`) app-theme / Material You background fill and Start/Pause/Resume action (`ef9deb6`).
- Added **HUD & card theme** presets under **Settings → Appearance**: `Sage` (default), `Ocean`, `Amber`, `Crimson`, and `Graphite`.
- Added **Auto-pause delay** selector under **Settings → Sensors & alerts** (`15 s`, `30 s`, `1 min`, `2 min (default)`, `Off`).
- Added **Auto-start trip above 15 km/h** toggle under **Settings → Sensors & alerts**.
- Added **Ask for driver on Android Auto connect** prompt (with Settings toggle, default on) on both Android Auto and the phone, returning straight to the home screen after selection.

---

## 1.1.3 (committed `b4a91f5` + `74d2e91`, released as `v1.1.3`)

- Fixed the confirmed **Start Trip crash** (`InvalidParameterException` in `TripNotification.publish`): View and Pause/Resume notification actions now use separate explicit car service intents instead of copying a mutated `CarPendingIntent`.
- Added atomic **5-second checkpoints** (`active-trip.json`) with startup recovery into `trips.json` and upsert-by-ID continuation via **Resume Previous Trip**.
- Live distance previews the latest vehicle-speed interval and caps sample intervals at 5 seconds. Missing readings break the interval; paused time is excluded from trip duration.
- Changed automatic finalization to Android Auto disconnect instead of screen teardown. Added Pause/Resume controls on phone, HUD, and notification.
- Added inferred **auto-pause after 120 seconds** of continuous near-zero valid vehicle speed (`≤ 1 km/h`), resuming on motion (Car App Library 1.4.0 exposes no projected parking-brake or gear API).
- Phone layout now respects reported display rounded corners, cutouts, and system bars.
- Updated `docs/setup.md` and `README.md` with **DHU 2.1-linux** testing notes (`800×480`, `speed` / `restrict` commands). Created standalone local simulator wrapper `dhu_control.py` outside the repo.

---

## 1.1.2 field reports (archived, GitHub issues `#1`–`#4`)

- **Issue `#1` (closed in `1.1.3`):** Confirmed repeated Start Trip crashes from `InvalidParameterException` in `TripNotification.publish(GvApplication.kt:89)`.
- **Issue `#2` (open):** Android killed GV-Connect when Android Auto's `ProjectionStateProvider` died (distinct from the notification crash).
- **Issue `#3` (open):** Reported active trip disappearing after parking and trip metrics freezing while live speed kept changing.
- **Issue `#4` (open):** Reported title and first tab clipping inside a pill-shaped phone window (cause unconfirmed).

---

## 1.1.0 (committed `1df26cf` + `0b9bc95`)

- Initial **GV-Connect** Android app (`com.telesync.sensorprobe`) replacing the single-driver Trip Logger.
- Added Android Auto connection gate, compact HUD, multi-driver profiles (`DriverRepository.kt`), offline Trip History, Reports with charts and CSV export, and vehicle-speed-only telemetry policy (no phone location permission).
- Archived the reconstructed **SensorProbe 0.1.0** baseline and documented the Grand Vitara head-unit findings in `docs/project-history.md`.

---

## Grand Vitara Trip Logger 1.0 (pre-repo baseline)

- First standalone recorder for the Maruti Suzuki Grand Vitara using Android Auto vehicle speed to record and display trip duration, distance, and average speed with local storage.

---

## SensorProbe 0.1.0 (origin)

- Started by inspecting the **SmartPlay Pro+ Clarion DA2-M20E** head unit (`firmware 0750`, part `3A102-76T00`) and SmartPlay Pro Sync app, which exposed no continuous live telemetry or developer shell.
- Built **SensorProbe** on Zorin OS to capture Android Auto hardware sensor capabilities directly from the car:
  - **Available:** Speed (`2`), Parking brake (`6`, not exposed by Car App 1.4), Night mode (`9`), Location (`10`, unused), Driving status (`11`), Accelerometer (`14`), GPS satellite (`17`, unused), Gyroscope (`18`).
  - **Not exposed:** Fuel level, estimated range, odometer/mileage, radio, car control, vendor extensions.
- Set up local **Desktop Head Unit (DHU)** testing using the **800 × 480, 160 dpi, 60 fps, touch** Grand Vitara profile.

---

## Parked ideas (not implemented yet)

- **Quiet Android Auto rail card:** Experiment with `CATEGORY_NAVIGATION` + `setOngoing(true)` + `CarAppExtender` (`IMPORTANCE_DEFAULT` quiet rail, `IMPORTANCE_HIGH` on start/pause/resume).
- **Trip route map:** OpenStreetMap (`osmdroid`) + local `routes/<tripId>.json` behind an opt-in toggle (GPS source TBD).
- **OBD-II + ESP32 logger:** Separate read-only hardware phase for fuel level and odometer/mileage.
