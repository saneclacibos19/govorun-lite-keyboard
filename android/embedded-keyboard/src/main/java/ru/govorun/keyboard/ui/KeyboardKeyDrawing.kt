// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.animation.ValueAnimator
import android.graphics.*
import android.os.*
import android.view.*
import android.view.accessibility.*
import kotlin.math.*
import ru.govorun.keyboard.*
import ru.govorun.keyboard.R

private const val MAX_MANUAL_SYMBOL_SCALE = 1.15f
private const val KEY_SHADOW_COLOR = 0x48000000

private val SPECIAL_KEYS = setOf(
    "⇧", "⌫", "↵", "?123", "АБВ", "=\\<", "Пробел", "Недавние", "Категория",
    TABLET_TAB, TABLET_CAPS_LOCK, TABLET_CURSOR_LEFT, TABLET_CURSOR_RIGHT,
)

/** Cursor mode dims the keys instead of hiding them: the layout stays readable while the finger moves the caret. */
private const val CURSOR_MODE_ALPHA = 128

internal fun KeyboardSurface.drawKeyboardKeys(canvas: Canvas) {
    if (emoji) {
        val palette = Appearance.palette(context)
        emojiPanel.draw(canvas, palette, down, emojiSearchOffset, emojiDrag)
        drawEmojiDrag(canvas, palette)
        if (!emojiSearching) return
    }
    val page = visiblePage
    val upper = visibleUpper
    val russian = visibleRussian
    val keys = if (emojiSearching) keys.subList(emojiPanel.keyCount, keys.size) else keys
    val resolved = if (themePreview == null) Appearance.resolveTheme(context) else null
    val p = themePreview?.first ?: resolved!!.palette
    // A preview of a built-in theme shows the palette alone, never the overrides of the active theme.
    val style = themeStyle ?: Appearance.themeStyle(context)?.takeIf { themePreview == null } ?: ThemeOverrides.EMPTY
    val solid = !emojiSearching && themePreview == null && resolved?.gradient == null
    if (solid) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint.apply { color = p.background })
    }
    val prefs = Appearance.prefs(context)
    val borders = themePreview?.second ?: prefs.getBoolean("borders", true)
    // One radius for the whole keyboard; a block of an older theme may still carry its own.
    val keyRadius = themePreviewRadius ?: prefs.getFloat("radius", KeyboardThemeStore.DEFAULT_RADIUS_DP)
    val languageValue = languageKeyValue
    val languageMode = Appearance.languageKeyMode(context)
    val showSpecialKeyFills = borders || p.coloredContrast || p.background != Color.BLACK
    val trackpad = cursorFeedback
    val keyDepth = borders && prefs.getBoolean(KeyboardPreferences.KEY_DEPTH, false)
    val showKeyHints = !numeric && KeyboardPreferences.symbolHoldMs(prefs) > 0
    val holdDigits = showKeyHints && page == KeyboardPage.LETTERS && letterHoldDigits(prefs)
    val showDigitHints = holdDigits && KeyboardPreferences.digitHints(prefs)
    val showSymbolHints = showKeyHints && KeyboardPreferences.symbolHints(prefs)
    val baseLetterSize = keyFontSize(24f, scale = 1f)
    val keyInk = Appearance.mix(p.text, p.key, .05f)
    val fontUnit = keyFontSize(26f, maximumManualScale = MAX_MANUAL_SYMBOL_SCALE) / 26f
    val hintUnit = keyFontSize(26f, maximumManualScale = 1f) / 26f
    keyTypeface = KeyboardTypography.typeface(context, shownTheme?.fontId)
    paint.typeface = keyTypeface
    paint.fontFeatureSettings = "'tnum', 'lnum'"
    val compactRows = KeyboardGeometry.compactRows(resources)
    val referenceHeight = if (page == KeyboardPage.LETTERS && !numeric &&
        KeyboardPreferences.height(prefs, KeyboardGeometry.landscape(resources)) != KeyboardHeight.DEFAULT
    ) baseGrid.letterPitch else null
    val digitRequested = keyFontSize(
        if (page == KeyboardPage.NUMBER_PAD && !numeric) 28f else 26f,
        maximumManualScale = MAX_MANUAL_SYMBOL_SCALE,
    )
    val cornerRadius = KeyboardGeometry.keyCornerRadius(resources)
    val tabletRows = !floatingKeys && KeyboardGeometry.tabletRows(resources)
    val tabletLetters = !floatingKeys && splitWing == 0f && page == KeyboardPage.LETTERS && KeyboardGeometry.tabletLetterLayout(resources)
    val preview = previewedLetter()
    val numberField = numericKeyboard == NumericKeyboard.NUMBER
    val pad = page == KeyboardPage.NUMBER_PAD && !numeric
    val symbols = (page == KeyboardPage.SYMBOLS || page == KeyboardPage.MORE_SYMBOLS) && !numeric
    val hintInk = Rect()
    val cacheLetters = canvas.isHardwareAccelerated && !emoji && page == KeyboardPage.LETTERS &&
        !numeric && !compact && !trackpad && themePreview == null && keys.isNotEmpty()
    fun fitLabels(): LetterKeyLayer.Sizes {
        // At non-default heights, first fit to the original grid, then scale the result.
        val letter = if (referenceHeight != null) {
            KeyboardTypography.letters(paint, keys, upper, baseLetterSize, d, compactRows, referenceHeight) * keyLabelScale
        } else {
            KeyboardTypography.letters(paint, keys, upper, baseLetterSize * keyLabelScale, d, compactRows)
        }
        return LetterKeyLayer.Sizes(letter, KeyboardTypography.digits(paint, keys, digitRequested, d))
    }
    val (letterSize, digitSize) = if (cacheLetters) {
        letterLayer.measure(LetterKeyLayer.FontSpec(keyTypeface, upper, d, compactRows,
            referenceHeight, keyLabelScale, baseLetterSize, digitRequested), ::fitLabels)
    } else fitLabels()
    // Group key backgrounds so the renderer can batch them instead of switching
    // between rounded rectangles and glyphs on every key. Faces never overlap.
    val r = RectF()
    val keyInset = KeyboardGeometry.horizontalInset(d, resources, false)
    val digitInset = KeyboardGeometry.horizontalInset(d, resources, true)
    fun placeFace(key: KeyArea) {
        val digit = !numeric && !pad && extraHeight > 0f && key.rect.top < firstRowInset + extraHeight / 2f &&
            key.value.digitLabel() != null
        r.set(key.rect)
        if (centeredBottomGap > 0 && key.rect.top >= letterBottom) {
            r.inset(centeredBottomGap * .5f, (r.height() - bottomFaceHeight) * .5f)
        } else {
            r.inset(if (digit) digitInset else keyInset, keyFaceInset(key))
        }
    }
    fun bottomUtility(key: KeyArea) = !numeric && key.rect.top >= letterBottom &&
        when (key.value) { punctuation, ",", ".", "<", ">" -> true; else -> false }
    fun paintKeys(canvas: Canvas, pressed: KeyArea?, single: Boolean) {
        fun accented(key: KeyArea) = showSpecialKeyFills && pressed !== key &&
            (key.value == "↵" && p.accentEnter || key.value == TABLET_CAPS_LOCK && capsLocked)

        for (key in keys) {
            if (single && key !== pressed) continue
            val special = if (pad) key.value != "," && key.value != "." && !KeyboardTextContext.isSingleDigit(key.value)
                else bottomUtility(key) || (numberField && key.value == "-") ||
                    key.value in SPECIAL_KEYS
            val actionKey = key.value == "↵"
            val activeCaps = key.value == TABLET_CAPS_LOCK && capsLocked
            val pill = !numeric && (key.value == "АБВ" || actionKey || key.value == "?123" && key.rect.top >= letterBottom)
            val space = key.value == "Пробел"
            val symbolSpace = space && (pad || numberField)
            val specialFill = showSpecialKeyFills && (pill || space || actionKey || activeCaps || pad && special)
            if (trackpad || borders || pressed === key || specialFill) {
                placeFace(key)
                val group = groupOf(key.value, languageValue)
                val fullRadius = minOf(r.width(), r.height()).coerceAtLeast(0f) / 2f
                val capsule = !pad && (pill && (actionKey || !tabletRows) || !borders && space && !numeric)
                val defaultRadiusDp = if (capsule) fullRadius / d else minOf(cornerRadius, fullRadius) / d
                val radius = style.radius(key.value, defaultRadiusDp, group) * d
                if (!trackpad && keyDepth && (pressed !== key || swiping)) {
                    val offset = minOf(1.5f * d, key.rect.bottom - r.bottom)
                    if (offset > 0f) {
                        paint.color = KEY_SHADOW_COLOR
                        canvas.drawRoundRect(r.left, r.top + offset, r.right, r.bottom + offset, radius, radius, paint)
                    }
                }
                val base = when {
                    trackpad -> p.key
                    accented(key) -> p.accent
                    special && (!space || symbolSpace) -> p.special
                    else -> p.key
                }
                val fill = if (pressed === key && !swiping && !trackpad) {
                    val amount = if (key === preview && borders && ValueAnimator.areAnimatorsEnabled()) {
                        keyPressAmount(drawingTime - typingDownTime)
                    } else 1f
                    val idle = style.background(key.value, base, group)
                    val down = style.background(key.value, p.pressed, group)
                    if (amount < 1f && idle != down) {
                        postInvalidateOnAnimation()
                        androidx.core.graphics.ColorUtils.blendARGB(idle, down, amount)
                    } else down
                } else style.background(key.value, base, group)
                paint.color = fill
                canvas.drawRoundRect(r, radius, radius, paint)
            }
        }
        if (!trackpad) for (key in keys) {
            if (single && key !== pressed) continue
            val bottom = key.rect.top >= letterBottom && !numeric
            val space = key.value == "Пробел"
            val symbolSpace = space && (pad || numberField)
            placeFace(key)
            val label = when {
                symbolSpace -> "␣"
                (numberField || pad) && key.value == "-" -> "−"
                pad && key.value == "!?#" -> "#1?"
                space -> if (showSpecialKeyFills) "" else "␣"
                key.value.startsWith(LITERAL_KEY) -> key.value.substring(1)
                key.value == TABLET_TAB -> "⇥"
                key.value == TABLET_CURSOR_LEFT -> "←"
                key.value == TABLET_CURSOR_RIGHT -> "→"
                key.value == "АБВ" && !russian -> "ABC"
                upper && !symbols && !pad && key.value.length == 1 -> key.value.uppercase()
                else -> key.value
            }
            val emojiComma = (bottom || tabletLetters) && page == KeyboardPage.LETTERS && key.value == "," && !emojiKey && !emojiSearching
            val icon = when {
                key.value != "↵" -> KeyboardIcons.resource(key.value, upper, capsLocked && !tabletLetters)
                emojiSearching -> R.drawable.ic_search
                else -> enterIcon
            }
            val group = groupOf(key.value, languageValue)
            if (icon != null) icons.draw(canvas, icon, r,
                style.content(key.value, if (accented(key)) p.onAccent else p.text, group), KeyboardIcons.KEY_SIZE * d)
            else if (label.isNotEmpty()) {
                paint.color = style.content(key.value, if (space && !symbolSpace) p.muted else keyInk, group)
                paint.textAlign = Paint.Align.CENTER
                paint.typeface = keyTypeface
                val x = r.centerX()
                val y = r.centerY()
                if (key.value == "Цифры") {
                    paint.typeface = keyTypeface
                    paint.textSize = 12 * hintUnit
                    canvas.drawText("1 2", x, y - .9f * d, paint)
                    canvas.drawText("3 4", x, y + 12 * d, paint)
                } else {
                    paint.textSize = when {
                        space && !symbolSpace -> 12.5f
                        pad && (label == "АБВ" || label == "ABC" || label == "#1?") -> 16f
                        pad && label.singleOrNull()?.isDigit() != true -> 23f
                        pad && label.singleOrNull()?.isDigit() == true -> 28f
                        label.length > 2 -> 17f
                        else -> 26f
                    } * fontUnit
                    if (!pad && !symbols && label.singleOrNull()?.isLetterOrDigit() == true) paint.textSize = letterSize
                    paint.textSize = if (label.length == 1 && label[0] in '0'..'9') digitSize else KeyboardTypography.fit(paint, listOf(label), paint.textSize, r.width() - 4 * d, r.height() - 4 * d)
                    val baseline = when {
                        (bottomUtility(key) || tabletLetters) && (label == "." || label == ",") ->
                            r.top + r.height() * (2f / 3f) + KeyboardTypography.inkCenterOffset(paint, ".")
                        else -> y + KeyboardTypography.baselineOffset(paint, label)
                    }
                    canvas.drawText(label, x, baseline, paint)
                    if (emojiComma) {
                        val hint = RectF(r.left, r.top, r.right, r.centerY())
                        icons.draw(canvas, R.drawable.ic_keyboard_smiley, hint, p.text, minOf(11 * d, r.height() * .36f))
                    }
                }
            }
            val hint = when {
                symbols && showSymbolHints && !KeyboardTextContext.isSingleDigit(key.value) ->
                    KeyboardSymbolAlternates.find(page, russian, key.value)?.default
                page == KeyboardPage.LETTERS && (holdDigits || showSymbolHints) ->
                    KeyboardLetterAlternates.hint(key.value, russian, holdDigits, showDigitHints, showSymbolHints)
                else -> null
            }
            if (hint != null) {
                val hintLabel = if (upper && !symbols) hint.uppercase() else hint
                paint.textSize = minOf(10.7f * hintUnit, letterSize * .46f, r.height() * .25f)
                paint.color = Appearance.mix(p.text, p.muted, .65f)
                paint.textAlign = Paint.Align.LEFT
                paint.getTextBounds(hintLabel, 0, hintLabel.length, hintInk)
                val inset = minOf(3.5f * d, r.width() * .12f)
                canvas.drawText(hintLabel, r.right - inset - hintInk.right,
                    r.top + minOf(3.6f * d, r.height() * .09f) - paint.ascent() * .78f, paint)
            }
        }
    }

    if (cacheLetters) {
        val style = LetterKeyLayer.Style(width, height, p, keyTypeface, upper, capsLocked, russian,
            borders, keyDepth, holdDigits, showSymbolHints, emojiKey, enterIcon,
            punctuation, letterSize, digitSize, fontUnit, hintUnit, cornerRadius, keyInset, digitInset)
        letterLayer.draw(canvas, style, if (swiping) null else preview ?: down,
            p.background.takeIf { solid && Color.alpha(it) == 255 }, ::paintKeys)
    } else {
        paintKeys(canvas, preview ?: down, false)
    }
    if (editing) drawEditBlocks(canvas, p, style)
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
    (adjacentTap ?: down)?.takeIf { wordSwipeLayout && !privateField && !swiping && !held && isLetter(it) }

