package com.galaxyalarm.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class ReservationStateTest {
    @Test
    fun verifiedReservationIsShownEvenForASnoozedOneShotWithItsSwitchOff() {
        assertEquals(ReservationState.NEXT, reservationState(enabled = true, nextTriggerAt = 42L))
        assertEquals(ReservationState.NEXT, reservationState(enabled = false, nextTriggerAt = 42L))
    }

    @Test
    fun onlyEnabledItemsWithoutAReservationShowAnAmberWarning() {
        assertEquals(ReservationState.OFF, reservationState(false, null))
        assertEquals(ReservationState.MISSING, reservationState(true, null))
        assertEquals(ReservationState.GROUP_OFF, reservationState(true, null, groupEnabled = false))
        assertEquals(Warn, ReservationState.MISSING.color)
        assertEquals(Warn, ReservationState.GROUP_OFF.color)
    }
}
