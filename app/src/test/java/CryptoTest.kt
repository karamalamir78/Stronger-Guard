import com.strongerguard.app.Crypto
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.*

class CryptoTest {
    @Test fun roundTrip() {
        val key = Crypto.random(64)
        val data = Crypto.random(200_000)
        for (algo in 0..2) {
            val f = File.createTempFile("sgt", null)
            f.outputStream().use { Crypto.encrypt(algo, key, data.inputStream(), it) }
            val out = ByteArrayOutputStream()
            Crypto.decrypt(key, f, out)
            assertArrayEquals(data, out.toByteArray())
            f.delete()
        }
    }
}
