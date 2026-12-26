package com.filex.app.core.net

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals saved server passwords with a key kept in the phone's secure hardware (Android Keystore): the key can't be
 * read out, so a copy of filex's files is useless anywhere else.
 */
internal object Secrets {
    private const val ALIAS = "filex-servers"

    /** Synchronized: two first uses at once must not each make (and overwrite) the key. */
    @Synchronized
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    /** "" stays "" (nothing to hide); anything else becomes base64(iv length, iv, ciphertext). */
    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = byteArrayOf(c.iv.size.toByte()) + c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP)
    }

    /** null when it can't be opened (the key is gone): the password is asked for again. */
    fun open(sealed: String): String? {
        if (sealed.isEmpty()) return ""
        return runCatching {
            val b = android.util.Base64.decode(sealed, android.util.Base64.NO_WRAP)
            val n = b[0].toInt()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b.copyOfRange(1, 1 + n)))
            String(c.doFinal(b.copyOfRange(1 + n, b.size)), Charsets.UTF_8)
        }.getOrNull()
    }
}
