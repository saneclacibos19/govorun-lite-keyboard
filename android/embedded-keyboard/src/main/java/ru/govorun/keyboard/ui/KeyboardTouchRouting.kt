// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.graphics.*
import android.os.*
import android.view.*
import android.view.accessibility.*
import kotlin.math.*
import ru.govorun.keyboard.editor.*
import ru.govorun.keyboard.Appearance
import ru.govorun.keyboard.DELETE_AUTO_MAX_WORDS
import ru.govorun.keyboard.DELETE_AUTO_EDGE
import ru.govorun.keyboard.DELETE_AUTO_START_MS
import ru.govorun.keyboard.KeyArea
import ru.govorun.keyboard.KeyboardPage
import ru.govorun.keyboard.KeyboardDictationHaptic
import ru.govorun.keyboard.KeyboardSurface
import ru.govorun.keyboard.gestureDeleteAcceleration
import ru.govorun.keyboard.performKeyboardDictationHaptic
import ru.govorun.keyboard.performKeyboardHaptic
import ru.govorun.keyboard.swipeSnapshot
import ru.govorun.keyboard.ui.KeyboardTouchPolicy.Handoff
import ru.govorun.keyboard.ui.KeyboardTouchPolicy.Owner

// Evaluate the same state on UP and POINTER_DOWN. The trackpad keeps ownership
// across a pointer change, including the interval before the first cursor step.
private fun KeyboardSurface.touchOwner() = KeyboardTouchPolicy.owner(
    swiping, draggingDelete || deleteDrag.count != null, cursorFeedback || spaceCursorStarted || movedSpace, held,
)

internal fun KeyboardSurface.routeKeyboardTouch(e: MotionEvent): Boolean {
    if (themePreview != null) return false
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            typingPointer = e.getPointerId(0)
            typingDownTime = e.eventTime
            return handleStroke(e)
        }
        MotionEvent.ACTION_CANCEL -> {
            if (emoji) emojiScroll.cancel()
            typingPointer = -1
            cancelSelectionCancel()
            if (movedSpace) {
                finishCursor(false)
                movedSpace = false
            }
            cancelTouch()
            return true
        }
        MotionEvent.ACTION_POINTER_DOWN -> {
            val previous = e.findPointerIndex(typingPointer)
            val owner = touchOwner()
            val next = e.actionIndex
            val key = down
            // A gesture already in progress never needs a speculative dictionary query.
            val nextKey = if (owner == Owner.TAP || typingPointer == -1) hitKey(e.getX(next), e.getY(next)) else null
            val nextLetter = isLetter(nextKey)
            val pending = previous >= 0 && key != null && owner == Owner.TAP
            val rolledSpace = pending && key?.value == "Пробел" && nextLetter &&
                canRollSpaceWithDrift(key, e.getX(previous), e.getY(previous), e.eventTime - typingDownTime)
            val rejectedSpace = pending && key?.value == "Пробел" && !rolledSpace &&
                (spaceAbandoned || !spaceTap(key, e.getX(previous), e.getY(previous)))
            val settled = pending && key != null && (!spaceAbandoned || rolledSpace) && when {
                key.value == "Пробел" -> true
                isLetter(key) -> !movedIntoAnotherLetter(key, e.getX(previous), e.getY(previous), e.eventTime)
                key.value == "⇧" -> KeyboardTouchPolicy.stillOnKey(key, e.getX(previous), e.getY(previous), touchSlop)
                else -> hitKey(e.getX(previous), e.getY(previous)) === key
            }
            val emojiTap = emoji && nextKey != null && emojiPanel.canPin(nextKey.value) &&
                (typingPointer == -1 || key?.let { emojiPanel.canPin(it.value) } == true)
            val action = KeyboardTouchPolicy.handoff(owner, typingPointer != -1,
                nextKey != null && (wordSwipeLayout || emojiTap), settled, rejectedSpace, nextLetter)
            when (action) {
                Handoff.KEEP -> Unit
                Handoff.SELECT_RANGE -> if (previous >= 0 && !cursorSelecting) {
                    cursorSelecting = true
                    if (trackpadSelectionStarted) reanchorTrackpad(e, next)
                }
                Handoff.TAKE, Handoff.FINISH_AND_TAKE -> {
                    if (action == Handoff.FINISH_AND_TAKE) singlePointer(e, previous, MotionEvent.ACTION_UP)
                    typingPointer = e.getPointerId(next)
                    typingDownTime = e.eventTime
                    // Resolve the new landing against the just-committed prefix.
                    singlePointer(e, next, MotionEvent.ACTION_DOWN)
                }
            }
            return true
        }
    }
    val index = e.findPointerIndex(typingPointer)
    if (index < 0) return true
    if (e.actionMasked == MotionEvent.ACTION_POINTER_UP && cursorFeedback) {
        val promoted = index == e.actionIndex
        val remaining = if (!promoted) index else if (index == 0) 1 else 0
        if (promoted) reanchorTrackpad(e, remaining)
        cursorSelecting = e.pointerCount > 2
        return true
    }
    if (e.actionMasked == MotionEvent.ACTION_POINTER_UP && index != e.actionIndex) {
        return true
    }
    val action = when (e.actionMasked) {
        MotionEvent.ACTION_POINTER_UP -> {
            cancelSelectionCancel()
            if (index == e.actionIndex) MotionEvent.ACTION_UP else return true
        }
        else -> e.actionMasked
    }
    if (action == MotionEvent.ACTION_UP) typingPointer = -1
    // Android keeps the first finger's down time even after only the next finger remains.
    return if (e.pointerCount == 1 && e.actionMasked == action && e.downTime == typingDownTime) handleStroke(e)
    else singlePointer(e, index, action)
}

