package com.galaxyalarm.widget

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.widget.RemoteViews
import com.galaxyalarm.AlarmApplication
import com.galaxyalarm.MainActivity
import com.galaxyalarm.R
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.ScheduledOccurrence
import com.galaxyalarm.notify.NotificationHelper
import com.galaxyalarm.prefs.GlobalAlarmPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

/** 更新が終わるまでプロセスを維持する、全ウィジェット共通の受信処理。 */
abstract class NextAlarmProviderBase : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        refreshAsync(context)
    }

    protected fun refreshAsync(context: Context) {
        // onReceive を経由しない呼び出しでは null になる。
        val pendingResult: BroadcastReceiver.PendingResult? = goAsync()
        NextAlarmWidgetProvider.refresh(context) { pendingResult?.finish() }
    }
}

class NextAlarmWidgetProvider : NextAlarmProviderBase() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH_AT_BOUNDARY) {
            refreshAsync(context)
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** 読み込みと反映を直列化し、古い内容が後から上書きするのを防ぐ。 */
        private val refreshMutex = Mutex()

        /** ホーム用・ロック画面用の全ウィジェットと、ロック画面の通知をまとめて更新する。 */
        fun refresh(context: Context, onComplete: (() -> Unit)? = null) {
            val appContext = context.applicationContext
            widgetScope.launch {
                try {
                    refreshNow(appContext)
                } finally {
                    onComplete?.invoke()
                }
            }
        }

