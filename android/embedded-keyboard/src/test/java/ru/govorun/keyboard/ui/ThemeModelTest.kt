// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.govorun.keyboard.Appearance
import ru.govorun.keyboard.Palette

/** Theme store additions, tone/background precedence and gradient resolution. */
class ThemeModelTest {
    private val base = Palette(
        background = 0xFF336699.toInt(), key = 0xFFCCDDEE.toInt(), special = 0xFF99AABB.toInt(),
        text = 0xFF112233.toInt(), accent = 0xFFAA5500.toInt(), onAccent = 0xFF102030.toInt(),
        muted = 0xFF556677.toInt(), pressed = 0xFF778899.toInt(),
    )
    private val baseEnd = 0xFF335577.toInt()

    @Test
    fun storeRoundTripKeepsNewFields() {
        val theme = UserTheme(
            id = "t1", name = "Моя тема", base = "iris",
            overrides = ThemeOverrides(keys = mapOf("а" to KeyStyle(background = 0xFF112233.toInt()))),
            fontId = "custom", languageKey = LanguageKeyMode.SYMBOL, languageSymbol = "Я",
            background = 0xFF223344.toInt(),
            tone = ThemeTone(hue = 30f, saturation = -0.25f, brightness = 0.5f),
            gradient = ThemeGradient(GradientKind.RADIAL, angle = 60f, centerX = 0.25f, centerY = 0.75f,
                endColor = 0xFF010203.toInt()),
        )
        val json = KeyboardThemeStore.encodeTheme(theme)
        assertEquals(theme, KeyboardThemeStore.decodeThemeValue(json))
        assertTrue(KeyboardThemeStore.validTheme(theme))
    }

    @Test
    fun oldFilesLoadWithInheritedDefaults() {
        val old = JSONObject(
            """{"id":"t0","name":"Старая","base":"ocean","overrides":{"keys":{"а":{"background":-1}}},""" +
                """"fontId":"","languageKey":"DEFAULT","languageSymbol":""}""",
        )
        val theme = KeyboardThemeStore.decodeThemeValue(old)
        assertEquals(
            UserTheme(id = "t0", name = "Старая", base = "ocean",
                overrides = ThemeOverrides(keys = mapOf("а" to KeyStyle(background = -1)))),
            theme,
        )
        assertNull(theme.background)
        assertNull(theme.tone)
        assertNull(theme.gradient)
        assertFalse(theme.suppressGradient)
    }

    @Test
    fun oldSimplifiedFlagIsIgnoredAndNotWrittenBack() {
        val old = JSONObject(
            """{"id":"t7","name":"Упрощённая","base":"iris","simplified":true,"tone":{"hue":20,"saturation":0,"brightness":0}}""",
        )
        val theme = KeyboardThemeStore.decodeThemeValue(old)
        assertEquals(ThemeTone(hue = 20f), theme.tone)
        assertTrue(KeyboardThemeStore.validTheme(theme))
        val encoded = KeyboardThemeStore.encodeTheme(theme)
        assertFalse(encoded.has("simplified"))
        assertTrue(KeyboardThemeStore.decodeThemeValue(encoded).tone == theme.tone)
    }

    @Test
    fun dynamicColorRoleOnlyAppliesToTheDynamicBase() {
        assertTrue(baseUsesDynamicColor("dynamic"))
        assertFalse(baseUsesDynamicColor("flame"))
        assertFalse(baseUsesDynamicColor("mint"))
        assertFalse(baseUsesDynamicColor("user:t1"))
        // A stored theme on the dynamic base is the other case the editor must keep the role row for.
        assertEquals("dynamic", Appearance.resolveBaseTheme("user:t1") { UserTheme(id = "t1", name = "x", base = "dynamic") })
        assertTrue(baseUsesDynamicColor(Appearance.resolveBaseTheme("user:t1") { UserTheme(id = "t1", name = "x", base = "dynamic") }))
        assertFalse(baseUsesDynamicColor(Appearance.resolveBaseTheme("user:t2") { UserTheme(id = "t2", name = "x", base = "flame") }))
    }

    @Test
    fun malformedColourFieldsAreIgnored() {
        val raw = JSONObject(
            """{"id":"t8","name":"Тема","base":"mint","background":"#112233",""" +
                """"gradient":{"kind":"LINEAR","angle":45,"centerX":0.5,"centerY":0.5,"endColor":"#445566"}}""",
        )
        val theme = KeyboardThemeStore.decodeThemeValue(raw)
        assertNull(theme.background)
        assertNull(theme.gradient?.endColor)
        assertTrue(KeyboardThemeStore.validTheme(theme))
    }

