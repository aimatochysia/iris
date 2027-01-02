package io.github.aimatochysia.iris

import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/** Iris's pages are drawn on a grid of square dots. Everything here is given in dots, and [d] is how many pixels of the screen one takes. */
fun dot(c: Context) = max(1, (2 * c.resources.displayMetrics.density).roundToInt())

/** How many dots each row of a round corner is moved in, from the outside. Chosen by eye, so that a corner and the one inside it make an even line. */
private fun corner(r: Int) = CORNERS[r.coerceIn(0, CORNERS.size - 1)]
private val CORNERS = arrayOf(intArrayOf(), intArrayOf(0), intArrayOf(1, 0), intArrayOf(1, 0, 0), intArrayOf(2, 1, 0, 0), intArrayOf(3, 1, 1, 0, 0), intArrayOf(4, 2, 1, 1, 0, 0), intArrayOf(5, 3, 2, 1, 1, 0, 0), intArrayOf(5, 3, 2, 1, 1, 0, 0, 0))

/** A filled box with stepped corners, [up] dots round above and [low] dots round below. */
fun Canvas.box(l: Int, t: Int, r: Int, b: Int, d: Int, up: Int, low: Int, p: Paint) {
    corner(up).forEachIndexed { y, x -> drawRect((l + x * d).toFloat(), (t + y * d).toFloat(), (r - x * d).toFloat(), (t + y * d + d).toFloat(), p) }
    corner(low).forEachIndexed { y, x -> drawRect((l + x * d).toFloat(), (b - y * d - d).toFloat(), (r - x * d).toFloat(), (b - y * d).toFloat(), p) }
    drawRect(l.toFloat(), (t + max(0, up) * d).toFloat(), r.toFloat(), (b - max(0, low) * d).toFloat(), p)
}

/** [a] with some of [b], from 0 to 1, in it. */
fun mix(a: Int, b: Int, t: Float): Int {
    fun c(s: Int) = ((a ushr s and 255) * (1 - t) + (b ushr s and 255) * t).roundToInt() shl s
    return c(24) or c(16) or c(8) or c(0)
}

