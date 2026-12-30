// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.content.SharedPreferences
import ru.govorun.keyboard.*

internal fun KeyboardSurface.holdsLanguage(key: String?) =
    key == "Пробел" && !emoji && !numeric && page == KeyboardPage.LETTERS

/** What a held Space does: the stock key switches language on tap, so then the hold only picks a layout. */
internal fun KeyboardSurface.languageHoldLabel(): String =
    if (Appearance.languageKeyMode(context) != LanguageKeyMode.DEFAULT) "Сменить язык" else "Выбор раскладки"

/**
 * Long press that offers emoji: its own key, the comma whenever the language key is not that key, and the
 * symbol of a symbol key, so a keyboard without a language key still reaches emoji. The setting can give
 * this hold to the language switch instead (see [holdsLanguageInstead]).
 */
internal fun KeyboardSurface.holdsEmoji(key: String?): Boolean {
    if (!wordSwipeLayout || key == null) return false
    if (key == "Эмодзи") return true
    val mode = Appearance.languageKeyMode(context)
    if (mode == LanguageKeyMode.EMOJI) return false
    if (key == ",") return true
    return mode == LanguageKeyMode.SYMBOL && key == Appearance.languageKeySymbol(context)
}

/**
 * The hold that offers the other action too: it shows the emoji and language icons together, so the
 * finger picks one and the settings keep a single mode without a hidden second choice.
 */
internal fun KeyboardSurface.holdsLanguageInstead(key: String?): Boolean = false

/** The buttons the hold menu offers, in the order the settings keep them. */
internal fun holdChoices(emoji: Boolean, language: Boolean, action: (String) -> Unit): List<IconChoice> = buildList {
    if (emoji) add(IconChoice(R.drawable.ic_keyboard_smiley, "Эмодзи") { action("Эмодзи") })
    if (language) add(IconChoice(R.drawable.ic_language, "Сменить язык") { action("Язык") })
}

/** Both settings off leave the hold silent instead of falling back to the emoji panel. */
internal fun KeyboardSurface.holdChoices(): List<IconChoice> {
    val prefs = Appearance.prefs(context)
    return holdChoices(KeyboardPreferences.holdEmoji(prefs), KeyboardPreferences.holdLanguage(prefs), action)
}

internal fun KeyboardSurface.letterHoldDigits(prefs: SharedPreferences) =
    !numberRow && visibleSymbolRow?.includesDigits != true && prefs.getBoolean(KeyboardPreferences.LONG_PRESS_DIGITS, true)

internal fun KeyboardSurface.symbolVariants(key: KeyArea): SymbolVariants? {
    val prefs = Appearance.prefs(context)
    if (emoji || numeric || KeyboardPreferences.symbolHoldMs(prefs) == 0) return null
    if (key.value.startsWith(LITERAL_KEY)) return visibleSymbolRow?.variants(key.value.substring(1), russian)
    if (page != KeyboardPage.LETTERS) return KeyboardSymbolAlternates.find(page, russian, key.value)
    if (key.value.singleOrNull()?.isDigit() == true) {
        return KeyboardSymbolAlternates.find(KeyboardPage.SYMBOLS, russian, key.value)
    }
    return KeyboardLetterAlternates.find(key.value, russian, letterHoldDigits(prefs))
}

internal fun KeyboardSurface.showSymbolAlternates(key: KeyArea): Boolean {
    val variants = symbolVariants(key) ?: return false
    if (!symbolPopup.show(key, variants, upper && page == KeyboardPage.LETTERS && !key.value.startsWith(LITERAL_KEY))) return false
    held = true
    invalidate()
    overlayHost?.invalidate()
    return true
}
