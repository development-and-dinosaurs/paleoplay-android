package uk.co.developmentanddinosaurs.paleoplay.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageCollectorTest {
    @Test
    fun `aggregates multiple sessions within window`() {
        val events = listOf(
            UsageEventSample("com.game.a", 1_000L, ForegroundEventType.RESUMED),
            UsageEventSample("com.game.a", 61_000L, ForegroundEventType.PAUSED),
            UsageEventSample("com.game.a", 100_000L, ForegroundEventType.RESUMED),
            UsageEventSample("com.game.a", 130_000L, ForegroundEventType.PAUSED),
        )
        val totals = UsageCollector.computeForegroundDurations(events, 0L, 200_000L)
        assertEquals(90_000L, totals["com.game.a"])
    }

    @Test
    fun `handles sessions spanning window start and end`() {
        val events = listOf(
            // Already open before window start (0) and paused at 30s.
            UsageEventSample("com.game.early", 30_000L, ForegroundEventType.PAUSED),
            // Opened at 150s and still open at window end (200s).
            UsageEventSample("com.game.late", 150_000L, ForegroundEventType.RESUMED),
        )
        val totals = UsageCollector.computeForegroundDurations(events, 0L, 200_000L)
        assertEquals(30_000L, totals["com.game.early"])
        assertEquals(50_000L, totals["com.game.late"])
    }

    @Test
    fun `ignores duplicate consecutive pauses`() {
        val events = listOf(
            UsageEventSample("com.game.a", 10_000L, ForegroundEventType.RESUMED),
            UsageEventSample("com.game.a", 40_000L, ForegroundEventType.PAUSED),
            UsageEventSample("com.game.a", 50_000L, ForegroundEventType.PAUSED),
        )
        val totals = UsageCollector.computeForegroundDurations(events, 0L, 100_000L)
        assertEquals(30_000L, totals["com.game.a"])
    }
}
