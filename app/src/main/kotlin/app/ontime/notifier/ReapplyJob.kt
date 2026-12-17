package app.ontime.notifier

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Runs the 6 h re-apply (Shizuku shell commands, can take a while) outside the alarm receiver: a receiver has about
 * 10 s, and the system holds a wake lock for a job, so the alarm path stays short and lock-free.
 */
class ReapplyJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(BUDGET_MS) { Fix.reapply(applicationContext) }
            } catch (e: Exception) {
                // Prefs.retryAfter (set at the start of reapply) already schedules the retry.
                Prefs(applicationContext).applyError = "Re-apply failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    /** Stopped by the system: cancel (Shell kills the shell process); the keeper re-enqueues once retryAfter passes. */
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }

    companion object {
        private const val ID = 6
        private const val BUDGET_MS = 2 * 60_000L

        fun enqueue(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(ID) != null) return // already queued or running
            val cn = ComponentName(c, ReapplyJob::class.java)
            if (Build.VERSION.SDK_INT >= 31 &&
                js.schedule(JobInfo.Builder(ID, cn).setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS) return
            // API 30, or out of expedited quota: a plain job, which may wait for a maintenance window in Doze.
            js.schedule(JobInfo.Builder(ID, cn).setMinimumLatency(1).build())
        }
    }
}