    @Test
    fun malformedOptionalFieldsKeepTheTheme() {
        val raw = JSONObject(
            """{"id":"t2","name":"Тема","base":"mint","gradient":{"kind":"spiral","angle":"bad","centerX":4,"centerY":-2},""" +
                """"tone":{"hue":"x"},"background":123}""",
        )
        val theme = KeyboardThemeStore.decodeThemeValue(raw)
        assertEquals(GradientKind.LINEAR, theme.gradient!!.kind)
        assertEquals(DEFAULT_GRADIENT_ANGLE, theme.gradient!!.angle, 0f)
        assertEquals(1f, theme.gradient!!.centerX, 0f)
        assertEquals(0f, theme.gradient!!.centerY, 0f)
        assertEquals(ThemeTone(), theme.tone)
        assertEquals(123, theme.background)
        assertTrue(KeyboardThemeStore.validTheme(theme))
    }

    @Test
    fun nonFiniteToneOrGradientIsRejected() {
        assertFalse(KeyboardThemeStore.validTheme(
            UserTheme(id = "t3", name = "x", base = "mint", tone = ThemeTone(Float.NaN))))
        assertFalse(KeyboardThemeStore.validTheme(
            UserTheme(id = "t4", name = "x", base = "mint", gradient = ThemeGradient(angle = Float.POSITIVE_INFINITY))))
    }

    @Test
    fun toneShiftsEveryBaseColourAndBackgroundWinsForThePanel() {
        val shifted = applyUserTheme(base, null, UserTheme(id = "t", name = "x", base = "mint",
            tone = ThemeTone(hue = 120f, saturation = -0.2f, brightness = 0.1f))).palette
        listOf(
            base.background to shifted.background,
            base.key to shifted.key,
            base.special to shifted.special,
            base.text to shifted.text,
            base.accent to shifted.accent,
            base.onAccent to shifted.onAccent,
            base.muted to shifted.muted,
            base.pressed to shifted.pressed,
        ).forEach { (from, to) ->
            assertEquals(shiftColor(from, 120f, -0.2f, 0.1f), to)
        }
        val withBackground = applyUserTheme(base, null, UserTheme(id = "t", name = "x", base = "mint",
            tone = ThemeTone(hue = 120f), background = 0xFF123456.toInt())).palette
        assertEquals(0xFF123456.toInt(), withBackground.background)
        assertEquals(shiftColor(base.key, 120f, 0f, 0f), withBackground.key)
        assertEquals(base, applyUserTheme(base, null, UserTheme(id = "t", name = "x", base = "mint")).palette)
    }

    @Test
    fun explicitOverridesStayFixedOverToneAndBackground() {
        val overrides = ThemeOverrides(
            groups = mapOf(KeyGroup.LETTERS to KeyStyle(background = 0xFF112233.toInt())),
            keys = mapOf("↵" to KeyStyle(content = 0xFF445566.toInt())),
        )
        val theme = UserTheme(id = "t", name = "x", base = "ocean", overrides = overrides,
            tone = ThemeTone(hue = 60f, brightness = -0.1f), background = 0xFF445566.toInt())
        val resolved = applyUserTheme(base, baseEnd, theme)
        val palette = resolved.palette
        assertEquals(0xFF112233.toInt(), theme.overrides.background("а", palette.key))
        assertEquals(0xFF112233.toInt(), theme.overrides.background("ж", palette.key))
        assertEquals(0xFF445566.toInt(), theme.overrides.content("↵", palette.text))
        // Keys without their own override still follow the toned base palette.
        assertEquals(shiftColor(base.key, 60f, 0f, -0.1f), theme.overrides.background("АБВ", palette.key))
        assertEquals(palette.accent, theme.overrides.background("↵", palette.accent))
    }

    @Test
    fun builtInGradientResolvesToLegacyLook() {
        val gradient = applyUserTheme(base, baseEnd, null).gradient!!
        assertEquals(GradientKind.LINEAR, gradient.kind)
        assertEquals(DEFAULT_GRADIENT_ANGLE, gradient.angle, 0f)
        assertEquals(0.5f, gradient.centerX, 0f)
        assertEquals(0.5f, gradient.centerY, 0f)
        assertEquals(base.background, gradient.start)
        assertEquals(baseEnd, gradient.end)
        assertNull(applyUserTheme(base, null, null).gradient)
    }

    @Test
    fun userGradientKeepsItsOwnShapeEndAndBackground() {
        val theme = UserTheme(id = "t", name = "x", base = "mint",
            background = 0xFFABCDEF.toInt(),
            gradient = ThemeGradient(GradientKind.RADIAL, angle = 60f, centerX = 0.25f, centerY = 0.75f,
                endColor = 0xFF00FF00.toInt()))
        val gradient = applyUserTheme(base, baseEnd, theme).gradient!!
        assertEquals(GradientKind.RADIAL, gradient.kind)
        assertEquals(60f, gradient.angle, 0f)
        assertEquals(0.25f, gradient.centerX, 0f)
        assertEquals(0.75f, gradient.centerY, 0f)
        assertEquals(0xFFABCDEF.toInt(), gradient.start)
        assertEquals(0xFF00FF00.toInt(), gradient.end)
    }

