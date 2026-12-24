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

    @Test
    fun `keeps session alive across overlapping multi-activity transition`() {
        val events = listOf(
            UsageEventSample("com.tencent.mhadv", 0L, ForegroundEventType.RESUMED, "SplashActivity"),
            UsageEventSample("com.tencent.mhadv", 300_000L, ForegroundEventType.RESUMED, "GameActivity"),
            // Splash pauses/stops after GameActivity is already resumed.
            UsageEventSample("com.tencent.mhadv", 301_000L, ForegroundEventType.PAUSED, "SplashActivity"),
            UsageEventSample("com.tencent.mhadv", 302_000L, ForegroundEventType.PAUSED, "SplashActivity"),
            UsageEventSample("com.tencent.mhadv", 3_900_000L, ForegroundEventType.PAUSED, "GameActivity"),
        )
        val totals = UsageCollector.computeForegroundDurations(events, 0L, 4_000_000L)
        assertEquals(3_900_000L, totals["com.tencent.mhadv"])
    }

    @Test
    fun `handles same-timestamp activity handoff without dropping session`() {
        val events = listOf(
            UsageEventSample("com.tencent.mhadv", 0L, ForegroundEventType.RESUMED, "SplashActivity"),
            UsageEventSample("com.tencent.mhadv", 300_000L, ForegroundEventType.RESUMED, "GameActivity"),
            UsageEventSample("com.tencent.mhadv", 300_000L, ForegroundEventType.PAUSED, "SplashActivity"),
            UsageEventSample("com.tencent.mhadv", 3_900_000L, ForegroundEventType.PAUSED, "GameActivity"),
        )
        val totals = UsageCollector.computeForegroundDurations(events, 0L, 4_000_000L)
        assertEquals(3_900_000L, totals["com.tencent.mhadv"])
    }
}
