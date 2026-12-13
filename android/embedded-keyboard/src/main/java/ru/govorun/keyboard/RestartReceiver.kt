// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process

/**
 * Imported settings live on disk; this process caches them. Ending it makes the next keyboard show
 * read the files again. Same app only, so the broadcast needs no permission.
 */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Process.killProcess(Process.myPid())
    }
}
