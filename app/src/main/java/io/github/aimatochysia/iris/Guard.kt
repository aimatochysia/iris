package io.github.aimatochysia.iris

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

/** Keeps Iris running in the background. Android starts it again when it stops, and [Boot] starts it with the phone. */
class Guard : Service() {
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_SCREEN_OFF) Player.screenOff() else Health.look(c) }
    }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate(); front()
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT) })
    }
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int { front(); return START_STICKY }
    override fun onDestroy() { unregisterReceiver(screen); super.onDestroy() }

    private fun front() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Iris is running", NotificationManager.IMPORTANCE_MIN).apply { description = "Android asks for this while an app stays in the background. You can hide it here, and Iris keeps running."; setShowBadge(false) })
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_note).setContentTitle("Iris is on").setContentText("Plays an effect when a notification arrives").setShowWhen(false).setOngoing(true).setContentIntent(opener(this)).build()
        // without it Iris still works, but Android is quicker to stop it
        runCatching { if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n) }.onFailure { Log.w("Iris", "guard", it); stopSelf() }
    }

    companion object {
        private const val CHANNEL = "running"
        fun opener(c: Context): PendingIntent = PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java).putExtra("setup", true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        /** Starts or stops it, whichever fits the settings. */
        fun sync(c: Context) {
            val i = Intent(c, Guard::class.java)
            if (Store.on && Allowed.listening(c)) runCatching { c.startForegroundService(i) }.onFailure { Log.w("Iris", "guard", it) } else c.stopService(i)
        }
    }
}

/** The phone has started, or Iris was updated. */
class Boot : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            // since Android 15 this also comes when Iris is opened after a force stop, long after the phone has started
            Intent.ACTION_BOOT_COMPLETED -> { val n = starts(c); if (n != Store.starts) { Store.starts = n; Store.save(); Diary.note("The phone started") } }
            Intent.ACTION_MY_PACKAGE_REPLACED -> Diary.note("This is now version ${BuildConfig.VERSION_NAME}")
            else -> return
        }
        Guard.sync(c)
    }

    companion object {
        /** How often this phone has been started. */
        fun starts(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, 0)
    }
}

/** Looks after the two connections to Android that an effect needs, because Android and some makers' battery savers drop them without a word. */
object Health {
    private const val CHANNEL = "problems"
    private const val GRACE = 15_000L
    private val main = Handler(Looper.getMainLooper())
    private val born = SystemClock.elapsedRealtime()
    private var since = 0L
    private var looked = 0L
    private var told = false

    /** Android needs a moment to connect, mostly after a start. */
    fun later(c: Context) { main.postDelayed({ look(c) }, GRACE + 1000) }

    /** Whether Android had its time and still hasn't connected something that is switched on. */
    fun stuck(c: Context, what: Any?, on: Boolean) = on && what == null && SystemClock.elapsedRealtime() - born > GRACE

    fun look(c: Context) {
        val app = c.applicationContext; val t = SystemClock.elapsedRealtime(); val access = Player.access != null; val deaf = Listener.connected == null && Allowed.listening(app)
        if (access && told) { told = false; app.getSystemService(NotificationManager::class.java).cancel(2) }
        if (!Store.on || t - born < GRACE) return
        if (!deaf && (access || !Store.hadAccess && !Allowed.access(app))) { since = 0; return }
        // for a moment this is normal, such as right after someone has switched it on
        if (since == 0L) { since = t; return later(app) }
        if (t - since < GRACE || t - looked < 60_000 && looked > 0) return
        looked = t
        if (deaf) { Diary.note("Notification access is on, but Android has not connected it. Asked again"); Listener.reconnect(app) }
        if (access) return
        when {
            Allowed.access(app) -> if (Allowed.secure(app)) { Diary.note("Accessibility was on, but not connected. Switched it off and on"); turnOn(app) } else tell(app, "Accessibility is on, but Android has not connected it. Turn it off and on again.")
            Store.hadAccess -> if (Allowed.secure(app)) { Diary.note("Android had switched Accessibility off. Switched it on again"); turnOn(app) } else tell(app, "Android has switched Accessibility off. Tap to turn it on again.")
        }
    }

    /** Only possible with the permission that is given from a computer, see Setup. */
    fun turnOn(c: Context) {
        val me = ComponentName(c, Access::class.java).flattenToString(); val r = c.contentResolver; val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        fun others() = Settings.Secure.getString(r, key).orEmpty().split(':').filter { it.isNotBlank() && ComponentName.unflattenFromString(it)?.packageName != c.packageName }
        fun on() = runCatching { Settings.Secure.putString(r, key, (others() + me).joinToString(":")); Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1) }
        fun offAndOn() { runCatching { Settings.Secure.putString(r, key, others().joinToString(":")) }; main.postDelayed({ on() }, 800) }
        // Android may take a force-stopped service for a crashed one. It is then on, but only gets connected after it was off once more
        if (Allowed.access(c)) offAndOn() else { on(); main.postDelayed({ if (Player.access == null) offAndOn() }, 5000) }
    }

    private fun tell(c: Context, what: String) {
        if (told) return
        told = true; Diary.note(what); if (!Allowed.notify(c)) return; val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "When Iris needs you", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(2, Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_note).setContentTitle("Iris can't draw on the lock screen").setContentText(what).setStyle(Notification.BigTextStyle().bigText(what)).setAutoCancel(true).setContentIntent(Guard.opener(c)).build())
    }
}
