package ir.abrak.kid.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.AppMode
import ir.abrak.kid.KidApp
import ir.abrak.kid.R
import ir.abrak.kid.enforce.LockReason
import ir.abrak.kid.enforce.pinsPhone
import ir.abrak.ui.AbrakLook
import ir.abrak.ui.AbrakTheme
import ir.abrak.ui.Mascot
import ir.abrak.ui.Palette

/** ابرک's lock screen (mockup "صفحه قفل"). Closes itself once access is back. */
class LockActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })
        val app = KidApp.get(this)
        setContent {
            val state by app.state.collectAsStateWithLifecycle()
            val d = state.decision
            val reason = d?.lockReason ?: runCatching { LockReason.valueOf(intent.getStringExtra(EXTRA_REASON) ?: "") }.getOrNull()
            LaunchedEffect(d) {
                // Access restored (parent added time, schedule ended…): get out of the way.
                if (d != null && d.lockReason == null && d.blocked.isEmpty()) finish()
            }
            val look = MainActivity.lookFor(state)
            // Apps that still open (school apps…), for the quick buttons. The
            // phone app has its own button already, so dialers are left out.
            val dialers = remember {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(Intent(Intent.ACTION_DIAL), 0).map { it.activityInfo.packageName }.toSet()
            }
            val free = state.policy?.rules?.apps.orEmpty()
                .filter { it.mode == AppMode.ALWAYS && it.pkg in state.appLabels && it.pkg !in dialers }
                .map { it.pkg to (state.appLabels[it.pkg] ?: it.label) }
                .distinctBy { it.second }
                .take(2)
            val kid = look == AbrakLook.KID
            if (app.isTv) {
                TvLockPage(app, reason, state)
            } else if (reason == LockReason.SLEEP) {
                AbrakTheme(AbrakLook.KID) { LockContent(reason, kid, state.policy?.childName.orEmpty(), free) }
            } else {
                // Daytime: the same cheerful sky as the home screen, not the night one.
                AbrakTheme(if (kid) AbrakLook.SUNNY else AbrakLook.AURORA) {
                    Backdrop(kid) { DayLock(reason, kid, state.policy?.childName.orEmpty(), free) }
                }
            }
        }
    }

    @Composable
    private fun LockContent(reason: LockReason?, kid: Boolean, name: String, free: List<Pair<String, String>>) {
        var asking by remember { mutableStateOf(false) }
        val (title, body) = when (reason) {
            LockReason.TIME_UP -> "امروز کافیه!" to
                if (kid) "وقت بازی امروزت تموم شد. ابرک هم رفت بخوابه. فردا دوباره همدیگه رو می‌بینیم."
                else "وقت امروزت تموم شد. اگه کار مهمی داری، از بابا و مامان وقت بخواه."
            LockReason.SLEEP -> "وقت خوابه!" to "گوشی هم خوابیده. فردا صبح دوباره همدیگه رو می‌بینیم."
            LockReason.SCHEDULE -> "وقت استراحته" to "الان زمان استراحته. تلفن و برنامه‌های درسی همچنان باز هستند."
            LockReason.FULL, LockReason.LOCKED -> "گوشی فعلاً قفله" to "بابا یا مامان گوشی رو موقتاً قفل کرده‌اند."
            null -> "این برنامه الان باز نمی‌شه" to "این برنامه برای ${name.ifBlank { "تو" }} محدود شده. اگه لازمش داری، وقت بخواه."
        }
        val bg = if (kid) Palette.Sky else Palette.Night
        val tile = if (kid) Palette.SkyButton else Palette.NightCard
        Box(Modifier.fillMaxSize().background(bg)) {
            if (kid) NightSky()
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.weight(0.9f))
                Mascot(sleeping = reason == LockReason.TIME_UP || reason == LockReason.SCHEDULE || reason == LockReason.SLEEP)
                Spacer(Modifier.height(18.dp))
                Text(
                    title, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp, lineHeight = 44.sp),
                    color = Color.White, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    body, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 28.sp), color = Color(0xFFD5DBF5),
                    textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 290.dp),
                )
                Spacer(Modifier.weight(1f))

                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally)) {
                        QuickButton("تلفن", tile, icon = R.drawable.ic_call) {
                            startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        QuickButton("پیام‌ها", tile, icon = R.drawable.ic_chat) {
                            startActivity(
                                Intent(this@LockActivity, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHAT, true)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                            )
                            finish()
                        }
                        for ((pkg, label) in free) {
                            QuickButton(label, tile, letter = label.trim().take(1)) {
                                packageManager.getLaunchIntentForPackage(pkg)?.let {
                                    startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    finish()
                                }
                            }
                        }
                    }
                    if (reason != LockReason.LOCKED && !reason.pinsPhone) {
                        Text(
                            "از بابا و مامان وقت بخواه", color = if (kid) Palette.Sky else Palette.Night,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold), textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(20.dp))
                                .background(if (kid) Palette.Sun else Color(0xFFF3F5FB)).clickable { asking = true }.padding(vertical = 17.dp),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(16.dp))
                            .border(1.5.dp, if (kid) Color(0xFF4A5699) else Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
                            .clickable { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    ) {
                        Icon(painterResource(R.drawable.ic_warning), null, Modifier.size(18.dp), tint = Color(0xFFFF9AA8))
                        Text("اضطراری", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        if (asking) RequestTimeDialog { asking = false }
    }

    /** Time up, a schedule, a lock or a blocked app, by day. */
    @Composable
    private fun DayLock(reason: LockReason?, kid: Boolean, name: String, free: List<Pair<String, String>>) {
        var asking by remember { mutableStateOf(false) }
        val style = if (kid) HomeStyle.Sunny else HomeStyle.Aurora
        val who = name.ifBlank { "عزیزم" }
        val (title, body) = when (reason) {
            LockReason.TIME_UP -> "وقتت تموم شد!" to
                if (kid) "$who، وقت بازی امروز تموم شد. فردا دوباره کلی وقت داری! اگه کار مهمی داری، از بابا و مامان وقت بخواه."
                else "وقت امروزت تموم شد. اگه کار مهمی داری، از بابا و مامان وقت بخواه."
            LockReason.SCHEDULE -> "وقت استراحته" to "الان زمان استراحته. تلفن و برنامه‌های همیشه‌مجاز باز هستند."
            LockReason.FULL, LockReason.LOCKED -> "گوشی فعلاً قفله" to "بابا یا مامان گوشی رو موقتاً قفل کرده‌اند."
            else -> "این برنامه الان باز نمی‌شه" to "این برنامه برای $who محدود شده. اگه لازمش داری، وقت بخواه."
        }
        Column(
            Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.8f))
            if (style.mascot) Mascot(sleeping = false)
            Spacer(Modifier.height(18.dp))
            Text(
                title, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp, lineHeight = 44.sp),
                color = style.text, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                body, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 28.sp), color = style.sub,
                textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 300.dp),
            )
            Spacer(Modifier.weight(1f))

            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally)) {
                    QuickButton("تلفن", style.chatBg, icon = R.drawable.ic_call, tint = style.chatIcon, text = style.text) {
                        startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    QuickButton("بابا و مامان", style.chatBg, icon = R.drawable.ic_chat, tint = style.chatIcon, text = style.text) {
                        startActivity(
                            Intent(this@LockActivity, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHAT, true)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        )
                        finish()
                    }
                    for ((pkg, label) in free) {
                        QuickButton(label, style.chatBg, letter = label.trim().take(1), tint = style.chatIcon, text = style.text) {
                            packageManager.getLaunchIntentForPackage(pkg)?.let {
                                startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                finish()
                            }
                        }
                    }
                }
                if (reason != LockReason.LOCKED && !reason.pinsPhone) {
                    Row(
                        Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(20.dp)).background(style.ask).clickable { asking = true },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    ) {
                        Icon(painterResource(R.drawable.ic_timer), null, Modifier.size(22.dp), tint = style.askText)
                        Text("از بابا و مامان وقت بخواه", color = style.askText, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(16.dp))
                        .border(1.5.dp, style.text.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                        .clickable { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    Icon(painterResource(R.drawable.ic_warning), null, Modifier.size(18.dp), tint = Palette.Candy)
                    Text("اضطراری", color = style.text, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (asking) RequestTimeDialog { asking = false }
    }

    @Composable
    private fun QuickButton(
        label: String, bg: Color, icon: Int? = null, letter: String? = null,
        tint: Color = Color.White, text: Color = Color(0xFFD5DBF5), onClick: () -> Unit,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(20.dp)).background(bg).clickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                if (icon != null) Icon(painterResource(icon), label, Modifier.size(24.dp), tint = tint)
                else Text(letter.orEmpty(), color = tint, style = MaterialTheme.typography.titleLarge)
            }
            Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = text, maxLines = 1)
        }
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        const val EXTRA_REASON = "reason"
    }
}
