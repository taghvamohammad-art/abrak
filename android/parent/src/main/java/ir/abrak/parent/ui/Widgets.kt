package ir.abrak.parent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import ir.abrak.parent.R
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.abrak.core.Fa
import ir.abrak.parent.Format
import ir.abrak.ui.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One short message at the bottom of the screen (result of an action). */
class Messenger {
    var text by mutableStateOf<String?>(null)
        private set
    var serial by mutableStateOf(0)
        private set

    fun show(message: String) {
        text = message
        serial++
    }

    fun clear() {
        text = null
    }
}

val LocalMessenger = staticCompositionLocalOf { Messenger() }

@Composable
fun MessageBar(messenger: Messenger, modifier: Modifier = Modifier) {
    val text = messenger.text ?: return
    LaunchedEffect(messenger.serial) {
        delay(4000)
        messenger.clear()
    }
    Text(
        text, color = Color.White, style = MaterialTheme.typography.bodyMedium,
        modifier = modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(Palette.Ink).clickable { messenger.clear() }.padding(horizontal = 16.dp, vertical = 14.dp),
    )
}

/** Runs server actions one at a time and reports failures in Persian. */
class Actions(private val scope: CoroutineScope, private val messenger: Messenger) {
    var busy by mutableStateOf(false)
        private set

    fun run(done: String? = null, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
                if (done != null) messenger.show(done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messenger.show(Format.error(e))
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun rememberActions(): Actions {
    val scope = rememberCoroutineScope()
    val messenger = LocalMessenger.current
    return remember { Actions(scope, messenger) }
}

/** Screen header from the mockup: square back button, title, optional subtitle and a trailing slot. */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, subtitle: String? = null, action: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) SquareButton(R.drawable.ic_back, "بازگشت", onBack, size = 44, radius = 15, iconSize = 20)
        Column(Modifier.weight(1f)) {
            Text(
                title, style = if (onBack != null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        action()
    }
}

@Composable
fun SquareButton(icon: Int, description: String, onClick: () -> Unit, dot: Boolean = false, size: Int = 46, radius: Int = 16, iconSize: Int = 22) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(radius.dp)).background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(iconSize.dp), tint = Palette.Ink)
        // Orange dot with a white ring, as in the mockup's bell.
        if (dot) {
            Box(
                Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 9.dp).size(11.dp).clip(CircleShape)
                    .background(Color.White).padding(2.dp).clip(CircleShape).background(Palette.Orange),
            )
        }
    }
}

/** Filter / picker pill: dark when selected, white otherwise. */
@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = if (selected) MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp)
        else MaterialTheme.typography.bodyMedium,
        color = if (selected) Color.White else Palette.Ink,
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(if (selected) Palette.Ink else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/** Rounded letter badge standing in for an app icon or a child's photo. */
@Composable
fun Avatar(label: String, bg: Color, fg: Color, size: Int = 44) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(14.dp)).background(bg), contentAlignment = Alignment.Center) {
        Text(label.trim().take(1).ifEmpty { "؟" }, color = fg, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold))
    }
}

/** Big square toggle from the remote-control mockup (قفل فوری، قطع نت، خواب). */
@Composable
fun Tile(icon: Int, label: String, active: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, badge: Int = 0, onClick: () -> Unit) {
    Box(modifier) {
        TileBody(icon, label, active, Modifier.fillMaxWidth(), enabled, onClick)
        if (badge > 0) {
            Text(
                Fa.num(badge), color = Color.White, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).clip(CircleShape).background(Palette.Orange)
                    .padding(horizontal = 7.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
private fun TileBody(icon: Int, label: String, active: Boolean, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Column(
        modifier.height(78.dp).clip(RoundedCornerShape(20.dp)).background(if (active) Palette.Ink else MaterialTheme.colorScheme.surface)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (active) Color.White else Palette.Ink)
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) Color.White else Palette.Ink, maxLines = 1)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(top = 6.dp))
}

@Composable
fun PrimaryButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Palette.Ink,
    height: Int = 54, radius: Int = 18,
) {
    Button(
        onClick, modifier.height(height.dp), enabled = enabled, shape = RoundedCornerShape(radius.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun SoftButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Palette.Ink) {
    OutlinedButton(
        onClick, modifier.height(48.dp), enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

/** A tappable row inside a card: title, optional detail, and a trailing hint. */
@Composable
fun LinkRow(title: String, detail: String? = null, trailing: String = "‹", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(trailing, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** −/+ control for minutes (daily limit, per-app cap). */
@Composable
fun MinuteStepper(minutes: Int, onChange: (Int) -> Unit, step: Int = 15, min: Int = 0, max: Int = 1440) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SoftButton("−", { onChange((minutes - step).coerceAtLeast(min)) }, Modifier.width(64.dp), enabled = minutes > min)
        Text(Fa.duration(minutes), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        SoftButton("+", { onChange((minutes + step).coerceAtMost(max)) }, Modifier.width(64.dp), enabled = minutes < max)
    }
}

/** Digits-only field that accepts a Persian keyboard and shows Persian digits. */
@Composable
fun DigitsField(value: String, onChange: (String) -> Unit, label: String, maxLen: Int, modifier: Modifier = Modifier, isError: Boolean = false) {
    OutlinedTextField(
        Fa.digits(value), { onChange(Fa.toLatinDigits(it).filter(Char::isDigit).take(maxLen)) },
        label = { Text(label) }, singleLine = true, isError = isError, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
fun Banner(text: String, bg: Color, fg: Color, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(bg).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = fg, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onAction) { Text(action, color = fg, style = MaterialTheme.typography.labelLarge) }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
        Text("در حال دریافت…", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
