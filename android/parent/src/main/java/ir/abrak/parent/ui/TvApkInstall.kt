package ir.abrak.parent.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.Fa
import ir.abrak.parent.ParentApp
import ir.abrak.parent.adb.AdbException
import ir.abrak.parent.adb.AdbKey
import ir.abrak.parent.adb.AdbSession
import ir.abrak.parent.adb.TcpAdbTransport
import ir.abrak.ui.CardBox
import ir.abrak.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * «نصب برنامه روی تلویزیون»: picks an APK on this phone (Shad, say) and
 * installs it on the TV over Wi-Fi, through the TV's adb (port 5555), which
 * the parent opens on the TV in ابرک's parent mode. The new app then waits
 * for the parent's OK in «قوانین اپ‌ها», like any new app.
 */
@Composable
fun TvApkInstallScreen(app: ParentApp, id: String, back: () -> Unit) {
    val details by app.details.collectAsStateWithLifecycle()
    val child = details[id]?.name ?: "تلویزیون"
    val prefs = remember { app.getSharedPreferences("tv_install", 0) }
    var address by remember { mutableStateOf(prefs.getString("address_$id", "").orEmpty()) }
    var file by remember { mutableStateOf<Picked?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(-1f) }
    val scope = rememberCoroutineScope()

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            error = null; done = false
            file = runCatching { withContext(Dispatchers.IO) { picked(app, uri) } }
                .onFailure { error = "فایل خوانده نشد: ${it.message}" }.getOrNull()
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("نصب برنامه روی تلویزیون", back, child)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionTitle("۱. روی تلویزیون")
            CardBox(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "در ابرک ← «حالت والدین» ← رمز ← «گزینه‌های توسعه‌دهنده (ADB)» را روشن کنید. بعد از نصب، همان‌جا دوباره خاموشش کنید.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "این گوشی و تلویزیون باید به یک وای‌فای وصل باشند. آی‌پی تلویزیون: Settings ← Network & Internet ← شبکه‌ی وصل.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        address, { address = it.trim() }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("آی‌پی تلویزیون، مثلاً 192.168.1.50") }, enabled = !busy,
                    )
                }
            }

            SectionTitle("۲. فایل برنامه")
            CardBox(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val f = file
                    if (f == null) {
                        Text("فایل APK برنامه را از حافظه‌ی همین گوشی انتخاب کنید (مثلاً از پوشه‌ی دانلودها).", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(f.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            listOfNotNull(f.pkg, f.version?.let { "نسخه‌ی ${Fa.digits(it)}" }, "${Fa.num((f.size / 1_048_576).toInt().coerceAtLeast(1))} مگابایت")
                                .joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SoftButton(
                        if (f == null) "انتخاب فایل APK" else "انتخاب فایل دیگر",
                        { pick.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*")) },
                        Modifier.fillMaxWidth(), enabled = !busy, color = Palette.Indigo,
                    )
                }
            }

            status?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge)
                if (busy) {
                    if (progress >= 0f) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            error?.let { Text(it, color = Palette.OrangeText, style = MaterialTheme.typography.bodyLarge) }
            if (done) Text(
                "نصب شد. ابرک «${file?.label}» را تا تأیید شما بسته نگه می‌دارد: در صفحه‌ی تلویزیون ← «قوانین اپ‌ها» تأییدش کنید. اگر در صفحه‌ی خانه‌ی تلویزیون نبود، در ابرک تلویزیون ← «برنامه‌های موبایلی» است. «گزینه‌های توسعه‌دهنده (ADB)» را هم روی تلویزیون خاموش کنید.",
                color = Palette.GreenText, style = MaterialTheme.typography.bodyLarge,
            )

            PrimaryButton(
                "نصب روی تلویزیون",
                {
                    val f = file ?: return@PrimaryButton
                    prefs.edit().putString("address_$id", address).apply()
                    busy = true; error = null; done = false; progress = -1f
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                install(app, address, f) { s, p -> status = s; progress = p }
                            }
                            done = true
                            status = null
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "خطای ناشناخته"
                            status = null
                        } finally {
                            busy = false
                        }
                    }
                },
                Modifier.fillMaxWidth(), enabled = !busy && file != null && address.isNotBlank(),
            )
        }
    }
}

private class Picked(val path: File, val label: String, val pkg: String?, val version: String?, val size: Long)

/** Copies the chosen APK into the cache and reads its name and package. */
private fun picked(app: ParentApp, uri: Uri): Picked {
    val name = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: "app.apk"
    val dir = File(app.cacheDir, "tv-apk").apply { deleteRecursively(); mkdirs() }
    val out = File(dir, "app.apk")
    app.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
        ?: throw AdbException("فایل باز نشد")
    @Suppress("DEPRECATION")
    val info = app.packageManager.getPackageArchiveInfo(out.path, 0)
    val ai = info?.applicationInfo?.apply { sourceDir = out.path; publicSourceDir = out.path }
    val label = ai?.let { runCatching { app.packageManager.getApplicationLabel(it).toString() }.getOrNull() } ?: name
    if (info == null) throw AdbException("این فایل یک برنامه‌ی اندروید (APK) سالم نیست")
    return Picked(out, label, info.packageName, info.versionName, out.length())
}

private fun install(app: ParentApp, address: String, f: Picked, report: (String, Float) -> Unit) {
    if (address.isBlank()) throw AdbException("آی‌پی تلویزیون را وارد کنید")
    val host = address.substringBefore(':').trim()
    val port = address.substringAfter(':', "5555").trim().toIntOrNull() ?: 5555
    report("در حال وصل شدن به تلویزیون…", -1f)
    val session = AdbSession(TcpAdbTransport(host, port), AdbKey.load(File(app.filesDir, "adb")))
    session.use { adb ->
        adb.connect { report("روی تلویزیون پنجره‌ی «Allow USB debugging?» آمده: تیک «همیشه» را بزنید و OK", -1f) }
        report("در حال فرستادن و نصب «${f.label}»…", 0f)
        val out = adb.install(f.path.readBytes()) { p -> report("در حال فرستادن و نصب «${f.label}»…", p) }
        if (!out.contains("Success")) {
            throw AdbException(
                when {
                    "INSUFFICIENT_STORAGE" in out -> "فضای تلویزیون کافی نیست"
                    "OLDER_SDK" in out || "MIN_SDK" in out -> "این برنامه با اندروید این تلویزیون سازگار نیست"
                    "NO_MATCHING_ABIS" in out -> "این فایل برای پردازنده‌ی این تلویزیون ساخته نشده؛ نسخه‌ی دیگری (armeabi-v7a یا universal) بگیرید"
                    "UPDATE_INCOMPATIBLE" in out -> "نسخه‌ای از این برنامه با امضای دیگری روی تلویزیون هست؛ اول آن را حذف کنید"
                    "VERSION_DOWNGRADE" in out -> "نسخه‌ی جدیدتری از این برنامه روی تلویزیون نصب است"
                    else -> "نصب نشد: ${out.trim().take(160)}"
                },
            )
        }
    }
    f.path.parentFile?.deleteRecursively()
}
