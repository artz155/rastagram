package com.ayurust.feature.chats.media

import com.ayurust.ui.media.AnimatedMediaFiles
import com.ayurust.ui.media.AnimatedMediaFormat
import com.ayurust.ui.media.AnimatedMediaLimits
import com.ayurust.ui.media.AnimatedMediaPolicy
import com.ayurust.ui.media.AnimatedMediaRenderMode
import com.ayurust.ui.media.AnimatedMediaRequest
import com.ayurust.ui.media.AnimatedMediaScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Pure JVM coverage for the shared animated-media engine: format detection,
 * alpha policy, decoder limits, LRU budget eviction and background pausing.
 * No Android, Lottie or Media3 types are touched here.
 */
class AnimatedMediaEngineTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val mega = 1024L * 1024L

    // --- format detection -------------------------------------------------

    @Test
    fun `gzip header is a Telegram TGS file`() {
        val header = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0, 0, 0)
        assertEquals(AnimatedMediaFormat.LOTTIE_TGS, AnimatedMediaFiles.detect("x.bin", header))
    }

    @Test
    fun `EBML header is WebM`() {
        val header = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x01)
        assertEquals(AnimatedMediaFormat.WEBM, AnimatedMediaFiles.detect("x.bin", header))
    }

    @Test
    fun `RIFF WEBP header stays static`() {
        val header = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1)
        assertEquals(AnimatedMediaFormat.STATIC_IMAGE, AnimatedMediaFiles.detect("x.bin", header))
    }

    @Test
    fun `JPEG and PNG headers stay static`() {
        assertEquals(
            AnimatedMediaFormat.STATIC_IMAGE,
            AnimatedMediaFiles.detect("x", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())),
        )
        assertEquals(
            AnimatedMediaFormat.STATIC_IMAGE,
            AnimatedMediaFiles.detect("x", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)),
        )
    }

    @Test
    fun `JSON object is a Lottie file`() {
        assertEquals(
            AnimatedMediaFormat.LOTTIE_JSON,
            AnimatedMediaFiles.detect("x.bin", "  {\"v\":\"5.7\"}".toByteArray()),
        )
    }

    @Test
    fun `extension decides only when the header is inconclusive`() {
        assertEquals(
            AnimatedMediaFormat.LOTTIE_TGS,
            AnimatedMediaFiles.detect("7.tgs", byteArrayOf()),
        )
        assertEquals(
            AnimatedMediaFormat.WEBM,
            AnimatedMediaFiles.detect("7.webm", byteArrayOf()),
        )
        assertEquals(
            AnimatedMediaFormat.UNKNOWN,
            AnimatedMediaFiles.detect("7.bin", byteArrayOf()),
        )
    }

    @Test
    fun `empty or missing files fall back to unknown`() {
        val empty = folder.newFile("empty.webm")
        val probe = AnimatedMediaFiles.probe(empty)
        assertEquals(AnimatedMediaFormat.UNKNOWN, probe?.format)
        assertNull(AnimatedMediaFiles.probe(File(folder.root, "missing.webm")))
    }

    @Test
    fun `a full animated sibling wins over the static preview`() {
        val preview = File(folder.root, "42.webp")
        preview.writeBytes("RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1))
        assertEquals(preview.absolutePath, AnimatedMediaFiles.preferAnimatedSource(preview.absolutePath))

        val tgs = File(folder.root, "42.tgs")
        tgs.writeBytes(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 1, 2, 3))
        assertEquals(tgs.absolutePath, AnimatedMediaFiles.preferAnimatedSource(preview.absolutePath))
        assertEquals(preview.absolutePath, AnimatedMediaFiles.staticPreviewPath(tgs.absolutePath))
    }

    // --- render policy ----------------------------------------------------

    @Test
    fun `static formats never request a decoder`() {
        assertEquals(
            AnimatedMediaRenderMode.STATIC_IMAGE,
            AnimatedMediaPolicy.decide(AnimatedMediaFormat.STATIC_IMAGE),
        )
        assertEquals(
            AnimatedMediaRenderMode.STATIC_IMAGE,
            AnimatedMediaPolicy.decide(AnimatedMediaFormat.UNKNOWN),
        )
    }

    @Test
    fun `TGS uses Lottie when animation is allowed`() {
        assertEquals(
            AnimatedMediaRenderMode.LOTTIE,
            AnimatedMediaPolicy.decide(AnimatedMediaFormat.LOTTIE_TGS),
        )
    }

    @Test
    fun `disabled animations and missing Lottie keep the static image`() {
        assertEquals(
            AnimatedMediaRenderMode.STATIC_IMAGE,
            AnimatedMediaPolicy.decide(AnimatedMediaFormat.LOTTIE_TGS, animationsEnabled = false),
        )
        assertEquals(
            AnimatedMediaRenderMode.STATIC_IMAGE,
            AnimatedMediaPolicy.decide(AnimatedMediaFormat.LOTTIE_JSON, lottieAvailable = false),
        )
    }

    @Test
    fun `WebM requiring alpha falls back because Media3 cannot guarantee it`() {
        assertEquals(
            AnimatedMediaRenderMode.STATIC_IMAGE,
            AnimatedMediaPolicy.decide(AnimatedMediaFormat.WEBM, requiresAlpha = true),
        )
        assertEquals(
            AnimatedMediaRenderMode.STATIC_IMAGE,
            AnimatedMediaPolicy.decide(
                AnimatedMediaFormat.WEBM,
                requiresAlpha = true,
                webmAlphaSupported = false,
            ),
        )
    }

    @Test
    fun `opaque WebM may use the pooled player`() {
        assertEquals(
            AnimatedMediaRenderMode.VIDEO,
            AnimatedMediaPolicy.decide(AnimatedMediaFormat.WEBM, requiresAlpha = false),
        )
    }

    @Test
    fun `Lottie cost is bounded and grows with the file`() {
        val small = AnimatedMediaPolicy.lottieCostBytes(10_000)
        val large = AnimatedMediaPolicy.lottieCostBytes(1 * mega)
        assertTrue(small >= AnimatedMediaLimits.DEFAULT_MIN_LOTTIE_COST_BYTES)
        assertTrue(large > small)
        assertTrue(AnimatedMediaPolicy.lottieCostBytes(Long.MAX_VALUE) <= 16 * mega)
    }

    // --- scheduler --------------------------------------------------------

    private fun request(key: String, costBytes: Long = 1 * mega) =
        AnimatedMediaRequest(key, AnimatedMediaRenderMode.LOTTIE, costBytes)

    private fun videoRequest(key: String) =
        AnimatedMediaRequest(key, AnimatedMediaRenderMode.VIDEO, 8 * mega)

    @Test
    fun `visible tiles over the Lottie limit are deferred to static`() {
        val scheduler = AnimatedMediaScheduler(
            AnimatedMediaLimits(maxLottieDecoders = 2, ramBudgetBytes = 24 * mega),
        )

        val schedule = scheduler.update(listOf(request("a"), request("b"), request("c")))

        assertEquals(AnimatedMediaRenderMode.LOTTIE, schedule.modeFor("a"))
        assertEquals(AnimatedMediaRenderMode.LOTTIE, schedule.modeFor("b"))
        assertEquals(AnimatedMediaRenderMode.STATIC_IMAGE, schedule.modeFor("c"))
        assertEquals(listOf("c"), schedule.deferred)
        assertEquals(listOf("a", "b"), schedule.started)
        assertEquals(2, scheduler.activeCount(AnimatedMediaRenderMode.LOTTIE))
    }

    @Test
    fun `an off-screen tile loses its decoder and becomes cached`() {
        val scheduler = AnimatedMediaScheduler(AnimatedMediaLimits(maxLottieDecoders = 2))

        scheduler.update(listOf(request("a"), request("b")))
        val schedule = scheduler.update(listOf(request("a")))

        assertEquals(listOf("b"), schedule.stopped)
        assertEquals(setOf("b"), scheduler.cachedKeys())
        assertEquals(setOf("a"), scheduler.activeKeys())
    }

    @Test
    fun `the composition cache is LRU and respects the RAM budget`() {
        val scheduler = AnimatedMediaScheduler(
            AnimatedMediaLimits(maxLottieDecoders = 2, ramBudgetBytes = 8 * mega),
        )

        scheduler.update(listOf(request("a", 4 * mega), request("b", 4 * mega)))
        scheduler.update(listOf(request("a", 4 * mega)))
        assertEquals(listOf("b"), scheduler.cachedKeyNamesInLruOrder())

        val schedule = scheduler.update(listOf(request("a", 4 * mega), request("c", 4 * mega)))

        assertEquals(listOf("b"), schedule.evicted)
        assertEquals(AnimatedMediaRenderMode.LOTTIE, schedule.modeFor("c"))
        assertTrue(scheduler.cachedKeys().isEmpty())
        assertTrue(scheduler.activeBytes() + scheduler.cachedBytes() <= 8 * mega)
    }

    @Test
    fun `a composition larger than the whole budget is deferred`() {
        val scheduler = AnimatedMediaScheduler(
            AnimatedMediaLimits(maxLottieDecoders = 2, ramBudgetBytes = 4 * mega),
        )

        val schedule = scheduler.update(listOf(request("huge", 6 * mega)))

        assertEquals(listOf("huge"), schedule.deferred)
        assertEquals(AnimatedMediaRenderMode.STATIC_IMAGE, schedule.modeFor("huge"))
        assertTrue(scheduler.activeKeys().isEmpty())
    }

    @Test
    fun `video players are capped and counted in the same budget`() {
        val scheduler = AnimatedMediaScheduler(
            AnimatedMediaLimits(maxVideoPlayers = 3, ramBudgetBytes = 24 * mega),
        )

        val schedule = scheduler.update(
            listOf(videoRequest("v1"), videoRequest("v2"), videoRequest("v3"), videoRequest("v4")),
        )

        assertEquals(AnimatedMediaRenderMode.VIDEO, schedule.modeFor("v1"))
        assertEquals(AnimatedMediaRenderMode.VIDEO, schedule.modeFor("v3"))
        assertEquals(AnimatedMediaRenderMode.STATIC_IMAGE, schedule.modeFor("v4"))
        assertEquals(3, scheduler.activeCount(AnimatedMediaRenderMode.VIDEO))
    }

    @Test
    fun `two video players do not fit a ten megabyte budget`() {
        val scheduler = AnimatedMediaScheduler(
            AnimatedMediaLimits(maxVideoPlayers = 3, ramBudgetBytes = 10 * mega),
        )

        val schedule = scheduler.update(listOf(videoRequest("v1"), videoRequest("v2")))

        assertEquals(AnimatedMediaRenderMode.VIDEO, schedule.modeFor("v1"))
        assertEquals(AnimatedMediaRenderMode.STATIC_IMAGE, schedule.modeFor("v2"))
    }

    @Test
    fun `background pause stops every decoder and resume restarts visible tiles`() {
        val scheduler = AnimatedMediaScheduler(AnimatedMediaLimits(maxLottieDecoders = 2))
        scheduler.update(listOf(request("a"), request("b")))

        val paused = scheduler.setPaused(true)
        assertTrue(paused.paused)
        assertEquals(listOf("a", "b"), paused.stopped.toList())
        assertEquals(AnimatedMediaRenderMode.STATIC_IMAGE, paused.modeFor("a"))
        assertEquals(AnimatedMediaRenderMode.STATIC_IMAGE, paused.modeFor("b"))
        assertTrue(scheduler.activeKeys().isEmpty())

        val resumed = scheduler.setPaused(false)
        assertFalse(resumed.paused)
        assertEquals(listOf("a", "b"), resumed.started)
        assertEquals(AnimatedMediaRenderMode.LOTTIE, resumed.modeFor("a"))
    }

    @Test
    fun `static requests never occupy a decoder slot`() {
        val scheduler = AnimatedMediaScheduler()

        val schedule = scheduler.update(
            listOf(
                AnimatedMediaRequest.static("s"),
                request("a"),
            ),
        )

        assertEquals(AnimatedMediaRenderMode.STATIC_IMAGE, schedule.modeFor("s"))
        assertEquals(AnimatedMediaRenderMode.LOTTIE, schedule.modeFor("a"))
        assertEquals(setOf("a"), scheduler.activeKeys())
    }

    @Test
    fun `release drops both the lease and the cached composition`() {
        val scheduler = AnimatedMediaScheduler()
        scheduler.update(listOf(request("a"), request("b")))
        scheduler.update(listOf(request("a")))

        scheduler.release("b")

        assertTrue(scheduler.cachedKeys().isEmpty())
        assertTrue(scheduler.activeKeys().contains("a"))
    }

    @Test
    fun `sticker cache prefers a full animated file over its preview`() {
        val dir = File(folder.root, "stickers").apply { mkdirs() }
        File(dir, "9.webp").writeBytes(byteArrayOf(1, 2, 3))
        val tgs = File(dir, "9.tgs")
        tgs.writeBytes(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 1))

        val cache = StickerThumbCache(folder.root) { _, _ -> Result.success(0L) }

        assertTrue(tgs.isFile)
        assertEquals(tgs.absolutePath, cache.cachedFullMediaPath(9L))
        assertEquals(tgs.absolutePath, cache.cachedPath(9L))
        assertEquals(tgs.absolutePath, cache.cachedPaths()[9L])
    }

    @Test
    fun `full media target maps only animated mime types`() {
        val cache = StickerThumbCache(folder.root) { _, _ -> Result.success(0L) }

        assertEquals(
            File(folder.root, "stickers/5.tgs").absolutePath,
            cache.fullMediaTarget(5L, "application/x-tgsticker"),
        )
        assertEquals(
            File(folder.root, "stickers/5.webm").absolutePath,
            cache.fullMediaTarget(5L, "video/webm; codecs=vp9"),
        )
        assertNull(cache.fullMediaTarget(5L, "image/webp"))
        assertNull(cache.fullMediaTarget(0L, "application/x-tgsticker"))
    }

    @Test
    fun `the thumb is still fetched when a full animated file exists`() = runTest {
        val dir = File(folder.root, "stickers").apply { mkdirs() }
        File(dir, "9.tgs").writeBytes(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 1))
        var requests = 0
        val cache = StickerThumbCache(folder.root) { _, path ->
            requests += 1
            File(path).writeBytes(byteArrayOf(9, 8, 7))
            Result.success(3L)
        }

        val thumb = cache.ensureThumb(9L)

        assertEquals(1, requests)
        assertEquals(File(dir, "9.webp").absolutePath, thumb)
    }

    @Test
    fun `a WebM without a thumb is not reported as renderable`() {
        val dir = File(folder.root, "stickers").apply { mkdirs() }
        File(dir, "9.webm").writeBytes(byteArrayOf(1, 2, 3))
        val cache = StickerThumbCache(folder.root) { _, _ -> Result.success(0L) }

        assertNull(cache.cachedPaths()[9L])
        assertNull(cache.cachedPath(9L))

        File(dir, "9.webp").writeBytes(byteArrayOf(4, 5, 6))
        assertEquals(File(dir, "9.webm").absolutePath, cache.cachedPaths()[9L])
    }
}
