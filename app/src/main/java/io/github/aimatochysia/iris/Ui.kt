package io.github.aimatochysia.iris

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

fun View.dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
fun View.round(color: Int, radius: Float, line: Int = 0): GradientDrawable = GradientDrawable().apply { setColor(color); cornerRadius = radius * resources.displayMetrics.density; if (line != 0) setStroke(dp(1), line) }

class Look(c: Context) {
    private val night = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun of(day: Long, dark: Long) = (if (night) dark else day).toInt()
    val ground = of(0xFF4A3FB5, 0xFF17132F); val panel = of(0xFFF7F5FF, 0xFF241E47); val well = of(0xFFE8E4FB, 0xFF322A5E); val ink = of(0xFF1C1740, 0xFFF0EDFF)
    val sub = of(0xFF575080, 0xFFB9B2DE); val line = of(0xFFD3CCF0, 0xFF443B78); val pick = of(0xFF4A3FB5, 0xFFA79EFF); val on = of(0xFFFFFFFF, 0xFF17132F); val sun = 0xFFFFD23F.toInt(); val onSun = 0xFF1C1740.toInt()
    val tile = of(0xFF8F9AD8, 0xFF4D4688)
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
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var held = 0; private val d = resources.displayMetrics.density; private val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop; private var downX = 0f; private var dragging = false
    init { isFocusable = true; contentDescription = "$label, ${say(v)}" }
    fun set(x: Float) { v[0] = x; tell() }
    private fun tell() { contentDescription = "$label, ${say(v)}"; invalidate() }
    private fun x(f: Float) = 12 * d + (width - 24 * d) * ((f - lo) / (hi - lo))
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(62))
    override fun onDraw(c: Canvas) {
        p.textSize = 15 * resources.displayMetrics.scaledDensityCompat; p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); p.color = look.ink; c.drawText(label, 0f, 18 * d, p)
        p.typeface = Typeface.DEFAULT; p.color = look.sub; val s = say(v); c.drawText(s, width - p.measureText(s), 18 * d, p)
        val y = 42 * d; val a = if (v.size == 2) x(v[0]) else x(lo); val b = x(v.last())
        p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 6 * d; p.color = look.well; c.drawLine(x(lo), y, x(hi), y, p); p.color = look.pick; c.drawLine(a, y, b, y, p)
        v.forEach { p.color = look.panel; c.drawCircle(x(it), y, 13 * d, p); p.color = look.pick; c.drawCircle(x(it), y, 10 * d, p) }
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

@Suppress("DEPRECATION") val android.util.DisplayMetrics.scaledDensityCompat get() = scaledDensity

/** A dial for the direction things move in. It snaps to every eighth of a turn. */
@SuppressLint("ViewConstructor")
class Dial(c: Context, private val look: Look, var angle: Float, private val change: (Float) -> Unit, private val done: () -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(104), dp(104))
    override fun onDraw(c: Canvas) {
        val r = width / 2f; p.style = Paint.Style.FILL; p.color = look.well; c.drawCircle(r, r, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = r * .15f; p.strokeCap = Paint.Cap.ROUND; p.color = look.pick
        c.save(); c.rotate(angle, r, r); c.drawLine(r * .42f, r, r * 1.54f, r, p); c.drawLine(r * 1.28f, r * .74f, r * 1.56f, r, p); c.drawLine(r * 1.28f, r * 1.26f, r * 1.56f, r, p); c.restore()
    }
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        var a = (Math.toDegrees(atan2(e.y - height / 2f, e.x - width / 2f).toDouble()).toFloat() + 360) % 360; val near = (a / 45).roundToInt() * 45f; if (abs(a - near) < 5) a = near % 360
        if (e.actionMasked != MotionEvent.ACTION_UP) { angle = a.roundToInt().toFloat() % 360; invalidate(); change(angle) } else done()
        return true
    }
}

/** Short names for the pieces every page is made of. */
class Kit(private val c: Context, val look: Look) {
    fun dp(v: Int) = (v * c.resources.displayMetrics.density).roundToInt()
    private fun shape(color: Int, r: Float, line: Int = 0) = GradientDrawable().apply { setColor(color); cornerRadius = dp(1) * r; if (line != 0) setStroke(dp(1), line) }
    fun touch(bg: Drawable, r: Float): Drawable = RippleDrawable(ColorStateList.valueOf(0x33888888), bg, shape(-1, r))
    fun column() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false }
    fun text(s: String, size: Float = 16f, color: Int = look.ink, bold: Boolean = false) = TextView(c).apply { text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setLineSpacing(0f, 1.12f) }
    fun title(s: String) = text(s, 24f, bold = true).apply { isAccessibilityHeading = true }
    fun head(s: String) = text(s, 18f, bold = true).apply { setPadding(0, dp(22), 0, dp(8)); isAccessibilityHeading = true }
    fun button(s: String, main: Boolean = false, on: Boolean = true, go: () -> Unit) = text(s, 15f, if (main) look.on else look.ink, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(16), dp(8), dp(16), dp(8)); background = touch(if (main) shape(look.pick, 16f) else shape(look.panel, 16f, look.line), 16f)
        isEnabled = on; alpha = if (on) 1f else .45f; setOnClickListener { go() }
    }
    fun chip(s: String, on: Boolean, go: () -> Unit) = text(s, 15f, if (on) look.on else look.ink, on).apply {
        gravity = Gravity.CENTER; minHeight = dp(46); setPadding(dp(16), dp(6), dp(16), dp(6)); background = touch(if (on) shape(look.pick, 23f) else shape(look.panel, 23f, look.line), 23f); isSelected = on; setOnClickListener { go() }
    }
    /** A field that opens a list. */
    fun choice(label: String, value: String, go: () -> Unit) = text("$value  ▾", 16f).apply {
        gravity = Gravity.CENTER_VERTICAL; minHeight = dp(48); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(14), 0, dp(12), 0); background = touch(shape(look.panel, 14f, look.line), 14f); contentDescription = "$label: $value"; setOnClickListener { go() }
    }
    fun switch(name: String, about: String?, on: Boolean, set: (Boolean) -> Unit) = row().apply {
        setPadding(0, dp(10), 0, dp(10)); val sw = android.widget.Switch(c).apply { isChecked = on; contentDescription = name; thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(look.pick, look.sub)); trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(look.pick and 0x66FFFFFF, look.line)); setOnCheckedChangeListener { _, v -> set(v) } }
        addView(column().apply { addView(text(name, 16f, bold = true)); if (about != null) addView(text(about, 15f, look.sub)) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) }); addView(sw, LinearLayout.LayoutParams(-2, dp(48)))
        setOnClickListener { sw.toggle() }
    }
    fun line() = View(c).apply { setBackgroundColor(look.line); layoutParams = LinearLayout.LayoutParams(-1, dp(1)) }
}
fun LinearLayout.add(v: View, w: Int = -1, h: Int = -2, top: Int = 0, start: Int = 0, weight: Float = 0f): View { addView(v, LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); marginStart = dp(start) }); return v }
fun ranged(a: Float, lo: Float, hi: Float) = min(hi, max(lo, a))
