# Setup and testing

## Check the build before installing

Download the APK from its GitHub release and compare its SHA-256 with the release checksum. The AAB on the Trip Logger release is for Play Console and cannot be installed directly with ADB.

All releases share the package ID `com.telesync.sensorprobe`. The original Trip Logger is signed with its historical key. GV-Connect and the reconstructed SensorProbe are standard debug builds signed with the Android Debug certificate (`CN=Android Debug`). Stock Android Auto does not automatically trust arbitrary APKs downloaded directly from GitHub; for Android Auto testing, use the Desktop Head Unit (DHU) or Google Play Internal App Sharing / Internal Testing. Android requires compatible signing for in-place upgrades, and a lower version code normally cannot replace a newer build. Export any trips you want to keep before removing an installed copy. Uninstalling deletes its app-private data.

ADB installation is useful for checking the phone interface. In each release's setup command, run the command from the directory containing the downloaded APK. Android Auto host acceptance is a separate check.

## Android Auto and the Desktop Head Unit

1. Follow the official [Android for Cars testing guide](https://developer.android.com/training/cars/testing) to enable developer mode and start the head unit server on the phone.
2. Connect the phone over USB with ADB authorized. Forward the server port with `adb forward tcp:5277 tcp:5277`.
3. Run `desktop-head-unit -c /absolute/path/to/grand-vitara-dhu.ini` from the DHU installation. The repository's [Grand Vitara profile](grand-vitara-dhu.ini) reproduces the screen and sensor configuration recorded during development. A profile flag does not guarantee the host returns a reading.
4. Open the target app from the Android Auto launcher. A rejection such as `PACKAGE_FAILED_ALL_CHECKS` means the host did not accept the package. Google describes trusted-source testing options, including [Internal App Sharing](https://support.google.com/googleplay/android-developer/answer/9844679), and the limitations of its Unknown sources developer setting in the testing guide.

The profile is for parked development and local DHU testing. A telemetry HUD does not fulfill Google's turn-by-turn navigation requirements. The host controls Coolwalk placement and what appears while driving — on `800×480` displays, opening GV-Connect replaces Google Maps in the primary navigation slot, while switching back to Google Maps keeps the session running in the background. Android Auto does not currently provide a slot to stack a custom third-party telemetry card under YouTube Music. [Android for Cars quality requirements](https://developer.android.com/docs/quality-guidelines/car-app-quality)

In **DHU 2.1-linux**, interactive `parking_brake` and `gear` console commands are not available even when enabled in the profile:
- Use `restrict none` / `restrict all` (or `U` / `Shift + U` in the DHU window) to test host driving restrictions.
- Use `speed <m/s>` (for example `speed 10` for 36 km/h, `speed 0` for stationary) to drive GV-Connect's speed, distance, and inferred auto-pause logic.

## GV-Connect 1.1.5

1. Download the debug APK from the [GV-Connect 1.1.5 release](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.5) and verify it against `GV-Connect-1.1.5-SHA256SUMS.txt`.
2. Upgrade in place over an earlier compatible GV-Connect debug build (`com.telesync.sensorprobe`, `versionCode 7` replaces `versionCode 6`) so saved drivers and trip history stay intact.
3. Open the phone app and use the floating bottom glass slider bar to switch between **Live**, **History**, **Reports**, **Fleet**, **Drivers**, and **Settings**.
4. Under **Settings → Appearance**, pick an **App & HUD theme** (`Sage`, `Ocean`, `Amber`, `Crimson`, `Graphite`) or enable **Match phone colors** on Android 12+. The selected palette applies across the entire phone app, car HUD, and widget.
5. Under **Settings → Sensors & alerts**, grant car speed permission (notification permission is optional), and configure **Ask for driver on Android Auto connect**, **Auto-start trip above 15 km/h**, **Speed limit alert (OSL)**, **Peak hours weighting**, and **Auto-pause delay**.
6. Optional: open **Fleet**, enter or generate a shared **Fleet code**, enable **Join & share with fleet**, and use **Request update** / **Publish now** to sync trip snapshots on demand across paired phones (AES-256-GCM encrypted over TLS MQTT with LAN UDP fallback; no live speed or GPS shared).

## Earlier GV-Connect builds

- **[GV-Connect 1.1.4](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.4)** (`versionCode 6`): 45° chamfered glass UI, theme presets, resizable glass widget, connect-time driver picker, auto-start (> 15 km/h), and configurable auto-pause delay.

- **[GV-Connect 1.1.3](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.3)** (`versionCode 5`): Notification crash fix, 5-second checkpoint recovery, Pause/Resume controls, and capped 5-second speed integration.
- **[GV-Connect 1.1.2](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.2)** (`versionCode 4`): Archived debug build superseded by `1.1.3`. Contains the confirmed `InvalidParameterException` crash in `TripNotification.publish` when starting a trip; see the release notes and linked issues before installing.
- **[GV-Connect 1.1.0](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.0)** (`versionCode 2`): Initial GV-Connect debug release with the car connection gate and compact HUD.

## Grand Vitara Trip Logger 1.0

1. Download the original APK from the [Trip Logger release](https://github.com/sainandanbose3034/GV-Connect/releases/tag/trip-logger-v1.0).
2. Open the phone app and grant car speed permission.
3. Open **Grand Vitara Trip Logger** in Android Auto. Start and stop a trip on the car screen.
4. Open the phone app to verify the saved trip. The archived build has its own historical signing certificate.

## SensorProbe 0.1.0

1. Download the reconstruction APK from the [SensorProbe release](https://github.com/sainandanbose3034/GV-Connect/releases/tag/sensorprobe-v0.1.0-reconstructed).
2. Open **SensorProbe** on the phone and grant car speed permission.
3. Open **SensorProbe** in Android Auto. Check the speed row and day/night status. SensorProbe reports the host response and does not save trips.

The reconstruction is a small source-backed baseline. The original diagnostic binary and private capture are not release assets.
