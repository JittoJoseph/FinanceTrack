package com.pennywiseai.tracker.data.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdatesTest {

    @Test
    fun `versions compare by their numbers, not as text`() {
        assertTrue(AppUpdates.isNewer("2.10.0", "2.9.3"))
        assertTrue(AppUpdates.isNewer("2.26.0", "2.25.0"))
        assertTrue(AppUpdates.isNewer("3.0", "2.99.99"))
        assertFalse(AppUpdates.isNewer("2.25.0", "2.25.0"))
        assertFalse(AppUpdates.isNewer("2.24.9", "2.25.0"))
        // A debug build's suffix doesn't make it older or newer.
        assertFalse(AppUpdates.isNewer("2.25.0", "2.25.0-debug"))
    }

    private fun release(json: String) = AppUpdates.parseRelease(Json.parseToJsonElement(json).jsonObject)

    @Test
    fun `a release gives its version and APK`() {
        val r = release(
            """{"tag_name":"v2.26.0","html_url":"https://example.com/r","draft":false,"prerelease":false,
               "assets":[{"name":"notes.txt","browser_download_url":"https://example.com/n","size":10},
                         {"name":"FinanceTrack-2.26.0.apk","browser_download_url":"https://example.com/a.apk","size":12345}]}"""
        )!!
        assertEquals("2.26.0", r.version)
        assertEquals("https://example.com/a.apk", r.apkUrl)
        assertEquals(12345L, r.apkSize)
    }

    @Test
    fun `a release without an APK, a draft or a pre-release is ignored`() {
        assertNull(release("""{"tag_name":"v2.26.0","assets":[]}"""))
        assertNull(release("""{"tag_name":"v2.26.0","draft":true,"assets":[{"name":"a.apk","browser_download_url":"u","size":1}]}"""))
        assertNull(release("""{"tag_name":"v2.26.0","prerelease":true,"assets":[{"name":"a.apk","browser_download_url":"u","size":1}]}"""))
    }
}
