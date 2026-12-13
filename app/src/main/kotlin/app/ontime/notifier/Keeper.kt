package app.ontime.notifier

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * HyperOS freezes Play services (the push socket owner) on screen-off and only thaws it on events like a broadcast.
 * An explicit broadcast to a GMS receiver from the shell user is such an event (verified: THAW reason bc_action).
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

    suspend fun poke(c: Context) {
        Shell.run(Fix.users().joinToString("; ") { "am broadcast --user $it -n ${Fix.SCHEDULER}" })
        Prefs(c).lastPoke = System.currentTimeMillis()
    }
}

class KeeperReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // No Shell.state() pre-check: a cold-started process gets the Shizuku binder a moment later,
                // and Shell.run already waits for it.
                withTimeout(40_000) {
                    if (Prefs(c).keeperOn) {
                        Keeper.poke(c)
                        Fix.applyIfStale(c)
                    }
                }
            } catch (_: Exception) {
                // Shizuku gone or slow: skip this tick, the next alarm retries.
            } finally {
                Keeper.schedule(c)
                pending.finish()
            }
        }
    }
}
