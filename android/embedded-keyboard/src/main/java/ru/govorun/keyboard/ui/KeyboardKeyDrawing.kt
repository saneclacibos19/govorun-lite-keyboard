// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.graphics.*
import android.os.*
import android.view.*
import android.view.accessibility.*
import kotlin.math.*
import ru.govorun.keyboard.*
import ru.govorun.keyboard.R

private val keyHintTypeface by lazy { Typeface.create("sans-serif", Typeface.BOLD) }
private const val MAX_MANUAL_SYMBOL_SCALE = 1.15f

/** Cursor mode dims the keys instead of hiding them: the layout stays readable while the finger moves the caret. */
private const val CURSOR_MODE_ALPHA = 128

internal fun KeyboardSurface.drawKeyboardKeys(canvas: Canvas) {
    if (emoji) {
        val palette = Appearance.palette(context)
        emojiPanel.draw(canvas, palette, down)
        drawEmojiDrag(canvas, palette)
        return
        }
    val resolved = if (themePreview == null) Appearance.resolveTheme(context) else null
    val p = themePreview?.first ?: resolved!!.palette
    // A preview of a built-in theme shows the palette alone, never the overrides of the active theme.
    val style = themeStyle ?: Appearance.themeStyle(context)?.takeIf { themePreview == null } ?: ThemeOverrides.EMPTY
    if (themePreview == null && resolved?.gradient == null) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint.apply { color = p.background })
    }
    val prefs = Appearance.prefs(context)
    val borders = themePreview?.second ?: prefs.getBoolean("borders", true)
    // One radius for the whole keyboard; a block of an older theme may still carry its own.
    val keyRadius = themePreviewRadius ?: prefs.getFloat("radius", KeyboardThemeStore.DEFAULT_RADIUS_DP)
    // The language key may draw a symbol; its block and the comma hint are resolved once for this draw.
    val languageValue = languageKeyValue
    val languageMode = Appearance.languageKeyMode(context)
    val showKeyHints = !numeric && page == KeyboardPage.LETTERS && KeyboardPreferences.symbolHoldMs(prefs) > 0
    val holdDigits = showKeyHints && letterHoldDigits(prefs)
    val showDigitHints = holdDigits && KeyboardPreferences.digitHints(prefs)
    val showSymbolHints = showKeyHints && KeyboardPreferences.symbolHints(prefs)
    val baseLetterSize = keyFontSize(27.5f, scale = 1f)
    val fontUnit = keyFontSize(26f, maximumManualScale = MAX_MANUAL_SYMBOL_SCALE) / 26f
    val hintUnit = keyFontSize(26f, maximumManualScale = 1f) / 26f
    keyTypeface = KeyboardTypography.typeface(context, shownTheme?.fontId)
    paint.typeface = keyTypeface
    paint.fontFeatureSettings = "'tnum', 'lnum'"
    val landscape = KeyboardGeometry.landscape(resources)
    val letterSize = if (KeyboardPreferences.height(prefs) != KeyboardHeight.DEFAULT && page == KeyboardPage.LETTERS && !numeric) {
        // Scale the text as it appears at 100%, after it has fitted the key width.
        val standardRow = KeyboardGeometry.rowHeight(d, resources)
        val standardLetterRow = KeyboardGeometry.typingRowHeight(standardRow, numberRow, resources)
        KeyboardTypography.letters(paint, keys, upper, baseLetterSize, d, landscape, standardLetterRow) * keyLabelScale
    } else {
        KeyboardTypography.letters(paint, keys, upper, baseLetterSize * keyLabelScale, d, landscape)
    }
    val digitRequested = keyFontSize(
        if (page == KeyboardPage.NUMBER_PAD && !numeric) 28f else 26f,
        maximumManualScale = MAX_MANUAL_SYMBOL_SCALE,
    )
    val digitSize = KeyboardTypography.digits(paint, keys, digitRequested, d)
    val preview = previewedLetter()
    val numberField = numericKeyboard == NumericKeyboard.NUMBER
    val pad = page == KeyboardPage.NUMBER_PAD && !numeric && !emoji
    val symbols = (page == KeyboardPage.SYMBOLS || page == KeyboardPage.MORE_SYMBOLS) && !numeric && !emoji
    val rail = operatorRail?.let { RectF(it).apply { inset(2.5f * d, 4 * d) } }
    // Every key stays drawn, in place and at its own size: cursor mode only lowers the ink.
    val cursorLayer = if (cursorFeedback) canvas.saveLayerAlpha(null, CURSOR_MODE_ALPHA) else -1
    if (rail != null) {
        paint.color = p.special
        canvas.drawRoundRect(rail, 6 * d, 6 * d, paint)
        val track = rail.height() - 14 * d
        val top = rail.top + 7 * d + (track / 3) * operatorScroll / 2
        paint.color = p.muted
        canvas.drawRect(rail.right - 3.5f * d, top, rail.right - 2.25f * d, top + track * 2 / 3, paint)
    }
    for (key in keys) {
        val bottom = key.rect.top >= letterBottom && !emoji && !numeric
        val bottomUtility = bottom && key.value in listOf(punctuation, ",", ".", "<", ">")
        val special = bottomUtility || (pad && key.value == "%") || (numberField && key.value == "-") || key.value in
            listOf("⇧", "⌫", "↵", "?123", "АБВ", "=\\<", "Пробел", "Недавние", "Категория")
        val pill = !numeric && (key.value in listOf("АБВ", "↵") || key.value == "?123" && bottom)
        val actionKey = key.value == "↵"
        val actionAccent = actionKey && down !== key
        val space = key.value == "Пробел"
        val symbolSpace = space && (pad || numberField)
        val r = RectF(key.rect).apply { inset(KeyboardGeometry.horizontalInset(d, resources, page == KeyboardPage.LETTERS && key.value.singleOrNull()?.isDigit() == true && key.rect.height() < rowHeight), KeyboardGeometry.verticalInset(d, resources)) }
        if (symbols && !bottom && numberRow) r.bottom = r.top + rowHeight
        if (pad && !bottom) r.bottom = key.rect.bottom - 1.5f * d
        if (key.operator && rail != null) {
            canvas.save()
            canvas.clipRect(rail)
        }
        val group = groupOf(key.value, languageValue)
        // Enter, Space and the pills keep a plate even when the keyboard-wide switch is off.
        val forcedPlate = pill || space || actionKey || ((pad || emoji) && special)
        if (!key.operator && (borders || forcedPlate || down === key)) {
            paint.color = when {
                down === key && !swiping -> p.pressed
                // Enter falls back to the accent colour, and an override still wins over it.
                actionAccent -> style.background(key.value, p.accent, group)
                special && (!space || symbolSpace) -> style.background(key.value, p.special, group)
                else -> style.background(key.value, p.key, group)
            }
            val radius = style.radius(key.value, if (pill || (!borders && space && !numeric)) rowHeight / 2 / d else keyRadius, group) * d
            canvas.drawRoundRect(r, radius, radius, paint)
        }
        val label = when {
            symbolSpace -> "␣"
            numberField && key.value == "-" -> "−"
            space -> if (russian) "Русский" else "English"
            key.value == "АБВ" && !russian -> "ABC"
            upper && !symbols && !pad && key.value.length == 1 -> key.value.uppercase()
            else -> key.value
        }
        val emojiComma = bottom && page == KeyboardPage.LETTERS && key.value == "," &&
            languageMode != LanguageKeyMode.EMOJI && KeyboardPreferences.holdEmoji(prefs)
        val icon = if (key.value == "↵") enterIcon else KeyboardIcons.resource(key.value, upper, capsLocked)
        if (icon != null) icons.draw(canvas, icon, r,
            style.content(key.value, if (actionAccent) p.onAccent else p.text, group), KeyboardIcons.KEY_SIZE * d)
        else {
            paint.color = when {
                key === preview -> Appearance.mix(style.content(key.value, p.text, group), p.pressed, .65f)
                space && !symbolSpace -> style.content(key.value, p.muted, group)
                else -> style.content(key.value, p.text, group)
            }
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = keyTypeface
            val x = r.centerX()
            val y = if (key.operator) key.labelY else r.centerY()
            if (key.value == "Цифры") {
                paint.typeface = keyTypeface
                paint.textSize = 12 * hintUnit
                canvas.drawText("1 2", x, y - .9f * d, paint)
                canvas.drawText("3 4", x, y + 12 * d, paint)
            } else {
                paint.textSize = when {
                    space && !symbolSpace -> 12.5f
                    key.operator || pad && key.value == "%" -> 18f
                    pad && label.singleOrNull()?.isDigit() == true -> 28f
                    label.length > 2 -> 17f
                    emoji -> 25f
                    else -> 26f
                } * fontUnit
                if (!emoji && !pad && !symbols && label.singleOrNull()?.isLetterOrDigit() == true) paint.textSize = letterSize
                paint.textSize = if (label.length == 1 && label[0] in '0'..'9') digitSize else KeyboardTypography.fit(paint, listOf(label), paint.textSize, r.width() - 4 * d, r.height() - 4 * d)
                val baseline = when {
                    emojiComma -> (r.centerY() + r.bottom) / 2f + KeyboardTypography.inkCenterOffset(paint, label)
                    bottomUtility && (label == "." || label == ",") -> y + KeyboardTypography.inkCenterOffset(paint, label)
                    else -> y + KeyboardTypography.baselineOffset(paint, label)
                }
                canvas.drawText(label, x, baseline, paint)
                if (emojiComma) {
                    val hint = RectF(r.left, r.top, r.right, r.centerY())
                    icons.draw(canvas, R.drawable.ic_keyboard_smiley, hint, p.text, minOf(11 * d, r.height() * .36f))
                }
            }
        }
        if (key.operator && rail != null) canvas.restore()
        val hint = if (showDigitHints || showSymbolHints) {
            KeyboardLetterAlternates.hint(key.value, russian, holdDigits, showDigitHints, showSymbolHints)
        } else null
        if (hint != null) {
            paint.textSize = minOf(10.7f * hintUnit, letterSize * .46f, r.height() * .25f)
            paint.color = Appearance.mix(p.text, p.muted, .65f)
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = keyHintTypeface
            val inset = minOf(7.5f * d, key.rect.width() * .22f)
            canvas.drawText(if (upper) hint.uppercase() else hint, key.rect.right - inset,
                r.top + minOf(3.6f * d, r.height() * .09f) - paint.ascent() * .78f, paint)
            paint.typeface = keyTypeface
        }
    }
    if (editing) drawEditBlocks(canvas, p, style)
    if (cursorLayer >= 0) canvas.restoreToCount(cursorLayer)
    if (overlayHost == null) {
        if (drawTrail(canvas)) postInvalidateOnAnimation()
        drawKeyPreview(canvas, 0f)
    }
}

