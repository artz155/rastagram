package com.ayurust.feature.chats

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * AAC/M4A voice recording at Telegram's usual voice-note settings (mono,
 * 44.1 kHz, ~64 kbps). One instance records a single note; the owner must call
 * [stop] or [cancel] before starting again.
 *
 * The recorder writes into the app cache; the caller uploads the file and
 * deletes it, so a failed upload never leaves orphans behind.
 */
class VoiceRecorder(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var target: File? = null
    private var startedAt = 0L

    val isRecording: Boolean get() = recorder != null

    /** Seconds recorded so far, for the timer in the composer. */
    fun elapsedSeconds(): Int {
        if (startedAt == 0L) return 0
        return ((System.currentTimeMillis() - startedAt) / 1000L).toInt()
    }

    fun start(file: File): Result<Unit> = runCatching {
        check(recorder == null) { "a recording is already running" }
        file.parentFile?.mkdirs()
        val created = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            created.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44_100)
                setAudioEncodingBitRate(64_000)
                setAudioChannels(1)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
        } catch (error: Throwable) {
            runCatching { created.release() }
            throw error
        }
        recorder = created
        target = file
        startedAt = System.currentTimeMillis()
    }

    /** Stops and returns the file plus its duration; null when nothing usable was recorded. */
    fun stop(): RecordedVoice? {
        val active = recorder ?: return null
        val file = target
        val seconds = elapsedSeconds().coerceAtLeast(1)
        recorder = null
        target = null
        startedAt = 0L
        val stopped = runCatching { active.stop() }.isSuccess
        runCatching { active.release() }
        if (!stopped || file == null || !file.isFile || file.length() < 1024L) {
            file?.delete()
            return null
        }
        return RecordedVoice(path = file.absolutePath, durationSecs = seconds)
    }

    fun cancel() {
        val active = recorder ?: return
        recorder = null
        target?.delete()
        target = null
        startedAt = 0L
        runCatching { active.stop() }
        runCatching { active.release() }
    }
}

data class RecordedVoice(val path: String, val durationSecs: Int)

data class VoiceRecordingUi(val seconds: Int)