internal data class ReleasedLetterPreview(val key: KeyArea, val label: String, val until: Long, val fade: Boolean)

internal const val PREVIEW_AFTER_RELEASE_MS = 75L

// Show feedback in the first frame; settle the remaining contrast during the tap.
internal fun keyPressAmount(ageMs: Long): Float {
    val remaining = 1f - ageMs.coerceIn(0L, 48L) / 48f
    return 1f - .35f * remaining * remaining
}

internal fun previewOpacity(remainingMs: Long): Float {
    val progress = 1f - remainingMs.coerceIn(0L, PREVIEW_AFTER_RELEASE_MS).toFloat() / PREVIEW_AFTER_RELEASE_MS
    return 1f - progress * progress
}

internal fun KeyboardSurface.keepShortTapPreview() {
    val key = previewedLetter() ?: return
    if (!KeyboardPreferences.keyPressPreviewEnabled(Appearance.prefs(context))) return
    val until = SystemClock.uptimeMillis() + PREVIEW_AFTER_RELEASE_MS
    val fade = ValueAnimator.areAnimatorsEnabled()
    releasedPreview = ReleasedLetterPreview(key, if (upper) key.value.uppercase() else key.value, until, fade)
    if (!fade) (overlayHost ?: this).postInvalidateDelayed(PREVIEW_AFTER_RELEASE_MS)
}

