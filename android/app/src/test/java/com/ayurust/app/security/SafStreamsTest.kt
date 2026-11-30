package com.ayurust.app.security

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** Streaming limits for SAF imports; no Android and no content resolver. */
class SafStreamsTest {

    @Test
    fun copyAcceptsExactlyTheLimit() {
        val payload = ByteArray(1024) { 7 }
        val output = ByteArrayOutputStream()

        val copied = SafStreams.copyLimited(ByteArrayInputStream(payload), output, 1024)

        assertEquals(1024L, copied)
        assertEquals(payload.toList(), output.toByteArray().toList())
    }

    @Test
    fun copyRejectsBytesOverTheLimitAndKeepsOnlyTheAllowedPart() {
        val output = ByteArrayOutputStream()

        try {
            SafStreams.copyLimited(ChunkedInputStream(total = 1_050, chunk = 100), output, 1_000)
            fail("expected the limit to be enforced")
        } catch (expected: SafStreams.LimitExceededException) {
            assertEquals(1_000L, expected.limitBytes)
        }

        // The chunk crossing the limit is discarded rather than written whole.
        assertEquals(1_000, output.size())
    }

    @Test
    fun copyOfOversizedStreamNeverWritesMoreThanTheLimit() {
        val output = ByteArrayOutputStream()

        runCatching {
            SafStreams.copyLimited(ChunkedInputStream(total = 64 * 1024, chunk = 4_096), output, 10_000)
        }

        assertEquals(8_192, output.size())
    }

    @Test
    fun streamFailureIsPropagatedAndNotReportedAsSuccess() {
        val broken = object : InputStream() {
            private var served = 0

            override fun read(): Int {
                if (served >= 10) throw IOException("provider vanished")
                served += 1
                return 1
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (served >= 10) throw IOException("provider vanished")
                val count = minOf(length, 10 - served)
                served += count
                return count
            }
        }
        val output = ByteArrayOutputStream()

        try {
            SafStreams.copyLimited(broken, output, 1024)
            fail("expected the provider error to surface")
        } catch (expected: IOException) {
            assertEquals("provider vanished", expected.message)
        }
        assertEquals(10, output.size())
    }

    @Test
    fun readUtf8EnforcesTheByteLimit() {
        val text = "a".repeat(32)
        assertEquals(text, SafStreams.readUtf8(ByteArrayInputStream(text.toByteArray()), 32))

        try {
            SafStreams.readUtf8(ByteArrayInputStream(text.toByteArray()), 31)
            fail("expected the limit to be enforced")
        } catch (expected: SafStreams.LimitExceededException) {
            assertEquals(31L, expected.limitBytes)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonPositiveLimitIsRejected() {
        SafStreams.copyLimited(ByteArrayInputStream(ByteArray(1)), ByteArrayOutputStream(), 0)
    }

    @Test
    fun stalledProviderFailsInsteadOfSpinning() {
        val stalled = object : InputStream() {
            override fun read(): Int = 0

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = 0
        }

        try {
            SafStreams.copyLimited(stalled, ByteArrayOutputStream(), 1024)
            fail("expected a stalled stream to fail")
        } catch (expected: IOException) {
            assertEquals("content stream stalled", expected.message)
        }
    }

    /** Emits [chunk]-sized reads so a copy can stop exactly at the limit. */
    private class ChunkedInputStream(
        private val total: Int,
        private val chunk: Int,
    ) : InputStream() {
        private var served = 0

        override fun read(): Int = if (served < total) {
            served += 1
            1
        } else {
            -1
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (served >= total) return -1
            val count = minOf(length, chunk, total - served)
            served += count
            return count
        }
    }
}
