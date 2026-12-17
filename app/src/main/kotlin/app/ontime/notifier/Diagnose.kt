package app.ontime.notifier

import java.time.Duration
import java.time.LocalDateTime

/** Seconds as "45 s" below 2 min, else whole minutes: with the keeper working most freezes are under a minute. */
fun dur(sec: Long) = if (sec < 120) "$sec s" else "${sec / 60} min"

data class FreezeStats(val freezes: Int, val frozenSec: Long, val longestSec: Long)
data class Gcm(val connected: Boolean, val connects: Int?, val heartbeatSec: Int?)

private val EVENT = Regex("""^(\d{4}-\d\d-\d\dT[\d:.]+) - (FZ|THAW) uid = (\d+) """)

/**
 * Greeze history -> how long [uid] spent frozen inside [from, to].
 * A freeze with no later THAW is still open and runs to [to].
 */
fun parseFreezes(history: String, uid: Int, from: LocalDateTime, to: LocalDateTime): FreezeStats {
    var freezes = 0
    var total = 0L
    var longest = 0L
    var open: LocalDateTime? = null
    fun close(start: LocalDateTime, end: LocalDateTime) {
        val s = maxOf(start, from)
        val e = minOf(end, to)
        val sec = Duration.between(s, e).seconds
        if (sec > 0) { total += sec; longest = maxOf(longest, sec) }
    }
    for (line in history.lineSequence()) {
        val m = EVENT.find(line) ?: continue
        if (m.groupValues[3].toLong() != uid.toLong()) continue
        val t = LocalDateTime.parse(m.groupValues[1])
        if (m.groupValues[2] == "FZ") {
            if (open == null) { open = t; if (t >= from && t <= to) freezes++ }
        } else {
            open?.let { close(it, t) }
            open = null
        }
    }
    open?.let { close(it, to) }
    return FreezeStats(freezes, total, longest)
}

fun parseGcm(dump: String) = Gcm(
    connected = Regex("""connected=\S+""").containsMatchIn(dump),
    connects = Regex("""connects=(\d+)""").find(dump)?.groupValues?.get(1)?.toInt(),
    heartbeatSec = Regex("""initial: (\d+)s""").find(dump)?.groupValues?.get(1)?.toInt(),
)

/** `query-receivers --brief` prints `pkg/Receiver` lines; returns the package names. */
fun parseReceiverPackages(out: String): Set<String> =
    Regex("""^\s+([A-Za-z0-9._]+)/\S+""", RegexOption.MULTILINE).findAll(out).map { it.groupValues[1] }.toSet() - "android"

/** `pm list packages -U <pkg>` -> uids ("uid:10126,99910126"). */
fun parseUids(out: String, pkg: String): List<Int> =
    Regex("""package:${Regex.escape(pkg)}\s+uid:([\d,]+)""").find(out)?.groupValues?.get(1)?.split(',')?.map { it.toInt() } ?: emptyList()

/** `cmd deviceidle whitelist` -> package names ("user,com.whatsapp,10327" / "system,..."). */
fun parseWhitelist(out: String): Set<String> =
    Regex("""^[\w-]+,([A-Za-z0-9._]+),\d+""", RegexOption.MULTILINE).findAll(out).map { it.groupValues[1] }.toSet()

fun parseUsers(out: String): List<Int> =
    Regex("""UserInfo\{(\d+):""").findAll(out).map { it.groupValues[1].toInt() }.toList()

data class UserHealth(val user: Int, val all: FreezeStats, val before: FreezeStats?, val withKeeper: FreezeStats?)
data class Health(val users: List<UserHealth>, val gcm: Gcm, val blockedBroadcasts: Int, val at: LocalDateTime)

suspend fun collectHealth(keeperSince: LocalDateTime?): Health {
    val now = LocalDateTime.now()
    val users = parseUsers(Shell.run("pm list users"))
    val uids = parseUids(Shell.run("pm list packages -U ${Fix.GMS}"), Fix.GMS)
    val pattern = uids.joinToString("|")
    val history = Shell.run("dumpsys greezer | grep -E 'uid = ($pattern) '")
    val start = LocalDateTime.of(2000, 1, 1, 0, 0)
    val perUser = uids.map { uid ->
        UserHealth(
            user = uid / 100000,
            all = parseFreezes(history, uid, start, now),
            before = keeperSince?.let { parseFreezes(history, uid, start, it) },
            withKeeper = keeperSince?.let { parseFreezes(history, uid, it, now) },
        )
    }.filter { it.user in users }
    val gcm = parseGcm(Shell.run("dumpsys activity service ${Fix.GMS}/.gcm.GcmService"))
    val blocked = Shell.run("logcat -d -b system | grep -cE 'not permitted to +auto start'").trim().toIntOrNull() ?: 0
    return Health(perUser, gcm, blocked, now)
}
