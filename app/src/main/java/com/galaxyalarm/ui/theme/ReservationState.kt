package com.galaxyalarm.ui.theme

import androidx.compose.ui.graphics.Color

/** Reservation status is independent of the user's ON/OFF switch. */
internal enum class ReservationState(val label: String, val color: Color) {
    NEXT("次回", Next),
    OFF("OFF", Off),
    GROUP_OFF("G-OFF", Warn),
    MISSING("未予約", Warn),
}

internal fun reservationState(
    enabled: Boolean,
    nextTriggerAt: Long?,
    groupEnabled: Boolean = true,
): ReservationState = when {
    // Snoozing a one-shot can leave a verified reservation even with its switch off.
    nextTriggerAt != null -> ReservationState.NEXT
    !enabled -> ReservationState.OFF
    !groupEnabled -> ReservationState.GROUP_OFF
    else -> ReservationState.MISSING
}
