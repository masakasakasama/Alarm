package com.galaxyalarm.automation

import com.galaxyalarm.automation.RomancecarSlotRules.LEAD_MS
import com.galaxyalarm.automation.RomancecarSlotRules.autoCreatesDepartureGroup
import com.galaxyalarm.automation.RomancecarSlotRules.clockOf
import com.galaxyalarm.automation.RomancecarSlotRules.departureTime
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.model.VibrationPattern

/** Arms the vibrate-only alarms of trains and hotel deadlines: one per route and clock slot. */
internal class RomancecarSilentSlotSync(private val state: RomancecarSyncState) {
    private val repository = state.repository
    private val ownership = state.ownership

    private data class Route(val hotel: Boolean, val departure: ClockSlot?, val time: ClockSlot)

    /** False if an alarm could not be armed or saved; the whole sync then fails and is retried. */
    suspend fun arm(): Boolean {
        val routes = state.upcoming.groupBy { event ->
            Route(event.hotelDeadline, state.trainDeparture(event)?.let(::departureTime), clockOf(event.atMs - LEAD_MS))
        }
        val routesPerSlot = routes.keys.groupingBy { it.time }.eachCount()
        for ((route, trips) in routes) {
            if (!arm(route, trips, sharedTime = routesPerSlot[route.time] != 1)) return false
        }
        return true
    }

    private fun groupName(route: Route): String = when {
        route.hotel -> RomancecarAlarmImporter.PREVIOUS_GROUP
        route.departure == null -> RomancecarAlarmImporter.LEGACY_GROUP
        autoCreatesDepartureGroup(route.departure) ->
            "ロマ ${route.departure.first}:${route.departure.second.toString().padStart(2, '0')}発"
        else -> RomancecarAlarmImporter.PREVIOUS_GROUP
    }

    private suspend fun arm(route: Route, trips: List<RomancecarAlarmImporter.Event>, sharedTime: Boolean): Boolean {
        val time = route.time
        val existing = when {
            route.hotel -> state.groups.firstOrNull { it.name == RomancecarAlarmImporter.PREVIOUS_GROUP }
            route.departure == null -> state.groups.firstOrNull { it.name == RomancecarAlarmImporter.LEGACY_GROUP }
            else -> state.findTrainGroup(route.departure)
        }
        val groupName = existing?.name ?: groupName(route)
        val ringAt = state.dueRing(trips) { it.maxFutureMs }
        // Do not bring back a group the user deleted only to skip it.
        if (existing == null && ringAt != null &&
            repository.isManuallyOff(emptySet(), groupName, time.first, time.second, false, ringAt)) {
            state.skippedByUser += ringAt
            return true
        }
        val groupId = existing?.id ?: state.addGroup(groupName).also { state.automationGroupIds.add(it) }

        val alarms = repository.getAlarms()
        val sameSlots = alarms.filter {
            it.groupId == groupId && it.isAt(time) && RomancecarAlarmSlots.isSilentOneTime(it)
        }
        // A slot the user made themselves is preferred over an imported copy. Hotels never adopt one.
        val existingManual = if (route.hotel) null else userSlot(sameSlots)
        val current = existingManual ?: RomancecarAlarmSlots.select(alarms, groupId, time.first, time.second)
            ?: if (sharedTime) null else movableSlot(alarms, time)

        if (ringAt == null) {
            keepThroughFinalMinute(alarms, groupId, time, trips)
            return true
        }
        state.activeSlotGroups.getOrPut(time) { mutableSetOf() }.add(groupId)

        if (current != null && current.enabled && current.vibrationEnabled) {
            if (current.id in ownership.managed && current.groupId != groupId) {
                if (!repository.moveAlarmToGroup(current.id, groupId)) return false
                state.activeIds += current.id
                return ownership.trackHotel(current.id, route.hotel)
            }
            if (current.groupId == groupId) {
                return keepArmed(route, current, userOwned = existingManual != null, sameSlots)
            }
        }
        if (current?.enabled != true && repository.isManuallyOff(
                setOfNotNull(groupId, current?.groupId), groupName, time.first, time.second, false, ringAt)) {
            // Arm nothing for this ring, and leave any other alarm of the slot that is still on as it is.
            state.activeIds += sameSlots.filter { it.enabled }.map { it.id }
            state.skippedByUser += ringAt
            return true
        }
        return switchOn(route, groupId, current, existingManual, sameSlots)
    }

    private fun userSlot(sameSlots: List<AlarmItem>): AlarmItem? {
        val ordered = sameSlots.sortedWith(compareBy<AlarmItem> { it.createdAt }.thenBy { it.id })
        return ordered.firstOrNull { it.id !in ownership.originallyManaged }
            ?: ordered.firstOrNull().takeIf {
                ordered.size > 1 && ordered.all { it.id in ownership.originallyManaged }
            }
    }

