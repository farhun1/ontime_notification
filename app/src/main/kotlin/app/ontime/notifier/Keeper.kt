package app.ontime.notifier

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Process
import android.os.UserManager
import android.os.SystemClock

/**
 * HyperOS freezes Play services (the push socket owner) on screen-off and only thaws it on events like a broadcast.
 * An explicit broadcast to a GMS receiver is such an event (verified: THAW reason bc_action), so the keeper sends one
 * on an exact alarm. Shizuku is only needed for the 6 h re-apply of settings.
 */
object Keeper {
    private const val ACTION_POKE = "app.ontime.notifier.POKE"
    const val ACTION_WATCHDOG = "app.ontime.notifier.WATCHDOG"

    private fun intent(c: Context, action: String = ACTION_POKE) =
        PendingIntent.getBroadcast(c, if (action == ACTION_POKE) 0 else 2, Intent(c, KeeperReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /**
     * Arms the next wake-up. Called FIRST in every receiver run, so the chain can't die while the work is still going
     * (14-16 Dec: the phone slept mid-run, the old end-of-run reschedule never executed and nothing woke Play services
     * for 4-6 h until the screen came on).
     *
     * Two modes:
     * - alarm clock (default): exempt from Doze throttling. Plain setExactAndAllowWhileIdle is limited to roughly one
     *   alarm per 4-15 min while the phone idles, which is exactly when a call needs the 1 min cadence.
     * - exact-while-idle: no alarm icon in the status bar, but Doze stretches the interval.
     *
     * A second, inexact alarm acts as a watchdog: it is pushed back on every run, so it only fires when the main alarm
     * didn't (it was dropped, e.g. the system removes exact alarms when the exact-alarm access is revoked, or it ran
     * very late), and then it restarts the chain. A force-stop or the HyperOS cleaner removes both alarms; only opening
     * the app re-arms them then.
     *
     * Both exact modes need the "Alarms & reminders" special access. Android 14+ doesn't grant it to a fresh install,
     * and setAlarmClock throws without it, so without access the keeper falls back to an inexact alarm (late in Doze,
     * but alive) and the app asks for the access.
     */
    fun schedule(c: Context) {
        val prefs = Prefs(c)
        val am = c.getSystemService(AlarmManager::class.java)
        if (!prefs.keeperOn) { am.cancel(intent(c)); am.cancel(intent(c, ACTION_WATCHDOG)); return }
        val ms = prefs.intervalSec * 1000L
        val at = SystemClock.elapsedRealtime() + ms // the alarm-clock branch needs wall-clock time instead
        val exact = am.canScheduleExactAlarms()
        try {
            when {
                !exact -> am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent(c))
                prefs.alarmClock -> {
                    val show = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(System.currentTimeMillis() + ms, show), intent(c))
                }
                else -> am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent(c))
            }
        } catch (e: SecurityException) {
            // Access revoked between the check and the call: keep the chain alive with an inexact alarm.
            // The app shows the missing access live (Keeper.canExact), so nothing is stored here.
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent(c))
        }
        // Without exact access Doze legitimately stretches the main alarm to 9-15 min; don't treat that as a dead chain.
        val watchdogMs = maxOf(if (exact) WATCHDOG_MIN_MS else WATCHDOG_INEXACT_MS, ms * 3)
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + watchdogMs,
            intent(c, ACTION_WATCHDOG))
    }

    private const val WATCHDOG_MIN_MS = 5 * 60_000L
    private const val WATCHDOG_INEXACT_MS = 20 * 60_000L

    /**
     * Wakes Play services in the main and the second space. SchedulerReceiver is exported without a permission
     * (checked in the GMS manifest, 14 Dec 2026), so no Shizuku is needed; Greeze thaws Play services on it
     * (reason bc_action). Reaching the second space (a clone profile) needs INTERACT_ACROSS_USERS, granted once.
     */
    fun poke(c: Context) {
        val prefs = Prefs(c)
        val i = Intent().setComponent(ComponentName(Fix.GMS, "${Fix.GMS}.gcm.nts.SchedulerReceiver"))
        c.sendBroadcast(i)
        prefs.lastPoke = System.currentTimeMillis()
        try {
            if (coversOtherSpaces(c)) c.getSystemService(UserManager::class.java).userProfiles
                .filter { it != Process.myUserHandle() }.forEach { c.sendBroadcastAsUser(i, it) }
            prefs.pokeError = null
        } catch (e: Exception) {
            prefs.pokeError = "Couldn't wake the second space: ${e.message}"
        }
    }

    fun canExact(c: Context) = c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun coversOtherSpaces(c: Context) =
        c.checkSelfPermission("android.permission.INTERACT_ACROSS_USERS") == PackageManager.PERMISSION_GRANTED

    /** Ongoing notification while a 6 h re-apply is due and Shizuku is down, so a reset fix doesn't go unnoticed. */
    fun shizukuAlert(c: Context, down: Boolean) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (!down) { nm.cancel(ALERT_ID); return }
        if (nm.activeNotifications.any { it.id == ALERT_ID }) return // already up: don't re-post it on every retry
        nm.createNotificationChannel(NotificationChannel("shizuku", "Shizuku stopped", NotificationManager.IMPORTANCE_LOW))
        val open = c.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            ?: Intent(c, MainActivity::class.java)
        nm.notify(ALERT_ID, Notification.Builder(c, "shizuku")
            .setSmallIcon(R.drawable.ic_fg)
            .setContentTitle("Shizuku stopped")
            .setContentText("Wake-ups still run, but the WhatsApp call fix and autostart can't be re-checked. Tap to start Shizuku.")
            .setContentIntent(PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .build())
    }

    private const val ALERT_ID = 1
}

class KeeperReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val prefs = Prefs(c)
        if (!prefs.keeperOn) { Keeper.schedule(c); return }
        // Re-arm first, so nothing below can break the chain; then wake Play services. Both are quick and synchronous.
        Keeper.schedule(c)
        try { Keeper.poke(c) } catch (e: Exception) { prefs.pokeError = "Wake-up failed: ${e.message}" }
        // The main alarm pushes the watchdog back on every run, so the watchdog firing means the main alarm didn't.
        if (i.action == Keeper.ACTION_WATCHDOG) prefs.lastWatchdog = System.currentTimeMillis()
        // The slow Shizuku re-apply runs as a job, never inside this receiver.
        if (Fix.isDue(c)) ReapplyJob.enqueue(c)
    }
}
