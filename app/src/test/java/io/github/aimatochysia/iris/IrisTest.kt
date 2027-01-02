package io.github.aimatochysia.iris

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test as T
import java.io.ByteArrayInputStream
import java.util.Base64

class IrisTest {
    private val bands = listOf(Band(360, "morning"), Band(1260, "night"))
    private fun at(minute: Int, title: String = "Maya", text: String = "hi", pkg: String = "chat", vararg r: Rule) = choose(r.toList(), bands, pkg, title, text, minute).to

    @T fun `time of day wraps past midnight`() {
        assertEquals("morning", at(360)); assertEquals("morning", at(1259)); assertEquals("night", at(1260)); assertEquals("night", at(30))
    }
    @T fun `first matching rule wins over the time`() {
        val word = Rule(Test.WORD, "urgent", "storm"); val person = Rule(Test.PERSON, "maya", "petals"); val app = Rule(Test.APP, "chat", NONE)
        assertEquals("storm", at(600, text = "URGENT, call", r = arrayOf(word, person))); assertEquals("petals", at(600, r = arrayOf(word, person, app)))
        assertEquals(NONE, at(600, title = "Leo", r = arrayOf(word, person, app))); assertEquals("morning", at(600, title = "Leo", pkg = "mail", r = arrayOf(word, person, app)))
    }
    @T fun `a person is also found in a group chat`() {
        val r = listOf(Rule(Test.PERSON, "maya", "petals"))
        assertEquals("petals", choose(r, bands, "chat", "Family", "hi", 600, "Maya").to); assertEquals("morning", choose(r, bands, "chat", "Family", "hi", 600, "Leo").to)
    }
    @T fun `a rule that isn't filled in never matches`() = assertEquals("morning", at(600, r = arrayOf(Rule(Test.WORD, " ", "storm"))))
    @T fun `no bands plays any scene`() = assertEquals(ANY, choose(emptyList(), emptyList(), "", "", "", 0).to)

    @T fun `presets survive saving`() { val p = presets(); assertEquals(p.map { it.json().toString() }, p.map { Scene.of(JSONObject(it.json().toString())).json().toString() }) }
    @T fun `opacity and whole-scene settings are read, and old scenes still work`() {
        val old = Scene.of(JSONObject("""{"dur":6,"layers":[{"alpha":0.8}]}""")); assertEquals(.8f, old.layers[0].alphaMin); assertEquals(.8f, old.layers[0].alphaMax); assertEquals(6f, old.seconds); assertEquals(0f, old.uneven)
        val s = Scene.of(JSONObject("""{"dur":6,"pace":2,"alpha":0.5,"uneven":9,"layers":[{"alpha":0.6,"alphaMin":0.9}]}""")); assertEquals(3f, s.seconds); assertEquals(.5f, s.alpha); assertEquals(1f, s.uneven); assertEquals(.6f, s.layers[0].alphaMin)
    }
    @T fun `scenes are made of dots unless they say otherwise`() {
        fun dots(px: String) = Scene.of(JSONObject("""{"dur":6,$px"layers":[{}]}""")).dots
        assertEquals(DOTS, dots("")); assertEquals(0f, dots(""""px":0,""")); assertEquals(2.5f, dots(""""px":2.5,""")); assertEquals(8f, dots(""""px":99,"""))
    }
    @T fun `every built-in picture has a file`() {
        assertEquals(java.io.File("src/main/assets/art").list()!!.map { "art-" + it.removeSuffix(".png") }.toSet(), ART.toSet())
        assertTrue(presets().flatMap { it.layers }.flatMap { it.pics }.filter { it.startsWith("art-") }.all { it in ART })
    }
    @T fun `pixel art is told from smooth pictures`() {
        val sky = 0xFFCFF0FF.toInt(); val shade = 0xFFB1DEEC.toInt()
        assertTrue(pixelArt(intArrayOf(0, sky, shade, sky))); assertTrue(pixelArt(intArrayOf(0, sky, 0x80CFF0FF.toInt())))
        assertFalse(pixelArt(IntArray(200) { 0xFF000000.toInt() or it })); assertFalse(pixelArt(IntArray(4)))
    }
    @T fun `enlarged pixel art gets back to its dots`() {
        val dots = intArrayOf(0, 1, 1, 2, 0, 1); fun big(n: Int) = IntArray(6 * n * n) { dots[it / (3 * n) / n * 3 + it % (3 * n) / n] }
        assertEquals(10, enlarged(big(10), 30)); assertEquals(4, enlarged(big(4), 12)); assertEquals(1, enlarged(dots, 3)); assertEquals(1, enlarged(IntArray(100) { it }, 10))
    }
    @T fun `preset ids are unique and the default rules point at them`() {
        val ids = presets().map { it.id }; assertEquals(ids.size, ids.toSet().size); assertTrue((presetBands().map { it.to } + presetRules().map { it.to }).all { it in ids })
    }
    @T fun `a scene from the mockup pastes in`() {
        val s = Scene.of(JSONObject("""{"iris":1,"name":"Mine","dur":7,"card":"card","layers":[{"name":"Clouds","motion":"stream","imgs":["☁️"],"count":11,"size":[92,28],"speed":[1,1.5],"dir":-90,"area":"top","tint":"#ff5fa2","rev":true}]}"""))
        val l = s.layers.single(); assertEquals(Motion.STREAM, l.motion); assertEquals(28f, l.sizeMin); assertEquals(92f, l.sizeMax); assertEquals(270f, l.dir); assertEquals(Area.TOP, l.area); assertTrue(l.reverse)
    }
    @T fun `pasted numbers are held to safe ranges`() {
        val l = Layer.of(JSONObject("""{"count":999999,"size":[-5,1e9],"alpha":7,"motion":"nope","imgs":[],"tint":"javascript"}"""))
        assertEquals(200, l.count); assertEquals(150f, l.sizeMax); assertEquals(1f, l.alphaMax); assertEquals(Motion.DRIFT, l.motion); assertTrue(l.pics.isNotEmpty()); assertEquals("", l.tint)
    }
    @T(expected = IllegalArgumentException::class) fun `text that isn't a scene is refused`() { Scene.of(JSONObject("{}")) }

