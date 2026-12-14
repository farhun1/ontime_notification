package app.ontime.notifier

import android.content.Context

class Prefs(c: Context) {
    private val sp = c.applicationContext.getSharedPreferences("ontime", Context.MODE_PRIVATE)

    var keeperOn: Boolean
        get() = sp.getBoolean("keeperOn", false)
        set(v) = sp.edit().putBoolean("keeperOn", v).apply()
    var intervalMin: Int
        get() = sp.getInt("intervalMin", 1) // 1 min: a call waits at most this long for Play services to wake
        set(v) = sp.edit().putInt("intervalMin", v.coerceIn(1, 15)).apply()
    /** Epoch ms when the keeper was last switched on; splits "before" and "with keeper" stats. */
    var keeperSince: Long
        get() = sp.getLong("keeperSince", 0)
        set(v) = sp.edit().putLong("keeperSince", v).apply()
    var lastPoke: Long
        get() = sp.getLong("lastPoke", 0)
        set(v) = sp.edit().putLong("lastPoke", v).apply()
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
}
