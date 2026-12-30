// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import ru.govorun.keyboard.ui.EMOJI_KEY_IN_LETTERS
import ru.govorun.keyboard.ui.KeyboardStarterTheme
import ru.govorun.keyboard.ui.KeyboardThemeStore
import ru.govorun.keyboard.ui.LanguageKeyMode
import ru.govorun.keyboard.ui.ResolvedGradient
import ru.govorun.keyboard.ui.ResolvedTheme
import ru.govorun.keyboard.ui.ThemeOverrides
import ru.govorun.keyboard.ui.UserTheme
import ru.govorun.keyboard.ui.applyUserTheme
import ru.govorun.keyboard.ui.languageKeyLabel

const val USER_THEME_PREFIX = "user:"

data class Palette(val background: Int, val key: Int, val special: Int, val text: Int, val accent: Int,
    val onAccent: Int = Color.rgb(0,44,70), val muted: Int = Color.GRAY, val pressed: Int = accent,
    val coloredContrast: Boolean = false, val accentEnter: Boolean = true,
    val neutralOverlays: Boolean = coloredContrast, val recordingHazeColor: Int? = null)

/** One keyboard everywhere, or a layout that adapts to the field (search, link, ordinary text). */
const val ADAPTIVE_KEYBOARD = "keyboard_adaptive"

/** A recording may outlive the keyboard window; the microphone then needs a foreground service. */
const val BACKGROUND_LISTENING = "keyboard_background_listening"

/** Screenshots and screen recording are blocked while the clipboard panel is open. */
const val SECURE_BUFFER = "keyboard_secure_buffer"

/** Private fields also keep the pinned-template hint and the dictated text out of the keyboard's storage. */
const val PRIVATE_MODE = "keyboard_private_mode"

/** Keyboard-wide language key setting; older builds kept it inside the theme instead. */
const val LANGUAGE_KEY_MODE = "keyboard_language_mode"
const val LANGUAGE_KEY_SYMBOL = "keyboard_language_symbol"

/** Which of the system's three accent families drives the dynamic keyboard theme. */
const val DYNAMIC_COLOR_ROLE = "dynamic_role"

enum class DynamicColorRole(val key: String, val label: String, val family: Int) {
    PRIMARY("primary", "Первичный", 1),
    SECONDARY("secondary", "Вторичный", 2),
    TERTIARY("tertiary", "Третичный", 3);

    fun accentResource(dark: Boolean): Int = when (family) {
        1 -> if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_100
        2 -> if (dark) android.R.color.system_accent2_200 else android.R.color.system_accent2_100
        else -> if (dark) android.R.color.system_accent3_200 else android.R.color.system_accent3_100
    }

    fun onAccentResource(): Int = when (family) {
        1 -> android.R.color.system_accent1_900
        2 -> android.R.color.system_accent2_900
        else -> android.R.color.system_accent3_900
    }


    companion object {
        val DEFAULT = PRIMARY
        fun fromKey(value: String?): DynamicColorRole = entries.firstOrNull { it.key == value } ?: DEFAULT
    }
}

object Appearance {
    internal const val FILE = "appearance"
    fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** True while the keyboard may change its layout per field; off keeps the ordinary one everywhere. */
    fun adaptiveKeyboard(c: Context): Boolean = prefs(c).getBoolean(ADAPTIVE_KEYBOARD, true)

    /** True while hiding the keyboard keeps an active recording alive; off stops it as before. */
    fun backgroundListening(c: Context): Boolean = prefs(c).getBoolean(BACKGROUND_LISTENING, false)

    fun secureBuffer(c: Context): Boolean = prefs(c).getBoolean(SECURE_BUFFER, false)

    /** True while the person asked private fields to skip the template hint and the voice history. */
    fun privateFieldsRespected(c: Context): Boolean = prefs(c).getBoolean(PRIVATE_MODE, false)