    /** An owned alarm of this time in another automation group, to be moved instead of duplicated. */
    private fun movableSlot(alarms: List<AlarmItem>, time: ClockSlot): AlarmItem? =
        alarms.filter {
            it.id !in state.activeIds && it.id in ownership.managed && it.groupId in state.automationGroupIds &&
                it.isAt(time) && RomancecarAlarmSlots.isSilentOneTime(it)
        }.sortedWith(compareByDescending<AlarmItem> { it.enabled }.thenBy { it.id }).firstOrNull()

    /** Keep an already scheduled alarm during its final minute and while it is ringing. */
    private fun keepThroughFinalMinute(
        alarms: List<AlarmItem>, groupId: Long, time: ClockSlot, trips: List<RomancecarAlarmImporter.Event>,
    ) {
        if (trips.none { it.atMs - LEAD_MS <= state.now + RomancecarSlotRules.SAME_RING_MS }) return
        state.activeIds += alarms.filter {
            it.enabled && it.isAt(time) &&
                (it.groupId == groupId || it.id in ownership.managed && it.groupId in state.automationGroupIds) &&
                RomancecarAlarmSlots.isSilentOneTime(it)
        }.map { it.id }
    }

    private suspend fun keepArmed(
        route: Route, current: AlarmItem, userOwned: Boolean, sameSlots: List<AlarmItem>,
    ): Boolean {
        if (!repository.ensureGroupEnabledForActiveAlarm(current.id)) return false
        if (userOwned && !hasReservation(current.id) && !repository.activateExistingSilentSlot(current.id)) return false
        state.activeIds += current.id
        if (!ownership.trackHotel(current.id, route.hotel)) return false
        if (userOwned) retireImportedCopies(sameSlots, keeperId = current.id)
        return true
    }

    private suspend fun hasReservation(alarmId: Long): Boolean = repository.getAllScheduled().any {
        it.alarmId == alarmId && it.snoozeCount == 0 &&
            it.triggerAtMillis > System.currentTimeMillis() && repository.hasSystemReservation(it)
    }

    private suspend fun switchOn(
        route: Route, groupId: Long, current: AlarmItem?, existingManual: AlarmItem?, sameSlots: List<AlarmItem>,
    ): Boolean {
        val id = if (existingManual != null) {
            if (!repository.activateExistingSilentSlot(existingManual.id)) return false
            existingManual.id
        } else {
            val alarm = current?.copy(
                groupId = groupId,
                enabled = true,
                vibrationEnabled = true,
                soundMode = SoundMode.VIBRATE_ONLY,
            ) ?: newSilentAlarm(groupId, route.time)
            repository.saveOrReuse(alarm) ?: return false
        }
        state.activeIds += id
        if (existingManual != null) retireImportedCopies(sameSlots, keeperId = id)
        // An alarm that was already manually enabled is never claimed or disabled by this sync.
        val claim = current?.enabled != true
        val newlyManaged = claim && id !in ownership.managed
        if (claim) ownership.managed += id
        if (!ownership.trackHotel(id, route.hotel, newlyManaged)) return false
        return ownership.persist()
    }

    private suspend fun retireImportedCopies(sameSlots: List<AlarmItem>, keeperId: Long) {
        val copies = sameSlots.filter {
            it.id in ownership.originallyManaged && it.id !in state.activeIds &&
                it.id !in ownership.hotelManaged && it.id !in ownership.hotelTrainShared && it.label.isBlank()
        }
        for (copy in copies) {
            if (repository.retireImportedDuplicate(copy.id, keeperId)) ownership.managed.remove(copy.id)
            else state.activeIds += copy.id
        }
    }

    private fun newSilentAlarm(groupId: Long, time: ClockSlot) = AlarmItem(
        groupId = groupId, label = "", hour = time.first, minute = time.second,
        weekdaysMask = 0, enabled = true, soundMode = SoundMode.VIBRATE_ONLY,
        vibrationEnabled = true, vibrationPattern = VibrationPattern.LONG,
        snoozeEnabled = false, maxSnoozeCount = 0, autoStopMinutes = 2,
    )
}

/** Saves and arms [alarm], or switches on the identical alarm that already exists. Null if neither worked. */
internal suspend fun com.galaxyalarm.data.repo.AlarmRepository.saveOrReuse(alarm: AlarmItem): Long? {
    val result = saveAlarmByAutomation(alarm)
    return if (result.scheduled) result.alarmId
    else result.duplicateOf?.takeIf { setAlarmEnabledByAutomation(it, true) }
}
