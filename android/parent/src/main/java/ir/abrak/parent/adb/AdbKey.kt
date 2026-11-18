package ir.abrak.parent.adb

import android.util.Base64
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * کودک‌بان's own adb key (RSA 2048), kept in the app's files so the child's
 * phone remembers it after "Always allow". Signs the phone's AUTH token the
 * way adb does and writes the public key in adb's format.
 */
class AdbKey private constructor(private val pair: KeyPair) {

    /** RSA-sign the 20-byte token as if it were a SHA-1 digest (PKCS#1 v1.5). */
    fun sign(token: ByteArray): ByteArray {
        val c = Cipher.getInstance("RSA/ECB/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, pair.private)
        c.update(SIGNATURE_PADDING)
        return c.doFinal(token)
    }

    /** adb's public key: base64 of its little-endian RSAPublicKey struct, then " name", NUL-terminated. */
    fun publicKeyPayload(name: String): ByteArray {
        val pub = pair.public as RSAPublicKey
        val words = 64 // 2048 bits
        val n = pub.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32.subtract(n.mod(r32).modInverse(r32)).toLong()
        val rr = BigInteger.ONE.shiftLeft(words * 32).pow(2).mod(n)
        val buf = ByteBuffer.allocate(4 + 4 + words * 4 + words * 4 + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(words)
        buf.putInt(n0inv.toInt())
        putWords(buf, n, words)
        putWords(buf, rr, words)
        buf.putInt(pub.publicExponent.toInt())
        val b64 = Base64.encodeToString(buf.array(), Base64.NO_WRAP)
        return ("$b64 $name").toByteArray() + byteArrayOf(0)
    }

    private fun putWords(buf: ByteBuffer, v: BigInteger, words: Int) {
        var x = v
        val mask = BigInteger.valueOf(0xFFFFFFFFL)
        repeat(words) {
            buf.putInt(x.and(mask).toLong().toInt())
            x = x.shiftRight(32)
        }
    }

    companion object {
        // 0x00 0x01, FF padding, 0x00, then the SHA-1 DigestInfo header; the token follows.
        private val SIGNATURE_PADDING: ByteArray = run {
            val digestInfo = intArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)
            val total = 256 - 20
            val out = ByteArray(total)
            out[0] = 0
            out[1] = 1
            val ffEnd = total - digestInfo.size - 1
            for (i in 2 until ffEnd) out[i] = 0xFF.toByte()
            out[ffEnd] = 0
            for (i in digestInfo.indices) out[ffEnd + 1 + i] = digestInfo[i].toByte()
            out
        }

        /** Loads the key from [dir], making one the first time. */
        fun load(dir: File): AdbKey {
            val priv = File(dir, "adbkey")
            val pub = File(dir, "adbkey.pub")
            if (priv.exists() && pub.exists()) {
                runCatching {
                    val kf = KeyFactory.getInstance("RSA")
                    return AdbKey(
                        KeyPair(
                            kf.generatePublic(X509EncodedKeySpec(pub.readBytes())),
                            kf.generatePrivate(PKCS8EncodedKeySpec(priv.readBytes())),
                        ),
                    )
                }
            }
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            dir.mkdirs()
            priv.writeBytes(kp.private.encoded)
            pub.writeBytes(kp.public.encoded)
            return AdbKey(kp)
        }
    }
}
