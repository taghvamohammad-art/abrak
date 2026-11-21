package ir.abrak.kid.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import ir.abrak.core.Photos
import ir.abrak.kid.KidApp
import kotlinx.coroutines.launch

/**
 * The chat's own camera: full screen, a big round shutter, a button to flip
 * between the back and the selfie camera, then "send" or "again". Built into
 * ابرک so it works even while the phone's camera app is blocked or the phone
 * is in full lock. [onSend] gets the picture as a small JPEG.
 */
@Composable
fun CameraDialog(onClose: () -> Unit, onSend: (ByteArray) -> Unit) {
    val ctx = LocalContext.current
    val app = KidApp.get(ctx)
    var allowed by remember {
        mutableStateOf(ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) {
        // As device owner ابرک grants itself the camera; otherwise Android asks once.
        if (!allowed && app.admin.grantCamera()) allowed = true
        if (!allowed) ask.launch(Manifest.permission.CAMERA)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (allowed) CameraBody(onClose, onSend)
            else Column(
                Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("ابرک اجازه‌ی دوربین ندارد.", style = MaterialTheme.typography.titleMedium.copy(color = Color.White, fontSize = 18.sp))
                Text(
                    "بستن", style = MaterialTheme.typography.titleMedium.copy(color = Color.White, fontSize = 16.sp),
                    modifier = Modifier.padding(top = 20.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClose).padding(14.dp),
                )
            }
        }
    }
}

@Composable
private fun CameraBody(onClose: () -> Unit, onSend: (ByteArray) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var back by remember { mutableStateOf(true) }
    var shot by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    // The screen stays upright, but the phone may be held sideways (say, to
    // photograph the TV): follow how it is really held, so the photo is upright.
    DisposableEffect(capture) {
        val listener = object : android.view.OrientationEventListener(ctx) {
            override fun onOrientationChanged(deg: Int) {
                if (deg == ORIENTATION_UNKNOWN) return
                capture.targetRotation = when (deg) {
                    in 45 until 135 -> android.view.Surface.ROTATION_270
                    in 135 until 225 -> android.view.Surface.ROTATION_180
                    in 225 until 315 -> android.view.Surface.ROTATION_90
                    else -> android.view.Surface.ROTATION_0
                }
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }

    // (Re)bind the camera whenever the side changes; unbind when closing.
    DisposableEffect(back) {
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            runCatching {
                val p = future.get().also { provider = it }
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val selector = if (back) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                p.unbindAll()
                p.bindToLifecycle(owner, selector, preview, capture)
            }.onFailure { error = "دوربین باز نشد" }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { runCatching { provider?.unbindAll() } }
    }

    val taken = shot
    if (taken == null) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
    } else {
        Image(taken.asImageBitmap(), "عکس", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundLabel("بستن") { onClose() }
            Box(Modifier.weight(1f))
            if (taken == null) RoundLabel("🔄") { back = !back }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            error?.let { Text(it, style = MaterialTheme.typography.titleMedium.copy(color = Color.White, fontSize = 17.sp)) }
        }
        if (taken == null) {
            // Big round shutter, easy for small hands.
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(84.dp).clip(CircleShape).border(5.dp, Color.White, CircleShape).padding(8.dp)
                        .clip(CircleShape).background(if (busy) Color.Gray else Color.White)
                        .clickable(enabled = !busy) {
                            busy = true
                            capture.takePicture(ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    val rot = image.imageInfo.rotationDegrees
                                    val bmp = runCatching { image.toBitmap() }.getOrNull()
                                    image.close()
                                    shot = bmp?.let { rotate(it, rot, mirror = !back) }
                                    busy = false
                                }

                                override fun onError(e: ImageCaptureException) {
                                    error = "عکس گرفته نشد"
                                    busy = false
                                }
                            })
                        },
                )
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                BigButton("دوباره", Color.White.copy(alpha = 0.2f), Color.White, Modifier.weight(1f)) { shot = null }
                BigButton(if (busy) "…" else "بفرست", Color(0xFFFFC93C), Color(0xFF1E2A78), Modifier.weight(1f)) {
                    if (busy) return@BigButton
                    busy = true
                    scope.launch {
                        val jpeg = Photos.fromBitmap(taken)
                        busy = false
                        onSend(jpeg)
                    }
                }
            }
        }
    }
}

/** Upright, and the selfie un-mirrored the way people expect to see themselves. */
private fun rotate(src: Bitmap, degrees: Int, mirror: Boolean): Bitmap {
    if (degrees == 0 && !mirror) return src
    val m = android.graphics.Matrix().apply {
        postRotate(degrees.toFloat())
        if (mirror) postScale(-1f, 1f)
    }
    return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
}

@Composable
private fun RoundLabel(text: String, onClick: () -> Unit) {
    Text(
        text, style = MaterialTheme.typography.titleMedium.copy(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun BigButton(text: String, bg: Color, fg: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(20.dp)).background(bg).clickable(onClick = onClick).padding(vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium.copy(color = fg, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold))
    }
}
