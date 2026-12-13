// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import java.io.File
import java.io.InputStream
import ru.govorun.keyboard.R

/**
 * Fonts a theme uses for its key labels: one private file per imported font. A loaded font keeps the
 * system fallback, so glyphs it lacks are still drawn; a missing file simply leaves the system font.
 */
/** A font that ships with the app: picked from a menu instead of imported from a file. */
internal data class PresetFont(val id: String, val title: String, val resource: Int)

internal object KeyboardThemeFonts {
    private const val MAX_BYTES = 16 * 1024 * 1024

    /** Latin and Cyrillic only, so fifteen faces add under a megabyte to the app. */
    val PRESETS: List<PresetFont> = listOf(
        PresetFont("p_inter", "Inter", R.font.preset_inter),
        PresetFont("p_montserrat", "Montserrat", R.font.preset_montserrat),
        PresetFont("p_rubik", "Rubik", R.font.preset_rubik),
        PresetFont("p_manrope", "Manrope", R.font.preset_manrope),
        PresetFont("p_open_sans", "Open Sans", R.font.preset_open_sans),
        PresetFont("p_nunito", "Nunito", R.font.preset_nunito),
        PresetFont("p_oswald", "Oswald", R.font.preset_oswald),
        PresetFont("p_comfortaa", "Comfortaa", R.font.preset_comfortaa),
        PresetFont("p_lora", "Lora", R.font.preset_lora),
        PresetFont("p_jetbrains_mono", "JetBrains Mono", R.font.preset_jetbrains_mono),
        PresetFont("p_pt_sans", "PT Sans", R.font.preset_pt_sans),
        PresetFont("p_fira_sans", "Fira Sans", R.font.preset_fira_sans),
        PresetFont("p_bitter", "Bitter", R.font.preset_bitter),
        PresetFont("p_playfair_display", "Playfair Display", R.font.preset_playfair_display),
        PresetFont("p_cormorant", "Cormorant", R.font.preset_cormorant),
    )
    private val presetById = PRESETS.associateBy(PresetFont::id)
    /** Only the font on screen is kept: forty themes with forty fonts must not all stay in memory. */
    private var cachedId: String? = null
    private var cached: Typeface? = null

    private fun id(raw: String) = raw.filter(Char::isLetterOrDigit)
    private fun dir(context: Context) = File(context.filesDir, "fonts")
    private fun file(context: Context, fontId: String) = File(dir(context), id(fontId) + ".ttf")

    /** Copies [source] under a fresh id, or returns null when it is too large or is not a font. */
    @Synchronized
    fun import(context: Context, source: InputStream): String? {
        val directory = dir(context).apply { mkdirs() }
        val fontId = "f" + System.currentTimeMillis().toString(36)
        val partial = File(directory, "$fontId.part")
        val buffer = ByteArray(64 * 1024)
        var total = 0
        var tooBig = false
        source.use { input ->
            partial.outputStream().use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BYTES) { tooBig = true; break }
                    output.write(buffer, 0, read)
                }
            }
        }
        // A file the platform cannot read is refused instead of being kept as a broken theme font.
        val usable = !tooBig && runCatching { Typeface.createFromFile(partial) }.isSuccess
        val target = file(context, fontId)
        if (!usable || !partial.renameTo(target)) {
            partial.delete()
            return null
        }
        return fontId
    }

    fun preset(fontId: String?): PresetFont? = fontId?.let(presetById::get)

    @Synchronized
    fun typeface(context: Context, fontId: String): Typeface? {
        cached?.let { if (cachedId == fontId) return it }
        preset(fontId)?.let { bundled ->
            // A preset is a Latin and Cyrillic subset: the system face draws the glyphs it lacks
            // (₽ € • √ π ∆) instead of leaving empty boxes on the symbol pages.
            val face = runCatching {
                val family = FontFamily.Builder(Font.Builder(context.resources, bundled.resource).build()).build()
                Typeface.CustomFallbackBuilder(family).setSystemFallback("sans-serif").build()
            }.getOrNull()
                ?: runCatching { context.resources.getFont(bundled.resource) }.getOrNull()
                ?: return null
            cachedId = fontId
            cached = face
            return face
        }
        val font = file(context, fontId)
        if (!font.isFile) return null
        val face = runCatching {
            val family = FontFamily.Builder(Font.Builder(font).build()).build()
            Typeface.CustomFallbackBuilder(family).setSystemFallback("sans-serif").build()
        }.getOrNull() ?: return null
        cachedId = fontId
        cached = face
        return face
    }

    /** Drops files no stored theme refers to, so a deleted or replaced font does not stay behind. */
    @Synchronized
    fun prune(context: Context, themes: List<UserTheme>) {
        val used = themes.mapNotNullTo(HashSet()) { theme -> theme.fontId?.let(::id) }
        dir(context).listFiles()?.forEach { stored ->
            if (stored.name.substringBefore('.') !in used) stored.delete()
        }
    }
}
