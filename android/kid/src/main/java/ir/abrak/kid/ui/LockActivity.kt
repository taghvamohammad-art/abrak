package ir.abrak.kid.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.kid.KidApp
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
            AbrakTheme(if (look == AbrakLook.KID) AbrakLook.KID else AbrakLook.TEEN) {
                LockContent(reason, look == AbrakLook.KID, state.policy?.childName.orEmpty())
            }
        }
    }

    @Composable
    private fun LockContent(reason: LockReason?, kid: Boolean, name: String) {
        var asking by remember { mutableStateOf(false) }
        val (title, body) = when (reason) {
            LockReason.TIME_UP -> "امروز کافیه!" to
                if (kid) "وقت بازی امروزت تموم شد. ابرک هم رفت بخوابه. فردا دوباره همدیگه رو می‌بینیم."
                else "وقت امروزت تموم شد. اگه کار مهمی داری، از بابا و مامان وقت بخواه."
            LockReason.SCHEDULE -> "وقت استراحته" to "الان زمان استراحته. تلفن و برنامه‌های درسی همچنان باز هستند."
            LockReason.FULL, LockReason.LOCKED -> "گوشی فعلاً قفله" to "بابا یا مامان گوشی رو موقتاً قفل کرده‌اند."
            null -> "این برنامه الان باز نمی‌شه" to "این برنامه برای ${name.ifBlank { "تو" }} محدود شده. اگه لازمش داری، وقت بخواه."
        }
        Box(Modifier.fillMaxSize().background(if (kid) Palette.Sky else Palette.Night)) {
            if (kid) Stars()
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(if (kid) 140.dp else 180.dp))
                if (kid) Mascot()
                Spacer(Modifier.height(18.dp))
                Text(title, style = MaterialTheme.typography.headlineLarge, color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(10.dp))
                Text(
                    body, style = MaterialTheme.typography.bodyLarge, color = Color(0xFFD5DBF5),
                    textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 300.dp),
                )
                Spacer(Modifier.weight(1f))
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (reason != LockReason.LOCKED && reason != LockReason.FULL) {
                        Button(
                            { asking = true }, Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = if (kid) Palette.Sun else Color(0xFFF3F5FB), contentColor = if (kid) Palette.Sky else Palette.Night),
                        ) { Text("از بابا و مامان وقت بخواه") }
                    }
                    OutlinedButton({ goHome() }, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(16.dp)) {
                        Text("صفحه اصلی", color = Color.White)
                    }
                    OutlinedButton(
                        { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                        Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(16.dp),
                    ) { Text("اضطراری", color = Color(0xFFFF9AA8)) }
                }
            }
        }
        if (asking) RequestTimeDialog { asking = false }
    }

    @Composable
    private fun Stars() {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(Palette.Moon, 34f * density, Offset(w * 0.77f, h * 0.11f))
            drawCircle(Palette.Sky, 30f * density, Offset(w * 0.81f, h * 0.10f))
            val stars = listOf(0.15f to 0.08f, 0.31f to 0.17f, 0.54f to 0.07f, 0.9f to 0.22f, 0.1f to 0.27f, 0.64f to 0.2f, 0.44f to 0.13f)
            stars.forEachIndexed { i, (x, y) ->
                drawCircle(Color.White.copy(alpha = 0.5f + (i % 3) * 0.2f), (1.2f + i % 2) * density, Offset(w * x, h * y))
            }
            drawOval(Palette.SkyHill, topLeft = Offset(-w * 0.35f, h * 0.86f), size = androidx.compose.ui.geometry.Size(w * 1.7f, h * 0.4f))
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