    @T fun `a scene says when it plays`() {
        val word = listOf(Rule(Test.WORD, "urgent", "storm")); val empty = listOf(Rule(Test.APP, "", "storm")); val day = listOf(Band(17 * 60, "a"), Band(6 * 60, "a"), Band(720, "b"))
        assertEquals("Plays from 06:00 and 17:00", timesOf("a", word, day)); assertEquals("Plays for a special case", timesOf("storm", word, day)); assertEquals("Not used yet", timesOf("storm", empty, day))
        assertEquals("Plays for all notifications", timesOf("a", empty, listOf(Band(0, "a")))); assertEquals("Plays for all, except special cases", timesOf("a", word, listOf(Band(0, "a"))))
        assertEquals("Plays when it is picked at random", timesOf("c", word, day + Band(0, ANY)))
    }

    @T fun `reading aloud says who, where and what`() {
        assertEquals("Maya: See you there", aloud("Chat", "Maya", "Maya", "See you\n there", true)); assertEquals("Maya, Family: hi", aloud("Chat", "Family", "Maya", "hi", true))
        assertEquals("Maya", aloud("Chat", "Maya", "", "secret", false)); assertEquals("Chat", aloud("Chat", "", "", "", true)); assertEquals("Chat: look link now", aloud("Chat", " ", "", "look https://example.com/a?b=c now", true))
        assertTrue(aloud("Chat", "Maya", "", "word ".repeat(500), true).length < 320)
    }

    @T fun `versions compare by number`() {
        assertTrue(newer("v1.10.0", "1.9.3")); assertTrue(newer("0.1.1", "0.1.0")); assertFalse(newer("v1.0.0", "1.0.0")); assertFalse(newer("0.9.9", "1.0.0")); assertFalse(newer("nightly", "1.0.0"))
    }

    // keys and signatures made with rsign2 0.7.0 and minisign 2.0.1; the secret halves were thrown away
    private val file = ByteArray(5000) { (it * 31).toByte() }
    private fun res(n: String) = String(javaClass.getResourceAsStream("/$n")!!.readBytes())
    private fun signed(kind: String, data: ByteArray = file, sig: String = res("$kind.minisig"), key: String = res("$kind.pub").trim().lines().last()) = Minisign.verify(key, sig, ByteArrayInputStream(data))
    private val kinds = listOf("rsign", "minisign")
    @T fun `good signatures pass`() = kinds.forEach { assertTrue(it, signed(it)) }
    @T fun `Windows line ends don't matter`() = kinds.forEach { assertTrue(it, signed(it, sig = res("$it.minisig").replace("\n", "\r\n"))) }
    @T fun `a changed file fails`() = kinds.forEach { assertFalse(it, signed(it, file.copyOf().also { d -> d[1000]++ })); assertFalse(it, signed(it, file.copyOf(4999))) }
    @T fun `a changed comment fails`() = kinds.forEach { assertFalse(it, signed(it, sig = res("$it.minisig").replace("trusted comment: t", "trusted comment: x"))) }
    @T fun `a change anywhere in the signature fails`() = kinds.forEach { k ->
        val l = res("$k.minisig").lines().toMutableList(); val raw = Base64.getDecoder().decode(l[1])
        for (at in raw.indices) { val b = raw.copyOf(); b[at] = (b[at].toInt() xor 4).toByte(); l[1] = Base64.getEncoder().encodeToString(b); assertFalse("$k byte $at", signed(k, sig = l.joinToString("\n"))) }
    }
    @T fun `another key fails`() = kinds.forEach { a -> kinds.filter { it != a }.forEach { b -> assertFalse("$a by $b", signed(a, key = res("$b.pub").trim().lines().last())) } }
    @T fun `hashes match the published ones`() {
        fun hex(b: ByteArray) = Minisign.blake2b(ByteArrayInputStream(b)).joinToString("") { "%02x".format(it) }
        assertEquals("ba80a53f981c4d0d6a2797b69f12f6e94c212f14685ac4b74b12bb6fdbffa2d17d87c5392aab792dc252d5de4533cc9518d38aa8dbf1925ab92386edd4009923", hex("abc".toByteArray()))
        assertEquals("786a02f742015903c6c6fd852552d272912f4740e15847618a86e217f71f5419d25e1031afee585313896444934eb04b903a685b1448b755d56f701afe9be2ce", hex(ByteArray(0)))
    }
}
