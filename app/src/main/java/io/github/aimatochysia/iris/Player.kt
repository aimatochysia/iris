package io.github.aimatochysia.iris

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.RoundedCorner
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.*
import kotlin.math.min

class Note(val key: String, val pkg: String, val app: String, val title: String, val text: String, val icon: Bitmap?, val color: Int, val open: PendingIntent?, val actions: List<Pair<String, PendingIntent>> = emptyList())

/** Puts an effect and its message card on the screen, and takes both off again. Main thread only. */
object Player {
    var access: AccessibilityService? = null
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private var now: Playing? = null
    fun init(c: Context) { app = c.applicationContext }

    private class Playing(val wm: WindowManager, val type: Int, val note: Note, val scene: Scene, val show: Gl.Show, val woke: PowerManager.WakeLock?) {
        var stage: View? = null
        var card: CardView? = null
    }

    fun show(note: Note, scene: Scene) {
        val pm = app.getSystemService(PowerManager::class.java); val dark = !pm.isInteractive || now?.woke != null // still dark when the last effect woke the screen
        val locked = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked; val service = access
        if (dark && (!Store.screenOff || service == null)) return
        // only an accessibility window can sit in front of the lock screen
        if (locked && !dark && (!Store.lockScreen || service == null)) return
        if (service == null && !Allowed.overlay(app)) return
        if (Store.saver && pm.isPowerSaveMode) return
        stop(false)

        val ctx: Context = service ?: if (Build.VERSION.SDK_INT >= 30) app.createDisplayContext(app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)).createWindowContext(TYPE_APPLICATION_OVERLAY, null) else app
        val wm = ctx.getSystemService(WindowManager::class.java); val type = if (service != null) TYPE_ACCESSIBILITY_OVERLAY else TYPE_APPLICATION_OVERLAY
        @Suppress("DEPRECATION") val woke = if (!dark) null else pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "iris:show").apply { setReferenceCounted(false) }
        val dp = app.resources.displayMetrics.density; val size = size(wm)
        // more than 1080 pixels across can't be told apart in motion, so larger tablets draw smaller and the display scales it up for free
        val scale = min(1f, 1080f / min(size.x, size.y))
        lateinit var p: Playing
        val show = Gl.Show(scene, note.pkg, note.color, dp * scale, corner(wm, dp) * scale) { main.post { if (now === p) stop(true) } }
        p = Playing(wm, type, note, scene, show, woke); now = p

        val stage = SurfaceView(ctx); stage.setZOrderOnTop(true); stage.holder.setFormat(PixelFormat.TRANSLUCENT)
        if (scale < 1f) stage.holder.setFixedSize((size.x * scale).toInt(), (size.y * scale).toInt())
        stage.holder.addCallback(object : SurfaceHolder.Callback {
            var on = false
            override fun surfaceCreated(h: SurfaceHolder) {}
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) { if (on) Gl.resize(show, w, hh) else { on = true; Gl.attach(show, h.surface, w, hh) } }
            override fun surfaceDestroyed(h: SurfaceHolder) { Gl.detach(show) }
        })
        p.stage = stage
        val lp = params(p, size.x, size.y).apply {
            gravity = Gravity.TOP or Gravity.START
            if (dark) stage.setBackgroundColor(Color.BLACK) // the effect plays on black, as if the display were still off
            else {
                flags = flags or FLAG_NOT_TOUCHABLE
                if (service == null && Build.VERSION.SDK_INT >= 31) alpha = app.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch
            }
        }
        // a touch while the display was off keeps it on and hands over to the lock screen
        if (dark) stage.setOnTouchListener { _, _ -> stop(true, keepOn = true); true }
        try { wm.addView(stage, lp) } catch (e: Exception) { Log.w("Iris", "overlay", e); p.stage = null; stop(false); return }
        woke?.acquire((scene.seconds * 1000).toLong() + 3000)

        if (scene.card != Card.NONE) {
            val hide = Store.hideText && locked
            val card = CardView(ctx, note, scene.card, dark, hide) { what -> if (now === p) act(what) }
            val width = min(size.x - (24 * dp).toInt(), ((if (scene.card == Card.PILL) 380 else 440) * dp).toInt())
            val cp = params(p, width, WRAP_CONTENT).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = statusBar(wm, dp) }
            runCatching { wm.addView(card, cp); p.card = card; card.enter() }
            main.postDelayed({ if (now === p) card.leave() }, (scene.seconds * 1000).toLong() - 450)
        }
        // if drawing never starts or never ends, take the windows down anyway
        main.postDelayed({ if (now === p) stop(true) }, (scene.seconds * 1000).toLong() + 2500)
    }

    /** What a tap or a swipe on the card does: null is a swipe. */
    private fun act(what: PendingIntent?) {
        val p = now ?: return; val dark = p.woke != null
        if (what != null) app.startActivity(OpenActivity.intent(app, what))
        stop(true, keepOn = dark && what != null)
    }

    fun stop(sleep: Boolean, keepOn: Boolean = false) {
        val p = now ?: return; now = null
        p.card?.let { runCatching { p.wm.removeViewImmediate(it) } }
        if (sleep && !keepOn && p.woke != null) access?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        p.stage?.let { s -> if (p.woke != null && !keepOn && sleep) main.postDelayed({ runCatching { p.wm.removeViewImmediate(s) } }, 700) else runCatching { p.wm.removeViewImmediate(s) } }
        p.woke?.let { if (it.isHeld) it.release() }
    }

    /** The screen turned: fit the windows to it. */
    fun turned() {
        val p = now ?: return; val s = p.stage ?: return; val size = size(p.wm); val scale = min(1f, 1080f / min(size.x, size.y))
        val lp = s.layoutParams as WindowManager.LayoutParams; if (lp.width == size.x && lp.height == size.y) return
        lp.width = size.x; lp.height = size.y; (s as SurfaceView).let { if (scale < 1f) it.holder.setFixedSize((size.x * scale).toInt(), (size.y * scale).toInt()) }
        runCatching { p.wm.updateViewLayout(s, lp) }
    }

    private fun params(p: Playing, w: Int, h: Int) = WindowManager.LayoutParams(w, h, p.type, FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS or FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT).apply {
        title = "Iris"; layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
    }

    @Suppress("DEPRECATION") private fun size(wm: WindowManager) = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { Point(it.width(), it.height()) } else Point().also { wm.defaultDisplay.getRealSize(it) }
    private fun corner(wm: WindowManager, dp: Float): Float {
        if (Build.VERSION.SDK_INT >= 31) runCatching { wm.maximumWindowMetrics.windowInsets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.let { return it.radius.toFloat() } }
        return 28 * dp
    }
    private fun statusBar(wm: WindowManager, dp: Float): Int {
        val bar = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars()).top
        else app.resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) app.resources.getDimensionPixelSize(it) else 0 }
        return maxOf(bar, (24 * dp).toInt()) + (8 * dp).toInt()
    }
}
