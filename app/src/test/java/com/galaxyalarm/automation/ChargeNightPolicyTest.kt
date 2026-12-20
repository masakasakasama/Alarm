package com.galaxyalarm.automation

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeNightPolicyTest {
    private val friday = LocalDate.parse("2026-12-18")
    private val saturday = friday.plusDays(1)
    private val sunday = friday.plusDays(2)
    private val monday = friday.plusDays(3)

    @Test fun fridayStartsAtSixAndRemainsFridayAfterMidnight() {
        assertEquals(friday.minusDays(1), night("2026-12-18T17:59:59+09:00"))
        assertEquals(friday, night("2026-12-18T18:00:00+09:00"))
        assertEquals(friday, night("2026-12-19T00:00:00+09:00"))
        assertEquals(friday, night("2026-12-19T17:59:59+09:00"))
    }

    @Test fun saturdayWithNoSundayOutingDoesNotInheritFridayException() {
        val eligible = { day: LocalDate -> day == saturday }
        assertEquals(ChargeMode.FULL, ChargeNightPolicy.decide(friday, eligible))
        val night = night("2026-12-19T18:00:00+09:00")
        assertEquals(saturday, night)
        assertEquals(ChargeMode.PROTECT, ChargeNightPolicy.decide(night, eligible))
        assertTrue(ChargeNightPolicy.needsSignal(night, ChargeMode.PROTECT, record(ChargeMode.FULL, friday)))
    }

    @Test fun eligibleFridayAndSaturdayGetTheirOwnSignals() {
        assertEquals(ChargeMode.FULL, ChargeNightPolicy.decide(saturday) { it == sunday })
        assertTrue(ChargeNightPolicy.needsSignal(saturday, ChargeMode.FULL, record(ChargeMode.FULL, friday)))
        assertFalse(ChargeNightPolicy.needsSignal(saturday, ChargeMode.FULL, record(ChargeMode.FULL, saturday)))
    }

    @Test fun sundayResetsEvenIfCalendarUnavailableAndLastSignalWasProtect() {
        val night = night("2026-12-20T18:00:00+09:00")
        assertEquals(sunday, night)
        assertEquals(ChargeMode.PROTECT, ChargeNightPolicy.decide(night) { error("Do not read calendar") })
        assertTrue(ChargeNightPolicy.needsSignal(night, ChargeMode.PROTECT, record(ChargeMode.PROTECT, saturday)))
        assertTrue(ChargeNightPolicy.needsSignal(night, ChargeMode.PROTECT, ChargeSignalRecord("PROTECT", null)))
        assertFalse(ChargeNightPolicy.needsSignal(night, ChargeMode.PROTECT, record(ChargeMode.PROTECT, sunday)))
    }

    @Test fun noCalendarCannotAuthorizeFullAndRecoveryCanCatchUpOnMonday() {
        assertEquals(ChargeMode.PROTECT, ChargeNightPolicy.decide(friday) { false })
        assertEquals(ChargeMode.PROTECT, ChargeNightPolicy.decide(saturday) { false })
        val beforeEvening = night("2026-12-21T07:05:00+09:00")
        assertEquals(sunday, beforeEvening)
        assertTrue(ChargeNightPolicy.needsSignal(beforeEvening, ChargeMode.PROTECT, record(ChargeMode.FULL, saturday)))
        val afterEvening = night("2026-12-21T20:00:00+09:00")
        assertEquals(monday, afterEvening)
        assertEquals(ChargeMode.PROTECT, ChargeNightPolicy.decide(afterEvening) { error("Do not read calendar") })
        assertTrue(ChargeNightPolicy.needsSignal(afterEvening, ChargeMode.PROTECT, record(ChargeMode.FULL, saturday)))
    }

    @Test fun nextWakeUsesFridaySaturdaySundayInDeviceZone() {
        assertEquals(Instant.parse("2026-12-18T09:00:00Z"), boundary("2026-12-18T17:59:00+09:00[Asia/Tokyo]"))
        assertEquals(Instant.parse("2026-12-19T09:00:00Z"), boundary("2026-12-18T18:00:00+09:00[Asia/Tokyo]"))
        assertEquals(Instant.parse("2026-12-20T09:00:00Z"), boundary("2026-12-19T18:00:00+09:00[Asia/Tokyo]"))
        assertEquals(Instant.parse("2026-12-25T09:00:00Z"), boundary("2026-12-20T18:00:00+09:00[Asia/Tokyo]"))
        assertEquals(Instant.parse("2027-03-28T16:00:00Z"), boundary("2027-03-28T01:00:00+01:00[Europe/Berlin]"))
    }

    private fun record(mode: ChargeMode, day: LocalDate) = ChargeSignalRecord(mode.name, day.toString())
    private fun night(at: String) = ChargeNightPolicy.nightOf(ZonedDateTime.parse(at))
    private fun boundary(at: String) = ChargeNightPolicy.nextBoundary(ZonedDateTime.parse(at))
}
