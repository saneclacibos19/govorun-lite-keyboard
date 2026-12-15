// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import ru.govorun.keyboard.Palette

/** Linear gradient angle convention: degrees clockwise, 0° left→right, 90° top→bottom. */
internal const val DEFAULT_GRADIENT_ANGLE = 45f

internal enum class GradientKind { LINEAR, RADIAL }

/**
 * A background gradient of a user theme. Start is always the resolved palette background.
 * [endColor] null keeps the base theme's gradient end (tone-shifted), or a fallback for solid bases.
 * Linear uses [angle]; radial uses [centerX]/[centerY] in 0..1 of the background bounds.
 */
internal data class ThemeGradient(
    val kind: GradientKind = GradientKind.LINEAR,
    val angle: Float = DEFAULT_GRADIENT_ANGLE,
    val centerX: Float = .5f,
    val centerY: Float = .5f,
    val endColor: Int? = null,
)

/** Global HSV shift added to every base palette colour; saturation and brightness stay clamped. */
internal data class ThemeTone(
    val hue: Float = 0f,
    val saturation: Float = 0f,
    val brightness: Float = 0f,
) {
    fun applyTo(color: Int): Int = shiftColor(color, hue, saturation, brightness)
    fun applyTo(palette: Palette): Palette = palette.copy(
        background = applyTo(palette.background), key = applyTo(palette.key),
        special = applyTo(palette.special), text = applyTo(palette.text),
        accent = applyTo(palette.accent), onAccent = applyTo(palette.onAccent),
        muted = applyTo(palette.muted), pressed = applyTo(palette.pressed),
    )
}

/** A gradient with its colours resolved, ready for the Canvas and Compose renderers. */
internal data class ResolvedGradient(
    val kind: GradientKind,
    val angle: Float,
    val centerX: Float,
    val centerY: Float,
    val start: Int,
    val end: Int,
)

internal data class ResolvedTheme(val palette: Palette, val gradient: ResolvedGradient?)

internal fun normalizeGradientAngle(angle: Float): Float =
    if (angle.isFinite()) ((angle % 360f) + 360f) % 360f else 0f

internal fun colorHsv(color: Int): FloatArray {
    val r = ((color shr 16) and 0xFF) / 255f
    val g = ((color shr 8) and 0xFF) / 255f
    val b = (color and 0xFF) / 255f
    val max = maxOf(r, g, b)
    val delta = max - minOf(r, g, b)
    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * ((b - r) / delta + 2f)
        else -> 60f * ((r - g) / delta + 4f)
    }
    return floatArrayOf(if (hue < 0f) hue + 360f else hue, if (max == 0f) 0f else delta / max, max)
}

