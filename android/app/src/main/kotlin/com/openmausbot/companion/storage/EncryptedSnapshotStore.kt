package com.openmausbot.companion.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import com.openmausbot.companion.core.SnapshotStore
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class EncryptedSnapshotStore internal constructor(
    private val directory: () -> File,
    private val keyFor: (create: Boolean) -> SecretKey?,
    private val maxDiskBytes: Long = 24L * 1024 * 1024,
    private val maxEntryBytes: Int = 4 * 1024 * 1024,
) : SnapshotStore {
    constructor(context: Context) : this(
        directory = { File(context.applicationContext.noBackupFilesDir, "snapshots-v1") },
        keyFor = ::snapshotKey,
    )

    override suspend fun read(id: String, key: String): ByteArray? = onDisk {
        val file = File(directory(), entryName(id, key))
        val length = file.length()
        if (length !in OVERHEAD.toLong()..(maxEntryBytes.toLong() + OVERHEAD)) return@onDisk null
        val secret = keyFor(false) ?: return@onDisk null
        val encrypted = ByteArray(length.toInt())
        DataInputStream(file.inputStream()).use {
            it.readFully(encrypted)
            if (it.read() != -1) return@onDisk null
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, encrypted, 0, IV_BYTES))
        cipher.updateAAD(file.name.toByteArray())
        val bytes = cipher.doFinal(encrypted, IV_BYTES, encrypted.size - IV_BYTES)
        file.setLastModified(System.currentTimeMillis())
        bytes
    }

    override suspend fun write(id: String, key: String, bytes: ByteArray) {
        if (bytes.size > maxEntryBytes) return
        onDisk {
            val dir = directory()
            if (!dir.isDirectory && !dir.mkdirs()) return@onDisk
            val pending = File(dir, PENDING_NAME)
            Files.deleteIfExists(pending.toPath())
            val target = File(dir, entryName(id, key))
            val cipher = newEncryptionCipher() ?: return@onDisk
            check(cipher.iv.size == IV_BYTES)
            cipher.updateAAD(target.name.toByteArray())
            val encrypted = cipher.doFinal(bytes)
            if (!reserveSpace(dir, target, IV_BYTES.toLong() + encrypted.size)) return@onDisk

            try {
                FileOutputStream(pending).use {
                    it.write(cipher.iv)
                    it.write(encrypted)
                    it.fd.sync()
                }
                Files.move(pending.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(pending.toPath())
            }
        }
    }

    override suspend fun clear(id: String) {
        onDisk {
            val dir = directory()
            val prefix = "${digest(id)}-"
            entries(dir).filter { it.name.startsWith(prefix) }.forEach { it.delete() }
            File(dir, PENDING_NAME).delete()
        }
    }

    override suspend fun clearAll() {
        onDisk {
            val dir = directory()
            entries(dir).forEach { it.delete() }
            File(dir, PENDING_NAME).delete()
        }
    }

    private fun newEncryptionCipher(): Cipher? {
        val secret = keyFor(true) ?: return null
        return try {
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, secret) }
        } catch (failure: KeyPermanentlyInvalidatedException) {
            // No entry can be decrypted after Android permanently invalidates its key.
            val dir = directory()
            entries(dir).forEach { it.delete() }
            openKeystore().deleteEntry(KEY_ALIAS)
            val replacement = keyFor(true) ?: return null
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, replacement) }
        }
    }

    private fun reserveSpace(dir: File, target: File, incoming: Long): Boolean {
        if (incoming + target.length() > maxDiskBytes) return false
        val files = entries(dir)
        val candidates = files.filter { it != target }.sortedBy(File::lastModified).iterator()
        var bytes = files.sumOf(File::length) + incoming
        var count = files.size + if (target in files) 0 else 1
        while (bytes > maxDiskBytes || count > MAX_ENTRIES) {
            if (!candidates.hasNext()) return false
            val oldest = candidates.next()
            val length = oldest.length()
            if (oldest.delete()) {
                bytes -= length
                count--
            }
        }
        return true
    }

    private fun entries(dir: File): List<File> {
        if (!dir.exists()) return emptyList()
        val files = dir.listFiles { file -> file.isFile && ENTRY_NAME.matches(file.name) }
        return files?.toList() ?: throw IOException("Snapshot directory is unreadable")
    }

    private suspend fun <T> onDisk(block: () -> T): T? = withContext(Dispatchers.IO) {
        diskMutex.withLock {
            try {
                block()
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                null
            }
        }
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "companion_snapshot_cache_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val OVERHEAD = IV_BYTES + TAG_BITS / 8
        const val MAX_ENTRIES = 256
        const val PENDING_NAME = "pending"
        val ENTRY_NAME = Regex("[0-9a-f]{64}-[0-9a-f]{64}")
        val diskMutex = Mutex()

        fun digest(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).toHexString()

        fun entryName(id: String, key: String): String = "${digest(id)}-${digest(key)}"

        fun openKeystore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

        fun snapshotKey(create: Boolean): SecretKey? {
            val existing = openKeystore().getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null || !create) return existing
            val specification = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
                .apply { init(specification) }
                .generateKey()
        }
    }
}
