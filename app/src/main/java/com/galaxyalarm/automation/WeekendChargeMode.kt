package com.galaxyalarm.automation

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import android.provider.CalendarContract
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.galaxyalarm.AlarmApplication
import com.galaxyalarm.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * 週末の予定に合わせたバッテリー保護の切り替え（案B：通知を合図にSamsungのルーチンが切り替える）
 *
 * 必要なもの
 *  - READ_CALENDAR（MainActivity で通知許可の後に求める）
 *  - 端末側に「モードとルーチン」のルーチンを2つ作る
 *      条件「通知を受信」：アプリ = Galaxy Alarm、キーワード = #FULL100  → 実行「バッテリー保護：基本」
 *      条件「通知を受信」：アプリ = Galaxy Alarm、キーワード = #PROTECT  → 実行「バッテリー保護：最大（上限90%は端末の設定）」
 */

/** Check only the next-day outings that can make a Friday or Saturday night eligible. */
object WeekendChargePlanner {
    private const val EPOCH_JULIAN_DAY = 2440588L

    fun decide(context: Context, night: LocalDate = ChargeNightPolicy.nightOf(ZonedDateTime.now())): ChargeMode =
        ChargeNightPolicy.decide(night) { day ->
            try {
                hasPlans(context, day)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                // A revoked permission or unavailable local calendar never authorizes FULL.
                Log.w("WeekendCharge", "Calendar unavailable; keeping battery protection")
                false
            }
        }

    /**
     * 端末のカレンダー（Googleカレンダーの同期分を含む）に、その日の予定があるか。
     * 場所が入っている予定（外出の予定）だけを数える。家で観るテレビ番組などの場所なしの予定は数えない。
     * 日単位（ユリウス日）で問い合わせるので、終日予定も現地の日付で判定される。
     */
    fun hasPlans(context: Context, day: LocalDate): Boolean {
        if (!hasCalendarPermission(context)) return false
        val julianDay = (day.toEpochDay() + EPOCH_JULIAN_DAY).toString()
        val uri = CalendarContract.Instances.CONTENT_BY_DAY_URI.buildUpon()
            .appendPath(julianDay)
            .appendPath(julianDay)
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.OWNER_ACCOUNT,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        // カレンダーアプリで非表示にしているカレンダーは数えない
        val selection = "${CalendarContract.Instances.VISIBLE} = 1"
        context.contentResolver.query(uri, projection, selection, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val owner = cursor.getString(0).orEmpty()
                // 祝日カレンダー・誕生日カレンダーなど自動で入る予定は「予定あり」に数えない
                if ("#holiday@" in owner || "#contacts@" in owner) continue
                // 招待を辞退した予定は数えない
                if (cursor.getInt(1) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                // 場所が空の予定（家で観るテレビ番組など）は外出ではないので数えない
                if (cursor.getString(2).isNullOrBlank()) continue
                return true
            }
        }
        return false
    }

    fun hasCalendarPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
}

/** ルーチンの「通知を受信」条件が拾う合図。キーワードは通知のタイトルに入れる。 */
object ChargeModeSignal {
    const val KEYWORD_FULL = "#FULL100"
    const val KEYWORD_PROTECT = "#PROTECT"

    private const val CHANNEL_ID = "charge_mode_signal_silent"
    private const val OLD_CHANNEL_ID = "charge_mode_signal"
    private const val NOTIFICATION_ID = 42_100

