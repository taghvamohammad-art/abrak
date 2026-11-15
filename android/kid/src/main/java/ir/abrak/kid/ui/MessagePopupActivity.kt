package ir.abrak.kid.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import ir.abrak.core.ChatMessage
import ir.abrak.kid.KidApp
import ir.abrak.kid.R
import ir.abrak.ui.AbrakLook
import ir.abrak.ui.AbrakTheme
import ir.abrak.ui.Mascot
import ir.abrak.ui.Palette
import kotlinx.coroutines.launch

/**
 * A message from the parents, shown on top of whatever is on screen (and over
 * the lock screen, waking it). "باشه" marks it seen ("دیده شد" in کودک‌بان);
 * "جواب بده" opens the chat.
 */
class MessagePopupActivity : ComponentActivity() {
    private val app get() = KidApp.get(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        setContent {
            val state by app.state.collectAsStateWithLifecycle()
            val messages by app.messages.collectAsStateWithLifecycle()
            val unread = messages.filter { it.from == "parent" && !it.read }
            // Read elsewhere (chat opened, another popup): nothing left to show.
            LaunchedEffect(unread.isEmpty()) { if (unread.isEmpty() && messages.isNotEmpty()) finish() }
            val kid = MainActivity.lookFor(state) == AbrakLook.KID
            AbrakTheme(if (kid) AbrakLook.KID else AbrakLook.TEEN) {
                Popup(unread.takeLast(3), kid)
            }
        }
    }

    @Composable
    private fun Popup(list: List<ChatMessage>, kid: Boolean) {
        val none = remember { MutableInteractionSource() }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(none, null) {},
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.padding(24.dp).widthIn(max = 380.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp))
                    .background(if (kid) Palette.Sky else Palette.NightCard).padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Mascot(Modifier.size(110.dp, 80.dp), sleeping = false)
                Text(
                    "پیام از ${list.lastOrNull()?.author?.ifBlank { null } ?: "بابا و مامان"}",
                    style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center,
                )
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in list) {
                        if (m.photo.isNotEmpty()) {
                            ir.abrak.ui.ChatPhoto(m.photo, { app.photo(m.photo) }, Modifier.align(Alignment.CenterHorizontally))
                        }
                        if (m.text.isNotBlank()) Text(
                            m.text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 28.sp), color = Color.White,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                .background(if (kid) Palette.SkyButton else Palette.NightTrack).padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primary)
                            .clickable { reply() },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    ) {
                        Icon(painterResource(R.drawable.ic_chat), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimary)
                        Text(
                            "جواب بده", color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        )
                    }
                    Text(
                        "باشه، دیدم", color = Color.White, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(18.dp))
                            .background(Color.White.copy(alpha = 0.1f)).clickable { seen() }.padding(vertical = 16.dp),
                    )
                }
            }
        }
    }

    private fun seen() {
        app.scope.launch { app.markMessagesRead() }
        finish()
    }

    private fun reply() {
        startActivity(
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHAT, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        finish()
    }
}
