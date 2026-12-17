package app.ontime.notifier

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku

enum class ShizukuState { NotRunning, NoPermission, Ready }

object Shell {
    fun state() = when {
        !Shizuku.pingBinder() -> ShizukuState.NotRunning
        Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> ShizukuState.NoPermission
        else -> ShizukuState.Ready
    }

    /**
     * Runs [cmd] with `sh -c` as the shell user via Shizuku's newProcess.
     * Not a Shizuku UserService: on Android 17 Shizuku 13.6 crashes while starting one (LoadedApk NPE).
     * Throws if Shizuku isn't usable.
     */
    suspend fun run(cmd: String): String = withContext(Dispatchers.IO) {
        // A fresh process (boot / alarm) gets the Shizuku binder from the provider a moment after start.
        repeat(25) { if (state() == ShizukuState.NotRunning) delay(200) }
        check(state() == ShizukuState.Ready) { "Shizuku not ready: ${state()}" }
        val p = IShizukuService.Stub.asInterface(Shizuku.getBinder())
            .newProcess(arrayOf("sh", "-c", "{\n$cmd\n} 2>&1"), null, null)
        // readText() blocks and ignores coroutine cancellation, so read in a child and kill the process when the
        // caller is cancelled (job stopped, timeout): that closes the pipe and the read returns.
        val out = async { ParcelFileDescriptor.AutoCloseInputStream(p.inputStream).bufferedReader().use { it.readText() } }
        try {
            out.await().also { p.waitFor() }
        } finally {
            p.destroy()
        }
    }
}
