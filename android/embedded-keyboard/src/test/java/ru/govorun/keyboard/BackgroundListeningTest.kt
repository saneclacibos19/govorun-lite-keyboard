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

    @Test
    fun aStartingRecordingIsKeptOnlyWhenBackgroundListeningIsOn() {
        assertTrue(keepsRecordingInBackground(backgroundListening = true, capturing = false, connecting = true))
        assertFalse(keepsRecordingInBackground(backgroundListening = false, capturing = false, connecting = true))
        assertFalse(keepsRecordingInBackground(backgroundListening = true, capturing = false, connecting = false))
    }
}
