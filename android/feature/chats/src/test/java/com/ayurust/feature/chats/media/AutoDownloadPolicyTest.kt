package com.ayurust.feature.chats.media

import com.ayurust.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDownloadPolicyTest {

    private val defaults = AutoDownloadSettings()

    private fun enabledSettings(
        photo: AutoDownloadNetwork = AutoDownloadNetwork.WIFI_AND_MOBILE,
        video: AutoDownloadNetwork = AutoDownloadNetwork.NEVER,
        file: AutoDownloadNetwork = AutoDownloadNetwork.NEVER,
        videoMb: Int = 10,
        fileMb: Int = 10,
    ) = AutoDownloadSettings(
        photo = photo,
        video = video,
        file = file,
        videoMaxBytes = videoMb * AutoDownloadPolicy.MEGABYTE,
        fileMaxBytes = fileMb * AutoDownloadPolicy.MEGABYTE,
    )

    @Test
    fun defaultsMatchTheRequestedBehaviour() {
        assertEquals(AutoDownloadNetwork.WIFI_AND_MOBILE, defaults.photo)
        assertEquals(AutoDownloadNetwork.NEVER, defaults.video)
        assertEquals(AutoDownloadNetwork.NEVER, defaults.file)
        assertEquals(10 * AutoDownloadPolicy.MEGABYTE, defaults.videoMaxBytes)
        assertEquals(10 * AutoDownloadPolicy.MEGABYTE, defaults.fileMaxBytes)
        assertEquals(10 * AutoDownloadPolicy.MEGABYTE, AutoDownloadPolicy.PHOTO_MAX_BYTES)
    }

    @Test
    fun photoDownloadsOverWifiAndMobileByDefault() {
        val size = 2 * AutoDownloadPolicy.MEGABYTE
        assertTrue(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.PHOTO, size, NetworkKind.WIFI, defaults,
            ),
        )
        assertTrue(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.PHOTO, size, NetworkKind.MOBILE, defaults,
            ),
        )
    }

    @Test
    fun photoStopsAtTheTenMegabyteBoundary() {
        assertTrue(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.PHOTO,
                AutoDownloadPolicy.PHOTO_MAX_BYTES,
                NetworkKind.WIFI,
                defaults,
            ),
        )
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.PHOTO,
                AutoDownloadPolicy.PHOTO_MAX_BYTES + 1,
                NetworkKind.WIFI,
                defaults,
            ),
        )
    }

    @Test
    fun photoRespectsNeverAndWifiOnly() {
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.PHOTO,
                1024,
                NetworkKind.WIFI,
                enabledSettings(photo = AutoDownloadNetwork.NEVER),
            ),
        )
        assertTrue(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.PHOTO,
                1024,
                NetworkKind.WIFI,
                enabledSettings(photo = AutoDownloadNetwork.WIFI_ONLY),
            ),
        )
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.PHOTO,
                1024,
                NetworkKind.MOBILE,
                enabledSettings(photo = AutoDownloadNetwork.WIFI_ONLY),
            ),
        )
    }

    @Test
    fun offlineBlocksEveryKindEvenWhenEnabled() {
        val settings = enabledSettings(
            photo = AutoDownloadNetwork.WIFI_AND_MOBILE,
            video = AutoDownloadNetwork.WIFI_AND_MOBILE,
            file = AutoDownloadNetwork.WIFI_AND_MOBILE,
        )
        MediaKind.entries.forEach { kind ->
            assertFalse(
                "offline must block $kind",
                AutoDownloadPolicy.shouldDownload(kind, 1024, NetworkKind.OFFLINE, settings),
            )
        }
    }

    @Test
    fun unknownSizeIsNeverDownloaded() {
        val settings = enabledSettings(
            photo = AutoDownloadNetwork.WIFI_AND_MOBILE,
            video = AutoDownloadNetwork.WIFI_AND_MOBILE,
            file = AutoDownloadNetwork.WIFI_AND_MOBILE,
        )
        listOf(MediaKind.PHOTO, MediaKind.VIDEO, MediaKind.DOCUMENT).forEach { kind ->
            assertFalse(
                "$kind with a null size must not download",
                AutoDownloadPolicy.shouldDownload(kind, null, NetworkKind.WIFI, settings),
            )
            assertFalse(
                "$kind with a zero size must not download",
                AutoDownloadPolicy.shouldDownload(kind, 0L, NetworkKind.WIFI, settings),
            )
            assertFalse(
                "$kind with a negative size must not download",
                AutoDownloadPolicy.shouldDownload(kind, -1L, NetworkKind.WIFI, settings),
            )
        }
    }

    @Test
    fun videoIsOffByDefaultOnWifiAndMobile() {
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.VIDEO, 1024, NetworkKind.WIFI, defaults,
            ),
        )
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.VIDEO, 1024, NetworkKind.MOBILE, defaults,
            ),
        )
    }

    @Test
    fun videoUsesTheConfiguredLimit() {
        val settings = enabledSettings(
            video = AutoDownloadNetwork.WIFI_AND_MOBILE,
            videoMb = 5,
        )
        val limit = 5 * AutoDownloadPolicy.MEGABYTE
        assertTrue(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.VIDEO, limit, NetworkKind.MOBILE, settings,
            ),
        )
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.VIDEO, limit + 1, NetworkKind.MOBILE, settings,
            ),
        )
    }

    @Test
    fun videoWifiOnlyRejectsMobileButAllowsWifi() {
        val settings = enabledSettings(video = AutoDownloadNetwork.WIFI_ONLY)
        assertTrue(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.VIDEO, 1024, NetworkKind.WIFI, settings,
            ),
        )
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.VIDEO, 1024, NetworkKind.MOBILE, settings,
            ),
        )
    }

    @Test
    fun fileUsesTheConfiguredLimit() {
        val settings = enabledSettings(
            file = AutoDownloadNetwork.WIFI_AND_MOBILE,
            fileMb = 50,
        )
        val limit = 50 * AutoDownloadPolicy.MEGABYTE
        assertTrue(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.DOCUMENT, limit, NetworkKind.WIFI, settings,
            ),
        )
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.DOCUMENT, limit + 1, NetworkKind.WIFI, settings,
            ),
        )
    }

    @Test
    fun nonPositiveLimitBlocksDownloads() {
        val settings = enabledSettings(video = AutoDownloadNetwork.WIFI_AND_MOBILE)
            .copy(videoMaxBytes = 0)
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.VIDEO, 1, NetworkKind.WIFI, settings,
            ),
        )
    }

    @Test
    fun voiceAndStickersAreNeverAutoDownloaded() {
        assertNull(AutoDownloadPolicy.kindOf(MediaKind.VOICE))
        assertNull(AutoDownloadPolicy.kindOf(MediaKind.STICKER))
        val settings = enabledSettings(
            photo = AutoDownloadNetwork.WIFI_AND_MOBILE,
            video = AutoDownloadNetwork.WIFI_AND_MOBILE,
            file = AutoDownloadNetwork.WIFI_AND_MOBILE,
        )
        assertFalse(
            AutoDownloadPolicy.shouldDownload(MediaKind.VOICE, 1024, NetworkKind.WIFI, settings),
        )
        assertFalse(
            AutoDownloadPolicy.shouldDownload(MediaKind.STICKER, 1024, NetworkKind.WIFI, settings),
        )
    }

    @Test
    fun animationsShareTheVideoRuleAndAudioSharesTheFileRule() {
        assertEquals(AutoDownloadKind.VIDEO, AutoDownloadPolicy.kindOf(MediaKind.ANIMATION))
        assertEquals(AutoDownloadKind.VIDEO, AutoDownloadPolicy.kindOf(MediaKind.VIDEO_NOTE))
        assertEquals(AutoDownloadKind.FILE, AutoDownloadPolicy.kindOf(MediaKind.AUDIO))
        assertEquals(AutoDownloadKind.FILE, AutoDownloadPolicy.kindOf(MediaKind.DOCUMENT))
        assertEquals(AutoDownloadKind.PHOTO, AutoDownloadPolicy.kindOf(MediaKind.PHOTO))

        val settings = enabledSettings(
            video = AutoDownloadNetwork.NEVER,
            file = AutoDownloadNetwork.WIFI_AND_MOBILE,
        )
        assertFalse(
            AutoDownloadPolicy.shouldDownload(
                MediaKind.ANIMATION, 1024, NetworkKind.WIFI, settings,
            ),
        )
        assertTrue(
            AutoDownloadPolicy.shouldDownload(MediaKind.AUDIO, 1024, NetworkKind.WIFI, settings),
        )
    }

    @Test
    fun everyKindAndNetworkCombinationFollowsTheRuleTable() {
        val settings = enabledSettings(
            photo = AutoDownloadNetwork.WIFI_AND_MOBILE,
            video = AutoDownloadNetwork.WIFI_ONLY,
            file = AutoDownloadNetwork.NEVER,
        )
        val smallSize = 1024L
        AutoDownloadKind.entries.forEach { kind ->
            NetworkKind.entries.forEach { network ->
                val expected = when (settings.networkFor(kind)) {
                    AutoDownloadNetwork.WIFI_AND_MOBILE ->
                        network == NetworkKind.WIFI || network == NetworkKind.MOBILE
                    AutoDownloadNetwork.WIFI_ONLY -> network == NetworkKind.WIFI
                    AutoDownloadNetwork.NEVER -> false
                }
                assertEquals(
                    "$kind on $network",
                    expected,
                    AutoDownloadPolicy.shouldDownload(kind, smallSize, network, settings),
                )
            }
        }
    }

    @Test
    fun sizeBoundaryIsInclusiveForEveryKind() {
        val settings = enabledSettings(
            photo = AutoDownloadNetwork.WIFI_AND_MOBILE,
            video = AutoDownloadNetwork.WIFI_AND_MOBILE,
            file = AutoDownloadNetwork.WIFI_AND_MOBILE,
            videoMb = 5,
            fileMb = 50,
        )
        AutoDownloadKind.entries.forEach { kind ->
            val limit = settings.maxBytesFor(kind)
            assertTrue(
                "$kind at the limit",
                AutoDownloadPolicy.shouldDownload(kind, limit, NetworkKind.WIFI, settings),
            )
            assertFalse(
                "$kind one byte over the limit",
                AutoDownloadPolicy.shouldDownload(kind, limit + 1, NetworkKind.WIFI, settings),
            )
        }
    }

    @Test
    fun storageValuesRoundTripAndUnknownValuesFallBack() {
        AutoDownloadNetwork.entries.forEach { network ->
            assertEquals(
                network,
                AutoDownloadNetwork.fromStorage(network.storageValue, AutoDownloadNetwork.NEVER),
            )
        }
        assertEquals(
            AutoDownloadNetwork.WIFI_ONLY,
            AutoDownloadNetwork.fromStorage("garbage", AutoDownloadNetwork.WIFI_ONLY),
        )
        assertEquals(
            AutoDownloadNetwork.WIFI_AND_MOBILE,
            AutoDownloadNetwork.fromStorage(null, AutoDownloadNetwork.WIFI_AND_MOBILE),
        )
    }
}

