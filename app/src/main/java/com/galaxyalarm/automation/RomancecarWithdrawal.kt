package com.galaxyalarm.automation

import com.galaxyalarm.automation.RomancecarSlotRules.LEAD_MS
import com.galaxyalarm.automation.RomancecarSlotRules.clockOf
import com.galaxyalarm.automation.RomancecarSlotRules.deletionTargets
import com.galaxyalarm.automation.RomancecarSlotRules.departureTime
import com.galaxyalarm.data.model.SoundMode

/** Switches off what no live event needs any more. Runs after both arming steps. */
internal class RomancecarWithdrawal(
    private val state: RomancecarSyncState,
    private val ringingIds: Set<Long>,
) {
    private val repository = state.repository
    private val ownership = state.ownership

    /**
     * Withdraw an audible alarm only while it is still waiting (its mail was removed before it was due).
     * Never touch one that is due, ringing or snoozing: the feed drops an entry minutes after it rings.
     */
    suspend fun soundAlarms(): Boolean {
        val soundGroupIds = state.groups.filter { it.name in PointKind.soundGroupNames }.mapTo(mutableSetOf()) { it.id }
        for (id in ownership.managed - state.activeIds - state.soundActive) {
            val alarm = repository.getAlarm(id) ?: continue
            if (alarm.groupId !in soundGroupIds || alarm.weekdaysMask != 0 ||
                alarm.soundMode != SoundMode.SOUND || !alarm.enabled || id in ringingIds) continue
            val waiting = repository.getAllScheduled().filter { it.alarmId == id }
            if (waiting.any { it.snoozeCount > 0 || it.triggerAtMillis <= state.now + WITHDRAW_GUARD_MS }) continue
            if (!repository.setAlarmEnabledByAutomation(id, false)) return false
        }
        return true
    }

    suspend fun silentSlots(): Boolean {
        // An arrival can still be upcoming after its departure alert has fired.
        // Keep the known departure route so its old slot can also leave the wrong group.
        val departed = state.upcoming.mapNotNull(state::trainDeparture).distinct().filter { it <= state.now }
        for (departureMs in departed) {
            val group = state.findTrainGroup(departureTime(departureMs)) ?: continue
            state.activeSlotGroups.getOrPut(clockOf(departureMs - LEAD_MS)) { mutableSetOf() }.add(group.id)
        }
        for (id in ownership.managed - state.activeIds) {
            val alarm = repository.getAlarm(id) ?: continue
            if (alarm.groupId !in state.automationGroupIds || !RomancecarAlarmSlots.isSilentOneTime(alarm)) continue
            val destination = state.activeSlotGroups[alarm.hour to alarm.minute]?.singleOrNull()
                ?.takeIf { it != alarm.groupId }
            val snoozing = repository.getAllScheduled().any { it.alarmId == id && it.snoozeCount > 0 }
            // Never cancel a pending snooze while reconciling a duplicate slot.
            val keepSnooze = snoozing && (id !in ownership.hotelManaged || id in ownership.hotelTrainShared)
            if (!keepSnooze && (alarm.enabled || snoozing && id in ownership.hotelManaged) &&
                !repository.setAlarmEnabledByAutomation(id, false)) return false
            if (destination != null && !repository.moveAlarmToGroup(id, destination)) return false
        }
        return true
    }

    /**
     * Explicit deletions ([ALARM-DELETE] mails). The feed has already dropped the deleted registrations; here
     * the alarm for that exact instant is switched off at once, even inside the last 90 seconds and even if
     * this app never claimed it, unless something still needs it. Returns one report per deletion, or null if
     * an alarm was switched off but is still armed, which fails the sync so that it is retried.
     */
    suspend fun deletions(
        pending: List<RomancecarAlarmImporter.Deletion>,
        armedBefore: Map<RomancecarAlarmImporter.Deletion, Boolean>,
    ): List<String>? {
        return pending.map { deletion ->
            val stillListed = state.allUpcoming.any {
                it.hotelDeadline && it.kind in deletion.kinds &&
                    kotlin.math.abs(it.atMs - deletion.atMs) < RomancecarSlotRules.SAME_RING_MS
            }
            val result = if (stillListed) DeletionResult.KEPT
            else switchOff(deletion, wasArmed = armedBefore[deletion] == true) ?: return null
            "${deletion.token}|${deletion.atMs}|$result"
        }
    }

    private suspend fun armedFor(deletion: RomancecarAlarmImporter.Deletion) =
        deletionTargets(deletion, state.groups, repository.getAlarms(), repository.getAllScheduled())

    private suspend fun switchOff(deletion: RomancecarAlarmImporter.Deletion, wasArmed: Boolean): String? {
        val armed = armedFor(deletion)
        // A named alarm this app never claimed is the user's own: never touched.
        val manual = armed
            .filter { it.label.isNotBlank() && it.id !in ownership.managed && it.id !in ownership.hotelManaged }
            .mapTo(mutableSetOf()) { it.id }
        // A slot that another live event (a train, another purpose) still needs stays on.
        val shared = armed.filter { it.id !in manual && (it.id in state.activeIds || it.id in state.soundActive) }
            .mapTo(mutableSetOf()) { it.id }
        for (alarm in armed.filter { it.id !in manual && it.id !in shared }) {
            if (!repository.setAlarmEnabledByAutomation(alarm.id, false)) return null
        }
        val remaining = armedFor(deletion).mapTo(mutableSetOf()) { it.id }
        return when {
            remaining.isEmpty() -> if (wasArmed) DeletionResult.DISABLED else DeletionResult.ABSENT
            remaining.any { it in shared } -> DeletionResult.SHARED
            remaining.all { it in manual } -> DeletionResult.MANUAL
            else -> null
        }
    }

    private companion object {
        /** A waiting alarm this close to ringing is left to ring. */
        const val WITHDRAW_GUARD_MS = 90_000L
    }
}
