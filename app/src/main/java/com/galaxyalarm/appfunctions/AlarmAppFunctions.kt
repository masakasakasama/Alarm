package com.galaxyalarm.appfunctions

import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.os.UserManager
import androidx.appfunctions.AppFunctionContext
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.service.AppFunction
import com.galaxyalarm.AlarmApplication
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.widget.NextAlarmWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AppFunctionSerializable
data class AlarmFunctionSummary(
    val alarmId: Long,
    val hour: Int,
    val minute: Int,
    val label: String,
    val enabled: Boolean,
    val weekdaysMask: Int,
)

@AppFunctionSerializable
data class AlarmFunctionPage(
    val status: String,
    val alarms: List<AlarmFunctionSummary>,
    val nextAfterId: Long,
)

@AppFunctionSerializable
data class AlarmFunctionAddResult(
    val status: String,
    val alarmId: Long,
    val existingAlarmId: Long,
)

@AppFunctionSerializable
data class AlarmFunctionDeleteRequest(
    val status: String,
    val confirmation: PendingIntent?,
)

private fun AlarmItem.summary() =
    AlarmFunctionSummary(id, hour, minute, label, enabled, weekdaysMask)

internal fun Context.canAccessAlarmFunctions(): Boolean =
    getSystemService(UserManager::class.java)?.isUserUnlocked == true &&
        getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false

internal object AlarmFunctionInput {
    const val PAGE_SIZE = 25
    const val MAX_LABEL_LENGTH = 80
    private const val CONFIRMATION_TIMEOUT_MS = 120_000L

    fun isAfterIdValid(afterId: Long) = afterId >= 0L
    fun isIdValid(alarmId: Long) = alarmId > 0L

    fun isOneTimeAlarmValid(hour: Int, minute: Int, label: String) =
        hour in 0..23 && minute in 0..59 &&
            label.length <= MAX_LABEL_LENGTH &&
            label.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }

    fun isConfirmationFresh(issuedAt: Long, now: Long) =
        issuedAt > 0L && now >= issuedAt && now - issuedAt <= CONFIRMATION_TIMEOUT_MS
}

internal fun AlarmApplication.refreshAfterAppFunctionMutation() {
    // The native scheduler/Room operation is authoritative. Refreshing the widget is best-effort.
    appScope.launch { runCatching { NextAlarmWidgetProvider.refresh(this@refreshAfterAppFunctionMutation) } }
}

/** Android AppFunctions, exposed by the platform-bound AndroidX service only. */
class AlarmAppFunctions {
    /**
     * Schedules a single, non-repeating Galaxy Alarm at the next occurrence of the given local time.
     * No alarm is created if the device cannot schedule it. Use only for an explicit add request.
     * @param hour Local hour in 24-hour format, from 0 to 23.
     * @param minute Local minute, from 0 to 59.
     * @param label Optional short alarm label; pass an empty string if none was requested.
     * @return A scheduling status and alarm ID, or the existing ID when the alarm is a duplicate.
     */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun addAlarm(context: AppFunctionContext, hour: Int, minute: Int, label: String): AlarmFunctionAddResult {
        if (!AlarmFunctionInput.isOneTimeAlarmValid(hour, minute, label)) {
            return AlarmFunctionAddResult("invalid_input", 0L, 0L)
        }
        val app = context.context.applicationContext as? AlarmApplication
            ?: return AlarmFunctionAddResult("unavailable", 0L, 0L)
        if (!app.canAccessAlarmFunctions()) return AlarmFunctionAddResult("device_locked", 0L, 0L)
        val repo = app.containerOrNull()?.repository ?: return AlarmFunctionAddResult("unavailable", 0L, 0L)
        currentCoroutineContext().ensureActive()
        return withContext(Dispatchers.IO + NonCancellable) {
            if (!app.canAccessAlarmFunctions()) return@withContext AlarmFunctionAddResult("device_locked", 0L, 0L)
            // Reuse the ungrouped entry already provisioned by the app; do not create or toggle a group.
            val group = repo.getGroups().firstOrNull { AlarmRepository.isDefaultGroupName(it.name) && it.enabled }
                ?: return@withContext AlarmFunctionAddResult("open_alarm_app_first", 0L, 0L)
            val result = repo.saveAlarmChecked(AlarmItem(groupId = group.id, hour = hour, minute = minute, label = label.trim()))
            when {
                result.duplicateOf != null -> AlarmFunctionAddResult("duplicate", 0L, result.duplicateOf)
                result.scheduled && result.alarmId > 0L -> {
                    app.refreshAfterAppFunctionMutation()
                    AlarmFunctionAddResult("scheduled", result.alarmId, 0L)
                }
                else -> AlarmFunctionAddResult("not_scheduled", 0L, 0L)
            }
        }
    }

    /**
     * Lists a bounded page of alarms on an unlocked device. It returns no account or backup data.
     * @param afterId Pass 0 for the first page, or the positive nextAfterId value returned by a previous page.
     * @return Up to 25 alarms; nextAfterId is 0 when the final page has been returned.
     */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun listAlarms(context: AppFunctionContext, afterId: Long): AlarmFunctionPage {
        if (!AlarmFunctionInput.isAfterIdValid(afterId)) return AlarmFunctionPage("invalid_input", emptyList(), 0L)
        val app = context.context.applicationContext as? AlarmApplication
            ?: return AlarmFunctionPage("unavailable", emptyList(), 0L)
        if (!app.canAccessAlarmFunctions()) return AlarmFunctionPage("device_locked", emptyList(), 0L)
        val repo = app.containerOrNull()?.repository ?: return AlarmFunctionPage("unavailable", emptyList(), 0L)
        val rows = repo.getAppFunctionAlarmPage(afterId, AlarmFunctionInput.PAGE_SIZE + 1)
        if (!app.canAccessAlarmFunctions()) return AlarmFunctionPage("device_locked", emptyList(), 0L)
        val page = rows.take(AlarmFunctionInput.PAGE_SIZE)
        return AlarmFunctionPage("ok", page.map { it.summary() }, if (rows.size > page.size) page.last().id else 0L)
    }

    /**
     * Requests removal of exactly one alarm by its list ID. This function never deletes an alarm.
     * Launch its one-shot confirmation PendingIntent as a visible activity; the user must review
     * and confirm in Galaxy Alarm. Do not claim deletion from confirmation_required alone.
     * @param alarmId The positive alarmId from listAlarms, chosen explicitly by the user.
     * @return confirmation_required with a PendingIntent, or a status explaining why no prompt is available.
     */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun deleteAlarm(context: AppFunctionContext, alarmId: Long): AlarmFunctionDeleteRequest {
        if (!AlarmFunctionInput.isIdValid(alarmId)) return AlarmFunctionDeleteRequest("invalid_input", null)
        val app = context.context.applicationContext as? AlarmApplication
            ?: return AlarmFunctionDeleteRequest("unavailable", null)
        if (!app.canAccessAlarmFunctions()) return AlarmFunctionDeleteRequest("device_locked", null)
        val repo = app.containerOrNull()?.repository ?: return AlarmFunctionDeleteRequest("unavailable", null)
        val alarm = repo.getAlarm(alarmId) ?: return AlarmFunctionDeleteRequest("not_found", null)
        if (!app.canAccessAlarmFunctions()) return AlarmFunctionDeleteRequest("device_locked", null)
        return AlarmFunctionDeleteRequest("confirmation_required", ConfirmAppFunctionDeleteActivity.confirmation(app, alarm))
    }
}
