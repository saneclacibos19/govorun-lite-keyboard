// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Group membership and the per-property inheritance the theme editor relies on. */
class ThemeOverridesTest {
    @Test
    fun everyEditableBlockHasItsGroup() {
        assertEquals(KeyGroup.LETTERS, ThemeOverrides.keyGroup("а"))
        assertEquals(KeyGroup.LETTERS, ThemeOverrides.keyGroup("7"))
        // The language key has its own block since the editor was split further.
        assertEquals(KeyGroup.LANGUAGE, ThemeOverrides.keyGroup("Язык"))
        assertEquals(KeyGroup.LANGUAGE, ThemeOverrides.keyGroup("Эмодзи"))
        assertEquals(KeyGroup.SPACE, ThemeOverrides.keyGroup("Пробел"))
        assertEquals(KeyGroup.PUNCTUATION, ThemeOverrides.keyGroup(","))
        assertEquals(KeyGroup.PUNCTUATION, ThemeOverrides.keyGroup("."))
        assertEquals(KeyGroup.SHIFT_DELETE, ThemeOverrides.keyGroup("⇧"))
        assertEquals(KeyGroup.SHIFT_DELETE, ThemeOverrides.keyGroup("⌫"))
        assertEquals(KeyGroup.SYMBOLS_SWITCH, ThemeOverrides.keyGroup("?123"))
        assertEquals(KeyGroup.ENTER, ThemeOverrides.keyGroup("↵"))
        assertNull(ThemeOverrides.keyGroup("АБВ"))
        assertNull(ThemeOverrides.keyGroup("=\\<"))
    }

    @Test
    fun individualPropertyWinsOnlyForThatProperty() {
        val style = ThemeOverrides(
            groups = mapOf(KeyGroup.LETTERS to KeyStyle(background = 1, content = 2, radius = 8f)),
            keys = mapOf("а" to KeyStyle(background = 9)),
        )
        assertEquals(9, style.background("а", base = 0))
        assertEquals(2, style.content("а", base = 0))
        assertEquals(8f, style.radius("а", base = 6f), 0.001f)
        assertEquals(1, style.background("б", base = 0))
    }

    @Test
    fun changingAGroupRadiusKeepsAnIndividualBackground() {
        val individual = ThemeOverrides(keys = mapOf("а" to KeyStyle(background = 9)))
        val changed = individual.withGroup(KeyGroup.LETTERS, KeyStyle(radius = 12f))
        assertEquals(9, changed.background("а", base = 0))
        assertEquals(12f, changed.radius("а", base = 6f), 0.001f)
        assertEquals(12f, changed.radius("б", base = 6f), 0.001f)
    }

    @Test
    fun droppingAnIndividualPropertyFallsBackToTheGroup() {
        val style = ThemeOverrides(
            groups = mapOf(KeyGroup.LETTERS to KeyStyle(background = 1)),
            keys = mapOf("а" to KeyStyle(background = 9)),
        )
        val cleared = style.withKey("а", KeyStyle())
        assertEquals(1, cleared.background("а", base = 0))
        assertTrue(cleared.keys.isEmpty())
    }

    @Test
    fun groupResetKeepsOtherGroups() {
        val style = ThemeOverrides(
            groups = mapOf(KeyGroup.LETTERS to KeyStyle(background = 1), KeyGroup.ENTER to KeyStyle(content = 5)),
            keys = mapOf("а" to KeyStyle(background = 9), "↵" to KeyStyle(content = 7)),
        )
        val reset = style.withoutKeysOf(KeyGroup.LETTERS)
        assertEquals(1, reset.background("а", base = 0))
        // The Enter key keeps its own content override; its group only supplies what it lacks.
        assertEquals(7, reset.content("↵", base = 0))
        assertEquals(2, reset.background("↵", base = 2))
        assertEquals(7, reset.keys.getValue("↵").content)
    }

    @Test
    fun emptyOverridesLeaveThePaletteAlone() {
        val empty = ThemeOverrides.EMPTY
        assertTrue(empty.isEmpty())
        assertEquals(4, empty.background("а", base = 4))
        assertEquals(4, empty.content("а", base = 4))
        assertEquals(6f, empty.radius("а", base = 6f), 0.001f)
        assertFalse(empty.withGroup(KeyGroup.SPACE, KeyStyle(background = 3)).isEmpty())
    }

    @Test
    fun oneEditReachesEveryPickedBlock() {
        val picked = setOf(KeyGroup.LETTERS, KeyGroup.LANGUAGE, KeyGroup.SPACE)
        val style = picked.fold(ThemeOverrides.EMPTY) { acc, group -> acc.withGroup(group, KeyStyle(background = 7)) }
        assertEquals(7, style.background("а", base = 0))
        assertEquals(7, style.background("Язык", base = 0))
        assertEquals(7, style.background("Пробел", base = 0))
        assertEquals(0, style.background("⌫", base = 0))
        assertEquals(3, style.groups.size)
    }

