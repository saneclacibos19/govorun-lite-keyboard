// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/**
 * User themes in one private file. Only colours, radii, a font id and the language key are stored,
 * so nothing here needs the keystore: a broken entry is dropped, a broken file is kept aside.
 */
internal class KeyboardThemeStore(private val directory: File) {
    private val file = AtomicFile(File(directory, "keyboard-themes.json"))
    @Volatile private var cached: List<UserTheme>? = null

    fun read(): List<UserTheme> {
        cached?.let { return it }
        // Nothing here may throw: the keyboard asks for this list while it draws, so a file this build
        // cannot read must leave it on the dynamic theme instead of taking the whole IME down.
        val decoded = try {
            decodeStored()
        } catch (_: IOException) {
            emptyList()
        }
        cached = decoded
        return decoded
    }

    private fun decodeStored(): List<UserTheme> {
        val stored = try {
            file.openRead().use { input ->
                // A file larger than anything this build writes is not ours: it stays on disk untouched.
                if (input.channel.size() > MAX_FILE_BYTES) return emptyList()
                input.readBytes()
            }
        } catch (_: FileNotFoundException) {
            return emptyList()
        }
        return if (stored.isEmpty() || stored.size > MAX_FILE_BYTES) emptyList() else decode(stored)
    }

    fun write(themes: List<UserTheme>) {
        val kept = themes.take(UserTheme.MAX_THEMES).filter(::valid)
        val json = JSONObject().put("version", FORMAT_VERSION).put("themes", JSONArray().apply {
            kept.forEach { put(encode(it)) }
        })
        val stream = file.startWrite()
        try {
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        cached = kept
    }

    /** Adds [theme] or replaces the one with the same id, and returns the stored list. */
    fun upsert(theme: UserTheme): List<UserTheme> {
        val themes = read()
        val next = if (themes.any { it.id == theme.id }) themes.map { if (it.id == theme.id) theme else it }
            else themes + theme
        write(next)
        return read()
    }

    fun remove(id: String): List<UserTheme> = read().filterNot { it.id == id }.also(::write)

    fun find(id: String?): UserTheme? = id?.let { wanted -> read().firstOrNull { it.id == wanted } }

    private fun decode(bytes: ByteArray): List<UserTheme> {
        val json = try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            keepUnreadable(bytes)
            return emptyList()
        }
        val array = json.optJSONArray("themes") ?: return emptyList()
        return List(minOf(array.length(), UserTheme.MAX_THEMES)) { index ->
            runCatching { decodeTheme(array.getJSONObject(index)) }.getOrNull()
        }.filterNotNull().filter(::valid)
    }

    private fun decodeTheme(value: JSONObject): UserTheme {
        val overrides = value.optJSONObject("overrides")
        return UserTheme(
            id = value.getString("id"),
            name = value.getString("name"),
            base = value.getString("base"),
            overrides = ThemeOverrides(
                groups = decodeStyles(overrides?.optJSONObject("groups"))?.mapKeys { KeyGroup.valueOf(it.key) }.orEmpty(),
                keys = decodeStyles(overrides?.optJSONObject("keys")).orEmpty(),
            ),
            fontId = value.optString("fontId").takeIf(String::isNotEmpty),
            languageKey = value.optString("languageKey").takeIf(String::isNotEmpty)
                ?.let { LanguageKeyMode.valueOf(it) } ?: LanguageKeyMode.DEFAULT,
            languageSymbol = value.optString("languageSymbol").takeIf(String::isNotEmpty),
        )
    }

    private fun decodeStyles(value: JSONObject?): Map<String, KeyStyle>? = value?.let { styles ->
        styles.keys().asSequence().associateWith { name ->
            styles.optJSONObject(name)?.let { style ->
                KeyStyle(
                    background = style.optInt("background", NO_COLOR).takeIf { it != NO_COLOR },
                    content = style.optInt("content", NO_COLOR).takeIf { it != NO_COLOR },
                    radius = style.optDouble("radius", Double.NaN).takeIf { !it.isNaN() }?.toFloat(),
                )
            } ?: KeyStyle()
        }
    }

    private fun encode(theme: UserTheme) = JSONObject()
        .put("id", theme.id)
        .put("name", theme.name)
        .put("base", theme.base)
        .put("overrides", JSONObject().apply {
            if (theme.overrides.groups.isNotEmpty()) put("groups", encodeStyles(theme.overrides.groups.mapKeys { it.key.name }))
            if (theme.overrides.keys.isNotEmpty()) put("keys", encodeStyles(theme.overrides.keys))
        })
        .put("fontId", theme.fontId ?: "")
        .put("languageKey", theme.languageKey.name)
        .put("languageSymbol", theme.languageSymbol ?: "")

    private fun encodeStyles(styles: Map<String, KeyStyle>) = JSONObject().apply {
        styles.forEach { (name, style) ->
            if (style.isEmpty()) return@forEach
            put(name, JSONObject().apply {
                style.background?.let { put("background", it) }
                style.content?.let { put("content", it) }
                style.radius?.let { put("radius", it.toDouble()) }
            })
        }
    }

    private fun valid(theme: UserTheme): Boolean {
        if (!UserTheme.ID.matches(theme.id)) return false
        if (theme.name.isBlank() || theme.name.length > UserTheme.MAX_NAME) return false
        if (theme.base.isBlank()) return false
        if (theme.overrides.keys.size > UserTheme.MAX_KEYS) return false
        val radiusOk = (theme.overrides.groups.values + theme.overrides.keys.values)
            .all { it.radius == null || it.radius in 0f..MAX_RADIUS_DP }
        if (!radiusOk) return false
        if (theme.languageKey == LanguageKeyMode.SYMBOL) {
            val symbol = theme.languageSymbol ?: return false
            if (symbol.isEmpty() || symbol.length > UserTheme.MAX_SYMBOL) return false
        }
        return theme.overrides.keys.keys.all { it.isNotEmpty() && it.length <= 4 }
    }

    /** Keeps a file this build cannot read instead of overwriting it with an empty list. */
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

    companion object {
        const val FORMAT_VERSION = 1
        const val MAX_FILE_BYTES = 512 * 1024
        const val MAX_RADIUS_DP = 40f

        /** Radius of a key that has no radius of its own, until the appearance sets another one. */
        const val DEFAULT_RADIUS_DP = 6f
        private const val NO_COLOR = Int.MIN_VALUE
        private var instance: KeyboardThemeStore? = null

        @Synchronized
        fun get(context: Context): KeyboardThemeStore =
            instance ?: KeyboardThemeStore(context.noBackupFilesDir).also { instance = it }
    }
}