/**
 * Outlines of the editable blocks: neighbouring keys of one group are merged into horizontal spans,
 * and spans of the same group that touch vertically become one block, so the letters read as a single shape.
 */
private fun KeyboardSurface.editBlocks(): List<Pair<KeyGroup, List<RectF>>> {
    val spans = ArrayList<Pair<KeyGroup, RectF>>()
    val languageValue = languageKeyValue
    val grouped = keys.filter { groupOf(it.value, languageValue) != null }
        .sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
    for (key in grouped) {
        val group = groupOf(key.value, languageValue) ?: continue
        val last = spans.lastOrNull()
        val joined = last != null && last.first == group &&
            kotlin.math.abs(last.second.top - key.rect.top) < .5f &&
            kotlin.math.abs(last.second.right - key.rect.left) < .5f
        if (joined && last != null) last.second.union(key.rect) else spans += group to RectF(key.rect)
    }
    val stacks = LinkedHashMap<KeyGroup, MutableList<MutableList<RectF>>>()
    for ((group, rect) in spans) {
        val known = stacks.getOrPut(group) { ArrayList() }
        val stack = known.firstOrNull { rows ->
            val above = rows.last()
            kotlin.math.abs(above.bottom - rect.top) < .5f && rect.left < above.right && rect.right > above.left
        }
        if (stack != null) stack += rect else known += mutableListOf(rect)
    }
    return stacks.flatMap { (group, rows) -> rows.map { group to it } }
}

