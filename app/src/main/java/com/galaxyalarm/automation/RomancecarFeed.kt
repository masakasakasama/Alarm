package com.galaxyalarm.automation

import org.json.JSONArray
import org.json.JSONObject

/**
 * Request body for the feed. `capabilities` lets the feed withhold audible entries from an app that cannot
 * ring them; `ack` lists the audible point alarms this app has armed ("kind|ringAtMs"); `delete_ack` the
 * outcome of each deletion ("kind|atMs|result").
 */
internal fun pointRequestBody(token: String, acks: List<String>, deleteAcks: List<String> = emptyList()): String =
    JSONObject().put("token", token)
        .put("capabilities", JSONArray().put(RomancecarDirectSyncWorker.POINT_CAPABILITY)
            .put(RomancecarDirectSyncWorker.DELETE_CAPABILITY))
        .put("ack", JSONArray().also { list ->
            acks.take(10).forEach { entry ->
                val parts = entry.split('|')
                val ringAt = parts.getOrNull(1)?.toLongOrNull() ?: return@forEach
                list.put(JSONObject().put("kind", parts[0]).put("ring_ms", ringAt))
            }
        })
        .put("delete_ack", JSONArray().also { list ->
            deleteAcks.take(30).forEach { entry ->
                val parts = entry.split('|')
                val atMs = parts.getOrNull(1)?.toLongOrNull() ?: return@forEach
                val result = parts.getOrNull(2) ?: return@forEach
                list.put(JSONObject().put("kind", parts[0]).put("at_ms", atMs).put("result", result))
            }
        }).toString()

/**
 * Validate the feed's `deletions` ([ALARM-DELETE] mails) before anything is changed. A malformed entry fails
 * the whole sync, like a malformed booking: a deletion is never silently dropped. Past ones are skipped.
 */
internal fun alarmDeletionsFromFeed(list: JSONArray?, now: Long): List<RomancecarAlarmImporter.Deletion> {
    if (list == null) return emptyList()
    if (list.length() > 60) throw IllegalStateException("Unexpected deletion count")
    val deletions = mutableListOf<RomancecarAlarmImporter.Deletion>()
    for (index in 0 until list.length()) {
        val entry = list.getJSONObject(index)
        val atMs = entry.getLong("at_ms")
        val token = entry.getString("kind").trim().lowercase(java.util.Locale.ROOT)
        if (atMs <= 0L) throw IllegalStateException("Invalid deletion time")
        if (token.isEmpty() || token.length > 20 || !token.all { it in 'a'..'z' }) {
            throw IllegalStateException("Invalid deletion kind")
        }
        if (atMs - RomancecarSlotRules.LEAD_MS <= now || atMs > now + RomancecarSlotRules.LOOK_AHEAD_MS) continue
        deletions += RomancecarAlarmImporter.Deletion(atMs, token, pointKindsForDeletion(token))
    }
    return deletions
}

/** Point lines first, then one line per deletion, for the sync status screen. */
internal fun romancecarStatusNote(
    pointNote: String?, deleteAcks: List<String>, manualSkips: List<Long> = emptyList(),
): String? {
    val deletionLines = deleteAcks.mapNotNull { entry ->
        val parts = entry.split('|')
        val atMs = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
        describeDeletion(parts[0], atMs, parts.getOrNull(2) ?: return@mapNotNull null)
    }
    return (listOfNotNull(pointNote) + manualSkips.map(::describeManualSkip) + deletionLines)
        .joinToString("\n").ifEmpty { null }
}

/** Parse and validate the whole feed before any alarms are modified. */
internal fun romancecarEventsFromFeed(bookings: JSONArray, now: Long): Pair<List<RomancecarAlarmImporter.Event>, Int> {
    if (bookings.length() > 120) throw IllegalStateException("Unexpected booking count")
    val events = mutableListOf<RomancecarAlarmImporter.Event>()
    var count = 0
    for (index in 0 until bookings.length()) {
        val bookingEvents = romancecarEventsFromBooking(bookings.getJSONObject(index), now)
        if (bookingEvents.isNotEmpty()) { events += bookingEvents; count++ }
    }
    return events to count
}

/** Retain each booking's departure on both alerts so its arrival is routed to the same train. */
internal fun romancecarEventsFromBooking(booking: JSONObject, now: Long): List<RomancecarAlarmImporter.Event> {
    val arrival = booking.getLong("arrival_ms")
    val station = booking.getString("station")
    if (arrival <= 0L) throw IllegalStateException("Invalid arrival")
    if (station.isBlank() || station.length > 100) throw IllegalStateException("Invalid station")
    if (arrival <= now || arrival > now + RomancecarSlotRules.LOOK_AHEAD_MS) return emptyList()
    // A `kind` (Apps Script v7+) marks a self-addressed point event: its purpose, not its route, decides
    // whether it rings. departure_* is ignored. Without `kind` the original rules below apply unchanged.
    if (booking.has("kind") && !booking.isNull("kind")) {
        val point = resolvePointKind(booking.optString("kind"), RomancecarAutomation.station(station))!!
        return listOf(RomancecarAlarmImporter.Event(arrival, station, hotelDeadline = true,
            kind = point.kind, kindFallback = point.fallback))
    }
    if (!booking.has("departure_ms")) return listOf(RomancecarAlarmImporter.Event(arrival, station))
    val departure = booking.getLong("departure_ms")
    val departureStation = booking.getString("departure_station")
    if (departure == arrival && RomancecarAutomation.station(station) == "無料キャンセル期限" &&
        departureStation.isNotBlank() && departureStation.length <= 100) {
        return listOf(RomancecarAlarmImporter.Event(arrival, station, hotelDeadline = true))
    }
    if (departure <= 0L || departure >= arrival || departureStation.isBlank() || departureStation.length > 100) {
        throw IllegalStateException("Invalid departure metadata")
    }
    return listOf(
        RomancecarAlarmImporter.Event(arrival, station, trainDepartureMs = departure),
        RomancecarAlarmImporter.Event(departure, departureStation, departure = true, trainDepartureMs = departure),
    )
}

/** Up to three upcoming point events as readable lines, plus a warning when a kind was unknown. */
internal fun romancecarPointNote(events: List<RomancecarAlarmImporter.Event>, now: Long): String? {
    val points = events.filter { it.hotelDeadline && it.atMs - RomancecarSlotRules.LEAD_MS > now }.sortedBy { it.atMs }
    if (points.isEmpty()) return null
    val lines = points.take(3).map { describePoint(it.kind, it.atMs - RomancecarSlotRules.LEAD_MS, it.kindFallback) }
    val unknown = points.count { it.kindFallback }
    return (if (unknown > 0) listOf("警告: 未知の種別 ${unknown}件は音ありで登録") else emptyList())
        .plus(lines).joinToString("\n")
}
