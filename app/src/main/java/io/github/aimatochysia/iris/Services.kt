package io.github.aimatochysia.iris

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import java.util.Calendar

/** Only a place to draw from. It asks for no events and no screen content. */
class Access : AccessibilityService() {
    override fun onServiceConnected() { Player.access = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Player.turned() }
    override fun onDestroy() { if (Player.access === this) { Player.stop(false); Player.access = null }; super.onDestroy() }
}

class Listener : NotificationListenerService() {
    private val seen = LinkedHashMap<String, Pair<Long, String>>()

    override fun onListenerConnected() { StockPopups.apply(this, true) }
    override fun onListenerDisconnected() { StockPopups.apply(this, false) }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Player.turned() }

    override fun onNotificationPosted(sbn: StatusBarNotification, map: RankingMap) {
        if (!Store.on) return
        val n = sbn.notification; val test = sbn.packageName == packageName
        if (test && n.channelId != TEST_CHANNEL) return
        if (sbn.isOngoing || n.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_FOREGROUND_SERVICE) != 0) return
        // calls have a screen of their own; players, downloads and timers update all the time
        if (n.category in setOf(Notification.CATEGORY_CALL, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE)) return
        val rank = Ranking(); if (!map.getRanking(sbn.key, rank)) return
        // do not disturb is holding this one back, or the user has turned its sound off
        if (!rank.matchesInterruptionFilter() || rank.importance < if (Store.quiet) NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_HIGH) return

        val x = n.extras; val title = (x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: x.getCharSequence(Notification.EXTRA_TITLE))?.toString().orEmpty()
        val text = (x.getCharSequence(Notification.EXTRA_TEXT) ?: x.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
        // apps repost the same notification to change small things: play once per message
        val t = System.currentTimeMillis(); val before = seen.put(sbn.key, t to "$title\n$text"); if (seen.size > 60) seen.remove(seen.keys.first())
        if (before != null && (before.second == "$title\n$text" && t - before.first < 60_000 || n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)) return

        val c = Calendar.getInstance(); val pick = choose(Store.rules, Store.bands, sbn.packageName, title, text, c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE))
        val scene = (if (test) x.getString(TEST_SCENE)?.let(Store::scene) else null) ?: Store.scene(pick.to) ?: return
        val icon = runCatching { packageManager.getApplicationIcon(sbn.packageName) }.getOrNull()?.let { d -> Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also { b -> d.setBounds(0, 0, 144, 144); d.draw(Canvas(b)) } }
        val name = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault("")
        val color = if (n.color != 0) n.color or 0xFF000000.toInt() else icon?.let { val s = Bitmap.createScaledBitmap(it, 1, 1, true); s.getPixel(0, 0) or 0xFF000000.toInt() } ?: 0xFF4A3FB5.toInt()
        val acts = n.actions.orEmpty().filter { it.remoteInputs.isNullOrEmpty() && it.actionIntent != null }.take(2).map { it.title.toString() to it.actionIntent }
        Player.show(Note(sbn.key, sbn.packageName, name, title.ifBlank { name }, text, icon, color, n.contentIntent, acts), scene)
    }

    companion object { const val TEST_CHANNEL = "test"; const val TEST_SCENE = "iris.scene" }
}

/** Opens what a notification points to, asking for the unlock first when the phone is locked. */
class OpenActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val go = @Suppress("DEPRECATION") intent.getParcelableExtra<PendingIntent>("open") ?: return finish()
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) return send(go)
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = send(go)
            override fun onDismissCancelled() = finish()
            override fun onDismissError() = finish()
        })
    }
    private fun send(p: PendingIntent) {
        val o = if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null
        runCatching { p.send(this, 0, null, null, null, null, o) }; finish()
    }
    companion object {
        fun intent(c: Context, p: PendingIntent): Intent = Intent(c, OpenActivity::class.java).putExtra("open", p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
