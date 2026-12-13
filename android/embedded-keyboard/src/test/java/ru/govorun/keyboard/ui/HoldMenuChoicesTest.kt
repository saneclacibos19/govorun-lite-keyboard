// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which buttons the hold menu offers after the two switches in "Клавиши и эмодзи". */
class HoldMenuChoicesTest {
    @Test
    fun theSwitchesChooseTheButtons() {
        assertEquals(listOf("Эмодзи", "Сменить язык"), holdChoices(true, true) {}.map { it.label })
        assertEquals(listOf("Эмодзи"), holdChoices(true, false) {}.map { it.label })
        assertEquals(listOf("Сменить язык"), holdChoices(false, true) {}.map { it.label })
        assertEquals(emptyList<String>(), holdChoices(false, false) {}.map { it.label })
    }

    @Test
    fun everyKeptButtonKeepsItsAction() {
        val sent = mutableListOf<String>()
        holdChoices(true, true) { sent += it }.forEach { it.action() }
        assertEquals(listOf("Эмодзи", "Язык"), sent)
    }
}
