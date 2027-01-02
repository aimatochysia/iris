package io.github.aimatochysia.iris

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Reads messages aloud with the phone's own voice. It stays off until the user turns it on. Main thread only. */
object Voice {
    private const val AFTER_SOUND = 1500L // the notification sound goes first
    private const val KEEP_MS = 60_000L
    private val main = Handler(Looper.getMainLooper())
    private val kind = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(kind).build()
    private var tts: TextToSpeech? = null
    private var ready = false
    private val queue = ArrayDeque<String>()
    private var left = 0 // handed over and not finished
    private var awake: PowerManager.WakeLock? = null

    fun read(c: Context, p: Post) {
        val wanted = when (Store.voiceFor) { Aloud.CHATS -> p.chat; Aloud.ALL -> true; Aloud.CHOSEN -> p.pkg in Store.voiceApps }
        if (!Store.voice || p.scene != null || !wanted) return
        quiet(c)?.let { return Diary.note("Not read aloud: $it", p.pkg) }
        val name = runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(p.pkg, 0)).toString() } }.getOrDefault("")
        say(c, aloud(name, p.title, p.from, p.text, Store.voiceWhole), AFTER_SOUND)
    }

    /** Why this is not the moment to speak, or null. */
    private fun quiet(c: Context): String? {
        val a = c.getSystemService(AudioManager::class.java); val worn = a.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in WORN }
        return when {
            a.mode != AudioManager.MODE_NORMAL -> "a call is going on"
            Store.voiceHeadphones && !worn -> "no headphones"
            a.ringerMode != AudioManager.RINGER_MODE_NORMAL && !worn -> "the phone is silent"
            left + queue.size >= 4 -> "too many at once"
            else -> null
        }
    }

    fun say(c: Context, text: String, wait: Long = 0) {
        if (text.isBlank()) return
        val app = c.applicationContext; main.removeCallbacks(rest); queue += text
        val lock = awake ?: app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iris:voice").apply { setReferenceCounted(false) }.also { awake = it }; lock.acquire(45_000)
        main.postDelayed({ start(app) }, wait)
    }

    private fun start(app: Context) {
        if (ready) return speak(app)
        if (tts != null) return // still getting ready
        main.postDelayed({ if (tts != null && !ready) { Diary.note("The phone's voice did not get ready in time"); queue.clear(); end(app) } }, 20_000)
        tts = TextToSpeech(app) { status -> main.post {
            val t = tts ?: return@post; if (status != TextToSpeech.SUCCESS) { Diary.note("The phone has no voice to read messages with"); queue.clear(); return@post end(app) }
            t.setAudioAttributes(kind); ready = true
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { main.post { one(app) } }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { main.post { one(app) } }
            })
            speak(app)
        } }
    }
    private fun speak(app: Context) {
        val t = tts ?: return; if (queue.isNotEmpty() && left == 0) app.getSystemService(AudioManager::class.java).requestAudioFocus(focus) // music gets softer meanwhile
        while (queue.isNotEmpty()) if (t.speak(queue.removeFirst(), TextToSpeech.QUEUE_ADD, Bundle(), "iris") == TextToSpeech.SUCCESS) left++
        if (left == 0) end(app)
    }
    private fun one(app: Context) { left--; if (left <= 0) end(app) }
    private fun end(app: Context) {
        left = 0; app.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus); awake?.let { if (it.isHeld) it.release() }
        main.removeCallbacks(rest); main.postDelayed(rest, if (ready) KEEP_MS else 0)
    }
    private val rest = Runnable { tts?.shutdown(); tts = null; ready = false }

    private val WORN = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID, 26 /* TYPE_BLE_HEADSET, from Android 12 */)
}
