package app.ontime.notifier

import android.content.Context

object Fix {
    const val GMS = "com.google.android.gms"
    const val XMSF = "com.xiaomi.xmsf"
    const val SCHEDULER = "$GMS/.gcm.nts.SchedulerReceiver"
    private val SAFE = Regex("""[A-Za-z0-9._]+""")

    /** Pre-selected for the full fix: push plumbing plus common message/call apps. Others are opt-in. */
    val DEFAULT_FULL = setOf(
        GMS, XMSF, "com.whatsapp", "com.whatsapp.w4b", "org.thoughtcrime.securesms", "com.microsoft.teams",
        "com.facebook.orca", "org.telegram.messenger", "com.google.android.gm", "com.Slack", "com.viber.voip",
        "com.imo.android.imoim", "com.skype.raider", "com.tencent.mm", "ch.protonmail.android",
    )

    suspend fun users(): List<Int> = parseUsers(Shell.run("pm list users"))

    /** Every package with an FCM receiver in any user, plus the ones push depends on. */
    suspend fun fcmPackages(): List<String> {
        val found = users().flatMap {
            parseReceiverPackages(Shell.run("cmd package query-receivers --user $it --brief -a com.google.android.c2dm.intent.RECEIVE"))
        }
        return (found + GMS + XMSF).filter { SAFE.matches(it) }.distinct().sorted()
    }

    private fun words(pkgs: Collection<String>) = pkgs.filter { SAFE.matches(it) }.distinct().joinToString(" ")

    /**
     * Autostart for [all] push apps: without it HyperOS cancels the push broadcast ("not permitted to auto start").
     * It costs nothing until a push arrives, so it is safe for every app.
     * Doze/background/standby only for [full]: those let an app run while idle, which costs battery.
     */
    val FULL_OPS = listOf("RUN_ANY_IN_BACKGROUND", "RUN_IN_BACKGROUND")

    suspend fun apply(c: Context, all: Collection<String>, full: Collection<String>) {
        val self = c.packageName
        val userList = users()
        // Remember the originals first (OnTime's own settings are not recorded: Undo turns the keeper off instead).
        Undo.record(c, userList, (all + full).filter { it != self }, ops = listOf("10008"))
        Undo.record(c, userList, full.filter { it != self }, ops = FULL_OPS, bucket = true, doze = true)
        val users = userList.joinToString(" ")
        val d = '$'
        Shell.run(
            """
            for u in $users; do
              for p in ${words(all + full + self)}; do cmd appops set --user ${d}u ${d}p 10008 allow; done
              for p in ${words(full + self)}; do
                cmd appops set --user ${d}u ${d}p RUN_ANY_IN_BACKGROUND allow
                cmd appops set --user ${d}u ${d}p RUN_IN_BACKGROUND allow
                am set-standby-bucket --user ${d}u ${d}p active
              done
            done
            for p in ${words(full + self)}; do cmd deviceidle whitelist +${d}p; done
            cmd appops set --user 0 $self SCHEDULE_EXACT_ALARM allow
            pm grant $self android.permission.INTERACT_ACROSS_USERS
            """.trimIndent()
        )
    }

    suspend fun dozeExempt(): Set<String> = parseWhitelist(Shell.run("cmd deviceidle whitelist"))

    /**
     * Undo the battery-costly part for one app: background, standby bucket and doze go back to the recorded
     * originals; autostart stays allowed. Without a record (fixed by an older OnTime) it just leaves doze.
     */
    suspend fun removeFull(c: Context, pkg: String) {
        if (!SAFE.matches(pkg)) return
        val n = Undo.restore(c) { it.pkg == pkg && (it.kind != "op" || it.op in FULL_OPS) }
        if (n == 0) Shell.run("cmd deviceidle whitelist -$pkg")
    }

    /** Packages whose autostart is not allowed in at least one user. */
    suspend fun autostartBlocked(pkgs: Collection<String>): Set<String> {
        val d = '$'
        val out = Shell.run(
            "for u in ${users().joinToString(" ")}; do for p in ${words(pkgs)}; do " +
                "echo \"${d}p ${d}(cmd appops get --user ${d}u ${d}p 10008)\"; done; done"
        )
        return out.lineSequence().filter { it.contains("MIUIOP(10008)") && !it.contains("allow") }
            .map { it.substringBefore(' ') }.toSet()
    }

    /** HyperOS resets autostart over time, so the keeper re-applies everything every 6 h. */
    suspend fun applyIfStale(c: Context) {
        val prefs = Prefs(c)
        if (System.currentTimeMillis() - prefs.lastFix < 6 * 3_600_000L) return
        // Shizuku down: not counted as done (retried next tick) and the user is told; the wake-ups don't need it.
        if (!shizukuUp()) { Keeper.shizukuAlert(c, down = true); return }
        Keeper.shizukuAlert(c, down = false)
        prefs.lastFix = System.currentTimeMillis() // set first: a failed run must not retry on every tick
        val all = fcmPackages()
        apply(c, all, all.filter { it in prefs.full })
        if (prefs.whatsAppFix) WhatsApp.fix(c)
    }

    /** Shell.run waits for the binder a cold-started process gets a moment late, then throws if Shizuku is down. */
    private suspend fun shizukuUp() = try { Shell.run("true"); true } catch (_: IllegalStateException) { false }

    /** Puts every recorded setting back and stops everything that would re-apply a fix. */
    suspend fun undoAll(c: Context): Int {
        val prefs = Prefs(c)
        prefs.keeperOn = false
        prefs.whatsAppFix = false
        prefs.lastFix = 0
        Keeper.schedule(c) // cancels the alarm now that keeperOn is false
        return Undo.restore(c)
    }
}
