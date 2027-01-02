package io.github.aimatochysia.iris

import android.graphics.Bitmap
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30.*
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One thread that draws. It wakes on the display's own beat while something plays and does nothing otherwise.
 * The graphics context stays warm for a while after an effect so the next one starts at once, then is freed.
 */
object Gl {
    private const val KEEP_MS = 60_000L
    private const val CACHE_BYTES = 64L shl 20
    private val thread = HandlerThread("iris-gl", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)

    /** Something being drawn. The caller may change [scene]'s numbers while it plays; the next frame picks them up. */
    class Show(
        @Volatile var scene: Scene, val pkg: String?, val tint: Int, val dp: Float, val corner: Float, val loop: Boolean = false,
        /** In a small picture of the screen, dots would be too small to see, so they are at least this large. */ val least: Int = 1,
        /** Ready, but not started before [go]. */ internal var waiting: Boolean = false,
        /** Gets the reason when it ended because drawing went wrong. */ val onEnd: (String?) -> Unit = {},
    ) {
        @Volatile var seed = (Math.random() * 1_000_000).toInt()
        @Volatile var alpha = 1f
        internal var target: Surface? = null
        internal var surface: EGLSurface? = null
        internal var w = 0
        internal var h = 0
        internal var start = 0L
        internal var done = false
        internal var retried = false
    }

    private class Tex(val id: Int, val cell: Int, val aspect: FloatArray, val art: FloatArray, val count: Int, val bytes: Long)

    private var display: EGLDisplay = EGL_NO_DISPLAY
    private var context: EGLContext = EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var idle: EGLSurface = EGL_NO_SURFACE
    private var program = 0
    private val at = HashMap<String, Int>()
    private val textures = LinkedHashMap<String, Tex>(8, .75f, true)
    private val shows = ArrayList<Show>()
    private var ticking = false
    private var small = 0
    private var store = 0
    private var smallW = 0
    private var smallH = 0

    // ---- called from the main thread

    /** Surfaces must be let go before Android destroys them, so [detach] waits for the drawing thread. */
    fun attach(show: Show, surface: Surface, w: Int, h: Int) = handler.post {
        show.target = surface; show.w = w; show.h = h; show.start = 0; show.done = false; show.retried = false
        val why = open(show); if (why != null) end(show, why) else { shows.add(show); if (show.waiting) load(show) else tick() }
    }

    fun go(show: Show) = handler.post { show.waiting = false; if (show in shows) tick() }

    fun resize(show: Show, w: Int, h: Int) = handler.post { show.w = w; show.h = h }

    fun detach(show: Show) {
        val gone = CountDownLatch(1)
        handler.post {
            shows.remove(show)
            show.surface?.let { eglMakeCurrent(display, idle, idle, context); eglDestroySurface(display, it) }
            show.surface = null; show.target = null; gone.countDown(); if (shows.isEmpty()) cool()
        }
        gone.await(500, TimeUnit.MILLISECONDS)
    }

    fun replay(show: Show, scene: Scene = show.scene) = handler.post { show.scene = scene; show.seed = (Math.random() * 1_000_000).toInt(); show.start = 0; show.done = false; show.retried = false; tick() }

