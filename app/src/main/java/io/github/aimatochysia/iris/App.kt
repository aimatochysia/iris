package io.github.aimatochysia.iris

import android.app.AppOpsManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings

class App : Application() {
    override fun onCreate() {
        super.onCreate(); Crashes.init(this); Diary.load(this); Pics.init(this); Store.load(this); Player.init(this); if (Store.starts == 0) { Store.starts = Boot.starts(this); Store.save() }
        Crashes.lastExits(Store.exits) { Store.exits = it; Store.save() }
        Diary.note("Iris started"); Health.later(this)
    }
}

/** What the user has allowed so far. */
object Allowed {
    private fun lists(c: Context, setting: String) = Settings.Secure.getString(c.contentResolver, setting).orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == c.packageName }
    /** Android writes it down a moment after it has connected. */
    fun listening(c: Context) = Listener.connected != null || lists(c, "enabled_notification_listeners")
    /** Switched on in Android's settings. Whether it is connected too is up to [Player.access]. */
    fun access(c: Context) = Player.access != null || lists(c, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    fun overlay(c: Context) = Settings.canDrawOverlays(c)
    fun unrestricted(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
    fun secure(c: Context) = c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED
    fun notify(c: Context) = Build.VERSION.SDK_INT < 33 || c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
    /** Every app may do this until the user forbids it, since Android 14 under Special app access. */
    fun screenOn(c: Context) = Build.VERSION.SDK_INT < 34 || runCatching { c.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow("android:turn_screen_on", Process.myUid(), c.packageName) }.getOrNull().let { it != AppOpsManager.MODE_IGNORED && it != AppOpsManager.MODE_ERRORED }
}
