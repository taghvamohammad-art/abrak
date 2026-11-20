package ir.abrak.parent.adb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import ir.abrak.parent.ParentApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * Installs and sets up ابرک on the child's phone through a USB cable from
 * this phone, step by step:
 *  connect → "Allow USB debugging" → check the phone → download ابرک →
 *  install → permissions → pair with the child → device owner (full mode).
 *
 * Device owner is last on purpose: once ابرک is owner it switches developer
 * options off, which ends this adb connection.
 */
class UsbInstaller(
    private val app: ParentApp,
    private val childId: String,
    /** A TV: installed over the network ([run]'s address) instead of the cable. */
    private val tv: Boolean = false,
) {
    private val thing = if (tv) "تلویزیون" else "گوشی کودک"


    enum class Step(val title: String) {
        CONNECT("وصل شدن"),
        APPROVE("اجازه روی دستگاه"),
        CHECK("بررسی دستگاه"),
        DOWNLOAD("دریافت ابرک"),
        INSTALL("نصب ابرک"),
        PERMISSIONS("دادن دسترسی‌ها"),
        PAIR("اتصال به خانواده"),
        OWNER("حالت کامل (مدیر دستگاه)"),
    }

    data class Progress(
        val current: Step? = null,
        val done: Set<Step> = emptySet(),
        /** Short live hint under the current step ("روی گوشی کودک «اجازه» را بزنید"…). */
        val hint: String = "",
        val fraction: Float = -1f,
        val error: String? = null,
        val finished: Boolean = false,
        /** Finished, but ابرک stayed in light mode (device owner refused). */
        val lightOnly: Boolean = false,
    )

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress

    private fun begin(step: Step, hint: String = "") {
        _progress.value = _progress.value.copy(current = step, hint = hint, fraction = -1f, error = null)
    }

    private fun hint(text: String, fraction: Float = -1f) {
        _progress.value = _progress.value.copy(hint = text, fraction = fraction)
    }

    private fun complete(step: Step) {
        _progress.value = _progress.value.copy(done = _progress.value.done + step, hint = "", fraction = -1f)
    }

    /**
     * Runs every step; on failure leaves [Progress.error] set and returns.
     * [tvAddress]: "192.168.1.20" or "192.168.1.20:5555", for a TV.
     */
    suspend fun run(pin: String, tvAddress: String? = null) = withContext(Dispatchers.IO) {
        _progress.value = Progress()
        try {
            steps(pin, tvAddress)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _progress.value = _progress.value.copy(error = e.message ?: "خطای ناشناخته")
        }
    }

    private suspend fun steps(pin: String, tvAddress: String?) {
        val ctx: Context = app
        val transport: AdbTransport = if (tv) {
            if (tvAddress.isNullOrBlank()) throw AdbException("آی‌پی تلویزیون را وارد کنید")
            val host = tvAddress.substringBefore(':').trim()
            val port = tvAddress.substringAfter(':', "5555").trim().toIntOrNull() ?: 5555
            begin(Step.CONNECT, "در حال وصل شدن به $host")
            TcpAdbTransport(host, port)
        } else {
            val usb = ctx.getSystemService(UsbManager::class.java) ?: throw AdbException("این گوشی از USB میزبان (OTG) پشتیبانی نمی‌کند")
            begin(Step.CONNECT, "کابل را به هر دو گوشی بزنید")
            val device = findDevice(usb)
            if (!usb.hasPermission(device) && !askPermission(ctx, usb, device)) {
                throw AdbException("اجازه‌ی دسترسی به USB داده نشد")
            }
            UsbAdbTransport(usb, device)
        }
        val session = AdbSession(transport, AdbKey.load(File(ctx.filesDir, "adb")))
        complete(Step.CONNECT)

        session.use { adb ->
            begin(Step.APPROVE, "اگر روی $thing پنجره‌ی «Allow USB debugging?» آمد، تیک «همیشه» را بزنید و «اجازه» (OK) را بزنید")
            adb.connect { hint("روی $thing «اجازه» را بزنید (تیک «همیشه» را هم بزنید)") }
            complete(Step.APPROVE)

            begin(Step.CHECK)
            val sdk = adb.shell("getprop ro.build.version.sdk").trim().toIntOrNull() ?: 0
            if (sdk in 1..25) throw AdbException("اندروید $thing قدیمی است؛ ابرک اندروید ۸ یا بالاتر لازم دارد")
            // "User 0: admin=pkg/.Receiver,DeviceOwner" (Android 10+; older ones print usage).
            val owner = Regex("""admin=([\w.]+)/\S*DeviceOwner""").find(adb.shell("dpm list-owners"))?.groupValues?.get(1)
            val ownedByUs = owner == KID_PACKAGE
            if (owner != null && !ownedByUs) {
                throw AdbException("یک برنامه‌ی مدیریت دیگر روی $thing فعال است؛ اول آن را بردارید")
            }
            val accounts = countAccounts(adb.shell("dumpsys account", 20_000))
            val users = adb.shell("pm list users").lines().count { it.contains("UserInfo{") }
            val wasInstalled = adb.shell("pm list packages $KID_PACKAGE").lines().any { it.trim() == "package:$KID_PACKAGE" }
            complete(Step.CHECK)

            begin(Step.DOWNLOAD, "در حال گرفتن آخرین نسخه")
            val rel = app.updater.latest(KID_PACKAGE) ?: throw AdbException("نسخه‌ی ابرک پیدا نشد؛ اتصال اینترنت را بررسی کنید")
            val apk = app.updater.downloadFull(rel)
            complete(Step.DOWNLOAD)

            begin(Step.INSTALL)
            val out = adb.install(apk) { hint("در حال نصب…", it) }
            if (!out.contains("Success")) throw AdbException("نصب نشد: ${out.trim().take(160)}")
            complete(Step.INSTALL)

            begin(Step.PERMISSIONS)
            for (cmd in listOf(
                "appops set $KID_PACKAGE GET_USAGE_STATS allow",
                "appops set $KID_PACKAGE SYSTEM_ALERT_WINDOW allow",
                "dumpsys deviceidle whitelist +$KID_PACKAGE",
                "pm grant $KID_PACKAGE android.permission.POST_NOTIFICATIONS",
            )) runCatching { adb.shell(cmd) }
            complete(Step.PERMISSIONS)

            begin(Step.PAIR, "در حال ساختن کد اتصال")
            val before = app.call { it.child(childId) }.devices.map { it.id }.toSet()
            // Second run (e.g. after removing accounts for full mode): ابرک is
            // already connected to this child, so only device owner is left.
            if (wasInstalled && before.isNotEmpty()) {
                complete(Step.PAIR)
            } else {
                val code = app.call { it.pairing(childId) }.code
                adb.shell(
                    "am start -n $KID_PACKAGE/.ui.MainActivity" +
                        " --es abrak_code ${code.filter { it.isLetterOrDigit() }}" +
                        " --es abrak_pin ${pin.filter { it.isDigit() }}",
                )
                hint("ابرک روی $thing باز شد؛ صبر کنید")
                var paired = false
                for (i in 0 until 45) {
                    delay(2_000)
                    val now = runCatching { app.call { it.child(childId) }.devices.map { it.id } }.getOrNull() ?: continue
                    if (now.any { it !in before }) { paired = true; break }
            }
            if (!paired) throw AdbException("ابرک روی $thing به خانواده وصل نشد. اگر ابرک قبلاً به خانواده‌ی دیگری وصل بوده، اول آن را جدا کنید و دوباره امتحان کنید")
            complete(Step.PAIR)
            }
            runCatching { app.loadChild(childId) }

            begin(Step.OWNER)
            if (ownedByUs) {
                complete(Step.OWNER)
                _progress.value = _progress.value.copy(current = null, finished = true)
                return
            }
            if (accounts > 0 || users > 1) {
                // Android refuses device owner while any account (Google,
                // Samsung, Xiaomi…) or a second user exists on the phone.
                _progress.value = _progress.value.copy(
                    current = null, finished = true, lightOnly = true,
                    hint = if (users > 1) "$thing کاربر دوم یا «فضای دوم» دارد؛ برای حالت کامل اول آن را حذف کنید"
                    else if (tv) "روی تلویزیون حساب (گوگل، سونی…) هست؛ برای حالت کامل از Settings ← Accounts & sign-in همه را بردارید و دوباره «نصب روی تلویزیون» را بزنید"
                    else "روی گوشی کودک حساب (گوگل، سامسونگ، شیائومی…) هست؛ برای حالت کامل همه‌ی حساب‌ها را از تنظیمات حذف کنید و دوباره «نصب با کابل» را بزنید",
                )
                return
            }
            val dpm = runCatching { adb.shell("dpm set-device-owner $KID_PACKAGE/.admin.AbrakAdminReceiver", 30_000) }
            val text = dpm.getOrNull().orEmpty()
            // The connection may drop right after success: ابرک switches
            // developer options off the moment it becomes owner.
            val ok = text.contains("Success") || (dpm.isFailure && text.isEmpty())
            if (!ok) {
                _progress.value = _progress.value.copy(
                    current = null, finished = true, lightOnly = true,
                    hint = "حالت کامل فعال نشد: ${text.trim().lineSequence().lastOrNull { it.isNotBlank() }?.take(160) ?: "خطای ناشناخته"}",
                )
                return
            }
            complete(Step.OWNER)
            _progress.value = _progress.value.copy(current = null, finished = true)
        }
    }

    /** The child's phone on the cable, with an adb interface. */
    private suspend fun findDevice(usb: UsbManager): UsbDevice {
        repeat(30) {
            usb.deviceList.values.firstOrNull { it.adbInterface() != null }?.let { return it }
            if (it == 3) hint("گوشی کودک پیدا نشد. «اشکال‌زدایی USB» را روشن کنید و کابل را دوباره بزنید")
            delay(1_000)
        }
        throw AdbException(
            if (usb.deviceList.isEmpty()) "گوشی کودک پیدا نشد. کابل OTG را بررسی کنید (سمت این گوشی باید OTG باشد)"
            else "گوشی کودک وصل است ولی «اشکال‌زدایی USB» روشن نیست",
        )
    }

    private suspend fun askPermission(ctx: Context, usb: UsbManager, device: UsbDevice): Boolean =
        suspendCancellableCoroutine { cont ->
            val action = ctx.packageName + ".USB_PERMISSION"
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    runCatching { ctx.unregisterReceiver(this) }
                    if (cont.isActive) cont.resume(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                }
            }
            ContextCompat.registerReceiver(ctx, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            cont.invokeOnCancellation { runCatching { ctx.unregisterReceiver(receiver) } }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(ctx, 0, Intent(action).setPackage(ctx.packageName), flags)
            usb.requestPermission(device, pi)
        }

    companion object {
        const val KID_PACKAGE = "ir.abrak.kid"

        /** "Accounts: 2" in `dumpsys account`; 0 when the line is missing. */
        fun countAccounts(dump: String): Int =
            Regex("""Accounts:\s*(\d+)""").find(dump)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }
}
