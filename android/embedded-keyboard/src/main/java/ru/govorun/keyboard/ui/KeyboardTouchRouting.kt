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

internal fun KeyboardSurface.routeKeyboardTouch(e: MotionEvent): Boolean {
    if (themePreview != null) return false
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            typingPointer = e.getPointerId(0)
            typingDownTime = e.eventTime
            return handleStroke(e)
        }
        MotionEvent.ACTION_CANCEL -> {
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
            val next = e.actionIndex
            val nextKey = hitKey(e.getX(next), e.getY(next))
            // A second thumb can land before the first one lifts. Finish the preceding tap in
            // press order. A drag, hold or popup continues to belong to its original pointer.
            val key = down
            val pending = previous >= 0 && key != null && !held && !movedSpace && !draggingDelete
            // A slide from Space may already have seeded a swipe with one point.
            val rejectedSpace = pending && key?.value == "Пробел" &&
                (!swiping || (edgeStart && trace.size == 1)) &&
                (spaceAbandoned || !spaceTap(key, e.getX(previous), e.getY(previous)))
            val settledLetter = pending && key != null && isLetter(key) &&
                !movedIntoAnotherLetter(key, e.getX(previous), e.getY(previous))
            val roll = pending && !swiping && !spaceAbandoned && !rejectedSpace &&
                (key?.value == "Пробел" || settledLetter || hitKey(e.getX(previous), e.getY(previous)) === key)
            if (wordSwipeLayout && nextKey != null &&
                (typingPointer == -1 || roll || (rejectedSpace && isLetter(nextKey)))) {
                if (roll) singlePointer(e, previous, MotionEvent.ACTION_UP)
                typingPointer = e.getPointerId(next)
                typingDownTime = e.eventTime
                singlePointer(e, next, MotionEvent.ACTION_DOWN)
            }
            return true
        }
    }
    val index = e.findPointerIndex(typingPointer)
    if (index < 0) return true
    val action = when (e.actionMasked) {
        MotionEvent.ACTION_POINTER_UP -> {
            cancelSelectionCancel()
            if (index == e.actionIndex) MotionEvent.ACTION_UP else return true
        }
        else -> e.actionMasked
    }
    if (action == MotionEvent.ACTION_UP) typingPointer = -1
    return if (e.pointerCount == 1 && e.actionMasked == action) handleStroke(e)
    else singlePointer(e, index, action)
}

private fun KeyboardSurface.singlePointer(e: MotionEvent, index: Int, action: Int): Boolean {
    val history = if (action == MotionEvent.ACTION_MOVE) e.historySize else 0
    val event = if (history == 0) {
        MotionEvent.obtain(typingDownTime, e.eventTime, action, e.getX(index), e.getY(index), e.metaState)
    } else {
        MotionEvent.obtain(typingDownTime, e.getHistoricalEventTime(0), action,
            e.getHistoricalX(index, 0), e.getHistoricalY(index, 0), e.metaState).apply {
            for (i in 1 until history) addBatch(e.getHistoricalEventTime(i),
                e.getHistoricalX(index, i), e.getHistoricalY(index, i), 1f, 1f, e.metaState)
            addBatch(e.eventTime, e.getX(index), e.getY(index), 1f, 1f, e.metaState)
        }
    }
    return try { handleStroke(event) } finally { event.recycle() }
}

private fun KeyboardSurface.movedIntoAnotherLetter(key: KeyArea, x: Float, y: Float): Boolean {
    val dx = x - downX
    val dy = y - downY
    if (hypot(dx, dy) < touchSlop || hypot(dx / key.rect.width(), dy / key.rect.height()) < .72f) return false
    val hitY = if (seamSpace != null && seamLetter != null && y >= letterBottom &&
        y <= letterBottom + key.rect.height() * .4f && abs(dx) >= 2 * abs(dy)) letterBottom - 1f else y
    return keys.any { it !== key && it.rect.contains(x, hitY) && isLetter(it) }
}

