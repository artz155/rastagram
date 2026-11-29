package com.ayurust.feature.chats.translate

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Result of an on-device translation.
 *
 * @property text translated text.
 * @property sourceTag normalized tag of the detected source language.
 * @property targetTag normalized tag of the target language.
 * @property chunks number of ML Kit requests the text was split into.
 */
data class OfflineTranslation(
    val text: String,
    val sourceTag: String,
    val targetTag: String,
    val chunks: Int = 1,
)

/**
 * On-device translation without a premium account.
 *
 * All methods return [Result] instead of throwing: the UI shows the error text
 * and offers to download the missing model. Models are managed explicitly, so a
 * chat can be translated while the device is offline once the models are
 * downloaded.
 */
interface OfflineTranslator {

    /** Tags of the currently downloaded models, normalized. */
    suspend fun downloadedModels(): Result<Set<String>>

    /** Downloads the model of [tag], waiting for Wi-Fi when [wifiOnly] is set. */
    suspend fun downloadModel(tag: String, wifiOnly: Boolean): Result<Unit>

    /** Deletes the downloaded model of [tag]. */
    suspend fun deleteModel(tag: String): Result<Unit>

    /** Detects the language of [text] and translates it into [targetTag]. */
    suspend fun translate(text: String, targetTag: String): Result<OfflineTranslation>

    /** Releases the language identification client. */
    fun close()
}

/**
 * ML Kit implementation of [OfflineTranslator].
 *
 * Translation models live in ML Kit's own storage and are shared between
 * sessions. A translator client is created for a single call and closed right
 * after it, while the language identifier is kept for the lifetime of this
 * instance and released in [close].
 */
