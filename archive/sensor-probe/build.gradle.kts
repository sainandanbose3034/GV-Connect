plugins {
    id("com.android.application") version "9.1.1"
}

android {
    namespace = "com.telesync.sensorprobe"
    compileSdk = 34
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "com.telesync.sensorprobe"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-reconstructed"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.car.app:app-projected:1.4.0")
}
