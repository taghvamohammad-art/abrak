package ir.abrak.kid

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * True on Android TV / Google TV. The same ابرک runs there with big-screen
 * pages, and any lock (time up, parent's lock, bedtime) covers the whole TV.
 */
fun Context.detectTv(): Boolean {
    val ui = getSystemService(UiModeManager::class.java)?.currentModeType
    return ui == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
}
