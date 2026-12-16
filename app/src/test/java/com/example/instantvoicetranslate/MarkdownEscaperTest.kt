package com.example.instantvoicetranslate

import com.example.instantvoicetranslate.export.MarkdownEscaper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MarkdownEscaperTest {

    @Test
    fun headingMarkerIsEscaped() {
        assertEquals("\\# heading", MarkdownEscaper.escape("# heading"))
    }

    @Test
    fun emphasisAndCodeMarkersAreEscaped() {
        assertEquals("a \\*b\\* c", MarkdownEscaper.escape("a *b* c"))
        assertEquals("snake\\_case", MarkdownEscaper.escape("snake_case"))
        assertEquals("use \\`code\\`", MarkdownEscaper.escape("use `code`"))
    }

    @Test
    fun linkSyntaxCannotSurvive() {
        val escaped = MarkdownEscaper.escape("[click](https://example.com)")
        assertFalse(escaped.contains("[click]"))
        assertEquals("\\[click\\](https://example.com)", escaped)
    }

    @Test
    fun tablePipeIsEscaped() {
        assertEquals("a \\| b", MarkdownEscaper.escape("a | b"))
    }

    @Test
    fun newlinesAreFlattenedToOneLine() {
        assertEquals("line one line two", MarkdownEscaper.escape("line one\nline two"))
        assertEquals("line one line two", MarkdownEscaper.escape("line one\r\nline two"))
    }

    @Test
    fun orderedListPrefixIsEscaped() {
        assertEquals("\\1. ordered", MarkdownEscaper.escape("1. ordered"))
        assertEquals("\\2) ordered", MarkdownEscaper.escape("2) ordered"))
    }

    @Test
    fun quoteAndListPrefixesAreEscaped() {
        assertEquals("\\> quoted", MarkdownEscaper.escape("> quoted"))
        assertEquals("\\- item", MarkdownEscaper.escape("- item"))
    }

    @Test
    fun nonLatinTextIsPreserved() {
        val chinese = "\u6211\u4EEC\u5148\u786E\u8BA4\u4EA4\u4ED8\u65E5\u671F\u3002"
        val japanese = "\u3053\u3093\u306B\u3061\u306F"
        val korean = "\uC548\uB155\uD558\uC138\uC694"

        assertEquals(chinese, MarkdownEscaper.escape(chinese))
        assertEquals(japanese, MarkdownEscaper.escape(japanese))
        assertEquals(korean, MarkdownEscaper.escape(korean))
    }

    @Test
    fun controlCharactersAreRemoved() {
        assertEquals("ab", MarkdownEscaper.escape("a\u0007b"))
    }
}