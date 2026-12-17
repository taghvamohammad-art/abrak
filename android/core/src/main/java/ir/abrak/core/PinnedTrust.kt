package ir.abrak.core

import java.util.Base64
import okhttp3.OkHttpClient
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Trusts exactly one private CA, identified by the SPKI pin from the signed
 * discovery file ("sha256/<base64>"). The server sends leaf + CA; we take the
 * CA certificate whose public key matches the pin as the only trust anchor
 * and let the platform do normal chain validation. OkHttp's default hostname
 * verifier then checks the IP/DNS SAN.
 */
class PinnedCaTrustManager(private val pin: String) : X509TrustManager {

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
        throw CertificateException("client auth not supported")

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        val ca = chain.firstOrNull { it.basicConstraints >= 0 && spkiPin(it) == pin }
            ?: throw CertificateException("server is not signed by the pinned Abrak CA")
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("abrak-ca", ca)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(ks)
        val tm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        try {
            tm.checkServerTrusted(chain, authType)
        } catch (e: CertificateException) {
            // A device whose clock is wrong (a TV after a power cut, with NTP
            // blocked and automatic time off) fails only on the validity dates,
            // and could then never reach the server that would set its clock.
            // The CA is pinned, so check the signatures and ignore the dates.
            if (!onlyDates(e)) throw e
            val end = chain.indexOf(ca)
            if (end < 1) throw e
            for (i in 0 until end) chain[i].verify(chain[i + 1].publicKey)
            ca.verify(ca.publicKey)
        }
    }

    private fun onlyDates(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is java.security.cert.CertificateExpiredException || t is java.security.cert.CertificateNotYetValidException) return true
            if (t is java.security.cert.CertPathValidatorException &&
                t.reason == java.security.cert.CertPathValidatorException.BasicReason.EXPIRED ||
                t is java.security.cert.CertPathValidatorException &&
                t.reason == java.security.cert.CertPathValidatorException.BasicReason.NOT_YET_VALID
            ) return true
            t = t.cause
        }
        return false
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        fun spkiPin(cert: X509Certificate): String {
            val h = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
            return "sha256/" + Base64.getEncoder().encodeToString(h)
        }
    }
}

object Http {
    /** Plain client for public files (GitHub, jsDelivr) using system trust. */
    val public: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val cache = HashMap<String, OkHttpClient>()

    /** Client that only talks to a server signed by the pinned CA. */
    @Synchronized
    fun pinned(pin: String): OkHttpClient = cache.getOrPut(pin) {
        val tm = PinnedCaTrustManager(pin)
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
        OkHttpClient.Builder()
            .sslSocketFactory(ctx.socketFactory, tm)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
