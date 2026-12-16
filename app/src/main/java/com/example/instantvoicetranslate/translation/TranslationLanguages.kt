package com.example.instantvoicetranslate.translation

/**
 * Language rules that are independent of the translation engine.
 *
 * Cantonese is preserved as its own source code. ML Kit has no Cantonese model,
 * so the optional pivot relabels the transcript as Chinese. That is best-effort
 * Chinese translation, not native Cantonese support, and both the actual source
 * and the effective translation language are retained.
 */
object TranslationLanguages {
    const val CANTONESE = "yue"
    const val CHINESE = "zh"

    const val SAME_AS_TARGET_LABEL = "(Same as target language)"

    /** Optional, best-effort pivot. Null for every language except Cantonese. */
    fun cantonesePivot(tag: String): String? = if (tag == CANTONESE) CHINESE else null

    fun isSameLanguage(source: String, target: String): Boolean = source == target

    fun fallbackNote(source: String, effective: String): String? =
        if (source == CANTONESE && effective == CHINESE) {
            "yue -> zh (best-effort Chinese translation)"
        } else {
            null
        }
}