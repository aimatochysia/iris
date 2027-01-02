package io.github.aimatochysia.iris

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Keeps a report of every crash on the phone, for the user to copy or send. Nothing is sent by itself. */
object Crashes {
    private const val KEEP = 5
    private const val LOOP = 10 * 60_000L
    private lateinit var app: Context
    private val dir get() = File(app.noBackupFilesDir, "crashes").apply { mkdirs() }
    private val born = SystemClock.elapsedRealtime()
    /** Iris has only just crashed. Whatever it was doing should not be tried again right away. */
    val recent get() = all().firstOrNull()?.let { System.currentTimeMillis() - at(it) < 60_000 } ?: false

    fun init(c: Context) {
        app = c; val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { Log.e("Iris", "crash in ${t.name}", e); store("Crash", Log.getStackTraceString(e).ifBlank { e.toString() }, System.currentTimeMillis()) }
            // After two crashes that it hears of, Android no longer starts an app by itself. So Iris ends quietly, and Android brings its services back in a second.
            // When that keeps failing, Android's way is the better one.
            if (all().count { System.currentTimeMillis() - at(it) < LOOP } < KEEP) Process.killProcess(Process.myPid()) else system?.uncaughtException(t, e)
        }
    }

    private val seen = HashSet<String>()
    /** Something went wrong, but Iris can go on. The same problem is kept only once. */
    fun caught(e: Throwable) {
        Log.e("Iris", "went on after this", e); val trace = Log.getStackTraceString(e).ifBlank { e.toString() }
        if (seen.add(trace.lines().take(4).joinToString("\n"))) runCatching { store("Problem", trace, System.currentTimeMillis()) }
        Diary.note("Something went wrong in Iris. There is a report about it in Setup")
    }

    fun all(): List<File> = dir.listFiles().orEmpty().filter { it.name.endsWith(".md") }.sortedByDescending { at(it) }
    fun at(f: File) = f.nameWithoutExtension.toLongOrNull() ?: 0
    /** Whether Iris ended, and did not just have a problem. */
    fun ended(f: File) = runCatching { !f.useLines { it.first() }.startsWith("**Problem") }.getOrDefault(true)
    fun clear() { dir.listFiles().orEmpty().forEach { it.delete() } }

    private fun store(what: String, trace: String, at: Long) {
        // the short version first, in case the rest fails too
        val f = File(dir, "$at.md"); f.writeText("**$what in Iris ${BuildConfig.VERSION_NAME}**\n\n```\n${trace.trim().take(6000)}\n```\n"); runCatching { f.writeText(report(what, trace, at)) }
        all().drop(KEEP).forEach { it.delete() }
    }

    /** Written for a public issue page, so it leaves out which apps the user has and anything a notification says. */
    private fun report(what: String, trace: String, at: Long): String {
        fun yes(b: Boolean) = if (b) "yes" else "no"
        val one = runCatching { Build.VERSION::class.java.getDeclaredField("SEM_PLATFORM_INT").getInt(null) - 90_000 }.getOrNull()?.takeIf { it > 0 }?.let { ", One UI ${it / 10_000}.${it % 10_000 / 100}" }.orEmpty()
        return """
            |**$what in Iris ${BuildConfig.VERSION_NAME}**
            |
            |- Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH).format(Date(at))}
            |- Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})$one
            |- Running for: ${(SystemClock.elapsedRealtime() - born) / 1000} seconds
            |- Allowed: notifications ${yes(Allowed.listening(app))}, accessibility ${yes(Allowed.access(app))}, overlay ${yes(Allowed.overlay(app))}, unrestricted battery ${yes(Allowed.unrestricted(app))}
            |
            |```
            |${trace.trim().take(6000)}
            |```
            |
            |Before it:
            |
            |```
            |${Diary.text(15)}
            |```
        """.trimMargin()
    }

    /** GitHub's page for a new issue with the report filled in. The user sees it there before sending. A page address can only be so long, so a long report is cut. */
    fun issue(f: File): Uri {
        val t = f.readText(); val title = t.lines().firstOrNull { it.contains("Exception") || it.contains("Error") }?.trim()?.take(120) ?: t.lines().first().trim('*')
        var n = t.length; var u: Uri
        do { u = Uri.parse("https://github.com/${BuildConfig.REPO}/issues/new").buildUpon().appendQueryParameter("title", title).appendQueryParameter("body", if (n < t.length) t.take(n) + "\n```\n(cut, the rest is on the clipboard)" else t).build(); n = n * 3 / 4 } while (u.toString().length > 7000)
        return u
    }

    /** Android remembers why it stopped an app. This is how Iris finds out what happened to it during the night. */
    fun lastExits(seen: Long, then: (Long) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) return
        thread(name = "iris-exits") {
            val news = runCatching { app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10).filter { it.timestamp > seen }.sortedBy { it.timestamp } }.getOrDefault(emptyList())
            for (e in news) {
                val more = e.description?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                val why = when (e.reason) {
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "Android stopped Iris to free memory"
                    ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "Iris was force-stopped$more"
                    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "Iris crashed"
                    ApplicationExitInfo.REASON_ANR -> "Iris was stuck, so Android stopped it"
                    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "Android restarted Iris because a permission changed"
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android stopped Iris for using too much$more"
                    16 /* REASON_PACKAGE_UPDATED */ -> "Iris was updated"
                    ApplicationExitInfo.REASON_EXIT_SELF -> continue
                    ApplicationExitInfo.REASON_SIGNALED -> if (all().any { kotlin.math.abs(at(it) - e.timestamp) < 5000 }) "Iris crashed" else "Android stopped Iris, signal ${e.status}$more"
                    else -> "Android stopped Iris, reason ${e.reason}$more"
                }
                // these two never reach the handler above
                if (e.reason == ApplicationExitInfo.REASON_ANR || e.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) runCatching {
                    val trace = if (e.reason == ApplicationExitInfo.REASON_ANR) e.traceInputStream?.bufferedReader()?.use { r -> r.lineSequence().dropWhile { !it.startsWith("\"main\"") }.take(60).joinToString("\n") } else null
                    store(if (e.reason == ApplicationExitInfo.REASON_ANR) "Not responding" else "Graphics crash", e.description.orEmpty() + "\n" + trace.orEmpty(), e.timestamp)
                }
                Diary.note(why, at = e.timestamp)
            }
            news.lastOrNull()?.let { e -> Handler(Looper.getMainLooper()).post { then(e.timestamp) } }
        }
    }
}