/**
 * A single closed outline around a stack of horizontally centred spans, drawn [inset] inside the key
 * edges so neighbouring blocks never share one line and nothing is cut at the keyboard border.
 */
private fun blockPath(rows: List<RectF>, inset: Float): Path {
    val path = Path()
    if (rows.isEmpty()) return path
    fun left(row: RectF) = row.left + inset
    fun right(row: RectF) = row.right - inset
    val top = rows.first().top + inset
    val bottom = rows.last().bottom - inset
    path.moveTo(left(rows.first()), top)
    path.lineTo(right(rows.first()), top)
    for (i in rows.indices) {
        val row = rows[i]
        path.lineTo(right(row), if (i == rows.lastIndex) bottom else row.bottom)
        val next = rows.getOrNull(i + 1)
        if (next != null && next.right != row.right) path.lineTo(right(next), row.bottom)
    }
    path.lineTo(left(rows.last()), bottom)
    for (i in rows.indices.reversed()) {
        val row = rows[i]
        path.lineTo(left(row), if (i == 0) top else row.top)
        val previous = rows.getOrNull(i - 1)
        if (previous != null && previous.left != row.left) path.lineTo(left(previous), row.top)
    }
    path.close()
    return path
}

/** Dashed outlines mark the editable blocks; the picked group (or one key) turns solid. */
private fun KeyboardSurface.drawEditBlocks(canvas: Canvas, p: Palette, style: ThemeOverrides) {
    val dashed = DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f)
    // The same corner as the blocks themselves, a touch tighter, on a light or a dark keyboard alike.
    val corners = CornerPathEffect(4 * d)
    val ink = if (Color.luminance(p.background) < .5f) Color.WHITE else Color.BLACK
    fun stroke(picked: Boolean) {
        paint.apply {
            this.style = Paint.Style.STROKE
            strokeWidth = (if (picked) 2f else 1.1f) * d
            pathEffect = if (picked) corners else ComposePathEffect(dashed, corners)
            strokeJoin = Paint.Join.ROUND
            color = ink
            // The idle grid only hints at the blocks; the picked one is the one that stands out.
            alpha = if (picked) 255 else 88
        }
    }
    val inset = 2.5f * d
    val blocks = editBlocks()
    for ((group, rows) in blocks) {
        stroke(group in editGroups)
        canvas.drawPath(blockPath(rows, inset), paint)
    }
    // A key outside the blocks is picked on its own, since it belongs to no block.
    if (editKey != null) {
        stroke(picked = true)
        for (key in keys) if (key.value == editKey) {
            canvas.drawRoundRect(RectF(key.rect).apply { inset(2 * d, 2 * d) }, 7 * d, 7 * d, paint)
        }
    }
    paint.style = Paint.Style.FILL
    paint.pathEffect = null
    paint.alpha = 255
}