// Android splits the pointers between the header and the keys. Finish a stationary
// letter before the row gets its DOWN, just as for two overlapping letter taps.
internal fun KeyboardSurface.finishLetterBeforePick(event: MotionEvent) {
    val index = event.findPointerIndex(typingPointer)
    val key = down ?: return
    if (index < 0 || !wordSwipeLayout || !isLetter(key) || touchOwner() != Owner.TAP ||
        spaceAbandoned || symbolPopup.isShowing) return
    val x = event.getX(index) - left
    val y = event.getY(index) - top
    if (KeyboardTouchPolicy.leftTapArea((x - downX).toDouble(), (y - downY).toDouble(), touchSlop)) return
    val release = MotionEvent.obtain(typingDownTime, event.eventTime, MotionEvent.ACTION_UP, x, y, event.metaState)
    typingPointer = -1
    try { handleStroke(release) } finally { release.recycle() }
}

private fun KeyboardSurface.reanchorTrackpad(event: MotionEvent, index: Int) {
    typingPointer = event.getPointerId(index)
    spaceCursor.resumePrecisely(event.getX(index), event.getY(index), event.eventTime)
}

private fun KeyboardSurface.singlePointer(e: MotionEvent, index: Int, action: Int): Boolean {
    val history = if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) e.historySize else 0
    val event = if (history == 0) {
        MotionEvent.obtain(typingDownTime, e.eventTime, action, e.getX(index), e.getY(index), e.metaState)
    } else {
        MotionEvent.obtain(typingDownTime, e.getHistoricalEventTime(0), MotionEvent.ACTION_MOVE,
            e.getHistoricalX(index, 0), e.getHistoricalY(index, 0), e.metaState).apply {
            for (i in 1 until history) addBatch(e.getHistoricalEventTime(i),
                e.getHistoricalX(index, i), e.getHistoricalY(index, i), 1f, 1f, e.metaState)
            addBatch(e.eventTime, e.getX(index), e.getY(index), 1f, 1f, e.metaState)
            this.action = action
        }
    }
    return try { handleStroke(event) } finally { event.recycle() }
}

