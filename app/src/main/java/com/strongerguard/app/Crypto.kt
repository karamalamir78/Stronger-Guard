package com.strongerguard.app

import org.bouncycastle.crypto.engines.*
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.modes.SICBlockCipher
import org.bouncycastle.crypto.params.*
import java.io.*
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Crypto {
    const val AES = 0
    const val THREEFISH = 1
    const val PARANOIA = 2
    private val MAGIC = "SG1".toByteArray()
    fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }

    fun argon2(password: CharArray, salt: ByteArray): ByteArray {
        val g = Argon2BytesGenerator()
        g.init(Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withSalt(salt)
            .withMemoryAsKB(65536).withIterations(3).withParallelism(1).build())
        return ByteArray(32).also { g.generateBytes(password, it) }
    }

    private fun hmac(key: ByteArray) = Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(key, "HmacSHA512")) }
    private fun derive(master: ByteArray, salt: ByteArray, label: String) =
        hmac(master).run { update(salt); doFinal(label.toByteArray()) }

    private fun layers(algo: Int, master: ByteArray, salt: ByteArray): List<SICLayer> {
        fun aes() = SICLayer(SICBlockCipher.newInstance(AESEngine.newInstance()), derive(master, salt, "aes").copyOf(32), derive(master, salt, "aes-iv").copyOf(16))
        fun fish() = SICLayer(SICBlockCipher.newInstance(ThreefishEngine(512)), derive(master, salt, "3f"), derive(master, salt, "3f-iv"))
        fun serpent() = SICLayer(SICBlockCipher.newInstance(SerpentEngine()), derive(master, salt, "sp").copyOf(32), derive(master, salt, "sp-iv").copyOf(16))
        return when (algo) {
            AES -> listOf(aes())
            THREEFISH -> listOf(fish())
            PARANOIA -> listOf(aes(), fish(), serpent())
            else -> throw IOException("Unknown algorithm")
        }
    }

    private class SICLayer(val c: org.bouncycastle.crypto.modes.CTRModeCipher, key: ByteArray, iv: ByteArray) {
        init { c.init(true, ParametersWithIV(KeyParameter(key), iv)) }
    }

    private fun pump(input: InputStream, length: Long, block: (ByteArray, Int) -> Unit) {
        val buf = ByteArray(65536)
        var left = length
        while (left > 0) {
            val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (n < 0) break
            block(buf, n)
            left -= n
        }
    }

    fun encrypt(algo: Int, master: ByteArray, input: InputStream, out: OutputStream) {
        val salt = random(16)
        val header = MAGIC + algo.toByte() + salt
        val mac = hmac(derive(master, salt, "mac")).apply { update(header) }
        val layers = layers(algo, master, salt)
        out.write(header)
        pump(input, Long.MAX_VALUE) { buf, n ->
            layers.forEach { it.c.processBytes(buf, 0, n, buf, 0) }
            mac.update(buf, 0, n); out.write(buf, 0, n)
        }
        out.write(mac.doFinal())
    }

    /** Verifies the whole file first, then decrypts it. */
    fun decrypt(master: ByteArray, file: File, out: OutputStream) {
        val body = file.length() - 20 - 64
        if (body < 0) throw IOException("Damaged file")
        val header = ByteArray(20)
        DataInputStream(file.inputStream()).use { s ->
            s.readFully(header)
            val mac = hmac(derive(master, header.copyOfRange(4, 20), "mac")).apply { update(header) }
            pump(s, body) { b, n -> mac.update(b, 0, n) }
            val tag = ByteArray(64).also { s.readFully(it) }
            if (!MessageDigest.isEqual(tag, mac.doFinal())) throw IOException("Integrity check failed")
        }
        val layers = layers(header[3].toInt(), master, header.copyOfRange(4, 20))
        DataInputStream(file.inputStream()).use { s ->
            s.readFully(header)
            pump(s, body) { b, n ->
                layers.asReversed().forEach { it.c.processBytes(b, 0, n, b, 0) }
                out.write(b, 0, n)
            }
        }
    }
}
