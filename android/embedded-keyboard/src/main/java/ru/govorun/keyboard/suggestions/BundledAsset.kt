// SPDX-License-Identifier: MIT
package ru.govorun.keyboard.suggestions

import android.content.res.AssetManager
import android.util.Log
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Asset bytes mapped straight from the APK. The pages stay file-backed, so the kernel can drop them
 * under pressure instead of keeping a private heap copy only process death would free. An entry that
 * is packed compressed cannot be mapped and falls back to the previous heap read.
 */
internal fun AssetManager.bundled(name: String): ByteBuffer =
    mapped(name) ?: ByteBuffer.wrap(open("keyboard/$name").use { it.readBytes() })

/** The APK entry mapped as one read-only buffer, or null when it is compressed or absent. */
internal fun AssetManager.mapped(name: String): MappedByteBuffer? = try {
    openFd("keyboard/$name").use { descriptor ->
        if (descriptor.declaredLength <= 0) null
        else descriptor.createInputStream().use { stream ->
            stream.channel.map(FileChannel.MapMode.READ_ONLY, descriptor.startOffset, descriptor.declaredLength)
        }
    }
} catch (error: IOException) {
    // Usually a compressed entry: the whole point of noCompress is that this line never runs.
    Log.i("GovorunDictionary", "Asset keyboard/$name is not packed uncompressed and cannot be mapped", error)
    null
}

/** Copy of a range read from a private view, so no shared buffer position is ever touched. */
internal fun ByteBuffer.copyRange(at: Int, size: Int): ByteArray {
    val view = duplicate()
    view.position(at)
    return ByteArray(size).also { view.get(it) }
}
