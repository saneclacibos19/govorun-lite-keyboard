// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.editor

/**
 * Pace of the auto-selection while the finger rests: the hold starts calm and reaches its peak in
 * [RAMP_MS]. How fast it runs at that peak is set by where the finger rests, not by a setting.
 */
internal object AdaptiveDeleteSpeed {
    const val START_MS = 400L
    const val FASTEST_MS = 45L
    /** Time to the peak: the same on every part of the screen, so the ramp keeps its feel. */
    const val RAMP_MS = 1200L

    fun stepMs(elapsedMs: Long): Long {
        val progress = (elapsedMs.toDouble() / RAMP_MS).coerceIn(0.0, 1.0)
        return (START_MS - (START_MS - FASTEST_MS) * progress).toLong().coerceAtLeast(FASTEST_MS)
    }
}
