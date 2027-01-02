package io.github.aimatochysia.iris

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.*
import kotlin.math.min

/** How a request to play went, in words for the list of recent notifications. */
class Outcome(val played: Boolean, val text: String)

/** Puts an effect on the screen and takes it off again. Main thread only. */
object Player {
    var access: AccessibilityService? = null
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val power by lazy { app.getSystemService(PowerManager::class.java) }
    private val lock by lazy { app.getSystemService(KeyguardManager::class.java) }
    private val screen by lazy { app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) }
    private var now: Playing? = null
    private var offAt = 0L
    fun init(c: Context) { app = c.applicationContext }

    /** [woke] is there when the screen was off and Iris turned it on. */
    private class Playing(val scene: Scene, val pkg: String, val wm: WindowManager, val stage: SurfaceView, val woke: PowerManager.WakeLock?) {
        lateinit var show: Gl.Show
        var since = SystemClock.elapsedRealtime(); var lit = woke == null; var locked = false; var touched = false
    }

    fun show(scene: Scene, pkg: String, again: Boolean = false, tint: () -> Int): Outcome {
        fun no(why: String) = Outcome(false, "No effect: $why")
        // while an effect plays that turned the screen on, the screen still counts as off
        val last = now; val dark = !power.isInteractive || last?.woke != null && !last.touched || SystemClock.elapsedRealtime() - offAt < 1500; val locked = lock.isKeyguardLocked; val service = access
        when {
            !again && last != null && last.scene === scene && SystemClock.elapsedRealtime() - last.since < scene.seconds * 600 -> return Outcome(true, "“${scene.name}” was already playing")
            dark && !Store.screenOff -> return no("the screen was off")
            locked && !dark && !Store.lockScreen -> return no("the phone was locked")
            (dark || locked) && service == null -> return no("Accessibility is not connected, and only that can draw over the lock screen")
            service == null && !Allowed.overlay(app) -> return no("Iris may not draw over other apps yet")
            Store.saver && power.isPowerSaveMode -> return no("battery saver is on")
        }
        stop(false)
        // Over an open app a normal overlay is better, because the phone's own pop-up sits in front of it and stays readable. Only accessibility can cover the lock screen.
        for (c in if (dark || locked) listOf(service) else listOf(app.takeIf(Allowed::overlay), service)) try {
            put(c ?: continue, scene, pkg, tint, dark)
            return Outcome(true, "Played “${scene.name}”" + if (dark) ", the screen was off" else if (locked) ", on the lock screen" else "")
        } catch (e: Exception) { Log.w("Iris", "window", e) }
        return no("Android refused the window")
    }

    private fun put(c: Context, scene: Scene, pkg: String, tint: () -> Int, dark: Boolean) {
        val over = c is AccessibilityService; val black = dark && Store.black
        val ctx = if (!over && Build.VERSION.SDK_INT >= 30) app.createDisplayContext(screen).createWindowContext(TYPE_APPLICATION_OVERLAY, null) else c
        val wm = ctx.getSystemService(WindowManager::class.java); val dp = app.resources.displayMetrics.density; val size = size(wm); val stage = SurfaceView(ctx)
        // two ways to turn the screen on, because Android has been making each of them harder: this one, and the flag on the window
        @Suppress("DEPRECATION") val woke = if (!dark) null else power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "iris:show").apply { setReferenceCounted(false) }
        val p = Playing(scene, pkg, wm, stage, woke)
        val scale = scale(size, scene)
        p.show = Gl.Show(scene, pkg, if (scene.layers.any { it.tint == "app" && !it.off }) tint() else 0, dp * scale, corner(wm, dp) * scale, waiting = dark) { why ->
            main.post { if (now === p) { if (why != null) Diary.note("Drawing failed: $why", pkg); stop(true) } }
        }
        stage.setZOrderOnTop(true); stage.holder.setFormat(PixelFormat.TRANSLUCENT); fit(stage, size, scale)
        stage.holder.addCallback(object : SurfaceHolder.Callback {
            var on = false
            override fun surfaceCreated(h: SurfaceHolder) {}
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) { if (on) Gl.resize(p.show, w, hh) else { on = true; Gl.attach(p.show, h.surface, w, hh) } }
            override fun surfaceDestroyed(h: SurfaceHolder) { on = false; Gl.detach(p.show) }
        })
        if (black) stage.setBackgroundColor(Color.BLACK) // as if the display were still off
        // touching the phone keeps the screen on afterwards, and ends the black at once
        stage.setOnTouchListener { _, e -> p.touched = p.touched || black || e.actionMasked == MotionEvent.ACTION_OUTSIDE; if (black) stop(true); black }

        val long = (scene.seconds * 1000).toLong() + LIGHT_MS
        if (!black) woke?.acquire(long + 3000)
        try { wm.addView(stage, params(if (over) TYPE_ACCESSIBILITY_OVERLAY else TYPE_APPLICATION_OVERLAY, size, dark, !black, over)) } catch (e: Exception) { if (woke?.isHeld == true) woke.release(); throw e }
        if (black) woke?.acquire(long + 3000) // in this order, or the lock screen flashes by
        now = p; if (dark) light(p, SystemClock.elapsedRealtime()) else begin(p)
    }

    /** Waits for the screen, which takes a moment to turn on. Otherwise the start of the effect would play in the dark. */
    private fun light(p: Playing, since: Long) {
        if (now !== p) return; val waited = SystemClock.elapsedRealtime() - since
        when {
            power.isInteractive && (screen.state == Display.STATE_ON || waited > LIGHT_MS / 2) -> {
                p.lit = true; p.locked = lock.isKeyguardLocked; Gl.go(p.show); begin(p)
                // left in place, this flag would turn the screen on again after the user turns it off
                val lp = p.stage.layoutParams as WindowManager.LayoutParams; @Suppress("DEPRECATION") run { lp.flags = lp.flags and FLAG_TURN_SCREEN_ON.inv() }; runCatching { p.wm.updateViewLayout(p.stage, lp) }
            }
            waited < LIGHT_MS -> main.postDelayed({ light(p, since) }, 40)
            else -> { Diary.note("The phone did not let Iris turn the screen on", p.pkg); stop(false) }
        }
    }

    private fun begin(p: Playing) {
        p.since = SystemClock.elapsedRealtime()
        // if drawing never starts or never ends, take the window down anyway
        main.postDelayed({ if (now === p) stop(true) }, (p.scene.seconds * 1000).toLong() + 2500)
    }

    /** [done] means the effect is over. If it had turned the screen on, the screen goes off again, unless someone has touched or unlocked the phone by now. */
    fun stop(done: Boolean) {
        val p = now ?: return; now = null
        val off = done && p.woke != null && !p.touched && power.isInteractive && (!p.locked || lock.isKeyguardLocked) && access?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true
        if (off) offAt = SystemClock.elapsedRealtime()
        val away = { runCatching { p.wm.removeViewImmediate(p.stage) }; Unit }
        if (off && Store.black) main.postDelayed(away, 700) else away()
        if (p.woke?.isHeld == true) p.woke.release()
    }

    /** The screen went off, by the button or by itself. */
    fun screenOff() { if (now?.lit == true && !power.isInteractive) stop(false) }

    /** The screen turned: fit the window to it. */
    fun turned() {
        val p = now ?: return; val size = size(p.wm); val lp = p.stage.layoutParams as WindowManager.LayoutParams; if (lp.width == size.x && lp.height == size.y) return
        lp.width = size.x; lp.height = size.y; fit(p.stage, size, scale(size, p.scene)); runCatching { p.wm.updateViewLayout(p.stage, lp) }
    }

    /** More than 1080 pixels across can't be told apart in motion, so larger tablets draw smaller and the display scales it up for free. Dots are little work anyway, and would get blurred edges. */
    private fun scale(size: Point, scene: Scene) = if (scene.dots > 0f) 1f else min(1f, 1080f / min(size.x, size.y))
    private fun fit(stage: SurfaceView, size: Point, scale: Float) { if (scale < 1f) stage.holder.setFixedSize((size.x * scale).toInt(), (size.y * scale).toInt()) }

    @Suppress("DEPRECATION")
    private fun params(type: Int, size: Point, dark: Boolean, through: Boolean, trusted: Boolean) = WindowManager.LayoutParams(size.x, size.y, type, FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS or FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT).apply {
        title = "Iris"; gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
        if (dark) flags = flags or FLAG_TURN_SCREEN_ON
        if (through) flags = flags or FLAG_NOT_TOUCHABLE or FLAG_WATCH_OUTSIDE_TOUCH
        // since Android 12, touches only pass through a normal overlay that is a little see-through
        if (!trusted && Build.VERSION.SDK_INT >= 31) alpha = app.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch
    }

    @Suppress("DEPRECATION") private fun size(wm: WindowManager) = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { Point(it.width(), it.height()) } else Point().also { wm.defaultDisplay.getRealSize(it) }
    private fun corner(wm: WindowManager, dp: Float): Float {
        if (Build.VERSION.SDK_INT >= 31) runCatching { wm.maximumWindowMetrics.windowInsets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.let { return it.radius.toFloat() } }
        return 28 * dp
    }

    private const val LIGHT_MS = 3000L
}