private fun KeyboardSurface.movedIntoAnotherLetter(key: KeyArea, x: Float, y: Float, time: Long): Boolean {
    val dx = x - downX
    val dy = y - downY
    val gap = if (russian && !edgeStart && lastLetterTapTime() != null) {
        lastLetterReleaseTime?.let { typingDownTime - it }
    } else null
    if (!KeyboardTouchPolicy.crossedLetter(
            dx, dy, key.rect.width(), key.rect.height(), touchSlop,
            gap, time - typingDownTime, ViewConfiguration.getTapTimeout(),
        )) return false
    val hitY = if (seamSpace != null && seamLetter != null && y >= letterBottom &&
        y <= letterBottom + key.rect.height() * .4f && abs(dx) >= 2 * abs(dy)) letterBottom - 1f else y
    if (keys.none { it !== key && it.rect.contains(x, hitY) && isLetter(it) }) return false
    if (gap != null && gap >= 0 && acceptsWordSwipes &&
        KeyboardStrokeIntent.inTapRun(typedLetterCount(), lastLetterTapTime(), typingDownTime, ViewConfiguration.getTapTimeout()) &&
        liftingFromTap(key, x, y, time)) {
        deferredLetterSwipe = true
        return false
    }
    return true
}

private fun KeyboardSurface.liftingFromTap(key: KeyArea, x: Float, y: Float, time: Long) =
    KeyboardStrokeIntent.lifting(trace, width, letterBottom - letterTop, key.rect.width(), key.rect.height(),
        x - downX, y - downY, time - typingDownTime, ViewConfiguration.getTapTimeout(), touchSlop)

private fun KeyboardSurface.finishDeferredSwipe(e: MotionEvent) {
    if (swiping || held || edgeStart) return
    val key = down ?: return
    if (deferredLetterSwipe) {
        if (!liftingFromTap(key, e.x, e.y, e.eventTime) && acceptsWordSwipes) swiping = true
        return
    }
    val elapsed = e.eventTime - typingDownTime
    val timeout = ViewConfiguration.getTapTimeout()
    if (elapsed < timeout || !russian || !isLetter(key) || trace.size < 3 ||
        lastLetterReleaseTime?.let { typingDownTime - it < timeout } == true ||
        !acceptsWordSwipes || typedLetterCount() > 0) return
    fun inside(k: KeyArea, x: Float, y: Float) = k.rect.run {
        x >= left + touchSlop && x < right - touchSlop &&
            y >= top + touchSlop && y < bottom - touchSlop
    }
    if (!inside(key, downX, downY) ||
        keys.none { it !== key && isLetter(it) && inside(it, e.x, e.y) }) return
    swiping = KeyboardStrokeIntent.shortTraversal(
        trace, width, letterBottom - letterTop, key.rect.width(), key.rect.height(),
        e.x - downX, e.y - downY, elapsed, timeout, touchSlop,
    )
}

private fun KeyboardSurface.cancelLetterHoldOnMove(event: MotionEvent) {
    if (!handler.hasCallbacks(alternate)) return
    fun moved(x: Float, y: Float) = hypot(x - downX, y - downY) >= touchSlop
    if (moved(event.x, event.y) || (0 until event.historySize).any {
            moved(event.getHistoricalX(it), event.getHistoricalY(it))
        }) {
        handler.removeCallbacks(alternate)
    }
}

