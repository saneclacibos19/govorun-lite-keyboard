// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.suggestions

/**
 * Pinned clipboard entries offered as a completion of the word being typed. The strip shows the whole
 * entry and accepting it replaces the typed prefix, so the field ends up with exactly the pinned text.
 */
internal object TemplateCompletion {
    /** The user asked for five typed characters; shorter prefixes match too many entries. */
    const val MIN_PREFIX = 5

    fun match(prefix: String, texts: List<String>): String? {
        if (prefix.length < MIN_PREFIX) return null
        if (prefix.any(Char::isWhitespace)) return null
        return texts.firstOrNull { text ->
            text.length > prefix.length && text.regionMatches(0, prefix, 0, prefix.length, ignoreCase = true)
        }
    }
}
