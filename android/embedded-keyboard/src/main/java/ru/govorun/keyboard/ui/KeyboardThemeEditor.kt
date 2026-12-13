// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.product.ui.ProductTokens
import com.product.ui.SettingsGradientSliderRow
import kotlin.math.roundToInt
import ru.govorun.keyboard.Palette

/** What the user picked on the preview: whole blocks, or one key that belongs to no block. */
internal data class ThemeTarget(val groups: Set<KeyGroup> = emptySet(), val key: String? = null)

/** One thing the panel edits: a whole block, or a key outside the blocks. */
private data class EditUnit(val group: KeyGroup? = null, val key: String? = null)

/**
 * The compact panel of the picked blocks: fill and content, each reset on its own.
 * Sliders move every picked block from its own colour, so blocks keep the shades they had.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThemeStylePanel(
    target: ThemeTarget,
    overrides: ThemeOverrides,
    palette: Palette,
    revision: Int,
    onChange: (ThemeOverrides) -> Unit,
) {
    val units = remember(target) {
        if (target.groups.isNotEmpty()) target.groups.map { EditUnit(group = it) }
        else listOfNotNull(target.key?.let { EditUnit(key = it) })
    }
    fun styleOf(source: ThemeOverrides, unit: EditUnit): KeyStyle =
        if (unit.group != null) source.groups[unit.group] ?: KeyStyle() else source.keys[unit.key.orEmpty()] ?: KeyStyle()
    fun writeAll(style: (EditUnit) -> KeyStyle) = onChange(units.fold(overrides) { acc, unit ->
        val next = style(unit)
        if (unit.group != null) acc.withGroup(unit.group, next) else acc.withKey(unit.key.orEmpty(), next)
    })
    // The colour role a block paints with, so the sliders open on what the key really shows.
    fun paintKey(unit: EditUnit) = unit.key ?: KeyPaintRoles.representative(unit.group ?: KeyGroup.LETTERS)
    // Sliders work from the colours the blocks had when they were picked, not from the colours they
    // get while the finger moves: otherwise every step would compound onto the previous one.
    // [revision] changes on every reset, so the sliders reopen on the inherited values at once.
    val resetKey = target to revision
    val backgroundStart = remember(resetKey) {
        units.associateWith { unit ->
            styleOf(overrides, unit).background ?: KeyPaintRoles.background(paintKey(unit), palette)
        }
    }
    val contentStart = remember(resetKey) {
        units.associateWith { unit ->
            styleOf(overrides, unit).content ?: KeyPaintRoles.content(paintKey(unit), palette)
        }
    }
    val singleGroup = target.groups.singleOrNull()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Lg)) {
        Text(
            when {
                units.isEmpty() -> "Выберите клавишу"
                singleGroup != null -> groupTitle(singleGroup)
                target.key != null -> "Клавиша «${target.key}»"
                else -> "${units.size} ${blocksWord(units.size)}"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        ColorSection(
            title = "Фон клавиши",
            reference = units.firstOrNull()?.let(backgroundStart::getValue) ?: palette.key,
            resetKey = resetKey,
            onShift = { shift ->
                writeAll { unit -> styleOf(overrides, unit).withBackground(shift(backgroundStart.getValue(unit))) }
            },
            onAbsolute = { color -> writeAll { unit -> styleOf(overrides, unit).withBackground(color) } },
        )
        ColorSection(
            title = "Содержимое клавиши",
            reference = units.firstOrNull()?.let(contentStart::getValue) ?: palette.text,
            resetKey = resetKey,
            onShift = { shift ->
                writeAll { unit -> styleOf(overrides, unit).withContent(shift(contentStart.getValue(unit))) }
            },
            onAbsolute = { color -> writeAll { unit -> styleOf(overrides, unit).withContent(color) } },
        )
    }
}

/** The block's own reset: everything on it goes back to the theme, single keys of it included. */
internal fun ThemeOverrides.cleared(target: ThemeTarget): ThemeOverrides =
    if (target.key != null) withKey(target.key, KeyStyle())
    else target.groups.fold(this) { acc, group -> acc.withGroup(group, KeyStyle()).withoutKeysOf(group) }

/** The radius the picked block carries itself, or null while it follows the keyboard-wide value. */
internal fun ThemeOverrides.radiusOf(target: ThemeTarget): Float? =
    if (target.key != null) keys[target.key]?.radius
    else target.groups.firstNotNullOfOrNull { groups[it]?.radius }

/** Gives every picked block the same radius; an empty [radius] hands it back to the keyboard value. */
internal fun ThemeOverrides.withRadius(target: ThemeTarget, radius: Float?): ThemeOverrides =
    if (target.key != null) withKey(target.key, (keys[target.key] ?: KeyStyle()).withRadius(radius))
    else target.groups.fold(this) { acc, group ->
        acc.withGroup(group, (groups[group] ?: KeyStyle()).withRadius(radius))
    }

