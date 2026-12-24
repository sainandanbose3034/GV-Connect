package com.telesync.sensorprobe

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal object AppUpdates {
    private const val repo = "sainandanbose3034/GV-Connect"
    private const val maxApkBytes = 100L * 1024 * 1024
    private const val reserveBytes = 8L * 1024 * 1024

    data class Download(val file: File, val versionCode: Long, val versionName: String, val details: String)

    @Suppress("DEPRECATION")
    private val signingFlag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    fun version(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { it.toCharsString() }.toSet()
    }

    fun verify(context: Context, file: File): PackageInfo {
        val manager = context.packageManager
        val candidate = manager.getPackageArchiveInfo(file.path, signingFlag)
            ?: throw IOException("Android could not read the APK or verify its signature.")
        if (candidate.packageName != context.packageName) throw IOException("APK package name does not match GV-Connect.")
        if (!candidate.splitNames.isNullOrEmpty()) throw IOException("This update requires a single universal APK.")
        val current = manager.getPackageInfo(context.packageName, signingFlag)
        val expected = signers(current)
        if (expected.isEmpty() || signers(candidate) != expected) throw IOException("APK signing key does not match this installation.")
        if (version(candidate) < version(current)) throw IOException("APK version is older than the installed version.")
        return candidate
    }

    fun source(context: Context): Pair<String?, String?> {
        if (Build.VERSION.SDK_INT < 30) return null to null
        val info = context.packageManager.getInstallSourceInfo(context.packageName)
        return info.installingPackageName to info.initiatingPackageName
    }

    fun download(context: Context): Download {
        val release = request("https://api.github.com/repos/$repo/releases/latest") { connection ->
            val content = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val chars = CharArray(512 * 1024)
                var length = 0
                while (length < chars.size) {
                    val count = reader.read(chars, length, chars.size - length)
                    if (count < 0) break
                    length += count
                }
                if (length == chars.size) throw IOException("GitHub release metadata is too large.")
                String(chars, 0, length)
            }
            JSONObject(content)
        }
        val assets = release.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .filter { it.optString("name").endsWith(".apk", ignoreCase = true) }.singleOrNull()
            ?: throw IOException("Latest GitHub release must contain exactly one universal APK.")
        val size = apk.optLong("size")
        if (size !in 1..maxApkBytes) throw IOException("Invalid APK size in release metadata.")
        val directory = File(context.cacheDir, "updates")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create the update cache.")
        if (StatFs(directory.path).availableBytes < size + reserveBytes) throw IOException("Not enough storage for the update.")
        val url = apk.getString("browser_download_url")
        if (!url.startsWith("https://github.com/$repo/releases/download/")) throw IOException("Unexpected GitHub asset URL.")
        val expected = if (apk.isNull("digest")) null else apk.getString("digest").removePrefix("sha256:")
        if (expected != null && !expected.matches(Regex("[0-9a-fA-F]{64}"))) throw IOException("Invalid release checksum.")
        val file = File.createTempFile("gv-update-", ".apk", directory)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            request(url) { connection ->
                connection.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > size) throw IOException("APK is larger than the release metadata.")
                            hash.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                        if (total != size) throw IOException("Incomplete APK download.")
                    }
                }
            }
            val actual = hash.digest().joinToString("") { "%02x".format(it) }
            if (expected != null && !expected.equals(actual, ignoreCase = true)) throw IOException("APK SHA-256 checksum mismatch.")
            val info = verify(context, file)
            directory.listFiles()?.filter { it != file && System.currentTimeMillis() - it.lastModified() > 86_400_000L }
                ?.forEach { it.delete() }
            return Download(file, version(info), info.versionName.orEmpty(),
                "GitHub release: ${release.optString("tag_name")}\nAsset: ${apk.getString("name")}\nBytes: $size\nSHA-256: $actual\nSigning certificate verified.")
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
    }

    private fun <T> request(address: String, read: (HttpURLConnection) -> T): T {
        var url = URL(address)
        repeat(5) {
            val host = url.host
            if (url.protocol != "https" || host !in setOf("api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")) {
                throw IOException("Unexpected download server.")
            }
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                val status = connection.responseCode
                if (status == 200) return read(connection)
                if (status in setOf(301, 302, 303, 307, 308)) {
                    url = URL(url, connection.getHeaderField("Location") ?: throw IOException("Missing download redirect."))
                } else throw IOException("GitHub update request failed (HTTP $status).")
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many download redirects.")
    }
}
