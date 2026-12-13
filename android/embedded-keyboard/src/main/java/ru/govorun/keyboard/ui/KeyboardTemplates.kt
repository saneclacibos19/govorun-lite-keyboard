// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

internal data class KeyboardTemplate(val id: String, val text: String, val alias: String)

internal const val MAX_TEMPLATE_ALIAS = 32

private const val TYPOGRAPHIC_DASHES = "\u2010\u2011\u2012\u2013\u2014\u2212"
private val aliasDashes = Regex("[$TYPOGRAPHIC_DASHES]")

internal fun Char.isTemplateAliasCharacter() =
    isLetterOrDigit() || this == '_' || this == '-' || this in TYPOGRAPHIC_DASHES

/** The contents of a saved template live in the IME process and in its private no-backup directory. */
internal class KeyboardTemplates private constructor(directory: File) {
    enum class Save { SAVED, INVALID, ALIAS_TAKEN, FULL, MISSING }

    private val file = AtomicFile(File(directory, "keyboard-templates.json"))
    @Volatile private var entries: List<KeyboardTemplate>? = null

    /** True once this process found the file unreadable: a file it cannot open is never rewritten. */
    @Volatile var unreadable = false
        private set

    val loaded: Boolean get() = entries != null

    fun current(): List<KeyboardTemplate> = entries.orEmpty()

    val hasAliases: Boolean get() = entries?.any { it.alias.isNotEmpty() } == true

    fun findAlias(alias: String): KeyboardTemplate? {
        val key = alias.replace(aliasDashes, "-")
        return entries?.firstOrNull { it.alias.isNotEmpty() && it.alias.equals(key, ignoreCase = true) }
    }

    /**
     * The stored entries. A file this build cannot open is left on disk untouched and the keyboard
     * works without its templates: the failure is remembered so the next word does not retry it.
     */
    @Synchronized
    fun read(): List<KeyboardTemplate> {
        entries?.let { return it }
        val stored = try {
            file.openRead().use { input ->
                if (input.channel.size() > MAX_FILE_BYTES) return unreadableNow()
                input.readBytes()
            }
        } catch (_: FileNotFoundException) {
            ByteArray(0)
        } catch (_: Exception) {
            return unreadableNow()
        }
        if (stored.size > MAX_FILE_BYTES) return unreadableNow()
        val sealed = try {
            KeyboardTemplateCipher.open(stored)
        } catch (_: IOException) {
            // Corrupted bytes or a key this build cannot use: the file is not ours to rewrite.
            return unreadableNow()
        }
        val json = try {
            when {
                sealed != null -> JSONArray(String(sealed, Charsets.UTF_8))
                stored.isEmpty() -> JSONArray()
                // Written before encryption: parsed once and rewritten sealed at the end of this read.
                stored[0] == '['.code.toByte() -> JSONArray(String(stored, Charsets.UTF_8))
                else -> {
                    keepUnreadable(stored)
                    return emptyList()
                }
            }
        } catch (_: Exception) {
            return unreadableNow()
        }
        if (json.length() > MAX_TEMPLATES) return unreadableNow()
        // A single broken entry is dropped instead of taking the whole keyboard down with it.
        val decoded = ArrayList<KeyboardTemplate>(json.length())
        for (index in 0 until json.length()) {
            val value = runCatching { json.getJSONObject(index) }.getOrNull() ?: continue
            val item = runCatching {
                KeyboardTemplate(value.getString("id"), value.getString("text"), value.getString("alias"))
            }.getOrNull() ?: continue
            if (item.id.length !in 1..64 || !valid(item.text, item.alias)) continue
            if (decoded.any { known -> known.id == item.id }) continue
            decoded += item
        }
        if (sealed == null && stored.isNotEmpty()) {
            write(decoded)
            // The atomic write keeps the previous file as a backup, and that one is still readable.
            File(file.baseFile.path + ".bak").delete()
        }
        return decoded.also { entries = it }
    }

    private fun unreadableNow(): List<KeyboardTemplate> {
        unreadable = true
        return emptyList()
    }

    /** Keeps a template file this build cannot open instead of overwriting it with an empty list. */
    private fun keepUnreadable(stored: ByteArray) {
        try {
            AtomicFile(File(file.baseFile.path + ".unreadable")).run {
                val stream = startWrite()
                try {
                    stream.write(stored)
                    finishWrite(stream)
                } catch (failure: IOException) {
                    failWrite(stream)
                    throw failure
                }
            }
            file.delete()
        } catch (_: IOException) {
            // A read-only directory keeps failing the same way; reading never rewrites the file.
        }
    }

    @Synchronized
    fun save(id: String?, text: String, aliasInput: String): Save {
        // The stored file could not be opened: writing would replace entries this build cannot read.
        if (unreadable) return Save.INVALID
        val alias = aliasInput.trim().replace(aliasDashes, "-")
        if (!valid(text, alias)) return Save.INVALID
        val old = read()
        if (alias.isNotEmpty() && old.any { it.id != id && it.alias.equals(alias, ignoreCase = true) }) {
            return Save.ALIAS_TAKEN
        }
        if (id != null && old.none { it.id == id }) return Save.MISSING
        if (id == null && old.size >= MAX_TEMPLATES) return Save.FULL
        val updated = KeyboardTemplate(id ?: UUID.randomUUID().toString(), text, alias)
        write(if (id == null) listOf(updated) + old else old.map { if (it.id == id) updated else it })
        return Save.SAVED
    }

    @Synchronized
    fun pin(texts: List<String>): Save {
        if (unreadable) return Save.INVALID
        val old = read()
        val known = old.mapTo(hashSetOf(), KeyboardTemplate::text)
        val fresh = texts.distinct().filterNot(known::contains)
        if (fresh.any { !valid(it, "") }) return Save.INVALID
        if (old.size + fresh.size > MAX_TEMPLATES) return Save.FULL
        if (fresh.isNotEmpty()) write(fresh.map { KeyboardTemplate(UUID.randomUUID().toString(), it, "") } + old)
        return Save.SAVED
    }

    @Synchronized
    fun remove(ids: Set<String>): Save {
        if (ids.isEmpty() || unreadable) return Save.SAVED
        val old = read()
        val kept = old.filterNot { it.id in ids }
        if (kept.size != old.size) write(kept)
        return Save.SAVED
    }

    private fun write(items: List<KeyboardTemplate>) {
        val json = JSONArray()
        items.forEach { json.put(JSONObject().put("id", it.id).put("text", it.text).put("alias", it.alias)) }
        val bytes = KeyboardTemplateCipher.seal(json.toString().toByteArray(Charsets.UTF_8))
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        entries = items
    }

    private fun valid(text: String, alias: String) =
        text.length in 1..MAX_CLIPBOARD_TEXT && text.isNotBlank() &&
            alias.length <= MAX_TEMPLATE_ALIAS && alias.all(Char::isTemplateAliasCharacter)

    companion object {
        const val MAX_TEMPLATES = 60
        private const val MAX_FILE_BYTES = 2 * 1024 * 1024
        private var instance: KeyboardTemplates? = null

        @Synchronized
        fun get(context: Context): KeyboardTemplates =
            instance ?: KeyboardTemplates(context.noBackupFilesDir).also { instance = it }
    }
}
