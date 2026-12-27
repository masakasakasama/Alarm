package com.galaxyalarm.ui.alarms

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.ui.AlarmRow
import com.galaxyalarm.ui.MainViewModel
import com.galaxyalarm.ui.TimeFormat
import com.galaxyalarm.ui.clock.HomeClockCard
import com.galaxyalarm.ui.clock.NextAlarmCard
import com.galaxyalarm.ui.clock.RunningTimerCard
import com.galaxyalarm.ui.clock.UpcomingAlarmTile
import com.galaxyalarm.ui.rememberCurrentTimeState
import com.galaxyalarm.ui.components.ConfirmAlarmDeleteDialog
import com.galaxyalarm.ui.components.SectionCard
import com.galaxyalarm.ui.theme.Ink
import com.galaxyalarm.ui.theme.OnSurfaceDim
import com.galaxyalarm.ui.theme.alarmSwitchColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmsScreen(
    vm: MainViewModel,
    onAddAlarm: () -> Unit,
    onEditAlarm: (Long) -> Unit,
    onDuplicateAlarm: (Long) -> Unit,
    onOpenGroup: (Long) -> Unit,
    groupId: Long? = null,
) {
    val allRows by vm.alarmRows.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val groupRows by vm.groupRows.collectAsStateWithLifecycle()
    val selectedGroup = groups.firstOrNull { it.id == groupId }
    val showingGroup = selectedGroup != null && groupId != null && groupId > 0L
    val rows = if (showingGroup) {
        allRows.filter { it.alarm.groupId == groupId }
    } else {
        allRows.filter { AlarmRepository.isDefaultGroupName(it.groupName) }
    }
    val groupedRows = if (showingGroup) emptyList() else groupRows.filter { it.totalCount > 0 }
    val upcoming = if (!showingGroup) {
        val scheduled by vm.upcomingAlarmRows.collectAsStateWithLifecycle()
        scheduled
    } else emptyList()
    var actionTarget by remember { mutableStateOf<AlarmRow?>(null) }
    var deleteTarget by remember { mutableStateOf<AlarmRow?>(null) }
    val allEnabled = rows.isNotEmpty() && rows.all { it.alarm.enabled }
    val homeClock = if (showingGroup) null else rememberCurrentTimeState()

    AlarmListLayout(
        header = {
            AlarmListHeader(
                title = selectedGroup?.name ?: "アラーム",
                subtitle = null,
                allEnabled = allEnabled,
                showEnableSwitch = showingGroup && rows.isNotEmpty(),
                onToggleAll = { vm.toggleAllAlarms(rows, it) },
                onAddAlarm = onAddAlarm,
            )
        },
    ) {
        // トップレベルでは時計やグループをアラーム一覧より先に表示する。
        if (homeClock != null) {
            item(key = "current_time") { HomeClockCard(homeClock) }
            item(key = "next_alarm") {
                NextAlarmCard(upcoming.firstOrNull(), homeClock, onAddAlarm, onEditAlarm)
            }
            if (upcoming.size > 1) {
                item(key = "upcoming_alarms") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "その後のアラーム",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(upcoming.drop(1), key = { it.alarm.id }) { row ->
                                UpcomingAlarmTile(row, onEditAlarm)
                            }
                        }
                    }
                }
            }
            if (groupedRows.isNotEmpty()) {
                item {
                    GroupStrip(
                        rows = groupedRows,
                        onOpenGroup = onOpenGroup,
                        onToggle = { group, enabled -> vm.toggleGroup(group, enabled) }
                    )
                }
            }
            item { RunningTimerCard() }
            if (rows.isNotEmpty()) {
                item(key = "ungrouped_controls") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("グループなし", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text("全件", style = MaterialTheme.typography.labelSmall, color = OnSurfaceDim)
                        Switch(
                            checked = allEnabled, colors = alarmSwitchColors(),
                            onCheckedChange = { vm.toggleAllAlarms(rows, it) },
                        )
                    }
                }
            }
        }

        alarmHourSections(rows) { row ->
            val dismissState = rememberSwipeToDismissBoxState(
                confirmValueChange = { value ->
                    if (value == SwipeToDismissBoxValue.EndToStart) {
                        deleteTarget = row
                        false
                    } else {
                        false
                    }
                }
            )
            SwipeToDismissBox(
                state = dismissState,
                enableDismissFromStartToEnd = false,
                backgroundContent = {
                    Box(
                        Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.error),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "削除", tint = Ink,
                            modifier = Modifier.padding(end = 20.dp))
                    }
                }
            ) {
                AlarmCard(row = row, onToggle = { vm.toggleAlarm(row.alarm, it) },
                    onClick = { onEditAlarm(row.alarm.id) }, onLongClick = { actionTarget = row })
            }
        }

        if (rows.isEmpty()) item {
            SectionCard(Modifier.fillMaxWidth()) {
                Text(
                    if (showingGroup) "このグループにアラームはありません" else "グループなしのアラームはありません",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    // 長押しメニュー: 複製 / 削除
    actionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text(TimeFormat.hourMinute12(target.alarm.hour, target.alarm.minute) + " のアラーム") },
            text = { Text("操作を選んでください。") },
            confirmButton = {
                TextButton(onClick = { onDuplicateAlarm(target.alarm.id); actionTarget = null }) { Text("複製") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.deleteAlarm(target.alarm); actionTarget = null }) {
                        Text("削除", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { actionTarget = null }) { Text("キャンセル") }
                }
            }
        )
    }

    deleteTarget?.let { target ->
        ConfirmAlarmDeleteDialog(
            alarm = target.alarm,
            onConfirm = {
                vm.deleteAlarm(target.alarm)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        )
    }
}