/** Whether the block has anything to reset, so the reset button knows when to be enabled. */
internal fun ThemeOverrides.hasOwn(target: ThemeTarget): Boolean =
    if (target.key != null) !(keys[target.key] ?: KeyStyle()).isEmpty()
    else target.groups.any { group ->
        !(groups[group] ?: KeyStyle()).isEmpty() ||
            keys.keys.any { ThemeOverrides.keyGroup(it) == group }
    }

/**
 * Hue, saturation, brightness, a one-shot contrast nudge and the same colour as HEX. Every block
 * receives the shift applied to its own colour, so two blocks never become one colour.
 */
@Composable
private fun ColorSection(
    title: String,
    reference: Int,
    resetKey: Any,
    onShift: (shift: (Int) -> Int) -> Unit,
    onAbsolute: (Int) -> Unit,
) {
    val start = remember(resetKey) { FloatArray(3).also { android.graphics.Color.colorToHSV(reference, it) } }
    var hue by remember(resetKey) { mutableFloatStateOf(start[0]) }
    var saturation by remember(resetKey) { mutableFloatStateOf(start[1]) }
    var brightness by remember(resetKey) { mutableFloatStateOf(start[2]) }
    var hex by remember(resetKey) { mutableStateOf(hexOf(reference)) }
    fun emit() {
        val shift: (Int) -> Int = { from ->
            shiftedColor(from, hue - start[0], saturation - start[1], brightness - start[2])
        }
        hex = hexOf(shift(reference))
        onShift(shift)
    }
    LaunchedEffect(reference) { hex = hexOf(reference) }
    Text(title, style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(start = ProductTokens.Settings.RowInset))
    // The track shows the whole range and the thumb takes the colour under the finger.
    fun shade(h: Float, s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))
    val thumb = shade(hue, saturation, brightness)
    SettingsGradientSliderRow("Оттенок", "${hue.roundToInt()}°", hue, 0f..360f, steps = 359,
            stops = List(13) { step -> shade(step * 30f, saturation, brightness) }, thumbColor = thumb,
    ) {
        hue = it; emit()
    }
    SettingsGradientSliderRow("Насыщенность", "${(saturation * 100).roundToInt()}%", saturation, 0f..1f, steps = 99,
            stops = listOf(shade(hue, 0f, brightness), shade(hue, 1f, brightness)), thumbColor = thumb,
    ) {
        saturation = it; emit()
    }
    SettingsGradientSliderRow("Яркость", "${(brightness * 100).roundToInt()}%", brightness, 0f..1f, steps = 99,
            stops = listOf(shade(hue, saturation, 0f), shade(hue, saturation, 1f)), thumbColor = thumb,
    ) {
        brightness = it; emit()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = ProductTokens.Settings.RowInset)) {
        OutlinedTextField(
                value = hex,
                onValueChange = { typed ->
                    hex = typed.uppercase()
                    val parsed = parseHex(typed) ?: return@OutlinedTextField
                    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(parsed, it) }
                    hue = hsv[0]; saturation = hsv[1]; brightness = hsv[2]
                    // A typed colour is exact, so every picked block takes it as is.
                    onAbsolute(parsed)
                },
                label = { Text("HEX") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
    }
}

/** Moves one block's own colour by the panel's shifts; the shade it had relative to others stays. */
private fun shiftedColor(
    start: Int,
    hueDelta: Float,
    saturationDelta: Float,
    brightnessDelta: Float,
): Int {
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(start, it) }
    val hue = ((hsv[0] + hueDelta) % 360f + 360f) % 360f
    val saturation = (hsv[1] + saturationDelta).coerceIn(0f, 1f)
    val brightness = (hsv[2] + brightnessDelta).coerceIn(0f, 1f)
    return android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness))
}

private fun blocksWord(count: Int): String {
    val tail = count % 100
    if (tail in 11..14) return "блоков"
    return when (count % 10) {
        1 -> "блок"
        2, 3, 4 -> "блока"
        else -> "блоков"
    }
}

private fun groupTitle(group: KeyGroup) = when (group) {
    KeyGroup.LETTERS -> "Буквы и цифры"
    KeyGroup.LANGUAGE -> "Клавиша смены языка"
    KeyGroup.SPACE -> "Пробел"
    KeyGroup.PUNCTUATION -> "Запятая и точка"
    KeyGroup.SHIFT_DELETE -> "Shift и Backspace"
    KeyGroup.SYMBOLS_SWITCH -> "Клавиша «?123»"
    KeyGroup.ENTER -> "Enter"
}

internal fun hexOf(color: Int) = String.format("#%06X", color and 0xFFFFFF)

internal fun parseHex(text: String): Int? {
    val body = text.removePrefix("#")
    if (body.length != 6 || !body.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) return null
    return 0xFF000000.toInt() or body.toLong(16).toInt()
}
