import com.strongerguard.app.Crypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.*

class CryptoTest {
    private fun encrypted(algo: Int, key: ByteArray, data: ByteArray): File {
        val f = File.createTempFile("sgt", null)
        f.outputStream().use { Crypto.encrypt(algo, key, data.inputStream(), it) }
        return f
    }

    @Test fun roundTripAllAlgorithms() {
        val key = Crypto.random(64)
        val data = Crypto.random(200_000)
        for (algo in 0..2) {
            val f = encrypted(algo, key, data)
            try {
                val out = ByteArrayOutputStream()
                Crypto.decrypt(key, f, out)
                assertArrayEquals(data, out.toByteArray())
            } finally { f.delete() }
        }
    }

    @Test fun emptyFileRoundTrip() {
        val key = Crypto.random(64)
        for (algo in 0..2) {
            val f = encrypted(algo, key, ByteArray(0))
            try {
                val out = ByteArrayOutputStream()
                Crypto.decrypt(key, f, out)
                assertArrayEquals(ByteArray(0), out.toByteArray())
            } finally { f.delete() }
        }
    }

    @Test fun tamperedCiphertextIsRejectedBeforePlaintextIsWritten() {
        val key = Crypto.random(64)
        val f = encrypted(Crypto.AES, key, Crypto.random(4096))
        try {
            val bytes = f.readBytes()
            bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0x40).toByte()
            f.writeBytes(bytes)
            val out = ByteArrayOutputStream()
            val failed = runCatching { Crypto.decrypt(key, f, out) }.isFailure
            assertTrue("Tampered ciphertext must fail authentication", failed)
            assertTrue("Unauthenticated plaintext must never be released", out.size() == 0)
        } finally { f.delete() }
    }

    @Test fun truncatedFileIsRejected() {
        val key = Crypto.random(64)
        val f = encrypted(Crypto.THREEFISH, key, Crypto.random(4096))
        try {
            f.writeBytes(f.readBytes().copyOf(24))
            val out = ByteArrayOutputStream()
            assertTrue(runCatching { Crypto.decrypt(key, f, out) }.isFailure)
            assertTrue(out.size() == 0)
        } finally { f.delete() }
    }
}
