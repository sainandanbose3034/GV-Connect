<p align="center">
  <img src="docs/assets/gv-connect.svg" width="960" alt="GV-Connect · Private trip logging for the Grand Vitara">
</p>

<p align="center">
  <a href="https://github.com/sainandanbose3034/GV-Connect/releases/latest"><strong>Download GV-Connect</strong></a> ·
  <a href="docs/setup.md">Setup guide</a> ·
  <a href="docs/project-history.md">Project history</a> ·
  <a href="https://github.com/sainandanbose3034/GV-Connect/releases">Release archive</a>
</p>

# GV-Connect

GV-Connect is my private, subscription-free trip logger for a **Maruti Suzuki Grand Vitara** with SmartPlay Pro+. I built it to replace the trip details, drive time, average speed, and driving analytics I wanted from Suzuki Connect. Trips and driver profiles stay in app-private storage, with CSV export when I want to analyze them elsewhere.

| Feature | What it does |
| --- | --- |
| Live Trip | Shows speed, distance, elapsed time, active safety alerts (`OSL` / `PD`), and a recording control when GV-Connect has an active Android Auto session. |
| Safety Scoring | Scores trips 0–100 from car-sensor speed, accelerometer, and gyroscope events (`HB`, `HA`, `HT`, `ABT`, `BAT`, `OSL`, `FAB`, `PD`, Peak/Leisure hours). Falls back cleanly to speed-only if a head unit omits IMU sensors. |
| Fleet | Optional encrypted on-demand sharing across paired GV-Connect phones over TLS MQTT (4G/5G/Wi-Fi) and LAN UDP. Uses your Fleet Code (AES-256-GCM) and never shares live speed or GPS. |
| Drivers & History | Keeps separate driver profiles and lets you browse individual or combined trip history offline. |
| Reports | Summarizes distance, drive time, speed, safety score, event breakdown, and optional `< 1 km` filter. Exports filtered trips to CSV. |
| Android Auto | Draws a themed 45°-chamfered glass telemetry HUD that adapts to the area supplied by the host. Compact placement and driving availability depend on the host. |
| Privacy | Vehicle telemetry uses Android Auto car sensors only. No smartphone location permission, phone IMU, GPS coordinates, or account. |

## Which build should I download?

| Build | Purpose |
| --- | --- |
| [GV-Connect 1.1.5](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.5) | Current Android 17 debug build with car-sensor safety scoring, encrypted on-demand Fleet sync, bottom glass slider bar, and full phone + HUD theming. |
| [GV-Connect 1.1.4](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.4) | Earlier debug build with 45° chamfered glass UI, theme presets, resizable glass widget, connect-time driver picker, auto-start (> 15 km/h), and configurable auto-pause delay. |
| [GV-Connect 1.1.3](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.3) | Earlier debug build with notification crash fix, checkpoint recovery, pause/resume, and capped 5 s speed integration. |
| [GV-Connect 1.1.2](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.2) | Archived debug build superseded by 1.1.3 (affected by the Start Trip notification crash). |
| [GV-Connect 1.1.0](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.0) | Earlier debug build with the car connection gate and compact HUD. |
| [Grand Vitara Trip Logger 1.0](https://github.com/sainandanbose3034/GV-Connect/releases/tag/trip-logger-v1.0) | Original signed recorder with live trip metrics and saved trips. |
| [SensorProbe 0.1.0](https://github.com/sainandanbose3034/GV-Connect/releases/tag/sensorprobe-v0.1.0-reconstructed) | Reconstructed diagnostic baseline for vehicle speed and host night mode. |

All builds share `com.telesync.sensorprobe`. Android treats them as versions of one package. Note: GitHub release APKs are standard debug builds signed with the Android Debug certificate for local/DHU testing and phone-only features; stock Android Auto does not automatically trust direct browser downloads from GitHub. Check the release notes before switching builds, especially if you have saved trips. [Setup and compatibility details](docs/setup.md)

## Build from source

Use JDK 17 or 21, Gradle 9.3.1, Android SDK Platform 37.0, and Build Tools 37.0.0. Set `ANDROID_HOME` or add `sdk.dir` to your local `local.properties`.

```sh
gradle assembleDebug --no-daemon --console=plain
gradle testDebugUnitTest --no-daemon --console=plain
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. SensorProbe has an [independent archive build](archive/sensor-probe/README.md).

GV-Connect is an independent project with no affiliation with Maruti Suzuki, Clarion, or Google.
