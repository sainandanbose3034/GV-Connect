# SensorProbe archive

This diagnostic app is a reconstruction of the project's first Android Auto probe. It displays vehicle speed and host theme and does not record trips. See the [project history](../../docs/project-history.md) for the observations from the original vehicle diagnostic.

The archive is a standalone build. Use JDK 17 or 21, Gradle 9.3.1, Android SDK Platform 34, and Build Tools 37.0.0. With `ANDROID_HOME` configured, run this from the repository root.

```sh
gradle -p archive/sensor-probe assembleDebug --no-daemon --console=plain
```

Find the APK in `archive/sensor-probe/build/outputs/apk/debug/`. It shares `com.telesync.sensorprobe` with GV-Connect. See the [setup guide](../../docs/setup.md) before changing installed versions.
