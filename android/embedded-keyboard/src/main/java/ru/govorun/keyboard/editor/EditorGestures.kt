// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.editor

import android.util.Log
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.inputmethod.InputConnection
import ru.govorun.input.AospCursorState
import ru.govorun.keyboard.EditorOps
import kotlin.math.abs

private const val TAG = "GovorunGesture"
/** Below a frame the per-letter highlight only costs redraws. */
private const val GLIDE_MIN_TICK_MS = 6L

/** Selections and repeat actions belong to the field in which the gesture began. */
internal class EditorGestures {
    private data class CursorDrag(val editor: Long, val connection: InputConnection,
                                  val original: Pair<Int, Int>, var selected: Pair<Int, Int>)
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
    private var cursor: CursorDrag? = null
    private var deletion: DeletePreview? = null
    private var rejected = false
    val movingCursor get() = cursor != null
    val expectedSelection = AospCursorState()
    var spaceDragSelection: Pair<Int, Int>? = null
    var activeDeleteRepeat: Any? = null

    private val handler = Handler(Looper.getMainLooper())
    private var glidePending = false
    private var glideUntil = 0L
    private var glideWindow = 0L
    private val glideTick = object : Runnable { override fun run() = stepGlide() }

    fun moveCursor(epoch: Long, ic: InputConnection, steps: Int): Boolean {
        val active = cursor
        if (active != null && (active.connection !== ic || active.editor != epoch)) return false
        val move = EditorOps.move(ic, steps, active?.selected) ?: return false
        if (active == null) cursor = CursorDrag(epoch, ic, move.anchor, move.to) else active.selected = move.to
        return true
    }

    fun finishCursor(epoch: Long, ic: InputConnection?, cancel: Boolean): Boolean {
        val drag = cursor ?: return true
        cursor = null
        if (drag.editor != epoch || drag.connection !== ic) return false
        if (cancel && (EditorOps.position(ic) != drag.selected ||
                (drag.selected != drag.original && !ic.setSelection(drag.original.first, drag.original.second)))) return false
        spaceDragSelection = if (cancel) drag.original else drag.selected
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
            Log.i(TAG, "preview refused: selection rejected")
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
            Log.i(TAG, "preview ignored: stroke already rejected")
            return
        }
        val preview = deletion ?: run {
            val fresh = (if (begin()) startDeletePreview(epoch, ic) else null) ?: run {
                rejected = true
                Log.i(TAG, "preview refused: editor did not give a start")
                return
            }
            deletion = fresh
            started()
            fresh
        }
        if (preview.editor != epoch || preview.connection !== ic) {
            rejected = true
            Log.i(TAG, "preview refused: editor or connection changed")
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
                Log.i(TAG, "preview refused: selection rejected at target $target")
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

    fun finishDelete(epoch: Long, ic: InputConnection?, commit: Boolean, deleted: () -> Unit): Boolean {
        stopGlide()
        val preview = deletion
        val canCommit = commit && !rejected
        deletion = null
        rejected = false
        if (preview == null || !ownsDeletePreview(preview, epoch, ic)) return false
        if (canCommit && highlightText(preview).isNotEmpty() && preview.connection.commitText("", 1)) {
            deleted()
        } else if (preview.selected != preview.original) {
            preview.connection.setSelection(preview.original.first, preview.original.second)
        }
        return true
    }

    fun endField(epoch: Long, connection: InputConnection?) {
        activeDeleteRepeat = null
        finishCursor(epoch, connection, cancel = true)
        finishDelete(epoch, connection, commit = false) {}
        spaceDragSelection = null
        expectedSelection.reset()
    }
}
