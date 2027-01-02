package io.github.aimatochysia.iris

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Toast
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

@SuppressLint("SetTextI18n")
class MainActivity : Activity() {
    private enum class Tab(val label: String) { SCENES("Scenes"), EDIT("Edit"), RULES("Rules"), SETUP("Setup") }

    private lateinit var k: Kit
    private val look get() = k.look
    private val main = Handler(Looper.getMainLooper())
    private var tab = Tab.SCENES
    private var scene = Store.scenes.first()
    private var layerAt = 0
    private val layer get() = scene.layers[layerAt.coerceIn(0, scene.layers.size - 1).also { layerAt = it }]
    private val undo = ArrayDeque<String>()
    private var last = ""
    private var show: Gl.Show? = null
    private var canvas: Surface? = null
    private lateinit var preview: TextureView
    private lateinit var pages: ScrollView
    private lateinit var tabs: LinearLayout
    private lateinit var bar: LinearLayout
    private lateinit var sceneName: android.widget.TextView
    private val stills = HashMap<String, Bitmap>()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        b?.let { s -> tab = Tab.entries[s.getInt("tab")]; Store.scenes.find { it.id == s.getString("scene") }?.let { scene = it } }
        if (b == null && (!Allowed.listening(this) || intent.getBooleanExtra("setup", false))) tab = Tab.SETUP
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(Listener.TEST_CHANNEL, "Test notifications", NotificationManager.IMPORTANCE_HIGH))
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false) else @Suppress("DEPRECATION") { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
        last = snapshot(); build(); window.decorView.viewTreeObserver.addOnDrawListener { drawn = true }
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("tab", tab.ordinal); o.putString("scene", scene.id) }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); build() }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (i.getBooleanExtra("setup", false)) { tab = Tab.SETUP; page(true) } }
    override fun onResume() {
        super.onResume(); if (tab == Tab.SETUP) page(); Guard.sync(this); if (Build.VERSION.SDK_INT < 29) main.postDelayed(thaw, 1000)
        Updates.check(false) { r, _ -> if (r != null && !isDestroyed) offer(r) }
    }
    override fun onPause() { super.onPause(); mark(); main.removeCallbacks(thaw) }
    private var drawn = false
    /** After the screen was off, Android 9 sometimes doesn't give a window its surface back, and then the page seems frozen. The preview always moves, so that shows here. Any change to the window makes it ask again. */
    private val thaw: Runnable = object : Runnable { override fun run() { if (!drawn) window.attributes = window.attributes; drawn = false; main.postDelayed(this, 1000) } }
    // the small copy of the screen would go on drawing behind other apps, and with the screen off
    override fun onStop() { show?.let(Gl::detach); super.onStop() }
    override fun onStart() { super.onStart(); val s = show; val c = canvas; if (s != null && c != null) Gl.attach(s, c, preview.width, preview.height) }

    // ---- frame: a small copy of this screen, and the page beside or below it

    private fun build() {
        k = Kit(this, Look(this)); stills.clear()
        val wide = resources.configuration.run { screenWidthDp >= 700 || screenWidthDp > screenHeightDp }
        val root = LinearLayout(this).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; setBackgroundColor(look.ground) }
        root.setOnApplyWindowInsetsListener { v, i ->
            if (Build.VERSION.SDK_INT >= 30) { val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()); v.setPadding(s.left, s.top, s.right, s.bottom) }
            else @Suppress("DEPRECATION") v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
            i
        }
        val m = resources.displayMetrics.let { d -> if (Build.VERSION.SDK_INT >= 30) windowManager.maximumWindowMetrics.bounds.let { it.width() to it.height() } else d.widthPixels to d.heightPixels }
        root.addView(stage(m.first, m.second, wide), if (wide) LinearLayout.LayoutParams(0, -1, .42f) else LinearLayout.LayoutParams(-1, -2))

        val panel = k.column().apply { background = GradientDrawable().apply { setColor(look.panel); val r = k.dp(28).toFloat(); cornerRadii = if (wide) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r) else floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }; clipToOutline = true }
        tabs = k.row().apply { setPadding(k.dp(10), k.dp(10), k.dp(10), k.dp(8)) }; panel.addView(tabs)
        pages = ScrollView(this).apply { isFillViewport = false; clipToPadding = false; setPadding(k.dp(18), k.dp(8), k.dp(18), k.dp(28)) }; panel.addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        bar = k.row().apply { setPadding(k.dp(18), k.dp(8), k.dp(18), k.dp(10)); setBackgroundColor(look.well) }; panel.addView(bar)
        root.addView(panel, if (wide) LinearLayout.LayoutParams(0, -1, .58f) else LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root); page(true); root.requestApplyInsets()
    }

    private fun stage(sw: Int, sh: Int, wide: Boolean): View {
        val box = k.column().apply { gravity = Gravity.CENTER; setPadding(k.dp(16), k.dp(12), k.dp(16), k.dp(14)) }
        val holder = if (wide) k.column().apply { gravity = Gravity.CENTER_HORIZONTAL } else k.row(); box.addView(holder, LinearLayout.LayoutParams(-1, -2))
        val real = resources.displayMetrics
        var h = (if (wide) real.heightPixels * .62f else real.heightPixels * .29f); var w = h * sw / sh; val room = real.widthPixels * (if (wide) .42f else .5f) - k.dp(32); if (w > room) { w = room; h = w * sh / sw }
        val screen = FrameLayout(this).apply { background = sky(); clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, k.dp(16).toFloat()) }; contentDescription = "Preview. Tap to play again."; setOnClickListener { play() } }
        val t = TextureView(this).apply { isOpaque = false }; preview = t; screen.addView(t)
        val small = w / sw
        t.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            var surface: Surface? = null; var mine: Gl.Show? = null
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
                val f = Surface(s); surface = f; mine = Gl.Show(scene, packageName, look.pick, real.density * small, 28 * real.density * small, loop = true); show = mine; canvas = f; Gl.attach(mine!!, f, w, h)
            }
            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) { mine?.let { Gl.resize(it, w, h) } }
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { mine?.let { Gl.detach(it); if (show === it) { show = null; canvas = null } }; surface?.release(); return true }
            override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
        }
        holder.addView(screen, LinearLayout.LayoutParams(w.roundToInt(), h.roundToInt()))
        val side = k.column(); holder.addView(side, if (wide) LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(12) } else LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(14) })
        sceneName = k.text(scene.name, 20f, 0xFFFFFFFF.toInt(), true); side.addView(sceneName)
        val go = if (wide) k.row() else k.column(); side.add(go, top = 10)
        fun b(s: String, f: () -> Unit) = k.text(s, 15f, look.onSun, true).apply { gravity = Gravity.CENTER; minHeight = k.dp(48); setPadding(k.dp(12), k.dp(6), k.dp(12), k.dp(6)); background = k.touch(round(look.sun, 14f), 14f); setOnClickListener { f() } }
        go.addView(b("Play full screen") { full() }, if (wide) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2))
        go.addView(b("Test in 5 seconds") { test() }, if (wide) LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(8) } else LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(8) })
        return box
    }

    private fun sky(): GradientDrawable {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, when (h) { in 7..16 -> intArrayOf(0xFF4A94E4.toInt(), 0xFFC3E2FA.toInt()); in 17..19, in 5..6 -> intArrayOf(0xFF6B78C9.toInt(), 0xFFFFB37E.toInt()); else -> intArrayOf(0xFF0F1539.toInt(), 0xFF4B3F86.toInt()) })
    }

    private fun play() { show?.let { Gl.replay(it, scene) }; sceneName.text = scene.name }
    private fun full() {
        if (Player.access == null && !Allowed.overlay(this)) { say("Allow drawing first, under Setup"); tab = Tab.SETUP; return page(true) }
        Player.show(scene, packageName, again = true) { 0xFF4A3FB5.toInt() }.let { if (!it.played) say(it.text) }
    }

    /** A real notification, so the whole path is tried. Five seconds is enough to lock the phone or turn the screen off. */
    private fun test() {
        if (!Allowed.listening(this)) { say("Allow notification access first"); tab = Tab.SETUP; return page(true) }
        if (!Allowed.notify(this)) return requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2)
        say("Coming in 5 seconds. Lock the screen or open another app to try it there."); val id = scene.id; val app = applicationContext
        // with the screen off the processor would sleep too, and the test would come minutes late
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iris:test").acquire(6000)
        main.postDelayed({
            val n = Notification.Builder(app, Listener.TEST_CHANNEL).setSmallIcon(R.drawable.ic_note).setColor(0xFF4A3FB5.toInt()).setContentTitle("Maya").setContentText("Are you close? We got the table by the window.").setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)).setTimeoutAfter(60_000).addExtras(Bundle().apply { putString(Listener.TEST_SCENE, id) }).build()
            app.getSystemService(NotificationManager::class.java).notify("test", System.currentTimeMillis().toInt(), n)
        }, 5000)
    }
    override fun onRequestPermissionsResult(code: Int, p: Array<String>, r: IntArray) {
        // after two refusals Android no longer asks, and only its settings can change it
        if (code == 2 && Allowed.notify(this)) test() else if (code == 3) if (Allowed.notify(this)) page() else if (!shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS")) open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }
    private fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---- pages

    private fun page(top: Boolean = false) {
        // a tap would get lost on a tab that is just being replaced
        if (tabs.tag != tab) { tabs.tag = tab; tabs.removeAllViews(); Tab.entries.forEach { t -> tabs.addView(k.text(t.label, 15f, if (t == tab) look.on else look.sub, true).apply { gravity = Gravity.CENTER; minHeight = k.dp(48); isSelected = t == tab; background = k.touch(round(if (t == tab) look.pick else 0, 18f), 18f); setOnClickListener { tab = t; page(true) } }, LinearLayout.LayoutParams(0, -2, 1f)) } }
        // stays in sight below the scenes, however far down the chosen one is
        bar.removeAllViews(); bar.visibility = if (tab == Tab.SCENES) View.VISIBLE else View.GONE
        if (tab == Tab.SCENES) {
            bar.addView(k.column().apply { addView(k.text(scene.name, 15f, bold = true)); addView(k.text(timesOf(scene.id, Store.rules, Store.bands), 14f, look.sub)) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = k.dp(10) })
            if (Store.bands.any { it.to != scene.id }) bar.addView(k.button("Use for all", true) { useForAll(scene) })
        }
        val y = pages.scrollY; pages.removeAllViews()
        pages.addView(when (tab) { Tab.SCENES -> scenes(); Tab.EDIT -> edit(); Tab.RULES -> rules(); Tab.SETUP -> setup() }); pages.post { pages.scrollTo(0, if (top) 0 else y) }
    }

    private fun snapshot() = JSONObject().put("s", scene.json()).put("l", layerAt).toString()
    /** Saves, and remembers the step for undo. */
    private fun mark() { val s = snapshot(); if (s != last) { if (last.isNotEmpty()) undo.addLast(last); if (undo.size > 50) undo.removeFirst(); last = s; Store.save() } }
    private fun changed() { mark(); page(); play() }

    private fun scenes(): View = k.column().apply {
        addView(k.title("Scenes")); addView(k.text("Tap one to play it. Change it under Edit, and choose when it plays under Rules.", 15f, look.sub))
        val grid = Flow(context, k.dp(12), k.dp(104))
        Store.scenes.forEach { s ->
            grid.addView(k.column().apply {
                val im = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = still(s); outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; if (s === scene) foreground = round(0, 16f).apply { setStroke(k.dp(4), look.pick) } }
                addView(im, LinearLayout.LayoutParams(-1, k.dp(136))); add(k.text(s.name, 15f, bold = true), top = 6)
                add(k.text(if (s.layers.size == 1) "1 layer" else "${s.layers.size} layers", 14f, look.sub)); contentDescription = s.name; isSelected = s === scene
                setOnClickListener { select(s); page() }; setOnLongClickListener { menu(s); true }
                val key = s.json().toString(); stills[key]?.let(im::setImageBitmap) ?: Gl.still(s, k.dp(104), k.dp(136), resources.displayMetrics.density * .3f) { b -> main.post { if (b != null) { stills[key] = b; im.setImageBitmap(b) } } }
            })
        }
        add(grid, top = 14)
        val more = Flow(context, k.dp(8)); add(more, top = 20)
        more.addView(k.button("New scene", true) { val s = Scene("New scene"); Store.scenes += s; select(s); Store.save(); tab = Tab.EDIT; page(true) })
        more.addView(k.button("Paste a scene") { paste() })
        val gone = presets().filter { p -> Store.scenes.none { it.id == p.id } }; if (gone.isNotEmpty()) more.addView(k.button("Bring back ${gone.size} removed") { Store.scenes += gone; Store.save(); page() })
    }
    private fun still(s: Scene) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (Regex("night|star|firework|comet|lantern|zoom|storm", RegexOption.IGNORE_CASE).containsMatchIn(s.name)) intArrayOf(0xFF141A44.toInt(), 0xFF4B3F86.toInt()) else intArrayOf(0xFF5B9FE6.toInt(), 0xFFCFE8FB.toInt())).apply { cornerRadius = k.dp(16).toFloat() }
    private fun select(s: Scene) { mark(); scene = s; layerAt = 0; undo.clear(); last = snapshot(); play() }
    private fun menu(s: Scene) = pickOne(s.name, listOf("Duplicate", "Copy settings", "Delete")) { i ->
        when (i) { 0 -> { val c = s.copy().also { it.name = s.name + " copy" }; Store.scenes.add(Store.scenes.indexOf(s) + 1, c); select(c) }; 1 -> copy(s); 2 -> delete(s) }; Store.save(); page()
    }
    private fun useForAll(s: Scene) {
        fun go() { Store.bands.clear(); Store.bands += Band(0, s.id); Store.save(); page() }
        if (Store.bands.size < 2) go() else ask("Play “${s.name}” for all notifications? This replaces your times of day." + if (Store.rules.any { it.value.isNotBlank() }) " The special cases under Rules still come first." else "", "Use it", ::go)
    }
    private fun delete(s: Scene) { if (Store.scenes.size == 1) return say("Keep at least one scene"); Store.scenes.remove(s); if (scene === s) select(Store.scenes.first()) }
    private fun copy(s: Scene) = clip("Iris scene", s.json().toString(1))
    private fun paste() {
        val t = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val s = runCatching { Scene.of(JSONObject(t), newId = true) }.getOrNull() ?: return say("Copy a scene's settings first, here or in the mockup")
        Store.scenes += s; Store.save(); select(s); page(true)
    }

    private fun slide(label: String, lo: Float, hi: Float, step: Float, v: FloatArray, say: (FloatArray) -> String, set: (FloatArray) -> Unit) = Slider(this, look, label, lo, hi, step, v, say, { set(it) }, { mark() })

    private fun edit(): View = k.column().apply {
        val s = scene; val l = layer; val m = l.motion
        val name = field(s.name, "Scene name") { s.name = it.ifBlank { "Scene" }; sceneName.text = s.name }; addView(name)
        val top = Flow(context, k.dp(8)); add(top, top = 8)
        top.addView(k.button("Undo", on = undo.isNotEmpty()) { undo.removeLastOrNull()?.let { u -> val j = JSONObject(u); val back = Scene.of(j.getJSONObject("s")); val at = Store.scenes.indexOf(scene); if (at >= 0) Store.scenes[at] = back; scene = back; layerAt = j.getInt("l"); last = u; Store.save(); page(); play() } })
        top.addView(k.button("Duplicate") { menuDuplicate(s) }); top.addView(k.button("Copy settings") { copy(s) }); top.addView(k.button("Delete") { ask("Delete “${s.name}”?", "Delete") { delete(s); Store.save(); tab = Tab.SCENES; page(true) } })
        val pc = { v: Float -> "${(v * 100).roundToInt()}%" }; val sec = { v: Float -> String.format(Locale.US, "%.1f s", v) }

        add(k.head("The whole scene")); val all = Flow(context, k.dp(18), k.dp(230)); add(all)
        all.addView(slide("Length at normal speed", 2f, 15f, .5f, floatArrayOf(s.length), { sec(it[0]) }) { s.length = it[0] })
        all.addView(slide("Speed", .3f, 3f, .1f, floatArrayOf(s.pace), { String.format(Locale.US, "%.1f×", it[0]) }) { s.pace = it[0] })
        all.addView(slide("Opacity", .1f, 1f, .05f, floatArrayOf(s.alpha), { pc(it[0]) }) { s.alpha = it[0] })
        if (s.layers.any { it.motion.travels }) all.addView(slide("Uneven start and end", 0f, 1f, .05f, floatArrayOf(s.uneven), { pc(it[0]) }) { s.uneven = it[0] })

        add(k.head("Layers, all playing together"))
        s.layers.forEachIndexed { i, x ->
            val sel = i == layerAt; val c = if (sel) look.on else look.ink
            val r = k.row().apply { background = round(if (sel) look.pick else look.well, 16f); setPadding(k.dp(4), 0, k.dp(4), 0) }; add(r, top = 6)
            r.addView(k.text("${x.name}  ·  ${x.motion.label}", 16f, c, true).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = k.dp(50); setPadding(k.dp(12), 0, 0, 0); alpha = if (x.off) .5f else 1f; setOnClickListener { layerAt = i; page() } }, LinearLayout.LayoutParams(0, -2, 1f))
            fun act(t: String, d: String, f: () -> Unit) = r.addView(k.text(t, 19f, c).apply { gravity = Gravity.CENTER; contentDescription = d; setOnClickListener { f() } }, LinearLayout.LayoutParams(k.dp(44), k.dp(48)))
            act(if (x.off) "○" else "●", if (x.off) "Show ${x.name}" else "Hide ${x.name}") { x.off = !x.off; changed() }
            if (i > 0) act("↑", "Move ${x.name} to the back") { s.layers.add(i - 1, s.layers.removeAt(i)); layerAt = i - 1; changed() }
            if (s.layers.size > 1) act("✕", "Remove ${x.name}") { s.layers.removeAt(i); layerAt = 0; changed() }
        }
        val add = Flow(context, k.dp(8)); add(add, top = 10)
        add.addView(k.button("Add a layer", true) { if (s.layers.size >= 12) say("12 layers is the most") else { s.layers.add(0, Layer("Layer ${s.layers.size + 1}", Motion.FLOAT, listOf("✨"), 10, 6f, 18f, dir = 270f, sway = .6f)); layerAt = 0; changed() } })
        add.addView(k.button("Surprise me") { surprise(l); changed() })

        add(k.head("Pictures in “${l.name}”")); add(k.text("Pick as many as you like. Each one that appears is chosen at random from these.", 15f, look.sub))
        val row = k.row(); add(row, top = 8)
        row.addView(k.text("Add images", 15f, look.onSun, true).apply { gravity = Gravity.CENTER; minHeight = k.dp(50); setPadding(k.dp(18), 0, k.dp(18), 0); background = k.touch(round(look.sun, 14f), 14f); setOnClickListener { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 1) } })
        val emo = field("", "Any emoji") {}; row.addView(emo, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(8) })
        emo.setOnEditorActionListener { v, _, _ -> val got = emojis(v.text.toString()); if (got.isNotEmpty()) { l.pics = (l.pics + got).distinct().take(MAX_PICS); changed() }; true }
        val pics = Flow(context, k.dp(8), k.dp(58)); add(pics, top = 10); val cell = k.dp(52)
        (Pics.imports() + APP_ICON + (l.pics.filter { !Pics.isImage(it) && it != APP_ICON } + EMOJI.filter(Pics::has)).distinct() + ART).forEach { id ->
            val on = id in l.pics
            pics.addView(ImageView(context).apply {
                background = round(look.tile, 14f); if (on) foreground = round(0, 14f).apply { setStroke(k.dp(3), look.pick) }; setPadding(k.dp(6), k.dp(6), k.dp(6), k.dp(6)); minimumHeight = k.dp(58); alpha = if (on) 1f else .7f
                contentDescription = when { id == APP_ICON -> "Icon of the app"; Pics.isImport(id) -> "Your picture"; Pics.isImage(id) -> id.drop(4).replace('-', ' '); else -> id }; isSelected = on
                Pics.square(id, packageName, cell)?.let { setImageBitmap(it.first) }
                setOnClickListener { if (!on && l.pics.size >= MAX_PICS) say("$MAX_PICS pictures is the most") else if (on && l.pics.size == 1) say("A layer needs at least one picture") else { l.pics = if (on) l.pics - id else l.pics + id; changed() } }
                if (Pics.isImport(id)) setOnLongClickListener { ask("Remove this picture from Iris?", "Remove") { Store.scenes.forEach { sc -> sc.layers.forEach { x -> if (id in x.pics) x.pics = (x.pics - id).ifEmpty { listOf("☁️") } } }; Pics.remove(id); Gl.forget(); changed() }; true }
            })
        }

        add(k.head("Movement")); val moves = Flow(context, k.dp(6)); add(moves); Motion.entries.forEach { x -> moves.addView(k.chip(x.label, x == m) { l.motion = x; changed() }) }
        if (m.aims) {
            val r = k.row(); add(r, top = 14); lateinit var dial: Dial
            val dir = slide(if (m == Motion.BURST) "Falls towards" else "Direction", 0f, 359f, 1f, floatArrayOf(l.dir), { "${way(it[0])}, ${it[0].roundToInt()}°" }) { l.dir = it[0]; dial.angle = it[0]; dial.invalidate() }
            dial = Dial(context, look, l.dir, { l.dir = it; dir.set(it) }, { mark() }); r.addView(dial)
            r.addView(k.column().apply { addView(dir); if (m != Motion.BURST) addView(slide("Direction spread", 0f, 90f, 1f, floatArrayOf(l.vary), { "±${it[0].roundToInt()}°" }) { l.vary = it[0] }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(16) })
        }
        val grid = Flow(context, k.dp(18), k.dp(230)); add(grid, top = 10)
        fun one(t: String, lo: Float, hi: Float, st: Float, v: Float, f: (Float) -> String, set: (Float) -> Unit) = grid.addView(slide(t, lo, hi, st, floatArrayOf(ranged(v, lo, hi)), { f(it[0]) }) { set(it[0]) })
        one("How many", 1f, 160f, 1f, l.count.toFloat(), { "${it.roundToInt()}" }) { l.count = it.roundToInt() }
        grid.addView(slide("Random size", 2f, 120f, 1f, floatArrayOf(l.sizeMin, l.sizeMax), { "${it[0].roundToInt()} to ${it[1].roundToInt()}% of the screen" }) { l.sizeMin = it[0]; l.sizeMax = it[1] })
        grid.addView(slide("Random speed", .2f, 4f, .1f, floatArrayOf(l.speedMin, l.speedMax), { String.format(Locale.US, "%.1f× to %.1f×", it[0], it[1]) }) { l.speedMin = it[0]; l.speedMax = it[1] })
        one("Ease in", 0f, 3f, .1f, l.easeIn, sec) { l.easeIn = it }; one("Ease out", 0f, 3f, .1f, l.easeOut, sec) { l.easeOut = it }
        if (m == Motion.DRIFT) one("Slow down mid-screen", 0f, 1f, .05f, l.linger, pc) { l.linger = it }
        if (m == Motion.DRIFT || m == Motion.EDGE) one(if (m == Motion.EDGE) "Comet tail" else "Spread over time", 0f, 1f, .05f, l.stagger, pc) { l.stagger = it }
        if (m.sways) one("Sway", 0f, 2f, .05f, l.sway, pc) { l.sway = it }
        one("Spin", 0f, 2f, .05f, l.spin, pc) { l.spin = it }; grid.addView(slide("Random opacity", .1f, 1f, .05f, floatArrayOf(l.alphaMin, l.alphaMax), { "${pc(it[0])} to ${pc(it[1])}" }) { l.alphaMin = it[0]; l.alphaMax = it[1] }); one("Starts after", 0f, 5f, .1f, l.delay, sec) { l.delay = it }
        add(k.text("Where on the screen", 15f), top = 8); add(k.choice("Where on the screen", l.area.label) { pickOne("Where on the screen", Area.entries.map { it.label }) { l.area = Area.entries[it]; changed() } }, top = 4)
        val tints = listOf("" to "As drawn", "app" to "Colour of the app", "#FF5FA2" to "Pink", "#FFD23F" to "Yellow", "#4FC3F7" to "Sky blue", "#7BD88F" to "Green", "#B388FF" to "Violet", "#FFFFFF" to "White")
        add(k.text("Colour", 15f), top = 12); add(k.choice("Colour", tints.find { it.first.equals(l.tint, true) }?.second ?: l.tint) { pickOne("Colour", tints.map { it.second } + "Another colour…") { i -> if (i < tints.size) { l.tint = tints[i].first; changed() } else type("Colour, such as #33AAFF", l.tint) { t -> if (Regex("#[0-9a-fA-F]{6}").matches(t)) { l.tint = t; changed() } else say("Write it like #33AAFF") } } }, top = 4)
        add(k.switch("Glow like light", null, l.glow) { l.glow = it; mark() }, top = 6); add(k.switch("Point the way it moves", null, l.face) { l.face = it; mark() }); if (m.reverses) add(k.switch("Run it backwards", null, l.reverse) { l.reverse = it; mark() })
        add(k.button("Rename this layer") { type("Layer name", l.name) { l.name = it.ifBlank { "Layer" }.take(40); changed() } }, top = 8)
    }
    private fun menuDuplicate(s: Scene) { val c = s.copy().also { it.name = s.name + " copy" }; Store.scenes.add(Store.scenes.indexOf(s) + 1, c); select(c); Store.save(); page(true); say("Now editing the copy") }
    private fun way(d: Float) = listOf("right", "down right", "down", "down left", "left", "up left", "up", "up right")[(d / 45).roundToInt() % 8]
    private fun surprise(l: Layer) {
        fun r(a: Double, b: Double) = (a + Math.random() * (b - a)).toFloat()
        val s = r(4.0, 40.0)
        l.motion = Motion.entries.random(); l.dir = r(0.0, 359.0).roundToInt().toFloat(); l.count = r(6.0, if (s > 20) 18.0 else 80.0).roundToInt(); l.sizeMin = (s * .5f).roundToInt().toFloat(); l.sizeMax = (s * r(1.0, 1.8)).roundToInt().toFloat()
        l.speedMin = (r(.4, 1.0) * 10).roundToInt() / 10f; l.speedMax = (r(1.0, 2.4) * 10).roundToInt() / 10f; l.sway = r(0.0, 1.2); l.spin = if (Math.random() < .5) 0f else r(.1, 1.0); l.reverse = Math.random() < .5; l.vary = if (Math.random() < .5) 0f else r(5.0, 40.0); l.linger = r(0.0, 1.0)
        if (l.pics.none(Pics::isImage)) l.pics = EMOJI.filter(Pics::has).shuffled().take(2)
    }
    private fun emojis(s: String): List<String> {
        val it = android.icu.text.BreakIterator.getCharacterInstance(); it.setText(s); val out = mutableListOf<String>(); var a = it.first(); var b = it.next()
        while (b != android.icu.text.BreakIterator.DONE) { val e = s.substring(a, b).trim(); if (e.isNotEmpty() && Character.codePointAt(e, 0) > 0x2000 && Pics.has(e)) out += e; a = b; b = it.next() }
        return out
    }

    private fun rules(): View = k.column().apply {
        addView(k.title("Rules")); addView(k.text("The first match in this list wins. If none match, the time of day decides.", 15f, look.sub)); add(k.head("Special cases"))
        Store.rules.forEachIndexed { i, r ->
            val box = k.column().apply { background = round(look.well, 18f); setPadding(k.dp(10), k.dp(10), k.dp(10), k.dp(10)) }; add(box, top = 8)
            val a = k.row(); box.addView(a)
            a.addView(k.choice("Rule", r.test.label) { pickOne("When", Test.entries.map { it.label }) { t -> if (Test.entries[t] != r.test) { r.test = Test.entries[t]; r.value = "" }; Store.save(); page() } }, LinearLayout.LayoutParams(0, -2, 1f))
            if (r.test == Test.APP) a.addView(k.choice("App", appName(r.value)) { pickApp { r.value = it; Store.save(); page() } }, LinearLayout.LayoutParams(0, -2, 1.2f).apply { marginStart = k.dp(8) })
            else a.addView(field(r.value, if (r.test == Test.WORD) "a word" else "a name") { r.value = it; Store.save() }, LinearLayout.LayoutParams(0, -2, 1.2f).apply { marginStart = k.dp(8) })
            val b = k.row(); box.add(b, top = 8); b.addView(k.choice("Plays", Store.nameOf(r.to)) { pickScene { r.to = it; Store.save(); page() } }, LinearLayout.LayoutParams(0, -2, 1f))
            if (i > 0) b.addView(k.text("↑", 20f).apply { gravity = Gravity.CENTER; contentDescription = "Move this rule up"; setOnClickListener { Store.rules.add(i - 1, Store.rules.removeAt(i)); Store.save(); page() } }, LinearLayout.LayoutParams(k.dp(48), k.dp(48)))
            b.addView(k.text("✕", 18f).apply { gravity = Gravity.CENTER; contentDescription = "Remove this rule"; setOnClickListener { Store.rules.removeAt(i); Store.save(); page() } }, LinearLayout.LayoutParams(k.dp(48), k.dp(48)))
        }
        add(k.button("Add a rule", true) { Store.rules += Rule(Test.APP, "", ANY); Store.save(); page() }, w = -2, top = 10)
        add(k.head("By time of day")); Store.bands.sortBy { it.start }
        Store.bands.forEachIndexed { i, b ->
            val r = k.row(); add(r, top = 8); val t = b.clock
            if (Store.bands.size > 1) r.addView(k.choice("From", t) { TimePickerDialog(context, { _, h, mi -> b.start = h * 60 + mi; Store.save(); page() }, b.start / 60, b.start % 60, true).show() }) else r.addView(k.text("All day", 16f))
            r.addView(k.choice("Plays", Store.nameOf(b.to)) { pickScene { b.to = it; Store.save(); page() } }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(8) })
            if (Store.bands.size > 1) r.addView(k.text("✕", 18f).apply { gravity = Gravity.CENTER; contentDescription = "Remove $t"; setOnClickListener { Store.bands.removeAt(i); Store.save(); page() } }, LinearLayout.LayoutParams(k.dp(48), k.dp(48)))
        }
        add(k.button("Add a time") { Store.bands += Band(12 * 60, ANY); Store.save(); page() }, w = -2, top = 10)
    }
    private fun appName(p: String) = if (p.isBlank()) "Choose an app" else runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
    private fun pickScene(f: (String) -> Unit) { val ids = Store.scenes.map { it.id } + ANY + NONE; pickOne("Plays", ids.map(Store::nameOf)) { f(ids[it]) } }
    private fun pickApp(f: (String) -> Unit) {
        val pm = packageManager
        thread { val all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }.sortedBy { it.second.lowercase() }; main.post { if (!isDestroyed) pickOne("App", all.map { it.second }) { f(all[it].first) } } }
    }

    private fun setup(): View = k.column().apply {
        val c = context; addView(k.title("Setup")); addView(k.text("Each of these is asked for once.", 15f, look.sub))
        /** [ok] is null when Iris can't tell. */
        fun step(name: String, about: String, ok: Boolean?, label: String = "Allow", go: () -> Unit) {
            val r = k.row().apply { setPadding(0, k.dp(12), 0, k.dp(12)) }; add(r)
            r.addView(k.column().apply { addView(k.text(if (ok == true) "✓  $name" else name, 16f, bold = true)); addView(k.text(about, 15f, look.sub)) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = k.dp(12) })
            if (ok != true) r.addView(k.button(label, ok == false) { go() }); addView(k.line())
        }
        fun state(): List<Boolean> { val heard = Allowed.listening(c); val draws = Allowed.access(c); return listOf(heard, Health.stuck(Listener.connected, heard), draws, Health.stuck(Player.access, draws)) }
        val now = state(); val (heard, deaf, draws, lost) = now; val overlay = Allowed.overlay(c)
        // whatever was just switched on may be connected a moment after this page shows
        main.postDelayed({ if (!isDestroyed && tab == Tab.SETUP && state() != now) page() }, 2500)
        step("Notification access", if (deaf) "It is on, but Android has not connected it. Turn it off and on again, or restart the phone." else "Lets Iris see that a notification arrived, and from whom.", heard && !deaf, if (deaf) "Fix" else "Allow") { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        step("Accessibility", if (lost) "It is on, but Android has not connected it. Turn it off and on again." else "Needed for the lock screen and for when the screen is off. Iris only draws and reads no screen content.", draws && !lost, if (lost) "Fix" else "Allow") {
            if (lost && Allowed.secure(c)) { Health.turnOn(c); say("Switched off and on"); main.postDelayed({ if (!isDestroyed && tab == Tab.SETUP) page() }, 3000) } else open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        step("Draw over other apps", "Keeps the phone's own pop-up in front of the effect, so you can read it.", overlay) { open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        if (Build.VERSION.SDK_INT >= 33 && !(draws && heard && overlay)) step("Greyed out?", "Android blocks these for apps installed from a file. Open App info, tap the three dots, then “Allow restricted settings”.", false, "App info") { open(appInfo()) }
        step("Keep running", "Stops Android from putting Iris to sleep.", Allowed.unrestricted(c)) { open(@SuppressLint("BatteryLife") Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
        if (Build.MANUFACTURER.equals("samsung", true)) step("Never sleeping apps", "Samsung also puts apps to sleep that you don't open for a few days. Add Iris to this list. Iris can't see whether it is on it.", null, "Open") { neverSleep() }
        if (!Allowed.screenOn(c)) step("Turn the screen on", "Switched off for Iris, so nothing plays while the screen is off.", false) { open(Intent("android.settings.TURN_SCREEN_ON_SETTINGS")) }
        if (!Allowed.notify(c)) step("Notifications from Iris", "Only to tell you when Android has switched something off, and for the test.", false) { requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3) }

        crash(this)

        add(k.head("Lately"))
        fun line(l: Diary.Line) = (if (l.app.isEmpty()) "Iris" else appName(l.app)) to Diary.time(l.at) + ", " + l.what + if (l.times > 1) " (${l.times} times)" else ""
        val lately = Diary.recent(); if (lately.isEmpty()) add(k.text("Every notification shows up here, with the reason when nothing played. What it says is not kept.", 15f, look.sub))
        lately.take(6).forEach { l -> val (who, what) = line(l); add(k.text(who, 15f, bold = true), top = 6); add(k.text(what, 15f, look.sub)) }
        if (lately.isNotEmpty()) { val r = Flow(c, k.dp(8)); add(r, top = 10); r.addView(k.button("Show all") { AlertDialog.Builder(c).setTitle("Lately").setMessage(lately.joinToString("\n\n") { line(it).run { "$first\n$second" } }).setPositiveButton("OK", null).show() }); r.addView(k.button("Copy") { clip("Iris", Diary.text(name = ::appName)) }) }

        add(k.head("When to play"))
        fun sw(n: String, a: String?, v: Boolean, f: (Boolean) -> Unit) = add(k.switch(n, a, v) { f(it); Store.save() })
        sw("Iris is on", null, Store.on) { Store.on = it; Guard.sync(c) }
        sw("On the lock screen", null, Store.lockScreen) { Store.lockScreen = it }
        add(k.switch("When the screen is off", "Turns the screen on, plays over the lock screen, and turns it off again.", Store.screenOff) { Store.screenOff = it; Store.save(); page() })
        if (Store.screenOff) sw("On black", "Hides the lock screen while the effect plays. Best on AMOLED screens, since an LCD still glows.", Store.black) { Store.black = it }
        sw("Also for notifications that don't pop up", "Anything that makes a sound. Silent ones never play.", Store.quiet) { Store.quiet = it }
        sw("Pause in battery saver", null, Store.saver) { Store.saver = it }

        add(k.head("Reading aloud"))
        add(k.switch("Read messages aloud", "With the phone's own voice, after the notification sound. Not while the phone is silent or in a call.", Store.voice) { Store.voice = it; Store.save(); page() })
        if (Store.voice) {
            add(k.choice("Read aloud", Store.voiceFor.label) { pickOne("Read aloud", Aloud.entries.map { it.label }) { Store.voiceFor = Aloud.entries[it]; Store.save(); page() } }, top = 4)
            if (Store.voiceFor == Aloud.CHOSEN) { val r = Flow(c, k.dp(8)); add(r, top = 8)
                fun set(l: List<String>) { Store.voiceApps = l; Store.save(); page() }
                Store.voiceApps.forEach { a -> r.addView(k.button(appName(a) + "  ✕") { set(Store.voiceApps - a) }.apply { contentDescription = "Remove ${appName(a)}" }) }
                r.addView(k.button("Add an app", true) { pickApp { set((Store.voiceApps + it).distinct()) } }) }
            sw("Read the message too", "Turned off, it only says who wrote.", Store.voiceWhole) { Store.voiceWhole = it }
            sw("Only with headphones", "Wired or Bluetooth.", Store.voiceHeadphones) { Store.voiceHeadphones = it }
            add(k.button("Try the voice") { Voice.say(c, aloud("Iris", "Maya", "", "Are you close? We got the table by the window.", Store.voiceWhole)) }, w = -2, top = 6)
        }

        add(k.head("Repair itself")); if (Allowed.secure(c)) add(k.text("✓  Iris may turn Accessibility on again by itself after Android has switched it off.", 15f, look.sub))
        else {
            add(k.text("Optional. Battery savers sometimes switch Accessibility off. After one command from a computer, Iris turns it on again by itself. USB debugging must be on, and Auto Blocker off.", 15f, look.sub)); val cmd = "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
            add(k.text(cmd, 14f).apply { typeface = android.graphics.Typeface.MONOSPACE; background = round(look.well, 14f); setPadding(k.dp(14), k.dp(12), k.dp(14), k.dp(12)); setTextIsSelectable(true) }, top = 10)
            add(k.button("Copy command") { clip("command", cmd) }, w = -2, top = 8)
        }

        add(k.head("Updates")); add(k.text("You have version ${BuildConfig.VERSION_NAME}.", 15f, look.sub)); sw("Look for new versions once a day", "Iris always asks before it downloads anything.", Store.updates) { Store.updates = it }
        add(k.button("Check now") { say("Looking…"); Updates.check(true) { r, e -> if (!isDestroyed) if (r != null) offer(r) else say(e ?: "You have the newest version") } }, w = -2, top = 6)
    }

    /** What is left of the last crashes, for the user to look at, copy or send. */
    private fun crash(page: LinearLayout) {
        val all = Crashes.all(); val f = all.firstOrNull() ?: return; val box = k.column().apply { background = round(look.well, 18f); setPadding(k.dp(14), k.dp(14), k.dp(14), k.dp(14)) }; page.add(box, top = 18)
        val ended = Crashes.ended(f); box.addView(k.text((if (ended) "Iris crashed " else "Iris had a problem ") + Diary.time(Crashes.at(f)) + if (all.size > 1) ", and ${all.size - 1} more before that" else "", 16f, bold = true))
        box.addView(k.text((if (ended) "It started again by itself." else "It kept running.") + " The report says what went wrong, not what your notifications say or which apps they are from. An issue on GitHub is public.", 15f, look.sub))
        val r = Flow(this, k.dp(8)); box.add(r, top = 10)
        r.addView(k.button("Open a GitHub issue", true) { clip("Iris crash report", f.readText()); open(Intent(Intent.ACTION_VIEW, Crashes.issue(f))) })
        r.addView(k.button("Copy the report") { clip("Iris crash report", f.readText()) })
        r.addView(k.button("Show it") { AlertDialog.Builder(this).setTitle("Crash report").setMessage(f.readText()).setPositiveButton("OK", null).show() })
        r.addView(k.button("Remove") { Crashes.clear(); page() })
    }
    private fun clip(label: String, s: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, s)); say("Copied") }
    private fun appInfo() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
    /** Samsung's own page for this, which older versions don't have. There the app's battery settings are the next best place. */
    private fun neverSleep() {
        val i = Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY").setPackage("com.samsung.android.lool").putExtra("activity_type", 2)
        runCatching { startActivity(i) }.onFailure { say("Open Battery here and choose Unrestricted"); open(appInfo()) }
    }
    private fun open(i: Intent) { runCatching { startActivity(i) }.onFailure { say("This device has no such settings page") } }

    // ---- small dialogs

    private fun offer(r: Updates.Release) {
        AlertDialog.Builder(this).setTitle("Iris ${r.version} is ready").setMessage("You have ${BuildConfig.VERSION_NAME}.\n\n${r.notes}".trim()).setPositiveButton("Update") { _, _ ->
            if (!Updates.possible) return@setPositiveButton say("This build can't check signatures, so it can't update itself")
            // saved, because Android 11 closes the app when this permission is given
            if (!packageManager.canRequestPackageInstalls()) { say("Allow Iris to install its updates, then tap Update again"); Store.checked = 0; Store.save(); return@setPositiveButton open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }; val box = FrameLayout(this).apply { setPadding(k.dp(24), k.dp(16), k.dp(24), 0); addView(bar) }
            val d = AlertDialog.Builder(this).setTitle("Getting ${r.version}").setView(box).setCancelable(false).show()
            Updates.fetch(this, r, { bar.progress = (it * 1000).toInt() }) { e -> if (!isDestroyed) { d.dismiss(); if (e != null) say(e) } }
        }.setNeutralButton("Later", null).setNegativeButton("Skip this version") { _, _ -> Store.skipped = r.version; Store.save() }.show()
    }
    private fun pickOne(t: String, items: List<String>, f: (Int) -> Unit) { AlertDialog.Builder(this).setTitle(t).setItems(items.toTypedArray()) { _, i -> f(i) }.show() }
    private fun ask(q: String, yes: String, f: () -> Unit) { AlertDialog.Builder(this).setMessage(q).setPositiveButton(yes) { _, _ -> f() }.setNegativeButton("Cancel", null).show() }
    private fun type(t: String, v: String, f: (String) -> Unit) { val e = EditText(this).apply { setText(v); setSingleLine() }; AlertDialog.Builder(this).setTitle(t).setView(FrameLayout(this).apply { setPadding(k.dp(20), k.dp(8), k.dp(20), 0); addView(e) }).setPositiveButton("OK") { _, _ -> f(e.text.toString().trim()) }.setNegativeButton("Cancel", null).show() }
    private fun field(v: String, hint: String, set: (String) -> Unit) = EditText(this).apply {
        setText(v); this.hint = hint; textSize = 16f; setTextColor(look.ink); setHintTextColor(look.sub); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE; minHeight = k.dp(48); setPadding(k.dp(14), 0, k.dp(14), 0); background = round(look.panel, 14f, look.line)
        addTextChangedListener(object : TextWatcher { override fun afterTextChanged(e: Editable) = set(e.toString()); override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} })
    }

    @Deprecated("Deprecated in Java") override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code != 1 || result != RESULT_OK || data == null) return
        val uris = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data.data); val l = layer
        say("Adding ${uris.size}…")
        thread {
            val got = uris.take(MAX_PICS).map { u -> runCatching { Pics.add(u) } }; val ids = got.mapNotNull { it.getOrNull() }
            main.post { if (ids.isNotEmpty()) { l.pics = ((if (l.pics.any(Pics::isImage)) l.pics else emptyList()) + ids).take(MAX_PICS); if (!isDestroyed) changed() else Store.save() }; if (ids.size < got.size && !isDestroyed) say("${got.size - ids.size} could not be read") }
        }
    }
}
