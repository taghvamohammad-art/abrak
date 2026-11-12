package ir.abrak.kid.enforce

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream

/**
 * "Internet off": a VPN that routes everything into a tun device and drops
 * it. This app itself is excluded so it can still reach the server and
 * receive "internet back on". As device owner we set it always-on with
 * lockdown, so the child can't simply disconnect it.
 */
class BlackholeVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTunnel()
            stopSelf()
            return START_NOT_STICKY
        }
        if (tun == null) startTunnel()
        return START_STICKY
    }

    private fun startTunnel() {
        try {
            val b = Builder()
                .setSession("ابرک - اینترنت قطع است")
                .addAddress("10.111.0.1", 32)
                .addAddress("fd00:abcd::1", 128)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .addDnsServer("10.111.0.2")
                .setBlocking(true)
            runCatching { b.addDisallowedApplication(packageName) }
            tun = b.establish()
            val fd = tun ?: return
            reader = Thread {
                // Read and discard so the kernel doesn't back up; nothing is forwarded.
                val buf = ByteArray(32 * 1024)
                FileInputStream(fd.fileDescriptor).use { input ->
                    try {
                        while (!Thread.currentThread().isInterrupted) if (input.read(buf) < 0) break
                    } catch (_: Exception) {
                    }
                }
            }.apply { isDaemon = true; start() }
            Log.i(TAG, "internet blocked")
        } catch (e: Exception) {
            Log.w(TAG, "tunnel: ${e.message}")
        }
    }

    private fun stopTunnel() {
        reader?.interrupt()
        reader = null
        runCatching { tun?.close() }
        tun = null
        Log.i(TAG, "internet restored")
    }

    override fun onRevoke() {
        stopTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AbrakVpn"
        const val ACTION_STOP = "ir.abrak.kid.VPN_STOP"
    }
}