    /** Accepted for posting by Android, not confirmation that the Samsung routine ran. */
    fun post(context: Context, mode: ChargeMode): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        // 既存チャンネルの重要度は変更できないため、新しいチャンネルに切り替えて古いものを削除する
        nm.deleteNotificationChannel(OLD_CHANNEL_ID)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "充電モードの合図（サイレント）", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
        val channel = nm.getNotificationChannel(CHANNEL_ID) ?: return false
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        val (title, text) = when (mode) {
            ChargeMode.FULL -> KEYWORD_FULL to "週末の外出予定あり：バッテリー保護を「基本」に切り替える合図"
            ChargeMode.PROTECT -> KEYWORD_PROTECT to "バッテリー保護を「最大」に戻す合図"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setAutoCancel(true)
            .setTimeoutAfter(20_000)
            .build()
        return try {
            nm.notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

/** Inexact, local and weather-independent; WorkManager is also an offline catch-up path. */
internal object ChargeNightBoundary {
    const val ACTION = "com.galaxyalarm.automation.CHARGE_NIGHT_BOUNDARY"

    fun schedule(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            context, 42_101, Intent(context, ChargeNightReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        val at = ChargeNightPolicy.nextBoundary(ZonedDateTime.now()).toEpochMilli()
        try {
            // Best effort in doze using the existing Android API; no exact-alarm permission.
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        } catch (_: SecurityException) {
            Log.w("WeekendCharge", "Boundary alarm unavailable; periodic work remains scheduled")
        }
    }
}

/** Explicit package-local PendingIntent; no vendor setting APIs or intents are invoked. */
class ChargeNightReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ChargeNightBoundary.ACTION) return
        ChargeNightBoundary.schedule(context)
        // Sunday's safe action doesn't depend on a potentially slow calendar provider. Try
        // it within the alarm's temporary doze exemption, rather than waiting for a job.
        val app = context.applicationContext as? AlarmApplication
        if (ChargeNightPolicy.nightOf(ZonedDateTime.now()).dayOfWeek != DayOfWeek.SUNDAY || app == null) {
            ChargeModeWorker.runNow(context)
            return
        }
        val pending = goAsync()
        app.appScope.launch {
            try {
                val immediate = withTimeoutOrNull(6_000) {
                    ChargeModeWorker.evaluate(app, sundayOnly = true)
                    true
                }
                if (immediate == null) ChargeModeWorker.runNow(app)
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                ChargeModeWorker.runNow(app)
            } finally {
                pending.finish()
            }
        }
    }
}

class ChargeModeWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        evaluate(applicationContext)
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "charge_mode_check"
        private const val IMMEDIATE_NAME = "charge_mode_check_now"
        private const val PREFS = "charge_mode"
        private const val KEY_LAST_MODE = "last_mode"
        private const val KEY_LAST_NIGHT = "last_night"
        private val posting = Mutex()

        internal suspend fun evaluate(context: Context, sundayOnly: Boolean = false): Unit = withContext(Dispatchers.IO) {
            if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return@withContext
            val night = ChargeNightPolicy.nightOf(ZonedDateTime.now())
            if (sundayOnly && night.dayOfWeek != DayOfWeek.SUNDAY) return@withContext
            // Calendar I/O is outside the posting mutex. In particular an old or stuck
            // Saturday lookup cannot hold up Sunday, or post its stale FULL after reset.
            val mode = WeekendChargePlanner.decide(context, night)
            posting.withLock {
                if (night != ChargeNightPolicy.nightOf(ZonedDateTime.now())) return@withLock
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val last = ChargeSignalRecord(prefs.getString(KEY_LAST_MODE, null), prefs.getString(KEY_LAST_NIGHT, null))
                if (ChargeNightPolicy.needsSignal(night, mode, last) && ChargeModeSignal.post(context, mode)) {
                    // A blocked channel or denied permission must not be saved as posted.
                    prefs.edit(commit = true) {
                        putString(KEY_LAST_MODE, mode.name)
                        putString(KEY_LAST_NIGHT, night.toString())
                    }
                }
            }
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ChargeModeWorker>(1, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
            ChargeNightBoundary.schedule(context)
        }

        fun runNow(context: Context) {
            // Don't cancel a posting job midway or drop a time/permission change behind it.
            WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<ChargeModeWorker>().build(),
            )
        }
    }
}