internal fun hsvColor(hue: Float, saturation: Float, brightness: Float): Int {
    val h = normalizeGradientAngle(hue)
    val s = saturation.coerceIn(0f, 1f)
    val v = brightness.coerceIn(0f, 1f)
    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = v - c
    val (r, g, b) = when ((h / 60f).toInt().coerceAtMost(5)) {
        0 -> Triple(c, x, 0f)
        1 -> Triple(x, c, 0f)
        2 -> Triple(0f, c, x)
        3 -> Triple(0f, x, c)
        4 -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    fun channel(value: Float) = ((value + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
}

/** The same shift the block editor uses, so the global tone recolours every shade alike. */
internal fun shiftColor(color: Int, hueDelta: Float, saturationDelta: Float, brightnessDelta: Float): Int {
    val hsv = colorHsv(color)
    return hsvColor(hsv[0] + hueDelta, hsv[1] + saturationDelta, hsv[2] + brightnessDelta)
}

/** The HSV a tone slider shows for [baseBackground], so live edits start on the base colour. */
internal fun toneTargetHsv(baseBackground: Int, tone: ThemeTone?): FloatArray {
    val hsv = colorHsv(baseBackground)
    if (tone == null) return hsv
    hsv[0] = normalizeGradientAngle(hsv[0] + tone.hue)
    hsv[1] = (hsv[1] + tone.saturation).coerceIn(0f, 1f)
    hsv[2] = (hsv[2] + tone.brightness).coerceIn(0f, 1f)
    return hsv
}

internal fun toneForHsv(baseBackground: Int, target: FloatArray): ThemeTone {
    val base = colorHsv(baseBackground)
    return ThemeTone(
        hue = target[0] - base[0],
        saturation = target[1] - base[1],
        brightness = target[2] - base[2],
    )
}

internal fun mixColors(from: Int, to: Int, amount: Float): Int {
    fun channel(shift: Int): Int {
        val a = (from shr shift) and 0xFF
        val b = (to shr shift) and 0xFF
        return (a + (b - a) * amount + 0.5f).toInt().coerceIn(0, 255)
    }
    return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

/** Linear gradient line endpoints in the same pixels as [width]/[height]; works on Canvas and Compose. */
internal fun linearGradientPoints(angle: Float, width: Float, height: Float): FloatArray {
    val radians = Math.toRadians(normalizeGradientAngle(angle).toDouble())
    val dx = cos(radians).toFloat()
    val dy = sin(radians).toFloat()
    val cx = width / 2f
    val cy = height / 2f
    val half = abs(dx) * width / 2f + abs(dy) * height / 2f
    return floatArrayOf(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half)
}

internal fun radialGradientRadius(centerX: Float, centerY: Float, width: Float, height: Float): Float {
    val cx = centerX.coerceIn(0f, 1f) * width
    val cy = centerY.coerceIn(0f, 1f) * height
    fun distance(x: Float, y: Float) = hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
    return maxOf(distance(0f, 0f), distance(width, 0f), distance(0f, height), distance(width, height))
}

internal fun ThemeGradient.resolve(start: Int, palette: Palette, inheritedEnd: Int?): ResolvedGradient =
    ResolvedGradient(
        kind = kind,
        angle = normalizeGradientAngle(angle),
        centerX = centerX.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: .5f,
        centerY = centerY.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: .5f,
        start = start,
        // shortcut: a gradient on a solid base fades towards the key surface, upgrade when the UI picks an end colour
        end = endColor ?: inheritedEnd ?: mixColors(palette.background, palette.key, .5f),
    )

/**
 * User theme on top of [base]: tone shifts every base colour first, then the panel background
 * override wins for the panel; key/group overrides are applied later at draw time and stay fixed.
 * A built-in gradient keeps its legacy look as linear 45° (top-left→bottom-right).
 */
internal fun applyUserTheme(base: Palette, baseEnd: Int?, theme: UserTheme?): ResolvedTheme {
    if (theme == null) {
        val gradient = baseEnd?.let {
            ResolvedGradient(GradientKind.LINEAR, DEFAULT_GRADIENT_ANGLE, .5f, .5f, base.background, it)
        }
        return ResolvedTheme(base, gradient)
    }
    val tone = theme.tone
    val toned = tone?.applyTo(base) ?: base
    val palette = theme.background?.let { toned.copy(background = it) } ?: toned
    val inherited = baseEnd?.let { tone?.applyTo(it) ?: it }
    val gradient = when {
        theme.suppressGradient -> null
        theme.gradient != null -> theme.gradient.resolve(palette.background, palette, inherited)
        inherited != null -> ResolvedGradient(GradientKind.LINEAR, DEFAULT_GRADIENT_ANGLE, .5f, .5f, palette.background, inherited)
        else -> null
    }
    return ResolvedTheme(palette, gradient)
}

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

/** The colour Enter is actually drawn with, so recording effects follow a recoloured Enter as well. */
internal fun recordingAccent(overrides: ThemeOverrides?, palette: Palette): Int =
    overrides?.background("↵", palette.accent) ?: palette.accent

/** Background override of Enter, whether the editor stored it as the whole block or as one key. */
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

/** True when [base] is the dynamic system theme, the only base whose accent role can change the colours. */
internal fun baseUsesDynamicColor(baseId: String): Boolean = baseId == "dynamic"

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
    val background: Int? = null,
    val tone: ThemeTone? = null,
    val gradient: ThemeGradient? = null,
    val suppressGradient: Boolean = false,
) {
    companion object {
        const val MAX_NAME = 48
        const val MAX_SYMBOL = 2
        const val MAX_THEMES = 40
        const val MAX_KEYS = 200
        val ID = Regex("^[A-Za-z0-9_-]{1,48}$")
    }
}
