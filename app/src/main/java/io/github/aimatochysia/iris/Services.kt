package io.github.aimatochysia.iris

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import java.util.Calendar

/** Only a place to draw from. It asks for no events and no screen content. */
class Access : AccessibilityService() {
    override fun onServiceConnected() { Player.access = this; if (!Store.hadAccess) { Store.hadAccess = true; Store.save() }; Health.look(this) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Player.turned() }
    override fun onUnbind(i: Intent?): Boolean { off(); return super.onUnbind(i) }
    override fun onDestroy() { off(); super.onDestroy() }
    /** Someone switched it off. When Android drops it by itself, Iris is not running to hear about it. */
    private fun off() { if (Player.access === this) { Player.stop(false); Player.access = null; Store.hadAccess = false; Store.save() } }
}

class Listener : NotificationListenerService() {
    private val alerts = Alerts()
    private val main = Handler(Looper.getMainLooper())
    private val awake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iris:think").apply { setReferenceCounted(false) } }

    override fun onListenerConnected() {
        connected = this; alerts.forget(); val now = System.currentTimeMillis()
        // what is in the shade already is not news, except when it came while Iris was starting
        val map = runCatching { currentRanking }.getOrNull()
        for (n in runCatching { activeNotifications.orEmpty() }.getOrDefault(emptyArray())) { val p = take(n, map) ?: continue; if (now - n.postTime < CATCH_UP && !Crashes.recent) consider(p) else alerts.known(p) }
        Guard.sync(this); Health.look(this)
    }
    override fun onListenerDisconnected() { if (connected === this) connected = null }
    override fun onDestroy() { if (connected === this) connected = null; super.onDestroy() }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Player.turned() }
    override fun onNotificationRemoved(sbn: StatusBarNotification) = alerts.gone(sbn.key)
    override fun onNotificationPosted(sbn: StatusBarNotification, map: RankingMap) { take(sbn, map)?.let(::consider) }

    /** Null when it doesn't count. When something about one can't be read, it still plays, and doesn't take the next ones down with it. */
    private fun take(sbn: StatusBarNotification, map: RankingMap?): Post? = try { if (counts(sbn)) read(sbn, map) else null } catch (e: Throwable) {
        Crashes.caught(e); Post(sbn.key, sbn.groupKey.orEmpty(), sbn.packageName, System.currentTimeMillis(), NotificationManager.IMPORTANCE_DEFAULT)
    }

    /** Calls have a screen of their own. Players, downloads and timers update all the time. */
    private fun counts(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification; if (sbn.packageName == packageName) return n.channelId == TEST_CHANNEL
        return !sbn.isOngoing && n.flags and Notification.FLAG_FOREGROUND_SERVICE == 0 && n.category !in IGNORED && !runCatching { n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) }.getOrDefault(false)
    }

    /** Apps can put things in a notification that Iris can't open. Whatever can be read is used, and the rules for the app and the time of day always work. */
    @Suppress("DEPRECATION")
    private fun read(sbn: StatusBarNotification, map: RankingMap?): Post {
        val n = sbn.notification; val x = n.extras; val rank = Ranking().takeIf { r -> map != null && map.getRanking(sbn.key, r) }
        fun <T> safe(f: () -> T?): T? = runCatching(f).getOrNull()
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { k -> safe { x.getCharSequence(k)?.toString() }?.takeIf(String::isNotBlank) }.orEmpty()
        val last = safe { x.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle }
        val who = safe { last?.getParcelable<Person>("sender_person") }; val me = safe { x.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON) }
        val sender = who?.name ?: safe { last?.getCharSequence("sender") }; val from = sender?.toString().orEmpty()
        return Post(
            sbn.key, sbn.groupKey.orEmpty(), sbn.packageName, System.currentTimeMillis(), rank?.importance ?: NotificationManager.IMPORTANCE_DEFAULT,
            text(Notification.EXTRA_CONVERSATION_TITLE, Notification.EXTRA_TITLE), text(Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT), from,
            chat = last != null || n.category == Notification.CATEGORY_MESSAGE || Build.VERSION.SDK_INT >= 31 && rank?.isConversation == true,
            once = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0,
            summary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0, child = n.group != null && n.flags and Notification.FLAG_GROUP_SUMMARY == 0, loud = n.groupAlertBehavior,
            held = rank != null && !rank.matchesInterruptionFilter(), heard = if (Build.VERSION.SDK_INT >= 29) rank?.lastAudiblyAlertedMillis ?: 0 else 0,
            sent = safe { last?.getLong("time") } ?: 0, own = last != null && (who == null && sender == null || who != null && me != null && who.key == me.key && from == me.name?.toString()),
            color = n.color, scene = if (sbn.packageName == packageName) x.getString(TEST_SCENE) else null,
        )
    }

    private fun consider(p: Post) {
        val a = alerts.judge(p, if (Store.quiet) NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_HIGH)
        if (!Store.on) return
        when (a) {
            Answer.PLAY -> { stayAwake(); play(p) }
            Answer.WAIT -> { stayAwake(); main.postDelayed({ alerts.about(p)?.let(::play) }, 300) }
            Answer.GROUP -> main.postDelayed({ if (!alerts.answered(p)) Diary.note(a.why!!, p.pkg) }, 2000)
            else -> if (a.why != null) Diary.note(a.why, p.pkg)
        }
    }

    /** With the screen off, the processor may go back to sleep before the effect has started. */
    @SuppressLint("WakelockTimeout") private fun stayAwake() = awake.acquire(6_000)

    private fun play(p: Post) {
        try {
            val c = Calendar.getInstance(); val pick = choose(Store.rules, Store.bands, p.pkg, p.title, p.text, c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), p.from)
            val scene = p.scene?.let(Store::scene) ?: Store.scene(pick.to)
            Diary.note(if (scene == null) "No effect, as your rules say" else Player.show(scene, p.pkg) { tint(p) }.text, p.pkg)
            Voice.read(this, p)
            if (Player.access == null) Health.look(this)
        } catch (e: Throwable) { Crashes.caught(e) }
    }

    /** The colour the app gave its notification, or else the average colour of its icon. */
    private fun tint(p: Post): Int = if (p.color != 0) p.color or 0xFF000000.toInt() else runCatching {
        val s = 24; val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888); packageManager.getApplicationIcon(p.pkg).apply { setBounds(0, 0, s, s); draw(Canvas(b)) }
        val px = IntArray(s * s).also { b.getPixels(it, 0, s, 0, 0, s, s) }.filter { Color.alpha(it) > 200 }
        Color.rgb(px.sumOf(Color::red) / px.size, px.sumOf(Color::green) / px.size, px.sumOf(Color::blue) / px.size)
    }.getOrDefault(0xFF4A3FB5.toInt())

    companion object {
        const val TEST_CHANNEL = "test"; const val TEST_SCENE = "iris.scene"
        private const val CATCH_UP = 10_000L
        private val IGNORED = setOf(Notification.CATEGORY_CALL, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE)
        var connected: Listener? = null; private set

        /** Asks Android to connect again. Before Android 14 it only listens to that while the old connection is still there. */
        fun reconnect(c: Context) {
            val me = ComponentName(c, Listener::class.java)
            runCatching { if (Build.VERSION.SDK_INT >= 34) requestUnbind(me) else connected?.requestUnbind(); requestRebind(me) }
        }
    }
}
