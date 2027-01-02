package io.github.aimatochysia.iris

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CompoundButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

fun View.dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

class Look(c: Context) {
    private val night = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun of(day: Long, dark: Long) = (if (night) dark else day).toInt()
    val ground = of(0xFF4A3FB5, 0xFF17132F); val panel = of(0xFFF7F5FF, 0xFF241E47); val well = of(0xFFE4DFFA, 0xFF322A5E); val ink = of(0xFF1C1740, 0xFFF0EDFF)
    val sub = of(0xFF575080, 0xFFB9B2DE); val line = of(0xFFCFC8EE, 0xFF443B78); val pick = of(0xFF5A4ED1, 0xFFA79EFF); val on = of(0xFFFFFFFF, 0xFF17132F); val sun = 0xFFFFD23F.toInt(); val onSun = 0xFF1C1740.toInt()
    val tile = of(0xFF8F9AD8, 0xFF4D4688); val good = of(0xFF23884A, 0xFF6FDC9B)
    /** The outline of everything, and what a button is made of. */
    val edge = of(0xFF1C1740, 0xFF0A0717); val key = of(0xFFFFFFFF, 0xFF3C3370)
    val d = dot(c)

    /** The app's letters are made of dots too, 18⅔ of them in their full height. Each dot takes a whole number of the screen's, or they would blur. [size] is how large letters of that size usually are, and none get too small to read. */
    fun letters(size: Float): Float = max(least, (size * scale * .0711f).roundToInt()) * 56f / 3
    private val least = ceil(.85f * c.resources.displayMetrics.density).toInt()
    @Suppress("DEPRECATION") private val scale = c.resources.displayMetrics.scaledDensity
    val face: Typeface = Companion.face ?: runCatching { Typeface.createFromAsset(c.assets, "jersey10.ttf") }.getOrDefault(Typeface.DEFAULT).also { Companion.face = it }
    private companion object { var face: Typeface? = null }
}

/** Lays children out left to right and wraps. With [cell] set, children share each row equally, as in a grid. */
class Flow(c: Context, private val gap: Int, private val cell: Int = 0) : ViewGroup(c) {
    private var cols = 1
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); var x = 0; var y = 0; var row = 0
        cols = if (cell > 0) max(1, (w + gap) / (cell + gap)) else 0; val cw = if (cell > 0) (w - gap * (cols - 1)) / cols else 0
        for (i in 0 until childCount) {
            val v = getChildAt(i); if (v.visibility == GONE) continue
            if (cell > 0) v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)) else v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + v.measuredWidth > w) { x = 0; y += row + gap; row = 0 }
            v.setTag(R_POS, x to y); x += v.measuredWidth + gap; row = max(row, v.measuredHeight)
        }
        setMeasuredDimension(w, y + row)
    }
    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { for (i in 0 until childCount) { val v = getChildAt(i); val (x, y) = v.getTag(R_POS) as? Pair<*, *> ?: continue; v.layout(x as Int, y as Int, x + v.measuredWidth, y + v.measuredHeight) } }
    private companion object { const val R_POS = 0x7f0f0001 }
}