    /** Draws one still, for the scene list. */
    fun still(scene: Scene, w: Int, h: Int, dp: Float, least: Int, then: (Bitmap?) -> Unit) = handler.post {
        then(if (!ready()) null else runCatching {
            val s = eglCreatePbufferSurface(display, config, intArrayOf(EGL_WIDTH, w, EGL_HEIGHT, h, EGL_NONE), 0)
            check(s != null && s != EGL_NO_SURFACE && eglMakeCurrent(display, s, s, context))
            draw(scene, scene.length * .46f, w, h, dp, 24 * dp, least, 7, null, 0xFF178A5C.toInt(), 1f)
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf)
            eglMakeCurrent(display, idle, idle, context); eglDestroySurface(display, s)
            val up = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); up.copyPixelsFromBuffer(buf)
            Bitmap.createBitmap(up, 0, 0, w, h, android.graphics.Matrix().apply { setScale(1f, -1f) }, false)
        }.onFailure { Log.w("Iris", "still", it) }.getOrNull())
        if (shows.isEmpty()) cool()
    }

    /** Forget loaded pictures, after one was added or removed. */
    fun forget() = handler.post { if (context != EGL_NO_CONTEXT) { textures.values.forEach { glDeleteTextures(1, intArrayOf(it.id), 0) }; textures.clear() } }

    // ---- on the drawing thread

    private fun tick() { if (!ticking) { ticking = true; handler.removeCallbacks(free); Choreographer.getInstance().postFrameCallback(::frame) } }

    private fun frame(now: Long) {
        ticking = false; var alive = false
        for (s in shows.toList()) if (!s.done && !s.waiting && s.surface != null) try { if (step(s, now)) alive = true } catch (e: Throwable) {
            // the graphics chip can lose everything it holds, mostly while the phone sleeps. Then start over, but only once
            Log.w("Iris", "drawing", e); if (!s.retried && restart()) { s.retried = true; s.start = 0; alive = true } else end(s, e.message ?: e.javaClass.simpleName)
        }
        if (alive) tick() else cool()
    }

    /** Draws the next frame. False when that was the last one. */
    private fun step(s: Show, now: Long): Boolean {
        check(eglMakeCurrent(display, s.surface, s.surface, context)) { "no place to draw, ${eglGetError()}" }
        // time starts with the first frame that can really be shown, so loading never eats into the effect
        if (s.start == 0L) { load(s); s.start = max(now, System.nanoTime()) }
        var t = (now - s.start).coerceAtLeast(0) / 1e9f * s.scene.pace
        val over = t >= s.scene.length; if (over && s.loop) { s.start = now; s.seed += 77; t = 0f }
        if (over && !s.loop) { glClearColor(0f, 0f, 0f, 0f); glClear(GL_COLOR_BUFFER_BIT); eglSwapBuffers(display, s.surface); end(s, null); return false }
        draw(s.scene, t, s.w, s.h, s.dp, s.corner, s.least, s.seed, s.pkg, s.tint, s.alpha)
        EGLExt.eglPresentationTimeANDROID(display, s.surface, now); check(eglSwapBuffers(display, s.surface)) { "the picture was not shown, ${eglGetError()}" }
        return true
    }

    private fun load(s: Show) { val n = dot(s.scene, s.dp, s.least); val one = max(1, n); val side = (min(s.w, s.h) + one - 1) / one; s.scene.layers.toList().forEach { l -> runCatching { texture(l, s.pkg, side, n > 0) } } }
    private fun end(s: Show, why: String?) { s.done = true; s.onEnd(why) }

    /** Makes a place to draw in the show's window. Null when that worked, otherwise the reason. */
    private fun open(s: Show): String? = runCatching {
        check(ready()) { "no graphics" }; val e = eglCreateWindowSurface(display, config, s.target, intArrayOf(EGL_NONE), 0)
        check(e != null && e != EGL_NO_SURFACE) { "no window to draw in, ${eglGetError()}" }; s.surface = e
    }.exceptionOrNull()?.let { Log.w("Iris", "graphics", it); it.message ?: it.javaClass.simpleName }

    private fun restart(): Boolean {
        shows.forEach { s -> s.surface?.let { runCatching { eglDestroySurface(display, it) } }; s.surface = null }; drop()
        return shows.filter { !it.done }.all { open(it) == null }
    }

    private fun cool() { handler.removeCallbacks(free); handler.postDelayed(free, KEEP_MS) }
    private val free = Runnable {
        if (shows.any { !it.done } || context == EGL_NO_CONTEXT) return@Runnable
        if (shows.isNotEmpty()) return@Runnable cool()
        drop()
    }
    private fun drop() {
        if (display != EGL_NO_DISPLAY) runCatching {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT); if (idle != EGL_NO_SURFACE) eglDestroySurface(display, idle)
            if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context); eglTerminate(display)
        }
        context = EGL_NO_CONTEXT; display = EGL_NO_DISPLAY; idle = EGL_NO_SURFACE; program = 0; small = 0; store = 0; smallW = 0; smallH = 0; at.clear(); textures.clear()
    }

    private fun ready(): Boolean {
        if (context != EGL_NO_CONTEXT) return true
        return runCatching {
            display = eglGetDisplay(EGL_DEFAULT_DISPLAY); val v = IntArray(2); check(eglInitialize(display, v, 0, v, 1))
            val want = intArrayOf(EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL_SURFACE_TYPE, EGL_WINDOW_BIT or EGL_PBUFFER_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE)
            val got = arrayOfNulls<EGLConfig>(1); check(eglChooseConfig(display, want, 0, got, 0, 1, v, 0) && v[0] > 0) { "no config" }; config = got[0]
            context = eglCreateContext(display, config, EGL_NO_CONTEXT, intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE), 0); check(context != EGL_NO_CONTEXT) { "no context" }
            idle = eglCreatePbufferSurface(display, config, intArrayOf(EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE), 0); check(eglMakeCurrent(display, idle, idle, context))
            program = glCreateProgram(); glAttachShader(program, shader(GL_VERTEX_SHADER, VERTEX)); glAttachShader(program, shader(GL_FRAGMENT_SHADER, FRAGMENT)); glLinkProgram(program)
            val ok = IntArray(1); glGetProgramiv(program, GL_LINK_STATUS, ok, 0); check(ok[0] == GL_TRUE) { glGetProgramInfoLog(program) }
            glUseProgram(program); glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        }.onFailure { Log.e("Iris", "graphics setup failed", it); drop() }.isSuccess
    }

    private fun shader(type: Int, src: String): Int {
        val s = glCreateShader(type); glShaderSource(s, src); glCompileShader(s)
        val ok = IntArray(1); glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0); check(ok[0] == GL_TRUE) { glGetShaderInfoLog(s) }; return s
    }

    private fun u(name: String) = at.getOrPut(name) { glGetUniformLocation(program, name) }

    /** All of a layer's pictures in one texture, at the smallest size that still looks sharp at the layer's largest size. */
    private fun texture(l: Layer, pkg: String?, shortSide: Int, dots: Boolean): Tex? {
        val pics = l.pics.take(MAX_PICS); if (pics.isEmpty()) return null
        val px = l.sizeMax / 100f * shortSide * if (l.motion == Motion.ZOOM) 1.6f else 1.1f
        var cell = 64; while (cell < px * .85f && cell < 1024) cell *= 2
        while (cell > 256 && cell.toLong() * cell * 4 * pics.size > 24L shl 20) cell /= 2
        if (dots) { val need = pics.maxOf(Pics::side) + 2; while (cell < need && cell < 512) cell *= 2 }
        val key = "$cell|$dots|${if (APP_ICON in pics) pkg else ""}|${pics.joinToString("|")}"
        textures[key]?.let { return it }
        val maps = pics.mapNotNull { Pics.square(it, pkg, cell, dots) }; if (maps.isEmpty()) return null
        val id = IntArray(1); glGenTextures(1, id, 0); glBindTexture(GL_TEXTURE_2D_ARRAY, id[0])
        val levels = 32 - Integer.numberOfLeadingZeros(cell); glTexStorage3D(GL_TEXTURE_2D_ARRAY, levels, GL_RGBA8, cell, cell, maps.size)
        val buf = ByteBuffer.allocateDirect(cell * cell * 4).order(ByteOrder.nativeOrder()); val aspect = FloatArray(MAX_PICS * 2) { 1f }; val art = FloatArray(MAX_PICS)
        maps.forEachIndexed { i, m ->
            buf.rewind(); m.bmp.copyPixelsToBuffer(buf); buf.rewind(); aspect[i * 2] = m.w; aspect[i * 2 + 1] = m.h; art[i] = m.art.toFloat()
            glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, 0, 0, i, cell, cell, 1, GL_RGBA, GL_UNSIGNED_BYTE, buf); m.bmp.recycle()
        }
        glGenerateMipmap(GL_TEXTURE_2D_ARRAY)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR); glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        val t = Tex(id[0], cell, aspect, art, maps.size, cell.toLong() * cell * 4 * maps.size * 4 / 3); textures[key] = t
        val old = textures.entries.iterator(); var sum = textures.values.sumOf { it.bytes }
        while (sum > CACHE_BYTES && textures.size > 1) { val e = old.next(); if (e.value === t) break; sum -= e.value.bytes; glDeleteTextures(1, intArrayOf(e.value.id), 0); old.remove() }
        return t
    }

    /** How many pixels one dot of this scene is wide, or 0 when it is smooth. */
    private fun dot(scene: Scene, dp: Float, least: Int) = if (scene.dots <= 0f) 0 else max(least, (scene.dots * dp).roundToInt())

    /** Gets the small picture ready that a scene made of dots is drawn in first. It only ever grows. False if the graphics chip has no room for it. */
    private fun small(w: Int, h: Int): Boolean {
        if (small == 0) { val n = IntArray(2); glGenFramebuffers(1, n, 0); glGenRenderbuffers(1, n, 1); small = n[0]; store = n[1] }
        glBindFramebuffer(GL_FRAMEBUFFER, small); if (w <= smallW && h <= smallH) return true
        smallW = max(w, smallW); smallH = max(h, smallH); glBindRenderbuffer(GL_RENDERBUFFER, store); glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, smallW, smallH)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, store)
        return (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE).also { if (!it) { smallW = 0; smallH = 0 } }
    }

    private fun draw(scene: Scene, time: Float, fw: Int, fh: Int, dp: Float, corner: Float, least: Int, seed: Int, pkg: String?, app: Int, fade: Float) {
        // a scene made of dots is drawn with one pixel for each dot and then enlarged, which is also much less work
        val n = dot(scene, dp, least); fun cells(size: Int, one: Int) = (size + one - 1) / one
        val one = if (n > 1 && small(cells(fw, n), cells(fh, n))) n else { glBindFramebuffer(GL_FRAMEBUFFER, 0); 1 }; val w = cells(fw, one); val h = cells(fh, one)
        glViewport(0, 0, w, h); glClearColor(0f, 0f, 0f, 0f); glClear(GL_COLOR_BUFFER_BIT)
        val rad = (Math.PI / 180).toFloat()
        scene.layers.toList().forEachIndexed { k, l ->
            val t = time - l.delay; val len = max(.5f, scene.length - l.delay)
            if (l.off || t < 0 || t > len) return@forEachIndexed
            val tex = texture(l, pkg, min(w, h), n > 0) ?: return@forEachIndexed
            glBindTexture(GL_TEXTURE_2D_ARRAY, tex.id); glUniform2fv(u("uAsp"), MAX_PICS, tex.aspect, 0); glUniform1fv(u("uArt"), MAX_PICS, tex.art, 0); glUniform1f(u("uCell"), tex.cell.toFloat()); glUniform1f(u("uHard"), if (n > 0) 1f else 0f)
            glUniform2f(u("uRes"), w.toFloat(), h.toFloat()); glUniform2f(u("uSize"), l.sizeMin, l.sizeMax); glUniform2f(u("uSpeed"), l.speedMin, l.speedMax)
            glUniform1f(u("uT"), t); glUniform1f(u("uL"), len); glUniform1f(u("uDir"), l.dir * rad); glUniform1f(u("uVar"), l.vary * rad)
            glUniform1f(u("uLinger"), l.linger); glUniform1f(u("uIn"), l.easeIn); glUniform1f(u("uOut"), l.easeOut); glUniform1f(u("uSway"), l.sway); glUniform1f(u("uSpin"), l.spin)
            glUniform2f(u("uAlpha"), l.alphaMin * scene.alpha * fade, l.alphaMax * scene.alpha * fade); glUniform1f(u("uRag"), scene.uneven); glUniform1f(u("uStag"), l.stagger); glUniform1f(u("uRev"), if (l.reverse) 1f else 0f); glUniform1f(u("uFace"), if (l.face) 1f else 0f)
            glUniform1f(u("uCorner"), corner / one); glUniform1f(u("uAdd"), if (l.glow) 1f else 0f)
            val c = when { l.tint == "app" -> app; l.tint.startsWith("#") -> l.tint.drop(1).toInt(16); else -> null }
            if (c == null) glUniform4f(u("uTint"), 0f, 0f, 0f, 0f) else glUniform4f(u("uTint"), (c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f, 1f)
            glUniform1i(u("uMotion"), l.motion.ordinal); glUniform1i(u("uN"), l.count); glUniform1i(u("uImgN"), tex.count); glUniform1i(u("uArea"), l.area.ordinal); glUniform1i(u("uSeed"), seed + k * 101)
            glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, l.count)
        }
        if (one > 1) {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0); glBlitFramebuffer(0, 0, w, h, 0, fh - h * one, w * one, fh, GL_COLOR_BUFFER_BIT, GL_NEAREST)
            glInvalidateFramebuffer(GL_READ_FRAMEBUFFER, 1, intArrayOf(GL_COLOR_ATTACHMENT0), 0); glBindFramebuffer(GL_FRAMEBUFFER, 0)
        }
    }
}
