package io.github.aimatochysia.iris

import android.content.Context
import android.provider.Settings
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The user's scenes, rules and settings. Used from the main thread only. */
object Store {
    private const val VERSION = 2
    val scenes = mutableListOf<Scene>()
    val rules = mutableListOf<Rule>()
    val bands = mutableListOf<Band>()
    var on = true
    var lockScreen = true
    var screenOff = true
    var black = false
    var saver = false
    var quiet = true
    var updates = true
    var voice = false
    var voiceWhole = true
    var voiceHeadphones = false
    var voiceFor = Aloud.CHATS
    var voiceApps = listOf<String>()
    /** Accessibility was on, and nobody has switched it off since. */
    var hadAccess = false
    var skipped = ""
    var checked = 0L
    /** Until when Iris knows why Android stopped it. */
    var exits = 0L
    /** How often the phone had been started when Iris last took note of it. */
    var starts = 0

    private lateinit var file: AtomicFile
    private val flags = arrayOf(::on, ::lockScreen, ::screenOff, ::black, ::saver, ::quiet, ::updates, ::voice, ::voiceWhole, ::voiceHeadphones, ::hadAccess)

    fun load(c: Context) {
        file = AtomicFile(File(c.filesDir, "iris.json"))
        val j = if (!file.baseFile.exists()) null else runCatching { JSONObject(String(file.readFully())) }.onFailure {
            // keep a copy of a file that can't be read instead of writing over it
            Log.e("Iris", "settings unreadable", it); runCatching { file.baseFile.copyTo(File(c.filesDir, "iris-unreadable.json"), true) }
        }.getOrNull()
        scenes.clear(); rules.clear(); bands.clear()
        if (j == null) { scenes += presets(); rules += presetRules(); bands += presetBands(); return }
        j.optJSONArray("scenes")?.each { scenes += runCatching { Scene.of(it) }.getOrNull() ?: return@each }
        if (scenes.isEmpty()) scenes += presets()
        j.optJSONArray("rules")?.each { rules += Rule(pick(it.optString("test"), Test.WORD), it.optString("value"), it.optString("to", ANY)) }
        j.optJSONArray("bands")?.each { bands += Band(it.optInt("start").coerceIn(0, 1439), it.optString("to", ANY)) }
        if (bands.isEmpty()) bands += presetBands()
        flags.forEach { it.set(j.optBoolean(it.name, it.get())) }
        voiceFor = pick(j.optString("voiceFor"), Aloud.CHATS); voiceApps = j.optJSONArray("voiceApps")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
        skipped = j.optString("skipped"); checked = j.optLong("checked"); exits = j.optLong("exits"); starts = j.optInt("starts")
        if (j.optInt("v", 1) < 2) {
            // two settings of 0.1.0 made Iris miss notifications without saying so: pausing in battery saver, and no effect with the screen off on tablets
            saver = false; screenOff = true
            // and the phone's own pop-ups are wanted after all
            if (j.optBoolean("silence") && Allowed.secure(c)) runCatching { Settings.Global.putInt(c.contentResolver, "heads_up_notifications_enabled", 1) }
            save()
        }
    }

    fun save() {
        val j = JSONObject().put("v", VERSION).put("scenes", JSONArray(scenes.map { it.json() }))
            .put("rules", JSONArray(rules.map { JSONObject().put("test", it.test.name).put("value", it.value).put("to", it.to) }))
            .put("bands", JSONArray(bands.map { JSONObject().put("start", it.start).put("to", it.to) })).put("skipped", skipped).put("checked", checked).put("exits", exits).put("starts", starts)
            .put("voiceFor", voiceFor.name).put("voiceApps", JSONArray(voiceApps))
        flags.forEach { j.put(it.name, it.get()) }
        val out = file.startWrite()
        try { out.write(j.toString().toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); Log.e("Iris", "save", e) }
    }

    fun scene(id: String): Scene? = when (id) { NONE -> null; ANY -> scenes.randomOrNull(); else -> scenes.find { it.id == id } ?: scenes.randomOrNull() }
    fun nameOf(id: String) = when (id) { NONE -> "No effect"; ANY -> "Any scene, at random"; else -> scenes.find { it.id == id }?.name ?: "Any scene, at random" }

    private inline fun JSONArray.each(f: (JSONObject) -> Unit) { for (i in 0 until length()) optJSONObject(i)?.let(f) }
}
