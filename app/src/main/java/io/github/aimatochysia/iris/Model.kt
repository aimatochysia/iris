package io.github.aimatochysia.iris

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private fun num(f: Float) = Math.round(f * 1000) / 1000.0

// Everything a user can change is plain data. The JSON keys match the browser mockup, so a scene copied there pastes in here.

enum class Motion(val label: String) {
    // the order is the number the shader sees
    DRIFT("Drift across"), STREAM("Rain"), FLOAT("Float"), BLINK("Blink"), ZOOM("Zoom"), BURST("Burst"),
    ORBIT("Orbit"), EDGE("Run the edge"), SWIRL("Swirl"), PULSE("Pulse");

    val travels get() = this == DRIFT || this == STREAM || this == FLOAT
    val aims get() = this == DRIFT || this == STREAM || this == FLOAT || this == BURST
    val sways get() = this == DRIFT || this == STREAM || this == FLOAT || this == ORBIT
    val reverses get() = this == ZOOM || this == ORBIT || this == EDGE || this == SWIRL
}

enum class Area(val label: String) { ALL("Everywhere"), EDGES("Keep the middle clear"), TOP("Top only"), BOTTOM("Bottom only") }

/** Stands for the icon of the app that sent the notification. */
const val APP_ICON = "App icon"
const val MAX_PICS = 24

data class Layer(
    var name: String = "Layer", var motion: Motion = Motion.DRIFT, var pics: List<String> = listOf("☁️"), var count: Int = 10,
    var sizeMin: Float = 20f, var sizeMax: Float = 40f, var speedMin: Float = 1f, var speedMax: Float = 1f,
    var dir: Float = 0f, var vary: Float = 0f, var linger: Float = .5f, var easeIn: Float = .6f, var easeOut: Float = .8f,
    var sway: Float = 0f, var spin: Float = 0f, var alphaMin: Float = 1f, var alphaMax: Float = 1f, var stagger: Float = .5f, var delay: Float = 0f,
    var area: Area = Area.ALL, var tint: String = "", var glow: Boolean = false, var reverse: Boolean = false, var face: Boolean = false, var off: Boolean = false,
) {
    fun json(): JSONObject = JSONObject().put("name", name).put("motion", motion.name.lowercase()).put("imgs", JSONArray(pics)).put("count", count)
        .put("size", pair(sizeMin, sizeMax)).put("speed", pair(speedMin, speedMax)).put("dir", num(dir)).put("vary", num(vary)).put("linger", num(linger))
        .put("in", num(easeIn)).put("out", num(easeOut)).put("sway", num(sway)).put("spin", num(spin)).put("alphaMin", num(alphaMin)).put("alpha", num(alphaMax)).put("stagger", num(stagger))
        .put("delay", num(delay)).put("area", area.name.lowercase()).put("tint", tint).put("glow", glow).put("rev", reverse).put("face", face).put("off", off)

    companion object {
        private fun pair(a: Float, b: Float) = JSONArray().put(num(a)).put(num(b))

        /** Pasted scenes come from anywhere, so every number is held to the range the editor allows. */
        fun of(o: JSONObject): Layer {
            val d = Layer()
            fun f(k: String, d: Float, lo: Float, hi: Float) = o.optDouble(k, d.toDouble()).toFloat().let { if (it.isFinite()) it.coerceIn(lo, hi) else d }
            fun two(k: String, a: Float, b: Float, lo: Float, hi: Float): Pair<Float, Float> {
                val v = o.optJSONArray(k) ?: return a to b
                val x = v.optDouble(0, a.toDouble()).toFloat().coerceIn(lo, hi); val y = v.optDouble(1, b.toDouble()).toFloat().coerceIn(lo, hi)
                return minOf(x, y) to maxOf(x, y)
            }
            val size = two("size", d.sizeMin, d.sizeMax, 1f, 150f); val speed = two("speed", 1f, 1f, .1f, 6f); val alpha = f("alpha", 1f, .05f, 1f)
            return Layer(
                o.optString("name", "Layer").take(40), pick(o.optString("motion"), d.motion),
                o.optJSONArray("imgs")?.let { a -> (0 until a.length()).map { a.optString(it).take(40) }.filter { it.isNotBlank() }.distinct().take(MAX_PICS) }.orEmpty().ifEmpty { d.pics },
                o.optInt("count", 10).coerceIn(1, 200), size.first, size.second, speed.first, speed.second,
                ((o.optDouble("dir", 0.0) % 360 + 360) % 360).toFloat().let { if (it.isFinite()) it else 0f }, f("vary", 0f, 0f, 180f), f("linger", .5f, 0f, 1f), f("in", .6f, 0f, 5f), f("out", .8f, 0f, 5f),
                f("sway", 0f, 0f, 3f), f("spin", 0f, 0f, 3f), f("alphaMin", alpha, .05f, alpha), alpha, f("stagger", .5f, 0f, 1f), f("delay", 0f, 0f, 10f),
                pick(o.optString("area"), d.area), o.optString("tint").takeIf { it == "app" || Regex("#[0-9a-fA-F]{6}").matches(it) } ?: "",
                o.optBoolean("glow"), o.optBoolean("rev"), o.optBoolean("face"), o.optBoolean("off"),
            )
        }
    }
}