internal fun KeyboardSurface.drawKeyPreview(canvas: Canvas, topLimit: Float, suggestionBounds: Rect? = null,
                                             style: KeyboardOverlayStyle? = null) {
    if (cursorFeedback) return
    // Both layers sample the same frame clock, even when dispatchDraw is late.
    val frame = drawingTime.takeIf { it > 0L } ?: SystemClock.uptimeMillis()
    val released = releasedPreview?.takeIf { down == null && frame < it.until }
    if (released == null) releasedPreview = null
    val key = released?.key ?: previewedLetter() ?: return
    if (!KeyboardPreferences.keyPressPreviewEnabled(Appearance.prefs(context))) return
    val radius = min(29 * resources.displayMetrics.density, width / 2f)
    val x = key.rect.centerX().coerceIn(radius, width - radius)
    val y = max(topLimit + radius, key.rect.top - radius - 2 * d)
    if (released != null && suggestionBounds != null && !suggestionBounds.isEmpty) {
        val dx = maxOf(suggestionBounds.left - x, 0f, x - suggestionBounds.right)
        val dy = maxOf(suggestionBounds.top - y, 0f, y - suggestionBounds.bottom)
        if (dx * dx + dy * dy < radius * radius) {
            // Once covered, this preview must not flash back if the strip changes again.
            releasedPreview = null
            return
        }
    }
    // Fade only a visible, released bubble within its existing lifetime. A new
    // press, a swipe or overlap with the suggestion strip stops the transition.
    val opacity = if (released?.fade == true) {
        (overlayHost ?: this).postInvalidateOnAnimation()
        previewOpacity(released.until - frame)
    } else 1f
    fun ink(color: Int) {
        paint.color = color
        if (opacity < 1f) paint.alpha = (Color.alpha(color) * opacity).roundToInt()
    }
    val overlay = style ?: KeyboardOverlayStyle.resolve(context)
    val palette = overlay.palette
    val diameter = (radius * 2).roundToInt()
    previewBackground.draw(canvas, overlay, d, diameter, diameter, x - radius, y - radius, opacity = opacity)
    ink(overlay.text)
    paint.textAlign = Paint.Align.CENTER
    paint.typeface = keyTypeface
    paint.textSize = keyFontSize(32f).coerceAtMost(radius * 1.55f)
    val label = released?.label ?: (if (upper) key.value.uppercase() else key.value)
    canvas.drawText(label, x, y + KeyboardTypography.baselineOffset(paint, label), paint)
    if (symbolVariants(key) != null) {
        ink(overlay.supportingText)
        for (offset in -1..1) canvas.drawCircle(x + offset * 3.4f * d, y + radius * .79f, d, paint)
    }
}

internal fun KeyboardSurface.drawTrail(canvas: Canvas, topLimit: Float = 0f): Boolean {
    if (cursorFeedback || !visualTrail.hasStroke || (!swiping && trace.isNotEmpty())) return false
    if (!SwipeTrailSetting.enabled(Appearance.prefs(context).getString(SwipeTrailSetting.PREF, null))) return false
    val p = Appearance.palette(context)
    val trailColor = Appearance.mix(p.accent, p.text, if (Color.luminance(p.background) < .5f) .55f else .43f)
    val saved = canvas.save(); canvas.clipRect(0f, topLimit, width.toFloat(), height.toFloat())
    return try { visualTrail.draw(canvas, trailColor, d) } finally { canvas.restoreToCount(saved) }
}
