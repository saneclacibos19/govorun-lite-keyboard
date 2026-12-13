// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.govorun.keyboard.ui.adaptiveSlider
import ru.govorun.keyboard.ui.deletionDragWordAmount

/** The selection the Backspace stroke makes, kept independent of a live editor. */
class DeletionSelectionTest {
    @Test
    fun everyWordAddsOneMoreToADeletion() {
        assertEquals(0, EditorOps.wordDeletionStart("", 1))
        assertEquals(4, EditorOps.wordDeletionStart("one two", 1))
        assertEquals(0, EditorOps.wordDeletionStart("one two", 2))
    }

    @Test
    fun theHorizontalStepKeepsItsOwnSensitivity() {
        val density = 3f
        assertEquals(1.038, deletionDragWordAmount(left = 19 * density, vertical = 0f, density, started = false)!!.toDouble(), 0.01)
        assertEquals(2.808, deletionDragWordAmount(left = 65 * density, vertical = 0f, density, started = true)!!.toDouble(), 0.01)
        assertEquals(0.0, deletionDragWordAmount(left = 5f, vertical = 0f, density, started = true)!!.toDouble(), 0.0)
    }

    @Test
    fun theRestHasThreePresetsPerSide() {
        val width = 1000f
        // ±7 % around the middle: nothing moves.
        assertEquals(0.0, adaptiveSlider(500f, width).toDouble(), 0.0)
        assertEquals(0.0, adaptiveSlider(570f, width).toDouble(), 0.0)
        // Three presets: characters next to the dead zone, 40 % in the middle, the peak at the edge.
        assertEquals(0.15, adaptiveSlider(601f, width).toDouble(), 0.001)
        assertEquals(0.15, adaptiveSlider(650f, width).toDouble(), 0.001)
        assertEquals(0.4, adaptiveSlider(680f, width).toDouble(), 0.001)
        assertEquals(0.4, adaptiveSlider(750f, width).toDouble(), 0.001)
        assertEquals(0.4, adaptiveSlider(800f, width).toDouble(), 0.001)
        assertEquals(1.0, adaptiveSlider(870f, width).toDouble(), 0.001)
        assertEquals(-0.15, adaptiveSlider(350f, width).toDouble(), 0.001)
        assertEquals(-1.0, adaptiveSlider(0f, width).toDouble(), 0.001)
    }

}
