package com.galaxyalarm.automation

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Everything the Romancecar sync remembers between runs. The keys are persisted on users' phones. */
internal class RomancecarSyncStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, 0)

    /** "kind|ringAtMs" of every audible point alarm the last sync found armed. */
    fun pointAcks(): List<String> = strings(POINT_ACKS)

    /** "kind|atMs|result" for every deletion the last direct sync processed. */
    fun deleteAcks(): List<String> = strings(DELETE_ACKS)

    /** Ring times the last sync left unregistered because the user turned them off or deleted them. */
    fun manualSkips(): List<Long> =
        prefs.getStringSet(MANUAL_SKIPS, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.sorted()

    fun managedIds(): Set<Long> = ids(MANAGED)
    fun hotelManagedIds(): Set<Long> = ids(HOTEL_MANAGED)
    fun hotelTrainSharedIds(): Set<Long> = ids(HOTEL_TRAIN_SHARED)

    fun saveManagedIds(ids: Set<Long>): Boolean = prefs.edit().putStringSet(MANAGED, ids.asStrings()).commit()

    fun saveOwnership(managed: Set<Long>, hotelManaged: Set<Long>, hotelTrainShared: Set<Long>): Boolean =
        prefs.edit()
            .putStringSet(MANAGED, managed.asStrings())
            .putStringSet(HOTEL_MANAGED, hotelManaged.asStrings())
            .putStringSet(HOTEL_TRAIN_SHARED, hotelTrainShared.asStrings())
            .commit()

    /** Forget that the sync owns [alarmId], leaving every other entry as it is. */
    fun release(alarmId: Long) {
        val editor = prefs.edit()
        for (key in listOf(MANAGED, HOTEL_MANAGED, HOTEL_TRAIN_SHARED)) {
            val ids = prefs.getStringSet(key, emptySet()).orEmpty()
            if (alarmId.toString() in ids) editor.putStringSet(key, ids - alarmId.toString())
        }
        editor.commit()
    }

    var eveningSlotsMigrated: Boolean
        get() = prefs.getBoolean(EVENING_MIGRATED, false)
        set(value) = check(prefs.edit().putBoolean(EVENING_MIGRATED, value).commit())

    /** The upcoming events last received from [source] ("direct" or "bridge"). */
    fun events(source: String): List<RomancecarAlarmImporter.Event> {
        val raw = prefs.getString(source, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { decodeEvent(array.getJSONArray(it)) }
        }.getOrDefault(emptyList())
    }

    /** The outcome of one successful sync, written in a single commit. */
    fun saveResult(
        source: String,
        events: List<RomancecarAlarmImporter.Event>,
        manualSkips: Set<Long>,
        pointAcks: Collection<String>,
        deleteAcks: List<String>?,
        managed: Set<Long>,
        hotelManaged: Set<Long>,
        hotelTrainShared: Set<Long>,
    ) {
        val serialized = JSONArray()
        events.forEach { serialized.put(encodeEvent(it)) }
        prefs.edit()
            .putString(source, serialized.toString())
            .putStringSet(MANUAL_SKIPS, manualSkips.asStrings())
            .putString(POINT_ACKS, jsonStrings(pointAcks))
            .apply { if (deleteAcks != null) putString(DELETE_ACKS, jsonStrings(deleteAcks)) }
            .putStringSet(MANAGED, managed.asStrings())
            .putStringSet(HOTEL_MANAGED, hotelManaged.asStrings())
            .putStringSet(HOTEL_TRAIN_SHARED, hotelTrainShared.asStrings())
            .commit()
    }

    private fun encodeEvent(event: RomancecarAlarmImporter.Event): JSONArray =
        JSONArray().put(event.atMs).put(event.station).put(event.departure)
            .put(event.trainDepartureMs ?: JSONObject.NULL).put(event.hotelDeadline)
            .put(event.kind.token).put(event.kindFallback)

    private fun decodeEvent(entry: JSONArray): RomancecarAlarmImporter.Event {
        val at = entry.getLong(0)
        val departure = entry.getBoolean(2)
        return RomancecarAlarmImporter.Event(
            atMs = at,
            station = entry.getString(1),
            departure = departure,
            trainDepartureMs = entry.optLong(3, 0L).takeIf { it > 0L } ?: at.takeIf { departure },
            hotelDeadline = entry.optBoolean(4, false),
            kind = PointKind.fromToken(entry.optString(5, "")) ?: PointKind.DEADLINE,
            kindFallback = entry.optBoolean(6, false),
        )
    }

    private fun strings(key: String): List<String> = runCatching {
        val raw = JSONArray(prefs.getString(key, "[]") ?: "[]")
        (0 until raw.length()).map { raw.getString(it) }
    }.getOrDefault(emptyList())

    private fun jsonStrings(values: Collection<String>): String =
        JSONArray().also { array -> values.forEach { array.put(it) } }.toString()

    private fun ids(key: String): Set<Long> =
        prefs.getStringSet(key, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    private fun Set<Long>.asStrings(): MutableSet<String> = mapTo(mutableSetOf()) { it.toString() }

    private companion object {
        const val PREFS = "romancecar_alarm_slots"
        const val MANAGED = "managed_ids"
        const val POINT_ACKS = "point_acks"
        const val DELETE_ACKS = "delete_acks"
        const val MANUAL_SKIPS = "manual_skips"
        const val HOTEL_MANAGED = "hotel_managed_ids"
        const val HOTEL_TRAIN_SHARED = "hotel_train_shared_ids"
        const val EVENING_MIGRATED = "move_existing_evening_slots_v228"
    }
}
