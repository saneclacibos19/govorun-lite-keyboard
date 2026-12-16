// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardVibrationStrengthTest {
    @Test
    fun storedStrengthMapsToItsChoice() {
        assertEquals(KeyboardVibrationStrength.MEDIUM, keyboardVibrationStrengthOf("MEDIUM"))
        assertEquals(KeyboardVibrationStrength.WEAK, keyboardVibrationStrengthOf("WEAK"))
        // A setting saved before the rename still selects the same vibration.
        assertEquals(KeyboardVibrationStrength.WEAK, keyboardVibrationStrengthOf("STRONG"))
    }

    @Test
    fun missingOrUnknownStrengthFallsBackToMedium() {
        assertEquals(KeyboardVibrationStrength.MEDIUM, keyboardVibrationStrengthOf(null))
        assertEquals(KeyboardVibrationStrength.MEDIUM, keyboardVibrationStrengthOf("UNKNOWN"))
    }

    @Test
    fun settingsOfferOnlyNormalAndWeak() {
        assertEquals(listOf("Средняя", "Слабая"), KeyboardVibrationStrength.entries.map { it.label })
    }
}