/** A labelled slider with one thumb, or two for a random range. */
@SuppressLint("ViewConstructor")
class Slider(c: Context, private val look: Look, private val label: String, private val lo: Float, private val hi: Float, private val step: Float, private val v: FloatArray, private val say: (FloatArray) -> String, private val change: (FloatArray) -> Unit, private val done: () -> Unit) : View(c) {
    private val p = Paint(); private var held = 0; private val d = resources.displayMetrics.density; private val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop; private var downX = 0f; private var dragging = false
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = look.face; textSize = look.letters(15f) }; private val rail = Box(look.d, look.well, look.edge, 2); private val knob = Box(look.d, look.sun, look.edge, 3, lip = 1, top = mix(look.sun, -1, .6f))
    init { isFocusable = true; contentDescription = "$label, ${say(v)}" }
    fun set(x: Float) { v[0] = x; tell() }
    private fun tell() { contentDescription = "$label, ${say(v)}"; invalidate() }
    private fun x(f: Float) = 12 * d + (width - 24 * d) * ((f - lo) / (hi - lo))
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(64))
    override fun onDraw(c: Canvas) {
        ink.color = look.ink; c.drawText(label, 0f, 18 * d, ink); ink.color = look.sub; val s = say(v); c.drawText(s, width - ink.measureText(s), 18 * d, ink)
        val n = look.d; val y = (44 * d).roundToInt(); val a = if (v.size == 2) x(v[0]) else x(lo); val b = x(v.last())
        rail.setBounds(x(lo).toInt() - 3 * n, y - 3 * n, x(hi).toInt() + 3 * n, y + 3 * n); rail.draw(c); p.color = look.pick; c.drawRect(a - 2 * n, (y - 2 * n).toFloat(), b + 2 * n, (y + 2 * n).toFloat(), p)
        v.forEach { val m = x(it).toInt(); knob.setBounds(m - 5 * n, y - 6 * n, m + 5 * n, y + 6 * n); knob.draw(c) }
    }
    private fun move(f: Float) {
        val n = (((f - 12 * d) / (width - 24 * d)).coerceIn(0f, 1f) * (hi - lo) / step).roundToInt() * step + lo; val r = (n.coerceIn(lo, hi) * 1000).roundToInt() / 1000f
        if (v[held] == r) return
        v[held] = r; if (v.size == 2 && v[0] > v[1]) v[1 - held] = r; tell(); change(v)
    }
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (e.y < 24 * d) return false; downX = e.x; dragging = false; held = if (v.size == 2 && (abs(e.x - x(v[1])) < abs(e.x - x(v[0])) || v[0] == v[1] && e.x > x(v[1]))) 1 else 0 }
            // a finger that goes up or down is scrolling the page, so wait until it goes sideways
            MotionEvent.ACTION_MOVE -> { if (!dragging && abs(e.x - downX) > slop) { dragging = true; parent.requestDisallowInterceptTouchEvent(true) }; if (dragging) move(e.x) }
            MotionEvent.ACTION_UP -> { move(e.x); done() }
            MotionEvent.ACTION_CANCEL -> if (dragging) done()
        }
        return true
    }
    override fun onInitializeAccessibilityNodeInfo(i: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(i); i.className = "android.widget.SeekBar"; i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD); i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD) }
    override fun performAccessibilityAction(a: Int, b: Bundle?): Boolean {
        val s = when (a) { AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1; AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1; else -> return super.performAccessibilityAction(a, b) }
        held = v.size - 1; move(x((v[held] + s * max(step, (hi - lo) / 20)).coerceIn(lo, hi))); done(); return true
    }
}

/** A dial for the direction things move in. It snaps to every eighth of a turn. */
@SuppressLint("ViewConstructor")
class Dial(c: Context, private val look: Look, var angle: Float, private val change: (Float) -> Unit, private val done: () -> Unit) : View(c) {
    /** Drawn small, without smoothing, and then shown large. */
    private val small = Bitmap.createBitmap(52, 52, Bitmap.Config.ARGB_8888); private val p = Paint(); private val whole = Rect()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(52 * look.d, 52 * look.d)
    override fun onDraw(c: Canvas) {
        val r = 26f; val s = Canvas(small); small.eraseColor(0); p.style = Paint.Style.FILL; p.color = look.edge; s.drawCircle(r, r, r, p); p.color = look.well; s.drawCircle(r, r, r - 1.5f, p)
        p.color = look.line; for (k in 0..7) { s.save(); s.rotate(k * 45f, r, r); s.drawRect(r * 1.78f, r - 1, r * 1.9f, r + 1, p); s.restore() }
        p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = look.pick
        s.save(); s.rotate(angle, r, r); s.drawLine(r * .42f, r, r * 1.5f, r, p); s.drawLine(r * 1.2f, r * .68f, r * 1.58f, r, p); s.drawLine(r * 1.2f, r * 1.32f, r * 1.58f, r, p); s.restore()
        whole.set(0, 0, width, height); c.drawBitmap(small, null, whole, null)
    }
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        var a = (Math.toDegrees(atan2(e.y - height / 2f, e.x - width / 2f).toDouble()).toFloat() + 360) % 360; val near = (a / 45).roundToInt() * 45f; if (abs(a - near) < 5) a = near % 360
        if (e.actionMasked != MotionEvent.ACTION_UP) { angle = a.roundToInt().toFloat() % 360; invalidate(); change(angle) } else done()
        return true
    }
}

