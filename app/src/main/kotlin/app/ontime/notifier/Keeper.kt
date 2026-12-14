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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * HyperOS freezes Play services (the push socket owner) on screen-off and only thaws it on events like a broadcast.
 * An explicit broadcast to a GMS receiver is such an event (verified: THAW reason bc_action), so the keeper sends one
 * on an exact alarm. Shizuku is only needed for the 6 h re-apply of settings.
 */
object Keeper {
    private fun intent(c: Context) =
        PendingIntent.getBroadcast(c, 0, Intent(c, KeeperReceiver::class.java).setAction("app.ontime.notifier.POKE"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun schedule(c: Context) {
        val prefs = Prefs(c)
        val am = c.getSystemService(AlarmManager::class.java)
        if (!prefs.keeperOn) { am.cancel(intent(c)); return }
        val at = SystemClock.elapsedRealtime() + prefs.intervalMin * 60_000L
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent(c))
        else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent(c))
    }

    /**
     * Wakes Play services in the main and the second space. SchedulerReceiver is exported without a permission
     * (checked in the GMS manifest, 14 Dec 2026), so no Shizuku is needed; Greeze thaws Play services on it
     * (reason bc_action). Reaching the second space (a clone profile) needs INTERACT_ACROSS_USERS, granted once.
     */
    fun poke(c: Context) {
        val i = Intent().setComponent(ComponentName(Fix.GMS, "${Fix.GMS}.gcm.nts.SchedulerReceiver"))
        c.sendBroadcast(i)
        if (coversOtherSpaces(c)) c.getSystemService(UserManager::class.java).userProfiles
            .filter { it != Process.myUserHandle() }.forEach { c.sendBroadcastAsUser(i, it) }
        Prefs(c).lastPoke = System.currentTimeMillis()
    }

    fun coversOtherSpaces(c: Context) =
        c.checkSelfPermission("android.permission.INTERACT_ACROSS_USERS") == PackageManager.PERMISSION_GRANTED

    /** Ongoing notification while a 6 h re-apply is due and Shizuku is down, so a reset fix doesn't go unnoticed. */
    fun shizukuAlert(c: Context, down: Boolean) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (!down) { nm.cancel(ALERT_ID); return }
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
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(40_000) {
                    if (Prefs(c).keeperOn) {
                        Keeper.poke(c)
                        Fix.applyIfStale(c)
                    }
                }
            } catch (_: Exception) {
                // Re-apply failed or was slow: the wake-up was already sent, the next alarm retries.
            } finally {
                Keeper.schedule(c)
                pending.finish()
            }
        }
    }
}
