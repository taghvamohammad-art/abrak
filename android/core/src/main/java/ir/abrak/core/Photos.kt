package ir.abrak.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pictures in the chat. A picked photo is turned upright and shrunk to about
 * 1280 px (a few hundred KB) before it is sent; received ones are kept in a
 * small memory cache and on disk, so scrolling the chat doesn't download
 * them again.
 */
object Photos {
    private const val MAX_SIDE = 1280
    private const val QUALITY = 82

    /** Reads a picked image and returns it as a modest JPEG. */
    suspend fun shrink(ctx: Context, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder applies the camera's rotation by itself.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { dec, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val scale = MAX_SIDE.toFloat() / max(w, h)
                if (scale < 1f) dec.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            decodeOld(ctx, uri)
        }
        ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            out.toByteArray()
        }
    }

    /** A camera frame (already upright) as a modest JPEG. */
    suspend fun fromBitmap(src: Bitmap, rotation: Int = 0): ByteArray = withContext(Dispatchers.Default) {
        val scale = MAX_SIDE.toFloat() / max(src.width, src.height)
        val m = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (rotation != 0) postRotate(rotation.toFloat())
        }
        val bmp = if (m.isIdentity) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            out.toByteArray()
        }
    }

    private fun decodeOld(ctx: Context, uri: Uri): Bitmap {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val raw = cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: error("not a picture")
        val rotate = runCatching {
            val o = cr.openInputStream(uri).use { ExifInterface(it!!).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            when (o) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)
        val scale = MAX_SIDE.toFloat() / max(raw.width, raw.height)
        val m = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (rotate != 0) postRotate(rotate.toFloat())
        }
        return if (m.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
    }

    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Already decoded, if it was shown before. */
    fun cached(id: String): Bitmap? = memory.get(id)

    /** From memory, then the disk cache, then [fetch] (which downloads it). */
    suspend fun load(ctx: Context, id: String, fetch: suspend () -> ByteArray): Bitmap? {
        memory.get(id)?.let { return it }
        val file = File(File(ctx.cacheDir, "chat-photos").apply { mkdirs() }, File(id).name + ".img")
        val bytes = withContext(Dispatchers.IO) { if (file.exists()) file.readBytes() else null }
            ?: fetch().also { b -> withContext(Dispatchers.IO) { runCatching { file.writeBytes(b) } } }
        val bmp = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } ?: return null
        memory.put(id, bmp)
        return bmp
    }
}
