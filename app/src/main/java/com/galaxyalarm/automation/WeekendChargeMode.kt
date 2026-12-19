package com.galaxyalarm.automation

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CalendarContract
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
import com.galaxyalarm.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/*
 * 週末の予定に合わせたバッテリー保護の切り替え（案B：通知を合図にSamsungのルーチンが切り替える）
 *
 * 必要なもの
 *  - READ_CALENDAR（MainActivity で通知許可の後に求める）
 *  - 端末側に「モードとルーチン」のルーチンを2つ作る
 *      条件「通知を受信」：アプリ = Galaxy Alarm、キーワード = #FULL100  → 実行「バッテリー保護：基本」
 *      条件「通知を受信」：アプリ = Galaxy Alarm、キーワード = #PROTECT  → 実行「バッテリー保護：最大（85%）」
 */

/** 今夜の充電の方針。FULL = 100%まで充電、PROTECT = 通常の保護。 */
enum class ChargeMode { FULL, PROTECT }

/** 「明日が土曜か日曜で、カレンダーに予定がある」ときだけ FULL にする。 */
object WeekendChargePlanner {
    private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    /** 1970-01-01 のユリウス日（android.text.format.Time.EPOCH_JULIAN_DAY と同じ値）。 */
    private const val EPOCH_JULIAN_DAY = 2440588L

    fun decide(context: Context, today: LocalDate = LocalDate.now()): ChargeMode {
        val tomorrow = today.plusDays(1)
        return if (tomorrow.dayOfWeek in WEEKEND && hasPlans(context, tomorrow)) {
            ChargeMode.FULL
        } else {
            ChargeMode.PROTECT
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

    /** 通知を出せたら true。 */
    fun post(context: Context, mode: ChargeMode): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        // 既存チャンネルの重要度は変更できないため、新しいチャンネルに切り替えて古いものを削除する
        nm.deleteNotificationChannel(OLD_CHANNEL_ID)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "充電モードの合図（サイレント）", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
        val (title, text) = when (mode) {
            ChargeMode.FULL -> KEYWORD_FULL to "明日は予定あり：今夜は100%まで充電します"
            ChargeMode.PROTECT -> KEYWORD_PROTECT to "通常のバッテリー保護に戻します"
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
        nm.notify(NOTIFICATION_ID, notification)
        return true
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }
}

/** 1時間ごとに判定し、判定が前回と変わったときだけ合図の通知を出す。 */
class ChargeModeWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        // カレンダーを読めないときは何もしない（誤って「通常の保護」に倒すのを避ける）
        if (!WeekendChargePlanner.hasCalendarPermission(context)) return Result.success()

        val mode = WeekendChargePlanner.decide(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST_MODE, null) != mode.name) {
            if (ChargeModeSignal.post(context, mode)) {
                prefs.edit { putString(KEY_LAST_MODE, mode.name) }
                // ルーチンは通知が届いた時点で動くので、15秒後に消して通知パネルに残さない
                kotlinx.coroutines.delay(15_000)
                ChargeModeSignal.cancel(context)
            }
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "charge_mode_check"
        private const val IMMEDIATE_NAME = "charge_mode_check_now"
        private const val PREFS = "charge_mode"
        private const val KEY_LAST_MODE = "last_mode"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ChargeModeWorker>(1, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        /** カレンダー許可の直後などに、1時間待たずに判定する。 */
        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ChargeModeWorker>().build(),
            )
        }
    }
}
