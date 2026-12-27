package com.galaxyalarm.automation

import android.content.Context
import android.os.Build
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
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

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
                RomancecarFeedClient.post(url, RomancecarAutomation.token(context),
                    RomancecarAlarmImporter.pointAcks(context), RomancecarAlarmImporter.deleteAcks(context))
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
                    withContext(Dispatchers.IO) { RomancecarFeedClient.post(url, RomancecarAutomation.token(context), acks, deleteAcks) }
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
    }
}
