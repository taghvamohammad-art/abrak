package ir.abrak.kid.enforce

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One fresh position for the parent's "where is it now?". Listens to GPS and
 * the network (Wi-Fi / cell) together for up to [timeoutMs]; a fix within
 * 30 m ends it early, otherwise the most accurate one heard wins. With
 * nothing new, a recent last-known position (under 30 minutes) is used.
 */
object Locator {
    @SuppressLint("MissingPermission") // checked by the caller
    suspend fun current(ctx: Context, timeoutMs: Long = 30_000): Location? {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        var best: Location? = null
        val good = CompletableDeferred<Location>()
        val listener = object : LocationListener {
            override fun onLocationChanged(l: Location) {
                val b = best
                if (b == null || l.accuracy < b.accuracy) best = l
                if (l.hasAccuracy() && l.accuracy <= 30f) good.complete(l)
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}

            @Deprecated("Needed below Android 10, where it has no default")
            @Suppress("DEPRECATION")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        withContext(Dispatchers.Main) {
            for (p in providers) runCatching { lm.requestLocationUpdates(p, 1_000L, 0f, listener, Looper.getMainLooper()) }
        }
        try {
            withTimeoutOrNull(timeoutMs) { good.await() }
        } finally {
            withContext(Dispatchers.Main + NonCancellable) { runCatching { lm.removeUpdates(listener) } }
        }
        best?.let { return it }
        val now = System.currentTimeMillis()
        return providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { now - it.time < 30 * 60_000L }
            .minByOrNull { it.accuracy }
    }
}
