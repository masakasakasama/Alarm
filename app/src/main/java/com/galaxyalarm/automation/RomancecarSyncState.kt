package com.galaxyalarm.automation

import com.galaxyalarm.automation.RomancecarSlotRules.autoCreatesDepartureGroup
import com.galaxyalarm.automation.RomancecarSlotRules.groupDeparture
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.repo.AlarmRepository

/** Which alarms the sync created or switched on itself, and may therefore switch off again. */
internal class SlotOwnership(private val store: RomancecarSyncStore) {
    val managed = store.managedIds().toMutableSet()
    val originallyManaged: Set<Long> = managed.toSet()
    val hotelManaged = store.hotelManagedIds().toMutableSet()
    val hotelTrainShared = store.hotelTrainSharedIds().toMutableSet()

    fun persist(): Boolean = store.saveOwnership(managed, hotelManaged, hotelTrainShared)

    /** Records hotel use of a slot, and a train taking over a hotel slot; false if that could not be saved. */
    fun trackHotel(id: Long, isHotel: Boolean, newlyManaged: Boolean = false): Boolean {
        var changed = false
        if (isHotel && newlyManaged) changed = hotelManaged.add(id)
        if (!isHotel && id in hotelManaged) changed = hotelTrainShared.add(id) || changed
        return !changed || persist()
    }
}

/** What the steps of one sync run share. */
internal class RomancecarSyncState(
    val repository: AlarmRepository,
    val now: Long,
    val ownership: SlotOwnership,
    val groups: MutableList<AlarmGroup>,
    val allUpcoming: List<RomancecarAlarmImporter.Event>,
) {
    val soundPoints = allUpcoming.filter { it.isSoundPoint }
    val upcoming = allUpcoming.filterNot { it.isSoundPoint }

    /** Groups whose silent slots the sync manages. */
    val automationGroupIds: MutableSet<Long> = groups.filter {
        groupDeparture(it.name) != null || it.name == RomancecarAlarmImporter.PREVIOUS_GROUP ||
            it.name == RomancecarAlarmImporter.LEGACY_GROUP
    }.mapTo(mutableSetOf()) { it.id }

    /** Silent alarms that a live event still needs. */
    val activeIds = mutableSetOf<Long>()

    /** Audible alarms that a live event still needs. */
    val soundActive = mutableSetOf<Long>()

    /** The group each silent clock slot belongs to now. */
    val activeSlotGroups = mutableMapOf<ClockSlot, MutableSet<Long>>()

    val skippedByUser = sortedSetOf<Long>()
    val pointAcks = sortedSetOf<String>()

    fun findTrainGroup(departure: ClockSlot): AlarmGroup? =
        groups.filter { groupDeparture(it.name) == departure }
            .minByOrNull { if (it.name.startsWith("ロマ ")) 0 else 1 }
            ?: if (autoCreatesDepartureGroup(departure)) null
            else groups.firstOrNull { it.name == RomancecarAlarmImporter.PREVIOUS_GROUP }

    /**
     * Older cached arrival-only events have no departure. Only pair them when
     * their confirmation code identifies exactly one departure; never guess.
     */
    fun trainDeparture(event: RomancecarAlarmImporter.Event): Long? {
        if (event.hotelDeadline) return null
        event.trainDepartureMs?.let { return it }
        val code = RomancecarAutomation.bookingCode(event.station) ?: return null
        return upcoming.filter { it.departure && RomancecarAutomation.bookingCode(it.station) == code }
            .map { it.atMs }.distinct().singleOrNull()
    }

    /** The instant to ring for the first of [events] that is inside the arming window, or null. */
    fun dueRing(events: List<RomancecarAlarmImporter.Event>, maxFutureMs: (RomancecarAlarmImporter.Event) -> Long): Long? =
        events.firstNotNullOfOrNull { RomancecarAutomation.alarmTimestamp(it.atMs, now, maxFutureMs(it)) }

    suspend fun addGroup(name: String): Long = repository.addGroup(name).also { id ->
        repository.getGroup(id)?.let { groups.add(it) }
    }
}
