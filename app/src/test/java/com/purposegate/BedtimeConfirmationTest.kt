package com.purposegate

import android.app.usage.UsageEvents.Event
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BedtimeConfirmationTest {
    @Test fun overnightWindowUsesTheDateItEnds() {
        val end = ZonedDateTime.parse("2026-12-01T07:00:00+08:00[Asia/Shanghai]")
        val schedule = BedtimeSchedule(start = java.time.LocalTime.of(23, 0), end = end.toLocalTime())
        assertEquals(end.toLocalDate().minusDays(1), schedule.startDate(end.toLocalDate()))
        assertEquals(end.toLocalDate().minusDays(1), latestCompletedBedtime(end.minusSeconds(1), schedule.end))
        assertEquals(end.toLocalDate(), latestCompletedBedtime(end, schedule.end))
    }

    @Test fun currentNightCannotBeSettledBeforeSix() {
        val six = ZonedDateTime.parse("2026-12-01T06:00:00+08:00[Asia/Shanghai]")
        assertEquals(six.toLocalDate().minusDays(1), latestCompletedBedtime(six.minusNanos(1)))
        assertEquals(six.toLocalDate(), latestCompletedBedtime(six))
    }

    @Test fun idleWhenWindowContainsNoUsageEvents() {
        val start = 100L
        val end = 200L
        val offBefore = 90L to Event.SCREEN_NON_INTERACTIVE
        assertTrue(wasPhoneIdle(start, end, sequenceOf(offBefore, end to Event.SCREEN_INTERACTIVE)))
        assertTrue(wasPhoneIdle(start, end, emptySequence()))
        assertTrue(wasPhoneIdle(start, end, sequenceOf(101L to Event.SCREEN_NON_INTERACTIVE)))
        assertFalse(wasPhoneIdle(start, end, sequenceOf(offBefore, start to Event.SCREEN_INTERACTIVE)))
        assertFalse(wasPhoneIdle(start, end, sequenceOf(offBefore, 150L to Event.USER_INTERACTION)))
        assertTrue(wasPhoneIdle(start, end, sequenceOf(offBefore, 150L to Event.DEVICE_STARTUP)))
    }
}
