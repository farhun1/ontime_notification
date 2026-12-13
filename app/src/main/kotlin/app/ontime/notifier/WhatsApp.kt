package app.ontime.notifier

import android.content.Context

/**
 * Why WhatsApp calls don't ring on HyperOS (verified on the phone):
 * - WhatsApp rings through its own full-screen call screen. HyperOS blocks that screen:
 *   USE_FULL_SCREEN_INTENT is "ignore" at the uid level and MIUI op 10021 (pop-up from background) is "ignore".
 * - WhatsApp keeps its "Call notifications" channel silent and recreates it (voip_notification_N) whenever
 *   the user edits it, so sound/vibration set in Android settings are lost. That channel isn't the fix.
 */
object WhatsApp {
    val PKGS = listOf("com.whatsapp", "com.whatsapp.w4b")

    /** op name for `cmd appops` -> label and plain explanation. MIUI ops are numeric. */
    val OPS = linkedMapOf(
        "USE_FULL_SCREEN_INTENT" to ("Full-screen call screen" to
            "Lets the incoming-call screen take over a locked or sleeping phone. Without it a call is only a small, silent banner."),
        "10021" to ("Pop-up while in background" to
            "Xiaomi's \"Display pop-up windows while running in background\". WhatsApp needs it to open the call screen when you aren't using it."),
        "10020" to ("Show on lock screen" to "Lets the call screen appear on top of the lock screen."),
        "10008" to ("Autostart" to "Lets an incoming call or message start WhatsApp after HyperOS has stopped it."),
    )

    data class CallChannel(val id: String, val sound: Boolean, val vibrate: Boolean)

    data class Status(
        val pkg: String,
        val user: Int,
        val ops: Map<String, Boolean>,
        val lastBlocked: String?,
        val channel: CallChannel?,
        val resets: Int,
    ) {
        val ok get() = ops.values.all { it }
    }

    suspend fun installed(): List<Pair<String, Int>> = Fix.users().flatMap { u ->
        val out = Shell.run("pm list packages --user $u")
        PKGS.filter { "package:$it\n" in out + "\n" }.map { it to u }
    }

    suspend fun status(): List<Status> {
        val channels = Shell.run("dumpsys notification --noredact | grep -E 'AppSettings: |mId=.voip_notification'")
        return installed().map { (pkg, u) ->
            val ops = Shell.run("cmd appops get --user $u $pkg")
            val ch = parseCallChannels(channels, pkg, u)
            Status(
                pkg, u,
                ops = OPS.keys.associateWith { opAllowed(ops, it) },
                lastBlocked = lastRejected(ops, "USE_FULL_SCREEN_INTENT"),
                channel = ch.firstOrNull { !it.second }?.first,
                resets = ch.count { it.second },
            )
        }
    }

    /**
     * Sets every op at both uid and package level: on this phone the uid-level "ignore" is what blocks the call screen.
     * Originals are recorded first so [undo] can put them back. Doze/bucket are left to the Push tab's full fix.
     */
    suspend fun fix(c: Context) {
        val inst = installed()
        if (inst.isEmpty()) return
        Undo.record(c, inst.map { it.second }.distinct(), inst.map { it.first }.distinct(), ops = OPS.keys, uidOps = OPS.keys)
        val cmds = inst.flatMap { (pkg, u) ->
            OPS.keys.flatMap { op ->
                listOf("cmd appops set --user $u --uid $pkg $op allow", "cmd appops set --user $u $pkg $op allow")
            }
        }
        Shell.run(cmds.joinToString("\n"))
    }

    /** Restores the four call-screen settings of every WhatsApp to what they were before [fix]. */
    suspend fun undo(c: Context): Int {
        Prefs(c).whatsAppFix = false
        return Undo.restore(c) { it.kind == "op" && it.pkg in PKGS && it.op in OPS.keys }
    }

    fun hasUndo(c: Context) = Undo.load(c).any { it.kind == "op" && it.pkg in PKGS && it.op in OPS.keys }
}

private val MODE_BLOCKED = setOf("ignore", "deny", "errored")

/** `cmd appops get` can list an op twice (uid mode, then package mode); any blocking line blocks it. */
fun opAllowed(appops: String, op: String): Boolean {
    val name = if (op.all(Char::isDigit)) "MIUIOP($op)" else op
    val modes = appops.lineSequence().map { it.trim().removePrefix("Uid mode: ") }
        .filter { it.startsWith("$name:") }
        .map { it.substringAfter(':').trim().substringBefore(';').trim() }.toList()
    return modes.isNotEmpty() && modes.none { it in MODE_BLOCKED }
}

/** "rejectTime=+12h23m12s237ms ago" -> "12h23m ago" (most recent rejection of [op]). */
fun lastRejected(appops: String, op: String): String? =
    appops.lineSequence().filter { it.trim().removePrefix("Uid mode: ").startsWith("$op:") }
        .mapNotNull { Regex("""rejectTime=\+(\S+?)(\d+s)?\d+ms ago""").find(it)?.groupValues?.get(1) }
        .minByOrNull { it.length }?.let { if (it.isEmpty()) "just now" else "$it ago" }

/**
 * Filtered `dumpsys notification` (AppSettings + voip channel lines) -> call channels of [pkg] in [user],
 * paired with "deleted". A channel line belongs to the last AppSettings line above it.
 */
fun parseCallChannels(dump: String, pkg: String, user: Int): List<Pair<WhatsApp.CallChannel, Boolean>> {
    var mine = false
    val out = mutableListOf<Pair<WhatsApp.CallChannel, Boolean>>()
    for (line in dump.lineSequence()) {
        val app = Regex("""AppSettings: (\S+) \((\d+)\)""").find(line)
        if (app != null) {
            mine = app.groupValues[1] == pkg && app.groupValues[2].toInt() / 100000 == user
            continue
        }
        if (!mine || "NotificationChannel{" !in line) continue
        val id = Regex("""mId='([^']+)'""").find(line)?.groupValues?.get(1) ?: continue
        fun field(k: String) = Regex("""$k=([^,}]*)""").find(line)?.groupValues?.get(1)
        out += WhatsApp.CallChannel(id, sound = field("mSound").let { it != null && it != "null" },
            vibrate = field("mVibrationEnabled") == "true") to (field("mDeleted") == "true")
    }
    return out
}
