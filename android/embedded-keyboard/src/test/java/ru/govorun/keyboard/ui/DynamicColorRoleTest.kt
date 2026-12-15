// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import ru.govorun.keyboard.Appearance
import ru.govorun.keyboard.DynamicColorRole
import ru.govorun.keyboard.Palette
import ru.govorun.keyboard.USER_THEME_PREFIX

/** Dynamic colour role mapping and a dynamic-based user copy keeping its base palette. */
class DynamicColorRoleTest {
    @Test
    fun theRoleDefaultsToPrimaryAndParsesItsKey() {
        assertEquals(DynamicColorRole.PRIMARY, DynamicColorRole.fromKey(null))
        assertEquals(DynamicColorRole.PRIMARY, DynamicColorRole.fromKey(""))
        assertEquals(DynamicColorRole.PRIMARY, DynamicColorRole.fromKey("unknown"))
        assertEquals(DynamicColorRole.SECONDARY, DynamicColorRole.fromKey("secondary"))
        assertEquals(DynamicColorRole.TERTIARY, DynamicColorRole.fromKey("tertiary"))
        assertEquals(listOf("primary", "secondary", "tertiary"), DynamicColorRole.entries.map { it.key })
    }

    @Test
    fun theThreeRolesUseDistinctAccentFamiliesAndLabels() {
        assertEquals(setOf(1, 2, 3), DynamicColorRole.entries.map { it.family }.toSet())
        assertEquals(listOf("Первичный", "Вторичный", "Третичный"), DynamicColorRole.entries.map { it.label })
        assertEquals(DynamicColorRole.PRIMARY, DynamicColorRole.DEFAULT)
    }

    @Test
    fun eachRoleRecoloursTheAccentAndLeavesTheNeutralsAlone() {
        listOf(false, true).forEach { dark ->
            val palettes = DynamicColorRole.entries.map { role ->
                Appearance.dynamicPalette(dark, role) { it }
            }
            // The accent and its content follow the picked system family.
            palettes.forEachIndexed { index, palette ->
                val role = DynamicColorRole.entries[index]
                assertEquals(role.accentResource(dark), palette.accent)
                assertEquals(role.onAccentResource(), palette.onAccent)
            }
            assertNotEquals(palettes[0].accent, palettes[1].accent)
            assertNotEquals(palettes[1].accent, palettes[2].accent)
            // Background, keys, special keys, text, muted and pressed stay the neutral theme.
            palettes.forEach { palette ->
                assertEquals(palettes[0].background, palette.background)
                assertEquals(palettes[0].key, palette.key)
                assertEquals(palettes[0].special, palette.special)
                assertEquals(palettes[0].text, palette.text)
                assertEquals(palettes[0].muted, palette.muted)
                assertEquals(palettes[0].pressed, palette.pressed)
            }
        }
    }

    @Test
    fun aCopyOnTheDynamicBaseKeepsFollowingItExceptForOverrides() {
        val overrides = ThemeOverrides(
            groups = mapOf(KeyGroup.LETTERS to KeyStyle(background = 0xFF112233.toInt())),
        )
        val copy = UserTheme(id = "t1", name = "Моя тема", base = "dynamic", overrides = overrides)
        val stored = mapOf(copy.id to copy)
        assertEquals("dynamic", Appearance.resolveBaseTheme(USER_THEME_PREFIX + copy.id) { stored[it] })
        // A declared stale base or a missing theme still falls back to the dynamic colours.
        assertEquals("mint", Appearance.resolveBaseTheme("mint") { null })
        assertEquals("dynamic", Appearance.resolveBaseTheme(USER_THEME_PREFIX + "gone") { null })

        val dynamic = Palette(background = 1, key = 2, special = 3, text = 4, accent = 5,
            onAccent = 6, muted = 7, pressed = 8)
        assertEquals(0xFF112233.toInt(), copy.overrides.background("а", dynamic.key))
        // Everything the user did not change still comes from the dynamic palette.
        assertEquals(dynamic.key, copy.overrides.background("АБВ", dynamic.key))
        assertEquals(dynamic.text, copy.overrides.content("а", dynamic.text))
        assertEquals(dynamic.accent, copy.overrides.background("↵", dynamic.accent))
        assertEquals(dynamic.special, copy.overrides.background("⌫", dynamic.special))
    }
}
