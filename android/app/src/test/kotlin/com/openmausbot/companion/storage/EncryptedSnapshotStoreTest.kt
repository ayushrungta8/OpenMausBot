package com.openmausbot.companion.storage

import java.io.File
import java.security.KeyStoreException
import javax.crypto.KeyGenerator
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class EncryptedSnapshotStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val payload = "private thread snapshot".toByteArray()

    @Test
    fun `a new store restores ciphertext using the same key`() = runBlocking {
        val dir = temporaryFolder.newFolder()
        val store = store(dir)
        store.write("../pairing", "thread/one", payload)
        val entry = entries(dir).single()
        assertTrue(entry.name.matches(Regex("[0-9a-f]{64}-[0-9a-f]{64}")))
        val firstCiphertext = entry.readBytes()
        assertFalse(firstCiphertext.toString(Charsets.ISO_8859_1).contains(payload.decodeToString()))
        assertContentEquals(payload, store(dir).read("../pairing", "thread/one"))

        store.write("../pairing", "thread/one", payload)
        assertFalse(firstCiphertext.contentEquals(entry.readBytes()))
        assertContentEquals(payload, store(dir).read("../pairing", "thread/one"))
    }

    @Test
    fun `moving files between partitions or keys cannot disclose snapshots`() = runBlocking {
        val dir = temporaryFolder.newFolder()
        val store = store(dir)
        store.write("pairing-a", "thread-a", payload)
        val source = entries(dir).single()
        val destinations = listOf("pairing-b" to "thread-a", "pairing-a" to "thread-b")
        for ((id, key) in destinations) {
            store.write(id, key, payload)
            val destination = entries(dir).single { it != source }
            source.copyTo(destination, overwrite = true)
            assertNull(store.read(id, key))
            assertTrue(destination.delete())
        }
        assertContentEquals(payload, store.read("pairing-a", "thread-a"))
    }

    @Test
    fun `corruption and unavailable keys are cache misses`() = runBlocking {
        val dir = temporaryFolder.newFolder()
        val store = store(dir)
        store.write("pairing", "thread", payload)
        val unavailable = EncryptedSnapshotStore({ dir }, { throw KeyStoreException("locked") })
        assertNull(unavailable.read("pairing", "thread"))
        unavailable.write("pairing", "thread", ByteArray(20))
        assertContentEquals(payload, store.read("pairing", "thread"))

        val file = entries(dir).single()
        val ciphertext = file.readBytes()
        ciphertext[ciphertext.lastIndex] = (ciphertext.last().toInt() xor 1).toByte()
        file.writeBytes(ciphertext)
        assertNull(store.read("pairing", "thread"))
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(store.read("pairing", "thread"))

        store.write("pairing", "thread", payload)
        assertContentEquals(payload, store.read("pairing", "thread"))
    }

    @Test
    fun `writes evict older entries and reject oversized entries`() = runBlocking {
        val dir = temporaryFolder.newFolder()
        val store = EncryptedSnapshotStore({ dir }, { secret }, maxDiskBytes = 120, maxEntryBytes = 32)
        val block = ByteArray(32)
        store.write("pairing-a", "old", block)
        assertTrue(entries(dir).single().setLastModified(1L))
        store.write("pairing-b", "newer", block)
        store.write("pairing-b", "latest", block)
        store.write("pairing-b", "oversized", ByteArray(33))

        assertEquals(120L, entries(dir).sumOf(File::length))
        assertNull(store.read("pairing-a", "old"))
        assertNull(store.read("pairing-b", "oversized"))
        assertContentEquals(block, store.read("pairing-b", "newer"))
        assertContentEquals(block, store.read("pairing-b", "latest"))
    }

    @Test
    fun `partition clears preserve other partitions and global clear preserves other app files`() = runBlocking {
        val dir = temporaryFolder.newFolder()
        val unrelated = File(dir, "unrelated").apply { writeBytes(payload) }
        val store = store(dir)
        store.write("pairing-a", "one", payload)
        store.write("pairing-a", "two", payload)
        store.write("pairing-b", "one", payload)
        File(dir, "pending").writeBytes(byteArrayOf(1, 2, 3))

        store.clear("pairing-a")
        assertNull(store.read("pairing-a", "one"))
        assertNull(store.read("pairing-a", "two"))
        assertNotNull(store.read("pairing-b", "one"))
        assertFalse(File(dir, "pending").exists())

        store.clearAll()
        assertNull(store.read("pairing-b", "one"))
        assertContentEquals(payload, unrelated.readBytes())
    }

    private fun store(dir: File) = EncryptedSnapshotStore({ dir }, { secret })

    private fun entries(dir: File) = dir.listFiles().orEmpty().toList()
}
