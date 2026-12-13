// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import ru.govorun.keyboard.Appearance
import java.io.File
import java.io.FileNotFoundException

/**
 * What was dictated on this keyboard, newest first: both the words a field took and the words it
 * refused. Sealed with the Keystore key like the pinned templates; with history off nothing is kept.
 */
internal class KeyboardVoiceHistory private constructor(
    private val file: AtomicFile,
    private val stored: () -> Boolean,
) {
    private fun now() = System.currentTimeMillis()

    @Volatile private var entries: List<VoiceEntry>? = null

    fun current(): List<String> = liveVoiceEntries(read(), now()).map(VoiceEntry::text)

    @Synchronized
    fun record(text: String) {
        if (!stored()) return
        val clean = text.trim().take(MAX_VOICE_TEXT)
        if (clean.isEmpty()) return
        write(nextVoiceEntries(liveVoiceEntries(read(), now()), clean, now()))
    }

    @Synchronized
    fun remove(texts: Set<String>) {
        val list = liveVoiceEntries(read(), now())
        val next = list.filterNot { it.text in texts }
        if (next.size == list.size) return
        write(next)
    }

    @Synchronized
    fun edit(original: String, updated: String): Boolean {
        val clean = updated.trim().take(MAX_VOICE_TEXT)
        if (clean.isEmpty()) return false
        val list = liveVoiceEntries(read(), now())
        val index = list.indexOfFirst { it.text == original }
        if (index < 0) return false
        if (original == clean) return true
        write(list.toMutableList().also { it[index] = it[index].copy(text = clean) })
        return true
    }

    /** Turning history off drops what was dictated, and the file goes with it. */
    @Synchronized
    fun clear() {
        write(emptyList())
    }

    @Synchronized
    private fun read(): List<VoiceEntry> {
        entries?.let { return it }
        val decoded = if (!stored()) emptyList() else {
            val bytes = try {
                file.openRead().use { it.readBytes() }
            } catch (_: FileNotFoundException) {
                ByteArray(0)
            } catch (_: Exception) {
                ByteArray(0)
            }
            if (bytes.isEmpty()) emptyList() else runCatching {
                val json = String(KeyboardTemplateCipher.open(bytes) ?: return emptyList(), Charsets.UTF_8)
                decodeVoiceEntries(json, now())
            }.getOrDefault(emptyList())
        }
        return decoded.also { entries = it }
    }

    private fun write(items: List<VoiceEntry>) {
        entries = items
        if (!stored()) {
            file.delete()
            return
        }
        val bytes = KeyboardTemplateCipher.seal(encodeVoiceEntries(items).toByteArray(Charsets.UTF_8))
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    companion object {
        private var instance: KeyboardVoiceHistory? = null

        @Synchronized
        fun get(context: Context): KeyboardVoiceHistory = instance ?: KeyboardVoiceHistory(
            AtomicFile(File(context.noBackupFilesDir, "keyboard-voice.json")),
            stored = { Appearance.prefs(context).getBoolean(CLIPBOARD_HISTORY, false) },
        ).also { instance = it }
    }
}

internal const val MAX_VOICE_ENTRIES = 30
private const val MAX_VOICE_TEXT = 4096

/** A dictation is shown and written back only while it is younger than a week. */
internal const val VOICE_RETENTION_MS = 7L * 24 * 60 * 60 * 1_000

/** One dictation: the words and the moment they were said. */
internal data class VoiceEntry(val text: String, val at: Long)

/** Newest first, one entry per dictation, the same words are not repeated. */
internal fun nextVoiceEntries(current: List<VoiceEntry>, text: String, now: Long): List<VoiceEntry> =
    (listOf(VoiceEntry(text, now)) + current.filterNot { it.text == text }).take(MAX_VOICE_ENTRIES)

internal fun liveVoiceEntries(entries: List<VoiceEntry>, now: Long): List<VoiceEntry> =
    entries.filter { now - it.at < VOICE_RETENTION_MS }

/** Files from before the week-long expiry held plain strings; those entries count as said now. */
internal fun decodeVoiceEntries(json: String, now: Long): List<VoiceEntry> {
    val array = JSONArray(json)
    return List(array.length()) { index ->
        when (val item = array.opt(index)) {
            is JSONObject -> VoiceEntry(item.optString("text"), item.optLong("at", now))
            is String -> VoiceEntry(item, now)
            else -> VoiceEntry("", now)
        }
    }.filter { it.text.isNotEmpty() }
}

internal fun encodeVoiceEntries(entries: List<VoiceEntry>): String {
    val array = JSONArray()
    entries.forEach { array.put(JSONObject().put("text", it.text).put("at", it.at)) }
    return array.toString()
}
