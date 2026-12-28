package ua.cainnovo.ostrivets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    @Test fun countdown() {
        assertEquals("4:32", Format.countdown(272_000))
        assertEquals("0:01", Format.countdown(1))
        assertEquals("1:04:05", Format.countdown(3_845_000))
        assertEquals("0:00", Format.countdown(-5))
    }

    @Test fun findClock() {
        assertEquals("04:32", Format.findClock("Залишилося 04:32"))
        assertEquals("1:04:32", Format.findClock("1:04:32"))
        assertNull(Format.findClock("Таймер"))
        assertNull(Format.findClock(null))
    }

    @Test fun exactClock() {
        assertEquals("4:59", Format.exactClock(" 4:59 "))
        assertEquals("1:04:32", Format.exactClock("1:04:32"))
        assertNull(Format.exactClock("Закінчиться о 07:20"))
        assertNull(Format.exactClock(null))
    }

    @Test fun duration() {
        assertEquals("38 хв", Format.duration(38 * 60_000L))
        assertEquals("1 год 38 хв", Format.duration(98 * 60_000L))
        assertEquals("2 год", Format.duration(120 * 60_000L))
    }
}
