package ir.abrak.kid.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.min

/**
 * Shad's official web version, full screen on the TV. The Shad app itself is
 * portrait-only and made for touch; here the remote's arrows move a mouse
 * pointer and OK clicks. Only Shad's own site opens. Its time is counted and
 * limited like a separate app ([ir.abrak.kid.enforce.AppCatalog.SHAD_WEB]).
 */
class ShadActivity : Activity() {
    private var web: WebView? = null
    private lateinit var root: FrameLayout
    private lateinit var pointer: PointerView
    private var fullscreen: View? = null
    private var fullscreenDone: WebChromeClient.CustomViewCallback? = null

    private val held = HashSet<Int>()
    private var moveStart = 0L
    private var lastFrame = 0L
    private var pressAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR // screen coordinates, not text
            setBackgroundColor(Color.BLACK)
        }
        val w = try {
            newWebView()
        } catch (e: Exception) {
            Log.w(TAG, "webview: ${e.message}")
            Toast.makeText(this, "مرورگر داخلی این تلویزیون (Android System WebView) در دسترس نیست.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        web = w
        pointer = PointerView(this)
        root.addView(w, full())
        root.addView(pointer, full())
        setContentView(root)
        w.requestFocus()
        w.loadUrl(HOME)
        Toast.makeText(this, "جهت‌ها: حرکت نشانگر · OK: کلیک · نگه داشتن OK: کلیک طولانی · Back: برگشت", Toast.LENGTH_LONG).show()
    }

    private fun full() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView() = WebView(this).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // The wide computer layout, not the phone one.
            val chrome = Regex("""Chrome/[\d.]+""").find(userAgentString)?.value ?: "Chrome/120.0.0.0"
            userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
        }
        webViewClient = Client()
        webChromeClient = Chrome()
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame || isShad(request.url)) return false
            Toast.makeText(this@ShadActivity, "این‌جا فقط سایت شاد باز می‌شود.", Toast.LENGTH_SHORT).show()
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) menu("شاد باز نشد. اینترنت تلویزیون را بررسی کنید و دوباره امتحان کنید.\n(${error.description})")
        }

        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            // Out of memory on a small TV: close this page rather than all of ابرک.
            Log.w(TAG, "renderer gone")
            root.removeView(view)
            view.destroy()
            web = null
            finish()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) {
            val ok = request.resources.filter {
                isShad(request.origin) && when (it) {
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> has(Manifest.permission.RECORD_AUDIO)
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> has(Manifest.permission.CAMERA)
                    PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> true
                    else -> false
                }
            }
            if (ok.isEmpty()) request.deny() else request.grant(ok.toTypedArray())
        }

        /** A video's own full-screen button. */
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (fullscreen != null) { callback.onCustomViewHidden(); return }
            fullscreen = view
            fullscreenDone = callback
            root.addView(view, root.indexOfChild(pointer), full())
        }

        override fun onHideCustomView() = leaveFullscreen()
    }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun leaveFullscreen() {
        val v = fullscreen ?: return
        fullscreen = null
        root.removeView(v)
        fullscreenDone?.onCustomViewHidden()
        fullscreenDone = null
        web?.requestFocus()
    }

    // ---- the remote ----

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // The on-screen keyboard takes its keys before they get here.
        val w = web ?: return super.dispatchKeyEvent(e)
        val down = e.action == KeyEvent.ACTION_DOWN
        when (e.keyCode) {
            in ARROWS -> {
                if (down) {
                    if (held.isEmpty()) { moveStart = SystemClock.uptimeMillis(); lastFrame = 0L; Choreographer.getInstance().postFrameCallback(mover) }
                    held += e.keyCode
                } else held -= e.keyCode
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                // A real keyboard's Enter belongs to the page (sending a message).
                if (e.keyCode != KeyEvent.KEYCODE_DPAD_CENTER && e.device?.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) return super.dispatchKeyEvent(e)
                if (down && e.repeatCount == 0) press(MotionEvent.ACTION_DOWN)
                else if (!down && pressAt != 0L) press(MotionEvent.ACTION_UP)
                return true
            }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { if (down) scroll(0f, 3f); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { if (down) scroll(0f, -3f); return true }
            KeyEvent.KEYCODE_MENU -> { if (!down) menu(null); return true }
            KeyEvent.KEYCODE_BACK -> {
                if (down) return true
                when {
                    e.isCanceled -> Unit
                    fullscreen != null -> leaveFullscreen()
                    w.canGoBack() && e.eventTime - e.downTime < 600 -> w.goBack()
                    else -> menu(null)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    /** Moves the pointer while arrows are held: slow at first, then faster; scrolls at the edges. */
    private val mover = object : Choreographer.FrameCallback {
        override fun doFrame(ns: Long) {
            if (held.isEmpty()) return
            val now = ns / 1_000_000
            val dt = if (lastFrame == 0L) 16f else min(50f, (now - lastFrame).toFloat())
            lastFrame = now
            val t = min(1f, (SystemClock.uptimeMillis() - moveStart) / 900f)
            val step = root.width * (0.12f + 0.55f * t) * dt / 1000f
            val dx = (if (KeyEvent.KEYCODE_DPAD_RIGHT in held) step else 0f) - (if (KeyEvent.KEYCODE_DPAD_LEFT in held) step else 0f)
            val dy = (if (KeyEvent.KEYCODE_DPAD_DOWN in held) step else 0f) - (if (KeyEvent.KEYCODE_DPAD_UP in held) step else 0f)
            val x = pointer.px + dx
            val y = pointer.py + dy
            pointer.moveTo(x.coerceIn(0f, root.width - 1f), y.coerceIn(0f, root.height - 1f))
            val sx = if (x < 0) -1f else if (x > root.width) 1f else 0f
            val sy = if (y < 0) 1f else if (y > root.height) -1f else 0f
            if (sx != 0f || sy != 0f) scroll(sx * dt / 60f, sy * dt / 60f)
            else if (pressAt != 0L) press(MotionEvent.ACTION_MOVE)
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val target: View? get() = fullscreen ?: web

    private fun press(action: Int) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) pressAt = now
        val ev = MotionEvent.obtain(pressAt, now, action, pointer.px, pointer.py, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        target?.dispatchTouchEvent(ev)
        ev.recycle()
        if (action != MotionEvent.ACTION_MOVE) pointer.pressed(action == MotionEvent.ACTION_DOWN)
        if (action == MotionEvent.ACTION_UP) pressAt = 0L
    }

    /** A mouse-wheel turn under the pointer, so lists inside the page scroll too. */
    private fun scroll(h: Float, v: Float) {
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = pointer.px; y = pointer.py
                setAxisValue(MotionEvent.AXIS_HSCROLL, h)
                setAxisValue(MotionEvent.AXIS_VSCROLL, v)
            },
        )
        val ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        target?.dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    /** A real mouse or air mouse brings its own pointer. */
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.isFromSource(InputDevice.SOURCE_MOUSE)) pointer.visibility = View.INVISIBLE
        return super.dispatchGenericMotionEvent(ev)
    }

    private var menu: AlertDialog? = null

    private fun menu(message: String?) {
        if (isFinishing || menu?.isShowing == true) return
        stopMoving()
        val b = AlertDialog.Builder(this).setTitle(message ?: "شاد")
        val items = arrayOf("بارگذاری دوباره", "شاد وب (web.shad.ir)", "نسخه‌ی جدید شاد (my.shad.ir)", "خروج از شاد")
        menu = b.setItems(items) { _, i ->
            when (i) {
                0 -> web?.let { if (it.url.isNullOrEmpty()) it.loadUrl(HOME) else it.reload() }
                1 -> web?.loadUrl(HOME)
                2 -> web?.loadUrl(HOME_NEW)
                else -> finish()
            }
        }.show()
    }

    private fun stopMoving() {
        held.clear()
        if (pressAt != 0L) press(MotionEvent.ACTION_CANCEL)
        pressAt = 0L
    }

    override fun onResume() {
        super.onResume()
        web?.onResume()
    }

    /** ابرک's lock came up, or another app: no sound from behind it. */
    override fun onPause() {
        if (web != null) stopMoving()
        web?.onPause()
        CookieManager.getInstance().runCatching { flush() }
        super.onPause()
    }

    override fun onDestroy() {
        menu?.dismiss()
        web?.let { root.removeView(it); it.destroy() }
        web = null
        super.onDestroy()
    }

    /** The mouse arrow, drawn over the page. */
    private class PointerView(c: Context) : View(c) {
        var px = -1f
        var py = -1f
        private var down = false
        private val d = resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1.6f * d; strokeJoin = Paint.Join.ROUND }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x5536C5F0 }
        private val arrow = Path().apply {
            moveTo(0f, 0f); lineTo(0f, 22f * d); lineTo(5.5f * d, 17f * d); lineTo(9.5f * d, 25.5f * d)
            lineTo(13f * d, 24f * d); lineTo(9.2f * d, 15.6f * d); lineTo(16f * d, 15.4f * d); close()
        }

        init {
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            if (px < 0) { px = w / 2f; py = h / 2f }
            px = px.coerceIn(0f, w.toFloat())
            py = py.coerceIn(0f, h.toFloat())
        }

        fun moveTo(x: Float, y: Float) {
            px = x; py = y
            visibility = VISIBLE
            invalidate()
        }

        fun pressed(p: Boolean) {
            down = p
            visibility = VISIBLE
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            if (down) c.drawCircle(px, py, 18f * d, ring)
            c.save()
            c.translate(px, py)
            c.drawPath(arrow, fill)
            c.drawPath(arrow, line)
            c.restore()
        }
    }

    companion object {
        private const val TAG = "AbrakShad"
        const val HOME = "https://web.shad.ir/"
        const val HOME_NEW = "https://my.shad.ir/"
        private val ARROWS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

        fun isShad(u: Uri): Boolean {
            val h = u.host?.lowercase() ?: return false
            return u.scheme == "https" && (h == "shad.ir" || h.endsWith(".shad.ir"))
        }
    }
}
