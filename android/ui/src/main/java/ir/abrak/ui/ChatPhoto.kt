package ir.abrak.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch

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
            val scope = rememberCoroutineScope()
            var saved by remember { mutableStateOf(false) }
            // Pinch to zoom (up to 5×) and drag around; double-tap zooms in or
            // back out; a single tap closes when not zoomed.
            var zoom by remember { mutableStateOf(1f) }
            var pan by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
            fun clampPan(p: androidx.compose.ui.geometry.Offset, z: Float): androidx.compose.ui.geometry.Offset {
                val mx = size.width * (z - 1f) / 2f
                val my = size.height * (z - 1f) / 2f
                return androidx.compose.ui.geometry.Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
            }
            Box(
                Modifier.fillMaxSize().background(Color.Black)
                    .onSizeChanged { size = it }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { if (zoom <= 1.01f) full = false },
                            onDoubleTap = { at ->
                                if (zoom > 1.01f) { zoom = 1f; pan = androidx.compose.ui.geometry.Offset.Zero }
                                else {
                                    zoom = 2.5f
                                    // Zoom toward where the finger tapped.
                                    val c = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                                    pan = clampPan((c - at) * 1.5f, zoom)
                                }
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, move, gestureZoom, _ ->
                            val z = (zoom * gestureZoom).coerceIn(1f, 5f)
                            zoom = z
                            pan = if (z <= 1.01f) androidx.compose.ui.geometry.Offset.Zero else clampPan(pan + move, z)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    b.asImageBitmap(), "عکس", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().padding(8.dp).graphicsLayer {
                        scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y
                    },
                )
                Box(
                    Modifier.align(Alignment.BottomCenter)
                        // Above the phone's own buttons / gesture bar, never on them.
                        .navigationBarsPadding().padding(bottom = 72.dp)
                        .clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.18f))
                        .clickable(enabled = !saved) {
                            scope.launch {
                                val ok = saveToGallery(ctx, b, id)
                                saved = ok
                                android.widget.Toast.makeText(
                                    ctx,
                                    if (ok) "در گالری ذخیره شد (پوشه‌ی Abrak)" else "ذخیره نشد",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                        .padding(horizontal = 26.dp, vertical = 12.dp),
                ) {
                    Text(if (saved) "ذخیره شد ✓" else "ذخیره در گالری", color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** Saves [b] as a JPEG into Pictures/Abrak, where the gallery shows it. */
private suspend fun saveToGallery(ctx: android.content.Context, b: Bitmap, id: String): Boolean =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val name = "abrak-${id.takeLast(12).filter { it.isLetterOrDigit() }}-${System.currentTimeMillis() / 1000}.jpg"
            val resolver = ctx.contentResolver
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Abrak")
                    put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("no uri")
                resolver.openOutputStream(uri)!!.use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                values.clear()
                values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                // Android 8–9: works only with the storage permission granted.
                @Suppress("DEPRECATION")
                val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "Abrak")
                dir.mkdirs()
                val f = java.io.File(dir, name)
                f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                android.media.MediaScannerConnection.scanFile(ctx, arrayOf(f.path), arrayOf("image/jpeg"), null)
            }
            true
        }.getOrDefault(false)
    }