/** On or off. */
@SuppressLint("ViewConstructor")
class Toggle(c: Context, private val look: Look) : CompoundButton(c) {
    private val off = Box(look.d, look.well, look.edge, 4); private val lit = Box(look.d, look.pick, look.edge, 4); private val knob = Box(look.d, look.key, look.edge, 3, lip = 1); private val sun = Box(look.d, look.sun, look.edge, 3, lip = 1, top = mix(look.sun, -1, .6f))
    override fun getAccessibilityClassName(): CharSequence = "android.widget.Switch"
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(24 * look.d, 24 * look.d)
    override fun onDraw(c: Canvas) {
        val d = look.d; val t = (height - 12 * d) / 2; (if (isChecked) lit else off).apply { setBounds(0, t, width, t + 12 * d); draw(c) }
        (if (isChecked) sun else knob).apply { val x = if (isChecked) width - 12 * d else 0; setBounds(x, t - d, x + 12 * d, t + 13 * d); draw(c) }
    }
}

/** How far something has come. */
@SuppressLint("ViewConstructor")
class Meter(c: Context, private val look: Look) : View(c) {
    var part = 0f; set(v) { field = v; invalidate() }
    private val rail = Box(look.d, look.well, look.edge, 3); private val p = Paint()
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), 10 * look.d)
    override fun onDraw(c: Canvas) { val d = look.d; rail.setBounds(0, 0, width, height); rail.draw(c); p.color = look.pick; val n = ((width / d - 4) * part).toInt(); c.drawRect(2f * d, 2f * d, (2f + n) * d, (height - 2 * d).toFloat(), p) }
}

