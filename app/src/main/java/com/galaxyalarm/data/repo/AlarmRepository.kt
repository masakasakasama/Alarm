package com.galaxyalarm.data.repo

import com.galaxyalarm.automation.RomancecarAlarmImporter
import com.galaxyalarm.data.dao.AlarmEventLogDao
import com.galaxyalarm.data.dao.AlarmGroupDao
import com.galaxyalarm.data.dao.AlarmItemDao
import com.galaxyalarm.data.dao.ScheduledOccurrenceDao
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.AlarmEventLog
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.entity.ScheduledOccurrence
import com.galaxyalarm.data.model.SILENT_GROUP_NAME
import com.galaxyalarm.data.model.isSilentGroup
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.model.Weekdays
import com.galaxyalarm.data.model.validateForSave
import com.galaxyalarm.ring.ActiveAlarms
import com.galaxyalarm.scheduler.AlarmScheduler
import com.galaxyalarm.scheduler.NextTriggerCalculator
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

data class AlarmSaveResult(
    val alarmId: Long,
    val scheduled: Boolean,
    val duplicateOf: Long? = null,
    val error: String? = null,
)

class AlarmRepository(
    private val database: AppDatabase,
    private val groupDao: AlarmGroupDao,
    private val alarmDao: AlarmItemDao,
    private val occurrenceDao: ScheduledOccurrenceDao,
    private val logDao: AlarmEventLogDao,
    private val scheduler: AlarmScheduler,
    private val manualOff: ManualOffStore = ManualOffStore(scheduler.context),
) {
    private val saveMutex = Mutex()
    private val importedSlots = ImportedSlotMaintenance(database, alarmDao, occurrenceDao, scheduler)

    /** 利用者の操作と自動同期を直列化する。両方取る場合は必ず saveMutex より先。 */
    private val userMutex = Mutex()

    /**
     * 自動同期はこの中で動かす。手動OFFの確認から予約までの間に、利用者の操作が割り込まない。
     * 中では利用者向けの操作(setAlarmEnabled 等)を呼ばず、ByAutomation 版を使うこと。
     */
    suspend fun <T> withoutUserChanges(block: suspend () -> T): T = userMutex.withLock { block() }

    fun isManuallyOff(
        groupIds: Set<Long>, groupName: String, hour: Int, minute: Int, sound: Boolean, ringAtMs: Long,
    ): Boolean = manualOff.contains(groupIds, groupName, hour, minute, sound, ringAtMs)
    fun observeGroups(): Flow<List<AlarmGroup>> = groupDao.observeAll()
    fun observeAlarms(): Flow<List<AlarmItem>> = alarmDao.observeAll()
    fun observeScheduled(): Flow<List<ScheduledOccurrence>> = occurrenceDao.observeScheduled()
    fun observeLogs() = logDao.observeRecent()

    suspend fun getGroups() = groupDao.getAll()
    suspend fun getVisibleGroups() = groupDao.getAll().filterNot { isDefaultGroupName(it.name) }
    suspend fun getAlarms() = alarmDao.getAll()
    suspend fun getAlarm(id: Long) = alarmDao.getById(id)
    suspend fun getGroup(id: Long) = groupDao.getById(id)
    suspend fun getAllScheduled() = occurrenceDao.getAllScheduled()
    suspend fun enabledCountInGroup(groupId: Long) = alarmDao.enabledCountInGroup(groupId)

    private fun ungroupedIds(groups: Collection<AlarmGroup>): Set<Long> =
        groups.filter { isDefaultGroupName(it.name) }.mapTo(mutableSetOf()) { it.id }

    /** An active automatic slot must not remain inside a disabled group. */
    suspend fun ensureGroupEnabledForActiveAlarm(alarmId: Long): Boolean = saveMutex.withLock {
        val alarm = alarmDao.getById(alarmId) ?: return@withLock false
        if (!alarm.enabled || groupDao.getById(alarm.groupId) == null) return@withLock false
        enableGroupForAlarm(alarm.groupId)
        true
    }
    suspend fun latestLog() = logDao.latest()
    fun hasSystemReservation(occurrence: ScheduledOccurrence) =
        scheduler.hasSystemReservation(occurrence)

    suspend fun addGroup(name: String): Long = database.withTransaction {
        appendGroup(name, getVisibleGroups())
    }

    suspend fun ensureSilentGroup(): Long = database.withTransaction {
        val groups = getVisibleGroups()
        groups.firstOrNull { it.name == SILENT_GROUP_NAME }?.id
            ?: groups.firstOrNull { isSilentGroup(it.name) }?.id
            ?: appendGroup(SILENT_GROUP_NAME, groups)
    }

    private suspend fun appendGroup(name: String, groups: List<AlarmGroup>): Long {
        val now = System.currentTimeMillis()
        groups.forEachIndexed { index, group -> groupDao.setSortOrder(group.id, index, now) }
        return groupDao.insert(AlarmGroup(name = name, sortOrder = groups.size))
    }

    suspend fun moveGroup(groupId: Long, moveUp: Boolean) = database.withTransaction {
        val groups = getVisibleGroups().toMutableList()
        val from = groups.indexOfFirst { it.id == groupId }
        if (from < 0) return@withTransaction
        val to = from + if (moveUp) -1 else 1
        if (to !in groups.indices) return@withTransaction
        groups.add(to, groups.removeAt(from))
        val now = System.currentTimeMillis()
        // Normalize duplicate/gapped sort orders left by imports or deletions.
        groups.forEachIndexed { index, group -> groupDao.setSortOrder(group.id, index, now) }
    }

    suspend fun renameGroup(group: AlarmGroup, name: String) {
        if (isDefaultGroupName(group.name)) return
        database.withTransaction {
            val current = groupDao.getById(group.id) ?: return@withTransaction
            groupDao.update(current.copy(name = name, updatedAt = System.currentTimeMillis()))
        }
    }

    suspend fun deleteGroup(group: AlarmGroup) {
        if (isDefaultGroupName(group.name)) return
        userMutex.withLock {
            alarmDao.getByGroup(group.id).forEach { rememberManualOff(it) }
            scheduler.withSchedulingLock {
                scheduler.cancelGroupUnderLock(group.id)
                groupDao.delete(group)
            }
        }
    }

    /**
     * グループONは各アラームのOS予約成功を確認してからDBをONにする。
     * 予約失敗したアラームはOFFのまま残し、画面だけONになる状態を作らない。
     */
    suspend fun setGroupEnabled(groupId: Long, enabled: Boolean): Boolean = userMutex.withLock { saveMutex.withLock {
        val group = groupDao.getById(groupId)
        if (group != null && isDefaultGroupName(group.name)) return true

        val now = System.currentTimeMillis()
        if (!enabled) {
            alarmDao.getByGroup(groupId).forEach { rememberManualOff(it) }
            scheduler.withSchedulingLock {
                scheduler.cancelGroupUnderLock(groupId)
                alarmDao.setEnabledForGroup(groupId, false, now)
                groupDao.setEnabled(groupId, false, now)
            }
            return true
        }
        manualOff.removeIf { it.groupId == groupId || it.groupName == group?.name }

        groupDao.setEnabled(groupId, true, now)
        var allScheduled = true
        alarmDao.getByGroup(groupId).forEach { alarm ->
            val candidate = alarm.copy(enabled = true, updatedAt = now)
            val scheduled = scheduler.replaceAlarm(candidate)
            if (scheduled) {
                alarmDao.setEnabled(alarm.id, true, now)
            } else {
                scheduler.cancelAlarm(alarm.id)
                alarmDao.setEnabled(alarm.id, false, now)
                allScheduled = false
            }
        }
        return allScheduled
    } }

    suspend fun ensureDefaultGroup(): Long {
        val groups = groupDao.getAll()
        val ungrouped = groups.firstOrNull { isDefaultGroupName(it.name) }
            ?: return groupDao.insert(AlarmGroup(name = DEFAULT_GROUP_NAME, enabled = true, sortOrder = Int.MIN_VALUE))
        if (!ungrouped.enabled || ungrouped.name != DEFAULT_GROUP_NAME) {
            groupDao.update(
                ungrouped.copy(
                    name = DEFAULT_GROUP_NAME,
                    enabled = true,
                    sortOrder = Int.MIN_VALUE,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        return ungrouped.id
    }

    suspend fun ensureImagePresetGroups(): Pair<Int, Int> {
        return saveMutex.withLock {
            database.withTransaction {
                val groupsByName = groupDao.getAll().associateBy { it.name }.toMutableMap()
                val ungroupedIds = ungroupedIds(groupsByName.values)
                val alarms = alarmDao.getAll().toMutableList()
                var insertedGroups = 0
                var insertedAlarms = 0

                IMAGE_PRESET_GROUPS.forEachIndexed { index, preset ->
                    val group = groupsByName[preset.name] ?: run {
                        val id = groupDao.insert(
                            AlarmGroup(name = preset.name, enabled = true, sortOrder = groupsByName.size + index)
                        )
                        insertedGroups += 1
                        groupDao.getById(id)!!.also { groupsByName[preset.name] = it }
                    }
                    preset.alarms.forEach { presetAlarm ->
                        val candidate = AlarmItem(
                            groupId = group.id,
                            label = presetAlarm.label,
                            hour = presetAlarm.hour,
                            minute = presetAlarm.minute,
                            enabled = false,
                            soundMode = presetAlarm.soundMode,
                            vibrationEnabled = true,
                        ).withSafeSoundMode()
                        if (findDuplicate(alarms, candidate, ungroupedIds, candidate.id) == null) {
                            val id = alarmDao.insert(candidate)
                            alarmDao.getById(id)?.let { alarms += it }
                            insertedAlarms += 1
                        }
                    }
                }
                insertedGroups to insertedAlarms
            }
        }
    }

    /**
     * ONで保存する場合は、OS予約成功を確認してから enabled=true を永続化する。
     * 既存アラームの予約失敗時は元データと元予約を保持する。新規作成の失敗時は仮行を削除する。
     */
    suspend fun saveAlarmChecked(item: AlarmItem): AlarmSaveResult = userMutex.withLock {
        // 同期が登録したアラームの時刻や音あり/音なしを変えたら、以後は利用者のものとして扱う。
        // 同期にOFFにさせず、その回を変更前の時刻・鳴り方で登録し直させない。
        val before = if (item.id > 0L) alarmDao.getById(item.id) else null
        val takenOver = before?.takeIf {
            (it.hour != item.hour || it.minute != item.minute || it.isAudible() != item.isAudible()) &&
                it.id in RomancecarAlarmImporter.managedAlarmIds(scheduler.context)
        }
        val replacedRing = takenOver?.let { manualOffEntry(it) }
        val result = saveAlarmByAutomation(item)
        if (item.enabled && result.scheduled) forgetManualOff(item)
        if (takenOver != null && result.scheduled) {
            replacedRing?.let(manualOff::add)
            RomancecarAlarmImporter.releaseOwnership(scheduler.context, takenOver.id)
        }
        result
    }

    /** 自動同期用の保存。手動OFFの記録を消さない。 */
    suspend fun saveAlarmByAutomation(item: AlarmItem): AlarmSaveResult = saveMutex.withLock {
        val normalized = item.withSafeSoundMode().copy(
            ringtoneUri = item.ringtoneUri?.takeIf(String::isNotBlank)
        )
        normalized.validateForSave()?.let { return@withLock AlarmSaveResult(item.id, false, error = it) }
        val now = System.currentTimeMillis()
        val ungroupedIds = ungroupedIds(groupDao.getAll())
        if (groupDao.getById(normalized.groupId) == null) {
            return@withLock AlarmSaveResult(item.id, false, error = "選択したグループが見つかりません。")
        }

        if (normalized.enabled) saveEnabled(item, normalized, ungroupedIds, now)
        else saveDisabled(item, normalized, ungroupedIds, now)
    }

    /** OFFでの保存。予約を取り消してから反映する。呼び出し側が saveMutex を持つ。 */
    private suspend fun saveDisabled(
        item: AlarmItem, normalized: AlarmItem, ungroupedIds: Set<Long>, now: Long,
    ): AlarmSaveResult {
        val preview = database.withTransaction {
            val current = if (normalized.id > 0L) alarmDao.getById(normalized.id) else null
            if (normalized.id > 0L && current == null) return@withTransaction SaveCheck.Invalid
            val duplicate = findDuplicate(alarmDao.getAll(), normalized, ungroupedIds, normalized.id)
            if (duplicate != null) return@withTransaction SaveCheck.Duplicate(duplicate.id)
            SaveCheck.Ready
        }
        when (preview) {
            is SaveCheck.Duplicate -> return AlarmSaveResult(item.id, false, duplicateOf = preview.id)
            SaveCheck.Invalid -> return AlarmSaveResult(item.id, false, error = "アラームが見つかりません。")
            else -> Unit
        }
        if (normalized.id > 0L) scheduler.cancelAlarm(normalized.id)
        val saved = database.withTransaction {
            val duplicate = findDuplicate(alarmDao.getAll(), normalized, ungroupedIds, normalized.id)
            if (duplicate != null) return@withTransaction SaveCheck.Duplicate(duplicate.id)
            val id = if (normalized.id == 0L) alarmDao.insert(normalized.copy(enabled = false))
            else {
                alarmDao.update(normalized.copy(enabled = false, updatedAt = now))
                normalized.id
            }
            SaveCheck.Saved(id)
        }
        return saved.toResult()
    }

    /** ONでの保存。OS予約が成功してから enabled=true にする。呼び出し側が saveMutex を持つ。 */
    private suspend fun saveEnabled(
        item: AlarmItem, normalized: AlarmItem, ungroupedIds: Set<Long>, now: Long,
    ): AlarmSaveResult {
        val current = if (normalized.id > 0L) alarmDao.getById(normalized.id) else null
        if (normalized.id > 0L && current == null) {
            return AlarmSaveResult(normalized.id, false, error = "編集対象のアラームが見つかりません。")
        }
        val candidate = normalized.copy(enabled = true, updatedAt = now)
        val checked = database.withTransaction {
            val duplicate = findDuplicate(alarmDao.getAll(), candidate, ungroupedIds, candidate.id)
            if (duplicate != null) return@withTransaction SaveCheck.Duplicate(duplicate.id)
            if (candidate.id == 0L) {
                // Reserve a unique row before scheduling; keep it OFF until the OS accepts it.
                SaveCheck.Staged(alarmDao.insert(candidate.copy(enabled = false)))
            } else {
                SaveCheck.Ready
            }
        }
        when (checked) {
            is SaveCheck.Duplicate -> return AlarmSaveResult(item.id, false, duplicateOf = checked.id)
            SaveCheck.Invalid -> return AlarmSaveResult(item.id, false, error = "編集対象のアラームが見つかりません。")
            else -> Unit
        }

        val id = when (checked) {
            is SaveCheck.Staged -> checked.id
            else -> candidate.id
        }
        val scheduledAlarm = candidate.copy(id = id)
        enableGroupForAlarm(scheduledAlarm.groupId)
        if (!scheduler.replaceAlarm(scheduledAlarm)) {
            if (checked is SaveCheck.Staged) {
                runCatching { scheduler.cancelAlarm(id) }
                database.withTransaction { alarmDao.getById(id)?.let { alarmDao.delete(it) } }
            }
            return AlarmSaveResult(if (checked is SaveCheck.Staged) 0L else id, false)
        }

        try {
            database.withTransaction { alarmDao.update(scheduledAlarm) }
            return AlarmSaveResult(id, true)
        } catch (error: Exception) {
            runCatching {
                if (current?.enabled == true) scheduler.replaceAlarm(current) else scheduler.cancelAlarm(id)
            }
            if (checked is SaveCheck.Staged) {
                database.withTransaction { alarmDao.getById(id)?.let { alarmDao.delete(it) } }
            }
            throw error
        }
    }

    private sealed interface SaveCheck {
        data object Ready : SaveCheck
        data class Staged(val id: Long) : SaveCheck
        data class Saved(val id: Long) : SaveCheck
        data class Duplicate(val id: Long) : SaveCheck
        data object Invalid : SaveCheck
    }

    private fun SaveCheck.toResult(): AlarmSaveResult = when (this) {
        is SaveCheck.Saved -> AlarmSaveResult(id, true)
        is SaveCheck.Duplicate -> AlarmSaveResult(0L, false, duplicateOf = id)
        SaveCheck.Invalid -> AlarmSaveResult(0L, false, error = "アラームが見つかりません。")
        else -> error("Unexpected save check result")
    }

    /**
     * Removes definitions that are identical apart from their current ON/OFF state.
     * An enabled alarm wins so an update never silently disables a working alarm.
     */
    suspend fun consolidateExactDuplicates(automationIds: Set<Long> = emptySet()): Int = saveMutex.withLock {
        val ungroupedIds = ungroupedIds(groupDao.getAll())
        val duplicates = alarmDao.getAll()
            .groupBy { it.definitionKey(ungroupedIds) }
            .values
            // Let the importer choose the original row before removing imported copies.
            .filter { matches -> matches.size > 1 && matches.none { it.id in automationIds } }
            .flatMap { matches ->
                val keeper = matches.sortedWith(
                    compareByDescending<AlarmItem> { it.enabled }.thenBy { it.id }
                ).first()
                matches.filter { it.id != keeper.id }
            }

        duplicates.forEach { scheduler.cancelAlarm(it.id) }
        database.withTransaction {
            duplicates.forEach { duplicate ->
                alarmDao.getById(duplicate.id)?.let { alarmDao.delete(it) }
            }
        }
        duplicates.size
    }

    /** Move one alarm and its pending reservations without replacing them. */
    suspend fun moveAlarmToGroup(alarmId: Long, targetId: Long): Boolean = saveMutex.withLock {
        scheduler.withSchedulingLock {
            database.withTransaction {
                val alarm = alarmDao.getById(alarmId) ?: return@withTransaction false
                val target = groupDao.getById(targetId) ?: return@withTransaction false
                val source = groupDao.getById(alarm.groupId) ?: return@withTransaction false
                if (alarm.groupId == targetId) return@withTransaction true
                if ((alarm.enabled || source.enabled) && !target.enabled) {
                    groupDao.setEnabled(targetId, true, System.currentTimeMillis())
                }
                alarmDao.update(alarm.copy(groupId = targetId))
                occurrenceDao.moveAlarmToGroup(alarmId, targetId)
                true
            }
        }
    }

    /** Merge the duplicate 8:31 groups without replacing OS reservations or snoozes. */
    suspend fun mergeRomancecar831Groups() = saveMutex.withLock {
        scheduler.withSchedulingLock { database.withTransaction {
            val groups = groupDao.getAll()
            val target = groups.firstOrNull { it.name == RomancecarAlarmImporter.SHORT_GROUP }
                ?: return@withTransaction
            val sources = groups.filter { it.name == RomancecarAlarmImporter.GROUP && it.id != target.id }
            if (sources.isEmpty()) return@withTransaction
            if (!target.enabled && sources.any { it.enabled }) {
                groupDao.setEnabled(target.id, true, System.currentTimeMillis())
            }
            for (source in sources) {
                alarmDao.moveGroup(source.id, target.id)
                occurrenceDao.moveGroup(source.id, target.id)
                groupDao.delete(source)
            }
        } }
    }

    suspend fun deleteAlarm(item: AlarmItem) = userMutex.withLock {
        alarmDao.getById(item.id)?.let { rememberManualOff(it) }
        scheduler.withSchedulingLock {
            scheduler.cancelAlarmUnderLock(item.id)
            alarmDao.delete(item)
        }
    }

    /** ONは予約成功後、OFFは予約取消成功後にDBへ反映する。 */
    suspend fun setAlarmEnabled(alarmId: Long, enabled: Boolean): Boolean = userMutex.withLock {
        saveMutex.withLock {
            alarmDao.getById(alarmId)?.let { if (enabled) forgetManualOff(it) else rememberManualOff(it) }
            setAlarmEnabledLocked(alarmId, enabled)
        }
    }

    /** 自動同期用のON/OFF。同期自身の解除は手動OFFとして記録しない。 */
    suspend fun setAlarmEnabledByAutomation(alarmId: Long, enabled: Boolean): Boolean = saveMutex.withLock {
        setAlarmEnabledLocked(alarmId, enabled)
    }

    /** これから鳴る予定のあるONの単発アラームだけ、その回を「手動で取り消した」と記録する。 */
    private suspend fun rememberManualOff(alarm: AlarmItem) {
        manualOffEntry(alarm)?.let(manualOff::add)
    }

    private suspend fun manualOffEntry(alarm: AlarmItem): ManualOffStore.Entry? {
        if (!alarm.enabled || Weekdays.isRepeating(alarm.weekdaysMask)) return null
        if (ActiveAlarms.isRinging(alarm.id)) return null
        val now = System.currentTimeMillis()
        val pending = occurrenceDao.getScheduledForAlarm(alarm.id)
        // スヌーズだけが残っている場合、その回はもう鳴った後なので、翌日分を止めない。
        val ringAt = pending.filter { it.snoozeCount == 0 && it.triggerAtMillis > now }
            .minOfOrNull { it.triggerAtMillis }
            ?: if (pending.any { it.snoozeCount > 0 }) return null
            else NextTriggerCalculator.nextTrigger(alarm.hour, alarm.minute, alarm.weekdaysMask)
        val group = groupDao.getById(alarm.groupId) ?: return null
        return ManualOffStore.Entry(
            group.id, group.name, alarm.hour, alarm.minute, alarm.soundMode == SoundMode.SOUND, ringAt,
        )
    }

    private suspend fun forgetManualOff(alarm: AlarmItem) {
        val name = groupDao.getById(alarm.groupId)?.name
        val sound = alarm.withSafeSoundMode().soundMode == SoundMode.SOUND
        manualOff.removeIf {
            (it.groupId == alarm.groupId || it.groupName == name) &&
                it.hour == alarm.hour && it.minute == alarm.minute && it.sound == sound
        }
    }

    /** Reuse a user's silent slot even if a previously imported duplicate exists. */
    suspend fun activateExistingSilentSlot(alarmId: Long): Boolean =
        saveMutex.withLock { importedSlots.activate(alarmId) { enableGroupForAlarm(it) } }

    /** Only retire an imported duplicate after a matching replacement is safely scheduled. */
    suspend fun retireImportedDuplicate(duplicateId: Long, keeperId: Long): Boolean =
        saveMutex.withLock { importedSlots.retire(duplicateId, keeperId) }

    /** Clean up only inactive imported copies; never cancel a pending reservation here. */
    suspend fun pruneInactiveImportedDuplicates(groupIds: Set<Long>, managedIds: Set<Long>,
        protectedIds: Set<Long>): Set<Long> =
        saveMutex.withLock { importedSlots.pruneInactive(groupIds, managedIds, protectedIds) }

    private suspend fun setAlarmEnabledLocked(alarmId: Long, enabled: Boolean): Boolean {
        val alarm = alarmDao.getById(alarmId) ?: return false
        val now = System.currentTimeMillis()

        if (!enabled) {
            // OS予約の取消とDBのOFFの間に再予約が走ると、OFFなのに予約が残る。
            scheduler.withSchedulingLock {
                scheduler.cancelAlarmUnderLock(alarmId)
                alarmDao.setEnabled(alarmId, false, now)
            }
            return true
        }

        enableGroupForAlarm(alarm.groupId)
        val candidate = alarm.copy(enabled = true, updatedAt = now)
        val scheduled = scheduler.replaceAlarm(candidate)
        if (!scheduled) return false

        return try {
            alarmDao.setEnabled(alarmId, true, now)
            true
        } catch (error: Exception) {
            runCatching { scheduler.cancelAlarm(alarmId) }
            throw error
        }
    }

    suspend fun log(log: AlarmEventLog) { logDao.insert(log) }

    suspend fun rescheduleAll(reason: String) {
        enableGroupsForEnabledAlarms()
        scheduler.rescheduleAll(reason)
    }

    suspend fun recalculateRegularAlarms(reason: String) {
        enableGroupsForEnabledAlarms()
        scheduler.recalculateRegularAlarms(reason)
    }

    suspend fun exportBackupJson(): String = AlarmBackupJson.encode(groupDao.getAll(), alarmDao.getAll())

    suspend fun mergeBackupJson(jsonText: String): Pair<Int, Int> = saveMutex.withLock {
        val json = JSONObject(jsonText)
        val groupsJson = json.optJSONArray("groups") ?: JSONArray()
        val alarmsJson = json.optJSONArray("alarms") ?: JSONArray()
        val imported = database.withTransaction {
            val groupIdMap = mutableMapOf<Long, Long>()
            var insertedGroups = 0
            val groupsByName = groupDao.getAll().associateBy { it.name }.toMutableMap()

            // Resolve the short 8:31 name first, regardless of backup ordering.
            val groupIndices = (0 until groupsJson.length()).sortedBy {
                if (groupsJson.getJSONObject(it).optString("name") == RomancecarAlarmImporter.SHORT_GROUP) 0 else 1
            }
            for (i in groupIndices) {
                val groupJson = groupsJson.getJSONObject(i)
                val oldId = groupJson.optLong("localId", 0L)
                val name = groupJson.optString("name").ifBlank { DEFAULT_GROUP_NAME }
                if (isDefaultGroupName(name)) {
                    groupIdMap[oldId] = ensureDefaultGroup()
                    continue
                }
                val local = (if (name == RomancecarAlarmImporter.GROUP) {
                    groupsByName[RomancecarAlarmImporter.SHORT_GROUP]
                } else null) ?: groupsByName[name] ?: run {
                    val id = groupDao.insert(
                        AlarmGroup(
                            name = name,
                            enabled = groupJson.optBoolean("enabled", true),
                            sortOrder = groupJson.optInt("sortOrder", groupsByName.size)
                        )
                    )
                    insertedGroups += 1
                    groupDao.getById(id)!!.also { groupsByName[name] = it }
                }
                groupsByName[name] = local
                groupIdMap[oldId] = local.id
            }

            val ungroupedIds = ungroupedIds(groupDao.getAll())
            val existingAlarms = alarmDao.getAll().toMutableList()
            val pendingScheduleIds = mutableListOf<Long>()
            var insertedAlarms = 0
            for (i in 0 until alarmsJson.length()) {
                val alarmJson = alarmsJson.getJSONObject(i)
                val groupName = alarmJson.optString("groupName").ifBlank { DEFAULT_GROUP_NAME }
                val groupId = groupIdMap[alarmJson.optLong("groupLocalId", 0L)]
                    ?: groupsByName[groupName]?.id
                    ?: ensureDefaultGroup()
                val item = AlarmBackupJson.decodeAlarm(alarmJson, groupId)
                item.validateForSave()?.let { throw IllegalArgumentException("バックアップの設定が不正です: $it") }
                if (findDuplicate(existingAlarms, item, ungroupedIds, item.id) != null) continue

                val id = alarmDao.insert(item.copy(enabled = false))
                alarmDao.getById(id)?.let { existingAlarms += it.copy(enabled = item.enabled) }
                if (item.enabled) pendingScheduleIds += id
                insertedAlarms += 1
            }
            ImportResult(insertedGroups, insertedAlarms, pendingScheduleIds)
        }
        imported.pendingScheduleIds.forEach { setAlarmEnabledLocked(it, true) }
        rescheduleAll("github-backup-restore")
        imported.insertedGroups to imported.insertedAlarms
    }.also { mergeRomancecar831Groups() }

    private suspend fun enableGroupsForEnabledAlarms() {
        val groups = groupDao.getAll().associateBy { it.id }
        val enabledGroupIds = alarmDao.getAll().filter { it.enabled }.map { it.groupId }.toSet()
        val now = System.currentTimeMillis()
        enabledGroupIds.forEach { groupId ->
            val group = groups[groupId] ?: return@forEach
            if (!group.enabled || isDefaultGroupName(group.name)) {
                groupDao.setEnabled(group.id, true, now)
            }
        }
    }

    private suspend fun enableGroupForAlarm(groupId: Long) {
        val group = groupDao.getById(groupId) ?: return
        if (!group.enabled || isDefaultGroupName(group.name)) {
            groupDao.setEnabled(group.id, true, System.currentTimeMillis())
        }
    }

    private data class ImportResult(val insertedGroups: Int, val insertedAlarms: Int, val pendingScheduleIds: List<Long>)

    companion object {
        const val DEFAULT_GROUP_NAME = "グループなし"
        private val LEGACY_DEFAULT_GROUP_NAMES = setOf(
            DEFAULT_GROUP_NAME,
            "既定グループ",
            "デフォルト",
            "Default",
            "譌｢螳壹げ繝ｫ繝ｼ繝・",
            "繝・ヵ繧ｩ繝ｫ繝・",
            "隴鯉ｽ｢陞ｳ螢ｹ縺堤ｹ晢ｽｫ郢晢ｽｼ郢昴・"
        )

        fun isDefaultGroupName(name: String): Boolean = name in LEGACY_DEFAULT_GROUP_NAMES
    }
}
