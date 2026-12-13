package app.ontime.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Samples are real output from the target phone (user 999 WhatsApp).
class WhatsAppTest {
    private val appops = """
        Uid mode: COARSE_LOCATION: foreground
        USE_FULL_SCREEN_INTENT: ignore
        POST_NOTIFICATION: allow
        USE_FULL_SCREEN_INTENT: default; rejectTime=+12h23m12s237ms ago
        MIUIOP(10020): allow; time=+12h22m8s304ms ago
        MIUIOP(10021): ignore
        MIUIOP(10008): allow; time=+1d9h22m12s447ms ago
    """.trimIndent()

    @Test fun uidLevelIgnoreBlocksEvenIfPackageIsDefault() = assertFalse(opAllowed(appops, "USE_FULL_SCREEN_INTENT"))
    @Test fun miuiOps() {
        assertFalse(opAllowed(appops, "10021"))
        assertTrue(opAllowed(appops, "10020"))
        assertTrue(opAllowed(appops, "10008"))
    }
    @Test fun missingOpIsNotAllowed() = assertFalse(opAllowed(appops, "SYSTEM_ALERT_WINDOW"))
    @Test fun rejectTime() = assertEquals("12h23m ago", lastRejected(appops, "USE_FULL_SCREEN_INTENT"))

    @Test fun channelsPerUser() {
        val dump = """
              AppSettings: com.whatsapp (10327) importance=DEFAULT userSet=true
                NotificationChannel{mId='voip_notification_24', mName=Call notifications, mImportance=4, mSound=null, mVibrationEnabled=false, mDeleted=false}
              AppSettings: com.whatsapp (99910327) importance=DEFAULT userSet=true
                NotificationChannel{mId='voip_notification_14', mName=Call notifications, mSound=content://media/internal/audio/media/109?title=AmazonAnimals_preview&canonical=1, mVibrationEnabled=true, mUserLockedFields=30, mDeleted=true}
                NotificationChannel{mId='voip_notification_37', mName=Call notifications, mSound=null, mVibrationEnabled=false, mDeleted=false}
              AppSettings: org.thoughtcrime.securesms (10200) importance=DEFAULT
                NotificationChannel{mId='voip_notification_1', mSound=null, mDeleted=false}
        """.trimIndent()
        val clone = parseCallChannels(dump, "com.whatsapp", 999)
        assertEquals(2, clone.size)
        assertEquals(1, clone.count { it.second })
        val active = clone.first { !it.second }.first
        assertEquals("voip_notification_37", active.id)
        assertFalse(active.sound)
        assertTrue(clone.first { it.second }.first.sound)
        assertEquals(listOf("voip_notification_24"), parseCallChannels(dump, "com.whatsapp", 0).map { it.first.id })
    }
}
