package com.galaxyalarm.automation

import com.galaxyalarm.automation.RomancecarSlotRules.groupDeparture
import com.galaxyalarm.data.repo.AlarmRepository

/** Data clean-ups for alarms made by earlier versions. Safe to run before every sync. */
internal suspend fun migrateRomancecarSlots(store: RomancecarSyncStore, repository: AlarmRepository) {
    repository.mergeRomancecar831Groups()
    val managed = store.managedIds()
    val protected = store.hotelManagedIds() + store.hotelTrainSharedIds()
    val departureGroups = repository.getGroups().filter { groupDeparture(it.name) != null }
        .mapTo(mutableSetOf()) { it.id }
    val removed = repository.pruneInactiveImportedDuplicates(departureGroups, managed, protected)
    if (removed.isNotEmpty()) check(store.saveManagedIds(managed - removed))
    if (store.eveningSlotsMigrated) return
    val groups = repository.getGroups()
    val morningIds = groups.filter {
        it.name == RomancecarAlarmImporter.SHORT_GROUP || it.name == RomancecarAlarmImporter.GROUP
    }.mapTo(mutableSetOf()) { it.id }
    // These previously misplaced evening slots were explicitly requested to move.
    val eveningSlots = setOf(19 to 40, 20 to 23, 20 to 39, 21 to 23)
    val misplaced = repository.getAlarms().filter {
        it.groupId in morningIds && (it.hour to it.minute) in eveningSlots &&
            RomancecarAlarmSlots.isSilentOneTime(it)
    }
    if (misplaced.isNotEmpty()) {
        val target = groups.firstOrNull { it.name == RomancecarAlarmImporter.PREVIOUS_GROUP }?.id
            ?: repository.addGroup(RomancecarAlarmImporter.PREVIOUS_GROUP)
        for (alarm in misplaced) check(repository.moveAlarmToGroup(alarm.id, target))
    }
    store.eveningSlotsMigrated = true
}
