package io.github.aimatochysia.iris

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

class App : Application() {
    override fun onCreate() { super.onCreate(); Pics.init(this); Store.load(this); Player.init(this) }
}

/** What the user has allowed so far. */
object Allowed {
    fun listening(c: Context) = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == c.packageName }
    fun access(c: Context) = Player.access != null || Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == c.packageName }
    fun overlay(c: Context) = Settings.canDrawOverlays(c)
    fun secure(c: Context) = c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED
    fun notify(c: Context) = android.os.Build.VERSION.SDK_INT < 33 || c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
}

/** Android's own switch for pop-ups. Notifications still arrive, make their sound and sit in the shade. */
object StockPopups {
    private const val KEY = "heads_up_notifications_enabled"
    /** Silences them only while Iris is there to take over. */
    fun apply(c: Context, listening: Boolean) {
        if (!Allowed.secure(c)) return
        runCatching { Settings.Global.putInt(c.contentResolver, KEY, if (Store.silence && Store.on && listening) 0 else 1) }
    }
}
