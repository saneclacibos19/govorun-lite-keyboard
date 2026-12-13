// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.dictation

import android.text.InputType
import android.view.inputmethod.InputConnection
import ru.govorun.keyboard.editor.clearSlate
import ru.govorun.keyboard.editor.learningAllowed
import ru.govorun.keyboard.editor.refreshCase
import ru.govorun.keyboard.editor.resetTextImprovement
import ru.govorun.keyboard.*
import ru.govorun.keyboard.suggestions.ContinuationChoice
import ru.govorun.keyboard.suggestions.beforeHistoryEdit
import ru.govorun.keyboard.suggestions.savePersonalContinuation
import ru.govorun.keyboard.suggestions.schedulePersonalFlush
import ru.govorun.keyboard.ui.refreshBar
import ru.govorun.keyboard.ui.startManualEdit

internal fun KeyboardService.onTranscript(editor: Long, text: String, kind: DictationInsertionKind) {
    if (dictated.isNotEmpty() && !dictated.last().isWhitespace() && !text.startsWith(' ')) dictated.append(' ')
    dictated.append(text)
    val target = dictationTarget
    if (target == null || target.field.epoch != editor || !ownsEditor(target.field) || !target.acceptsCaret()) {
        if (target?.field?.epoch == editor) dictationTarget = null
        pendingDictation = true
        RecoveryText.keep(text)
        refreshBar()
        return
    }
    insertTranscript(target.field.connection, text, kind, target)
}

private fun KeyboardService.insertTranscript(ic: InputConnection, text: String, kind: DictationInsertionKind,
                                            target: DictationTarget? = null) {
    if (!visible || password || !backspace.release(ic)) {
        pendingDictation = true
        RecoveryText.keep(text)
        refreshBar()
        return
    }
    if (kind == DictationInsertionKind.FINAL || kind == DictationInsertionKind.UNTRACKED) startManualEdit()
    else if (textImprovement.isInitialized()) textImprovement.value.forget()
    editing.clearTypingOffer()
    beforeHistoryEdit(ic, letters = true)
    clearSlate()
    if (kind == DictationInsertionKind.FINAL) confirmKeptDictation(ic)
    val tracked = kind != DictationInsertionKind.UNTRACKED
    val inserted = dictationEditor.insert(ic, text, kind,
        allowUndo = tracked && canDeleteDictation(),
        learning = if (tracked && learningAllowed()) ::dictationLearningContext else null,
        processing = voice.phase == VoicePhase.PROCESSING)
    if (inserted == null) {
        pendingDictation = true
        RecoveryText.keep(text)
    }
    else target?.committed(inserted)
    if (inserted != null && tracked) {
        if (!privateMode && isKeyboardToolTextField(currentInputEditorInfo)) {
            textImprovement.value.confirmInsertion(inserted, append = kind != DictationInsertionKind.FINAL)
        }
        inputMeter.dictation(text)
    }
    refreshBar()
}

private fun KeyboardService.dictationLearningContext(): DictationEditor.LearningContext {
    return DictationEditor.LearningContext(if (surface.russian) "ru" else "en",
        PersonalDictionary.profile(this).continuations.generation())
}

private fun KeyboardService.canDeleteDictation() =
    !privateMode && Appearance.prefs(this).keyboardPanelGesturesEnabled()

internal fun KeyboardService.canRestoreDictation() = dictationEditor.canRestore(currentInputConnection) && canDeleteDictation()

internal fun KeyboardService.canSwipeWhileFinishing() =
    dictationEditor.canDeleteWhileFinishing(currentInputConnection) && canDeleteDictation()

internal fun KeyboardService.deleteLastDictation() {
    val ic = currentInputConnection ?: return
    if (!visible || !canDeleteDictation() || (voice.active && !canSwipeWhileFinishing())) return
    if (!dictationEditor.delete(ic) { backspace.release(ic) }) return
    resetTextImprovement()
    revision++
    clearSlate()
    refreshCase()
}

/**
 * Dictation no field accepted while the keyboard was away goes into the field the person came back to,
 * so finishing a background recording puts the words where the cursor is instead of leaving them behind.
 */
internal fun KeyboardService.restorePendingDictation() {
    if (!pendingDictation) return
    if (RecoveryText.text.isEmpty()) {
        pendingDictation = false
        return
    }
    val field = currentInputEditorInfo
    val places = placesPendingDictation(
        recording = voice.active,
        visible = visible,
        password = password,
        privateMode = privateMode,
        textField = acceptsTypedText(field),
        connected = currentInputConnection != null,
    )
    if (!places) return
    pendingDictation = false
    restoreDictation()
}

/** Custom editors report TYPE_NULL; only number-like fields are refused, the rest take typed text. */
internal fun acceptsTypedText(field: android.view.inputmethod.EditorInfo?): Boolean {
    val inputType = field?.inputType ?: return false
    return when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_TEXT, InputType.TYPE_NULL -> true
        else -> false
    }
}

/** Dictation kept while the window was gone belongs in a text field, and only once recording ended. */
internal fun placesPendingDictation(
    recording: Boolean,
    visible: Boolean,
    password: Boolean,
    privateMode: Boolean,
    textField: Boolean,
    connected: Boolean,
) = !recording && visible && !password && !privateMode && textField && connected

internal fun KeyboardService.restoreDictation() {
    if (RecoveryText.text.isNotEmpty()) {
        val ic = currentInputConnection ?: return
        val text = RecoveryText.text
        RecoveryText.clear()
        status = "Готово"
        insertTranscript(ic, text, DictationInsertionKind.UNTRACKED)
        return
    }
    val ic = currentInputConnection ?: return
    if (!visible || voice.active || !canRestoreDictation()) return
    if (!dictationEditor.restore(ic) { if (learningAllowed()) dictationLearningContext() else null }) return
    revision++
    clearSlate()
    refreshCase()
}

internal fun KeyboardService.discardDictationRestoreIfMoved(start: Int, end: Int) {
    if (dictationEditor.canRestore(currentInputConnection) && canDeleteDictation() &&
        dictationEditor.discardMovedRestore(currentInputConnection, start, end)) refreshBar()
}

internal fun KeyboardService.confirmKeptDictation(ic: InputConnection?) {
    val kept = dictationEditor.takeKeptText(ic, ::learningAllowed) ?: return
    learningWorker.execute {
        KeyboardTextContext.dictatedTransitions(kept.text) { history, word ->
            savePersonalContinuation(kept.context.language, ContinuationChoice(history, kept.context.generation), word, scheduleFlush = false)
        }
        schedulePersonalFlush(kept.context.generation)
    }
}
