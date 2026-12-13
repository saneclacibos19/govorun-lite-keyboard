// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hiding the keyboard keeps only the recording the setting covers. */
class BackgroundListeningTest {
    @Test
    fun theSettingAloneNeverKeepsAnIdleKeyboardRecording() {
        assertFalse(keepsRecordingInBackground(backgroundListening = true, capturing = false))
        assertFalse(keepsRecordingInBackground(backgroundListening = false, capturing = true))
        assertTrue(keepsRecordingInBackground(backgroundListening = true, capturing = true))
    }
}