/** What all of these have in common. */
abstract class Dots(protected val d: Int) : Drawable() {
    protected val p = Paint()
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A box with a dark [edge]. With a [lip] it is a button: the darker rim below is what it sinks into when it is pressed. [top] colours its first row, lighter for a button and darker for something sunken. */
class Box(d: Int, private val fill: Int, private val edge: Int, private val r: Int = 4, private val low: Int = r, private val lip: Int = 0, private val top: Int = 0) : Dots(d) {
    private var down = false
    override fun isStateful() = lip > 0
    override fun onStateChange(s: IntArray): Boolean { val x = android.R.attr.state_pressed in s; if (x == down) return false; down = x; invalidateSelf(); return true }
    override fun draw(c: Canvas) {
        val l = bounds.left; val t = bounds.top; val e = bounds.right; val b = bounds.bottom - if (down) lip * d else 0; val n = if (edge == 0) 0 else 1; val i = n * d
        if (n > 0) { p.color = edge; c.box(l, t, e, b, d, r, low, p) }
        if (lip > 0 && !down) { p.color = mix(fill, 0xFF120C33.toInt(), .32f); c.box(l + i, t + i, e - i, b - i, d, r - n, low - n, p) }
        p.color = fill; c.box(l + i, t + i, e - i, b - i - if (down) 0 else lip * d, d, r - n, low - n, p)
        if (top != 0) { val x = i + (corner(r - n).firstOrNull() ?: 0) * d; p.color = top; c.drawRect((l + x).toFloat(), (t + i).toFloat(), (e - x).toFloat(), (t + i + d).toFloat(), p) }
    }
}

/** A frame around a picture. What sticks out of the stepped corners is painted over with [behind]. */
class Frame(d: Int, private val line: Int, private val behind: Int, private val r: Int = 5, private val thick: Int = 1) : Dots(d) {
    override fun draw(c: Canvas) {
        val w = bounds.width(); val h = bounds.height(); c.save(); c.translate(bounds.left.toFloat(), bounds.top.toFloat())
        val out = corner(r); val inn = corner(r - thick)
        fun row(y: Int, from: Int, to: Int, color: Int) { if (to <= from) return; p.color = color
            for (top in intArrayOf(y * d, h - y * d - d)) { c.drawRect((from * d).toFloat(), top.toFloat(), (to * d).toFloat(), (top + d).toFloat(), p); c.drawRect((w - to * d).toFloat(), top.toFloat(), (w - from * d).toFloat(), (top + d).toFloat(), p) } }
        for (y in 0 until max(r, thick)) { val a = out.getOrElse(y) { 0 }; row(y, 0, a, behind); if (y >= thick) row(y, a, thick + inn.getOrElse(y - thick) { 0 }, line) else { p.color = line
            for (top in intArrayOf(y * d, h - y * d - d)) c.drawRect((a * d).toFloat(), top.toFloat(), (w - a * d).toFloat(), (top + d).toFloat(), p) } }
        p.color = line; val m = max(r, thick) * d; c.drawRect(0f, m.toFloat(), (thick * d).toFloat(), (h - m).toFloat(), p); c.drawRect((w - thick * d).toFloat(), m.toFloat(), w.toFloat(), (h - m).toFloat(), p); c.restore()
    }
}

/** A sky in a few flat colours that run into each other dot by dot. */
fun sky(c: Context, top: Int, low: Int, w: Int, h: Int, bands: Int = 7): Drawable {
    val d = dot(c); val cols = max(1, w / d); val rows = max(2, h / d); val px = IntArray(cols * rows)
    for (y in 0 until rows) { val f = y.toFloat() / (rows - 1) * bands; val k = f.toInt(); for (x in 0 until cols) px[y * cols + x] = mix(top, low, (if (f - k > (BAYER[(y and 3) * 4 + (x and 3)] + .5f) / 16) k + 1 else k).coerceAtMost(bands) / bands.toFloat()) }
    return BitmapDrawable(c.resources, Bitmap.createBitmap(px, cols, rows, Bitmap.Config.ARGB_8888)).apply { isFilterBitmap = false; setAntiAlias(false) }
}
private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

/** The plain colour behind everything, with a few stars. */
class Night(d: Int, private val ground: Int) : Dots(d) {
    override fun draw(c: Canvas) {
        c.drawColor(ground); var s = 11
        repeat(bounds.width() / d * (bounds.height() / d) / 420) { i ->
            s = s * 1103515245 + 12345; val x = (s ushr 16) % max(1, bounds.width() / d) * d; s = s * 1103515245 + 12345; val y = (s ushr 16) % max(1, bounds.height() / d) * d
            fun put(dx: Int, dy: Int) = c.drawRect((x + dx * d).toFloat(), (y + dy * d).toFloat(), (x + dx * d + d).toFloat(), (y + dy * d + d).toFloat(), p)
            p.color = mix(ground, -1, if (i % 3 == 0) .5f else .18f); put(0, 0); if (i % 5 == 0) { p.color = mix(ground, -1, .25f); put(1, 0); put(-1, 0); put(0, 1); put(0, -1) }
        }
    }
}

/** Goes down by [px] while it is pressed, as its [Box] does. */
fun View.sinks(px: Int) { stateListAnimator = StateListAnimator().apply {
    addState(intArrayOf(android.R.attr.state_pressed), ObjectAnimator.ofFloat(this@sinks, View.TRANSLATION_Y, px.toFloat()).setDuration(0)); addState(intArrayOf(), ObjectAnimator.ofFloat(this@sinks, View.TRANSLATION_Y, 0f).setDuration(0)) } }

/** An icon in its own colours, or all in one [color]. */
class Glyph(d: Int, private val icon: Icon, private val color: Int = 0, private val edge: Int = 0xFF1C1740.toInt()) : Dots(d) {
    init { setBounds(0, 0, intrinsicWidth, intrinsicHeight) }
    override fun getIntrinsicWidth() = icon.rows[0].length * d
    override fun getIntrinsicHeight() = icon.rows.size * d
    override fun draw(c: Canvas) {
        val l = bounds.left + (bounds.width() - intrinsicWidth) / 2; val t = bounds.top + (bounds.height() - intrinsicHeight) / 2
        icon.rows.forEachIndexed { y, row -> var x = 0; while (x < row.length) { val k = row[x]; var z = x + 1; while (z < row.length && row[z] == k) z++
            if (k != '.') { p.color = if (k == '#') (if (color != 0) color else edge) else PAINTS.getValue(k); c.drawRect((l + x * d).toFloat(), (t + y * d).toFloat(), (l + z * d).toFloat(), (t + y * d + d).toFloat(), p) }; x = z } }
    }
    private companion object { val PAINTS = mapOf('w' to 0xFFFFFFFF.toInt(), 'y' to 0xFFFFD23F.toInt(), 'o' to 0xFFE8962E.toInt(), 'r' to 0xFFE5484D.toInt(), 'b' to 0xFF6BB6F2.toInt(), 's' to 0xFFBEB6EB.toInt(), 'g' to 0xFF2F9E5B.toInt()) }
}

/** Every dot of every icon. # is the outline, and the letters are the colours in [Glyph]. */
enum class Icon(art: String) {
    SCENES("""
        .....####.......
        ....#wwww##.....
        ..###wwwwww##...
        .#wwwwwwwwwww##.
        #wwwwwwwwwwwwww#
        #wwwwwwwwwwwwss#
        #sswwwwwwwsssss#
        .##############.
        ................
        ..b....b....b...
        ..bb...bb...bb..
        ..bb...bb...bb.."""),
    EDIT("""
        ............##..
        ...........#rr#.
        ..........#rrrr#
        .........#srrrr#
        ........#yssrr#.
        .......#yyyss#..
        ......#yyyyy#...
        .....#yyyyy#....
        ....#yyyyy#.....
        ...#yyyyy#......
        ..#wwyyy#.......
        ..#www##........
        .#ww##..........
        .###............"""),
    RULES("""
        ....######....
        ..##wwwwww##..
        .#wwww##wwww#.
        .#wwww##wwww#.
        #wwwww##wwwww#
        #wwwww##wwwww#
        #wwwww####www#
        #wwwwww###www#
        #wwwwwwwwwwww#
        #swwwwwwwwwws#
        .#swwwwwwwws#.
        .#sswwwwwwss#.
        ..##ssssss##..
        ....######...."""),
    SETUP("""
        .....####.....
        .##.#ssss#.##.
        #ss##ssss##ss#
        #ssssssssssss#
        .#ssss##ssss#.
        ##sss#..#sss##
        #sss#....#sss#
        #sss#....#sss#
        ##sss#..#sss##
        .#ssss##ssss#.
        #ssssssssssss#
        #ss##ssss##ss#
        .##.#ssss#.##.
        .....####....."""),
    PLAY("""
        ##......
        ####....
        ######..
        ########
        ########
        ######..
        ####....
        ##......"""),
    BELL("""
        ....##....
        ...####...
        ..######..
        ..######..
        ..######..
        .########.
        ##########
        ..........
        ...####..."""),
    CHECK("""
        .........##
        ........###
        .......###.
        ##....###..
        ###..###...
        .######....
        ..####.....
        ...##......"""),
    CROSS("""
        ##....##
        ###..###
        .######.
        ..####..
        ..####..
        .######.
        ###..###
        ##....##"""),
    UP("""
        ...##...
        ..####..
        .######.
        ###..###
        ##....##"""),
    DOWN("""
        ##....##
        ###..###
        .######.
        ..####..
        ...##..."""),
    PLUS("""
        ...##...
        ...##...
        ...##...
        ########
        ########
        ...##...
        ...##...
        ...##..."""),
    EYE("""
        ....####....
        ..##....##..
        .#..####..#.
        #..##..##..#
        #..##..##..#
        .#..####..#.
        ..##....##..
        ....####...."""),
    SHUT("""
        ............
        #..........#
        ##........##
        .###....###.
        ..########..
        .#..####..#.
        #...#..#...#
        ............"""),
    WARN("""
        .....##.....
        ....####....
        ....#yy#....
        ...##yy##...
        ...#y##y#...
        ..##y##y##..
        ..#yy##yy#..
        .##yy##yy##.
        .#yyyyyyyy#.
        ##yyy##yyy##
        #yyyyyyyyyy#
        ############"""),
    MORE("""
        ##..##..##
        ##..##..##"""),
    ;
    val rows = art.trimIndent().trim('\n').lines()
}
