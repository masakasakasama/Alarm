package com.galaxyalarm

import com.galaxyalarm.automation.PointKind
import com.galaxyalarm.automation.PointResolution
import com.galaxyalarm.automation.describePoint
import com.galaxyalarm.automation.resolvePointKind
import org.junit.Assert.*
import org.junit.Test

class PointKindTest {
    @Test fun onlyNeededAndAllowedPurposesAreAudible() {
        assertTrue(PointKind.WAKE.sound)
        assertTrue(PointKind.IMPORTANT.sound)
        assertFalse(PointKind.NOTICE.sound)
        assertFalse(PointKind.DEADLINE.sound)
        assertTrue(PointKind.WAKE.snooze)
    }

    @Test fun windowsStayUnderADayAndDeadlineKeepsTwelveHours() {
        assertEquals(12L * 60 * 60_000L, PointKind.DEADLINE.maxFutureMs)
        assertTrue(PointKind.values().all { it.maxFutureMs < 24L * 60 * 60_000L })
    }

    @Test fun audibleGroupsNeverUseASilentGroupName() {
        assertEquals(setOf("起床", "重要"), PointKind.soundGroupNames)
        assertTrue(PointKind.soundGroupNames.none { it in setOf("音無し", "音なし", "音無") })
    }

    @Test fun feedKindWinsAndUnknownFailsLoud() {
        assertEquals(PointResolution(PointKind.WAKE, false), resolvePointKind("wake", PointKind.LEGACY_STATION))
        assertEquals(PointResolution(PointKind.IMPORTANT, true), resolvePointKind("typo", PointKind.LEGACY_STATION))
        assertEquals(PointResolution(PointKind.IMPORTANT, true), resolvePointKind("", "x"))
    }

    @Test fun olderFeedsKeepTheSilentDeadline() {
        assertEquals(PointResolution(PointKind.DEADLINE, false), resolvePointKind(null, PointKind.LEGACY_STATION))
        assertNull(resolvePointKind(null, "新宿"))
    }

    @Test fun statusLineNamesPurposeAndSound() {
        val ring = java.time.Instant.parse("2026-12-05T00:30:00Z").toEpochMilli()
        assertEquals("12/05 09:30 起床（音あり）", describePoint(PointKind.WAKE, ring, false))
        assertEquals("12/05 09:30 未知の種別（音あり）", describePoint(PointKind.IMPORTANT, ring, true))
    }
}