private fun KeyboardSurface.handleStroke(e: MotionEvent): Boolean {
    val pressed = down
    if ((e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_UP) &&
        pressed?.value == "⇧" && !KeyboardTouchPolicy.stillOnKey(pressed, e.x, e.y, touchSlop)) {
        cancelTouch()
        return true
    }
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            cancelTouch(); down = hitKey(e.x, e.y)
            if (wordSwipeLayout && !privateField && !rawKeyEditor) {
                adjacentTap = down?.let { KeyboardTouchPolicy.adjacentLetter(keys, it, e.x, e.y, ::isLetter, preferAdjacent) }
            }
            pressSounds.down((adjacentTap ?: down)?.value)
            downX = e.x; downY = e.y
            if (emoji) emojiScroll.begin(e)
            edgeStart = acceptsWordSwipes && (down?.value == "Пробел" ||
                e.y < letterTop && down?.let(::isLetter) != true || e.y >= letterBottom)
            beginBottomGesture(e)
            if (cursorEnabledForTouch) {
                handler.postAtTime(spaceCursorHold, e.eventTime + SpaceCursorGesture.HOLD_DELAY_MS)
            }
            trace.add(normalized(e.x, e.y, e.eventTime))
            visualTrail.add(e.x,e.y,e.eventTime)
            if (down?.value == "⌫" && !emojiSearching) {
                pendingDelete = !privateField && Appearance.prefs(context).getBoolean(KeyboardPreferences.GESTURE_DELETE, true)
                // The selection gesture starts only after a short hold on the key.
                deleteHoldAt = e.eventTime + DELETE_GESTURE_HOLD_MS
                deleteAccelerated = null
                repeatDelete.start(this, down!!.rect)
            }
            else down?.let { key ->
                // Both hold icons off leave the comma an ordinary key: no menu, no waiting, no swallowed tap.
                if (key.value == "," && holdsEmoji(key.value) &&
                    !KeyboardPreferences.holdsIconMenu(Appearance.prefs(context))) return@let
                val delay = when {
                    holdsEmoji(key.value) -> KeyboardPreferences.symbolHoldMs(Appearance.prefs(context)).let {
                        (if (it > 0) it else KeyboardPreferences.DEFAULT_SYMBOL_HOLD_MS).toLong()
                    }
                    key.value == "Пробел" -> if (holdsLanguage(key.value)) {
                        if (cursorEnabledForTouch) 0L else SpaceCursorGesture.LANGUAGE_HOLD_MS
                    } else 0L
                    emoji || key.value == "⇧" -> 500L
                    numeric -> 0L
                    else -> KeyboardPreferences.symbolHoldMs(Appearance.prefs(context)).toLong()
                }
                if (delay > 0) handler.postAtTime(alternate, e.eventTime + delay)
            }
            // A space press may become a trackpad. Give it just one cue once its owner is known.
            if (down != null && !cursorEnabledForTouch) performKeyboardHaptic()
        }
        MotionEvent.ACTION_MOVE -> {
            if (repeatDelete.move(e.x, e.y)) return true
            if (emoji) {
                emojiScroll.sample(e)
                trackEmojiTouch(e.x, e.y)
            }
            if (symbolPopup.isShowing) { symbolPopup.move(e.x, e.y); return true }
            if (!swiping && !held && down?.value == "Пробел" && !numeric) {
                val showingCursorFeedback = cursorFeedback
                moveOnSpace(e)
                if (showingCursorFeedback != cursorFeedback) invalidate()
                if (cursorFeedback) return true
            }
            val alreadySwiping = swiping
            if (seamSpace != null) routeBottomDrag(e)
            if (edgeStart) recordMove(e)
            if (edgeStart && swiping) {
                if (!alreadySwiping || overlayHost == null) invalidate()
                overlayHost?.invalidate()
                return true
            }
            // Independent of the drag thresholds: a finger resting on Space cancels the whole stroke.
            if (draggingDelete) updateSelectionCancel(e.x, e.y)
            if (pendingDelete) {
                // A finger that lingered on the key may still pull the selection: the repeat gives way.
                if (held && downX - e.x > touchSlop) {
                    repeatDelete.stop()
                    held = false
                }
                // Nothing about the selection is computed before the hold elapses.
                if (!held && deleteGestureReady(e.eventTime)) updateDeleteDrag(e.x, e.y)
            } else if (wordSwipeLayout && isLetter(down)) {
                val canSwipe = acceptsWordSwipes
                val wasHeld = held
                if (!swiping && movedIntoAnotherLetter(down!!, e.x, e.y, e.eventTime)) {
                    when {
                        canSwipe -> swiping = true
                        privateField || rawKeyEditor -> literalDrag = true
                        else -> held = true
                    }
                    handler.removeCallbacks(alternate)
                }
                if (canSwipe) {
                    if (!swiping) cancelLetterHoldOnMove(e)
                    recordMove(e)
                }
                // During a stroke the overlay owns the moving trail. A small motion
                // inside a letter changes neither its label nor its pressed state.
                if (alreadySwiping == swiping && held == wasHeld && !emoji) {
                    if (swiping) (overlayHost ?: this).invalidate()
                    return true
                }
            }
            invalidate()
            if (swiping) overlayHost?.invalidate()
        }
        MotionEvent.ACTION_UP -> {
            val repeatedDelete = repeatDelete.repeated
            if (repeatDelete.finish(e.x, e.y)) { cancelTouch(); performClick(); return true }
            if (repeatedDelete) performKeyboardHaptic(HapticFeedbackConstants.KEYBOARD_RELEASE)
            if (symbolPopup.isShowing) { symbolPopup.finish(e.x, e.y); cancelTouch(); performClick(); return true }
            if (emoji) {
                emojiScroll.release(e, emojiScrolling)
                if (finishEmojiTouch(e.x, e.y)) return true
            }
            handler.removeCallbacksAndMessages(null)
            if (pendingDelete && !held && deleteGestureReady(e.eventTime)) updateDeleteDrag(e.x, e.y)
            finishDeferredSwipe(e)
            val owner = touchOwner()
            when (owner) {
                Owner.SWIPE -> {
                    // Android may deliver the final moves together with UP.
                    recordHistory(e)
                    trace.add(normalized(e.x, e.y, e.eventTime))
                    visualTrail.add(e.x, e.y, e.eventTime)
                    visualTrail.release()
                    if (traceOverflow) {
                        val start = trace.first().time.toLong()
                        onSwipeOverflow?.invoke(trace.size, start, (e.eventTime - start).toInt())
                    } else {
                        // Feedback belongs to the physical release, independent of decoder latency.
                        performKeyboardHaptic(HapticFeedbackConstants.KEYBOARD_RELEASE)
                        swipe(trace.swipeSnapshot(released = true))
                    }
                }
                Owner.DELETE -> {
                    val commit = wordsToDelete > 0 || letterDeleteActive
                    draggingDelete = false
                    deleteDrag.reset()
                    finishDelete(commit)
                }
                Owner.TAP -> down?.let { key ->
                    val spaceAction = spaceSwipe(key, e)
                    if (spaceAction != null) {
                        if (cursorEnabledForTouch) performKeyboardHaptic()
                        activate(spaceAction)
                    } else if (literalDrag) {
                        // A raw editor accepts one literal letter, never a decoded word.
                        val end = keys.firstOrNull { it.rect.contains(e.x, e.y) && isLetter(it) }
                        if (end != null) activate(if (rawKeyEditor) end.value else key.value)
                    } else if (canReleaseTap(key, e)) {
                        if (cursorEnabledForTouch) performKeyboardHaptic()
                        keepShortTapPreview()
                        activateTap(key, e.x, e.y, e.eventTime)
                    }
                }
                Owner.TRACKPAD, Owner.HOLD -> Unit
            }
            cancelSelectionCancel()
            if (spaceCursorStarted) {
                finishCursor(false)
                spaceCursorStarted = false
                movedSpace = false
            }
            cancelTouch(keepTrail = owner == Owner.SWIPE && !traceOverflow, keepReleasedPreview = true); performClick()
        }
        MotionEvent.ACTION_CANCEL -> cancelTouch()
    }; return true
}