class MlKitOfflineTranslator(@Suppress("UNUSED_PARAMETER") context: Context) :
    OfflineTranslator {

    private val modelManager: RemoteModelManager
        get() = RemoteModelManager.getInstance()

    @Volatile
    private var languageIdentifier: LanguageIdentifier? = null

    override suspend fun downloadedModels(): Result<Set<String>> = capture {
        val models = modelManager
            .getDownloadedModels(TranslateRemoteModel::class.java)
            .await()
        models.mapNotNullTo(mutableSetOf()) { TranslationLanguages.normalize(it.language) }
    }

    override suspend fun downloadModel(tag: String, wifiOnly: Boolean): Result<Unit> = capture {
        val language = TranslationLanguages.find(tag)
            ?: throw IllegalArgumentException("Язык «$tag» не поддерживается on-device переводом")
        val conditions = DownloadConditions.Builder().apply {
            if (wifiOnly) requireWifi()
        }.build()
        val model = TranslateRemoteModel.Builder(language.code).build()
        try {
            modelManager.download(model, conditions).awaitCompletion()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw IllegalStateException(
                "Не удалось скачать модель языка «${language.tag}»: ${error.describe()}",
                error,
            )
        }
    }

    override suspend fun deleteModel(tag: String): Result<Unit> = capture {
        val language = TranslationLanguages.find(tag)
            ?: throw IllegalArgumentException("Язык «$tag» не поддерживается on-device переводом")
        val model = TranslateRemoteModel.Builder(language.code).build()
        try {
            modelManager.deleteDownloadedModel(model).awaitCompletion()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw IllegalStateException(
                "Не удалось удалить модель языка «${language.tag}»: ${error.describe()}",
                error,
            )
        }
    }

    override suspend fun translate(
        text: String,
        targetTag: String,
    ): Result<OfflineTranslation> = capture {
        if (text.isBlank()) throw IllegalArgumentException("Пустой текст: переводить нечего")
        val target = TranslationLanguages.find(targetTag)
            ?: throw IllegalArgumentException(
                "Язык «$targetTag» не поддерживается on-device переводом",
            )
        val downloaded = downloadedModels().getOrElse {
            throw IllegalStateException(
                "Не удалось получить список скачанных моделей: ${it.describe()}",
                it,
            )
        }
        val detected = detect(text)
        val source = TranslationPolicy.chooseSource(detected, downloaded, target.tag)
            ?: throw IllegalStateException(missingModelMessage(detected.firstOrNull(), target.tag))
        if (source == target.tag) {
            return@capture OfflineTranslation(
                text = text,
                sourceTag = source,
                targetTag = target.tag,
            )
        }
        if (target.tag !in downloaded) {
            throw IllegalStateException(
                "Модель языка «${target.tag}» не скачана: " +
                    "скачайте её в настройках перевода",
            )
        }
        val chunks = TranslationPolicy.chunkText(text)
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(source)
            .setTargetLanguage(target.tag)
            .build()
        val translator = Translation.getClient(options)
        try {
            val translated = translateChunks(translator, chunks)
            OfflineTranslation(
                text = translated,
                sourceTag = source,
                targetTag = target.tag,
                chunks = chunks.size,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw IllegalStateException(
                "Не удалось перевести текст «$source» → «${target.tag}»: " +
                    error.describe(),
                error,
            )
        } finally {
            translator.close()
        }
    }

    @Synchronized
    override fun close() {
        languageIdentifier?.close()
        languageIdentifier = null
    }

    @Synchronized
    private fun identifier(): LanguageIdentifier =
        languageIdentifier ?: LanguageIdentification.getClient().also {
            languageIdentifier = it
        }

    /**
     * Detected languages ordered from most to least confident.
     *
     * Undetermined tags are dropped; an empty list means detection failed.
     */
    private suspend fun detect(text: String): List<String> {
        val identified = try {
            identifier().identifyPossibleLanguages(text).await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw IllegalStateException(
                "Не удалось определить язык текста: ${error.describe()}",
                error,
            )
        }
        return identified
            .mapNotNull { TranslationLanguages.normalize(it.languageTag) }
            .distinct()
    }

    /**
     * Translates [chunks] and joins them back.
     *
     * A single chunk is returned exactly as ML Kit produced it. For several
     * chunks the boundary whitespace stays with the chunk end, so a newline
     * there restores a paragraph break and any other boundary becomes a space.
     * Whitespace-only chunks are kept verbatim instead of being sent to ML Kit.
     */
    private suspend fun translateChunks(translator: Translator, chunks: List<String>): String {
        if (chunks.size == 1) return translator.translate(chunks[0]).await()
        val result = StringBuilder()
        chunks.forEachIndexed { index, chunk ->
            if (index > 0) {
                result.append(if (chunks[index - 1].endsWithLineBreak()) "\n" else " ")
            }
            val payload = chunk.trim()
            if (payload.isEmpty()) {
                result.append(chunk)
            } else {
                result.append(translator.translate(payload).await())
            }
        }
        return result.toString()
    }

    private fun missingModelMessage(candidate: String?, targetTag: String): String {
        val tag = candidate ?: targetTag
        return "Нет скачанной модели для языка «$tag»: " +
            "скачайте модель on-device перевода в настройках"
    }
}

/** ML Kit tasks cannot be cancelled; coroutine cancellation simply detaches. */
private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { value ->
        if (continuation.isActive) continuation.resume(value)
    }
    addOnFailureListener { error ->
        if (continuation.isActive) continuation.resumeWithException(error)
    }
    addOnCanceledListener { continuation.cancel() }
}

private suspend fun <T> Task<T>.awaitCompletion() {
    suspendCancellableCoroutine<Unit> { continuation ->
        addOnSuccessListener {
            if (continuation.isActive) continuation.resume(Unit)
        }
        addOnFailureListener { error ->
            if (continuation.isActive) continuation.resumeWithException(error)
        }
        addOnCanceledListener { continuation.cancel() }
    }
}

/** Runs [block] and folds failures into [Result], letting cancellation through. */
private suspend fun <T> capture(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

private fun Throwable.describe(): String =
    message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName

private fun String.endsWithLineBreak(): Boolean =
    takeLastWhile { it.isWhitespace() }.contains('\n')
