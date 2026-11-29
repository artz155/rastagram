package com.ayurust.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {

    private val lanHost = "192.168.1.52"
    private val homeFeed = "http://192.168.1.52:18099/update.json"
    private val homeApk = "http://192.168.1.52:18099/AyuRust.apk"
    private val httpsFeed = "https://example.com/update.json"
    private val httpsApk = "https://cdn.example.com/AyuRust.apk"

    @Test
    fun onlyNewerVersionsCountAsUpdates() {
        assertTrue(UpdatePolicy.isNewer(2, 1))
        assertFalse(UpdatePolicy.isNewer(1, 1))
        assertFalse(UpdatePolicy.isNewer(0, 1))
    }

    @Test
    fun notificationIsNotRepeatedForTheSameVersionOfTheSameFeed() {
        assertTrue(UpdatePolicy.shouldNotify(1, 2, null))
        assertTrue(UpdatePolicy.shouldNotify(1, 3, 2))
        assertFalse(UpdatePolicy.shouldNotify(1, 2, 2))
        assertFalse(UpdatePolicy.shouldNotify(1, 2, 3))
    }

    @Test
    fun currentOrOlderManifestNeverNotifies() {
        assertFalse(UpdatePolicy.shouldNotify(5, 5, null))
        assertFalse(UpdatePolicy.shouldNotify(5, 4, null))
    }

    @Test
    fun alternatingAndRolledBackFeedsDoNotRepeatNotifications() {
        // Each manifest URL keeps its own highest notified version.
        val notified = mutableMapOf<String, Int>()
        fun notify(feed: String, versionCode: Int): Boolean {
            val send = UpdatePolicy.shouldNotify(1, versionCode, notified[feed])
            if (send) notified[feed] = versionCode
            return send
        }

        assertTrue(notify("http://host-a/update.json", 2))
        assertTrue(notify("http://host-b/update.json", 2))
        assertFalse(notify("http://host-a/update.json", 2))
        assertFalse(notify("http://host-a/update.json", 1))
        assertTrue(notify("http://host-a/update.json", 3))
        assertFalse(notify("http://host-b/update.json", 2))
    }

    @Test
    fun httpsRedirectDowngradeIsRejected() {
        assertFalse(UpdatePolicy.isRedirectAllowed("https", "http"))
        assertTrue(UpdatePolicy.isRedirectAllowed("http", "http"))
        assertTrue(UpdatePolicy.isRedirectAllowed("http", "https"))
        assertTrue(UpdatePolicy.isRedirectAllowed("https", "https"))
    }

    @Test
    fun redirectsToOtherSchemesAreRejected() {
        assertFalse(UpdatePolicy.isRedirectAllowed("http", "ftp"))
        assertFalse(UpdatePolicy.isRedirectAllowed("https", "file"))
        assertFalse(UpdatePolicy.isRedirectAllowed("https", null))
    }

    @Test
    fun cleartextIsLimitedToLoopbackAndTheConfiguredLanHost() {
        assertTrue(UpdatePolicy.isUrlAllowed(homeFeed, lanHost))
        assertTrue(UpdatePolicy.isUrlAllowed("http://localhost:18099/update.json", lanHost))
        assertTrue(UpdatePolicy.isUrlAllowed("http://127.0.0.1:18099/update.json", lanHost))
        assertTrue(UpdatePolicy.isUrlAllowed("http://10.0.2.2:18099/update.json", lanHost))
        assertFalse(UpdatePolicy.isUrlAllowed("http://example.com/update.json", lanHost))
        assertFalse(UpdatePolicy.isUrlAllowed(homeFeed, ""))
        assertFalse(UpdatePolicy.isUrlAllowed("ftp://192.168.1.52/update.json", lanHost))
        assertTrue(UpdatePolicy.isUrlAllowed(httpsFeed, lanHost))
    }

    @Test
    fun httpsFeedCannotServeAnApkOverHttp() {
        assertFalse(UpdatePolicy.isApkUrlAllowed(httpsFeed, homeApk, lanHost))
        assertFalse(
            UpdatePolicy.isApkUrlAllowed(
                httpsFeed,
                "http://localhost:18099/AyuRust.apk",
                lanHost,
            ),
        )
        assertTrue(UpdatePolicy.isApkUrlAllowed(httpsFeed, httpsApk, lanHost))
        assertTrue(UpdatePolicy.isApkUrlAllowed(homeFeed, homeApk, lanHost))
        assertTrue(UpdatePolicy.isApkUrlAllowed(homeFeed, httpsApk, lanHost))
    }

    @Test
    fun homeFeedPrefersAnUnmeteredNetwork() {
        assertTrue(UpdatePolicy.prefersUnmetered(homeFeed, lanHost))
        assertFalse(UpdatePolicy.prefersUnmetered(httpsFeed, lanHost))
        assertFalse(UpdatePolicy.prefersUnmetered(homeFeed, ""))
    }

    @Test
    fun versionLabelIsShortAndSingleLine() {
        assertEquals("0.1.1", UpdatePolicy.displayVersion(" 0.1.1 "))
        assertEquals("AyuRust nightly", UpdatePolicy.displayVersion("AyuRust\nnightly"))
        assertNull(UpdatePolicy.displayVersion(""))
        assertNull(UpdatePolicy.displayVersion("   "))
        assertNull(UpdatePolicy.displayVersion(null))
        assertEquals(24, UpdatePolicy.displayVersion("v".repeat(80))?.length)
    }
}
