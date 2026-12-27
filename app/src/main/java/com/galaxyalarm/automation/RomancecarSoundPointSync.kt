package com.galaxyalarm.automation

import com.galaxyalarm.automation.RomancecarSlotRules.LEAD_MS
import com.galaxyalarm.automation.RomancecarSlotRules.clockOf
import com.galaxyalarm.automation.RomancecarSlotRules.soundSlotAlarm
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.model.VibrationPattern

/**
 * Audible point events (起床 / 重要): never routed through the silent logic. One reusable
 * one-time SOUND alarm per kind and clock slot, found by group + HH:mm. Armed up to 23 h ahead.
 */
internal class RomancecarSoundPointSync(
    private val state: RomancecarSyncState,
    private val ringingIds: Set<Long>,
) {
    private val repository = state.repository

    suspend fun arm(): Boolean {
        for ((key, trips) in state.soundPoints.groupBy { it.kind to clockOf(it.atMs - LEAD_MS) }) {
            if (!arm(key.first, key.second, trips)) return false
        }
        return true
    }

    private suspend fun arm(kind: PointKind, time: ClockSlot, trips: List<RomancecarAlarmImporter.Event>): Boolean {
        val ringAt = state.dueRing(trips) { kind.maxFutureMs }
        val known = state.groups.firstOrNull { it.name == kind.groupName }
        if (ringAt == null) {
            // Keep an armed alarm through its final minute and while it rings.
            if (known != null && trips.any { it.atMs - LEAD_MS <= state.now + RomancecarSlotRules.SAME_RING_MS }) {
                soundSlotAlarm(repository.getAlarms(), known.id, time)?.let { state.soundActive += it.id }
            }
            return true
        }
        if (known == null && repository.isManuallyOff(emptySet(), kind.groupName, time.first, time.second, true, ringAt)) {
            state.skippedByUser += ringAt
            return true
        }
        val groupId = known?.id ?: state.addGroup(kind.groupName)
        val current = soundSlotAlarm(repository.getAlarms(), groupId, time)
        if (current != null && current.enabled) {
            val pending = repository.getAllScheduled().filter { it.alarmId == current.id }
            val armed = pending.any {
                it.snoozeCount == 0 && it.triggerAtMillis > state.now && repository.hasSystemReservation(it)
            }
            if (armed || current.id in ringingIds || pending.any { it.snoozeCount > 0 }) {
                if (!repository.ensureGroupEnabledForActiveAlarm(current.id)) return false
                state.soundActive += current.id
                if (armed) acknowledge(kind, trips)
                return true
            }
        }
        if (current?.enabled != true &&
            repository.isManuallyOff(setOf(groupId), kind.groupName, time.first, time.second, true, ringAt)) {
            state.skippedByUser += ringAt
            return true
        }
        val id = if (current != null) {
            if (!repository.setAlarmEnabledByAutomation(current.id, true)) return false
            current.id
        } else {
            repository.saveOrReuse(newSoundAlarm(groupId, kind, time)) ?: return false
        }
        state.soundActive += id
        acknowledge(kind, trips)
        // An alarm the user already had switched on is never claimed or later disabled by this sync.
        if (current?.enabled != true) state.ownership.managed += id
        return state.ownership.persist()
    }

    private fun acknowledge(kind: PointKind, trips: List<RomancecarAlarmImporter.Event>) {
        trips.filter { RomancecarAutomation.alarmTimestamp(it.atMs, state.now, kind.maxFutureMs) != null }
            .forEach { state.pointAcks += "${kind.token}|${it.atMs - LEAD_MS}" }
    }

    private fun newSoundAlarm(groupId: Long, kind: PointKind, time: ClockSlot) = AlarmItem(
        groupId = groupId, label = "", hour = time.first, minute = time.second,
        weekdaysMask = 0, enabled = true, soundMode = SoundMode.SOUND, vibrationEnabled = true,
        vibrationPattern = VibrationPattern.LONG, snoozeEnabled = kind.snooze,
        maxSnoozeCount = if (kind.snooze) 3 else 0, autoStopMinutes = 5,
    )
}
