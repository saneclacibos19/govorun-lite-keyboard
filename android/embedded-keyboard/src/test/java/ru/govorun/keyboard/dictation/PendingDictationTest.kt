// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.dictation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dictation kept while the keyboard was away may only be placed in a plain text field it can reach. */
class PendingDictationTest {
    private fun places(
        recording: Boolean = false,
        visible: Boolean = true,
        password: Boolean = false,
        privateMode: Boolean = false,
        textField: Boolean = true,
        connected: Boolean = true,
    ) = placesPendingDictation(recording, visible, password, privateMode, textField, connected)

    @Test
    fun aPlainTextFieldOnScreenTakesIt() {
        assertTrue(places())
    }

    @Test
    fun aRunningRecordingStillOwnsTheText() {
        assertFalse(places(recording = true))
    }

    @Test
    fun secretsNeverReceiveIt() {
        assertFalse(places(password = true))
        assertFalse(places(privateMode = true))
    }

    @Test
    fun itWaitsForAFieldThatCanAcceptText() {
        assertFalse(places(visible = false))
        assertFalse(places(textField = false))
        assertFalse(places(connected = false))
    }
}
