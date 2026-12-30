// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.editor

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import ru.govorun.input.AospCursorState
import ru.govorun.keyboard.EditorOps
import kotlin.math.abs

/** Below a frame the per-letter highlight only costs redraws. */
private const val GLIDE_MIN_TICK_MS = 6L
internal class WordDeleteDrag {
    var count: Int? = null
        private set
    fun update(left: Float, vertical: Float, density: Float): Int? {
        val previous = count
        if (previous == null && (left <= 18 * density || left <= abs(vertical))) return null

        val first = 51 * density
        val second = 91 * density
        val step = 35.4f * density
        val next = when {
            left < first -> 0
            left < second -> 1
            else -> (2 + ((left - second) / step).toInt()).coerceAtMost(16)
        }
        // Keep the current fragment selected through a small reversal around its boundary.
        val stable = if (previous != null && previous > next) {
            val boundary = if (previous == 1) first else second + (previous - 2) * step
            if (left >= boundary - 4 * density) previous else next
        } else next
        count = stable
        return stable
    }

    fun reset() { count = null }
}

/** Selections and repeat actions belong to the field in which the gesture began. */
internal class EditorGestures {
    private class CursorSession(val epoch: Long, val connection: InputConnection)

    private data class DeletePreview(
        val editor: Long,
        val connection: InputConnection,
        val original: Pair<Int, Int>,
        val before: String,
        val originalText: String,
        var selected: Pair<Int, Int> = original,
        /** Start of the highlight inside [before]; -1 until the first word lands whole. */
        var start: Int = -1,
        var target: Int = -1,
    )
    private var cursor: CursorSession? = null
    private var deletion: DeletePreview? = null
    private var clearPreview: DeletePreview? = null
    private var rejected = false
    val movingCursor get() = cursor != null
    val previewingDeletion get() = deletion != null
    val expectedSelection = AospCursorState()
    var activeDeleteRepeat: Any? = null

    private val handler = Handler(Looper.getMainLooper())
    private var glidePending = false
    private var glideUntil = 0L
    private var glideWindow = 0L
    private val glideTick = object : Runnable { override fun run() = stepGlide() }

    fun beginCursor(epoch: Long, ic: InputConnection): Boolean {
        cursor?.let { return it.connection === ic && it.epoch == epoch }
        cursor = CursorSession(epoch, ic)
        return true
    }

    private fun cursorFor(epoch: Long, ic: InputConnection?) =
        cursor?.takeIf { it.epoch == epoch && it.connection === ic }

    fun moveCursor(epoch: Long, ic: InputConnection, steps: Int, extendSelection: Boolean) {
        if (steps == 0 || cursorFor(epoch, ic) == null) return
        val key = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        ic.beginBatchEdit()
        try {
            EditorOps.sendEditingKey(ic, key, presses = abs(steps), shift = extendSelection)
        } finally {
            ic.endBatchEdit()
        }
    }

    fun finishCursor(epoch: Long, ic: InputConnection?): Boolean {
        cursorFor(epoch, ic) ?: return false
        cursor = null
        return true
    }

    private fun startDeletePreview(epoch: Long, ic: InputConnection): DeletePreview? {
        val original = EditorOps.position(ic) ?: return null
        if (original.first < 0 || original.second < 0) return null
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        if (original.first != original.second) {
            if (selected.length != kotlin.math.abs(original.second - original.first)) return null
            return DeletePreview(epoch, ic, original, "", selected)
        }
        val before = ic.getTextBeforeCursor(EditorOps.WORD_LOOKBACK, 0)?.toString() ?: return null
        if (before.length > original.first || selected.isNotEmpty()) return null
        return DeletePreview(epoch, ic, original, before, "")
    }

    private fun ownsDeletePreview(preview: DeletePreview, epoch: Long, connection: InputConnection?): Boolean {
        val position = preview.connection.let(EditorOps::position) ?: return false
        // The editor may report a reverse selection as (end, start); direction is not ownership.
        val ordered = minOf(position.first, position.second) to maxOf(position.first, position.second)
        // Editors that cannot report a long selection return null here; an empty report of a real
        // selection is the only signal that the highlight was lost, so only that rejects the stroke.
        val reported = preview.connection.getSelectedText(0)?.toString()
        return preview.editor == epoch && connection === preview.connection &&
            ordered == preview.selected &&
            (reported == null || reported == highlightText(preview))
    }

    private fun selectionAt(preview: DeletePreview, start: Int): Pair<Int, Int> {
        val from = preview.original.first - (preview.before.length - start)
        return minOf(from, preview.original.second) to maxOf(from, preview.original.second)
    }

    /** Built on demand: the glide moves a letter at a time and must not allocate per tick. */
    private fun highlightText(preview: DeletePreview): String =
        preview.before.substring(preview.start.coerceAtLeast(0)) + preview.originalText

    private fun moveHighlight(preview: DeletePreview, start: Int): Boolean {
        val from = preview.original.first - (preview.before.length - start)
        if (!preview.connection.setSelection(preview.original.second, from)) return false
        preview.start = start
        preview.selected = selectionAt(preview, start)
        return true
    }

    private fun stopGlide() {
        glidePending = false
        handler.removeCallbacks(glideTick)
    }

