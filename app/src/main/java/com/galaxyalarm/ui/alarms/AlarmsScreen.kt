package com.galaxyalarm.ui.alarms

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.model.Weekdays
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.ui.AlarmRow
import com.galaxyalarm.ui.GroupRow
import com.galaxyalarm.ui.MainViewModel
import com.galaxyalarm.ui.TimeFormat
import com.galaxyalarm.ui.clock.NextAlarmCard
import com.galaxyalarm.ui.clock.RunningTimerCard
import com.galaxyalarm.ui.clock.UpcomingAlarmTile
import com.galaxyalarm.ui.components.ConfirmAlarmDeleteDialog
import com.galaxyalarm.ui.components.PillLevel
import com.galaxyalarm.ui.components.SectionCard
import com.galaxyalarm.ui.components.StatusPill
import com.galaxyalarm.ui.theme.AccentDim
import com.galaxyalarm.ui.theme.AmColor
import com.galaxyalarm.ui.theme.Danger
import com.galaxyalarm.ui.theme.Ink
import com.galaxyalarm.ui.theme.Next
import com.galaxyalarm.ui.theme.Off
import com.galaxyalarm.ui.theme.Ok
import com.galaxyalarm.ui.theme.OnSurfaceDim
import com.galaxyalarm.ui.theme.PmColor
import com.galaxyalarm.ui.theme.Warn
import com.galaxyalarm.ui.theme.alarmSwitchColors
import com.galaxyalarm.ui.theme.enamel

// グループの色分け。既存のアクセント（青/緑/黄/赤）と重ならない色を使う。
private val HotelDepartureColor = Color(0xFFC6B0FF) // ホテルから出る: 紫
private val HomeDepartureColor = Color(0xFFFFB886)  // 家から出る（ロマ）: オレンジ
private val AtHomeColor = Color(0xFFF6A9D7)         // 在宅: ピンク

/** グループ名から色を決める。該当なし（音無しなど）は null で従来どおり。 */
internal fun groupAccentColor(name: String): Color? = when {
    name.startsWith("ホテル") -> HotelDepartureColor
    name.startsWith("ロマ") -> HomeDepartureColor
    name.contains("在宅") -> AtHomeColor
    else -> null
}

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
        if (!showingGroup) {
            item(key = "next_alarm") {
                NextAlarmCard(upcoming.firstOrNull(), onAddAlarm, onEditAlarm)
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
private fun AlarmCard(row: AlarmRow, onToggle: (Boolean) -> Unit, onClick: () -> Unit, onLongClick: () -> Unit) {
    // A snoozed one-shot can legitimately have a reservation with its switch off.
    // The time reflects that reservation; the switch still reflects only enabled.
    val stateTint = when {
        row.nextTriggerAt != null -> if (row.alarm.enabled) Ok else Next
        !row.alarm.enabled -> Off
        !row.groupEnabled -> Warn
        else -> Danger
    }
    val surface = MaterialTheme.colorScheme.surface
    val panel by animateColorAsState(
        targetValue = stateTint.copy(alpha = .045f).compositeOver(surface),
        animationSpec = tween(210),
        label = "Alarm state",
    )
    val scheduled = row.nextTriggerAt != null
    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = panel, contentColor = MaterialTheme.colorScheme.onSurface)
    ) {
        Row(
            Modifier.fillMaxWidth().enamel(18.dp, stateTint).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val isAm = row.alarm.hour < 12
            val label = row.alarm.label.trim()
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        TimeFormat.hourMinuteOnly(row.alarm.hour, row.alarm.minute),
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (scheduled) MaterialTheme.colorScheme.onSurface else stateTint
                    )
                    Text(
                        if (isAm) " AM" else " PM",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (!scheduled) Off else if (isAm) AmColor else PmColor
                    )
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
                SoundModePill(row.alarm.soundMode, scheduled)
                when {
                    row.nextTriggerAt != null -> Text(TimeFormat.nextTriggerDay(row.nextTriggerAt), color = Next, style = MaterialTheme.typography.labelMedium)
                    row.alarm.enabled && !row.groupEnabled -> StatusPill("G-OFF", PillLevel.WARN)
                    row.alarm.enabled -> StatusPill("未予約", PillLevel.DANGER)
                    else -> StatusPill("OFF", PillLevel.OFF)
                }
                Switch(checked = row.alarm.enabled, onCheckedChange = onToggle, colors = alarmSwitchColors(stateTint))
            }
        }
    }
}

@Composable
internal fun GroupStrip(
    rows: List<GroupRow>,
    onOpenGroup: (Long) -> Unit,
    onToggle: (com.galaxyalarm.data.entity.AlarmGroup, Boolean) -> Unit,
) {
    val sections = remember(rows) { homeGroupColumns(rows) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val room = maxWidth.value / LocalDensity.current.fontScale
        val columns = when {
            room < 215 -> 1
            room < 318 -> 2
            else -> 3
        }
        val primaryColumns = remember { HomeGroupColumn.entries.filterNot { it == HomeGroupColumn.OTHER } }

        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(
                "グループ",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )

            if (columns == 3 && primaryColumns.any { it in sections }) {
                // These are columns, not rows: fix the left-to-right category order and
                // stack every card in its own category, regardless of incoming list order.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    primaryColumns.forEach { category ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            sections[category]?.let { groups ->
                                HomeGroupHeading(category)
                                groups.forEach { row ->
                                    CompactGroupCard(row, onOpenGroup, onToggle, Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }

            // Large text gets wider cards. Keep other groups separate from the three dedicated columns.
            sections.forEach { (category, groups) ->
                if (columns < 3 || category == HomeGroupColumn.OTHER) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        HomeGroupHeading(category)
                        groups.chunked(columns).forEach { groupRow ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                groupRow.forEach { row ->
                                    CompactGroupCard(row, onOpenGroup, onToggle, Modifier.weight(1f))
                                }
                                repeat(columns - groupRow.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeGroupHeading(category: HomeGroupColumn) {
    Text(
        category.title,
        color = OnSurfaceDim,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.semantics { heading() }.padding(start = 3.dp),
    )
}

@Composable
private fun CompactGroupCard(
    row: GroupRow,
    onOpenGroup: (Long) -> Unit,
    onToggle: (com.galaxyalarm.data.entity.AlarmGroup, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (row.isOn) groupAccentColor(row.group.name) else Off
    val surface = MaterialTheme.colorScheme.surface
    Card(
        onClick = { onOpenGroup(row.group.id) },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = accent?.copy(alpha = .075f)?.compositeOver(surface) ?: surface,
        ),
        modifier = modifier,
    ) {
        Column(
            Modifier.enamel(14.dp, accent ?: Ok).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.group.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = accent ?: Color.Unspecified,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.requiredSize(30.dp).wrapContentSize(Alignment.Center)) {
                    Switch(
                        checked = row.isOn,
                        colors = alarmSwitchColors(),
                        onCheckedChange = { onToggle(row.group, it) },
                        modifier = Modifier.scale(0.5f).semantics {
                            contentDescription = "${row.group.name}の切替"
                        },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "${row.enabledCount}/${row.totalCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    TimeFormat.nextTrigger(row.nextTriggerAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (row.nextTriggerAt != null) Next else Off,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SoundModePill(mode: SoundMode, scheduled: Boolean) {
    when (mode) {
        SoundMode.SOUND -> StatusPill("音あり", if (scheduled) PillLevel.AUDIO else PillLevel.OFF)
        SoundMode.VIBRATE_ONLY -> StatusPill("音なし", PillLevel.OFF)
        SoundMode.SILENT -> StatusPill("音なし", PillLevel.OFF)
    }
}
