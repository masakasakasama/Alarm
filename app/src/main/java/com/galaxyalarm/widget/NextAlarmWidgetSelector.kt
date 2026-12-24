package com.galaxyalarm.widget

import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.entity.ScheduledOccurrence
import com.galaxyalarm.data.model.OccurrenceStatus
import java.util.Calendar
import java.util.TimeZone

internal data class WidgetAlarmCandidate(
    val alarm: AlarmItem,
    val groupName: String,
    val triggerAtMillis: Long,
)

internal fun selectNextWidgetAlarm(
    alarms: List<AlarmItem>,
    groups: List<AlarmGroup>,
    occurrences: List<ScheduledOccurrence>,
    now: Long,
    isReserved: (ScheduledOccurrence) -> Boolean = { true },
): WidgetAlarmCandidate? {
    val alarmsById = alarms.associateBy { it.id }
    val groupsById = groups.associateBy { it.id }

    return occurrences.asSequence()
        .filter { occurrence ->
            occurrence.status == OccurrenceStatus.SCHEDULED &&
                occurrence.triggerAtMillis > now
        }
        // 同時刻の優先順はアプリ内の「次のアラーム」と同じ。
        .sortedWith(compareBy<ScheduledOccurrence> { it.triggerAtMillis }.thenBy { it.alarmId })
        .mapNotNull { occurrence ->
            val alarm = alarmsById[occurrence.alarmId] ?: return@mapNotNull null
            val group = groupsById[alarm.groupId] ?: return@mapNotNull null
            val canStillRing = alarm.enabled || occurrence.snoozeCount > 0
            if (!canStillRing || !group.enabled) return@mapNotNull null
            // OS側に予約が無いものは鳴らないので、アプリ内表示と同じく出さない。
            if (!isReserved(occurrence)) return@mapNotNull null

            WidgetAlarmCandidate(
                alarm = alarm,
                groupName = group.name,
                triggerAtMillis = occurrence.triggerAtMillis,
            )
        }
        .firstOrNull()
}

/** 次に表示を作り直す時刻。鳴動直後か、「明日」が「今日」に変わる日付の変わり目の早い方。 */
internal fun nextWidgetRefreshAt(
    triggerAtMillis: Long,
    now: Long,
    zone: TimeZone = TimeZone.getDefault(),
): Long {
    val midnight = Calendar.getInstance(zone).apply {
        timeInMillis = now
        add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    return maxOf(minOf(triggerAtMillis, midnight) + 1_000L, now + 250L)
}
