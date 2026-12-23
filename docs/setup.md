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

The profile is for parked development and local DHU testing. A telemetry HUD does not fulfill Google's turn-by-turn navigation requirements. The host controls Coolwalk placement and what appears while driving. [Android for Cars quality requirements](https://developer.android.com/docs/quality-guidelines/car-app-quality)

## GV-Connect 1.1.0

1. Download the debug APK from the [GV-Connect release](https://github.com/sainandanbose3034/GV-Connect/releases/tag/v1.1.0).
2. Open the phone app. In **Settings**, grant car speed permission. Notification permission is optional and enables the ongoing trip alert.
3. Connect Android Auto and open **GV-Connect** on the head unit. **Live Trip** remains gated until GV-Connect itself has a car session. An activity-only launch cannot provide the vehicle speed feed.
4. Start and stop a test trip. Look for the result in **History** and filter or share it from **Reports**. The dashboard shows unavailable speed when the host has no valid reading.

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
