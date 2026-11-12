package ir.abrak.core

import java.util.Base64
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

class SignatureException(msg: String) : Exception(msg)

/**
 * Verifies the Ed25519 envelope produced by `abrakctl` (see docs/PROTOCOL.md).
 * BouncyCastle is used because java.security only has Ed25519 from API 33.
 */
object Signed {
    fun decodeKey(b64: String): ByteArray? {
        if (b64.isBlank()) return null
        return try {
            Base64.getDecoder().decode(b64.trim()).takeIf { it.size == 32 }
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** Returns the payload bytes if [env] is signed by one of [publicKeys]. */
    fun verify(env: Envelope, publicKeys: List<ByteArray>): ByteArray {
        if (publicKeys.isEmpty()) throw SignatureException("no public key configured")
        val payload = Base64.getDecoder().decode(env.payload)
        val sig = Base64.getDecoder().decode(env.sig)
        for (k in publicKeys) {
            val s = Ed25519Signer()
            s.init(false, Ed25519PublicKeyParameters(k, 0))
            s.update(payload, 0, payload.size)
            if (s.verifySignature(sig)) return payload
        }
        throw SignatureException("signature verification failed")
    }

    fun verifyJson(text: String, publicKeys: List<ByteArray>): String {
        val env = AbrakJson.decodeFromString(Envelope.serializer(), text)
        return String(verify(env, publicKeys), Charsets.UTF_8)
    }
}
