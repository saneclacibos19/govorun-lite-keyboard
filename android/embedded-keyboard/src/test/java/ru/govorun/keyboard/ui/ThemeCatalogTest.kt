// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Built-in theme catalog: every entry resolves both modes and only gradients carry endpoints. */
class ThemeCatalogTest {
    private val gradientIds = setOf("iris", "lagoon", "dusk", "amethyst", "flame", "aurora", "opal", "malachite", "garnet")
    private val accentOnlyIds = setOf("coral", "turquoise")

    @Test
    fun idsAndNamesAreUnique() {
        assertEquals(KeyboardStarterTheme.entries.size, KeyboardStarterTheme.entries.map { it.id }.toSet().size)
        assertEquals(KeyboardStarterTheme.entries.size,
            KeyboardStarterTheme.entries.map { it.displayName }.toSet().size)
    }

    @Test
    fun everyThemeHasBothPalettes() {
        KeyboardStarterTheme.entries.forEach { theme ->
            val light = KeyboardStarterTheme.palette(theme.id, dark = false)
            val dark = KeyboardStarterTheme.palette(theme.id, dark = true)
            assertNotNull(theme.id, light)
            assertNotNull(theme.id, dark)
            assertNotEquals(theme.id, light!!.background, light.text)
            assertNotEquals(theme.id, dark!!.background, dark.text)
            assertNotEquals(theme.id, light.background, light.key)
            assertNotEquals(theme.id, dark.background, dark.key)
        }
    }

    @Test
    fun onlyGradientThemesHaveEnds() {
        KeyboardStarterTheme.entries.forEach { theme ->
            val light = KeyboardStarterTheme.palette(theme.id, dark = false)!!
            val dark = KeyboardStarterTheme.palette(theme.id, dark = true)!!
            if (theme.id in gradientIds) {
                assertNotNull(theme.id, theme.gradientEnd(light.background))
                assertNotNull(theme.id, theme.gradientEnd(dark.background))
                assertNotEquals(theme.id, light.background, theme.gradientEnd(light.background))
                assertNotEquals(theme.id, dark.background, theme.gradientEnd(dark.background))
            } else {
                assertNull(theme.id, theme.gradientEnd(light.background))
                assertNull(theme.id, theme.gradientEnd(dark.background))
            }
        }
    }

    @Test
    fun accentOnlyThemesKeepNeutralBase() {
        val coral = KeyboardStarterTheme.find("coral")!!
        val turquoise = KeyboardStarterTheme.find("turquoise")!!
        listOf(false, true).forEach { dark ->
            val a = KeyboardStarterTheme.palette(coral.id, dark)!!
            val b = KeyboardStarterTheme.palette(turquoise.id, dark)!!
            assertEquals(a.background, b.background)
            assertEquals(a.key, b.key)
            assertEquals(a.special, b.special)
            assertEquals(a.text, b.text)
            assertEquals(a.muted, b.muted)
            assertEquals(a.pressed, b.pressed)
            assertNotEquals(a.accent, b.accent)
            assertNotEquals(a.accent, a.background)
            assertNotEquals(b.accent, b.background)
        }
    }

    @Test
    fun newThemesAreInTheirPickerSections() {
        val colorIds = setOf("forest", "ocean", "cherry", "lavender", "sunset", "honey", "coral", "turquoise")
        val gradientIds = setOf("dusk", "amethyst", "flame", "aurora")
        assertEquals(colorIds, colorIds.intersect(solidThemes.toSet()))
        assertEquals(gradientIds, gradientIds.intersect(gradientThemes.toSet()))
        assertEquals(listOf("Коралл", "Бирюза"), accentOnlyIds.sorted().map { keyboardThemeName(it) })
    }

    @Test
    fun newThemeNamesResolveFromEnum() {
        val expected = mapOf(
            "forest" to "Лес", "ocean" to "Океан", "cherry" to "Вишня", "lavender" to "Лаванда",
            "sunset" to "Закат", "honey" to "Мёд", "coral" to "Коралл", "turquoise" to "Бирюза",
            "dusk" to "Сумерки", "amethyst" to "Аметист", "flame" to "Пламя", "aurora" to "Аврора",
        )
        expected.forEach { (id, name) ->
            assertEquals(id, name, keyboardThemeName(id))
            assertEquals(id, name, KeyboardStarterTheme.find(id)?.displayName)
        }
    }
}
