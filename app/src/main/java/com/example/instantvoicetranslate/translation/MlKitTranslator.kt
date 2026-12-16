package com.example.instantvoicetranslate.translation

import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offline translator backed by ML Kit on-device translation.
 *
 * Models are provisioned explicitly through [MlKitModelManager]; nothing is
 * downloaded on the live caption path. Translators are pooled per language pair
 * so mid-session language switches do not repeatedly tear them down.
 */
@Singleton
class MlKitTranslator @Inject constructor(
    private val modelManager: MlKitModelManager,
) : TextTranslator {

    companion object {
        /** Bounded number of active source -> target translators. */
        const val MAX_ACTIVE_PAIRS = 4
    }

    private val cache = TranslatorCache(
        maxEntries = MAX_ACTIVE_PAIRS,
        create = { source, target ->
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(target)
                    .build()
            )
        },
        close = { it.close() },
    )

    private val _isAvailable = MutableStateFlow(true)
    override val isAvailable: StateFlow<Boolean> = _isAvailable.asStateFlow()

    override suspend fun translate(
        text: String,
        from: String,
        to: String,
        previousTranslation: String?,
    ): Result<String> {
        val source = TranslateLanguage.fromLanguageTag(from)
            ?: return Result.failure(UnsupportedLanguageException(from))
        val target = TranslateLanguage.fromLanguageTag(to)
            ?: return Result.failure(UnsupportedLanguageException(to))

        if (!modelManager.isReady(source)) {
            return Result.failure(ModelNotInstalledException(source))
        }
        if (!modelManager.isReady(target)) {
            return Result.failure(ModelNotInstalledException(target))
        }

        return runCatching {
            cache.withTranslator(source, target) { translator ->
                translator.translate(text).await()
            }
        }
    }

    /** Release pooled translators; leased ones close when their user finishes. */
    suspend fun releasePooledTranslators() {
        cache.clear()
    }
}