internal fun KeyboardSurface.keyFontSize(
    size: Float, scale: Float = keyLabelScale, maximumManualScale: Float = Float.POSITIVE_INFINITY,
) = fontSize.pixels(
    size, d, Appearance.prefs(context).getInt(KeyboardPreferences.FONT, 0), maximumManualScale,
) * scale

private fun KeyboardSurface.previewedLetter(): KeyArea? =
    down?.takeIf { wordSwipeLayout && !privateField && !swiping && !held && isLetter(it) &&
        KeyboardPreferences.symbolHoldMs(Appearance.prefs(context)) > 0 }

internal data class ReleasedLetterPreview(val key: KeyArea, val label: String, val until: Long)

// Two frames: enough to see the popped key on a very short tap, short enough that the preview
// never trails the finger and the typing feel stays crisp.
private const val PREVIEW_AFTER_RELEASE_MS = 40L

internal fun KeyboardSurface.keepShortTapPreview() {
    val key = previewedLetter() ?: return
    val until = SystemClock.uptimeMillis() + PREVIEW_AFTER_RELEASE_MS
    releasedPreview = ReleasedLetterPreview(key, if (upper) key.value.uppercase() else key.value, until)
    (overlayHost ?: this).postInvalidateDelayed(PREVIEW_AFTER_RELEASE_MS)
}

internal fun KeyboardSurface.drawKeyPreview(canvas: Canvas, topLimit: Float) {
    val released = releasedPreview?.takeIf { down == null && SystemClock.uptimeMillis() < it.until }
    val key = released?.key ?: previewedLetter() ?: return
    val radius = min(29 * resources.displayMetrics.density, width / 2f)
    val x = key.rect.centerX().coerceIn(radius, width - radius)
    val y = max(topLimit + radius, key.rect.top - radius - 2 * d)
    val palette = Appearance.palette(context)
    paint.color = palette.key
    canvas.drawCircle(x, y, radius, paint)
    paint.color = palette.text
    paint.textAlign = Paint.Align.CENTER
    paint.typeface = keyTypeface
    paint.textSize = keyFontSize(32f).coerceAtMost(radius * 1.55f)
    val label = released?.label ?: (if (upper) key.value.uppercase() else key.value)
    canvas.drawText(label, x, y + KeyboardTypography.baselineOffset(paint, label), paint)
    if (symbolVariants(key) != null) {
        paint.color = palette.muted
        for (offset in -1..1) canvas.drawCircle(x + offset * 3.4f * d, y + radius * .79f, d, paint)
    }
}

internal fun KeyboardSurface.drawTrail(canvas: Canvas): Boolean {
    if (!visualTrail.hasStroke || (!swiping && trace.isNotEmpty())) return false
    val p = Appearance.palette(context)
    val trailStyle = TrailStyle.from(Appearance.prefs(context).getString(TrailStyle.PREF, null))
    val trailColor = if (trailStyle != TrailStyle.SOFT) p.accent
        else Appearance.mix(p.accent, p.text, if (Color.luminance(p.background) < .5f) .55f else .43f)
    val saved = canvas.save(); canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
    return try { visualTrail.draw(canvas, trailColor, d, trailStyle) } finally { canvas.restoreToCount(saved) }
}
