package com.example.instantvoicetranslate.export

/**
 * Escapes spoken text so it cannot disrupt Markdown document structure.
 *
 * Newlines and control characters are removed because a spoken segment is one
 * logical line; block markers, emphasis, links and code markers are escaped.
 */
object MarkdownEscaper {

    private val INLINE_SPECIALS = charArrayOf('\\', '`', '*', '_', '[', ']', '<', '>', '|', '~')
    private val BLOCK_PREFIXES = charArrayOf('#', '-', '+', '>', '=')
    private val ORDERED_LIST = Regex("^\\d+[.)]\\s")

    fun escape(text: String): String {
        val flattened = flatten(text)
        val builder = StringBuilder(flattened.length + 8)
        var index = 0
        while (index < flattened.length) {
            val ch = flattened[index]
            if (ch in INLINE_SPECIALS) {
                builder.append('\\')
            }
            builder.append(ch)
            index++
        }

        val escaped = builder.toString()
        val needsBlockEscape = escaped.isNotEmpty() && (
            escaped[0] in BLOCK_PREFIXES ||
                ORDERED_LIST.containsMatchIn(escaped) ||
                escaped.startsWith("    ") ||
                escaped.startsWith("\t")
            )
        return if (needsBlockEscape) "\\$escaped" else escaped
    }

    /** Remove line breaks and control characters, collapse runs of spaces. */
    private fun flatten(text: String): String {
        val builder = StringBuilder(text.length)
        var lastWasSpace = false
        for (ch in text) {
            when {
                ch == '\n' || ch == '\r' || ch == '\t' -> {
                    if (!lastWasSpace && builder.isNotEmpty()) {
                        builder.append(' ')
                        lastWasSpace = true
                    }
                }

                ch.isISOControl() -> Unit

                ch == ' ' -> {
                    if (!lastWasSpace) {
                        builder.append(' ')
                        lastWasSpace = true
                    }
                }

                else -> {
                    builder.append(ch)
                    lastWasSpace = false
                }
            }
        }
        return builder.toString().trim()
    }
}