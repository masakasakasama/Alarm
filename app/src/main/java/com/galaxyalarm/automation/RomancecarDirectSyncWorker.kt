package com.galaxyalarm.automation

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.galaxyalarm.AlarmApplication
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.json.JSONArray

/** Keep fetch and application together so an older response cannot win a race. */
internal object FeedSyncGate {
    private val mutex = Mutex()
    suspend fun <T> serialize(block: suspend () -> T): T = mutex.withLock { block() }
}

/**
 * Pulls a minimal list of future EMot trips from a user-owned Apps Script web app.
 * Gmail access remains on Google's side; no Gmail credentials are stored on Android.
 * WorkManager periodic work is inexact and runs no more often than every 15 minutes.
 */
class RomancecarDirectSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = FeedSyncGate.serialize {
        val context = applicationContext
        val url = RomancecarDirectSyncSettings.readUrl(context)
        if (!RomancecarDirectSyncSettings.validUrl(url)) return@serialize Result.success()
        val now = System.currentTimeMillis()
        try {
            val response = withContext(Dispatchers.IO) {
                readBookings(url, RomancecarAutomation.token(context), RomancecarAlarmImporter.pointAcks(context),
                    RomancecarAlarmImporter.deleteAcks(context))
            }
            val body = JSONObject(response)
            if (!body.optBoolean("ok", false)) {
                throw IllegalStateException("GAS authentication or response failed")
            }
            val bookings = body.optJSONArray("bookings") ?: throw IllegalStateException("bookings missing")
            val app = context as AlarmApplication
            val (events, successCount) = romancecarEventsFromFeed(bookings, now)
            // Older feeds (Apps Script v8 and before) send no `deletions`: nothing is deleted explicitly.
            val deletions = alarmDeletionsFromFeed(body.optJSONArray("deletions"), now)
            if (!RomancecarAlarmImporter.sync(app, events, deletions)) {
                throw IllegalStateException("OS alarm scheduling failed")
            }
            val deleteAcks = RomancecarAlarmImporter.deleteAcks(context)
            RomancecarDirectSyncSettings.recordSuccess(context, successCount,
                romancecarStatusNote(romancecarPointNote(events, now), deleteAcks,
                    RomancecarAlarmImporter.manualSkips(context)))
            // Tell the feed which audible alarms are now armed, and what became of each deletion, so a
            // confirmation mail reaches the sender. A failure here never fails the sync; the next run reports again.
            val acks = RomancecarAlarmImporter.pointAcks(context)
            val reported = acks + deleteAcks.map { "del:$it" }
            if (reported.isNotEmpty() && !RomancecarDirectSyncSettings.ackAlreadySent(context, reported)) {
                runCatching {
                    withContext(Dispatchers.IO) { readBookings(url, RomancecarAutomation.token(context), acks, deleteAcks) }
                    RomancecarDirectSyncSettings.recordAckSent(context, reported)
                }.onFailure { if (it is CancellationException) throw it }
            }
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Direct Romancecar sync failed", error)
            RomancecarDirectSyncSettings.recordFailure(context, error.javaClass.simpleName)
            Result.retry()
        }
    }

    private fun readBookings(
        webAppUrl: String, token: String, acks: List<String> = emptyList(), deleteAcks: List<String> = emptyList(),
    ): String {
        val connection = URL(webAppUrl).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 12_000
            connection.readTimeout = 18_000
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val bytes = pointRequestBody(token, acks, deleteAcks).toByteArray(Charsets.UTF_8)
            connection.outputStream.use { it.write(bytes) }

            val status = connection.responseCode
            if (status == HttpURLConnection.HTTP_OK) {
                readBounded(connection)
            } else if (status == HttpURLConnection.HTTP_MOVED_TEMP ||
                status == HttpURLConnection.HTTP_MOVED_PERM ||
                status == HttpURLConnection.HTTP_SEE_OTHER
            ) {
                // Google Apps Script ContentService answers with a 302 redirect.
                // Follow only Google's own HTTPS response host, never forward the POST token.
                val location = connection.getHeaderField("Location")
                    ?: throw IllegalStateException("Google response missing location")
                val destination = URL(location)
                if (destination.protocol != "https" ||
                    destination.host != "script.googleusercontent.com"
                ) throw IllegalStateException("Unexpected Apps Script redirect")
                val forwarded = destination.openConnection() as HttpURLConnection
                try {
                    forwarded.requestMethod = "GET"
                    forwarded.connectTimeout = 12_000
                    forwarded.readTimeout = 18_000
                    forwarded.instanceFollowRedirects = false
                    if (forwarded.responseCode != HttpURLConnection.HTTP_OK) {
                        throw IllegalStateException("Google response HTTP ${forwarded.responseCode}")
                    }
                    readBounded(forwarded)
                } finally {
                    forwarded.disconnect()
                }
            } else {
                throw IllegalStateException("Apps Script HTTP $status")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(connection: HttpURLConnection): String =
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            val chars = CharArray(4096)
            val text = StringBuilder()
            while (true) {
                val count = reader.read(chars)
                if (count < 0) break
                if (text.length + count > 80_000) throw IllegalStateException("Oversized response")
                text.append(chars, 0, count)
            }
            text.toString()
        }

    companion object {
        private const val TAG = "RomancecarDirectSync"
        /** Declared to the feed: this app rings audible point alarms (wake / important) itself. */
        internal const val POINT_CAPABILITY = "point-kinds-1"
        /** Declared to the feed: this app applies `deletions` and reports them in `delete_ack`. */
        internal const val DELETE_CAPABILITY = "alarm-delete-1"
        private const val PERIODIC = "romancecar_direct_sync_periodic"
        private const val ONCE = "romancecar_direct_sync_once"
        private const val FOLLOW_UP = "romancecar_direct_sync_follow_up"

        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            if (!RomancecarDirectSyncSettings.validUrl(RomancecarDirectSyncSettings.readUrl(context))) {
                manager.cancelUniqueWork(PERIODIC)
                return
            }
            val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val periodic = PeriodicWorkRequestBuilder<RomancecarDirectSyncWorker>(
                15, TimeUnit.MINUTES
            ).setConstraints(network).build()
            manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        }

        fun syncNow(context: Context, expedited: Boolean = false) {
            if (!RomancecarDirectSyncSettings.validUrl(RomancecarDirectSyncSettings.readUrl(context))) return
            val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val builder = OneTimeWorkRequestBuilder<RomancecarDirectSyncWorker>().setConstraints(network)
            // On Android 12+ expedite notification-triggered sync when quota permits.
            // WorkManager falls back to normal scheduling if expedited quota is exhausted.
            if (expedited && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONCE, ExistingWorkPolicy.KEEP, builder.build()
            )
        }

        /** A second check catches notifications that arrived while the first fetch ran. */
        fun syncAfterNotificationBurst(context: Context) {
            if (!RomancecarDirectSyncSettings.validUrl(RomancecarDirectSyncSettings.readUrl(context))) return
            val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val request = OneTimeWorkRequestBuilder<RomancecarDirectSyncWorker>()
                .setInitialDelay(30, TimeUnit.SECONDS).setConstraints(network).build()
            WorkManager.getInstance(context).enqueueUniqueWork(FOLLOW_UP, ExistingWorkPolicy.KEEP, request)
        }

        fun disable(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
            WorkManager.getInstance(context).cancelUniqueWork(ONCE)
            WorkManager.getInstance(context).cancelUniqueWork(FOLLOW_UP)
        }
    }
}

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
        if (atMs - 180_000L <= now || atMs > now + 45L * 24L * 60L * 60_000L) continue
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
    if (arrival <= now || arrival > now + 45L * 24L * 60L * 60_000L) return emptyList()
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
    val points = events.filter { it.hotelDeadline && it.atMs - 180_000L > now }.sortedBy { it.atMs }
    if (points.isEmpty()) return null
    val lines = points.take(3).map { describePoint(it.kind, it.atMs - 180_000L, it.kindFallback) }
    val unknown = points.count { it.kindFallback }
    return (if (unknown > 0) listOf("警告: 未知の種別 ${unknown}件は音ありで登録") else emptyList())
        .plus(lines).joinToString("\n")
}

