package com.galaxyalarm.ui.alarms

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.model.Weekdays
import com.galaxyalarm.ui.AlarmRow
import com.galaxyalarm.ui.TimeFormat
import com.galaxyalarm.ui.components.AlarmPeriodBadge
import com.galaxyalarm.ui.components.PillLevel
import com.galaxyalarm.ui.components.StatusPill
import com.galaxyalarm.ui.theme.AccentDim
import com.galaxyalarm.ui.theme.AmColor
import com.galaxyalarm.ui.theme.Next
import com.galaxyalarm.ui.theme.Off
import com.galaxyalarm.ui.theme.OnSurfaceDim
import com.galaxyalarm.ui.theme.ReservationState
import com.galaxyalarm.ui.theme.reservationState
import com.galaxyalarm.ui.theme.alarmSwitchColors
import com.galaxyalarm.ui.theme.enamel

@Composable
fun AlarmListLayout(
    header: @Composable () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        header()
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp)
                .testTag("alarm_scroll_content"),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
            content = content,
        )
    }
}

/** Display every alarm under its hour without changing its group or enabled state. */
internal fun LazyListScope.alarmHourSections(
    rows: List<AlarmRow>,
    rowContent: @Composable (AlarmRow) -> Unit,
) {
    rows.groupBy { it.alarm.hour }.toSortedMap().forEach { (hour, hourRows) ->
        item(key = "hour_$hour") {
            Text(
                text = "${hour}時台",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        items(hourRows.sortedWith(compareBy<AlarmRow> { it.alarm.minute }.thenBy { it.alarm.id }),
            key = { it.alarm.id }) { row -> rowContent(row) }
    }
}

@Composable
fun AlarmListHeader(
    title: String,
    subtitle: String?,
    allEnabled: Boolean,
    showEnableSwitch: Boolean,
    onToggleAll: (Boolean) -> Unit,
    onAddAlarm: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("alarm_fixed_header"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showEnableSwitch) {
                Text("全件", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Switch(
                    checked = allEnabled,
                    colors = alarmSwitchColors(),
                    onCheckedChange = onToggleAll,
                )
            }
            TextButton(
                onClick = onAddAlarm,
                colors = ButtonDefaults.textButtonColors(containerColor = AccentDim, contentColor = AmColor),
            ) { Text("+ 追加", fontWeight = FontWeight.Bold) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AlarmCard(row: AlarmRow, onToggle: (Boolean) -> Unit, onClick: () -> Unit, onLongClick: () -> Unit) {
    val status = reservationState(row.alarm.enabled, row.nextTriggerAt, row.groupEnabled)
    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            Modifier.fillMaxWidth().enamel(18.dp, Color.White).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val label = row.alarm.label.trim()
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        TimeFormat.hourMinuteOnly(row.alarm.hour, row.alarm.minute),
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (status == ReservationState.OFF) Off else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.alignByBaseline(),
                    )
                    AlarmPeriodBadge(row.alarm.hour, Modifier.alignByBaseline())
                }
                Text(
                    if (label.isBlank()) Weekdays.label(row.alarm.weekdaysMask) else "$label ・ ${Weekdays.label(row.alarm.weekdaysMask)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (row.alarm.soundMode == SoundMode.SOUND) "音あり" else "音なし",
                    style = MaterialTheme.typography.labelSmall,
                    color = OnSurfaceDim,
                )
                when (status) {
                    ReservationState.NEXT -> Text(TimeFormat.nextTriggerDay(row.nextTriggerAt), color = Next, style = MaterialTheme.typography.labelMedium)
                    ReservationState.GROUP_OFF -> StatusPill(status.label, PillLevel.WARN)
                    ReservationState.MISSING -> StatusPill(status.label, PillLevel.WARN)
                    ReservationState.OFF -> StatusPill(status.label, PillLevel.OFF)
                }
                Switch(checked = row.alarm.enabled, onCheckedChange = onToggle, colors = alarmSwitchColors())
            }
        }
    }
}