/**
 * The stroke's own finger resting on Space drops the selection once the hold completes. The countdown
 * starts on entering the key and keeps running while the finger stays there: drift never restarts it.
 */
internal fun KeyboardSurface.updateSelectionCancel(x: Float, y: Float) {
    if (!draggingDelete || deleteAbandoned) return
    val onSpace = keys.any { it.value == "Пробел" && it.rect.contains(x, y) }
    if (!onSpace) {
        if (cancelArmed) cancelSelectionCancel()
        return
    }
    if (cancelArmed) return
    cancelArmed = true
    val hold = Runnable {
        selectionCancelHold = null
        cancelArmed = false
        if (draggingDelete) abandonDeleteSelection()
    }
    selectionCancelHold = hold
    handler.postDelayed(hold, DELETE_CANCEL_HOLD_MS)
}

internal fun KeyboardSurface.cancelSelectionCancel() {
    selectionCancelHold?.let(handler::removeCallbacks)
    selectionCancelHold = null
    cancelArmed = false
}

private const val DELETE_CANCEL_HOLD_MS = 1_000L

/** A tap or a wobble never selects: the stroke becomes a selection only after this short hold. */
private const val DELETE_GESTURE_HOLD_MS = 120L

/** True once the finger has held long enough for the stroke to mean the selection gesture. */
private fun KeyboardSurface.deleteGestureReady(eventTime: Long) = eventTime >= deleteHoldAt

