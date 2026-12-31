package io.github.aimatochysia.iris

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Looks at the GitHub releases page. Nothing is downloaded or installed until the user says so. */
object Updates {
    class Release(val version: String, val notes: String, val apk: String, val sig: String)
    private const val DAY = 24 * 60 * 60 * 1000L
    private val main = Handler(Looper.getMainLooper())
    val possible get() = BuildConfig.MINISIGN_KEY.isNotBlank()

    /** [force] is the button under Setup: it ignores the daily limit and a skipped version. */
    fun check(force: Boolean, then: (Release?, String?) -> Unit) {
        val now = System.currentTimeMillis()
        // 0.0.0 is a build from a branch, so every release is newer and it would ask each time
        if (!force && (!Store.updates || !possible || now - Store.checked < DAY || BuildConfig.VERSION_NAME == "0.0.0")) return
        thread(name = "iris-update") {
            val r = runCatching { parse(String(open("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest").inputStream.use { it.readNBytesCompat(2 shl 20) })) }
            main.post {
                if (r.isSuccess) { Store.checked = now; Store.save() }
                r.onFailure { Log.w("Iris", "looking for updates", it) }
                val found = r.getOrNull()?.takeIf { newer(it.version, BuildConfig.VERSION_NAME) && (force || it.version != Store.skipped) }
                if (found != null || force) then(found, if (r.isFailure) "Could not reach GitHub" else null)
            }
        }
    }

    private fun parse(s: String): Release? {
        val j = JSONObject(s); val a = j.optJSONArray("assets") ?: return null; var apk: String? = null; var sig: String? = null
        for (i in 0 until a.length()) { val f = a.getJSONObject(i); val n = f.getString("name"); val u = f.getString("browser_download_url"); if (n.endsWith(".apk")) apk = u; if (n.endsWith(".apk.minisig")) sig = u }
        return Release(j.getString("tag_name").removePrefix("v"), j.optString("body").take(2000), apk ?: return null, sig ?: return null)
    }

    fun fetch(c: Context, r: Release, progress: (Float) -> Unit, done: (String?) -> Unit) {
        val app = c.applicationContext
        thread(name = "iris-update") {
            val f = File(app.cacheDir, "update.apk")
            val err = runCatching {
                val sig = String(open(r.sig).inputStream.use { it.readNBytesCompat(1 shl 16) }); val con = open(r.apk); val total = con.contentLengthLong
                con.inputStream.use { i -> f.outputStream().use { o -> val b = ByteArray(1 shl 16); var n = 0L; while (true) { val k = i.read(b); if (k < 0) break; o.write(b, 0, k); n += k; check(n < 200L shl 20); if (total > 0) { val p = n / total.toFloat(); main.post { progress(p) } } } } }
                check(f.inputStream().buffered().use { Minisign.verify(BuildConfig.MINISIGN_KEY, sig, it) }) { "The signature does not match, so this file was not installed." }
                install(app, f)
            }.exceptionOrNull()?.also { Log.w("Iris", "getting the update", it) }?.let { if (it is IllegalStateException) it.message else "The download failed" }
            f.delete(); main.post { done(err) }
        }
    }

    private fun install(c: Context, f: File) {
        val pi = c.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(c.packageName); setSize(f.length()) })
        pi.openSession(id).use { s ->
            s.openWrite("iris.apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(PendingIntent.getBroadcast(c, id, Intent(c, InstallReceiver::class.java), flags).intentSender)
        }
    }

    private fun open(u: String): HttpURLConnection {
        require(u.startsWith("https://")); val c = URL(u).openConnection() as HttpURLConnection; c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "Iris"); c.setRequestProperty("Accept", if (u.contains("api.github.com")) "application/vnd.github+json" else "*/*"); check(c.responseCode == 200) { "GitHub answered ${c.responseCode}" }; return c
    }
    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); while (o.size() < max) { val n = read(b); if (n < 0) break; o.write(b, 0, n) }; return o.toByteArray() }
}

/** Android answers an install here. It normally wants the user to confirm, and this shows that screen. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> @Suppress("DEPRECATION") i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { e -> Log.w("Iris", "asking to install", e) } }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> { val why = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty(); Log.w("Iris", "not installed: $why"); Toast.makeText(c, "Update not installed: $why", Toast.LENGTH_LONG).show() }
        }
    }
}
