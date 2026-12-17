package app.ontime.notifier

import org.junit.Assert.assertEquals
import org.junit.Test

class PrefsTest {
    @Test fun oldMinuteSettingsSnapToASliderStop() {
        assertEquals(60, Prefs.nearestStep(60))
        assertEquals(180, Prefs.nearestStep(4 * 60)) // 240: 180 and 300 tie, the first (shorter) wins
        assertEquals(600, Prefs.nearestStep(7 * 60 + 60 * 2)) // 540 -> 600
        assertEquals(900, Prefs.nearestStep(15 * 60))
        assertEquals(30, Prefs.nearestStep(0))
        assertEquals(900, Prefs.nearestStep(10_000))
    }

    @Test fun everyStepIsItsOwnNearest() {
        Prefs.STEPS.forEach { assertEquals(it, Prefs.nearestStep(it)) }
    }

    @Test fun labels() {
        assertEquals("30 s", Prefs.label(30))
        assertEquals("1 min", Prefs.label(60))
        assertEquals("15 min", Prefs.label(900))
    }

    @Test fun durationsUnderTwoMinutesShowSeconds() {
        assertEquals("0 s", dur(0))
        assertEquals("45 s", dur(45))
        assertEquals("119 s", dur(119))
        assertEquals("2 min", dur(120))
        assertEquals("33 min", dur(33 * 60 + 59))
    }
}
