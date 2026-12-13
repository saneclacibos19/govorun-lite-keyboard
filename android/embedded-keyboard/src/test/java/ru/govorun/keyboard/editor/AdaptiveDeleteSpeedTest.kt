// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Ускоренное удаление": a hold that ramps to its peak; the place of the finger sets the pace. */
class AdaptiveDeleteSpeedTest {
    @Test
    fun theHoldStartsCalmAndReachesThePeakInTheSameTime() {
        assertEquals(AdaptiveDeleteSpeed.START_MS, AdaptiveDeleteSpeed.stepMs(0))
        assertEquals(222, AdaptiveDeleteSpeed.stepMs(AdaptiveDeleteSpeed.RAMP_MS / 2))
        assertEquals(AdaptiveDeleteSpeed.FASTEST_MS, AdaptiveDeleteSpeed.stepMs(AdaptiveDeleteSpeed.RAMP_MS))
        assertEquals(AdaptiveDeleteSpeed.FASTEST_MS, AdaptiveDeleteSpeed.stepMs(10_000))
    }

    @Test
    fun theStepOnlyGetsShorter() {
        val steps = (0..AdaptiveDeleteSpeed.RAMP_MS step 50).map { AdaptiveDeleteSpeed.stepMs(it) }
        assertTrue(steps.zipWithNext().all { (earlier, later) -> later <= earlier })
        assertEquals(AdaptiveDeleteSpeed.FASTEST_MS, steps.last())
    }
}
