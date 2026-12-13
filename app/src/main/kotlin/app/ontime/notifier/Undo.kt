package app.ontime.notifier

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Remembers the phone's original value of every setting OnTime changes, so it can be put back.
 * A value is recorded only the first time it is touched; later fixes never overwrite the original.
 */
object Undo {
    /** kind: "op" (app-op mode at [level] "uid"/"pkg"), "bucket" (standby bucket), "doze" ("1" = was user-whitelisted). */
    data class Entry(val kind: String, val user: Int, val pkg: String, val op: String, val level: String, val value: String) {
        val key get() = "$kind|$user|$pkg|$op|$level"
        fun line() = listOf(kind, user, pkg, op, level, value).joinToString("\t")
    }

    private val lock = Mutex()
    private val SAFE = Regex("""[A-Za-z0-9._()]+""")
    private fun file(c: Context) = File(c.filesDir, "original-state.tsv")

    fun load(c: Context): List<Entry> = file(c).takeIf { it.exists() }?.readLines()?.mapNotNull(::parseEntry).orEmpty()
    private fun save(c: Context, entries: List<Entry>) = file(c).writeText(entries.joinToString("\n") { it.line() })

    /** Records the current values of what is about to change, for every user x package. */
    suspend fun record(
        c: Context, users: List<Int>, pkgs: Collection<String>,
        ops: Collection<String> = emptyList(), uidOps: Collection<String> = emptyList(),
        bucket: Boolean = false, doze: Boolean = false,
    ) = lock.withLock {
        val known = load(c).associateBy { it.key }
        val todo = pkgs.filter { SAFE.matches(it) }.distinct()
        val script = buildString {
            for (u in users) for (p in todo) {
                for (op in (ops + uidOps).distinct()) {
                    if ("op|$u|$p|$op|pkg" in known && (op !in uidOps || "op|$u|$p|$op|uid" in known)) continue
                    appendLine("echo '@@op $u $p $op'; cmd appops get --user $u $p $op")
                }
                if (bucket && "bucket|$u|$p||" !in known) appendLine("echo '@@bucket $u $p'; am get-standby-bucket --user $u $p")
            }
            if (doze && todo.any { "doze|0|$it||" !in known }) appendLine("echo '@@doze'; cmd deviceidle whitelist")
        }
        if (script.isBlank()) return@withLock
        val found = parseRecord(Shell.run(script), uidOps.toSet(), todo)
        save(c, known.values + found.filter { it.key !in known })
    }

    /** Puts back every recorded value matching [which], then forgets it (a later fix records afresh). Returns how many. */
    suspend fun restore(c: Context, which: (Entry) -> Boolean = { true }): Int = lock.withLock {
        val (todo, keep) = load(c).partition(which)
        val script = todo.mapNotNull { e ->
            if (!SAFE.matches(e.pkg) || !SAFE.matches(e.op.ifEmpty { "x" }) || !SAFE.matches(e.value)) return@mapNotNull null
            when (e.kind) {
                "op" -> "cmd appops set --user ${e.user} ${if (e.level == "uid") "--uid " else ""}${e.pkg} ${e.op} ${e.value}"
                // 5 = exempted: set by the system, it can't (and needn't) be set back.
                "bucket" -> if (e.value == "5") null else "am set-standby-bucket --user ${e.user} ${e.pkg} ${bucketName(e.value)}"
                "doze" -> "cmd deviceidle whitelist ${if (e.value == "1") "+" else "-"}${e.pkg}"
                else -> null
            }
        }
        if (script.isNotEmpty()) Shell.run(script.joinToString("\n"))
        save(c, keep)
        todo.size
    }
}

fun bucketName(v: String) = when (v) {
    "10" -> "active"; "20" -> "working_set"; "30" -> "frequent"; "40" -> "rare"; "45" -> "restricted"; else -> v
}

fun parseEntry(line: String): Undo.Entry? {
    val f = line.split('\t')
    if (f.size != 6) return null
    return Undo.Entry(f[0], f[1].toIntOrNull() ?: return null, f[2], f[3], f[4], f[5])
}

/**
 * Output of the record script -> entries.
 * `cmd appops get --user U PKG OP` prints "Uid mode: OP: mode" for the uid level, "OP: mode" for the package level,
 * or "No operations." when both are default. MIUI ops print as MIUIOP(10008).
 */
fun parseRecord(out: String, uidOps: Set<String>, pkgs: List<String>): List<Undo.Entry> {
    val res = mutableListOf<Undo.Entry>()
    val blocks = out.split("@@").drop(1)
    for (b in blocks) {
        val lines = b.lines()
        val head = lines.first().trim().split(' ')
        val body = lines.drop(1).map { it.trim() }
        when (head[0]) {
            "op" -> {
                val (u, p, op) = Triple(head[1].toInt(), head[2], head[3])
                val name = if (op.all(Char::isDigit)) "MIUIOP($op)" else op
                fun mode(prefix: String) = body.firstOrNull { it.startsWith(prefix) }
                    ?.removePrefix(prefix)?.substringBefore(';')?.trim() ?: "default"
                res += Undo.Entry("op", u, p, op, "pkg", mode("$name:"))
                if (op in uidOps) res += Undo.Entry("op", u, p, op, "uid", mode("Uid mode: $name:"))
            }
            "bucket" -> body.firstOrNull { it.isNotEmpty() }?.takeIf { it.all(Char::isDigit) }
                ?.let { res += Undo.Entry("bucket", head[1].toInt(), head[2], "", "", it) }
            "doze" -> {
                val user = body.filter { it.startsWith("user,") }.map { it.split(',')[1] }.toSet()
                pkgs.forEach { res += Undo.Entry("doze", 0, it, "", "", if (it in user) "1" else "0") }
            }
        }
    }
    return res
}