        /** 更新の完了まで待つ版。データを開けない間は表示を変えない。 */
        suspend fun refreshNow(context: Context) = withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val container = runCatching { (app as? AlarmApplication)?.containerOrNull() }.getOrNull()
                ?: return@withContext
            try {
                refreshNow(app, container.db, container.scheduler::hasSystemReservation)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Failed to refresh next alarm widget", error)
            }
        }

        /**
         * アラーム・グループ・予約のどれかが変わるたびに更新し続ける。
         * 変更元の処理が更新を呼び忘れても、ここで必ず表示が追いつく。
         */
        suspend fun keepInSync(
            context: Context,
            db: AppDatabase,
            reservationChanges: Flow<Long>,
            isReserved: (ScheduledOccurrence) -> Boolean,
        ) {
            combine(
                db.alarmDao().observeAll(),
                db.groupDao().observeAll(),
                db.occurrenceDao().observeScheduled(),
                reservationChanges,
            ) { _, _, _, _ -> }
                .conflate()
                .onEach {
                    delay(CHANGE_SETTLE_MS) // 予約の入れ替え途中を表示しない
                    refreshNow(context.applicationContext, db, isReserved)
                }
                .retryWhen { error, _ ->
                    Log.e(TAG, "Widget sync failed; restarting", error)
                    delay(RETRY_DELAY_MS)
                    true
                }
                .collect()
        }

        internal suspend fun refreshNow(
            appContext: Context,
            db: AppDatabase,
            isReserved: (ScheduledOccurrence) -> Boolean,
        ) = withContext(Dispatchers.IO) {
            refreshMutex.withLock {
                val manager: AppWidgetManager? = AppWidgetManager.getInstance(appContext)
                // 再起動後の初回ロック解除前は、OSがウィジェットの照会を拒否する。
                fun idsOf(provider: Class<out AppWidgetProvider>): IntArray =
                    runCatching { manager?.getAppWidgetIds(ComponentName(appContext, provider)) }
                        .getOrNull() ?: IntArray(0)

                val targets = listOf<Pair<IntArray, (WidgetAlarm?) -> RemoteViews>>(
                    idsOf(NextAlarmWidgetProvider::class.java) to { next: WidgetAlarm? -> buildView(appContext, next) },
                    idsOf(NextAlarmSmallWidgetProvider::class.java) to { next: WidgetAlarm? -> buildSmallView(appContext, next) },
                    idsOf(NextAlarmLockTinyWidgetProvider::class.java) to { next: WidgetAlarm? -> buildLockTinyView(appContext, next) },
                    idsOf(NextAlarmLockWideWidgetProvider::class.java) to { next: WidgetAlarm? -> buildLockWideView(appContext, next) },
                )
                val showNotification = GlobalAlarmPrefs(appContext).showNextAlarmOnLockScreen
                val notifications = NotificationHelper(appContext)
                if (!showNotification) notifications.cancelNextAlarm()
                if (!showNotification && targets.all { it.first.isEmpty() }) {
                    scheduleBoundaryRefresh(appContext, null)
                    return@withLock
                }

                val next = try {
                    loadNextAlarm(db, isReserved)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "Failed to load next alarm; retrying later", error)
                    scheduleBoundaryRefresh(appContext, System.currentTimeMillis() + RETRY_DELAY_MS)
                    return@withLock
                }
                for ((ids, build) in targets) {
                    for (id in ids) {
                        // 1つの失敗で残りのウィジェットや次回更新の予約を止めない。
                        runCatching { manager?.updateAppWidget(id, build(next)) }
                            .onFailure { Log.e(TAG, "Failed to update widget $id", it) }
                    }
                }
                if (showNotification) {
                    if (next == null) {
                        notifications.cancelNextAlarm()
                    } else {
                        notifications.showNextAlarm(next.clock, detailLabel(next), next.time)
                    }
                }
                scheduleBoundaryRefresh(
                    appContext,
                    next?.let { nextWidgetRefreshAt(it.time, System.currentTimeMillis()) },
                )
            }
        }

        private fun buildSmallView(context: Context, next: WidgetAlarm?): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_next_alarm_small_v2)
            views.setTextViewText(R.id.widget_small_time, next?.clock ?: "--:--")
            if (next == null) {
                views.setChronometerCountDown(R.id.widget_small_label, false)
                views.setChronometer(R.id.widget_small_label, SystemClock.elapsedRealtime(), null, false)
                views.setTextViewText(R.id.widget_small_label, "予定なし")
            } else {
                val countdownBase = SystemClock.elapsedRealtime() +
                    (next.time - System.currentTimeMillis()).coerceAtLeast(0L)
                views.setChronometer(R.id.widget_small_label, countdownBase, "あと%s", true)
                views.setChronometerCountDown(R.id.widget_small_label, true)
            }
            views.setOnClickPendingIntent(R.id.widget_small_root, openAlarmIntent(context, next?.alarmId))
            return views
        }

        private fun buildLockTinyView(context: Context, next: WidgetAlarm?): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_next_alarm_lock_tiny).apply {
                setTextViewText(R.id.widget_lock_time, next?.clock ?: "なし")
                setOnClickPendingIntent(R.id.widget_lock_root, openAlarmIntent(context, next?.alarmId))
            }

        private fun buildLockWideView(context: Context, next: WidgetAlarm?): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_next_alarm_lock_wide).apply {
                setTextViewText(R.id.widget_lock_time, next?.clock ?: "予定なし")
                setTextViewText(R.id.widget_lock_label, next?.let(::detailLabel) ?: "次のアラーム")
                setOnClickPendingIntent(R.id.widget_lock_root, openAlarmIntent(context, next?.alarmId))
            }

        private fun detailLabel(next: WidgetAlarm): String =
            "${dayLabel(next.time)} ・ ${next.displayName}"

        private suspend fun loadNextAlarm(
            db: AppDatabase,
            isReserved: (ScheduledOccurrence) -> Boolean,
        ): WidgetAlarm? {
            val candidate = selectNextWidgetAlarm(
                alarms = db.alarmDao().getAll(),
                groups = db.groupDao().getAll(),
                occurrences = db.occurrenceDao().getAllScheduled(),
                now = System.currentTimeMillis(),
                isReserved = isReserved,
            ) ?: return null

            return WidgetAlarm(
                alarmId = candidate.alarm.id,
                time = candidate.triggerAtMillis,
                displayName = displayName(candidate.groupName, candidate.alarm.label.trim()),
                clock = formatClock(candidate.triggerAtMillis),
            )
        }

        private fun buildView(context: Context, next: WidgetAlarm?): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_next_alarm)
            views.setTextViewText(R.id.widget_title, "次のアラーム")
            if (next == null) {
                views.setTextViewText(R.id.widget_time, "予定なし")
                views.setTextViewText(R.id.widget_label, "アラームを追加してください")
            } else {
                views.setTextViewText(R.id.widget_time, next.clock)
                views.setTextViewText(
                    R.id.widget_label,
                    detailLabel(next)
                )
            }
            views.setOnClickPendingIntent(R.id.widget_root, openAlarmIntent(context, next?.alarmId))
            return views
        }

        private fun openAlarmIntent(context: Context, alarmId: Long?): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                1001,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun formatClock(millis: Long): String {
            val time = Calendar.getInstance().apply { timeInMillis = millis }
            val hour = time.get(Calendar.HOUR_OF_DAY)
            val minute = time.get(Calendar.MINUTE)
            val ampm = if (hour < 12) "AM" else "PM"
            val h12 = (hour % 12).let { if (it == 0) 12 else it }
            return String.format(Locale.JAPAN, "%d:%02d %s", h12, minute, ampm)
        }

        @SuppressLint("ScheduleExactAlarm", "MissingPermission") // USE_EXACT_ALARM is declared for this clock app.
        private fun scheduleBoundaryRefresh(context: Context, refreshAt: Long?) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pendingIntent = boundaryRefreshIntent(context)
            alarmManager.cancel(pendingIntent)
            if (refreshAt == null) return

            runCatching {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        refreshAt,
                        pendingIntent,
                    )
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        refreshAt,
                        pendingIntent,
                    )
                }
            }
        }

        private fun boundaryRefreshIntent(context: Context): PendingIntent {
            val intent = Intent(context, NextAlarmWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_AT_BOUNDARY
            }
            return PendingIntent.getBroadcast(
                context,
                BOUNDARY_REFRESH_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun displayName(groupName: String, alarmLabel: String): String =
            when {
                alarmLabel.isBlank() && groupName == "グループなし" -> "アラーム"
                alarmLabel.isBlank() -> groupName
                groupName == "グループなし" -> alarmLabel
                alarmLabel == groupName -> groupName
                else -> "$groupName / $alarmLabel"
            }

        private fun dayLabel(millis: Long, now: Long = System.currentTimeMillis()): String {
            val target = Calendar.getInstance().apply { timeInMillis = millis }
            val today = Calendar.getInstance().apply { timeInMillis = now }
            val diff = dayOfEpoch(target) - dayOfEpoch(today)
            return when (diff) {
                0L -> "今日"
                1L -> "明日"
                2L -> "明後日"
                else -> String.format(Locale.JAPAN, "%d/%d", target.get(Calendar.MONTH) + 1, target.get(Calendar.DAY_OF_MONTH))
            }
        }

        private fun dayOfEpoch(c: Calendar): Long {
            val z = c.clone() as Calendar
            z.set(Calendar.HOUR_OF_DAY, 0)
            z.set(Calendar.MINUTE, 0)
            z.set(Calendar.SECOND, 0)
            z.set(Calendar.MILLISECOND, 0)
            return z.timeInMillis / 86_400_000L
        }

        private const val ACTION_REFRESH_AT_BOUNDARY =
            "com.galaxyalarm.widget.action.REFRESH_AT_ALARM_BOUNDARY"
        private const val BOUNDARY_REFRESH_REQUEST_CODE = 810_001
        private const val CHANGE_SETTLE_MS = 150L
        private const val RETRY_DELAY_MS = 60_000L
        private const val TAG = "NextAlarmWidget"
    }
}

private data class WidgetAlarm(
    val alarmId: Long,
    val time: Long,
    val displayName: String,
    val clock: String,
)

/** 1x1 のコンパクト版「次のアラーム」ウィジェット(⏰+時刻のみ)。 */
class NextAlarmSmallWidgetProvider : NextAlarmProviderBase()

/** Galaxyのロック画面用 1x1（アイコン+時刻）。 */
class NextAlarmLockTinyWidgetProvider : NextAlarmProviderBase()

/** Galaxyのロック画面用 2x1（時刻+日付とグループ名）。 */
class NextAlarmLockWideWidgetProvider : NextAlarmProviderBase()
