package com.galaxyalarm.automation

import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.entity.ScheduledOccurrence
import com.galaxyalarm.data.model.SoundMode
import java.util.Calendar
import java.util.TimeZone

/** HH:mm of a clock slot, as (hour, minute). */
internal typealias ClockSlot = Pair<Int, Int>

/** Pure naming, clock and matching rules of the sync. */
internal object RomancecarSlotRules {
    /** An alarm rings this long before the time written in the booking or mail. */
    const val LEAD_MS = 180_000L

    /** Feed entries further ahead than this are ignored. */
    const val LOOK_AHEAD_MS = 45L * 24 * 60 * 60_000

    /** Two instants closer than this are the same ring. */
    const val SAME_RING_MS = 60_000L

    private val groupPattern = Regex("^(?:ロマ|ロマンスカー)\\s*(\\d{1,2})[:：](\\d{2})発$")

    /** The slot on the phone's clock. */
    fun clockOf(timestamp: Long): ClockSlot = slot(Calendar.getInstance(), timestamp)

    /** Trains are grouped by their departure time in Japan, whatever the phone's zone is. */
    fun departureTime(timestamp: Long): ClockSlot =
        slot(Calendar.getInstance(TimeZone.getTimeZone("Asia/Tokyo")), timestamp)

    private fun slot(calendar: Calendar, timestamp: Long): ClockSlot {
        calendar.timeInMillis = timestamp
        return calendar.get(Calendar.HOUR_OF_DAY) to calendar.get(Calendar.MINUTE)
    }

    /** The departure a train group is named after, or null for any other group. */
    fun groupDeparture(name: String): ClockSlot? {
        val match = groupPattern.matchEntire(name) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        return (hour to minute).takeIf { hour in 0..23 && minute in 0..59 }
    }

    fun autoCreatesDepartureGroup(departure: ClockSlot?): Boolean =
        departure == (8 to 11) || departure == (8 to 31)

    /** The reusable audible one-time slot of an audible point group. */
    fun soundSlotAlarm(alarms: List<AlarmItem>, groupId: Long, slot: ClockSlot): AlarmItem? =
        alarms.filter {
            it.groupId == groupId && it.isAt(slot) && it.weekdaysMask == 0 && it.soundMode == SoundMode.SOUND
        }.sortedWith(compareByDescending<AlarmItem> { it.enabled }.thenBy { it.id }).firstOrNull()

    /** Enabled one-time alarms of the deletion's groups that the OS will fire exactly at its instant. */
    fun deletionTargets(
        deletion: RomancecarAlarmImporter.Deletion,
        groups: List<AlarmGroup>,
        alarms: List<AlarmItem>,
        scheduled: List<ScheduledOccurrence>,
    ): List<AlarmItem> {
        val slot = clockOf(deletion.ringAtMs)
        val names = deletion.kinds.mapTo(mutableSetOf()) { it.groupName }
        val groupIds = groups.filter { it.name in names }.mapTo(mutableSetOf()) { it.id }
        return alarms.filter { alarm ->
            alarm.enabled && alarm.groupId in groupIds && alarm.weekdaysMask == 0 && alarm.isAt(slot) &&
                scheduled.any {
                    it.alarmId == alarm.id && it.snoozeCount == 0 &&
                        kotlin.math.abs(it.triggerAtMillis - deletion.ringAtMs) < SAME_RING_MS
                }
        }
    }
}

internal fun AlarmItem.isAt(slot: ClockSlot): Boolean = hour == slot.first && minute == slot.second