/** Read once per stroke: the setting cannot change while the finger is down. */
private fun KeyboardSurface.deleteAcceleration(): Boolean =
    deleteAccelerated ?: Appearance.prefs(context).gestureDeleteAcceleration().also { deleteAccelerated = it }

internal fun KeyboardSurface.abandonDeleteSelection() {
    deleteAbandoned = true
    draggingDelete = false
    autoScheduled = false
    cancelSelectionCancel()
    handler.removeCallbacks(deleteAutoRepeat)
    wordsToDelete = 0f
    autoExtra = 0f
    finishDelete(false)
    // One tick, exactly when the selection is gone.
    performKeyboardDictationHaptic(KeyboardDictationHaptic.START)
    invalidate()
}

/** Far more than any field shows at once: the editor stops the selection at the start of the text. */
private const val MAX_DRAG_WORDS = 200

/** A rest this close to the middle leaves the highlight alone: neither grows nor walks back. */
private const val AUTO_DEAD_ZONE = 0.07f
/** The slowest band: single characters, deliberately unhurried (a sentinel pace, not the ramp). */
private const val AUTO_LETTER_LEVEL = 0.15f
/** The middle word band and the peak at the outer sixth of the screen. */
private const val AUTO_LEVEL_MID = 0.4f
private const val AUTO_LEVEL_PEAK = 1f

/**
 * The rest as a slider with three presets per side: 0 in the middle dead zone, then the slow character
 * editing band, 40 % of the peak, and the peak itself at the outer sixth of the screen. A negative
 * value grows text, a positive one walks back.
 */
internal fun adaptiveSlider(x: Float, width: Float): Float {
    if (width <= 0f) return 0f
    val offset = x - width / 2f
    val dead = width * AUTO_DEAD_ZONE
    if (abs(offset) <= dead) return 0f
    val reach = ((abs(offset) - dead) / (width / 2f - dead)).coerceIn(0f, 1f)
    val pace = when {
        // The character band took over the space the narrower dead zone freed.
        reach < 0.21f -> AUTO_LETTER_LEVEL
        reach < 0.63f -> AUTO_LEVEL_MID
        else -> AUTO_LEVEL_PEAK
    }
    return if (offset < 0f) -pace else pace
}

/**
 * Words the finger has covered, as a fraction: the highlight follows the finger letter by letter.
 */
internal fun deletionDragWordAmount(
    left: Float, vertical: Float, density: Float, started: Boolean,
): Float? {
    val threshold = 18 * density
    if (!started && (left <= threshold || left <= abs(vertical))) return null
    if (left <= threshold) return 0f
    // A tighter step than before: the word boundaries follow the finger more finely.
    return (1 + (left - threshold) / (26 * density)).coerceAtMost(MAX_DRAG_WORDS.toFloat())
}

private fun KeyboardSurface.updateDeleteDrag(x: Float, y: Float) {
    if (deleteAbandoned) return
    if (!draggingDelete) {
        // The pull starts the stroke; from then on the blocks decide what it does.
        val left = downX - x
        if (left <= 18 * d || left <= abs(y - downY)) return
        draggingDelete = true
        repeatDelete.stop()
    }
    val byDistance = deletionDragWordAmount(downX - x, y - downY, d, true) ?: return
    distanceWords = byDistance
    if (byDistance <= 0f) autoExtra = 0f
    val accelerated = deleteAcceleration()
    val letterBlock = accelerated && abs(adaptiveSlider(x, width.toFloat())) < AUTO_LEVEL_MID
    // The pull grows the highlight; inside the character block only its hold moves the edge.
    if (!letterBlock) {
        val words = (byDistance + autoExtra).coerceIn(0f, DELETE_AUTO_MAX_WORDS.toFloat())
        if (words > wordsToDelete) wordsToDelete = words
        // With the acceleration on, a pull back never shrinks: the right block's hold does that.
        previewDelete(words, 0L, false, 0, accelerated)
    }
    scheduleDeleteAutoRepeat(x, y)
}