    @Test
    fun nullEndInheritsShiftedBaseEndAndSolidBaseFallsBack() {
        val theme = UserTheme(id = "t", name = "x", base = "iris",
            tone = ThemeTone(hue = 120f), gradient = ThemeGradient(GradientKind.LINEAR, angle = 90f))
        val inherited = applyUserTheme(base, baseEnd, theme)
        val gradient = inherited.gradient!!
        assertEquals(shiftColor(baseEnd, 120f, 0f, 0f), gradient.end)
        assertEquals(inherited.palette.background, gradient.start)
        assertEquals(90f, gradient.angle, 0f)

        val solid = applyUserTheme(base, null, theme)
        assertNotEquals(solid.gradient!!.start, solid.gradient!!.end)
        assertEquals(solid.palette.background, solid.gradient!!.start)
    }

    @Test
    fun backgroundOverrideMovesGradientStartAndKeepsBaseEnd() {
        val theme = UserTheme(id = "t", name = "x", base = "iris",
            background = 0xFF102030.toInt(), gradient = ThemeGradient())
        val gradient = applyUserTheme(base, baseEnd, theme).gradient!!
        assertEquals(0xFF102030.toInt(), gradient.start)
        assertEquals(baseEnd, gradient.end)
    }


    @Test
    fun suppressedGradientDisablesInheritedAndExplicitGradient() {
        val hidden = UserTheme(id = "t5", name = "x", base = "iris", suppressGradient = true,
            gradient = ThemeGradient(GradientKind.LINEAR, angle = 90f, endColor = 0xFF000000.toInt()))
        assertNull(applyUserTheme(base, baseEnd, hidden).gradient)
        val json = KeyboardThemeStore.encodeTheme(hidden)
        assertTrue(KeyboardThemeStore.decodeThemeValue(json).suppressGradient)
        assertTrue(KeyboardThemeStore.validTheme(hidden))
        val solid = UserTheme(id = "t6", name = "x", base = "mint", suppressGradient = true)
        assertNull(applyUserTheme(base, null, solid).gradient)
        assertTrue(applyUserTheme(base, baseEnd, solid.copy(suppressGradient = false)).gradient != null)
    }

    @Test
    fun toneSlidersRoundTripThroughHsv() {
        val target = floatArrayOf(200f, 0.5f, 0.8f)
        val tone = toneForHsv(base.background, target)
        val restored = toneTargetHsv(base.background, tone)
        assertEquals(200f, restored[0], 0.01f)
        assertEquals(0.5f, restored[1], 0.001f)
        assertEquals(0.8f, restored[2], 0.001f)
        assertTrue(kotlin.math.abs(base.background - tone.applyTo(
            shiftColor(base.background, -tone.hue, -tone.saturation, -tone.brightness))) <= 1)
    }

    @Test
    fun colourShiftMatchesKnownHsvValues() {
        assertEquals(0xFF00FF00.toInt(), shiftColor(0xFFFF0000.toInt(), 120f, 0f, 0f))
        assertEquals(0xFFFFFFFF.toInt(), shiftColor(0xFFFF0000.toInt(), 0f, -1f, 0f))
        assertEquals(0xFF800000.toInt(), shiftColor(0xFFFF0000.toInt(), 0f, 0f, -0.5f))
        assertEquals(ThemeTone(), toneForHsv(0xFF336699.toInt(), colorHsv(0xFF336699.toInt())))
    }

    @Test
    fun gradientGeometryFollowsScreenAngles() {
        val right = linearGradientPoints(0f, 100f, 50f)
        assertEquals(0f, right[0], 0.01f)
        assertEquals(25f, right[1], 0.01f)
        assertEquals(100f, right[2], 0.01f)
        assertEquals(25f, right[3], 0.01f)
        val down = linearGradientPoints(90f, 100f, 50f)
        assertEquals(50f, down[0], 0.01f)
        assertEquals(0f, down[1], 0.01f)
        assertEquals(50f, down[2], 0.01f)
        assertEquals(50f, down[3], 0.01f)
        val diagonal = linearGradientPoints(DEFAULT_GRADIENT_ANGLE, 100f, 100f)
        assertEquals(0f, diagonal[0], 0.01f)
        assertEquals(0f, diagonal[1], 0.01f)
        assertEquals(100f, diagonal[2], 0.01f)
        assertEquals(100f, diagonal[3], 0.01f)
        assertEquals(90f, normalizeGradientAngle(450f), 0f)
        assertEquals(270f, normalizeGradientAngle(-90f), 0f)
        assertEquals(Math.hypot(50.0, 25.0).toFloat(), radialGradientRadius(0.5f, 0.5f, 100f, 50f), 0.01f)
    }
}
