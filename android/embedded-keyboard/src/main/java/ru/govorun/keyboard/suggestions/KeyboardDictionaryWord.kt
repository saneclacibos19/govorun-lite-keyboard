// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.suggestions

import android.content.res.AssetManager
import java.util.Locale
import ru.govorun.input.AospWordRange
import ru.govorun.input.EditorCommands
import ru.govorun.keyboard.Appearance
import ru.govorun.keyboard.KeyboardService
import ru.govorun.keyboard.R
import ru.govorun.keyboard.ui.refreshBar
import ru.govorun.keyboard.ui.showNotice

internal data class DictionaryWord(
    val text: String,
    val language: String,
    val start: Int,
    val end: Int,
    val revision: Long,
    val showDirectly: Boolean,
)

internal fun isDictionaryWord(language: String, word: String): Boolean {
    val alphabet = when (language) {
        "ru" -> 'а'..'я'
        "en" -> 'a'..'z'
        else -> return false
    }
    return word.length in 2..32 && TypedLexicon.key(word).all { it in alphabet }
}

internal fun isUnlistedWord(assets: AssetManager, language: String, word: String, minimumLength: Int = 3): Boolean {
    if (word.length < minimumLength || !isDictionaryWord(language, word) || word.none(Char::isLowerCase)) return false
    val lexicon = TypingCompletionData.get(assets, language) ?: return false
    if (lexicon.contextId(word) != null) return false
    return language != "ru" || TypingCompletionData.literalForms(assets)?.protects(TypedLexicon.key(word)) == false
}

internal fun KeyboardService.addDictionaryWord() {
    val word = suggestions.offer.dictionaryWord ?: return
    if (word.revision != revision || !canUseSystemDictionary() || surface.compact ||
        word.language != if (surface.russian) "ru" else "en") return
    val editor = captureEditor() ?: return
    val live = EditorCommands.surrounding(editor.connection, 128, 128) ?: return
    val range = AospWordRange.atCursor(live.text, live.selectionStart, live.selectionEnd, live.offset, 128) ?: return
    if (range.word != word.text || range.start != word.start || range.end != word.end) return
    if (systemWords(word.language).protects(word.text)) return
    suggestions.offer = suggestions.offer.copy(dictionaryWord = null)
    refreshBar()
    val locale = if (word.language == "ru") Locale.forLanguageTag("ru-RU") else Locale.US
    systemDictionary.addWord(this, word.text, locale) { added ->
        if (ownsEditor(editor) && word.revision == revision) {
            if (added) {
                header.showNotice(getString(R.string.keyboard_dictionary_added))
            } else {
                suggestions.offer = suggestions.offer.copy(dictionaryWord = word)
                refreshBar()
                header.showNotice(getString(R.string.keyboard_dictionary_add_failed))
            }
        }
    }
}

internal fun KeyboardService.savesNewWordsToAndroid() =
    canUseSystemDictionary() && ru.govorun.keyboard.ui.KeyboardPreferences.saveNewWordsToAndroid(Appearance.prefs(this))

internal fun KeyboardService.saveSystemDictionaryWord(language: String, word: String) {
    val editor = captureEditor() ?: return
    val currentRevision = revision
    val locale = if (language == "ru") Locale.forLanguageTag("ru-RU") else Locale.US
    systemDictionary.addWord(this, word, locale) { added ->
        if (ownsEditor(editor) && revision == currentRevision) {
            val text = if (added) R.string.keyboard_dictionary_added else R.string.keyboard_dictionary_add_failed
            header.showNotice(getString(text))
        }
    }
}