private fun KeyboardSurface.scheduleDeleteAutoRepeat(x: Float, y: Float) {
    if (!draggingDelete || width <= 0) return stopDeleteAutoRepeat()
    val accelerated = deleteAcceleration()
    val left: Boolean
    val rate: Float
    if (accelerated) {
        val slider = adaptiveSlider(x, width.toFloat())
        if (slider == 0f) return stopDeleteAutoRepeat()
        left = slider < 0f
        rate = abs(slider)
    } else {
        left = x <= width * DELETE_AUTO_EDGE
        rate = 1f
        if (!left && x < width * (1 - DELETE_AUTO_EDGE)) return stopDeleteAutoRepeat()
    }
    val side = if (left) 1 else -1
    val letter = accelerated && rate < AUTO_LEVEL_MID
    if (autoScheduled) {
        if (side == autoDirection) {
            autoRate = rate
            autoLetterMode = letter
            // Inside a block the pace may change; only a real speed-up cuts the waiting tick.
            if (!letter) {
                val now = SystemClock.uptimeMillis()
                val wait = autoDeleteStep()
                if (autoDueAt - now > wait + wait / 2) {
                    handler.removeCallbacks(deleteAutoRepeat)
                    handler.postDelayed(deleteAutoRepeat, wait)
                    autoDueAt = now + wait
                }
            }
            return
        }
        stopDeleteAutoRepeat()
    }
    autoRate = rate
    autoLetterMode = letter
    handler.removeCallbacks(deleteAutoRepeat)
    autoRampStart = SystemClock.uptimeMillis()
    autoDueAt = autoRampStart + DELETE_AUTO_START_MS
    autoScheduled = true
    autoDirection = side
    handler.postDelayed(deleteAutoRepeat, DELETE_AUTO_START_MS)
}

private fun KeyboardSurface.stopDeleteAutoRepeat() {
    handler.removeCallbacks(deleteAutoRepeat)
    autoScheduled = false
}

internal fun KeyboardSurface.cancelEditorGesture() {
    lastLetterReleaseTime = null
    dismissKeyMenu()
    if (emoji || down?.value == "⌫" || down?.value == "Пробел") {
        typingPointer = -1
        cancelTouch()
    }
}

internal fun KeyboardSurface.cancelTouch(keepTrail: Boolean=false, keepReleasedPreview: Boolean=false) {
    if (!keepReleasedPreview) releasedPreview = null
    val hadEmojiPreview = emojiDrag?.target != null
    if (emojiDrag != null) {
        removeCallbacks(scrollDuringEmojiDrag)
        emojiPanel.cancelReorderMotion()
    }
    emojiDrag = null
    emojiScrollDistance = 0f
    emojiScrolling = false
    symbolPopup.dismiss()
    pressSounds.cancel()
    repeatDelete.stop()
    if (deleteDrag.count != null) finishDelete(false)
    if (spaceCursorStarted) finishCursor(true)
    handler.removeCallbacksAndMessages(null)
    // A stroke that ends here must not leave the space-cancel count armed for the next one.
    cancelSelectionCancel()
    if (swiping) swipePreview?.stop(released = keepTrail)
    trace.clear()
    traceOverflow = false
    if (keepTrail) handler.postDelayed(expireTrail, SwipeTrail.MAX_FADE_MILLIS)
    else visualTrail.clear()
    deferredLetterSwipe = false
    literalDrag = false
    adjacentTap = null
    down = null; swiping = false; movedSpace = false; held = false
    spaceAbandoned = false; cursorEnabledForTouch = false; edgeStart = false
    cursorSelecting = false
    trackpadSelectionStarted = false
    spaceSwipeAction = null
    spaceCursorStarted = false
    pendingDelete = false; draggingDelete = false; deleteAbandoned = false
    deleteDrag.reset()
    deleteHoldAt = 0L; deleteAccelerated = null
    wordsToDelete = 0f; autoExtra = 0f
    letterDeleteActive = false
    autoLetterMode = false
    autoRate = 1f
    autoRampStart = 0L
    autoDueAt = 0L
    handler.removeCallbacks(deleteAutoRepeat); autoScheduled = false
    if (hadEmojiPreview) rebuildKeys() else invalidate()
    overlayHost?.invalidate()
}
