package uk.co.developmentanddinosaurs.paleoplay.worker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class SyncTimesTest {
    private fun at(time: String) = LocalDateTime.parse("2026-12-26T$time")

    @Test
    fun `aims for the next slot`() {
        fun minutes(time: String) = SyncTimes.untilNext(at(time)).toMinutes()
        assertEquals(30, minutes("00:30"))
        assertEquals(180, minutes("01:00"))
        assertEquals(1, minutes("09:59"))
        assertEquals(150, minutes("22:30")) // 01:00 tomorrow
    }

    @Test
    fun `does the daily work once, at the first chance after 1am`() {
        val now = at("10:55")
        val yesterday = SyncTimes.Daily(now.toLocalDate().minusDays(1), 1, true)
        assertTrue(SyncTimes.dailyDue(now, SyncTimes.Daily(null, 0, false)))
        assertTrue(SyncTimes.dailyDue(now, yesterday))
        assertFalse(SyncTimes.dailyDue(at("00:30"), yesterday))
        assertFalse(SyncTimes.dailyDue(now, SyncTimes.Daily(now.toLocalDate(), 1, true)))
    }

    @Test
    fun `tries failed daily work again, but not all day`() {
        val now = at("10:55")
        assertTrue(SyncTimes.dailyDue(now, SyncTimes.Daily(now.toLocalDate(), 3, false)))
        assertFalse(SyncTimes.dailyDue(now, SyncTimes.Daily(now.toLocalDate(), 4, false)))
    }

    @Test
    fun `catches up unless it has just synced`() {
        val hour = 3_600_000L
        assertTrue(SyncTimes.shouldCatchUp(100 * hour, 0))
        assertTrue(SyncTimes.shouldCatchUp(100 * hour, 99 * hour))
        assertFalse(SyncTimes.shouldCatchUp(100 * hour, 100 * hour - 60_000))
        assertTrue(SyncTimes.shouldCatchUp(100 * hour, 200 * hour)) // the clock was wrong
    }
}
