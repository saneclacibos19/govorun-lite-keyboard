// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Saved clipboard templates rest on disk sealed with a key the Android Keystore holds, so no other
 * application can read them and the user never types a password. Same primitive as the keyboard's
 * personal dictionary, with its own key: clearing the dictionary must not orphan the templates.
 */
internal object KeyboardTemplateCipher {
    private const val KEY_ALIAS = "govorun_keyboard_templates_v1"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val AAD = "keyboard-templates"
    private val MAGIC = byteArrayOf('G'.code.toByte(), 'T'.code.toByte(), 'B'.code.toByte(), '1'.code.toByte())

    private val key: SecretKey by lazy {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keys.getKey(KEY_ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
        ).run {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    fun seal(plain: ByteArray): ByteArray = guarded {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        if (iv.size != IV_BYTES) throw IOException("Invalid template nonce length")
        MAGIC + iv + cipher.doFinal(plain)
    }

    /** Plain text of [stored], or null when it was not written by [seal]. */
    fun open(stored: ByteArray): ByteArray? {
        if (stored.size < MAGIC.size + IV_BYTES || !stored.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
        return guarded {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, stored, MAGIC.size, IV_BYTES))
            cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
            cipher.doFinal(stored, MAGIC.size + IV_BYTES, stored.size - MAGIC.size - IV_BYTES)
        }
    }

    private inline fun <T> guarded(action: () -> T): T = try {
        action()
    } catch (failure: GeneralSecurityException) {
        throw IOException("Template key unavailable", failure)
    } catch (failure: java.security.ProviderException) {
        throw IOException("Template key unavailable", failure)
    }
}