private fun KeyboardSurface.handleStroke(e: MotionEvent): Boolean {
    if ((e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_UP) &&
        down?.value == "⇧" && hitKey(e.x, e.y) !== down) {
        cancelTouch()
        return true
    }
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            cancelTouch(); down = hitKey(e.x, e.y)
            pressSounds.down(down?.value)
            downX = e.x; downY = e.y
            operatorDownScroll = operatorScroll
            edgeStart = acceptsWordSwipes && ((e.y < letterTop && down?.let(::isLetter) != true) || e.y >= letterBottom)
            beginBottomGesture(e)
            trace.add(normalized(e.x, e.y, e.eventTime))
            visualTrail.add(e.x,e.y,e.eventTime)
            if (down?.value == "⌫") {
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
                        if (it > 0) it else KeyboardPreferences.DEFAULT_SYMBOL_HOLD_MS
                    }
                    holdsLanguage(key.value) -> if (cursorEnabledForTouch) 0 else SpaceCursorGesture.LANGUAGE_HOLD_MS
                    emoji || key.value == "⇧" -> 500
                    numeric -> 0
                    else -> KeyboardPreferences.symbolHoldMs(Appearance.prefs(context))
                }
                if (delay > 0) handler.postAtTime(alternate, e.eventTime + delay)
            }
            if (down != null) performKeyboardHaptic()
        }
        MotionEvent.ACTION_MOVE -> {
            if (repeatDelete.move(e.x, e.y)) return true
            if (emoji) trackEmojiTouch(e.x, e.y)
            if (symbolPopup.isShowing) { symbolPopup.move(e.x, e.y); return true }
            if (!swiping && !held && down?.value == "Пробел" && !numeric && page != KeyboardPage.NUMBER_PAD) {
                val showingCursorFeedback = cursorFeedback
                moveOnSpace(e)
                if (movedSpace) {
                    if (showingCursorFeedback != cursorFeedback) invalidate()
                    return true
                }
            }
            if (seamSpace != null) routeBottomDrag(e)
            if (edgeStart) recordMove(e)
            if (edgeStart && swiping) {
                invalidate()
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
            } else if (down?.operator == true) {
                val step = (operatorRail?.height() ?: 0f) / 4
                if (step > 0 && (held || abs(e.y - downY) > 8 * d)) {
                    held = true
                    operatorScroll = (operatorDownScroll + (downY - e.y) / step).coerceIn(0f, 2f)
                    updateOperators()
                }
            } else if (wordSwipeLayout && isLetter(down)) {
                val canSwipe = acceptsWordSwipes
                if (!swiping && movedIntoAnotherLetter(down!!, e.x, e.y)) {
                    if (canSwipe) swiping = true else held = true
                    handler.removeCallbacks(alternate)
                }
                if (canSwipe) recordMove(e)
            }
            invalidate()
            if (swiping) overlayHost?.invalidate()
        }
        MotionEvent.ACTION_UP -> {
            if (repeatDelete.finish(e.x, e.y)) { cancelTouch(); performClick(); return true }
            if (symbolPopup.isShowing) { symbolPopup.finish(e.x, e.y); cancelTouch(); performClick(); return true }
            if (emoji && finishEmojiTouch(e.x, e.y)) return true
            handler.removeCallbacksAndMessages(null)
            if (pendingDelete && !held && deleteGestureReady(e.eventTime)) updateDeleteDrag(e.x, e.y)
            val wordSwipe = swiping
            if (wordSwipe) {
                trace.add(normalized(e.x, minOf(e.y, spaceTraceCeiling), e.eventTime))
                visualTrail.add(e.x, e.y, e.eventTime)
                visualTrail.release()
                swipe(trace.toList())
            }
            else if (draggingDelete) {
                draggingDelete = false
                finishDelete(wordsToDelete > 0 || letterDeleteActive)
            } else if (!held && !movedSpace && !deleteAbandoned) down?.let { key ->
                if (cursorEnabledForTouch && !spaceAbandoned && holdsLanguage(key.value) &&
                    e.eventTime - e.downTime >= SpaceCursorGesture.LANGUAGE_HOLD_MS && spaceTap(key, e.x, e.y)) {
                    holdSpaceLanguage()
                } else if (canReleaseTap(key, e)) {
                    keepShortTapPreview()
                    activateTap(key, e.x, e.y, e.eventTime)
                }
            }
            cancelSelectionCancel()
            if (movedSpace) {
                moveOnSpace(e)
                finishCursor(false)
                movedSpace = false
            }
            cancelTouch(keepTrail=wordSwipe, keepReleasedPreview=true); performClick()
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
    if (down?.value == "⌫" || down?.value == "Пробел") {
        typingPointer = -1
        cancelTouch()
    }
}

internal fun KeyboardSurface.cancelTouch(keepTrail: Boolean=false, keepReleasedPreview: Boolean=false) {
    if (!keepReleasedPreview) releasedPreview = null
    emojiDrag = null
    emojiScrollDistance = 0f
    emojiScrolling = false
    emojiScrollVelocity = 0f
    handler.removeCallbacks(flingEmojiScroll)
    emojiPinPopup.dismiss()
    symbolPopup.dismiss()
    pressSounds.cancel()
    repeatDelete.stop()
    if (draggingDelete) finishDelete(false)
    if (movedSpace) finishCursor(true)
    handler.removeCallbacksAndMessages(null)
    // A stroke that ends here must not leave the space-cancel count armed for the next one.
    cancelSelectionCancel()
    trace.clear()
    if (keepTrail) handler.postDelayed(expireTrail, SwipeTrail.MAX_FADE_MILLIS)
    else visualTrail.clear()
    down = null; swiping = false; movedSpace = false; held = false
    spaceAbandoned = false; spaceCursorBlocked = false; edgeStart = false
    pendingDelete = false; draggingDelete = false; deleteAbandoned = false
    deleteHoldAt = 0L; deleteAccelerated = null
    wordsToDelete = 0f; autoExtra = 0f
    letterDeleteActive = false
    autoLetterMode = false
    autoRate = 1f
    autoRampStart = 0L
    autoDueAt = 0L
    handler.removeCallbacks(deleteAutoRepeat); autoScheduled = false
    invalidate()
    overlayHost?.invalidate()
}
