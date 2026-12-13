// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import ru.govorun.keyboard.Palette

/**
 * One editable block of the keyboard. Letters, digits and the language key are one group even though
 * they sit in different rows; Space, punctuation, Shift/Backspace, the symbols switch and Enter each
 * have their own. Keys outside these groups (back-to-letters, operators, emoji tabs) keep the theme
 * colours and can only be styled one by one.
 */
internal enum class KeyGroup { LETTERS, LANGUAGE, SPACE, PUNCTUATION, SHIFT_DELETE, SYMBOLS_SWITCH, ENTER }

/** Colours in ARGB and the corner radius in dp; null means "inherit". */
internal data class KeyStyle(
    val background: Int? = null,
    val content: Int? = null,
    val radius: Float? = null,
) {
    fun isEmpty() = background == null && content == null && radius == null
    fun withBackground(value: Int?) = copy(background = value)
    fun withContent(value: Int?) = copy(content = value)
    fun withRadius(value: Float?) = copy(radius = value)
}

/**
 * Per-property overrides: an individual key first, then its group, then the theme palette.
 * Properties inherit independently, so a group radius never overwrites an individual background.
 */
internal data class ThemeOverrides(
    val groups: Map<KeyGroup, KeyStyle> = emptyMap(),
    val keys: Map<String, KeyStyle> = emptyMap(),
) {
    fun background(key: String, base: Int, group: KeyGroup? = keyGroup(key)): Int =
        keys[key]?.background ?: groups[group]?.background ?: base

    fun content(key: String, base: Int, group: KeyGroup? = keyGroup(key)): Int =
        keys[key]?.content ?: groups[group]?.content ?: base

    /** [base] is the default radius in dp; the resolved radius is in dp too. */
    fun radius(key: String, base: Float, group: KeyGroup? = keyGroup(key)): Float =
        keys[key]?.radius ?: groups[group]?.radius ?: base

    fun style(key: String, group: KeyGroup? = keyGroup(key)): KeyStyle =
        keys[key] ?: groups[group] ?: KeyStyle()

    fun isEmpty() = groups.values.all(KeyStyle::isEmpty) && keys.values.all(KeyStyle::isEmpty)

    fun withKey(key: String, style: KeyStyle): ThemeOverrides {
        val next = keys.toMutableMap()
        if (style.isEmpty()) next.remove(key) else next[key] = style
        return copy(keys = next)
    }

    fun withGroup(group: KeyGroup?, style: KeyStyle): ThemeOverrides {
        if (group == null) return this
        val next = groups.toMutableMap()
        if (style.isEmpty()) next.remove(group) else next[group] = style
        return copy(groups = next)
    }

    /** Drops every individual override of [group], so its keys take the group style again. */
    fun withoutKeysOf(group: KeyGroup): ThemeOverrides =
        copy(keys = keys.filterNot { keyGroup(it.key) == group })

    companion object {
        val EMPTY = ThemeOverrides()

        fun keyGroup(value: String): KeyGroup? = when {
            value.length == 1 && value[0].isLetterOrDigit() -> KeyGroup.LETTERS
            value == "Язык" || value == "Эмодзи" -> KeyGroup.LANGUAGE
            value == "Пробел" -> KeyGroup.SPACE
            value == "," || value == "." -> KeyGroup.PUNCTUATION
            value == "⇧" || value == "⌫" -> KeyGroup.SHIFT_DELETE
            value == "?123" -> KeyGroup.SYMBOLS_SWITCH
            value == "↵" -> KeyGroup.ENTER
            else -> null
        }
    }
}

/** What the bottom-row language key does; a keyboard-wide setting, kept in the theme only by old builds. */
internal enum class LanguageKeyMode { DEFAULT, SYMBOL, EMOJI, OFF }

/** The value the language key draws, or null when the setting hides it from the keyboard. */
internal fun languageKeyLabel(mode: LanguageKeyMode, symbol: String?): String? = when (mode) {
    LanguageKeyMode.DEFAULT -> "Язык"
    LanguageKeyMode.EMOJI -> "Эмодзи"
    LanguageKeyMode.SYMBOL -> symbol?.takeIf(String::isNotEmpty) ?: "Язык"
    LanguageKeyMode.OFF -> null
}

/**
 * The palette colours a block falls back to. The editor opens its sliders on the very colour the
 * keyboard draws, so a hue picked there is the hue that appears on the key.
 */
internal object KeyPaintRoles {
    fun background(key: String, palette: Palette): Int = when (key) {
        "↵" -> palette.accent
        "⇧", "⌫", "?123", ",", ".", "АБВ", "=\\<", "<", ">" -> palette.special
        else -> palette.key
    }

    fun content(key: String, palette: Palette): Int = when (key) {
        "↵" -> palette.onAccent
        "Пробел" -> palette.muted
        else -> palette.text
    }

    /** One key that stands for the whole block, since a block's colours come from its keys. */
    fun representative(group: KeyGroup): String = when (group) {
        KeyGroup.LETTERS -> "а"
        KeyGroup.LANGUAGE -> "Язык"
        KeyGroup.SPACE -> "Пробел"
        KeyGroup.PUNCTUATION -> ","
        KeyGroup.SHIFT_DELETE -> "⌫"
        KeyGroup.SYMBOLS_SWITCH -> "?123"
        KeyGroup.ENTER -> "↵"
    }
}

/**
 * A theme the user created or a changed copy of a built-in one; [base] names the starter theme or "dynamic".
 * [languageKey] and [languageSymbol] are read only to migrate a value an earlier build kept inside the theme.
 */
internal data class UserTheme(
    val id: String,
    val name: String,
    val base: String,
    val overrides: ThemeOverrides = ThemeOverrides.EMPTY,
    val fontId: String? = null,
    val languageKey: LanguageKeyMode = LanguageKeyMode.DEFAULT,
    val languageSymbol: String? = null,
) {
    companion object {
        const val MAX_NAME = 48
        const val MAX_SYMBOL = 2
        const val MAX_THEMES = 40
        const val MAX_KEYS = 200
        val ID = Regex("^[A-Za-z0-9_-]{1,48}$")
    }
}