inline fun <reified T : Enum<T>> pick(name: String, or: T): T = enumValues<T>().find { it.name.equals(name, true) } ?: or

data class Scene(var name: String, var length: Float = 6f, val layers: MutableList<Layer> = mutableListOf(Layer()), val id: String = UUID.randomUUID().toString(),
    /** For all layers together: how fast time runs, how visible they are, and how far from the edges pictures may start and end. */
    var pace: Float = 1f, var alpha: Float = 1f, var uneven: Float = 0f,
    /** How large the dots are that it is drawn with, or 0 for a smooth picture. */
    var dots: Float = DOTS) {
    /** How long it really takes. [length] is how long it takes at normal speed. */
    val seconds get() = length / pace
    fun json(): JSONObject = JSONObject().put("iris", 1).put("id", id).put("name", name).put("dur", length.toDouble()).put("pace", num(pace)).put("alpha", num(alpha)).put("uneven", num(uneven)).put("px", num(dots)).put("layers", JSONArray(layers.map { it.json() }))
    fun copy(): Scene = of(json(), newId = true)

    companion object {
        fun of(o: JSONObject, newId: Boolean = false): Scene {
            val ls = o.optJSONArray("layers") ?: JSONArray()
            val layers = (0 until minOf(ls.length(), 12)).mapNotNull { ls.optJSONObject(it) }.map(Layer::of).toMutableList()
            require(layers.isNotEmpty()) { "no layers" }
            fun f(k: String, d: Double, lo: Float, hi: Float) = o.optDouble(k, d).let { if (it.isFinite()) it else d }.toFloat().coerceIn(lo, hi)
            return Scene(o.optString("name", "Scene").take(60).ifBlank { "Scene" }, f("dur", 6.0, 1f, 30f), layers,
                o.optString("id").takeIf { it.isNotBlank() && !newId } ?: UUID.randomUUID().toString(), f("pace", 1.0, .25f, 4f), f("alpha", 1.0, .05f, 1f), f("uneven", 0.0, 0f, 1f), f("px", DOTS.toDouble(), 0f, 8f))
        }
    }
}

/** Four pixels of a phone's screen, and the size the pictures that come with Iris are drawn for. */
const val DOTS = 1.5f

enum class Test(val label: String) { WORD("Message has"), PERSON("Is from"), APP("App is") }

/** [to] is a scene id, [ANY] for a random scene or [NONE] for no effect. */
data class Rule(var test: Test, var value: String, var to: String)
/** From [start] minutes after midnight until the next band starts. */
data class Band(var start: Int, var to: String) { val clock get() = "%02d:%02d".format(start / 60, start % 60) }
const val ANY = "any"
const val NONE = "none"

