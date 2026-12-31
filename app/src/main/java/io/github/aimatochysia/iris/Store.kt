package io.github.aimatochysia.iris

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The user's scenes, rules and settings. Used from the main thread only. */
object Store {
    val scenes = mutableListOf<Scene>()
    val rules = mutableListOf<Rule>()
    val bands = mutableListOf<Band>()
    var on = true
    var lockScreen = true
    var screenOff = true
    var silence = false
    var hideText = true
    var saver = true
    var quiet = true
    var updates = true
    var skipped = ""
    var checked = 0L

    private lateinit var file: AtomicFile
    private val flags = arrayOf(::on, ::lockScreen, ::screenOff, ::silence, ::hideText, ::saver, ::quiet, ::updates)

    fun load(c: Context) {
        file = AtomicFile(File(c.filesDir, "iris.json"))
        val j = if (!file.baseFile.exists()) null else runCatching { JSONObject(String(file.readFully())) }.onFailure {
            // keep a copy of a file that can't be read instead of writing over it
            Log.e("Iris", "settings unreadable", it); runCatching { file.baseFile.copyTo(File(c.filesDir, "iris-unreadable.json"), true) }
        }.getOrNull()
        scenes.clear(); rules.clear(); bands.clear()
        if (j == null) {
            scenes += presets(); rules += presetRules(); bands += presetBands()
            // most tablets are LCD: a black screen there still glows, so screen-off effects start turned off
            screenOff = c.resources.configuration.smallestScreenWidthDp < 600
            return
        }
        j.optJSONArray("scenes")?.each { scenes += runCatching { Scene.of(it) }.getOrNull() ?: return@each }
        if (scenes.isEmpty()) scenes += presets()
        j.optJSONArray("rules")?.each { rules += Rule(pick(it.optString("test"), Test.WORD), it.optString("value"), it.optString("to", ANY)) }
        j.optJSONArray("bands")?.each { bands += Band(it.optInt("start").coerceIn(0, 1439), it.optString("to", ANY)) }
        if (bands.isEmpty()) bands += presetBands()
        flags.forEach { it.set(j.optBoolean(it.name, it.get())) }
        skipped = j.optString("skipped"); checked = j.optLong("checked")
    }

    fun save() {
        val j = JSONObject().put("scenes", JSONArray(scenes.map { it.json() }))
            .put("rules", JSONArray(rules.map { JSONObject().put("test", it.test.name).put("value", it.value).put("to", it.to) }))
            .put("bands", JSONArray(bands.map { JSONObject().put("start", it.start).put("to", it.to) })).put("skipped", skipped).put("checked", checked)
        flags.forEach { j.put(it.name, it.get()) }
        val out = file.startWrite()
        try { out.write(j.toString().toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); Log.e("Iris", "save", e) }
    }

    fun scene(id: String): Scene? = when (id) { NONE -> null; ANY -> scenes.randomOrNull(); else -> scenes.find { it.id == id } ?: scenes.randomOrNull() }
    fun nameOf(id: String) = when (id) { NONE -> "No effect"; ANY -> "Any scene, at random"; else -> scenes.find { it.id == id }?.name ?: "Any scene, at random" }

    private inline fun JSONArray.each(f: (JSONObject) -> Unit) { for (i in 0 until length()) optJSONObject(i)?.let(f) }
}
