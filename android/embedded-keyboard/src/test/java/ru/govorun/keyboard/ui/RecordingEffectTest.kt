// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.govorun.keyboard.Palette
import ru.govorun.keyboard.VoicePhase
import java.lang.reflect.Proxy
import kotlin.math.abs

/** The equalizer option: stored keys stay readable, bars move, and their colour follows the theme. */
class RecordingEffectTest {
    @Test
    fun storedKeysKeepTheOldEffectValues() {
        assertEquals("bird", RecordingEffect.OFF.key)
        assertEquals("haze", RecordingEffect.WEAK.key)
        assertEquals("bright", RecordingEffect.MAXIMUM.key)
        assertEquals("equalizer", RecordingEffect.EQUALIZER.key)
        assertEquals("Эквалайзер", RecordingEffect.EQUALIZER.label)
    }

    @Test
    fun recordingEffectReadsStoredKeysAndKeepsTheDefault() {
        assertEquals(RecordingEffect.MAXIMUM, prefsReturning(null).recordingEffect())
        assertEquals(RecordingEffect.OFF, prefsReturning("bird").recordingEffect())
        assertEquals(RecordingEffect.WEAK, prefsReturning("haze").recordingEffect())
        assertEquals(RecordingEffect.MAXIMUM, prefsReturning("bright").recordingEffect())
        assertEquals(RecordingEffect.EQUALIZER, prefsReturning("equalizer").recordingEffect())
        assertEquals(RecordingEffect.MAXIMUM, prefsReturning("unknown").recordingEffect())
    }

    @Test
    fun compactBarsFitTheFreeWidthBetweenNeighbours() {
        val d = 3f
        val cases = mapOf(
            96f to 15,   // 360 dp keyboard, centre slot between the 48 dp neighbours
            80f to 13,   // 320 dp keyboard
            45.6f to 7,  // 248 dp floating dock slot
            48f to 7,    // 56 dp collapsed floating dock
            20f to 3,    // very narrow header
        )
        for ((width, expected) in cases) {
            val count = equalizerBarCount(width * d, d)
            assertEquals("width=$width", expected, count)
            assertEquals(1, count % 2)
            val span = count * EQUALIZER_BAR_WIDTH_DP + (count - 1) * EQUALIZER_BAR_GAP_DP
            assertTrue("width=$width span=$span", span <= width + 0.001f)
        }
    }

    @Test
    fun equalizerIsMirrorSymmetricAroundTheCentre() {
        val heights = equalizerBars(15, phase = 1.1f, level = .5f)
        for (i in 0 until 7) assertEquals(heights[i], heights[14 - i], 0.0001f)
        assertTrue(heights[7] > heights[0])
    }

    @Test
    fun equalizerBarsStayInRangeAndMove() {
        val still = equalizerBars(14, phase = 0f, level = 0f)
        val later = equalizerBars(14, phase = 1.7f, level = 0f)
        assertEquals(14, still.size)
        assertTrue(still.all { it in .02f..1f })
        assertTrue(later.all { it in .02f..1f })
        assertTrue(still.zip(later).any { (a, b) -> abs(a - b) > .02f })
        assertTrue(still.distinct().size > 1)
    }

    @Test
    fun levelRaisesEveryBar() {
        val quiet = equalizerBars(7, phase = 2.1f, level = 0f)
        val loud = equalizerBars(7, phase = 2.1f, level = 1f)
        assertTrue(quiet.indices.all { loud[it] >= quiet[it] })
        assertTrue(quiet.indices.any { loud[it] > quiet[it] })
        assertFalse(quiet.contentEquals(loud))
    }

    @Test
    fun silenceKeepsOnlySmallIdleBars() {
        val quiet = equalizerBars(9, phase = 1.3f, level = 0f)
        val loud = equalizerBars(9, phase = 1.3f, level = 1f)
        assertTrue(quiet.all { it <= EQUALIZER_IDLE_LEVEL + 0.0001f })
        assertTrue(loud.max() > quiet.max() * 3f)
    }

    @Test
    fun voiceSmoothingAttacksFasterThanItReleases() {
        val attack = smoothVoiceLevel(0f, 1f, 60L)
        val release = 1f - smoothVoiceLevel(1f, 0f, 60L)
        assertTrue(attack > release)
        assertEquals(0f, smoothVoiceLevel(0f, 1f, 0L), 0f)
        assertTrue(smoothVoiceLevel(0f, 1f, 1_000L) > .99f)
        assertTrue(smoothVoiceLevel(1f, 0f, 1_000L) < .05f)
        assertTrue(smoothVoiceLevel(-1f, 2f, 30L) in 0f..1f)
    }

    @Test
    fun equalizerHidesWhileTheToolsMenuIsOpenAndReturnsAfterItCloses() {
        assertTrue(showRecordingWave(RecordingEffect.EQUALIZER, VoicePhase.LISTENING, false, true, false))
        assertFalse(showRecordingWave(RecordingEffect.EQUALIZER, VoicePhase.LISTENING, false, true, true))
        assertTrue(showRecordingWave(RecordingEffect.EQUALIZER, VoicePhase.LISTENING, false, true, false))
        assertFalse(showRecordingWave(RecordingEffect.EQUALIZER, VoicePhase.READY, false, false, false))
        // Other recording effects keep their behaviour while the menu is open.
        assertTrue(showRecordingWave(RecordingEffect.MAXIMUM, VoicePhase.LISTENING, false, true, true))
        assertFalse(showRecordingWave(RecordingEffect.OFF, VoicePhase.LISTENING, false, true, true))
    }

    @Test
    fun recordingAccentFollowsACustomEnter() {
        val palette = Palette(
            background = 0xFFF0F0F0.toInt(), key = 0xFFFFFFFF.toInt(), special = 0xFFE0E0E0.toInt(),
            text = 0xFF202020.toInt(), accent = 0xFF112233.toInt(), onAccent = 0xFF000000.toInt(),
            muted = 0xFF666666.toInt(), pressed = 0xFFCCCCCC.toInt(),
        )
        assertEquals(palette.accent, recordingAccent(null, palette))
        assertEquals(palette.accent, recordingAccent(ThemeOverrides.EMPTY, palette))
        val key = ThemeOverrides(keys = mapOf("↵" to KeyStyle(background = 0xFFAA5500.toInt())))
        assertEquals(0xFFAA5500.toInt(), recordingAccent(key, palette))
        val group = ThemeOverrides(groups = mapOf(KeyGroup.ENTER to KeyStyle(background = 0xFF00AA55.toInt())))
        assertEquals(0xFF00AA55.toInt(), recordingAccent(group, palette))
    }

    private fun prefsReturning(value: String?): SharedPreferences =
        Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getString" -> value
                "equals" -> false
                "hashCode" -> 0
                "toString" -> "fake prefs"
                else -> error("unexpected SharedPreferences call: ${method.name}")
            }
        } as SharedPreferences
}