data class Pick(val to: String, val why: String)

/** [from] is who wrote the message, which in a group chat is not the title. */
fun choose(rules: List<Rule>, bands: List<Band>, pkg: String, title: String, text: String, minute: Int, from: String = ""): Pick {
    for (r in rules) {
        val v = r.value.trim(); if (v.isEmpty()) continue
        val hit = when (r.test) {
            Test.WORD -> text.contains(v, true) || title.contains(v, true)
            Test.PERSON -> title.trim().equals(v, true) || from.trim().equals(v, true)
            Test.APP -> pkg == v
        }
        if (hit) return Pick(r.to, "${r.test.label} $v")
    }
    val sorted = bands.sortedBy { it.start }
    val b = sorted.lastOrNull { it.start <= minute } ?: sorted.lastOrNull() ?: return Pick(ANY, "No rule")
    return Pick(b.to, "It is %02d:%02d".format(minute / 60, minute % 60))
}

/** When this scene plays, in words. */
fun timesOf(id: String, rules: List<Rule>, bands: List<Band>): String {
    val special = rules.filter { it.value.isNotBlank() }; val from = bands.filter { it.to == id }.sortedBy { it.start }.map { it.clock }
    return when {
        from.size == bands.size && from.isNotEmpty() -> if (special.isEmpty()) "Plays for all notifications" else "Plays for all, except special cases"
        from.isNotEmpty() -> "Plays from " + from.joinToString(" and ")
        special.any { it.to == id } -> "Plays for a special case"
        bands.isEmpty() || bands.any { it.to == ANY } -> "Plays when it is picked at random"
        else -> "Not used yet"
    }
}

/** What is read aloud, if anything. */
enum class Aloud(val label: String) { CHATS("Messages from any app"), ALL("Everything that plays an effect"), CHOSEN("Only apps I choose") }

/** Who it is from, the group it is in and what it says, as one line to read aloud. */
fun aloud(app: String, title: String, from: String, text: String, whole: Boolean): String {
    fun clean(s: String) = s.replace(Regex("(https?://|www\\.)\\S+"), "link").replace(Regex("\\s+"), " ").trim()
    val who = listOf(clean(from), clean(title)).filter { it.isNotEmpty() }.distinct().joinToString(", ").ifEmpty { app }; val said = clean(text)
    if (!whole || said.isEmpty()) return who.take(100)
    return who.take(100) + ": " + if (said.length <= 300) said else said.take(300).substringBeforeLast(' ') + "…"
}

/** "v1.10.0" is newer than "1.9.3". Anything that isn't three numbers is never newer. */
fun newer(tag: String, current: String): Boolean {
    fun parse(s: String) = Regex("v?(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})").matchEntire(s.trim())?.groupValues?.drop(1)?.map(String::toInt)
    val a = parse(tag) ?: return false; val b = parse(current) ?: return false
    for (i in 0..2) if (a[i] != b[i]) return a[i] > b[i]
    return false
}

/** Pixel art has few colours, of which some may be see-through. It is enlarged dot by dot, because smoothing would blur it. */
fun pixelArt(pixels: IntArray): Boolean {
    val colours = HashSet<Int>()
    for (p in pixels) if (p ushr 24 != 0 && colours.add(p) && colours.size > 64) return false
    return colours.isNotEmpty()
}

/** How many pixels long and high each dot is in pixel art that was enlarged when it was saved. 1 for every other picture. */
fun enlarged(pixels: IntArray, width: Int): Int {
    tailrec fun common(a: Int, b: Int): Int = if (b == 0) a else common(b, a % b)
    var n = common(width, pixels.size / width)
    for (i in pixels.indices) {
        if (n == 1) break; val x = i % width; val y = i / width
        if (x > 0 && pixels[i] != pixels[i - 1]) n = common(n, x); if (y > 0 && pixels[i] != pixels[i - width]) n = common(n, y)
    }
    return n
}
