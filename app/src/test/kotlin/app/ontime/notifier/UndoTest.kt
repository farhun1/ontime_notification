package app.ontime.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Record-script output in the exact format the phone prints.
class UndoTest {
    private val out = """
        @@op 999 com.whatsapp USE_FULL_SCREEN_INTENT
        Uid mode: USE_FULL_SCREEN_INTENT: ignore
        USE_FULL_SCREEN_INTENT: default; rejectTime=+12h32m10s348ms ago
        @@op 999 com.whatsapp 10021
        MIUIOP(10021): ignore
        @@op 0 com.dominos.bd RUN_IN_BACKGROUND
        No operations.
        Default mode: allow
        @@bucket 0 com.dominos.bd
        40
        @@doze
        system-excidle,com.google.android.gms,10126
        user,com.whatsapp,10327
    """.trimIndent()

    private val e = parseRecord(out, setOf("USE_FULL_SCREEN_INTENT", "10021"), listOf("com.whatsapp", "com.dominos.bd", "com.google.android.gms"))
        .associate { it.key to it.value }

    @Test fun uidAndPackageLevels() {
        assertEquals("ignore", e["op|999|com.whatsapp|USE_FULL_SCREEN_INTENT|uid"])
        assertEquals("default", e["op|999|com.whatsapp|USE_FULL_SCREEN_INTENT|pkg"])
    }

    @Test fun miuiOpWithoutUidLineIsDefaultAtUidLevel() {
        assertEquals("ignore", e["op|999|com.whatsapp|10021|pkg"])
        assertEquals("default", e["op|999|com.whatsapp|10021|uid"])
    }

    @Test fun noOperationsMeansDefault() {
        assertEquals("default", e["op|0|com.dominos.bd|RUN_IN_BACKGROUND|pkg"])
        assertNull(e["op|0|com.dominos.bd|RUN_IN_BACKGROUND|uid"])
    }

    @Test fun bucketAndDoze() {
        assertEquals("40", e["bucket|0|com.dominos.bd||"])
        assertEquals("1", e["doze|0|com.whatsapp||"])
        assertEquals("0", e["doze|0|com.dominos.bd||"])
        // System whitelist entries aren't ours to remove, so they count as "not user-whitelisted".
        assertEquals("0", e["doze|0|com.google.android.gms||"])
    }

    @Test fun entryRoundTrip() {
        val x = Undo.Entry("op", 999, "com.whatsapp", "10021", "uid", "default")
        assertEquals(x, parseEntry(x.line()))
        assertEquals("rare", bucketName("40"))
    }
}
