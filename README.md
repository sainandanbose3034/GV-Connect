# GV-Connect

Trip recorder for Android and Android Auto. The package is `com.telesync.sensorprobe`.

## Build

Use Gradle 9.3.1, JDK 17 or 21, Android SDK Platform 37.0, and Build Tools 37.0.0. Set `ANDROID_HOME` to the SDK directory or configure `sdk.dir` in `local.properties`.

```sh
gradle assembleDebug --no-daemon --console=plain
gradle testDebugUnitTest --no-daemon --console=plain
```

## Record a trip

1. Open GV-Connect. In Settings, grant CAR_SPEED for vehicle speed. Enable trip notifications if desired.
2. Open the app in Android Auto on a host supporting Car App API 3 or later. Check Live Speed before recording. If permission was denied, grant it on the phone and reopen the car screen.
3. Choose Start Trip and then Stop Trip. Recording continues while the screen is hidden. Destroying the car screen also ends and saves an active trip. Process termination can lose an unfinished trip.
4. Review completed trips in History or open Reports to filter and export CSV. Profiles in Drivers separate trips by driver. Clear saved trips requires confirmation.

The logger uses raw speed with display speed as a fallback. It holds the previous speed between readings, drops intervals longer than five seconds and breaks integration on unavailable readings. Average speed includes all elapsed time, including stops and missing data. A trip without readings saves zero distance and zero samples.

Completed trips are appended to a JSON array in app-private files/trips.json. Start and end timestamps are Unix milliseconds. Duration uses a monotonic clock. Inspect a debug installation with:

```sh
adb shell run-as com.telesync.sensorprobe cat files/trips.json
```

The car screen uses a NavigationTemplate surface with a compact HUD and follows Android Auto's night mode. Vehicle speed comes from Android Auto's speed listener. The live dashboard requires an active GV-Connect car session. The activity follows the Android display's light or dark mode and has an optional wallpaper color setting. Android Auto controls notification and launcher placement.
