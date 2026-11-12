package ir.abrak.kid.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
            // Apps that still open (phone, school apps…), for the quick buttons.
            val free = state.policy?.rules?.apps.orEmpty()
                .filter { it.mode == AppMode.ALWAYS && it.pkg in state.appLabels }
                .map { it.pkg to (state.appLabels[it.pkg] ?: it.label) }
                .take(1)
            AbrakTheme(if (look == AbrakLook.KID) AbrakLook.KID else AbrakLook.TEEN) {
                LockContent(reason, look == AbrakLook.KID, state.policy?.childName.orEmpty(), free)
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
            LockReason.SCHEDULE -> "وقت استراحته" to "الان زمان استراحته. تلفن و برنامه‌های درسی همچنان باز هستند."
            LockReason.FULL, LockReason.LOCKED -> "گوشی فعلاً قفله" to "بابا یا مامان گوشی رو موقتاً قفل کرده‌اند."
            null -> "این برنامه الان باز نمی‌شه" to "این برنامه برای ${name.ifBlank { "تو" }} محدود شده. اگه لازمش داری، وقت بخواه."
        }
        val bg = if (kid) Palette.Sky else Palette.Night
        val tile = if (kid) Palette.SkyButton else Palette.NightCard
        Box(Modifier.fillMaxSize().background(bg)) {
            Sky(kid)
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.weight(0.9f))
                Mascot(sleeping = reason == LockReason.TIME_UP || reason == LockReason.SCHEDULE)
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
                    if (reason != LockReason.LOCKED && reason != LockReason.FULL) {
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

    @Composable
    private fun QuickButton(label: String, bg: Color, icon: Int? = null, letter: String? = null, onClick: () -> Unit) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(20.dp)).background(bg).clickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                if (icon != null) Icon(painterResource(icon), label, Modifier.size(24.dp), tint = Color.White)
                else Text(letter.orEmpty(), color = Color.White, style = MaterialTheme.typography.titleLarge)
            }
            Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = Color(0xFFD5DBF5), maxLines = 1)
        }
    }

    /** Night sky from the mockup: crescent moon, stars, two sparkles and a hill. Kid look only. */
    @Composable
    private fun Sky(kid: Boolean) {
        if (!kid) return
        Canvas(Modifier.fillMaxSize()) {
            // Mockup canvas is 390 x 844; place everything proportionally.
            val sx = size.width / 390f
            val sy = size.height / 844f
            fun p(x: Float, y: Float) = Offset(x * sx, y * sy)
            drawCircle(Palette.Moon, 34f * sx, p(300f, 96f))
            drawCircle(Palette.Sky, 30f * sx, p(316f, 86f))
            val stars = listOf(
                Triple(60f, 70f, 2f to 0.8f), Triple(120f, 140f, 1.5f to 0.6f), Triple(210f, 60f, 2.5f to 0.9f),
                Triple(350f, 190f, 1.5f to 0.6f), Triple(40f, 230f, 2f to 0.7f), Triple(250f, 170f, 1.5f to 0.5f),
                Triple(170f, 110f, 1.2f to 0.5f),
            )
            for ((x, y, ra) in stars) drawCircle(Color.White.copy(alpha = ra.second), ra.first * sx, p(x, y))
            fun sparkle(cx: Float, cy: Float, r: Float, alpha: Float) {
                val path = Path().apply {
                    moveTo(cx * sx, (cy - r) * sy)
                    lineTo((cx + r * 0.3f) * sx, (cy - r * 0.3f) * sy)
                    lineTo((cx + r) * sx, cy * sy)
                    lineTo((cx + r * 0.3f) * sx, (cy + r * 0.3f) * sy)
                    lineTo(cx * sx, (cy + r) * sy)
                    lineTo((cx - r * 0.3f) * sx, (cy + r * 0.3f) * sy)
                    lineTo((cx - r) * sx, cy * sy)
                    lineTo((cx - r * 0.3f) * sx, (cy - r * 0.3f) * sy)
                    close()
                }
                drawPath(path, Palette.Moon.copy(alpha = alpha))
            }
            sparkle(90f, 47f, 7f, 1f)
            sparkle(330f, 275.5f, 5.5f, 0.8f)
            drawOval(Palette.SkyHill, topLeft = p(195f - 330f, 880f - 170f), size = Size(660f * sx, 340f * sy))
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