/** Short names for the pieces every page is made of. */
class Kit(private val c: Context, val look: Look) {
    private val d = look.d
    fun dp(v: Int) = (v * c.resources.displayMetrics.density).roundToInt()
    fun column() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false }
    fun <T : TextView> T.letters(size: Float, color: Int = look.ink): T = apply { typeface = look.face; setTextSize(TypedValue.COMPLEX_UNIT_PX, look.letters(size)); includeFontPadding = false; setTextColor(color) }
    fun text(s: String, size: Float = 15f, color: Int = look.ink) = TextView(c).letters(size, color).apply { text = s }
    fun title(s: String) = text(s, 34f).apply { isAccessibilityHeading = true }
    fun head(s: String) = text(s, 24f).apply { setPadding(0, dp(24), 0, dp(6)); isAccessibilityHeading = true }

    /** A plain surface, a sunken place to type or choose in, and a key to press. */
    fun sheet(color: Int = look.well, r: Int = 5) = Box(d, color, look.edge, r)
    fun slot() = Box(d, look.key, look.edge, 4, top = mix(look.key, look.edge, .18f))
    fun key(color: Int, r: Int = 4) = Box(d, color, look.edge, r, lip = 2, top = mix(color, -1, .45f))
    private fun TextView.press(color: Int, go: () -> Unit) = apply { gravity = Gravity.CENTER; minHeight = 24 * d; setPadding(7 * d, 2 * d, 7 * d, 4 * d); background = key(color); sinks(2 * d); setOnClickListener { go() } }

    fun button(s: String, main: Boolean = false, on: Boolean = true, go: () -> Unit) = text(s, 15f, if (main) look.on else look.ink).press(if (main) look.pick else look.key, go).apply { isEnabled = on; alpha = if (on) 1f else .45f }
    /** The yellow ones, which make something happen on the screen. */
    fun bright(s: String, icon: Icon, go: () -> Unit) = text(s, 15f, look.onSun).press(look.sun, go).apply { setCompoundDrawables(Glyph(d, icon), null, null, null); compoundDrawablePadding = 4 * d }
    fun chip(s: String, on: Boolean, go: () -> Unit) = text(s, 15f, if (on) look.on else look.ink).apply {
        gravity = Gravity.CENTER; minHeight = 23 * d; setPadding(6 * d, 2 * d, 6 * d, 2 * d); background = if (on) sheet(look.pick, 4) else slot(); isSelected = on; setOnClickListener { go() }
    }
    /** A field that opens a list. */
    fun choice(label: String, value: String, go: () -> Unit) = text(value).apply {
        gravity = Gravity.CENTER_VERTICAL; minHeight = 24 * d; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(6 * d, 0, 6 * d, 0); background = slot(); contentDescription = "$label: $value"; setOnClickListener { go() }
        setCompoundDrawables(null, null, Glyph(d, Icon.DOWN, look.sub), null); compoundDrawablePadding = 4 * d
    }
    fun icon(i: Icon, about: String, color: Int = look.ink, go: () -> Unit) = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER; setImageDrawable(Glyph(d, i, color)); contentDescription = about; minimumWidth = 24 * d; minimumHeight = 24 * d; setOnClickListener { go() } }
    fun tab(s: String, i: Icon, on: Boolean, go: () -> Unit) = column().apply {
        gravity = Gravity.CENTER; minimumHeight = 32 * d; setPadding(2 * d, 3 * d, 2 * d, 3 * d); background = if (on) Box(d, look.pick, look.edge, 5, top = mix(look.pick, -1, .35f)) else null; isSelected = on; contentDescription = s; setOnClickListener { go() }
        addView(ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER; setImageDrawable(Glyph(d, i)); if (!on) alpha = .75f }, LinearLayout.LayoutParams(-2, 16 * d)); addView(text(s, 15f, if (on) look.on else look.sub).apply { gravity = Gravity.CENTER })
    }
    fun switch(name: String, about: String?, on: Boolean, set: (Boolean) -> Unit) = row().apply {
        setPadding(0, dp(8), 0, dp(8)); val sw = Toggle(c, look).apply { isChecked = on; contentDescription = name; setOnCheckedChangeListener { _, v -> set(v) } }
        addView(column().apply { addView(text(name)); if (about != null) addView(text(about, 15f, look.sub)) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) }); addView(sw, LinearLayout.LayoutParams(-2, -2))
        setOnClickListener { sw.toggle() }
    }
    fun line() = View(c).apply { setBackgroundColor(look.line); layoutParams = LinearLayout.LayoutParams(-1, d) }

    /** A small window in the middle of the screen. Buttons close it. */
    fun window(title: String?, body: View?, vararg keys: Pair<String, () -> Unit>, stays: Boolean = false): Dialog {
        val w = Dialog(c); w.requestWindowFeature(Window.FEATURE_NO_TITLE); w.setCancelable(!stays); if (title != null) w.setTitle(title)
        val all = column().apply { background = sheet(look.panel, 8); setPadding(9 * d, 8 * d, 9 * d, 8 * d) }
        if (title != null) all.addView(text(title, 24f).apply { setPadding(0, 0, 0, 4 * d); isAccessibilityHeading = true })
        if (body != null) all.addView(object : ScrollView(c) {
            override fun onMeasure(ws: Int, hs: Int) = super.onMeasure(ws, View.MeasureSpec.makeMeasureSpec((resources.displayMetrics.heightPixels * .56f).toInt(), View.MeasureSpec.AT_MOST))
        }.apply { addView(body) }, LinearLayout.LayoutParams(-1, -2))
        if (keys.isNotEmpty()) all.addView(Flow(c, 4 * d).apply { keys.forEachIndexed { i, (s, f) -> addView(button(s, i == 0) { w.dismiss(); f() }) } }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 * d })
        w.setContentView(all, ViewGroup.LayoutParams(min(dp(440), (c.resources.displayMetrics.widthPixels * .9f).toInt()), -2)); w.window?.setBackgroundDrawable(ColorDrawable(0)); w.show(); return w
    }
}
fun LinearLayout.add(v: View, w: Int = -1, h: Int = -2, top: Int = 0, start: Int = 0, weight: Float = 0f): View { addView(v, LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); marginStart = dp(start) }); return v }
fun ranged(a: Float, lo: Float, hi: Float) = min(hi, max(lo, a))
