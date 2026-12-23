# Setup and testing

## Check the build before installing

Download the APK from its GitHub release and compare its SHA-256 with the release checksum. The AAB on the Trip Logger release is for Play Console and cannot be installed directly with ADB.

All releases share the package ID `com.telesync.sensorprobe`. The original Trip Logger is signed with its historical key. GV-Connect and the reconstructed SensorProbe use debug signing. A patched copy may use a different signature or package suffix. Android requires compatible signing for in-place upgrades, and a lower version code normally cannot replace a newer build. Export any trips you want to keep before removing an installed copy. Uninstalling deletes its app-private data.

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

## GV-Connect 1.1.3

1. Download the debug APK from the [GV-Connect 1.1.3 release](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.3) and verify it against `GV-Connect-1.1.3-SHA256SUMS.txt`.
2. Upgrade in place over an earlier debug-signed GV-Connect build (`com.telesync.sensorprobe`, `versionCode 5` replaces `versionCode 4`) with `adb install -r GV-Connect-1.1.3-debug.apk`. This preserves saved drivers and trip history.
3. Open the phone app. In **Settings**, grant car speed permission. Notification permission is optional and enables the ongoing trip alert.
4. Connect Android Auto and open **GV-Connect** on the head unit. When projection is active without a GV-Connect session, **Live Trip** prompts you to open GV-Connect from the car launcher. An activity-only launch cannot provide the vehicle speed feed.
5. Tap **Start Trip** (or **Resume Previous Trip** to continue the active driver's latest saved trip under its original ID). Controls use **Pause Trip** / **Resume Trip**; trips finalize automatically when Android Auto disconnects.
6. Trips checkpoint atomically every 5 seconds while vehicle speed samples arrive and recover into **History** after an abrupt process exit. Continuous valid near-zero vehicle speed for 120 seconds triggers an inferred auto-pause (resumes on motion); because Car App Library 1.4.0 exposes no projected parking-brake or gear API, prolonged stops can trigger it too.
7. Check saved trips in **History** and filter or share CSV exports from **Reports**.

## Earlier GV-Connect builds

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
