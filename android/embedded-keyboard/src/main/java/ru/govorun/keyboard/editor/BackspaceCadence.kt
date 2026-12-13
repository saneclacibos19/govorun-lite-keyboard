// SPDX-License-Identifier: MIT
package ru.govorun.keyboard.editor

/** Hold-only pace: one character per step, never accelerated. */
internal object BackspaceCadence {
    const val START_DELAY = 400L
    /** Quick, but steady. */
    const val STEADY_INTERVAL = 50L
}