class AutoDownloadTrackerTest {

    @Test
    fun anIdIsClaimedOnlyOnce() {
        val tracker = AutoDownloadTracker()
        assertTrue(tracker.claim(7))
        assertFalse(tracker.claim(7))
        assertEquals(1, tracker.size)
    }

    @Test
    fun differentIdsCanBeClaimedTogether() {
        val tracker = AutoDownloadTracker()
        assertTrue(tracker.claim(1))
        assertTrue(tracker.claim(2))
        assertTrue(tracker.claim(3))
        assertEquals(3, tracker.size)
        assertTrue(tracker.isClaimed(2))
    }

    @Test
    fun releaseAllowsARetryAfterAFailure() {
        val tracker = AutoDownloadTracker()
        assertTrue(tracker.claim(7))
        tracker.release(7)
        assertFalse(tracker.isClaimed(7))
        assertTrue(tracker.claim(7))
    }

    @Test
    fun serverIdsOnly() {
        val tracker = AutoDownloadTracker()
        assertFalse(tracker.claim(0))
        assertFalse(tracker.claim(-1))
        assertEquals(0, tracker.size)
    }

    @Test
    fun clearForgetsEveryClaim() {
        val tracker = AutoDownloadTracker()
        tracker.claim(1)
        tracker.claim(2)
        tracker.clear()
        assertEquals(0, tracker.size)
        assertTrue(tracker.claim(1))
    }
}