    @Test
    fun theLanguageKeyModeDecidesItsLabel() {
        assertEquals("Язык", languageKeyLabel(LanguageKeyMode.DEFAULT, symbol = null))
        assertEquals("Эмодзи", languageKeyLabel(LanguageKeyMode.EMOJI, symbol = null))
        assertEquals("@", languageKeyLabel(LanguageKeyMode.SYMBOL, symbol = "@"))
        // A symbol mode without a symbol still draws the stock word.
        assertEquals("Язык", languageKeyLabel(LanguageKeyMode.SYMBOL, symbol = null))
        // A hidden key is the one case with no label at all.
        assertNull(languageKeyLabel(LanguageKeyMode.OFF, symbol = "@"))
    }

    @Test
    fun aBlockIsResolvedForAKeyWhoseValueIsDynamic() {
        // The language key may draw any symbol, so the caller passes the block explicitly.
        val style = ThemeOverrides(groups = mapOf(KeyGroup.LANGUAGE to KeyStyle(background = 7)))
        assertEquals(7, style.background("@", base = 0, group = KeyGroup.LANGUAGE))
        assertEquals(0, style.background("@", base = 0))
    }

    @Test
    fun theCornerRadiusBelongsToThePickedBlockOnly() {
        val overrides = ThemeOverrides(groups = mapOf(KeyGroup.SPACE to KeyStyle(radius = 40f)))
        assertEquals(40f, overrides.radiusOf(ThemeTarget(groups = setOf(KeyGroup.SPACE))) ?: -1f)
        // Another block has no radius of its own, so it keeps following the keyboard value.
        assertEquals(null, overrides.radiusOf(ThemeTarget(groups = setOf(KeyGroup.ENTER))))
        val next = overrides.withRadius(ThemeTarget(groups = setOf(KeyGroup.ENTER)), 12f)
        assertEquals(12f, next.radiusOf(ThemeTarget(groups = setOf(KeyGroup.ENTER))) ?: -1f)
        assertEquals(40f, next.radiusOf(ThemeTarget(groups = setOf(KeyGroup.SPACE))) ?: -1f)
        // An empty radius hands the block back to the keyboard value.
        assertEquals(null, next.withRadius(ThemeTarget(groups = setOf(KeyGroup.ENTER)), null)
            .radiusOf(ThemeTarget(groups = setOf(KeyGroup.ENTER))))
        // A key outside the blocks carries its own radius, Enter included.
        val key = ThemeOverrides.EMPTY.withRadius(ThemeTarget(key = "↵"), 9f)
        assertEquals(9f, key.radiusOf(ThemeTarget(key = "↵")) ?: -1f)
    }

    @Test
    fun resettingTheBlockDropsItsStyleAndTheKeysOfItsBlock() {
        val overrides = ThemeOverrides(
            groups = mapOf(KeyGroup.SPACE to KeyStyle(background = 7, radius = 12f)),
            keys = mapOf("а" to KeyStyle(background = 1), "Пробел" to KeyStyle(content = 2)),
        )
        val cleared = overrides.cleared(ThemeTarget(groups = setOf(KeyGroup.SPACE)))
        // The block style and every single key that belongs to the block are gone; nothing else is.
        assertNull(cleared.groups[KeyGroup.SPACE])
        assertFalse(cleared.keys.containsKey("Пробел"))
        assertEquals(1, cleared.keys["а"]?.background)
        // A key outside the blocks is reset on its own.
        val key = overrides.cleared(ThemeTarget(key = "а"))
        assertNull(key.keys["а"])
        assertEquals(7, key.groups[KeyGroup.SPACE]?.background)
    }

    @Test
    fun aBlockKnowsWhenItHasSomethingToReset() {
        assertFalse(ThemeOverrides.EMPTY.hasOwn(ThemeTarget(groups = setOf(KeyGroup.ENTER))))
        // A colour of a single key of the block still counts: the block reset clears it too.
        val perKey = ThemeOverrides(keys = mapOf("↵" to KeyStyle(radius = 4f)))
        assertTrue(perKey.hasOwn(ThemeTarget(groups = setOf(KeyGroup.ENTER))))
        assertTrue(perKey.hasOwn(ThemeTarget(key = "↵")))
        assertFalse(perKey.hasOwn(ThemeTarget(key = "а")))
    }

    @Test
    fun hidingTheLanguageKeyGivesItsWidthToTheSpace() {
        val withKey = lettersBottomRow(",", "Язык")
        val hidden = lettersBottomRow(",", null)
        assertEquals(listOf("?123", ",", "Язык", "Пробел", ".", "↵"), withKey.first)
        assertEquals(listOf("?123", ",", "Пробел", ".", "↵"), hidden.first)
        // The row loses one key and the space takes all of its width.
        assertEquals(withKey.second.first(), hidden.second.first(), 0.001f)
        assertEquals(5f, hidden.second[2], 0.001f)
        assertEquals(withKey.second.sum(), hidden.second.sum(), 0.001f)
        // A symbol key replaces the language label and is what gets typed.
        assertEquals("@", lettersBottomRow(",", "@").first[2])
    }
}