object RomancecarDirectSyncSettings {
    private const val PREFERENCES = "romancecar_direct_sync"
    private const val URL = "script_url"
    private const val LAST_OK = "last_success"
    private const val LAST_ERROR = "last_error"
    private const val LAST_COUNT = "last_count"
    private const val LAST_NOTE = "last_note"
    private const val LAST_ACK_SENT = "last_ack_sent"
    private const val INSTANT_SYNC_ENABLED = "instant_sync_enabled"
    private const val LAST_NOTIFICATION_SYNC = "last_notification_sync_elapsed"
    private const val NOTIFICATION_DEBOUNCE_MS = 25_000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun readUrl(context: Context): String = prefs(context).getString(URL, "").orEmpty()

    fun isInstantSyncEnabled(context: Context): Boolean =
        prefs(context).getBoolean(INSTANT_SYNC_ENABLED, false)

    fun setInstantSyncEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(INSTANT_SYNC_ENABLED, enabled).apply()
    }

    /**
     * Ignore duplicate/summary Gmail notification updates for 25 seconds.
     * The existing 15-minute WorkManager sync remains an independent fallback.
     * elapsedRealtime avoids wall-clock changes; reset-on-reboot is handled.
     */
    fun claimNotificationSync(context: Context): Boolean = synchronized(this) {
        val preferences = prefs(context)
        val now = SystemClock.elapsedRealtime()
        val previous = preferences.getLong(LAST_NOTIFICATION_SYNC, -1L)
        if (previous >= 0 && now >= previous && now - previous < NOTIFICATION_DEBOUNCE_MS) {
            return@synchronized false
        }
        preferences.edit().putLong(LAST_NOTIFICATION_SYNC, now).apply()
        true
    }

    fun validUrl(value: String): Boolean =
        Regex("^https://script\\.google\\.com/macros/s/[A-Za-z0-9_-]+/exec$").matches(value)

    fun saveUrl(context: Context, value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isNotEmpty() && !validUrl(trimmed)) return false
        prefs(context).edit().putString(URL, trimmed).apply()
        return true
    }

    fun recordSuccess(context: Context, count: Int, note: String? = null) {
        prefs(context).edit()
            .putLong(LAST_OK, System.currentTimeMillis())
            .putInt(LAST_COUNT, count)
            .apply { if (note == null) remove(LAST_NOTE) else putString(LAST_NOTE, note) }
            .remove(LAST_ERROR).apply()
    }

    fun ackAlreadySent(context: Context, acks: List<String>): Boolean =
        prefs(context).getString(LAST_ACK_SENT, null) == acks.joinToString(",")

    fun recordAckSent(context: Context, acks: List<String>) {
        prefs(context).edit().putString(LAST_ACK_SENT, acks.joinToString(",")).apply()
    }

    fun recordFailure(context: Context, error: String) {
        prefs(context).edit().putString(LAST_ERROR, error.take(80)).apply()
    }

    fun status(context: Context): String {
        val prefs = prefs(context)
        val lastOk = prefs.getLong(LAST_OK, 0L)
        val error = prefs.getString(LAST_ERROR, null)
        if (error != null) return "前回同期エラー: $error"
        if (lastOk == 0L) return "未同期"
        val note = prefs.getString(LAST_NOTE, null)?.let { "\n$it" }.orEmpty()
        return "同期成功：${java.text.SimpleDateFormat("MM/dd HH:mm", java.util.Locale.JAPAN).format(java.util.Date(lastOk))}／予約 ${prefs.getInt(LAST_COUNT, 0)} 件$note"
    }
}
