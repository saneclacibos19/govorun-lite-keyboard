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
    /** What the file holds, and whether every stored theme survived decoding. */
    private data class Stored(val themes: List<UserTheme>, val complete: Boolean)

    @Volatile private var cached: Stored? = null

    fun read(): List<UserTheme> = stored()?.themes.orEmpty()

    /**
     * The stored list when the file was understood whole, otherwise null: a theme this build dropped
     * may still own a font file, so nothing on disk may be deleted on an incomplete answer.
     */
    @Synchronized
    fun readForPruning(): List<UserTheme>? = stored()?.takeIf { it.complete }?.themes

    @Synchronized
    private fun stored(): Stored? {
        cached?.let { return it }
        // Nothing here may throw: the keyboard asks for this list while it draws, so a file this build
        // cannot read must leave it on the dynamic theme instead of taking the whole IME down.
        val decoded = try {
            decodeStored()
        } catch (_: IOException) {
            null
        }
        cached = decoded
        return decoded
    }

    private fun decodeStored(): Stored {
        val stored = try {
            file.openRead().use { input ->
                // A file larger than anything this build writes is not ours: it stays on disk untouched.
                if (input.channel.size() > MAX_FILE_BYTES) return Stored(emptyList(), complete = false)
                input.readBytes()
            }
        } catch (_: FileNotFoundException) {
            return Stored(emptyList(), complete = true)
        }
        if (stored.size > MAX_FILE_BYTES) return Stored(emptyList(), complete = false)
        // An empty file is a write that never finished: nothing may be pruned on it.
        if (stored.isEmpty()) return Stored(emptyList(), complete = false)
        return decode(stored)
    }

    fun write(themes: List<UserTheme>) {
        val kept = themes.take(UserTheme.MAX_THEMES).filter { validTheme(it) }
        val json = JSONObject().put("version", FORMAT_VERSION).put("themes", JSONArray().apply {
            kept.forEach { put(encodeTheme(it)) }
        })
        val stream = file.startWrite()
        try {
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        cached = Stored(kept, complete = true)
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

    private fun decode(bytes: ByteArray): Stored {
        val json = try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            keepUnreadable(bytes)
            return Stored(emptyList(), complete = false)
        }
        val array = json.optJSONArray("themes") ?: return Stored(emptyList(), complete = false)
        val themes = List(minOf(array.length(), UserTheme.MAX_THEMES)) { index ->
            runCatching { decodeThemeValue(array.getJSONObject(index)) }.getOrNull()
        }.filterNotNull().filter { validTheme(it) }
        // A theme this build dropped must not take its font file with it.
        val complete = array.length() <= UserTheme.MAX_THEMES && themes.size == array.length()
        return Stored(themes, complete)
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
        const val FORMAT_VERSION = 2
        const val MAX_FILE_BYTES = 512 * 1024
        const val MAX_RADIUS_DP = 40f

        /** Radius of a key that has no radius of its own, until the appearance sets another one. */
        const val DEFAULT_RADIUS_DP = 6f
        private const val NO_COLOR = Int.MIN_VALUE
        private var instance: KeyboardThemeStore? = null

        /** One theme as JSON; optional fields are omitted when unset, so old files keep their shape. */
        internal fun encodeTheme(theme: UserTheme) = JSONObject()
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
            .apply {
                theme.background?.let { put("background", it) }
                theme.tone?.let { tone ->
                    put("tone", JSONObject()
                        .put("hue", tone.hue.toDouble())
                        .put("saturation", tone.saturation.toDouble())
                        .put("brightness", tone.brightness.toDouble()))
                }
                theme.gradient?.let { gradient ->
                    put("gradient", JSONObject()
                        .put("kind", gradient.kind.name)
                        .put("angle", gradient.angle.toDouble())
                        .put("centerX", gradient.centerX.toDouble())
                        .put("centerY", gradient.centerY.toDouble())
                        .apply { gradient.endColor?.let { put("endColor", it) } })
                }
                if (theme.suppressGradient) put("suppressGradient", true)
            }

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

        /** Missing fields (older files) fall back to "inherit"; malformed values keep the rest of the theme. */
        internal fun decodeThemeValue(value: JSONObject): UserTheme {
            val overrides = value.optJSONObject("overrides")
            val tone = value.optJSONObject("tone")?.let { raw ->
                ThemeTone(
                    hue = raw.optDouble("hue", 0.0).takeIf { it.isFinite() }?.toFloat() ?: 0f,
                    saturation = raw.optDouble("saturation", 0.0).takeIf { it.isFinite() }?.toFloat() ?: 0f,
                    brightness = raw.optDouble("brightness", 0.0).takeIf { it.isFinite() }?.toFloat() ?: 0f,
                )
            }
            val gradient = value.optJSONObject("gradient")?.let { raw ->
                ThemeGradient(
                    kind = GradientKind.entries.firstOrNull { it.name == raw.optString("kind") } ?: GradientKind.LINEAR,
                    angle = normalizeGradientAngle(
                        raw.optDouble("angle", DEFAULT_GRADIENT_ANGLE.toDouble()).takeIf { it.isFinite() }?.toFloat()
                            ?: DEFAULT_GRADIENT_ANGLE),
                    centerX = (raw.optDouble("centerX", .5).takeIf { it.isFinite() }?.toFloat() ?: .5f).coerceIn(0f, 1f),
                    centerY = (raw.optDouble("centerY", .5).takeIf { it.isFinite() }?.toFloat() ?: .5f).coerceIn(0f, 1f),
                    endColor = raw.optInt("endColor", NO_COLOR).takeIf { it != NO_COLOR },
                )
            }
            return UserTheme(
                id = value.getString("id"),
                name = value.getString("name"),
                base = value.getString("base"),
                overrides = ThemeOverrides(
                    // A group this build does not know is skipped; the rest of the theme still loads.
                    groups = decodeStyles(overrides?.optJSONObject("groups"))?.let { styles ->
                        styles.mapNotNull { (name, style) ->
                            KeyGroup.entries.firstOrNull { it.name == name }?.let { it to style }
                        }.toMap()
                    }.orEmpty(),
                    keys = decodeStyles(overrides?.optJSONObject("keys")).orEmpty(),
                ),
                fontId = value.optString("fontId").takeIf(String::isNotEmpty),
                // An unknown mode falls back to the default key instead of dropping the whole theme.
                languageKey = value.optString("languageKey").takeIf(String::isNotEmpty)
                    ?.let { raw -> LanguageKeyMode.entries.firstOrNull { it.name == raw } } ?: LanguageKeyMode.DEFAULT,
                languageSymbol = value.optString("languageSymbol").takeIf(String::isNotEmpty),
                background = value.optInt("background", NO_COLOR).takeIf { it != NO_COLOR },
                tone = tone,
                gradient = gradient,
                suppressGradient = value.optBoolean("suppressGradient", false),
            )
        }

        private fun decodeStyles(value: JSONObject?): Map<String, KeyStyle>? = value?.let { styles ->
            styles.keys().asSequence().associateWith { name ->
                styles.optJSONObject(name)?.let { style ->
                    KeyStyle(
                        background = style.optInt("background", NO_COLOR).takeIf { it != NO_COLOR },
                        content = style.optInt("content", NO_COLOR).takeIf { it != NO_COLOR },
                        radius = style.optDouble("radius", Double.NaN).takeIf { !it.isNaN() }?.toFloat()
                            ?.coerceIn(0f, MAX_RADIUS_DP),
                    )
                } ?: KeyStyle()
            }
        }

        internal fun validTheme(theme: UserTheme): Boolean {
            if (!UserTheme.ID.matches(theme.id)) return false
            if (theme.name.isBlank() || theme.name.length > UserTheme.MAX_NAME) return false
            if (theme.base.isBlank()) return false
            if (theme.overrides.keys.size > UserTheme.MAX_KEYS) return false
            theme.tone?.let { if (!it.hue.isFinite() || !it.saturation.isFinite() || !it.brightness.isFinite()) return false }
            theme.gradient?.let {
                if (!it.angle.isFinite() || !it.centerX.isFinite() || !it.centerY.isFinite()) return false
            }
            // The radius is clamped when it is read, so an out-of-range value never costs the theme.
            if (theme.languageKey == LanguageKeyMode.SYMBOL) {
                val symbol = theme.languageSymbol ?: return false
                if (symbol.isEmpty() || symbol.length > UserTheme.MAX_SYMBOL) return false
            }
            return theme.overrides.keys.keys.all { it.isNotEmpty() && it.length <= 4 }
        }

        @Synchronized
        fun get(context: Context): KeyboardThemeStore =
            instance ?: KeyboardThemeStore(context.noBackupFilesDir).also { instance = it }
    }
}