    /** What the bottom-row language key does; a value from an old theme or the old switch is still respected. */
    internal fun languageKeyMode(c: Context): LanguageKeyMode {
        val prefs = prefs(c)
        prefs.getString(LANGUAGE_KEY_MODE, null)?.let { stored ->
            return runCatching { LanguageKeyMode.valueOf(stored) }.getOrDefault(LanguageKeyMode.DEFAULT)
        }
        userTheme(c)?.languageKey?.let { if (it != LanguageKeyMode.DEFAULT) return it }
        return if (prefs.getBoolean(EMOJI_KEY_IN_LETTERS, false)) LanguageKeyMode.EMOJI else LanguageKeyMode.DEFAULT
    }

    /** The symbol the language key types in [LanguageKeyMode.SYMBOL]; a theme value is the old location. */
    internal fun languageKeySymbol(c: Context): String? =
        (prefs(c).getString(LANGUAGE_KEY_SYMBOL, null) ?: userTheme(c)?.languageSymbol)?.takeIf(String::isNotEmpty)

    /** The value the language key draws, or null when the setting hides it. */
    internal fun languageKeyLabel(c: Context): String? = languageKeyLabel(languageKeyMode(c), languageKeySymbol(c))

    fun dynamicColorRole(c: Context): DynamicColorRole =
        DynamicColorRole.fromKey(prefs(c).getString(DYNAMIC_COLOR_ROLE, null))

    internal fun isDark(c: Context, mode: String? = null): Boolean =
        when (mode ?: prefs(c).getString("mode", "system")) {
            "dark" -> true; "light" -> false
            else -> c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }

    /** The starter palette a user theme builds on; an unknown or broken id falls back to dynamic colour. */
    internal fun resolveBaseTheme(theme: String, find: (String) -> UserTheme?): String {
        if (!theme.startsWith(USER_THEME_PREFIX)) return theme
        return find(theme.removePrefix(USER_THEME_PREFIX))?.base ?: "dynamic"
    }

    fun baseTheme(c: Context, theme: String): String =
        resolveBaseTheme(theme) { id -> KeyboardThemeStore.get(c).find(id) }

    /** The selected system accent in the mode and family the keyboard draws with. */
    fun dynamicAccent(c: Context, role: DynamicColorRole, dark: Boolean): Int = c.getColor(role.accentResource(dark))

    fun dynamicOnAccent(c: Context, role: DynamicColorRole): Int = c.getColor(role.onAccentResource())

    /** The palette of the dynamic theme; kept separate from Context so the role mapping can be tested. */
    internal fun dynamicPalette(dark: Boolean, role: DynamicColorRole, color: (Int) -> Int): Palette = Palette(
        color(if (dark) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_50),
        color(if (dark) android.R.color.system_neutral1_800 else android.R.color.system_neutral1_0),
        color(if (dark) android.R.color.system_neutral2_700 else android.R.color.system_neutral2_100),
        color(if (dark) android.R.color.system_neutral1_50 else android.R.color.system_neutral1_900),
        color(role.accentResource(dark)),
        color(role.onAccentResource()),
        color(if (dark) android.R.color.system_neutral2_300 else android.R.color.system_neutral2_600),
        color(if (dark) android.R.color.system_neutral2_600 else android.R.color.system_neutral2_200),
    )

    /** The user theme in use (or the one named by [color]); null for a built-in theme. */
    internal fun userTheme(c: Context, color: String? = null): UserTheme? {
        val theme = color ?: prefs(c).getString("color", "dynamic").orEmpty()
        if (!theme.startsWith(USER_THEME_PREFIX)) return null
        return KeyboardThemeStore.get(c).find(theme.removePrefix(USER_THEME_PREFIX))
    }

    /** Group and per-key overrides of the theme in use, or null when it has none. */
    internal fun themeStyle(c: Context, color: String? = null): ThemeOverrides? =
        userTheme(c, color)?.overrides?.takeUnless { it.isEmpty() }

