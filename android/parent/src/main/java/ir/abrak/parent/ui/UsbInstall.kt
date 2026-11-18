package ir.abrak.parent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.Fa
import ir.abrak.parent.ParentApp
import ir.abrak.parent.adb.UsbInstaller
import ir.abrak.ui.CardBox
import ir.abrak.ui.Palette
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * «نصب با کابل»: what to do by hand on the child's phone, then one button that
 * installs and connects ابرک over the cable (see [UsbInstaller]).
 */
@Composable
fun UsbInstallScreen(app: ParentApp, id: String, back: () -> Unit) {
    val details by app.details.collectAsStateWithLifecycle()
    val child = details[id]?.name ?: "کودک"
    val installer = remember(id) { UsbInstaller(app, id) }
    val p by installer.progress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var pin by remember { mutableStateOf("") }
    val running = job?.isActive == true && !p.finished && p.error == null

    Column(Modifier.fillMaxSize()) {
        TopBar("نصب ابرک با کابل", back, "گوشی $child")
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (p.current == null && !p.finished && p.error == null) {
                SectionTitle("قبل از شروع، روی گوشی کودک")
                CardBox(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Instruction(1, "حساب‌ها را حذف کنید", "تنظیمات ← حساب‌ها: حساب گوگل و حساب سازنده (سامسونگ، شیائومی…) را بردارید. بدون این کار ابرک فقط در حالت ساده نصب می‌شود. بعد از نصب می‌توانید دوباره اضافه‌شان کنید.")
                        Instruction(2, "گزینه‌های توسعه‌دهنده را روشن کنید", "تنظیمات ← درباره‌ی گوشی ← روی «شماره‌ی ساخت» (Build number) هفت بار پشت سر هم بزنید.")
                        Instruction(3, "اشکال‌زدایی USB را روشن کنید", "تنظیمات ← سیستم ← گزینه‌های توسعه‌دهنده ← «اشکال‌زدایی USB» (USB debugging). در شیائومی «نصب از طریق USB» را هم روشن کنید.")
                        Instruction(4, "کابل را وصل کنید", "یک کابل OTG (یا کابل تایپ‌سی به تایپ‌سی) بین دو گوشی بزنید. اگر گوشی کودک پرسید «استفاده از USB برای…»، «انتقال فایل» را انتخاب کنید.")
                        Instruction(5, "«اجازه» را بزنید", "وقتی پنجره‌ی «اجازه‌ی اشکال‌زدایی USB؟» روی گوشی کودک آمد، تیک «همیشه» را بزنید و «اجازه» را لمس کنید.")
                    }
                }
                SectionTitle("رمز والد روی گوشی کودک")
                CardBox(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "با این رمز بعداً روی خود گوشی کودک تنظیمات ابرک را باز می‌کنید. به کودک نگویید.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        DigitsField(pin, { pin = it }, "رمز ۴ تا ۸ رقمی", 8, Modifier.fillMaxWidth())
                    }
                }
                PrimaryButton(
                    "شروع نصب", { job = scope.launch { installer.run(pin) } },
                    Modifier.fillMaxWidth(), enabled = pin.length >= 4,
                )
            } else {
                CardBox(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        for (step in UsbInstaller.Step.entries) {
                            StepRow(step.title, step in p.done, step == p.current && p.error == null && !p.finished, step == p.current && p.error != null)
                            if (step == p.current && p.error == null && !p.finished) {
                                if (p.hint.isNotEmpty()) Text(p.hint, style = MaterialTheme.typography.bodyMedium, color = Palette.Indigo, modifier = Modifier.padding(start = 40.dp))
                                if (p.fraction >= 0f) LinearProgressIndicator(
                                    progress = { p.fraction }, Modifier.fillMaxWidth().padding(start = 40.dp),
                                    color = Palette.Indigo, trackColor = Palette.VioletSoft,
                                )
                            }
                        }
                    }
                }
                when {
                    p.error != null -> {
                        Banner(p.error!!, Palette.OrangeSoft, Palette.OrangeText)
                        PrimaryButton("دوباره امتحان کن", { job = scope.launch { installer.run(pin) } }, Modifier.fillMaxWidth())
                    }
                    p.finished && p.lightOnly -> {
                        Banner("ابرک نصب و به خانواده وصل شد، ولی در حالت ساده. ${p.hint}", Palette.OrangeSoft, Palette.OrangeText)
                        SoftButton("تمام", back, Modifier.fillMaxWidth())
                    }
                    p.finished -> {
                        Banner("ابرک روی گوشی $child نصب شد و در حالت کامل کار می‌کند. کابل را جدا کنید.", Palette.GreenSoft, Palette.GreenText)
                        Text(
                            "ابرک خودش «گزینه‌های توسعه‌دهنده» را روی گوشی کودک بست. حالا می‌توانید حساب گوگل را دوباره روی گوشی کودک اضافه کنید.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        PrimaryButton("تمام", back, Modifier.fillMaxWidth(), color = Palette.Green)
                    }
                    running -> Text(
                        "تا پایان کار کابل را جدا نکنید و این صفحه را نبندید.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun Instruction(n: Int, title: String, body: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(Palette.VioletSoft), contentAlignment = Alignment.Center) {
            Text(Fa.num(n), color = Palette.Violet, style = MaterialTheme.typography.labelLarge)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StepRow(title: String, done: Boolean, active: Boolean, failed: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            when {
                done -> Dot("✓", Palette.Green, Color.White)
                failed -> Dot("!", Palette.Orange, Color.White)
                active -> CircularProgressIndicator(Modifier.size(22.dp), color = Palette.Indigo, strokeWidth = 2.5.dp)
                else -> Dot("", Palette.VioletSoft, Color.White)
            }
        }
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (active || failed) FontWeight.Bold else FontWeight.Normal),
            color = if (done || active || failed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Dot(text: String, bg: Color, fg: Color) {
    Box(Modifier.size(24.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Text(text, color = fg, style = MaterialTheme.typography.labelLarge)
    }
}
