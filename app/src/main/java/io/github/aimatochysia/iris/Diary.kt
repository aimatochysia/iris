package io.github.aimatochysia.iris

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** What Iris did lately and why, so that a missed effect can be explained. It never holds what a notification says. */
object Diary {
    class Line(val at: Long, val app: String, val what: String, val times: Int = 1)
    private const val MOST = 80
    private val main = Handler(Looper.getMainLooper())
    private val disk = Executors.newSingleThreadExecutor()
    private val lines = ArrayDeque<Line>()
    private lateinit var file: AtomicFile

    fun load(c: Context) {
        file = AtomicFile(File(c.noBackupFilesDir, "diary.txt"))
        runCatching { String(file.readFully()).lines().mapNotNullTo(lines) { l -> l.split('\t').takeIf { it.size == 4 }?.let { Line(it[0].toLong(), it[2], it[3], it[1].toInt()) } } }
    }

    /** [app] is the package it is about, or empty for Iris itself. */
    fun note(what: String, app: String = "", at: Long = System.currentTimeMillis()) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { note(what, app, at) }; return }
        Log.i("Iris", if (app.isEmpty()) what else "$what ($app)")
        val same = lines.lastOrNull()?.takeIf { it.app == app && it.what == what && at >= it.at }; if (same != null) lines.removeLast()
        val line = Line(at, app, what.replace('\t', ' ').replace('\n', ' '), (same?.times ?: 0) + 1)
        // things are sometimes learned afterwards, such as why Iris was stopped
        val i = lines.indexOfLast { it.at <= at } + 1; lines.add(i, line); while (lines.size > MOST) lines.removeFirst()
        val all = lines.joinToString("\n") { "${it.at}\t${it.times}\t${it.app}\t${it.what}" }
        disk.execute { runCatching { val o = file.startWrite(); try { o.write(all.toByteArray()); file.finishWrite(o) } catch (e: Exception) { file.failWrite(o) } } }
    }

    /** The newest first. */
    fun recent(n: Int = MOST): List<Line> = lines.toList().asReversed().take(n)
    fun time(at: Long): String = SimpleDateFormat(if (System.currentTimeMillis() - at < 20 * 3600_000L) "HH:mm:ss" else "d MMM HH:mm", Locale.ENGLISH).format(Date(at))
    /** [name] turns a package into what is shown for it. A report that others will read leaves the names of the user's apps out. */
    fun text(n: Int = MOST, name: ((String) -> String)? = null) = recent(n).joinToString("\n") { l -> time(l.at) + "  " + (if (l.app.isEmpty()) "Iris" else name?.invoke(l.app) ?: "An app") + ": " + l.what + if (l.times > 1) " (${l.times} times)" else "" }
}
