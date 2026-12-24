package com.telesync.sensorprobe

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.Executors

class UpdateFileProvider : FileProvider()

internal class UpdateUi(private val activity: MainActivity) {
    private val preferences = activity.getSharedPreferences("app_updates", Activity.MODE_PRIVATE)
    private var download: AppUpdates.Download? = null
    private var busy = false
    private val permission = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val update = download ?: return@registerForActivityResult
        if (activity.packageManager.canRequestPackageInstalls()) install(update)
        else message("Installation permission required", "Allow GV-Connect to install unknown apps, or use Google Play.")
    }
    private val installer = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val code = result.data?.getIntExtra("android.intent.extra.INSTALL_RESULT", Int.MIN_VALUE)
            ?.takeUnless { it == Int.MIN_VALUE }
        val text = "Android installer result: ${result.resultCode}" + (code?.let { "\nPackage result: $it" } ?: "")
        preferences.edit().putString("result", text).apply()
        if (result.resultCode != Activity.RESULT_OK) message("Installer closed",
            "Android did not report a successful installation. Check the installer message and available storage.", text)
    }

    fun check() {
        if (busy) return
        busy = true
        val progress = MaterialAlertDialogBuilder(activity).setTitle("Checking GitHub")
            .setMessage("Downloading and verifying the latest APK…").setCancelable(false).show()
        val context = activity.applicationContext
        worker.execute {
            val result = runCatching { AppUpdates.download(context) }
            activity.runOnUiThread {
                busy = false
                if (activity.isDestroyed || activity.isFinishing) {
                    result.getOrNull()?.file?.delete()
                    return@runOnUiThread
                }
                progress.dismiss()
                result.onSuccess { update ->
                    download = update
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("Install GV-Connect ${update.versionName}?")
                        .setMessage("Update code ${update.versionCode}. Android will ask you to confirm. A GitHub APK update may change the recorded installer. Use Google Play if you need Play to remain the installer.")
                        .setNegativeButton("Cancel", null)
                        .setNeutralButton("Show details") { _, _ -> details(update.details) { confirm(update) } }
                        .setPositiveButton("Continue") { _, _ -> confirm(update) }
                        .show()
                }.onFailure {
                    message("Update unavailable", it.message ?: "Could not prepare the update.", it.toString())
                }
            }
        }
    }

    fun openPlay() {
        val app = activity.packageName
        val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$app"))
            .setPackage("com.android.vending")
        runCatching { activity.startActivity(store) }.onFailure {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$app"))) }
                .onFailure { message("Google Play unavailable", "No app could open the Google Play listing.") }
        }
    }

    fun showSource() {
        val version = AppUpdates.version(activity.packageManager.getPackageInfo(activity.packageName, 0))
        val source = runCatching { AppUpdates.source(activity) }.getOrNull()
        val attempted = preferences.getLong("requested", -1)
        val before = preferences.getLong("before", -1)
        val summary = if (Build.VERSION.SDK_INT < 30) "Android 11 or later is required to inspect the install source."
            else "Installing package: ${source?.first ?: "Unavailable"}\nInitiating package: ${source?.second ?: "Unavailable"}"
        val report = buildString {
            appendLine("Installed version code: $version")
            if (attempted >= 0) appendLine("Last requested version: $attempted")
            if (attempted > before && version >= attempted) appendLine("The requested version is now installed.")
            preferences.getString("result", null)?.let { append(it) }
        }
        message("Update diagnostics", summary, report)
    }

    private fun confirm(update: AppUpdates.Download) {
        if (activity.packageManager.canRequestPackageInstalls()) install(update)
        else MaterialAlertDialogBuilder(activity).setTitle("Allow APK installation")
            .setMessage("In Android settings, allow GV-Connect to install apps from this source. Android will still ask you to confirm the update.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open settings") { _, _ ->
                runCatching { permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}"))) }
                    .onFailure { message("Could not open settings", "Android did not provide an installation settings screen.", it.toString()) }
            }.show()
    }

    @Suppress("DEPRECATION")
    private fun install(update: AppUpdates.Download) {
        runCatching {
            check(update.file.isFile) { "Cached APK is missing. Check for updates again." }
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", update.file)
            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            val systemInstaller = activity.packageManager.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY)
                ?.activityInfo ?: error("No system package installer is available.")
            intent.component = ComponentName(systemInstaller.packageName, systemInstaller.name)
            val current = activity.packageManager.getPackageInfo(activity.packageName, 0)
            preferences.edit().putLong("requested", update.versionCode).putLong("before", AppUpdates.version(current))
                .putString("result", "Opened installer: ${systemInstaller.packageName}").apply()
            installer.launch(intent)
        }.onFailure {
            message("Could not open installer", it.message ?: "Android rejected the installer request.", it.toString())
        }
    }

    private fun message(title: String, body: String, log: String? = null) {
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(body).setPositiveButton("OK", null)
            .apply { if (log != null) setNeutralButton("Show details") { _, _ -> details(log) } }.show()
    }

    private fun details(log: String, onClose: (() -> Unit)? = null) {
        MaterialAlertDialogBuilder(activity).setTitle("Details").setMessage(log)
            .setPositiveButton("Close") { _, _ -> onClose?.invoke() }.show()
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor()
    }
}
