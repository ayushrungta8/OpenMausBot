package com.openmausbot.companion.ui

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class UpdateFileProvider : FileProvider()

internal suspend fun downloadForkUpdate(context: Context, update: ForkUpdate): Uri = withContext(Dispatchers.IO) {
    val apkUrl = URL(update.installer)
    val name = "OpenMausBot-android.apk"
    val checksum = readDownload(URL(apkUrl, "SHA256SUMS-android.txt")) { stream ->
        val bytes = ByteArray(4_097)
        var count = 0
        while (count < bytes.size) {
            val size = stream.read(bytes, count, bytes.size - count)
            if (size < 0) break
            count += size
        }
        val fields = bytes.decodeToString(endIndex = count).trim().split(Regex("\\s+"))
        if (count > 4_096 || fields.size != 2 || fields[1] != name ||
            !fields[0].matches(Regex("[0-9a-fA-F]{64}"))) throw IOException("Invalid update checksum")
        fields[0].lowercase()
    }
    val folder = File(context.cacheDir, "updates")
    if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Can’t stage the update")
    val expired = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L
    folder.listFiles()?.filter { it.lastModified() < expired }?.forEach { it.delete() }
    val apk = File.createTempFile("OpenMausBot-", ".apk", folder)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        readDownload(apkUrl) { stream ->
            apk.outputStream().buffered().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    ensureActive()
                    val size = stream.read(buffer)
                    if (size < 0) break
                    total += size
                    if (total > 256 * 1024 * 1024) throw IOException("Update is too large")
                    digest.update(buffer, 0, size)
                    output.write(buffer, 0, size)
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != checksum) throw IOException("Update checksum did not match")
        val archive = context.packageManager.getPackageArchiveInfo(apk.path, 0)
        if (archive == null || archive.packageName != context.packageName ||
            PackageInfoCompat.getLongVersionCode(archive) != ForkReleaseLookup.versionCode(update.version)) {
            throw IOException("Update package does not match this app")
        }
        FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
    } catch (error: Throwable) {
        apk.delete()
        throw error
    }
}

private fun <T> readDownload(url: URL, read: (java.io.InputStream) -> T): T {
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("Update download failed")
        return connection.inputStream.use(read)
    } finally {
        connection.disconnect()
    }
}
