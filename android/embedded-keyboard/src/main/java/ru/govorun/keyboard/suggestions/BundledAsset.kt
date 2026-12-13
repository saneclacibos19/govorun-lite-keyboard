// SPDX-License-Identifier: MIT
package ru.govorun.keyboard.suggestions

import android.content.res.AssetManager
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Unpacked bundled assets are mapped straight from the APK. The bytes then stay file-backed pages
 * the kernel can drop under pressure instead of a private heap copy only process death would free.
 * A compressed build falls back to the previous heap read, so packaging cannot break loading.
 */
internal fun AssetManager.bundled(name: String): ByteBuffer {
    val path = "keyboard/$name"
    val mapped = try {
        openFd(path).use { descriptor ->
            if (descriptor.declaredLength <= 0) null
            else descriptor.createInputStream().use { stream ->
                stream.channel.map(FileChannel.MapMode.READ_ONLY, descriptor.startOffset, descriptor.declaredLength)
            }
        }
    } catch (_: IOException) {
        null
    }
    return mapped ?: ByteBuffer.wrap(open(path).use { it.readBytes() })
}

/** Copy of a range, leaving the buffer position untouched so read-only views stay shared. */
internal fun ByteBuffer.copyRange(at: Int, size: Int): ByteArray {
    val saved = position()
    position(at)
    val bytes = ByteArray(size)
    get(bytes)
    position(saved)
    return bytes
}
