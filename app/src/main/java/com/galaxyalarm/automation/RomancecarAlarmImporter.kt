package com.galaxyalarm.automation

import android.content.Context
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.AlarmApplication
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.entity.ScheduledOccurrence
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.model.VibrationPattern
import com.galaxyalarm.widget.NextAlarmWidgetProvider
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** A booking can change without creating a second visible alarm at the same HH:mm. */
object RomancecarAlarmImporter {
    const val GROUP = "ロマンスカー 8:31発"
    const val SHORT_GROUP = "ロマ 8:31発"
    const val PREVIOUS_GROUP = "音無し"
    const val LEGACY_GROUP = "ロマンスカー（自動）"
    private const val PREFS = "romancecar_alarm_slots"
    private const val MANAGED = "managed_ids"
    private const val POINT_ACKS = "point_acks"
    private const val DELETE_ACKS = "delete_acks"
    private const val MANUAL_SKIPS = "manual_skips"
    private const val HOTEL_MANAGED = "hotel_managed_ids"
    private const val HOTEL_TRAIN_SHARED = "hotel_train_shared_ids"
    private const val EVENING_MIGRATED = "move_existing_evening_slots_v228"
    private val importMutex = Mutex()

    /**
     * "kind|ringAtMs" of every audible point alarm that the last successful sync found armed with the OS.
     * The worker reports these to the feed, which mails a confirmation, so the sender can verify the alarm.
     */
    fun pointAcks(context: Context): List<String> = runCatching {
        val raw = JSONArray(context.getSharedPreferences(PREFS, 0).getString(POINT_ACKS, "[]") ?: "[]")
        (0 until raw.length()).map { raw.getString(it) }
    }.getOrDefault(emptyList())

    /**
     * "kind|atMs|result" for every deletion the last direct sync processed ([DeletionResult]). The worker
     * reports these to the feed, which mails one confirmation per deletion.
     */
    fun deleteAcks(context: Context): List<String> = runCatching {
        val raw = JSONArray(context.getSharedPreferences(PREFS, 0).getString(DELETE_ACKS, "[]") ?: "[]")
        (0 until raw.length()).map { raw.getString(it) }
    }.getOrDefault(emptyList())

    fun managedAlarmIds(context: Context): Set<Long> = context.getSharedPreferences(PREFS, 0)
        .getStringSet(MANAGED, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    /**
     * The user repurposed this alarm: from now on the sync neither moves it nor switches it off.
     * Call only while holding the repository's user lock, so a running sync cannot write it back.
     */
    fun releaseOwnership(context: Context, alarmId: Long) {
        val prefs = context.getSharedPreferences(PREFS, 0)
        val editor = prefs.edit()
        for (key in listOf(MANAGED, HOTEL_MANAGED, HOTEL_TRAIN_SHARED)) {
            val ids = prefs.getStringSet(key, emptySet()).orEmpty()
            if (alarmId.toString() in ids) editor.putStringSet(key, ids - alarmId.toString())
        }
        editor.commit()
    }

    data class Event(
        val atMs: Long,
        val station: String,
        val departure: Boolean = false,
        val trainDepartureMs: Long? = if (departure) atMs else null,
        /** True for every self-addressed point event (deadline / wake / important / notice). */
        val hotelDeadline: Boolean = false,
        val kind: PointKind = PointKind.DEADLINE,
        val kindFallback: Boolean = false,
    ) {
        /** Audible point events are handled apart from the silent train/hotel routing. */
        val isSoundPoint: Boolean get() = hotelDeadline && kind.sound
        val maxFutureMs: Long get() = if (hotelDeadline) kind.maxFutureMs else RomancecarAutomation.MAX_FUTURE_MS
    }

    /**
     * An explicit [ALARM-DELETE] order from the feed: switch off the point alarm that would ring at
     * [atMs] - 3 min for any of [kinds]. It never creates or enables anything.
     */
    data class Deletion(val atMs: Long, val token: String, val kinds: Set<PointKind>) {
        val ringAtMs: Long get() = atMs - 180_000L
    }

    /** Enabled one-time alarms of the deletion's groups that the OS will fire exactly at its instant. */
    private fun deletionTargets(
        deletion: Deletion, groups: List<AlarmGroup>, alarms: List<AlarmItem>, scheduled: List<ScheduledOccurrence>,
    ): List<AlarmItem> {
        val slot = clockOf(deletion.ringAtMs)
        val names = deletion.kinds.mapTo(mutableSetOf()) { it.groupName }
        val groupIds = groups.filter { it.name in names }.mapTo(mutableSetOf()) { it.id }
        return alarms.filter { alarm ->
            alarm.enabled && alarm.groupId in groupIds && alarm.weekdaysMask == 0 &&
                alarm.hour == slot.first && alarm.minute == slot.second &&
                scheduled.any {
                    it.alarmId == alarm.id && it.snoozeCount == 0 &&
                        kotlin.math.abs(it.triggerAtMillis - deletion.ringAtMs) < 60_000L
                }
        }
    }

    private val groupPattern = Regex("^(?:ロマ|ロマンスカー)\\s*(\\d{1,2})[:：](\\d{2})発$")

    private fun clockOf(timestamp: Long): Pair<Int, Int> =
        Calendar.getInstance().apply { timeInMillis = timestamp }
            .let { it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE) }

