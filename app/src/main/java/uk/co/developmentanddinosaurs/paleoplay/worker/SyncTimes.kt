package uk.co.developmentanddinosaurs.paleoplay.worker

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * When to sync. Android may hold work back for hours while a device sleeps, so there are several
 * chances a day, and opening the app catches up.
 */
internal object SyncTimes {
    const val EVERY_HOURS = 3L
    private const val FIRST_HOUR = 1
    private const val MAX_DAILY_TRIES = 4

    /** What has been tried of the work that's only done once a day. */
    data class Daily(val date: LocalDate?, val tries: Int, val done: Boolean)

    /** Until the next of 01:00, 04:00, 07:00 and so on. */
    fun untilNext(now: LocalDateTime): Duration {
        var next = now.toLocalDate().atTime(FIRST_HOUR, 0)
        while (!next.isAfter(now)) next = next.plusHours(EVERY_HOURS)
        return Duration.between(now, next)
    }

    /** Whether to do the once a day work now: the first chance after 01:00, and a few more if that fails. */
    fun dailyDue(now: LocalDateTime, last: Daily): Boolean = when {
        now.hour < FIRST_HOUR -> false
        last.date != now.toLocalDate() -> true
        else -> !last.done && last.tries < MAX_DAILY_TRIES
    }

    /** Whether opening the app should sync, as the last one was a while ago or never. */
    fun shouldCatchUp(nowMs: Long, lastSyncMs: Long): Boolean =
        nowMs < lastSyncMs || nowMs - lastSyncMs >= Duration.ofHours(1).toMillis()
}
