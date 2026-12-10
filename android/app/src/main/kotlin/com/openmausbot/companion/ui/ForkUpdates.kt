package com.openmausbot.companion.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal data class ForkUpdate(val version: String, val installer: String)

@Serializable
private data class ForkRelease(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val assets: List<Asset>,
) {
    @Serializable
    data class Asset(
        val name: String,
        val state: String,
        @SerialName("browser_download_url") val download: String,
    )
}

internal object ForkReleaseLookup {
    private const val REPO = "ayushrungta8/OpenMausBot"
    private const val TAG_PREFIX = "ayush-v"
    private const val APK = "OpenMausBot-android.apk"
    private val version = Regex("""(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})-fork\.([1-9][0-9]?)""")
    private val json = Json { ignoreUnknownKeys = true }

    fun versionCode(name: String): Long? {
        val match = version.matchEntire(name) ?: return null
        val (major, minor, patch, revision) = match.destructured.toList().map(String::toLong)
        return (1_000_000L + major * 100_000_000 + minor * 100_000 + patch * 100 + revision)
            .takeIf { it <= 2_100_000_000 }
    }

    fun fromJson(installed: Long, body: String): ForkUpdate? {
        val release = json.decodeFromString<ForkRelease>(body)
        if (release.draft || release.prerelease || !release.tag.startsWith(TAG_PREFIX)) {
            throw IOException("Expected a stable fork release")
        }
        val name = release.tag.removePrefix(TAG_PREFIX)
        val code = versionCode(name) ?: throw IOException("Invalid fork release version")
        if (code <= installed) return null
        val installer = "https://github.com/$REPO/releases/download/${release.tag}/$APK"
        if (release.assets.none { it.name == APK && it.state == "uploaded" && it.download == installer }) {
            throw IOException("Release is missing its Android installer")
        }
        return ForkUpdate(name, installer)
    }

    suspend fun latest(installed: Long): ForkUpdate? = withContext(Dispatchers.IO) {
        val connection = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("Release lookup failed")
            try {
                fromJson(installed, connection.inputStream.bufferedReader().use { it.readText() })
            } catch (error: SerializationException) {
                throw IOException("Invalid release response", error)
            }
        } finally {
            connection.disconnect()
        }
    }
}

internal val LocalForkUpdates = staticCompositionLocalOf<ForkUpdates?> { null }

internal class ForkUpdates(
    private val context: Context,
    private val scope: CoroutineScope,
    private val installed: Long? = installedForkVersion(context),
    private val download: suspend (ForkUpdate) -> Uri = { downloadForkUpdate(context, it) },
    private val canInstall: () -> Boolean = { context.packageManager.canRequestPackageInstalls() },
    private val lookup: suspend (Long) -> ForkUpdate? = ForkReleaseLookup::latest,
) {
    private val preferences = context.getSharedPreferences("fork_updates", Context.MODE_PRIVATE)
    val enabled: Boolean get() = installed != null

    var checking by mutableStateOf(false)
        private set
    private var manualCheck = false
    private var lastAutomaticCheck: Long? = null
    private var installer: Uri? = null
    private var openedInstallSettings = false
    var downloading by mutableStateOf(false)
        private set
    var needsInstallPermission by mutableStateOf(false)
        private set
    val snackbar = SnackbarHostState()

    fun check(manual: Boolean) {
        val code = installed ?: return
        if (downloading || needsInstallPermission) return
        if (!manual) {
            val now = SystemClock.elapsedRealtime()
            if (checking || lastAutomaticCheck?.let { now - it < 3_600_000 } == true) return
            lastAutomaticCheck = now
        }
        manualCheck = manualCheck || manual
        if (checking) return
        checking = true
        scope.launch {
            val update = try {
                lookup(code)
            } catch (_: IOException) {
                if (finishCheck()) {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar("Couldn’t check for updates")
                }
                return@launch
            }
            val showResult = finishCheck()
            if (update != null) {
                if (!showResult && preferences.getString("last_notified_release", null) == update.version) return@launch
                preferences.edit().putString("last_notified_release", update.version).apply()
                snackbar.currentSnackbarData?.dismiss()
                val action = snackbar.showSnackbar(
                    "OpenMausBot ${update.version} is available",
                    "Update",
                    withDismissAction = true,
                    duration = SnackbarDuration.Long,
                )
                if (action == SnackbarResult.ActionPerformed && !downloading) {
                    downloading = true
                    val apk = try {
                        download(update)
                    } catch (_: IOException) {
                        null
                    } catch (_: IllegalArgumentException) {
                        null
                    } finally {
                        downloading = false
                    }
                    if (apk == null) {
                        val retry = snackbar.showSnackbar(
                            "Couldn’t download the update. Check your connection.",
                            "Retry",
                            withDismissAction = true,
                        )
                        if (retry == SnackbarResult.ActionPerformed) check(manual = true)
                    } else {
                        installer = apk
                        startInstaller()
                    }
                }
            } else if (showResult) {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar("OpenMausBot is up to date")
            }
        }
    }

    private fun startInstaller() {
        val apk = installer ?: return
        if (!canInstall()) {
            needsInstallPermission = true
            return
        }
        needsInstallPermission = false
        if (!openActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apk, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })) {
            reportInstallerFailure("Couldn’t open the installer.")
        }
    }

    fun allowInstallation() {
        if (openActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))) {
            openedInstallSettings = true
        } else {
            cancelInstallation()
            reportInstallerFailure("Couldn’t open install permissions.")
        }
    }

    fun cancelInstallation() {
        needsInstallPermission = false
        installer = null
    }

    fun resumeInstallation() {
        if (!openedInstallSettings) return
        openedInstallSettings = false
        startInstaller()
    }

    private fun reportInstallerFailure(message: String) {
        scope.launch {
            val retry = snackbar.showSnackbar(message, "Retry", withDismissAction = true)
            if (retry == SnackbarResult.ActionPerformed) {
                if (installer != null) startInstaller() else check(manual = true)
            }
        }
    }

    private fun openActivity(intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun finishCheck(): Boolean {
        val showResult = manualCheck
        manualCheck = false
        checking = false
        return showResult
    }
}

private fun installedForkVersion(context: Context): Long? {
    if (context.packageName != "com.openmausbot.companion.ayush") return null
    val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
    return packageInfo.versionName?.let(ForkReleaseLookup::versionCode)
        ?.takeIf { it == PackageInfoCompat.getLongVersionCode(packageInfo) }
}

@Composable
internal fun ForkUpdateNotice(updates: ForkUpdates, modifier: Modifier = Modifier) {
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        updates.check(manual = false)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        updates.resumeInstallation()
    }
    SnackbarHost(updates.snackbar, modifier)
    if (updates.downloading) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading update…") },
            text = { CircularProgressIndicator() },
            confirmButton = {},
        )
    }
    if (updates.needsInstallPermission) {
        AlertDialog(
            onDismissRequest = updates::cancelInstallation,
            title = { Text("Allow OpenMausBot to install updates") },
            text = { Text("Turn on Allow from this source in Android Settings, then return here to install the update.") },
            confirmButton = { TextButton(onClick = updates::allowInstallation) { Text("Open Settings") } },
            dismissButton = { TextButton(onClick = updates::cancelInstallation) { Text("Cancel") } },
        )
    }
}
