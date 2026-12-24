package ir.abrak.kid.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import ir.abrak.core.InstalledApp
import ir.abrak.kid.KidState
import kotlinx.coroutines.delay

/**
 * Phone apps installed on the TV (Shad…). They have no TV icon, so the TV's
 * own home screen never lists them; this page opens them. A blocked or not
 * yet approved one still meets ابرک's lock screen when it opens.
 */
@Composable
fun TvMobileApps(apps: List<InstalledApp>, state: KidState, back: () -> Unit) {
    val ctx = LocalContext.current
    val first = remember { FocusRequester() }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        delay(150)
        runCatching { first.requestFocus() }
    }
    BackHandler { back() }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 44.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text("برنامه‌های موبایلی", style = TextStyle(fontSize = 38.sp, lineHeight = 54.sp, fontWeight = FontWeight.ExtraBold, color = Color.White))
        Text(
            error ?: "این برنامه‌ها برای گوشی ساخته شده‌اند و در صفحه‌ی خانه‌ی تلویزیون دیده نمی‌شوند.",
            style = TextStyle(fontSize = 18.sp, lineHeight = 30.sp, color = Color(0xFFC9C3F2)),
        )
        LazyVerticalGrid(
            GridCells.Fixed(3), Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(apps, key = { _, a -> a.pkg }) { i, a ->
                AppTile(a, a.pkg in state.decision?.blocked.orEmpty(), if (i == 0) Modifier.focusRequester(first) else Modifier) {
                    error = null
                    runCatching {
                        val open = ctx.packageManager.getLaunchIntentForPackage(a.pkg) ?: throw IllegalStateException("no launch intent")
                        ctx.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure { error = "«${a.label}» روی این تلویزیون باز نشد." }
                }
            }
        }
        TvButton("برگشت", back)
    }
}

@Composable
private fun AppTile(a: InstalledApp, blocked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val shape = RoundedCornerShape(20.dp)
    val icon = remember(a.pkg) {
        runCatching { ctx.packageManager.getApplicationIcon(a.pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    }
    Row(
        modifier.fillMaxWidth().clip(shape)
            .background(Color.White.copy(alpha = if (focused) 0.24f else 0.08f))
            .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else Color.White.copy(alpha = 0.14f), shape)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) Image(icon, null, Modifier.size(48.dp))
        Column {
            Text(a.label, style = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (blocked) Text("فعلاً بسته است", style = TextStyle(fontSize = 14.sp, color = Color(0xFFC9C3F2)), maxLines = 1)
        }
    }
}
