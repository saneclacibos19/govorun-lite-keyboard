// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard

import android.content.Context
import android.graphics.*
import android.os.*
import android.view.*
import android.view.accessibility.*
import com.product.ui.ProductTokens
import kotlin.math.*
import ru.govorun.keyboard.editor.SpaceCursorGesture
import ru.govorun.keyboard.editor.compactEditorAction
import ru.govorun.keyboard.editor.hitKey
import ru.govorun.keyboard.editor.holdSpaceLanguage
import ru.govorun.keyboard.suggestions.TypedLexicon
import ru.govorun.keyboard.editor.AdaptiveDeleteSpeed
import ru.govorun.keyboard.ui.*
import ru.govorun.swipecore.GestureInput

data class KeyArea(val value: String, val rect: RectF, val operator: Boolean = false, val labelY: Float = rect.centerY())

enum class KeyboardPage { LETTERS, SYMBOLS, MORE_SYMBOLS, NUMBER_PAD }

internal enum class NumericKeyboard { NUMBER, PHONE_OR_DATETIME }

private const val EDIT_HOLD_MS = 450L

/** Glide after a scroll of the emoji grid: a few decaying frames once the finger lifts. */
private const val MIN_EMOJI_FLING = 0.05f
private const val EMOJI_FLING_DECAY = 0.93f
private const val EMOJI_FLING_FRAME_MS = 16f

/** How close to either edge the finger must rest before words start selecting themselves. */
internal const val DELETE_AUTO_EDGE = 0.22f
/** A third shorter than the delete cadence's own start: the selection begins while the finger still expects it. */
internal const val DELETE_AUTO_START_MS = 265L
private const val DELETE_AUTO_STEP_MS = 220L
internal const val DELETE_AUTO_MAX_WORDS = 200
/** Nothing below this is useful: only redraws. */
private const val DELETE_AUTO_MIN_STEP_MS = 10L
/** The slow end must still answer: a word waits at most this long. */
private const val DELETE_AUTO_MAX_STEP_MS = 1200L
/** The slowest zone steps one character at a time, deliberately unhurried. */
private const val LETTER_DELETE_STEP_MS = 150L


