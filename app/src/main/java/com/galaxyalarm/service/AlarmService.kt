package com.galaxyalarm.service

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.room.withTransaction
import com.galaxyalarm.AlarmApplication
import com.galaxyalarm.data.entity.AlarmEventLog
import com.galaxyalarm.data.model.EventResult
import com.galaxyalarm.data.model.OccurrenceStatus
import com.galaxyalarm.notify.NotificationHelper
import com.galaxyalarm.prefs.GlobalAlarmPrefs
import com.galaxyalarm.ring.ActiveAlarm
import com.galaxyalarm.ring.ActiveAlarms
import com.galaxyalarm.ring.AlarmDismissalStore
import com.galaxyalarm.ring.AlarmPlayer
import com.galaxyalarm.ring.AlarmStopController
import com.galaxyalarm.scheduler.AlarmIntents
import com.galaxyalarm.widget.NextAlarmWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 鳴動中の Foreground Service。スタックで複数同時鳴動を管理し、
 * 音/バイブ/通知/自動停止を制御する。停止命令はすべての鳴動より優先する。
 */
class AlarmService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val player by lazy { AlarmPlayer(this) }
    private val dismissalStore by lazy { AlarmDismissalStore(this) }
    private val globalPrefs by lazy { GlobalAlarmPrefs(this) }
    private val notifier by lazy { NotificationHelper(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val autoStopRunnables = mutableMapOf<Long, Runnable>()
    private val processingOccurrences = mutableSetOf<Long>()
    private val confirmedOutputOccurrences = mutableSetOf<Long>()
    /** 鳴動ごとの再生設定。上に重なった鳴動が止まった時の復帰に使う。メインスレッド専用。 */
    private val playbacks = mutableMapOf<Long, Playback>()
    @Volatile private var stopping = false
    private var wakeLock: PowerManager.WakeLock? = null

    private val container get() = (application as AlarmApplication).container

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val occurrenceId = intent?.getLongExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, -1) ?: -1
        val isBackupFire = intent?.getBooleanExtra(AlarmIntents.EXTRA_BACKUP_FIRE, false) == true
        val isRedelivery = flags and START_FLAG_REDELIVERY != 0
        if (intent?.action == AlarmIntents.ACTION_FIRE && isBlocked(occurrenceId)) {
            startForeground(NotificationHelper.FOREGROUND_ID, notifier.buildLoadingNotification())
            scope.launch { runCatching { container.scheduler.cancelBackup(occurrenceId) } }
            handler.post { finishIfIdle() }
            return START_NOT_STICKY
        }
        val outputConfirmed = synchronized(confirmedOutputOccurrences) {
            occurrenceId in confirmedOutputOccurrences
        }
        if (intent?.action == AlarmIntents.ACTION_FIRE && isBackupFire && outputConfirmed) {
            scope.launch { container.scheduler.cancelBackup(occurrenceId) }
            // A backup is another start command: NOT_STICKY here would replace the
            // primary's recovery policy while the alarm is still ringing.
            return START_REDELIVER_INTENT
        }
        // startForegroundService の 5 秒制約を満たすため、どのアクションでも即時に前面化。
        startForeground(NotificationHelper.FOREGROUND_ID, notifier.buildLoadingNotification())
        when (intent?.action) {
            AlarmIntents.ACTION_FIRE -> handleFire(occurrenceId, isBackupFire, isRedelivery)
            AlarmIntents.ACTION_STOP -> handleStop(intent.getLongExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, -1))
            AlarmIntents.ACTION_SNOOZE -> handleSnooze(intent.getLongExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, -1))
            AlarmIntents.ACTION_STOP_ALL -> handleStopAll()
            AlarmIntents.ACTION_TIMER_FIRE -> handleTimerFire(
                intent.getIntExtra(AlarmIntents.EXTRA_TIMER_ID, -1),
                intent.getBooleanExtra(AlarmIntents.EXTRA_TIMER_SOUND, true)
            )
            AlarmIntents.ACTION_TEST_FIRE -> handleTestFire()
            else -> {}
        }
        return if (intent?.action == AlarmIntents.ACTION_FIRE) START_REDELIVER_INTENT else START_NOT_STICKY
    }

    private fun acquireWakeLock() {
        val lock = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "galaxyalarm:ring")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        // Alarms allow up to 60 minutes. Renew for overlapping alarms rather than
        // letting an older 10-minute lease expire while a newer alarm is ringing.
        lock.acquire(61 * 60_000L)
    }

    private fun handleFire(occurrenceId: Long, isBackupFire: Boolean, isRedelivery: Boolean) {
        if (occurrenceId < 0 || isBlocked(occurrenceId)) return
        synchronized(processingOccurrences) {
            if (!processingOccurrences.add(occurrenceId)) return
        }
        acquireWakeLock()
        scope.launch {
            var ringingStarted = false
            try {
                if (isBlocked(occurrenceId)) return@launch
                val occ = container.db.occurrenceDao().getById(occurrenceId) ?: return@launch
                if (isBlocked(occurrenceId)) return@launch
                val recoveringInterruptedFire =
                    (isBackupFire || isRedelivery) &&
                        occ.status == OccurrenceStatus.FIRED &&
                        !ActiveAlarms.contains(occ.id)
                if (occ.status != OccurrenceStatus.SCHEDULED && !recoveringInterruptedFire) return@launch
                val (alarm, group) = container.db.withTransaction {
                    val alarm = container.db.alarmDao().getById(occ.alarmId) ?: return@withTransaction null
                    val group = container.db.groupDao().getById(alarm.groupId) ?: return@withTransaction null
                    alarm to group
                } ?: return@launch
                val isOneShotRecovery = recoveringInterruptedFire &&
                    !com.galaxyalarm.data.model.Weekdays.isRepeating(alarm.weekdaysMask)
                val isScheduledSnooze = occ.snoozeCount > 0
                if ((!alarm.enabled && !isOneShotRecovery && !isScheduledSnooze) || !group.enabled) return@launch
                val h12 = (alarm.hour % 12).let { if (it == 0) 12 else it }
                val ampm = if (alarm.hour < 12) "AM" else "PM"
                val timeText = String.format(Locale.JAPAN, "%d:%02d %s", h12, alarm.minute, ampm)

                val outputResult = CompletableDeferred<Boolean>()
                val outputRequested = withContext(Dispatchers.Main.immediate) {
                    if (isBlocked(occ.id)) {
                        false
                    } else {
                        ActiveAlarms.push(ActiveAlarm(occ.id, alarm.id, alarm.label, timeText))
                        startForeground(
                            NotificationHelper.FOREGROUND_ID,
                            notifier.buildAlarmNotification(occ.id, alarm.id, alarm.label, timeText)
                        )
                        play(
                            occ.id,
                            playbackOf(alarm),
                            onOutputStarted = { outputResult.complete(true) },
                            onOutputFailed = { outputResult.complete(false) },
                        )
                        if (shouldLaunchFullScreen()) launchRingActivity(occ.id, alarm.id)
                        scheduleAutoStop(occ.id, alarm.autoStopMinutes)
                        true
                    }
                }
                if (!outputRequested) return@launch

                val outputStarted = withTimeoutOrNull(OUTPUT_START_TIMEOUT_MS) {
                    outputResult.await()
                } == true
                if (isBlocked(occ.id)) {
                    withContext(Dispatchers.Main.immediate) { stopOne(occ.id) }
                    runCatching { container.scheduler.cancelBackup(occ.id) }
                    return@launch
                }
                if (!outputStarted) {
                    Log.e(TAG, "no alarm output started for occurrence $occurrenceId")
                    withContext(Dispatchers.Main.immediate) {
                        stopOne(occ.id)
                    }
                    if (isBackupFire) {
                        val failedAt = System.currentTimeMillis()
                        container.db.occurrenceDao().setStatus(occ.id, OccurrenceStatus.FAILED, failedAt)
                        runCatching {
                            container.repository.log(
                                AlarmEventLog(
                                    alarmId = alarm.id,
                                    groupId = alarm.groupId,
                                    scheduledAtMillis = occ.triggerAtMillis,
                                    firedAtMillis = failedAt,
                                    delayMs = failedAt - occ.triggerAtMillis,
                                    result = EventResult.MISSED,
                                    message = "音とバイブの開始に失敗"
                                )
                            )
                        }
                    }
                    return@launch
                }
                synchronized(confirmedOutputOccurrences) {
                    confirmedOutputOccurrences.add(occ.id)
                }
                ringingStarted = true

                val now = System.currentTimeMillis()
                container.db.occurrenceDao().setStatus(occ.id, OccurrenceStatus.FIRED, now)
                if (com.galaxyalarm.data.model.Weekdays.isRepeating(alarm.weekdaysMask)) {
                    container.scheduler.replaceAlarm(alarm)
                } else {
                    // 単発は発火後にUI上OFFにするが、ここで alarm 単位の全予約を消さない。
                    // ユーザーが直後にスヌーズした場合、その新規予約まで競合して消すのを防ぐ。
                    container.db.alarmDao().setEnabled(alarm.id, false, now)
                }
                if (isBackupFire) container.scheduler.cancelBackup(occ.id)
                NextAlarmWidgetProvider.refresh(this@AlarmService)
                runCatching {
                    container.repository.log(
                        AlarmEventLog(
                            alarmId = alarm.id, groupId = alarm.groupId,
                            scheduledAtMillis = occ.triggerAtMillis, firedAtMillis = now,
                            delayMs = now - occ.triggerAtMillis,
                            result = EventResult.FIRED,
                            message = "発火 ${alarm.label}"
                        )
                    )
                }.onFailure { Log.e(TAG, "failed to write fire log", it) }
            } catch (error: Exception) {
                Log.e(TAG, "alarm fire failed for occurrence $occurrenceId", error)
                if (isBackupFire && !ringingStarted && !isBlocked(occurrenceId)) {
                    withContext(Dispatchers.Main.immediate) {
                        val emergency = ActiveAlarm(occurrenceId, -1L, "アラーム", "")
                        ActiveAlarms.push(emergency)
                        startForeground(
                            NotificationHelper.FOREGROUND_ID,
                            notifier.buildAlarmNotification(occurrenceId, -1L, emergency.label, emergency.timeText)
                        )
                        play(
                            occurrenceId,
                            Playback(
                                com.galaxyalarm.data.model.SoundMode.VIBRATE_ONLY,
                                null,
                                true,
                                com.galaxyalarm.data.model.VibrationPattern.LONG,
                            ),
                        )
                        if (shouldLaunchFullScreen()) launchRingActivity(occurrenceId, -1L)
                        scheduleAutoStop(occurrenceId, 1)
                        ringingStarted = true
                    }
                }
            } finally {
                synchronized(processingOccurrences) { processingOccurrences.remove(occurrenceId) }
                if (!ringingStarted) handler.post { finishIfIdle() }
            }
        }
    }

    private fun finishIfIdle() {
        if (ActiveAlarms.top() == null) finishService()
    }

    private fun logPlaybackRecovery(occurrenceId: Long) {
        val screen = if (getSystemService(PowerManager::class.java).isInteractive) "画面ON" else "画面OFF"
        scope.launch {
            runCatching {
                val occ = container.db.occurrenceDao().getById(occurrenceId)
                container.repository.log(
                    AlarmEventLog(
                        alarmId = occ?.alarmId, groupId = occ?.groupId,
                        scheduledAtMillis = occ?.triggerAtMillis,
                        firedAtMillis = System.currentTimeMillis(), delayMs = null,
                        result = EventResult.FIRED,
                        message = "音の一時停止を検知して再開 ($screen)",
                    )
                )
            }.onFailure { Log.e(TAG, "failed to log playback recovery", it) }
        }
    }

    /** タイマー発火: DBアラームに依存せず鳴らす。音なし設定ならバイブのみで鳴らす。 */
    private fun handleTimerFire(timerId: Int, soundOn: Boolean) {
        if (timerId < 0) return
        com.galaxyalarm.timer.TimerController.onFired(this, timerId)
        val mode = if (soundOn) com.galaxyalarm.data.model.SoundMode.SOUND
        else com.galaxyalarm.data.model.SoundMode.VIBRATE_ONLY
        ringTransient(
            id = com.galaxyalarm.timer.TimerController.occurrenceId(timerId),
            label = "タイマー",
            timeText = "タイマー終了",
            soundMode = mode,
            fadeInSeconds = globalPrefs.fadeInSeconds,
            fadeInStartVolume = globalPrefs.fadeInStartVolume,
        )
    }

    /** テスト鳴動: 信頼性チェックから即時に鳴らして経路(音/全画面/通知)を確認する。 */
    private fun handleTestFire() {
        ringTransient(TEST_OCCURRENCE_ID, "テスト鳴動", "テスト鳴動", com.galaxyalarm.data.model.SoundMode.SOUND)
    }

    /** DBに依存しない一時的な鳴動(タイマー/テスト共通)。 */
    private fun ringTransient(
        id: Long,
        label: String,
        timeText: String,
        soundMode: com.galaxyalarm.data.model.SoundMode,
        fadeInSeconds: Int = 0,
        fadeInStartVolume: Int = GlobalAlarmPrefs.DEFAULT_FADE_IN_START_VOLUME,
    ) {
        if (stopping || dismissalStore.isDismissed(id)) return
        acquireWakeLock()
        handler.post {
            if (stopping || dismissalStore.isDismissed(id)) return@post
            ActiveAlarms.push(ActiveAlarm(id, -1L, label, timeText))
            startForeground(
                NotificationHelper.FOREGROUND_ID,
                notifier.buildAlarmNotification(id, -1L, label, timeText)
            )
            play(
                id,
                Playback(
                    soundMode,
                    null,
                    true,
                    com.galaxyalarm.data.model.VibrationPattern.SHORT,
                    fadeInSeconds,
                    fadeInStartVolume,
                ),
            )
            if (shouldLaunchFullScreen()) launchRingActivity(id, -1L)
            scheduleAutoStop(id, 5)
        }
        scope.launch {
            container.repository.log(
                AlarmEventLog(
                    alarmId = null, groupId = null,
                    scheduledAtMillis = null, firedAtMillis = System.currentTimeMillis(), delayMs = null,
                    result = EventResult.FIRED, message = label
                )
            )
        }
    }

    /** 画面OFFまたはロック中なら全画面で起こす。使用中はヘッドアップ通知に任せる。 */
    private fun shouldLaunchFullScreen(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        return !pm.isInteractive || km.isKeyguardLocked
    }

    private fun launchRingActivity(occurrenceId: Long, alarmId: Long) {
        val i = Intent(this, com.galaxyalarm.ring.AlarmRingActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, occurrenceId)
            putExtra(AlarmIntents.EXTRA_ALARM_ID, alarmId)
        }
        try { startActivity(i) } catch (e: Exception) { Log.e(TAG, "ring activity", e) }
    }

    private fun scheduleAutoStop(occurrenceId: Long, minutes: Int) {
        val r = Runnable {
            scope.launch {
                val occ = container.db.occurrenceDao().getById(occurrenceId)
                container.repository.log(
                    AlarmEventLog(
                        alarmId = occ?.alarmId, groupId = occ?.groupId,
                        scheduledAtMillis = occ?.triggerAtMillis, firedAtMillis = null, delayMs = null,
                        result = EventResult.MISSED,
                        message = "自動停止(${minutes}分超過)"
                    )
                )
            }
            stopOne(occurrenceId)
        }
        autoStopRunnables[occurrenceId] = r
        handler.postDelayed(r, minutes.coerceAtLeast(1) * 60_000L)
    }

    private fun handleStop(occurrenceId: Long) {
        AlarmStopController.stopAllNow(this, occurrenceId)
    }

    private fun handleSnooze(occurrenceId: Long) {
        scope.launch {
            val occ = container.db.occurrenceDao().getById(occurrenceId) ?: return@launch
            val alarm = container.db.alarmDao().getById(occ.alarmId) ?: return@launch

            // スヌーズ不能時は従来どおり停止扱い。予約を試みたのに失敗した場合だけは、
            // 「止まったのに次が鳴らない」を防ぐため現在の鳴動を絶対に止めない。
            if (!alarm.snoozeEnabled || occ.snoozeCount >= alarm.maxSnoozeCount) {
                withContext(Dispatchers.Main.immediate) { stopOne(occurrenceId) }
                return@launch
            }

            val next = System.currentTimeMillis() + alarm.snoozeMinutes * 60_000L
            val previousSnoozes = container.db.occurrenceDao()
                .getScheduledForAlarm(alarm.id)
                .filter { it.snoozeCount > 0 }

            val scheduled = try {
                container.scheduler.scheduleOccurrence(
                    alarm.id,
                    alarm.groupId,
                    next,
                    occ.snoozeCount + 1,
                )
            } catch (error: Exception) {
                Log.e(TAG, "snooze scheduling failed", error)
                false
            }

            if (!scheduled) {
                runCatching {
                    container.repository.log(
                        AlarmEventLog(
                            alarmId = alarm.id,
                            groupId = alarm.groupId,
                            scheduledAtMillis = next,
                            firedAtMillis = null,
                            delayMs = null,
                            result = EventResult.FAILED_TO_SCHEDULE,
                            message = "スヌーズ予約失敗。鳴動を継続"
                        )
                    )
                }
                notifier.showReliabilityWarning(
                    title = "スヌーズを設定できませんでした",
                    message = "現在のアラームは停止せず鳴らし続けています。権限を確認して再度スヌーズしてください。"
                )
                return@launch
            }

            // 新しいスヌーズの予約成功を確認してから、旧スヌーズと現在発火分の予備予約を消す。
            previousSnoozes.forEach { old ->
                runCatching { container.scheduler.cancelOccurrence(old) }
                    .onFailure { Log.e(TAG, "failed to cancel old snooze ${old.id}", it) }
            }
            runCatching { container.scheduler.cancelBackup(occurrenceId) }
                .onFailure { Log.e(TAG, "failed to cancel fired occurrence backup $occurrenceId", it) }

            NextAlarmWidgetProvider.refresh(this@AlarmService)
            runCatching {
                container.repository.log(
                    AlarmEventLog(
                        alarmId = alarm.id,
                        groupId = alarm.groupId,
                        scheduledAtMillis = next,
                        firedAtMillis = null,
                        delayMs = null,
                        result = EventResult.SNOOZED,
                        message = "スヌーズ${occ.snoozeCount + 1}回目 (+${alarm.snoozeMinutes}分)"
                    )
                )
            }
            withContext(Dispatchers.Main.immediate) { stopOne(occurrenceId) }
        }
    }

    /** 1件だけ止める。他は鳴動継続。空になったらサービス終了。 */
    private fun stopOne(occurrenceId: Long) {
        handler.post {
            autoStopRunnables.remove(occurrenceId)?.let { handler.removeCallbacks(it) }
            synchronized(confirmedOutputOccurrences) {
                confirmedOutputOccurrences.remove(occurrenceId)
            }
            playbacks.remove(occurrenceId)
            ActiveAlarms.remove(occurrenceId)
            val top = ActiveAlarms.top()
            if (top == null) {
                finishService()
                return@post
            }
            // 残った鳴動の音/バイブへ切り替え。タイマー・テストはDBに無いので、開始時の設定で復帰する。
            val saved = playbacks[top.occurrenceId]
            if (saved != null) {
                resume(top, saved)
                return@post
            }
            // 設定を記録していない鳴動(画面側で復元した表示など)だけDBを引く。
            // 見つからなくても、まだ止められていない鳴動を無音にはしない。
            scope.launch {
                val alarm = runCatching { container.db.alarmDao().getById(top.alarmId) }.getOrNull()
                handler.post {
                    if (ActiveAlarms.top()?.occurrenceId == top.occurrenceId) {
                        resume(top, alarm?.let(::playbackOf) ?: Playback())
                    }
                }
            }
        }
    }

    private fun resume(active: ActiveAlarm, playback: Playback) {
        if (stopping || dismissalStore.isDismissed(active.occurrenceId)) return
        play(active.occurrenceId, playback)
        startForeground(
            NotificationHelper.FOREGROUND_ID,
            notifier.buildAlarmNotification(active.occurrenceId, active.alarmId, active.label, active.timeText)
        )
    }

    /** 今の音を止めて切り替える。設定は、後で上の鳴動が止まった時に戻せるよう記録する。 */
    private fun play(
        occurrenceId: Long,
        playback: Playback,
        onOutputStarted: () -> Unit = {},
        onOutputFailed: () -> Unit = {},
    ) {
        playbacks[occurrenceId] = playback
        player.stop()
        player.start(
            playback.soundMode,
            playback.ringtoneUri,
            playback.vibrationEnabled,
            playback.vibrationPattern,
            playback.fadeInSeconds,
            playback.fadeInStartVolume,
            onOutputStarted = onOutputStarted,
            onOutputFailed = onOutputFailed,
            onPlaybackRecovered = { logPlaybackRecovery(occurrenceId) },
        )
    }

    private fun playbackOf(alarm: com.galaxyalarm.data.entity.AlarmItem) = Playback(
        alarm.soundMode,
        alarm.ringtoneUri,
        alarm.vibrationEnabled,
        alarm.vibrationPattern,
        globalPrefs.fadeInSeconds,
        globalPrefs.fadeInStartVolume,
    )

    private data class Playback(
        val soundMode: com.galaxyalarm.data.model.SoundMode = com.galaxyalarm.data.model.SoundMode.SOUND,
        val ringtoneUri: String? = null,
        val vibrationEnabled: Boolean = true,
        val vibrationPattern: com.galaxyalarm.data.model.VibrationPattern =
            com.galaxyalarm.data.model.VibrationPattern.LONG,
        val fadeInSeconds: Int = 0,
        val fadeInStartVolume: Int = GlobalAlarmPrefs.DEFAULT_FADE_IN_START_VOLUME,
    )

    private fun handleStopAll() {
        AlarmStopController.stopAllNow(this)
    }

    private fun finishService() {
        stopping = true
        player.stop()
        getSystemService(NotificationManager::class.java).cancel(NotificationHelper.FOREGROUND_ID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION") stopForeground(true)
        }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        super.onDestroy()
        autoStopRunnables.values.forEach { handler.removeCallbacks(it) }
        autoStopRunnables.clear()
        playbacks.clear()
        synchronized(confirmedOutputOccurrences) { confirmedOutputOccurrences.clear() }
        ActiveAlarms.clear()
        player.stop()
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    private fun isBlocked(occurrenceId: Long): Boolean =
        stopping || dismissalStore.isDismissed(occurrenceId)

    companion object {
        private const val TAG = "AlarmService"
        private const val TEST_OCCURRENCE_ID = -2000L
        private const val OUTPUT_START_TIMEOUT_MS = 8_000L
        private val timeFmt = SimpleDateFormat("HH:mm", Locale.JAPAN)
        fun fmt(t: Long) = timeFmt.format(Date(t))
    }
}
