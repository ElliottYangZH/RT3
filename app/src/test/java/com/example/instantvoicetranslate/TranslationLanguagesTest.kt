package com.example.instantvoicetranslate

import com.example.instantvoicetranslate.translation.TranslationLanguages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationLanguagesTest {

    @Test
    fun cantoneseIsPreservedAsItsOwnCode() {
        assertEquals("yue", TranslationLanguages.CANTONESE)
        assertFalse(TranslationLanguages.isSameLanguage("yue", "zh"))
    }

    @Test
    fun pivotAppliesOnlyToCantonese() {
        assertEquals("zh", TranslationLanguages.cantonesePivot("yue"))
        assertNull(TranslationLanguages.cantonesePivot("zh"))
        assertNull(TranslationLanguages.cantonesePivot("en"))
    }

    @Test
    fun sameLanguageBypassIsExact() {
        assertTrue(TranslationLanguages.isSameLanguage("en", "en"))
        assertFalse(TranslationLanguages.isSameLanguage("en", "ru"))
    }

    @Test
    fun fallbackNoteLabelsThePivotAsBestEffortChinese() {
        val note = TranslationLanguages.fallbackNote("yue", "zh")
        assertEquals("yue -> zh (best-effort Chinese translation)", note)
        assertNull(TranslationLanguages.fallbackNote("zh", "zh"))
        assertNull(TranslationLanguages.fallbackNote("en", "ru"))
    }
}