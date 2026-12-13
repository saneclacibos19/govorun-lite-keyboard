// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException

/**
 * Dictation no field accepted, written down before the process can take it away. Sealed with the
 * same Keystore key as the clipboard templates: an unreadable file is never shown as text.
 */
internal class KeyboardRecoveryJournal private constructor(private val file: AtomicFile) {
    // shortcut: one synchronous write per failed phrase (bounded to 16k); move it off the IME thread
    // only if jank ever shows up in measurements.
    @Synchronized
    fun write(text: String) {
        if (text.isEmpty()) {
            file.delete()
            return
        }
        val bytes = KeyboardTemplateCipher.seal(text.toByteArray(Charsets.UTF_8))
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    @Synchronized
    fun read(): String = try {
        val stored = file.openRead().use { it.readBytes() }
        if (stored.size > MAX_FILE_BYTES) "" else String(KeyboardTemplateCipher.open(stored) ?: return "", Charsets.UTF_8)
    } catch (_: FileNotFoundException) {
        ""
    } catch (_: Exception) {
        // A key that is gone or a file this build cannot open leaves no text rather than broken text.
        ""
    }

    companion object {
        private const val MAX_FILE_BYTES = 64 * 1024
        private var instance: KeyboardRecoveryJournal? = null

        @Synchronized
        fun get(context: Context): KeyboardRecoveryJournal =
            instance ?: KeyboardRecoveryJournal(AtomicFile(File(context.noBackupFilesDir, "dictation-recovery.bin")))
                .also { instance = it }
    }
}
