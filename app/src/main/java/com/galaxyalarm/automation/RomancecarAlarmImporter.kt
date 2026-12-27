package com.galaxyalarm.automation

import android.content.Context
import com.galaxyalarm.AlarmApplication
import com.galaxyalarm.automation.RomancecarSlotRules.deletionTargets
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.ring.ActiveAlarms
import com.galaxyalarm.widget.NextAlarmWidgetProvider
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Entry point of the booking and mail sync. A booking can change without creating a second visible
 * alarm at the same HH:mm. The steps of one run live in [RomancecarSilentSlotSync],
 * [RomancecarSoundPointSync] and [RomancecarWithdrawal].
 */
object RomancecarAlarmImporter {
    const val GROUP = "ロマンスカー 8:31発"
    const val SHORT_GROUP = "ロマ 8:31発"
    const val PREVIOUS_GROUP = "音無し"
    const val LEGACY_GROUP = "ロマンスカー（自動）"
    private val importMutex = Mutex()

    /**
     * "kind|ringAtMs" of every audible point alarm that the last successful sync found armed with the OS.
     * The worker reports these to the feed, which mails a confirmation, so the sender can verify the alarm.
     */
    fun pointAcks(context: Context): List<String> = RomancecarSyncStore(context).pointAcks()

    /**
     * "kind|atMs|result" for every deletion the last direct sync processed ([DeletionResult]). The worker
     * reports these to the feed, which mails one confirmation per deletion.
     */
    fun deleteAcks(context: Context): List<String> = RomancecarSyncStore(context).deleteAcks()

    /** Ring times the last sync left unregistered because the user turned them off or deleted them. */
    fun manualSkips(context: Context): List<Long> = RomancecarSyncStore(context).manualSkips()

    fun managedAlarmIds(context: Context): Set<Long> = RomancecarSyncStore(context).managedIds()

    /**
     * The user repurposed this alarm: from now on the sync neither moves it nor switches it off.
     * Call only while holding the repository's user lock, so a running sync cannot write it back.
     */
    fun releaseOwnership(context: Context, alarmId: Long) = RomancecarSyncStore(context).release(alarmId)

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
        val ringAtMs: Long get() = atMs - RomancecarSlotRules.LEAD_MS
    }

    suspend fun sync(app: AlarmApplication, events: List<Event>, deletions: List<Deletion> = emptyList()): Boolean {
        val ok = sync(app, app.container.repository, events, deletions = deletions)
        if (ok) NextAlarmWidgetProvider.refresh(app)
        return ok
    }

    internal suspend fun sync(context: Context, repository: AlarmRepository, events: List<Event>,
        now: Long = System.currentTimeMillis(), deletions: List<Deletion> = emptyList()): Boolean =
        importMutex.withLock { reconcile(context, repository, events, DIRECT, now, deletions) }

    /** MacroDroid supplies one event at a time; retain its other upcoming arrivals. */
    suspend fun import(
        app: AlarmApplication, arrivalMs: Long, station: String, departure: Boolean = false,
    ): Boolean = importMutex.withLock {
        if (station.length > MAX_STATION_LENGTH || station.isBlank()) return@withLock false
        val previous = RomancecarSyncStore(app).events(BRIDGE).filterNot {
            val code = RomancecarAutomation.bookingCode(station)
            it.departure == departure && if (code != null) {
                RomancecarAutomation.bookingCode(it.station) == code
            } else it.station == station && it.atMs == arrivalMs
        }
        val ok = reconcile(app, app.container.repository, previous + Event(arrivalMs, station, departure), BRIDGE)
        if (ok) NextAlarmWidgetProvider.refresh(app)
        ok
    }

    suspend fun migrate(app: AlarmApplication) = importMutex.withLock {
        migrateRomancecarSlots(RomancecarSyncStore(app), app.container.repository)
    }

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
        if (events.size > MAX_EVENTS || events.any { it.station.isBlank() || it.station.length > MAX_STATION_LENGTH }) {
            return false
        }
        if (deletions.size > MAX_DELETIONS) return false
        val store = RomancecarSyncStore(app)
        migrateRomancecarSlots(store, repository)
        // Deletions that still lie ahead, and which of them had an armed alarm before this sync touched anything
        // (the ordinary drop-out below may already switch some off; that still counts as "disabled").
        val pendingDeletions = deletions.filter { it.ringAtMs > now }.distinctBy { it.token to it.atMs }
        val armedBeforeDeletion = if (pendingDeletions.isEmpty()) emptyMap() else {
            val startGroups = repository.getGroups()
            val startAlarms = repository.getAlarms()
            val startScheduled = repository.getAllScheduled()
            pendingDeletions.associateWith { deletionTargets(it, startGroups, startAlarms, startScheduled).isNotEmpty() }
        }
        val other = store.events(if (source == DIRECT) BRIDGE else DIRECT)
        val state = RomancecarSyncState(
            repository = repository,
            now = now,
            ownership = SlotOwnership(store),
            groups = repository.getGroups().toMutableList(),
            allUpcoming = (events + other).filter { it.atMs > now && it.atMs <= now + LOOK_AHEAD_MS },
        )

        if (!RomancecarSilentSlotSync(state).arm()) return false
        val ringingIds = ActiveAlarms.stack.value.mapTo(mutableSetOf()) { it.alarmId }
        if (!RomancecarSoundPointSync(state, ringingIds).arm()) return false
        val withdrawal = RomancecarWithdrawal(state, ringingIds)
        if (!withdrawal.soundAlarms()) return false
        if (!withdrawal.silentSlots()) return false
        val deletionReports = withdrawal.deletions(pendingDeletions, armedBeforeDeletion) ?: return false

        val keptIds = repository.getAlarms().mapTo(mutableSetOf()) { it.id }
        store.saveResult(
            source = source,
            events = events.filter { it.atMs > now },
            manualSkips = state.skippedByUser,
            pointAcks = state.pointAcks,
            // Only the direct feed carries deletions; a MacroDroid import must not erase their reports.
            deleteAcks = deletionReports.takeIf { source == DIRECT },
            managed = state.ownership.managed.intersect(keptIds),
            hotelManaged = state.ownership.hotelManaged.intersect(keptIds),
            hotelTrainShared = state.ownership.hotelTrainShared.intersect(keptIds),
        )
        return true
    }

    private const val DIRECT = "direct"
    private const val BRIDGE = "bridge"
    private const val MAX_EVENTS = 240
    private const val MAX_DELETIONS = 60
    private const val MAX_STATION_LENGTH = 100
    private const val LOOK_AHEAD_MS = 45L * 24 * 60 * 60_000
}
