package com.openmausbot.companion.ui

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ForkReleaseLookupTest {
    private val installed = checkNotNull(ForkReleaseLookup.versionCode("0.1.198-fork.2"))
    private val downloadRoot = "https://github.com/ayushrungta8/OpenMausBot/releases/download"
    private val apk = "OpenMausBot-android.apk"

    @Test
    fun selectsTheForkApkAndComparesMultiDigitRevisionsNumerically() {
        val version = "0.1.198-fork.10"
        assertEquals(1_119_802L, installed)
        assertEquals(
            ForkUpdate(version, "$downloadRoot/ayush-v$version/$apk"),
            ForkReleaseLookup.fromJson(installed, release(version)),
        )
        assertNull(ForkReleaseLookup.fromJson(installed, release("0.1.198-fork.2")))
        assertNull(ForkReleaseLookup.fromJson(installed, release("0.1.197-fork.99")))
    }

    @Test
    fun requiresAStableForkReleaseWithAnUploadedInstallerAtItsOwnUrl() {
        val version = "0.1.199-fork.1"
        val body = release(version)
        assertFailsWith<IOException> {
            ForkReleaseLookup.fromJson(installed, body.replace("\"prerelease\": false", "\"prerelease\": true"))
        }
        assertFailsWith<IOException> {
            ForkReleaseLookup.fromJson(installed, body.replace("ayush-v", "v"))
        }
        assertFailsWith<IOException> {
            ForkReleaseLookup.fromJson(installed, body.replace(apk, "Preview.apk"))
        }
        assertFailsWith<IOException> {
            ForkReleaseLookup.fromJson(installed, body.replace("https://github.com", "https://example.org"))
        }
    }

    private fun release(version: String) = """
        {
          "tag_name": "ayush-v$version",
          "draft": false,
          "prerelease": false,
          "assets": [
            {"name": "OpenMausBot-Client-$version-arm64.dmg", "state": "uploaded", "browser_download_url": ""},
            {"name": "$apk", "state": "uploaded", "browser_download_url": "$downloadRoot/ayush-v$version/$apk"}
          ]
        }
    """.trimIndent()
}