    /** The reusable audible one-time slot of an audible point group. */
    private fun soundSlotAlarm(alarms: List<AlarmItem>, groupId: Long, slot: Pair<Int, Int>): AlarmItem? =
        alarms.filter {
            it.groupId == groupId && it.hour == slot.first && it.minute == slot.second &&
                it.weekdaysMask == 0 && it.soundMode == SoundMode.SOUND
        }.sortedWith(compareByDescending<AlarmItem> { it.enabled }.thenBy { it.id }).firstOrNull()

    private fun departureTime(timestamp: Long): Pair<Int, Int> =
        Calendar.getInstance(TimeZone.getTimeZone("Asia/Tokyo")).apply { timeInMillis = timestamp }
            .let { it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE) }

    private fun groupDeparture(name: String): Pair<Int, Int>? {
        val match = groupPattern.matchEntire(name) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        return (hour to minute).takeIf { hour in 0..23 && minute in 0..59 }
    }

    private fun autoCreatesDepartureGroup(departure: Pair<Int, Int>?): Boolean =
        departure == (8 to 11) || departure == (8 to 31)

    suspend fun sync(app: AlarmApplication, events: List<Event>, deletions: List<Deletion> = emptyList()): Boolean {
        val ok = sync(app, app.container.repository, events, deletions = deletions)
        if (ok) NextAlarmWidgetProvider.refresh(app)
        return ok
    }

    internal suspend fun sync(context: Context, repository: AlarmRepository, events: List<Event>,
        now: Long = System.currentTimeMillis(), deletions: List<Deletion> = emptyList()): Boolean =
        importMutex.withLock { reconcile(context, repository, events, "direct", now, deletions) }

    /** MacroDroid supplies one event at a time; retain its other upcoming arrivals. */
    suspend fun import(
        app: AlarmApplication, arrivalMs: Long, station: String, departure: Boolean = false,
    ): Boolean = importMutex.withLock {
        if (station.length > 100 || station.isBlank()) return@withLock false
        val previous = readEvents(app, "bridge").filterNot {
            val code = RomancecarAutomation.bookingCode(station)
            it.departure == departure && if (code != null) {
                RomancecarAutomation.bookingCode(it.station) == code
            } else it.station == station && it.atMs == arrivalMs
        }
        val ok = reconcile(app, app.container.repository, previous + Event(arrivalMs, station, departure), "bridge")
        if (ok) NextAlarmWidgetProvider.refresh(app)
        ok
    }

    private fun readEvents(app: Context, source: String): List<Event> {
        val raw = app.getSharedPreferences(PREFS, 0).getString(source, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { index ->
                val entry = array.getJSONArray(index)
                val at = entry.getLong(0)
                val isDeparture = entry.getBoolean(2)
                Event(at, entry.getString(1), isDeparture,
                    entry.optLong(3, 0L).takeIf { it > 0L } ?: at.takeIf { isDeparture },
                    entry.optBoolean(4, false),
                    PointKind.fromToken(entry.optString(5, "")) ?: PointKind.DEADLINE,
                    entry.optBoolean(6, false))
            }
        }.getOrDefault(emptyList())
    }

    suspend fun migrate(app: AlarmApplication) = importMutex.withLock { migrateLocked(app, app.container.repository) }

    private suspend fun migrateLocked(context: Context, repository: AlarmRepository) {
        repository.mergeRomancecar831Groups()
        val prefs = context.getSharedPreferences(PREFS, 0)
        val managed = managedAlarmIds(context)
        val protected = (prefs.getStringSet(HOTEL_MANAGED, emptySet()).orEmpty() +
            prefs.getStringSet(HOTEL_TRAIN_SHARED, emptySet()).orEmpty()).mapNotNull { it.toLongOrNull() }.toSet()
        val departureGroups = repository.getGroups().filter { groupDeparture(it.name) != null }
            .mapTo(mutableSetOf()) { it.id }
        val removed = repository.pruneInactiveImportedDuplicates(departureGroups, managed, protected)
        if (removed.isNotEmpty()) {
            check(prefs.edit().putStringSet(MANAGED, (managed - removed).mapTo(mutableSetOf()) { it.toString() }).commit())
        }
        if (prefs.getBoolean(EVENING_MIGRATED, false)) return
        val groups = repository.getGroups()
        val morningIds = groups.filter { it.name == SHORT_GROUP || it.name == GROUP }.mapTo(mutableSetOf()) { it.id }
        // These previously misplaced evening slots were explicitly requested to move.
        val eveningSlots = setOf(19 to 40, 20 to 23, 20 to 39, 21 to 23)
        val misplaced = repository.getAlarms().filter {
            it.groupId in morningIds && (it.hour to it.minute) in eveningSlots &&
                RomancecarAlarmSlots.isSilentOneTime(it)
        }
        if (misplaced.isNotEmpty()) {
            val target = groups.firstOrNull { it.name == PREVIOUS_GROUP }?.id ?: repository.addGroup(PREVIOUS_GROUP)
            for (alarm in misplaced) check(repository.moveAlarmToGroup(alarm.id, target))
        }
        check(prefs.edit().putBoolean(EVENING_MIGRATED, true).commit())
    }

    /** Ring times this sync left unregistered because the user turned them off or deleted them. */
    fun manualSkips(context: Context): List<Long> =
        context.getSharedPreferences(PREFS, 0).getStringSet(MANUAL_SKIPS, emptySet()).orEmpty()
            .mapNotNull { it.toLongOrNull() }.sorted()

    private suspend fun reconcile(
        app: Context, repository: AlarmRepository, events: List<Event>, source: String,
        now: Long = System.currentTimeMillis(), deletions: List<Deletion> = emptyList(),
    ): Boolean = repository.withoutUserChanges {
        reconcileWhileUserWaits(app, repository, events, source, now, deletions)
    }

    private suspend fun reconcileWhileUserWaits(
        app: Context, repository: AlarmRepository, events: List<Event>, source: String,
        now: Long, deletions: List<Deletion>,
    ): Boolean {
        if (events.size > 240 || events.any { it.station.isBlank() || it.station.length > 100 }) return false
        if (deletions.size > 60) return false
        migrateLocked(app, repository)
        // Deletions that still lie ahead, and which of them had an armed alarm before this sync touched anything
        // (the ordinary drop-out below may already switch some off; that still counts as "disabled").
        val pendingDeletions = deletions.filter { it.ringAtMs > now }.distinctBy { it.token to it.atMs }
        val armedBeforeDeletion = if (pendingDeletions.isEmpty()) emptyMap() else {
            val startGroups = repository.getGroups()
            val startAlarms = repository.getAlarms()
            val startScheduled = repository.getAllScheduled()
            pendingDeletions.associateWith { deletionTargets(it, startGroups, startAlarms, startScheduled).isNotEmpty() }
        }
        val prefs = app.getSharedPreferences(PREFS, 0)
        val other = readEvents(app, if (source == "direct") "bridge" else "direct")
        val allUpcoming = (events + other).filter { it.atMs > now && it.atMs <= now + 45L * 24 * 60 * 60_000 }
        val soundPoints = allUpcoming.filter { it.isSoundPoint }
        val upcoming = allUpcoming.filterNot { it.isSoundPoint }
        val groups = repository.getGroups().toMutableList()
        fun findTrainGroup(departure: Pair<Int, Int>) =
            groups.filter { groupDeparture(it.name) == departure }
                .minByOrNull { if (it.name.startsWith("ロマ ")) 0 else 1 }
                ?: if (autoCreatesDepartureGroup(departure)) null
                else groups.firstOrNull { it.name == PREVIOUS_GROUP }

        val automationGroupIds = groups.filter {
            groupDeparture(it.name) != null || it.name == PREVIOUS_GROUP || it.name == LEGACY_GROUP
        }.mapTo(mutableSetOf()) { it.id }
        val managed = prefs.getStringSet(MANAGED, emptySet()).orEmpty()
            .mapNotNull { it.toLongOrNull() }.toMutableSet()
        val originallyManaged = managed.toSet()
        val hotelManaged = prefs.getStringSet(HOTEL_MANAGED, emptySet()).orEmpty()
            .mapNotNull { it.toLongOrNull() }.toMutableSet()
        val hotelTrainShared = prefs.getStringSet(HOTEL_TRAIN_SHARED, emptySet()).orEmpty()
            .mapNotNull { it.toLongOrNull() }.toMutableSet()
        fun persistOwnership(): Boolean = prefs.edit()
            .putStringSet(MANAGED, managed.mapTo(mutableSetOf()) { it.toString() })
            .putStringSet(HOTEL_MANAGED, hotelManaged.mapTo(mutableSetOf()) { it.toString() })
            .putStringSet(HOTEL_TRAIN_SHARED, hotelTrainShared.mapTo(mutableSetOf()) { it.toString() }).commit()
        fun trackHotel(id: Long, isHotel: Boolean, newlyManaged: Boolean = false): Boolean {
            var changed = false
            if (isHotel && newlyManaged) changed = hotelManaged.add(id)
            if (!isHotel && id in hotelManaged) changed = hotelTrainShared.add(id) || changed
            return !changed || persistOwnership()
        }
        val activeIds = mutableSetOf<Long>()
        val activeSlotGroups = mutableMapOf<Pair<Int, Int>, MutableSet<Long>>()
        // Older cached arrival-only events have no departure. Only pair them when
        // their confirmation code identifies exactly one departure; never guess.
        fun trainDeparture(event: Event): Long? {
            if (event.hotelDeadline) return null
            event.trainDepartureMs?.let { return it }
            val code = RomancecarAutomation.bookingCode(event.station) ?: return null
            return upcoming.filter { it.departure && RomancecarAutomation.bookingCode(it.station) == code }
                .map { it.atMs }.distinct().singleOrNull()
        }
        val slots = upcoming.groupBy { event ->
            val departure = trainDeparture(event)?.let(::departureTime)
            val alarmTime = Calendar.getInstance().apply { timeInMillis = event.atMs - 180_000L }
                .let { it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE) }
            Triple(event.hotelDeadline, departure, alarmTime)
        }
        val routesPerSlot = slots.keys.groupingBy { it.third }.eachCount()
        val skippedByUser = sortedSetOf<Long>()
        for ((routeAndSlot, trips) in slots) {
            val (hotel, departure, slot) = routeAndSlot
            val existing = when {
                hotel -> groups.firstOrNull { it.name == PREVIOUS_GROUP }
                departure == null -> groups.firstOrNull { it.name == LEGACY_GROUP }
                else -> findTrainGroup(departure)
            }
            val groupName = existing?.name ?: when {
                hotel -> PREVIOUS_GROUP
                departure == null -> LEGACY_GROUP
                autoCreatesDepartureGroup(departure) ->
                    "ロマ ${departure.first}:${departure.second.toString().padStart(2, '0')}発"
                else -> PREVIOUS_GROUP
            }
            val ringAt = trips.firstNotNullOfOrNull {
                RomancecarAutomation.alarmTimestamp(it.atMs, now, it.maxFutureMs)
            }
            // Do not bring back a group the user deleted only to skip it.
            if (existing == null && ringAt != null &&
                repository.isManuallyOff(emptySet(), groupName, slot.first, slot.second, false, ringAt)) {
                skippedByUser += ringAt
                continue
            }
            val groupId = existing?.id ?: repository.addGroup(groupName).also { id ->
                repository.getGroup(id)?.let { groups.add(it) }
                automationGroupIds.add(id)
            }
            val alarms = repository.getAlarms()
            val sameSlots = alarms.filter {
                it.groupId == groupId && it.hour == slot.first && it.minute == slot.second &&
                    RomancecarAlarmSlots.isSilentOneTime(it)
            }
            val existingManual = if (hotel) null else {
                val ordered = sameSlots.sortedWith(compareBy<AlarmItem> { it.createdAt }.thenBy { it.id })
                ordered.firstOrNull { it.id !in originallyManaged }
                    ?: ordered.firstOrNull().takeIf { ordered.size > 1 && ordered.all { it.id in originallyManaged } }
            }
            val current = existingManual ?: RomancecarAlarmSlots.select(alarms, groupId, slot.first, slot.second)
                ?: alarms.filter {
                    routesPerSlot[slot] == 1 && it.id !in activeIds &&
                        it.id in managed && it.groupId in automationGroupIds &&
                        it.hour == slot.first && it.minute == slot.second &&
                        RomancecarAlarmSlots.isSilentOneTime(it)
                }.sortedWith(compareByDescending<AlarmItem> { it.enabled }.thenBy { it.id }).firstOrNull()
            // Keep an already scheduled alarm during its final minute and while it is ringing.
            if (trips.none { RomancecarAutomation.alarmTimestamp(it.atMs, now, it.maxFutureMs) != null }) {
                if (trips.any { it.atMs - 180_000L <= now + 60_000L }) {
                    alarms.filter {
                        it.enabled && it.hour == slot.first && it.minute == slot.second &&
                            (it.groupId == groupId || it.id in managed && it.groupId in automationGroupIds) &&
                            RomancecarAlarmSlots.isSilentOneTime(it)
                    }.forEach { activeIds += it.id }
                }
                continue
            }
            activeSlotGroups.getOrPut(slot) { mutableSetOf() }.add(groupId)
            if (current != null && current.id in managed && current.groupId != groupId &&
                current.enabled && current.vibrationEnabled) {
                if (!repository.moveAlarmToGroup(current.id, groupId)) return false
                activeIds += current.id
                if (!trackHotel(current.id, hotel)) return false
                continue
            }
            if (current?.groupId == groupId && current.enabled && current.vibrationEnabled) {
                if (!repository.ensureGroupEnabledForActiveAlarm(current.id)) return false
                if (existingManual != null && repository.getAllScheduled().none {
                        it.alarmId == current.id && it.snoozeCount == 0 &&
                            it.triggerAtMillis > System.currentTimeMillis() && repository.hasSystemReservation(it)
                    } && !repository.activateExistingSilentSlot(current.id)) return false
                activeIds += current.id
                if (!trackHotel(current.id, hotel)) return false
                if (existingManual != null) {
                    for (duplicate in sameSlots.filter { it.id in originallyManaged && it.id !in activeIds &&
                        it.id !in hotelManaged && it.id !in hotelTrainShared && it.label.isBlank() }) {
                        if (repository.retireImportedDuplicate(duplicate.id, current.id)) managed.remove(duplicate.id)
                        else activeIds += duplicate.id
                    }
                }
                continue
            }
            if (current?.enabled != true && ringAt != null && repository.isManuallyOff(
                    setOfNotNull(groupId, current?.groupId), groupName, slot.first, slot.second, false, ringAt)) {
                // Arm nothing for this ring, and leave any other alarm of the slot that is still on as it is.
                alarms.filter {
                    it.enabled && it.groupId == groupId && it.hour == slot.first && it.minute == slot.second &&
                        RomancecarAlarmSlots.isSilentOneTime(it)
                }.forEach { activeIds += it.id }
                skippedByUser += ringAt
                continue
            }
            val alarm = current?.copy(
                groupId = groupId,
                enabled = true,
                vibrationEnabled = true,
                soundMode = SoundMode.VIBRATE_ONLY,
            )
                ?: AlarmItem(
                    groupId = groupId, label = "", hour = slot.first, minute = slot.second,
                    weekdaysMask = 0, enabled = true, soundMode = SoundMode.VIBRATE_ONLY,
                    vibrationEnabled = true, vibrationPattern = VibrationPattern.LONG,
                    snoozeEnabled = false, maxSnoozeCount = 0, autoStopMinutes = 2,
                )
            val id = if (existingManual != null) {
                if (!repository.activateExistingSilentSlot(existingManual.id)) return false
                existingManual.id
            } else {
                val result = repository.saveAlarmByAutomation(alarm)
                if (result.scheduled) result.alarmId else result.duplicateOf?.takeIf {
                    repository.setAlarmEnabledByAutomation(it, true)
                } ?: return false
            }
            activeIds += id
            if (existingManual != null) {
                for (duplicate in sameSlots.filter { it.id in originallyManaged && it.id !in activeIds &&
                    it.id !in hotelManaged && it.id !in hotelTrainShared && it.label.isBlank() }) {
                    if (repository.retireImportedDuplicate(duplicate.id, id)) managed.remove(duplicate.id)
                    else activeIds += duplicate.id
                }
            }
            // An alarm that was already manually enabled is never claimed or disabled by this sync.
            val newlyManaged = current?.enabled != true && id !in managed
            if (current?.enabled != true) managed += id
            if (!trackHotel(id, hotel, newlyManaged)) return false
            if (!persistOwnership()) return false
        }
        // Audible point events (起床 / 重要): never routed through the silent logic above. One reusable
        // one-time SOUND alarm per kind and clock slot, found by group + HH:mm. Armed up to 23 h ahead.
        val soundActive = mutableSetOf<Long>()
        val pointAcks = sortedSetOf<String>()
        fun ack(kind: PointKind, trips: List<Event>) = trips
            .filter { RomancecarAutomation.alarmTimestamp(it.atMs, now, kind.maxFutureMs) != null }
            .forEach { pointAcks += "${kind.token}|${it.atMs - 180_000L}" }
        val ringingIds = com.galaxyalarm.ring.ActiveAlarms.stack.value.mapTo(mutableSetOf()) { it.alarmId }
        for ((slotKey, trips) in soundPoints.groupBy { it.kind to clockOf(it.atMs - 180_000L) }) {
            val (kind, slot) = slotKey
            val due = trips.any { RomancecarAutomation.alarmTimestamp(it.atMs, now, kind.maxFutureMs) != null }
            val known = groups.firstOrNull { it.name == kind.groupName }
            if (!due) {
                // Keep an armed alarm through its final minute and while it rings.
                if (known != null && trips.any { it.atMs - 180_000L <= now + 60_000L }) {
                    soundSlotAlarm(repository.getAlarms(), known.id, slot)?.let { soundActive += it.id }
                }
                continue
            }
            val ringAt = trips.firstNotNullOfOrNull {
                RomancecarAutomation.alarmTimestamp(it.atMs, now, kind.maxFutureMs)
            } ?: continue
            if (known == null &&
                repository.isManuallyOff(emptySet(), kind.groupName, slot.first, slot.second, true, ringAt)) {
                skippedByUser += ringAt
                continue
            }
            val groupId = known?.id ?: repository.addGroup(kind.groupName).also { id ->
                repository.getGroup(id)?.let { groups.add(it) }
            }
            val current = soundSlotAlarm(repository.getAlarms(), groupId, slot)
            val pending = current?.let { alarm -> repository.getAllScheduled().filter { it.alarmId == alarm.id } }.orEmpty()
            if (current != null && current.enabled) {
                val armed = pending.any {
                    it.snoozeCount == 0 && it.triggerAtMillis > now && repository.hasSystemReservation(it)
                }
                if (armed || current.id in ringingIds || pending.any { it.snoozeCount > 0 }) {
                    if (!repository.ensureGroupEnabledForActiveAlarm(current.id)) return false
                    soundActive += current.id
                    if (armed) ack(kind, trips)
                    continue
                }
            }
            if (current?.enabled != true &&
                repository.isManuallyOff(setOf(groupId), kind.groupName, slot.first, slot.second, true, ringAt)) {
                skippedByUser += ringAt
                continue
            }
            val id = if (current != null) {
                if (!repository.setAlarmEnabledByAutomation(current.id, true)) return false
                current.id
            } else {
                val result = repository.saveAlarmByAutomation(AlarmItem(
                    groupId = groupId, label = "", hour = slot.first, minute = slot.second,
                    weekdaysMask = 0, enabled = true, soundMode = SoundMode.SOUND, vibrationEnabled = true,
                    vibrationPattern = VibrationPattern.LONG, snoozeEnabled = kind.snooze,
                    maxSnoozeCount = if (kind.snooze) 3 else 0, autoStopMinutes = 5,
                ))
                if (result.scheduled) result.alarmId else result.duplicateOf?.takeIf {
                    repository.setAlarmEnabledByAutomation(it, true)
                } ?: return false
            }
            soundActive += id
            ack(kind, trips)
            // An alarm the user already had switched on is never claimed or later disabled by this sync.
            if (current?.enabled != true) managed += id
            if (!persistOwnership()) return false
        }
        // Withdraw an audible alarm only while it is still waiting (its mail was removed before it was due).
        // Never touch one that is due, ringing or snoozing: the feed drops an entry minutes after it rings.
        val soundGroupIds = groups.filter { it.name in PointKind.soundGroupNames }.mapTo(mutableSetOf()) { it.id }
        for (id in managed - activeIds - soundActive) {
            val alarm = repository.getAlarm(id) ?: continue
            if (alarm.groupId !in soundGroupIds || alarm.weekdaysMask != 0 ||
                alarm.soundMode != SoundMode.SOUND || !alarm.enabled || id in ringingIds) continue
            val waiting = repository.getAllScheduled().filter { it.alarmId == id }
            if (waiting.any { it.snoozeCount > 0 || it.triggerAtMillis <= now + 90_000L }) continue
            if (!repository.setAlarmEnabledByAutomation(id, false)) return false
        }
        // An arrival can still be upcoming after its departure alert has fired.
        // Keep the known departure route so its old slot can also leave the wrong group.
        for (departureMs in upcoming.mapNotNull(::trainDeparture).distinct().filter { it <= now }) {
            val group = findTrainGroup(departureTime(departureMs)) ?: continue
            val clock = Calendar.getInstance().apply { timeInMillis = departureMs - 180_000L }
                .let { it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE) }
            activeSlotGroups.getOrPut(clock) { mutableSetOf() }.add(group.id)
        }
        for (id in managed - activeIds) {
            val alarm = repository.getAlarm(id) ?: continue
            if (alarm.groupId !in automationGroupIds || !RomancecarAlarmSlots.isSilentOneTime(alarm)) continue
            val destination = activeSlotGroups[alarm.hour to alarm.minute]?.singleOrNull()
            val snoozing = repository.getAllScheduled().any { it.alarmId == id && it.snoozeCount > 0 }
            // Never cancel a pending snooze while reconciling a duplicate slot.
            if (snoozing && (id !in hotelManaged || id in hotelTrainShared)) {
                if (destination != null && destination != alarm.groupId &&
                    !repository.moveAlarmToGroup(id, destination)) return false
                continue
            }
            if ((alarm.enabled || snoozing && id in hotelManaged) && !repository.setAlarmEnabledByAutomation(id, false)) return false
            if (destination != null && destination != alarm.groupId &&
                !repository.moveAlarmToGroup(id, destination)) return false
        }
        // Explicit deletions ([ALARM-DELETE] mails). The feed has already dropped the deleted registrations; here
        // the alarm for that exact instant is switched off at once, even inside the last 90 seconds and even if
        // this app never claimed it, unless something still needs it. Each outcome is reported back.
        val deletionReports = mutableListOf<String>()
        for (deletion in pendingDeletions) {
            val stillListed = allUpcoming.any {
                it.hotelDeadline && it.kind in deletion.kinds && kotlin.math.abs(it.atMs - deletion.atMs) < 60_000L
            }
            val result = if (stillListed) DeletionResult.KEPT else {
                val armed = deletionTargets(deletion, groups, repository.getAlarms(), repository.getAllScheduled())
                // A named alarm this app never claimed is the user's own: never touched.
                val manual = armed.filter { it.label.isNotBlank() && it.id !in managed && it.id !in hotelManaged }
                    .mapTo(mutableSetOf()) { it.id }
                // A slot that another live event (a train, another purpose) still needs stays on.
                val shared = armed.filter { it.id !in manual && (it.id in activeIds || it.id in soundActive) }
                    .mapTo(mutableSetOf()) { it.id }
                for (alarm in armed.filter { it.id !in manual && it.id !in shared }) {
                    if (!repository.setAlarmEnabledByAutomation(alarm.id, false)) return false
                }
                val remaining = deletionTargets(deletion, groups, repository.getAlarms(), repository.getAllScheduled())
                    .mapTo(mutableSetOf()) { it.id }
                when {
                    remaining.isEmpty() ->
                        if (armedBeforeDeletion[deletion] == true) DeletionResult.DISABLED else DeletionResult.ABSENT
                    remaining.any { it in shared } -> DeletionResult.SHARED
                    remaining.all { it in manual } -> DeletionResult.MANUAL
                    else -> return false // switched off but still armed: fail the sync and retry
                }
            }
            deletionReports += "${deletion.token}|${deletion.atMs}|$result"
        }
        val keptIds = repository.getAlarms().mapTo(mutableSetOf()) { it.id }
        val serialized = JSONArray()
        events.filter { it.atMs > now }.forEach {
            serialized.put(JSONArray().put(it.atMs).put(it.station).put(it.departure)
                .put(it.trainDepartureMs ?: JSONObject.NULL).put(it.hotelDeadline)
                .put(it.kind.token).put(it.kindFallback))
        }
        prefs.edit().putString(source, serialized.toString())
            .putStringSet(MANUAL_SKIPS, skippedByUser.mapTo(mutableSetOf()) { it.toString() })
            .putString(POINT_ACKS, JSONArray().also { list -> pointAcks.forEach { list.put(it) } }.toString())
            .apply {
                // Only the direct feed carries deletions; a MacroDroid import must not erase their reports.
                if (source == "direct") putString(DELETE_ACKS, JSONArray().also { list -> deletionReports.forEach { list.put(it) } }.toString())
            }
            .putStringSet(MANAGED, managed.intersect(keptIds).mapTo(mutableSetOf()) { it.toString() })
            .putStringSet(HOTEL_MANAGED, hotelManaged.intersect(keptIds).mapTo(mutableSetOf()) { it.toString() })
            .putStringSet(HOTEL_TRAIN_SHARED, hotelTrainShared.intersect(keptIds).mapTo(mutableSetOf()) { it.toString() }).commit()
        return true
    }
}
