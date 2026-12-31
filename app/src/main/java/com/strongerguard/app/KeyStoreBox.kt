package com.strongerguard.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.*

/** Master key, sealed by the password (Argon2id) and then by a device-bound Keystore key. */
class KeyStoreBox(context: Context) {
    private val prefs = context.getSharedPreferences("vault", 0)
    val exists get() = prefs.contains("key")

    private fun deviceKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("sg", null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder("sg", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }

    private fun seal(key: SecretKey, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        return c.iv + c.doFinal(data)
    }
    private fun open(key: SecretKey, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
            doFinal(data, 12, data.size - 12)
        }

    fun create(password: CharArray): ByteArray {
        val master = Crypto.random(64)
        val salt = Crypto.random(16)
        val inner = seal(SecretKeySpec(Crypto.argon2(password, salt), "AES"), master)
        prefs.edit().putString("salt", Base64.encodeToString(salt, 0))
            .putString("key", Base64.encodeToString(seal(deviceKey(), inner), 0)).apply()
        return master
    }

    fun unlock(password: CharArray): ByteArray {
        val salt = Base64.decode(prefs.getString("salt", null), 0)
        val inner = open(deviceKey(), Base64.decode(prefs.getString("key", null), 0))
        return open(SecretKeySpec(Crypto.argon2(password, salt), "AES"), inner)
    }
}
