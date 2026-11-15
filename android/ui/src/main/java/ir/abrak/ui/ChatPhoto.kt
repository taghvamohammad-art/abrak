package ir.abrak.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.abrak.core.Photos
import kotlinx.coroutines.CancellationException

/**
 * A picture in a chat bubble. Loads through [fetch] (the app's API call),
 * shows a spinner meanwhile and a short note if it can't be loaded; a tap
 * opens it full screen, another tap closes it.
 */
@Composable
fun ChatPhoto(id: String, fetch: suspend () -> ByteArray, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var bmp by remember(id) { mutableStateOf<Bitmap?>(Photos.cached(id)) }
    var failed by remember(id) { mutableStateOf(false) }
    var attempt by remember(id) { mutableStateOf(0) }
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(id, attempt) {
        if (bmp != null) return@LaunchedEffect
        failed = false
        bmp = try {
            Photos.load(ctx, id, fetch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        failed = bmp == null
    }
    val shape = RoundedCornerShape(14.dp)
    val b = bmp
    if (b != null) {
        val ratio = (b.width.toFloat() / b.height).coerceIn(0.5f, 2f)
        Image(
            b.asImageBitmap(), "عکس", contentScale = ContentScale.Crop,
            modifier = modifier.width(230.dp).heightIn(max = 320.dp).aspectRatio(ratio).clip(shape).clickable { full = true },
        )
    } else {
        Box(
            modifier.width(230.dp).aspectRatio(4f / 3f).clip(shape).background(Color.Black.copy(alpha = 0.12f))
                .clickable(enabled = failed) { attempt++ },
            contentAlignment = Alignment.Center,
        ) {
            if (failed) Text("عکس باز نشد · دوباره", style = MaterialTheme.typography.labelLarge)
            else CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        }
    }
    if (full && b != null) {
        Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier.fillMaxSize().background(Color.Black).clickable { full = false },
                contentAlignment = Alignment.Center,
            ) {
                Image(b.asImageBitmap(), "عکس", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().padding(8.dp))
            }
        }
    }
}
