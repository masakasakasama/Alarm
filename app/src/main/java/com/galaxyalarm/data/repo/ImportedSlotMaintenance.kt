package com.galaxyalarm.data.repo

import androidx.room.withTransaction
import com.galaxyalarm.automation.RomancecarAlarmSlots
import com.galaxyalarm.data.dao.AlarmItemDao
import com.galaxyalarm.data.dao.ScheduledOccurrenceDao
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.validateForSave
import com.galaxyalarm.ring.ActiveAlarms
import com.galaxyalarm.scheduler.AlarmScheduler

/**
 * Changes the sync makes to silent slots and its own imported copies.
 * Every call must be made while the repository holds its save lock.
 */
internal class ImportedSlotMaintenance(
    private val database: AppDatabase,
    private val alarmDao: AlarmItemDao,
    private val occurrenceDao: ScheduledOccurrenceDao,
    private val scheduler: AlarmScheduler,
) {
    /** Reuse a user's silent slot even if a previously imported duplicate exists. */
    suspend fun activate(alarmId: Long, enableGroup: suspend (Long) -> Unit): Boolean =
        scheduler.withSchedulingLock {
            val old = alarmDao.getById(alarmId) ?: return@withSchedulingLock false
            if (!RomancecarAlarmSlots.isSilentOneTime(old)) return@withSchedulingLock false
            val pending = occurrenceDao.getScheduledForAlarm(old.id)
            if (pending.any { it.snoozeCount > 0 || it.triggerAtMillis <= System.currentTimeMillis() + IMMINENT_MS } ||
                ActiveAlarms.isRinging(old.id)) return@withSchedulingLock false
            val candidate = old.withSafeSoundMode().copy(enabled = true, updatedAt = System.currentTimeMillis())
            candidate.validateForSave()?.let { return@withSchedulingLock false }
            enableGroup(candidate.groupId)
            if (!scheduler.replaceAlarmUnderLock(candidate)) return@withSchedulingLock false
            try {
                alarmDao.update(candidate)
                true
            } catch (error: Exception) {
                runCatching { if (old.enabled) scheduler.replaceAlarmUnderLock(old) else scheduler.cancelAlarmUnderLock(old.id) }
                throw error
            }
        }

    /** Only retire an imported duplicate after a matching replacement is safely scheduled. */
    suspend fun retire(duplicateId: Long, keeperId: Long): Boolean =
        scheduler.withSchedulingLock {
            val old = alarmDao.getById(duplicateId) ?: return@withSchedulingLock false
            val keeper = alarmDao.getById(keeperId) ?: return@withSchedulingLock false
            if (old.id == keeper.id || old.groupId != keeper.groupId || old.hour != keeper.hour ||
                old.minute != keeper.minute || old.label.isNotBlank() ||
                !RomancecarAlarmSlots.isSilentOneTime(old) || !keeper.enabled ||
                ActiveAlarms.isRinging(old.id)) return@withSchedulingLock false
            val oldReservations = occurrenceDao.getScheduledForAlarm(old.id)
            if (oldReservations.any { it.snoozeCount > 0 }) return@withSchedulingLock false
            val now = System.currentTimeMillis()
            val replacements = occurrenceDao.getScheduledForAlarm(keeper.id).filter {
                it.snoozeCount == 0 && it.triggerAtMillis > now + IMMINENT_MS && scheduler.hasSystemReservation(it)
            }
            if (replacements.isEmpty()) return@withSchedulingLock false
            if (old.enabled && (oldReservations.isEmpty() || oldReservations.any { previous ->
                    previous.triggerAtMillis <= now + IMMINENT_MS || !scheduler.hasSystemReservation(previous) ||
                        replacements.none { kotlin.math.abs(it.triggerAtMillis - previous.triggerAtMillis) < SAME_RING_MS }
                })) return@withSchedulingLock false
            scheduler.cancelAlarmUnderLock(old.id)
            alarmDao.delete(old)
            true
        }

    /** Clean up only inactive imported copies; never cancel a pending reservation here. */
    suspend fun pruneInactive(groupIds: Set<Long>, managedIds: Set<Long>, protectedIds: Set<Long>): Set<Long> =
        scheduler.withSchedulingLock {
            database.withTransaction {
                val removed = mutableSetOf<Long>()
                val candidates = alarmDao.getAll().filter {
                    it.groupId in groupIds && RomancecarAlarmSlots.isSilentOneTime(it)
                }.groupBy { Triple(it.groupId, it.hour, it.minute) }
                for (matches in candidates.values.filter { it.size > 1 }) {
                    val ordered = matches.sortedWith(compareBy<AlarmItem> { it.createdAt }.thenBy { it.id })
                    val keeper = ordered.firstOrNull { it.id !in managedIds } ?: ordered.first()
                    for (duplicate in ordered) {
                        if (duplicate.id == keeper.id || duplicate.id !in managedIds ||
                            duplicate.id in protectedIds || duplicate.enabled ||
                            duplicate.label.isNotBlank() ||
                            ActiveAlarms.isRinging(duplicate.id) ||
                            occurrenceDao.getScheduledForAlarm(duplicate.id).isNotEmpty()) continue
                        alarmDao.delete(duplicate)
                        removed += duplicate.id
                    }
                }
                removed
            }
        }

    private companion object {
        /** A reservation this close to ringing is left alone. */
        const val IMMINENT_MS = 90_000L
        const val SAME_RING_MS = 60_000L
    }
}
