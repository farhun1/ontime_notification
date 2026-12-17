package app.ontime.notifier

import android.content.Context

class Prefs(c: Context) {
    private val sp = c.applicationContext.getSharedPreferences("ontime", Context.MODE_PRIVATE)

    var keeperOn: Boolean
        get() = sp.getBoolean("keeperOn", false)
        set(v) = sp.edit().putBoolean("keeperOn", v).apply()
    /** Seconds between wake-ups. Shorter means a call waits less for Play services; 60 s was the old default. */
    var intervalSec: Int
        // Migrates the old minutes setting and snaps to a slider stop, so the UI shows what the keeper really uses.
        get() = nearestStep(sp.getInt("intervalSec", sp.getInt("intervalMin", 1) * 60))
        set(v) = sp.edit().putInt("intervalSec", nearestStep(v)).apply()
    /** Alarm-clock alarms ignore Doze throttling (needed for calls while the phone idles) but show an alarm icon. */
    var alarmClock: Boolean
        get() = sp.getBoolean("alarmClock", true)
        set(v) = sp.edit().putBoolean("alarmClock", v).apply()
    /** Epoch ms when the keeper was last switched on; splits "before" and "with keeper" stats. */
    var keeperSince: Long
        get() = sp.getLong("keeperSince", 0)
        set(v) = sp.edit().putLong("keeperSince", v).apply()
    var lastPoke: Long
        get() = sp.getLong("lastPoke", 0)
        set(v) = sp.edit().putLong("lastPoke", v).apply()
    /** Epoch ms when the watchdog alarm last had to restart the keeper (0 = never). */
    var lastWatchdog: Long
        get() = sp.getLong("lastWatchdog", 0)
        set(v) = sp.edit().putLong("lastWatchdog", v).apply()
    /** Last wake-up problem, shown in the app; cleared by the next wake-up that works. */
    var pokeError: String?
        get() = sp.getString("pokeError", null)
        set(v) = sp.edit().putString("pokeError", v).apply()
    /** Last re-apply problem, shown in the app; cleared by the next successful re-apply. */
    var applyError: String?
        get() = sp.getString("applyError", null)
        set(v) = sp.edit().putString("applyError", v).apply()
    /** Epoch ms before which no new re-apply starts: in-flight guard and backoff after a failure. */
    var retryAfter: Long
        get() = sp.getLong("retryAfter", 0)
        set(v) = sp.edit().putLong("retryAfter", v).apply()
    var lastFix: Long
        get() = sp.getLong("lastFix", 0)
        set(v) = sp.edit().putLong("lastFix", v).apply()
    /** Set once the user ran the WhatsApp call fix; the keeper then re-applies it. */
    var whatsAppFix: Boolean
        get() = sp.getBoolean("whatsAppFix", false)
        set(v) = sp.edit().putBoolean("whatsAppFix", v).apply()
    /** Apps that get the full (battery-costly) fix; defaults to messaging/call apps. */
    var full: Set<String>
        get() = sp.getStringSet("full", null) ?: Fix.DEFAULT_FULL
        set(v) = sp.edit().putStringSet("full", v).apply()

    companion object {
        /** Slider stops, in seconds. */
        val STEPS = listOf(30, 60, 120, 180, 300, 600, 900)

        fun nearestStep(sec: Int) = STEPS.minBy { kotlin.math.abs(it - sec) }

        fun label(sec: Int) = if (sec < 60) "$sec s" else "${sec / 60} min"
    }
}