/** The very same key rectangles drive drawing, hit testing and model coordinates. */
class KeyboardSurface(context: Context, val action: (String) -> Unit,
    val swipe: (List<TracePoint>) -> Unit,
    val cursor: (Int) -> Unit, val previewDelete: (Float, Long, Boolean, Int, Boolean) -> Unit = { _, _, _, _, _ -> },
    val finishDelete: (Boolean) -> Unit = {},
    val finishCursor: (Boolean) -> Boolean = { true },
    startDeleteRepeat: () -> HeldDeleteAction?,
    private val onShiftHold: () -> Boolean = { false },
    private val canClearAll: () -> Boolean = { true },
    internal val preferredBoundaryKey: (Char) -> Char? = { null },
    internal val englishSpaceBias: (Char) -> Float = { 0f },
    internal val suppressGlobe: (Long) -> Boolean = { false },
    internal val lastLetterTapTime: () -> Long? = { null }) : View(context) {
    internal var themePreview: Pair<Palette, Boolean>? = null
    /** Radius in dp the preview draws with; null reads the appearance setting. */
    internal var themePreviewRadius: Float? = null
    /** Group and per-key overrides of the theme on screen; null draws the palette alone. */
    internal var themeStyle: ThemeOverrides? = null
    /** The theme the preview shows; null while the keyboard draws the active one. */
    internal var themeUser: UserTheme? = null
    /** The theme in force here: the previewed one inside a preview, the active one on the keyboard. */
    internal val shownTheme: UserTheme?
        get() = if (themePreview != null) themeUser else Appearance.userTheme(context)
    /** The value the language key draws; the setting may spell it, type a symbol or hide the key. */
    internal val languageKeyValue: String?
        get() = Appearance.languageKeyLabel(context)
    /** The block a key belongs to: the language key is matched by the value it draws, not only by name. */
    internal fun groupOf(value: String, languageValue: String? = languageKeyValue): KeyGroup? =
        if (languageValue != null && value == languageValue) KeyGroup.LANGUAGE else ThemeOverrides.keyGroup(value)
    /** The theme window turns this on: a long press marks editable blocks, a tap picks one. */
    internal var editingEnabled = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                stopEditHold()
                val hadSelection = editGroups.isNotEmpty() || editKey != null
                editing = false
                editGroups = emptySet()
                editKey = null
                if (hadSelection) onEditTarget?.invoke(emptySet(), null)
                invalidate()
            }
        }
    internal var editing = false
        private set
    /** Every block the user picked; one tap adds a block, so several blocks (up to all) can share one edit. */
    internal var editGroups: Set<KeyGroup> = emptySet()
    /** A key that belongs to no block; blocks themselves are always edited whole. */
    internal var editKey: String? = null
    internal var onEditTarget: ((Set<KeyGroup>, String?) -> Unit)? = null
    private var editHold: Runnable? = null
    private var editHeld = false

    internal fun setThemePreview(palette: Palette, contours: Boolean, radius: Float? = null, theme: UserTheme? = null) {
        if (themePreview?.first == palette && themePreview?.second == contours &&
            themePreviewRadius == radius && themeUser == theme) return
        // Another theme in the same preview view drops the blocks picked in the previous one.
        val switchedTheme = themeUser?.id != theme?.id || (themeUser == null) != (theme == null)
        themePreview = palette to contours
        themePreviewRadius = radius
        themeUser = theme
        themeStyle = theme?.overrides
        if (switchedTheme) {
            stopEditHold()
            val hadSelection = editGroups.isNotEmpty() || editKey != null
            editGroups = emptySet()
            editKey = null
            editing = false
            if (hadSelection) onEditTarget?.invoke(emptySet(), null)
        }
        invalidate()
    }

    private fun stopEditHold() {
        editHold?.let(handler::removeCallbacks)
        editHold = null
        editHeld = false
    }

    var russian = true
    internal val swipeAlphabet get() = if (russian) GestureInput.ALPHABET else GestureInput.ENGLISH_ALPHABET
    var upper = false
    internal var capsLocked = false

    internal fun updateCase(upper: Boolean, capsLocked: Boolean) {
        if (this.upper == upper && this.capsLocked == capsLocked) return
        this.upper = upper
        this.capsLocked = capsLocked
        keyAccessibility.invalidateRoot()
        invalidate()
    }
    internal var hasTypedSymbol = false
    internal val isSymbolPage get() = page == KeyboardPage.SYMBOLS || page == KeyboardPage.MORE_SYMBOLS
    var page = KeyboardPage.LETTERS
        set(value) {
            if (field != value) operatorScroll = 0f
            field = value
            if (!isSymbolPage) hasTypedSymbol = false
        }
    internal var numericKeyboard: NumericKeyboard? = null
    internal val numeric get() = numericKeyboard != null
    var compact = false
    var privateField = false
    var emoji = false
        set(value) { if (value && !field) emojiPanel.open(); field = value }
    var punctuation = ","
    internal var enterAction = compactEditorAction(null)
    val enterIcon get() = enterAction.icon
    internal val emojiPanel by lazy { KeyboardEmojiPanel(context) }
    var emojiHistoryAllowed = true
    val keys = ArrayList<KeyArea>()
    internal val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal var keyTypeface = KeyboardTypography.typeface(context)
    internal val fontSize = KeyboardFontSize(context)
    internal val icons = KeyboardIcons(context)
    internal val handler = Handler(Looper.getMainLooper())
    internal val symbolPopup = KeyboardSymbolPopup(this) { value -> try { activate(value) } finally { cancelTouch() } }
    internal val trace = ArrayList<TracePoint>()
    internal var down: KeyArea? = null
    internal var releasedPreview: ReleasedLetterPreview? = null
    internal var downX = 0f; internal var downY = 0f
    internal var swiping = false; internal var movedSpace = false; internal var held = false
    internal var letterTop = 0f; internal var letterBottom = 0f
    internal var d = resources.displayMetrics.density
    internal var operatorRail: RectF? = null
    internal val operators = listOf("+", "-", "*", "/", "(", ")")
    internal var operatorScroll = 0f
    internal var operatorDownScroll = 0f
    internal val visualTrail=SwipeTrail()
    internal var overlayHost: View? = null
    internal val expireTrail = Runnable {
        visualTrail.clear()
        (overlayHost ?: this).invalidate()
    }
    internal var spaceAbandoned=false
    internal var spaceCursorBlocked = false
    internal val cursorFeedback get() = movedSpace && !spaceCursorBlocked
    internal var pendingDelete = false
    /** When the finger has held the delete key long enough for a selection stroke. */
    internal var deleteHoldAt = 0L
    /** The gesture setting read once when the stroke starts, or null before it does. */
    internal var deleteAccelerated: Boolean? = null
    internal var draggingDelete = false
    internal var wordsToDelete = 0f
    /** Words the hold at the edge added (or removed) on top of the distance the finger covers. */
    internal var autoExtra = 0f
    /** +1 while the hold grows the selection at the left edge, -1 while it walks back at the right one. */
    internal var autoDirection = 1
    internal var distanceWords = 0f
    internal var autoScheduled = false
    /** The stroke was dropped: nothing is deleted when the finger lifts. */
    internal var deleteAbandoned = false
    /** The finger resting on Space long enough to drop the selection. */
    internal var selectionCancelHold: Runnable? = null
    /** True while the finger rests on Space and the cancel countdown runs. */
    internal var cancelArmed = false
    /** When the edge repeat started its ramp; 0 while no repeat is running. */
    internal var autoRampStart = 0L
    /** When the next repeat tick is due; 0 while none is scheduled. */
    internal var autoDueAt = 0L
    /** How much of the ramp a rest applies: 1 at the far edge, less towards the middle. */
    internal var autoRate = 1f
    /** The slowest zone right after the dead zone grows by single characters, not words. */
    internal var autoLetterMode = false
    /** True once that character step actually selected something, so a lift commits it. */
    internal var letterDeleteActive = false
    internal var autoAnchorX = 0f
    internal var autoAnchorY = 0f
    /** Holding the finger at the left edge keeps selecting words one by one. */
    internal val deleteAutoRepeat = object : Runnable {
        override fun run() {
            if (!draggingDelete) {
                autoScheduled = false
                return
            }
            val wait: Long
            if (autoLetterMode) {
                // The slowest block moves the edge one character at a time.
                previewDelete(0f, LETTER_DELETE_STEP_MS, true, autoDirection, false)
                letterDeleteActive = true
                wait = LETTER_DELETE_STEP_MS
            } else {
                val words = (distanceWords + autoExtra + autoDirection)
                    .coerceIn(0f, DELETE_AUTO_MAX_WORDS.toFloat())
                if (words != wordsToDelete) {
                    autoExtra = words - distanceWords
                    wordsToDelete = words
                    previewDelete(words, autoDeleteStep(), true, 0, false)
                }
                wait = autoDeleteStep()
            }
            autoDueAt = SystemClock.uptimeMillis() + wait
            handler.postDelayed(this, wait)
        }
    }
    internal fun autoDeleteStep(): Long {
        val elapsed = (SystemClock.uptimeMillis() - autoRampStart).coerceAtLeast(0L)
        return (AdaptiveDeleteSpeed.stepMs(elapsed) / autoRate).toLong()
            .coerceIn(DELETE_AUTO_MIN_STEP_MS, DELETE_AUTO_MAX_STEP_MS)
    }
    internal var edgeStart = false
    internal val wordSwipeLayout: Boolean
        get() = page == KeyboardPage.LETTERS && !emoji && !numeric && !compact
    internal var practiceWordSwipes = false
    internal val acceptsWordSwipes: Boolean
        get() = wordSwipeLayout && !privateField && (practiceWordSwipes || Appearance.prefs(context).getBoolean(KeyboardPreferences.WORD_SWIPE, true))
    private var rowScale = 1f
    private var rowGeometryChanged = false
    private var measuredLetterRows: KeyboardHeight.Rows? = null
    internal var keyLabelScale = 1f
        private set
    internal val rowHeight get() = KeyboardGeometry.rowHeight(d, resources) * rowScale
    internal val numberRow get() = Appearance.prefs(context).getBoolean("numbers", false)
    internal val typingRows: KeyboardHeight.Rows
        get() {
            measuredLetterRows?.let { return it }
            val pitch = KeyboardGeometry.typingRowHeight(rowHeight, numberRow, resources)
            return KeyboardHeight.Rows(pitch, pitch, pitch, KeyboardGeometry.bottomHeight(rowHeight, resources))
        }
    internal val repeatDelete = BackspaceRepeat(handler, startDeleteRepeat, canClearAll) { held = true }
    internal val alternate = Runnable {
        if (down?.value == "⇧") {
            held = onShiftHold()
            return@Runnable
        }
        if (down?.let(::holdEmoji) == true) return@Runnable
        // The hold offers the buttons the settings keep: the emoji menu, the language switch, or both.
        if (!swiping && !movedSpace && (holdsEmoji(down?.value) || holdsLanguageInstead(down?.value))) {
            val key = down ?: return@Runnable
            val choices = holdChoices()
            // Nothing to offer: the stroke stays an ordinary tap instead of swallowing the key.
            if (choices.isEmpty()) return@Runnable
            held = true
            if (key.value == "Эмодзи" || !symbolPopup.showIcons(key, choices)) action("Эмодзи")
            return@Runnable
        }
        if (!swiping && !movedSpace && down?.let(::showSymbolAlternates) == true) return@Runnable
        if (!swiping && !movedSpace && !spaceAbandoned && holdsLanguage(down?.value)) {
            held = true
            invalidate()
            overlayHost?.invalidate()
            holdSpaceLanguage()
        }
    }
    init { isFocusable = true; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        d = KeyboardGeometry.unit(width, resources)
        if (compact) {
            setMeasuredDimension(width, 0)
            return
        }
        val hasNumbers = numberRow
        val baseRow = KeyboardGeometry.rowHeight(d, resources)
        val baseTypingRow = KeyboardGeometry.typingRowHeight(baseRow, hasNumbers, resources)
        val baseRows = baseTypingRow * 3f + baseRow +
            (if (hasNumbers) KeyboardGeometry.numberHeight(baseRow, resources) else 0f)
        val fixedInside = KeyboardGeometry.extraHeight(d, resources) +
            (KeyboardGeometry.firstRowInset(d, resources) - KeyboardGeometry.startY(d, resources))
        val density = resources.displayMetrics.density
        val footer = (48f * density).roundToInt()
        val bottomReserve = KeyboardGeometry.dockedBottomReserve(d, resources)
        val toolbar = (ProductTokens.Size.Row.value * density).roundToInt()
        val measuredPortrait = !hasNumbers && !KeyboardGeometry.landscape(resources) &&
            resources.configuration.smallestScreenWidthDp < 600
        // The difference between the two 100% layouts defines the common
        // resizing reference. It is not applied as an offset to Govorun.
        val adjustment = if (measuredPortrait) (d * 3.275f).roundToInt() else 0
        val percent = KeyboardPreferences.height(Appearance.prefs(context))
        val baseSurface = (baseRows + fixedInside).toInt()
        val target = KeyboardHeight.surfacePixels(
            baseSurface, toolbar, bottomReserve, footer, adjustment, percent,
        )
        val atDefault = percent == KeyboardHeight.DEFAULT
        val height = if (atDefault) target else resolveSize(target, h)
        val availableRows = (height - fixedInside).coerceAtLeast(0f)
        val letterRows = if (measuredPortrait && !atDefault && height == target) {
            val bottom = KeyboardGeometry.bottomHeight(baseRow, resources)
            KeyboardHeight.portraitLetterRows(baseTypingRow, bottom, height - baseSurface, percent)
        } else null
        val scale = if (atDefault) 1f else availableRows / baseRows
        val labelScale = KeyboardHeight.keyLabelScale(percent)
        if (scale != rowScale || letterRows != measuredLetterRows || labelScale != keyLabelScale) rowGeometryChanged = true
        rowScale = scale
        measuredLetterRows = letterRows
        keyLabelScale = labelScale
        setMeasuredDimension(width, height)
    }
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (changed || rowGeometryChanged) {
            rowGeometryChanged = false
            rebuild()
        }
    }
    fun rebuild() {
        cancelTouch()
        if (emoji) emojiPanel.refresh()
        rebuildKeys()
    }

    fun centers(): Map<Char, Pair<Float, Float>> = letterCenters()
    fun letterBounds(): Map<Char,FloatArray> = normalizedLetterBounds()
    override fun onDraw(canvas: Canvas) = drawKeyboardKeys(canvas)

    internal data class EmojiDrag(val key: KeyArea, var x: Float, var y: Float, var moved: Boolean = false, var edge: Int = 0)
    internal var emojiDrag: EmojiDrag? = null
    internal var emojiScrollDistance = 0f
    internal var emojiScrolling = false
    /** Pixels per millisecond of the last grid drag; it becomes the glide after the finger lifts. */
    internal var emojiScrollVelocity = 0f
    internal var emojiScrollTime = 0L
    internal val flingEmojiScroll = object : Runnable {
        override fun run() {
            if (abs(emojiScrollVelocity) < MIN_EMOJI_FLING) { emojiScrollVelocity = 0f; return }
            val moved = emojiPanel.scrollGrid(emojiScrollVelocity * EMOJI_FLING_FRAME_MS)
            emojiScrollVelocity *= EMOJI_FLING_DECAY
            if (!moved) { emojiScrollVelocity = 0f; return }
            rebuildKeys()
            handler.postDelayed(this, EMOJI_FLING_FRAME_MS.toLong())
        }
    }
    internal val emojiPinPopup = KeyboardEmojiPinPopup(this) { value ->
        if (emoji && emojiHistoryAllowed) { emojiPanel.togglePin(value); rebuild() }
    }
    internal val scrollDuringEmojiDrag = object : Runnable {
        override fun run() {
            val drag = emojiDrag ?: return
            if (drag.edge == 0 || !emojiPanel.scrollGrid(drag.edge * 32 * d)) return
            rebuildKeys()
            handler.postDelayed(this, 160)
        }
    }

    fun statisticsLetterHeight(): Float = (letterBottom - letterTop).coerceAtLeast(0f)

    internal val pressSounds = KeyboardPressSounds(context::playKeyboardKeySound)
    internal var typingPointer = -1
    internal var typingDownTime = 0L
    internal val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    internal var recentLetterAtDown = false
    internal var lastLetterReleaseTime: Long? = null
    internal val spaceFollowsLetter get() = lastLetterReleaseTime?.let {
        typingDownTime - it in 0L until SpaceCursorGesture.TYPING_GUARD_MS
    } == true
    internal var cursorEnabledForTouch = false
    internal val spaceCursor = SpaceCursorGesture(android.util.DisplayMetrics.DENSITY_DEVICE_STABLE)
    internal var spaceTraceCeiling = Float.POSITIVE_INFINITY
    internal var seamLetter: KeyArea? = null
    internal var seamSpace: KeyArea? = null

    internal var tapNeighbor: Char? = null
        internal set
    internal var typingTapTime: Long? = null
        internal set
    internal var tapOptions: List<TypedLexicon.TapOption> = emptyList()
        internal set

    override fun onTouchEvent(e: MotionEvent): Boolean = editTouch(e) || routeKeyboardTouch(e)

    /** Editor gestures live only inside the theme preview; the working keyboard never enables them. */
    private fun editTouch(e: MotionEvent): Boolean {
        if (!editingEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                editHold?.let(handler::removeCallbacks)
                editHeld = false
                // The hold is dropped by a move, so its own start must be the down point: this path
                // never reaches routeKeyboardTouch, which is the only other place that sets these.
                downX = e.x
                downY = e.y
                if (editing) {
                    // Inside the mode a hold is the way out; a tap picks blocks instead.
                    val leave = Runnable {
                        editHold = null
                        editHeld = true
                        editing = false
                        editGroups = emptySet()
                        editKey = null
                        onEditTarget?.invoke(emptySet(), null)
                        invalidate()
                    }
                    editHold = leave
                    handler.postDelayed(leave, EDIT_HOLD_MS)
                    return true
                }
                val enter = Runnable {
                    editHold = null
                    editHeld = true
                    editing = true
                    invalidate()
                }
                editHold = enter
                handler.postDelayed(enter, EDIT_HOLD_MS)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!editHeld) editHold?.let { hold ->
                    if (hypot(e.x - downX, e.y - downY) > touchSlop) {
                        handler.removeCallbacks(hold)
                        editHold = null
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                editHold?.let(handler::removeCallbacks)
                editHold = null
                if (editHeld) {
                    editHeld = false
                    return true
                }
                if (!editing) return true
                val key = keys.firstOrNull { it.rect.contains(e.x, e.y) }
                if (key == null) {
                    // A tap on the background only drops the selection; the mode stays until the next hold.
                    editGroups = emptySet()
                    editKey = null
                    onEditTarget?.invoke(emptySet(), null)
                } else {
                    // A block is edited whole, so a tap on any of its keys only picks the block. Keys that
                    // belong to no block are picked on their own, since they cannot be styled otherwise.
                    val group = groupOf(key.value)
                    if (group != null) {
                        editGroups = if (group in editGroups) editGroups - group else editGroups + group
                        editKey = null
                    } else {
                        editKey = if (editKey == key.value) null else key.value
                    }
                    onEditTarget?.invoke(editGroups, editKey)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                stopEditHold()
                return true
            }
        }
        return false
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) cancelTouch()
    }
    override fun onDetachedFromWindow() { cancelTouch(); super.onDetachedFromWindow() }
    override fun performClick(): Boolean { super.performClick(); return true }
    private val keyAccessibility = object : androidx.customview.widget.ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float): Int {
            val index = keys.indexOf(hitKey(x, y))
            return if (index >= 0) index else INVALID_ID
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            keys.indices.forEach { virtualViewIds.add(it) }
        }

        override fun onPopulateNodeForVirtualView(id: Int, node: androidx.core.view.accessibility.AccessibilityNodeInfoCompat) {
            val key = keys.getOrNull(id)
            if (key == null) {
                node.contentDescription = ""
                node.setBoundsInParent(Rect())
                return
            }
            node.setBoundsInParent(Rect().also { key.rect.roundOut(it) })
            node.className = "android.widget.Button"
            node.contentDescription = keyAccessibilityLabel(key.value)
            node.isClickable = true
            node.addAction(AccessibilityNodeInfo.ACTION_CLICK)
            val holdLabel = when {
                emoji -> {
                    if (emojiPanel.isTab(key.value)) node.isSelected = emojiPanel.isSelected(key.value)
                    if (emojiPanel.canScroll(key.value, 1)) node.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    if (emojiPanel.canScroll(key.value, -1)) node.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                    when {
                        key.value == KeyboardEmojiPanel.FAVORITES_TAB -> "Настройки эмодзи"
                        emojiHistoryAllowed && emojiPanel.canPin(key.value) -> {
                            val pinned = emojiPanel.isPinned(key.value)
                            if (pinned) node.stateDescription = "Закреплено"
                            if (pinned) "Открепить" else "Закрепить"
                        }
                        else -> null
                    }
                }
                key.value == "⇧" -> {
                    node.isSelected = capsLocked
                    node.stateDescription = when {
                        capsLocked -> "Caps Lock"
                        upper -> "Заглавная буква"
                        else -> null
                    }
                    "Caps Lock"
                }
                holdsEmoji(key.value) -> "Открыть эмодзи"
                holdsLanguage(key.value) -> languageHoldLabel()
                symbolVariants(key) != null -> "Дополнительные символы"
                else -> null
            }
            if (holdLabel != null) {
                node.isLongClickable = true
                node.addAction(androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                    AccessibilityNodeInfo.ACTION_LONG_CLICK, holdLabel))
            }
            if (key.value == "⌫" && canClearAll()) node.addAction(
                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                    R.id.keyboard_clear_all, "Очистить всё"))
        }

        override fun onPerformActionForVirtualView(id: Int, actionId: Int, arguments: Bundle?): Boolean {
            val key = keys.getOrNull(id) ?: return false
            return when (actionId) {
                AccessibilityNodeInfo.ACTION_CLICK -> { activate(key.value); true }
                AccessibilityNodeInfo.ACTION_LONG_CLICK -> when {
                    emoji && key.value == KeyboardEmojiPanel.FAVORITES_TAB -> { openEmojiSettings(); true }
                    emoji -> showEmojiPinAction(key)
                    key.value == "⇧" -> onShiftHold()
                    holdsEmoji(key.value) -> { activate("Эмодзи"); true }
                    holdsLanguage(key.value) -> { holdSpaceLanguage(); true }
                    else -> showSymbolAlternates(key)
                }
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> {
                    if (!emoji || !emojiPanel.scroll(key.value, if (actionId == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) 1 else -1))
                        return false
                    rebuild()
                    true
                }
                R.id.keyboard_clear_all -> key.value == "⌫" && repeatDelete.clearFromAccessibility()
                else -> false
            }
        }
    }

    init { androidx.core.view.ViewCompat.setAccessibilityDelegate(this, keyAccessibility) }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        keyAccessibility.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    private fun keyAccessibilityLabel(value: String): CharSequence = if (emoji) emojiPanel.description(value) else when (value) {
        "⇧" -> "Регистр"
        "⌫" -> "Удалить"
        "↵" -> enterAction.label
        "?123" -> "Цифры и символы"
        "АБВ", "ABC" -> "Буквы"
        else -> if (upper && value.singleOrNull()?.isLetter() == true) value.uppercase() else value
    }

    internal fun rebuildKeys() {
        val focused = keyAccessibility.accessibilityFocusedVirtualViewId
        val focusedKey = keys.getOrNull(focused)?.value
        layoutKeys()
        if (focusedKey != null && focusedKey != keys.getOrNull(focused)?.value) {
            accessibilityNodeProvider?.performAction(focused, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
        }
        keyAccessibility.invalidateRoot()
    }
}
