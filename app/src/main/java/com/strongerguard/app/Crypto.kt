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
    private val MAGIC = "SG1".toByteArray(Charsets.US_ASCII)
    fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }

    fun argon2(password: CharArray, salt: ByteArray): ByteArray {
        val g = Argon2BytesGenerator()
        g.init(Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withSalt(salt)
            .withMemoryAsKB(65536).withIterations(3).withParallelism(1).build())
        return ByteArray(32).also { g.generateBytes(password, it) }
    }

    private fun hmac(key: ByteArray) = Mac.getInstance("HmacSHA512").apply {
        init(SecretKeySpec(key, "HmacSHA512"))
    }

    private fun derive(master: ByteArray, salt: ByteArray, label: String) =
        hmac(master).run { update(salt); doFinal(label.toByteArray(Charsets.US_ASCII)) }

    private fun layers(algo: Int, master: ByteArray, salt: ByteArray): List<SICLayer> {
        fun aes() = SICLayer(SICBlockCipher.newInstance(AESEngine.newInstance()),
            derive(master, salt, "aes").copyOf(32), derive(master, salt, "aes-iv").copyOf(16))
        fun fish() = SICLayer(SICBlockCipher.newInstance(ThreefishEngine(512)),
            derive(master, salt, "3f"), derive(master, salt, "3f-iv").copyOf(64))
        fun serpent() = SICLayer(SICBlockCipher.newInstance(SerpentEngine()),
            derive(master, salt, "sp").copyOf(32), derive(master, salt, "sp-iv").copyOf(16))
        return when (algo) {
            AES -> listOf(aes())
            THREEFISH -> listOf(fish())
            PARANOIA -> listOf(aes(), fish(), serpent())
            else -> throw IOException("Unknown encryption algorithm")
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
            if (n == 0) continue
            block(buf, n)
            left -= n
        }
    }

    fun encrypt(algo: Int, master: ByteArray, input: InputStream, out: OutputStream) {
        val salt = random(16)
        val header = MAGIC + algo.toByte() + salt
        val mac = hmac(derive(master, salt, "mac")).apply { update(header) }
        val ciphers = layers(algo, master, salt)
        out.write(header)
        pump(input, Long.MAX_VALUE) { buf, n ->
            ciphers.forEach { it.c.processBytes(buf, 0, n, buf, 0) }
            mac.update(buf, 0, n)
            out.write(buf, 0, n)
        }
        out.write(mac.doFinal())
        out.flush()
    }

    /** Authenticates the complete ciphertext before writing any plaintext to the destination. */
    fun decrypt(master: ByteArray, file: File, out: OutputStream) {
        val body = file.length() - 20L - 64L
        if (body < 0) throw IOException("Damaged encrypted file")
        val header = ByteArray(20)
        DataInputStream(file.inputStream()).use { stream ->
            stream.readFully(header)
            if (!MessageDigest.isEqual(MAGIC, header.copyOfRange(0, 3)))
                throw IOException("Unrecognized encrypted file")
            val algorithm = header[3].toInt() and 0xff
            if (algorithm !in AES..PARANOIA) throw IOException("Unsupported encryption algorithm")
            val salt = header.copyOfRange(4, 20)
            val mac = hmac(derive(master, salt, "mac")).apply { update(header) }
            pump(stream, body) { bytes, count -> mac.update(bytes, 0, count) }
            val tag = ByteArray(64).also { stream.readFully(it) }
            if (stream.read() != -1) throw IOException("Unexpected trailing data")
            if (!MessageDigest.isEqual(tag, mac.doFinal()))
                throw IOException("Integrity check failed")
        }
        val ciphers = layers(header[3].toInt() and 0xff, master, header.copyOfRange(4, 20))
        DataInputStream(file.inputStream()).use { stream ->
            stream.readFully(header)
            pump(stream, body) { bytes, count ->
                ciphers.asReversed().forEach { it.c.processBytes(bytes, 0, count, bytes, 0) }
                out.write(bytes, 0, count)
            }
        }
        out.flush()
    }
}
