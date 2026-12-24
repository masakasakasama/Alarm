package com.galaxyalarm

import com.galaxyalarm.ui.TimeFormat
import com.galaxyalarm.ui.currentTimeFlow
import com.galaxyalarm.ui.germanyClockText
import com.galaxyalarm.ui.homeClockDate
import com.galaxyalarm.ui.homeClockText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class CurrentTimeTest {
    private fun time(value: String) = OffsetDateTime.parse(value).toInstant().toEpochMilli()

    @Test
    fun remainingUpdatesWithoutAlarmDataChanging() = runTest {
        val alarm = time("2026-10-05T06:55:00+09:00")
        var now = time("2026-10-04T22:57:00+09:00")
        var label = ""
        val job = backgroundScope.launch {
            currentTimeFlow { now }.collect { label = TimeFormat.remaining(alarm, it) }
        }
        runCurrent()
        assertEquals("あと 7時間58分", label)

        // Reproduce the screenshot: the same alarm after 20 minutes 52 seconds.
        now = time("2026-10-04T23:17:52+09:00")
        advanceTimeBy(1000L)
        runCurrent()
        assertEquals("あと 7時間37分", label)

        // Wall-clock changes must be reflected, rather than subtracting one second.
        now = time("2026-10-05T00:00:00+09:00")
        advanceTimeBy(1000L)
        runCurrent()
        assertEquals("あと 6時間55分", label)
        job.cancel()
    }

    @Test
    fun restartingCollectionImmediatelyReadsCurrentTime() = runTest {
        var now = time("2026-10-04T23:17:52+09:00")
        val ticks = currentTimeFlow { now }
        assertEquals(now, ticks.first())
        now = time("2026-10-05T06:54:30+09:00")
        assertEquals(now, ticks.first())
        assertEquals("あと 0分", TimeFormat.remaining(time("2026-10-05T06:55:00+09:00"), now))
        assertEquals("まもなく", TimeFormat.remaining(now, now))
    }
    @Test
    fun tickerAlignsWithTheNextWallSecondAndRecoversFromClockChanges() = runTest {
        var offset = 624L
        val seen = mutableListOf<Long>()
        val job = backgroundScope.launch {
            currentTimeFlow { offset + testScheduler.currentTime }.collect { seen.add(it) }
        }
        runCurrent()
        assertEquals(listOf(624L), seen)
        advanceTimeBy(375L)
        runCurrent()
        assertEquals(listOf(624L), seen)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(624L, 1000L), seen)
        offset = 5_114L
        advanceTimeBy(1000L)
        runCurrent()
        assertEquals(6_490L, seen.last())
        advanceTimeBy(510L)
        runCurrent()
        assertEquals(7_000L, seen.last())
        job.cancel()
    }

    @Test
    fun digitalClockShowsLocalHoursMinutesAndSecondsIncludingMidnight() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val beforeMidnight = time("2026-10-04T23:59:59+09:00")
        assertEquals("23:59:59", homeClockText(beforeMidnight, tokyo))
        assertEquals("00:00:00", homeClockText(beforeMidnight + 1000, tokyo))
        assertEquals("2026年10月5日 月曜日", homeClockDate(beforeMidnight + 1000, tokyo))
    }

    @Test
    fun germanyClockFollowsSummerAndWinterTime() {
        assertEquals("ドイツ 12/24(木) 01:30", germanyClockText(time("2026-12-24T09:30:00+09:00")))
        assertEquals("ドイツ 7/1(水) 02:30", germanyClockText(time("2026-07-01T09:30:00+09:00")))
    }

    @Test
    fun digitalClockUsesCurrentDeviceZoneNotTheZoneAtLaunch() {
        val oldZone = TimeZone.getDefault()
        val instant = time("2026-10-04T23:59:59+09:00")
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            assertEquals("23:59:59", homeClockText(instant))
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
            assertEquals("16:59:59", homeClockText(instant))
        } finally {
            TimeZone.setDefault(oldZone)
        }
    }

}
