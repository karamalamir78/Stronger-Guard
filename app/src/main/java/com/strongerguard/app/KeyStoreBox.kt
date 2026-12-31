package com.strongerguard.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.*

/** Device-bound master-key storage with independent password/PIN slots and optional biometric wrapping. */
class KeyStoreBox(context: Context) {
    private val prefs = context.getSharedPreferences("vault", 0)
    val exists get() = prefs.contains("key")
    val hasPin get() = prefs.contains("pin_blob")
    val hasBiometric get() = prefs.contains("bio_blob")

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

    private fun wrapCredential(label: String, credential: CharArray, master: ByteArray) {
        val salt = Crypto.random(16)
        val derived = Crypto.argon2(credential, salt)
        val credentialWrapped = seal(SecretKeySpec(derived, "AES"), master)
        val blob = seal(deviceKey(), credentialWrapped)
        derived.fill(0)
        prefs.edit().putString("${label}_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("${label}_blob", Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }
    private fun unwrapCredential(label: String, credential: CharArray): ByteArray {
        val salt = Base64.decode(prefs.getString("${label}_salt", null), Base64.NO_WRAP)
        val blob = Base64.decode(prefs.getString("${label}_blob", null), Base64.NO_WRAP)
        val derived = Crypto.argon2(credential, salt)
        return try { open(SecretKeySpec(derived, "AES"), open(deviceKey(), blob)) } finally { derived.fill(0) }
    }

    fun create(password: CharArray): ByteArray {
        val master = Crypto.random(64)
        // Preserve the original format for existing installations.
        val salt = Crypto.random(16)
        val derived = Crypto.argon2(password, salt)
        val passwordBlob = seal(SecretKeySpec(derived, "AES"), master)
        derived.fill(0)
        prefs.edit().putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("key", Base64.encodeToString(seal(deviceKey(), inner), Base64.NO_WRAP))
            .putString("password_v2_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("password_v2_blob", Base64.encodeToString(seal(deviceKey(), passwordBlob), Base64.NO_WRAP)).apply()
        return master
    }

    fun setPassword(password: CharArray, master: ByteArray) { wrapCredential("password_v2", password, master) }

    fun unlock(password: CharArray): ByteArray {
        if (prefs.contains("password_v2_blob")) return unwrapCredential("password_v2", password)
        val salt = Base64.decode(prefs.getString("salt", null), Base64.NO_WRAP)
        val inner = open(deviceKey(), Base64.decode(prefs.getString("key", null), Base64.NO_WRAP))
        return open(SecretKeySpec(Crypto.argon2(password, salt), "AES"), inner)
    }

    fun setPin(pin: CharArray, master: ByteArray) {
        require(pin.size in 6..12 && pin.all { it.isDigit() }) { "PIN must contain 6 to 12 digits" }
        wrapCredential("pin", pin, master)
    }
    fun unlockPin(pin: CharArray) = unwrapCredential("pin", pin)
    fun removePin() { prefs.edit().remove("pin_blob").remove("pin_salt").apply() }

    private fun biometricKey(create: Boolean): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("sg_biometric", null) as SecretKey?)?.let { return it }
        if (!create) throw IllegalStateException("Biometric key is not configured")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder("sg_biometric", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationValidityDurationSeconds(-1)
                .setInvalidatedByBiometricEnrollment(true)
                .setKeySize(256).build())
            generateKey()
        }
    }
    fun biometricEncryptCipher(): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, biometricKey(true)) }
    fun saveBiometric(cipher: Cipher, master: ByteArray) {
        val blob = cipher.iv + cipher.doFinal(master)
        prefs.edit().putString("bio_blob", Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }
    fun biometricDecryptCipher(): Cipher {
        val blob = Base64.decode(prefs.getString("bio_blob", null), Base64.NO_WRAP)
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, biometricKey(false), GCMParameterSpec(128, blob, 0, 12))
        }
    }
    fun unlockBiometric(cipher: Cipher): ByteArray {
        val blob = Base64.decode(prefs.getString("bio_blob", null), Base64.NO_WRAP)
        return cipher.doFinal(blob, 12, blob.size - 12)
    }
    fun removeBiometric() {
        prefs.edit().remove("bio_blob").apply()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("sg_biometric") }
    }
}