    /** The base palette of a built-in theme id and its gradient end, before any user theme is applied. */
    private fun base(c: Context, theme: String, dark: Boolean, role: DynamicColorRole): Pair<Palette, Int?> {
        KeyboardStarterTheme.palette(theme, dark)?.let { palette ->
            return palette to KeyboardStarterTheme.find(theme)?.gradientEnd(palette.background)
        }
        if (theme == "dynamic") return dynamicPalette(dark, role, c::getColor) to null
        if (theme == "rose") return (if (dark) Palette(Color.rgb(42,35,35),Color.rgb(61,51,51),Color.rgb(75,62,62),Color.rgb(246,233,233),Color.rgb(223,194,193),Color.rgb(55,33,34),Color.rgb(193,171,171),Color.rgb(99,77,77))
            else Palette(Color.rgb(246,236,235),Color.WHITE,Color.rgb(235,224,222),Color.rgb(55,49,49),Color.rgb(235,224,222),Color.rgb(55,49,49),Color.rgb(107,96,96),Color.rgb(221,204,202))) to null
        val accent = Color.parseColor(when (theme) { "green" -> "#C4EAD2"; "plum" -> "#EBD2F2"; else -> "#D3E3FD" })
        val palette = if (dark) Palette(Color.rgb(32,33,36), Color.rgb(48,49,52), Color.rgb(60,64,67), Color.rgb(232,234,237), accent,
            Color.rgb(27,44,67),Color.rgb(171,176,181),Color.rgb(80,85,92))
        else Palette(Color.rgb(231,233,236), Color.WHITE, Color.rgb(216,222,230), Color.rgb(32,33,36), accent,
            Color.rgb(27,44,67),Color.rgb(95,99,104),Color.rgb(200,211,228))
        return palette to null
    }

    /** Base palette of [theme] before the user theme layer; [theme] may be a built-in id or a stored user theme. */
    internal fun basePalette(c: Context, mode: String? = null, color: String? = null,
        dynamicRole: DynamicColorRole? = null): Palette {
        val dark = isDark(c, mode)
        val selected = color ?: prefs(c).getString("color", "dynamic").orEmpty()
        val role = dynamicRole ?: dynamicColorRole(c)
        return base(c, baseTheme(c, selected), dark, role).first
    }

    /**
     * Resolves the active (or requested) theme: base palette, then the stored user theme or the
     * unsaved [theme] draft, including tone, background override and gradient.
     */
    internal fun resolveTheme(c: Context, mode: String? = null, color: String? = null,
        dynamicRole: DynamicColorRole? = null, theme: UserTheme? = null): ResolvedTheme {
        val dark = isDark(c, mode)
        val selected = color ?: prefs(c).getString("color", "dynamic").orEmpty()
        val user = theme ?: userTheme(c, color)
        val role = dynamicRole ?: dynamicColorRole(c)
        val baseId = user?.base ?: baseTheme(c, selected)
        val (palette, end) = base(c, baseId, dark, role)
        return applyUserTheme(palette, end, user)
    }

    internal fun themeGradient(c: Context, mode: String? = null, color: String? = null,
        dynamicRole: DynamicColorRole? = null, theme: UserTheme? = null): ResolvedGradient? =
        resolveTheme(c, mode, color, dynamicRole, theme).gradient

    fun palette(c: Context, mode: String? = null, color: String? = null,
        dynamicRole: DynamicColorRole? = null): Palette =
        resolveTheme(c, mode, color, dynamicRole).palette
    fun mix(from: Int, to: Int, amount: Float): Int {
        fun channel(a: Int, b: Int) = (a + (b - a) * amount).toInt()
        return Color.rgb(channel(Color.red(from), Color.red(to)), channel(Color.green(from), Color.green(to)),
            channel(Color.blue(from), Color.blue(to)))
    }
    fun background(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radius }
}
