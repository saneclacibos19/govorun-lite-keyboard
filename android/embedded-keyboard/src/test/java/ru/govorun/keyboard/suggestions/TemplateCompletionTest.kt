// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.suggestions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Авто. подсказки из Закрепов": a pinned entry completes the word once five characters are typed. */
class TemplateCompletionTest {
    private val pinned = listOf("mail@example.com", "Текст для вставки")

    @Test
    fun fiveTypedCharactersStartTheCompletion() {
        assertEquals("mail@example.com", TemplateCompletion.match("mail@", pinned))
        assertEquals("Текст для вставки", TemplateCompletion.match("Текст", pinned))
    }

    @Test
    fun shorterPrefixesOfferNothing() {
        assertNull(TemplateCompletion.match("mail", pinned))
        assertNull(TemplateCompletion.match("Текс", pinned))
    }

    @Test
    fun matchingIgnoresCaseAndStopsWhenItDiverges() {
        assertEquals("mail@example.com", TemplateCompletion.match("MAIL@EX", pinned))
        assertNull(TemplateCompletion.match("mailx", pinned))
    }

    @Test
    fun aCompleteEntryIsNotSuggestedAgain() {
        assertNull(TemplateCompletion.match("mail@example.com", pinned))
    }

    @Test
    fun thePrefixMustBeOneWord() {
        assertNull(TemplateCompletion.match("mail @", pinned))
    }
}
