package app.ontime.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

// Lines are copied from a real `dumpsys greezer` / GcmService / query-receivers dump of the target phone.
class DiagnoseTest {
    private val history = """
        2026-12-13T08:53:29.807473 - FZ uid = 10126 pid = [ 22785 6594 3163 ]  reason : screen_off caller : 1 resCtrl:SENSOR|NET_SOCKET
        2026-12-13T08:54:05.683233 - THAW uid = 10126 pid = [ 3163 6594 22785 ]  reason : bluetooth caller : 1000
        2026-12-13T08:54:12.648988 - FZ uid = 10126 pid = [ 22785 6594 3163 ]  reason : from system caller : 1 resCtrl:SENSOR
        2026-12-13T08:54:12.700000 - FZ uid = 10126 pid = [ 22785 6594 3163 ]  reason : duplicate while frozen caller : 1
        2026-12-13T08:55:25.898748 - THAW uid = 10126 pid = [ 3163 6594 22785 ]  reason : high_freq_binder caller : 1000
        2026-12-13T08:53:29.818806 - FZ uid = 99910126 pid = [ 8212 5304 ]  reason : screen_off caller : 1
        2026-12-13T09:00:00.000000 - FZ uid = 10126 pid = [ 3163 ]  reason : screen_off caller : 1
    """.trimIndent()

    private val t0 = LocalDateTime.of(2000, 1, 1, 0, 0)

    @Test fun sumsClosedWindowsAndOpenOneToNow() {
        val s = parseFreezes(history, 10126, t0, LocalDateTime.parse("2026-12-13T09:10:00"))
        // 35s + 73s (sub-second floored) + open window 09:00 -> 09:10 (600s)
        assertEquals(3, s.freezes)
        assertEquals(35L + 73L + 600L, s.frozenSec)
        assertEquals(600L, s.longestSec)
    }

    @Test fun otherUidIsIgnored() {
        val s = parseFreezes(history, 99910126, t0, LocalDateTime.parse("2026-12-13T08:54:29"))
        assertEquals(1, s.freezes)
        assertEquals(59L, s.frozenSec)
    }

    @Test fun clipsToWindow() {
        val s = parseFreezes(history, 10126, LocalDateTime.parse("2026-12-13T08:54:00"), LocalDateTime.parse("2026-12-13T08:54:30"))
        // first freeze clipped to 08:54:00-08:54:05.68 (5s), second 08:54:12.65-08:54:30 (17s)
        assertEquals(22L, s.frozenSec)
    }

    @Test fun gcm() {
        val g = parseGcm("connected=mtalk.google.com/192.178.158.188,port=5228\nstreamId=30/15,connects=149,failedLogins=0\nHeartbeat: alarm(16:04 initial: 1020s)")
        assertTrue(g.connected)
        assertEquals(149, g.connects)
        assertEquals(1020, g.heartbeatSec)
    }

    @Test fun receivers() {
        val out = """
            3 receivers found:
              Receiver #0:
                priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
                android/com.android.server.MasterClearReceiver
                com.whatsapp/com.google.firebase.iid.FirebaseInstanceIdReceiver
        """.trimIndent().lines().joinToString("\n") { "    $it" }
        assertEquals(setOf("com.whatsapp"), parseReceiverPackages(out))
    }

    @Test fun whitelist() {
        assertEquals(setOf("com.google.android.gms", "com.whatsapp"),
            parseWhitelist("system-excidle,com.google.android.gms,10126\nuser,com.whatsapp,10327\n"))
    }

    @Test fun uidsAndUsers() {
        assertEquals(listOf(10126, 99910126), parseUids("package:com.google.android.gms.location.history uid:10145\npackage:com.google.android.gms uid:10126,99910126", "com.google.android.gms"))
        assertEquals(listOf(0, 999), parseUsers("Users:\n\tUserInfo{0:Owner:4c13} running\n\tUserInfo{999:XSpace:801010} running"))
    }
}
