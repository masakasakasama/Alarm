package com.galaxyalarm.automation

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Requested charge mode, not a read-back of Samsung's battery protection setting. */
enum class ChargeMode { FULL, PROTECT }

internal data class ChargeSignalRecord(val mode: String?, val night: String?)

internal object ChargeNightPolicy {
    private val evening = LocalTime.of(18, 0)
    private val exceptionNights = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)

    // A Friday night exception must remain active after midnight, not stop while charging.
    fun nightOf(now: ZonedDateTime): LocalDate =
        now.toLocalDate().minusDays(if (now.toLocalTime() < evening) 1 else 0)

    fun decide(night: LocalDate, hasPlans: (LocalDate) -> Boolean): ChargeMode =
        if (night.dayOfWeek in exceptionNights && hasPlans(night.plusDays(1))) {
            ChargeMode.FULL
        } else {
            ChargeMode.PROTECT
        }

    fun needsSignal(night: LocalDate, mode: ChargeMode, last: ChargeSignalRecord): Boolean {
        if (last.mode != mode.name) return true
        // Send a separate eligible-night signal, and an explicit Sunday safety reset even
        // when the app's last posted notification already said PROTECT.
        return last.night != night.toString() &&
            (mode == ChargeMode.FULL || night.dayOfWeek == DayOfWeek.SUNDAY)
    }

    fun nextBoundary(now: ZonedDateTime): Instant =
        (0L..7L).asSequence()
            .map { now.toLocalDate().plusDays(it) }
            .filter { it.dayOfWeek in exceptionNights || it.dayOfWeek == DayOfWeek.SUNDAY }
            .map { it.atTime(evening).atZone(now.zone).toInstant() }
            .first { it.isAfter(now.toInstant()) }
}