    /**
     * Letters of the remaining distance; each stroke word keeps the duration it had whole. When the
     * pace asks for more letters than one tick can hold, several are taken at once, so even the
     * fastest speeds still grow by letters instead of whole words.
     */
    private fun stepGlide() {
        glidePending = false
        val preview = deletion ?: return
        if (rejected || preview.start == preview.target) return
        val left = abs(preview.target - preview.start).coerceAtLeast(1)
        val leftMs = (glideUntil - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        val ideal = leftMs / left
        val batch = if (ideal < GLIDE_MIN_TICK_MS) ((GLIDE_MIN_TICK_MS + ideal) / ideal.coerceAtLeast(1)).coerceIn(1, 4) else 1
        var next = preview.start
        repeat(batch.toInt()) {
            if (next != preview.target) next = EditorOps.graphemeToward(preview.before, next, preview.target)
        }
        if (!moveHighlight(preview, next)) {
            rejected = true
            return
        }
        if (next == preview.target) return
        val remaining = abs(preview.target - next).coerceAtLeast(1)
        val remainingMs = (glideUntil - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        glidePending = true
        handler.postDelayed(glideTick, (remainingMs / remaining).coerceAtLeast(GLIDE_MIN_TICK_MS))
    }

    fun previewDelete(epoch: Long, ic: InputConnection, words: Float, stepMs: Long, animate: Boolean, letter: Int, growOnly: Boolean, begin: () -> Boolean, started: () -> Unit) {
        if (rejected) {
            return
        }
        val preview = deletion ?: run {
            val fresh = (if (begin()) startDeletePreview(epoch, ic) else null) ?: run {
                rejected = true
                return
            }
            deletion = fresh
            started()
            fresh
        }
        if (preview.editor != epoch || preview.connection !== ic) {
            rejected = true
            return
        }
        val first = preview.start < 0
        val from = if (first) preview.before.length else preview.start
        val target = when {
            letter == 0 -> deleteTarget(preview, words)
            // One character per tick in the slowest zone.
            abs(letter) == 1 -> EditorOps.graphemeToward(preview.before, from,
                if (letter > 0) 0 else preview.before.length)
            // One word per tick in the word zones, both directions.
            else -> EditorOps.wordStep(preview.before, from, if (letter > 0) 1 else -1)
        }
        // The pull only grows the highlight; shrinking belongs to the right block's hold.
        if (growOnly && !first && target >= preview.start) return
        preview.target = target
        glideWindow = stepMs.coerceAtLeast(GLIDE_MIN_TICK_MS * 2)
        if (first) preview.start = from
        if (!animate || first || preview.start == target) {
            // The finger (or the first word) sets the edge whole: nothing may trail behind it.
            stopGlide()
            if (preview.start == target && preview.selected == selectionAt(preview, target) &&
                ownsDeletePreview(preview, epoch, ic)) return
            if (!moveHighlight(preview, target)) {
                rejected = true
            }
            return
        }
        glideUntil = SystemClock.uptimeMillis() + glideWindow
        // A moved target must not wait for the tick the previous one scheduled.
        stopGlide()
        glidePending = true
        handler.post(glideTick)
    }

    /** The highlight start for [words] whole words plus the fraction of the next one the finger covers. */
    private fun deleteTarget(preview: DeletePreview, words: Float): Int {
        val whole = words.coerceAtLeast(0f).toInt()
        val base = EditorOps.wordDeletionStart(preview.before, whole)
        val fraction = words - whole
        if (fraction <= 0f) return base
        val next = EditorOps.wordDeletionStart(preview.before, whole + 1)
        return EditorOps.graphemeFraction(preview.before, base, next, fraction)
    }

    fun finishDelete(
        epoch: Long,
        ic: InputConnection?,
        commit: Boolean,
        remember: Boolean = false,
        deleted: (KeyboardDeletionSnapshot.Swipe?) -> Unit,
    ): Boolean {
        stopGlide()
        val preview = deletion
        val canCommit = commit && !rejected
        deletion = null
        rejected = false
        if (preview == null || !ownsDeletePreview(preview, epoch, ic)) return false
        val selectedText = highlightText(preview)
        if (canCommit && selectedText.isNotEmpty()) {
            val undo = if (remember) KeyboardDeletionSnapshot.captureSwipe(
                preview.connection, preview.selected, selectedText,
            ) else null
            if (preview.connection.commitText("", 1)) {
                deleted(undo)
                return true
            }
        }
        if (preview.selected != preview.original) {
            preview.connection.setSelection(preview.original.first, preview.original.second)
        }
        return true
    }

    // Keep the position *after* any repeated deletes. A cancelled drag must not
    // alter earlier edits or a selection the app has since changed itself.
    fun previewClear(epoch: Long, ic: InputConnection): Boolean {
        if (clearPreview != null || deletion != null) return false
        val original = EditorOps.position(ic) ?: return false
        if (original.first < 0 || original.second < 0) return false
        if (!ic.performContextMenuAction(android.R.id.selectAll)) return false
        val all = ru.govorun.input.EditorCommands.surrounding(ic, 0, 1)
        if (all == null || all.offset != 0 || all.selectionStart != 0 ||
            all.selectionEnd != all.text.length || all.text.isEmpty()) {
            ic.setSelection(original.first, original.second)
            return false
        }
        clearPreview = DeletePreview(epoch, ic, original, "", all.text.toString(), 0 to all.selectionEnd)
        return true
    }

    fun finishClear(epoch: Long, ic: InputConnection?, commit: Boolean): Boolean {
        val preview = clearPreview ?: return false
        clearPreview = null
        if (!ownsDeletePreview(preview, epoch, ic)) return false
        if (commit && preview.connection.commitText("", 1)) return true
        val restored = preview.connection.setSelection(preview.original.first, preview.original.second)
        return !commit && restored && preview.original.first == preview.original.second
    }

    fun endField(epoch: Long, connection: InputConnection?) {
        finishClear(epoch, connection, commit = false)
        activeDeleteRepeat = null
        cursor = null
        finishDelete(epoch, connection, commit = false) {}
        expectedSelection.reset()
    }

}
