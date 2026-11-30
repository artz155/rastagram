package com.ayurust.app.security

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Hard limits for documents picked through the Storage Access Framework.
 *
 * `OpenableColumns.SIZE` (and `AssetFileDescriptor.length`) come from the
 * provider and are advisory: a malicious or buggy provider can under-report or
 * return `-1`, and the bytes may keep coming after the declared length. Every
 * import is therefore copied through [copyLimited]/[readLimited], which stop at
 * the caller's limit regardless of what the provider claims.
 */
object SafStreams {

    /** Largest plugin package accepted from a content URI. */
    const val MAX_PLUGIN_BYTES = 8L * 1024 * 1024

    private const val BUFFER_BYTES = 8 * 1024

    /** Thrown when the stream produces more than the configured limit. */
    class LimitExceededException(val limitBytes: Long) :
        IOException("content is larger than $limitBytes bytes")

    /** Reads a UTF-8 document, rejecting anything longer than [maxBytes]. */
    fun readUtf8(input: InputStream, maxBytes: Long): String =
        readLimited(input, maxBytes).toString(Charsets.UTF_8)

    fun readLimited(input: InputStream, maxBytes: Long): ByteArray {
        require(maxBytes > 0L) { "maxBytes must be positive" }
        val output = java.io.ByteArrayOutputStream(minOf(maxBytes, 32L * 1024).toInt())
        copyLimited(input, output, maxBytes)
        return output.toByteArray()
    }

    /**
     * Copies [input] to [output] without ever writing more than [maxBytes].
     * The chunk that would cross the limit is discarded, so a rejected copy
     * leaves at most [maxBytes] bytes in [output]. Streams are owned by the
     * caller and are not closed here.
     *
     * @return number of bytes copied
     * @throws LimitExceededException when the stream is longer than [maxBytes]
     */
    fun copyLimited(input: InputStream, output: OutputStream, maxBytes: Long): Long {
        require(maxBytes > 0L) { "maxBytes must be positive" }
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        var emptyReads = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) {
                // A provider that never produces data must not spin forever.
                if (++emptyReads > MAX_EMPTY_READS) {
                    throw IOException("content stream stalled")
                }
                continue
            }
            emptyReads = 0
            if (total + read > maxBytes) throw LimitExceededException(maxBytes)
            output.write(buffer, 0, read)
            total += read
        }
        return total
    }

    private const val MAX_EMPTY_READS = 3
}

/**
 * File-name and type rules for a plugin picked through SAF. The extension only
 * chooses which parser the native inspector uses; the inspector still validates
 * the archive. Anything unknown becomes `.ayup`, never a path from the provider.
 */
object SafPluginFiles {

    private val ACCEPTED_EXTENSIONS = setOf("ayup", "py", "plugin", "elyx", "eaf")

    /** Returns the safe extension (without the dot) for [displayName]. */
    fun extensionFor(displayName: String?): String {
        val lower = displayName?.lowercase().orEmpty()
        return when {
            lower.endsWith(".elyx.zip") -> "elyx.zip"
            lower.endsWith(".eaf.zip") -> "eaf.zip"
            else -> lower.substringAfterLast('.', "")
                .takeIf { it in ACCEPTED_EXTENSIONS }
                ?: "ayup"
        }
    }

    /** Local file name for a freshly copied plugin; never derived from a path. */
    fun incomingName(displayName: String?, nowMillis: Long): String =
        "incoming-$nowMillis.${extensionFor(displayName)}"
}
