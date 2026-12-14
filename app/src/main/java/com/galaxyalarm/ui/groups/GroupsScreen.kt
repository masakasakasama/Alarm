package com.galaxyalarm.ui.groups

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galaxyalarm.R
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.ui.GroupRow
import com.galaxyalarm.ui.MainViewModel
import com.galaxyalarm.ui.TimeFormat
import com.galaxyalarm.ui.components.PillLevel
import com.galaxyalarm.ui.components.SectionCard
import com.galaxyalarm.ui.components.StatusPill
import com.galaxyalarm.ui.theme.AccentDim
import com.galaxyalarm.ui.theme.AmColor
import com.galaxyalarm.ui.theme.Danger
import com.galaxyalarm.ui.theme.Instrument
import com.galaxyalarm.ui.theme.OnSurfaceDim
import com.galaxyalarm.ui.theme.ReservationState
import com.galaxyalarm.ui.theme.reservationState
import com.galaxyalarm.ui.theme.alarmSwitchColors

@Composable
fun GroupsScreen(vm: MainViewModel, onOpenGroup: (Long) -> Unit) {
    val rows by vm.groupRows.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<AlarmGroup?>(null) }
    var deleteTarget by remember { mutableStateOf<AlarmGroup?>(null) }

    LazyColumn(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("グループ", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    if (rows.isNotEmpty()) {
                        Text(
                            "${rows.count { it.isOn }} グループが有効  ·  全 ${rows.size} 件",
                            color = OnSurfaceDim, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                TextButton(
                    onClick = { showAdd = true },
                    colors = ButtonDefaults.textButtonColors(containerColor = AccentDim, contentColor = AmColor),
                ) { Text("+ 追加", fontWeight = FontWeight.Bold) }
            }
        }
        itemsIndexed(rows, key = { _, row -> row.group.id }) { index, row ->
            GroupCard(
                row = row,
                onOpen = { onOpenGroup(row.group.id) },
                onToggle = { vm.toggleGroup(row.group, it) },
                onRename = { renameTarget = row.group },
                onDelete = { deleteTarget = row.group },
                canMoveUp = index > 0,
                canMoveDown = index < rows.lastIndex,
                onMoveUp = { vm.moveGroup(row.group.id, true) },
                onMoveDown = { vm.moveGroup(row.group.id, false) }
            )
        }
        if (rows.isEmpty()) item {
            Text("グループはありません。必要なときだけ追加してください。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (showAdd) {
        NameDialog("グループを追加", "", onConfirm = { vm.addGroup(it); showAdd = false }, onDismiss = { showAdd = false })
    }
    renameTarget?.let { group ->
        NameDialog("グループ名を変更", group.name, onConfirm = { vm.renameGroup(group, it); renameTarget = null }, onDismiss = { renameTarget = null })
    }
    deleteTarget?.let { group ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("グループを削除") },
            text = { Text("「${group.name}」と中のアラームをすべて削除します。") },
            confirmButton = { TextButton(onClick = { vm.deleteGroup(group); deleteTarget = null }) { Text("削除", color = Danger) } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("キャンセル") } }
        )
    }
}

// Illustrations never affect group membership, scheduling, or how a name is stored.
@DrawableRes
private fun groupArt(name: String) = when {
    name.startsWith("ホテル") -> R.drawable.lumen_hotel
    name.startsWith("ロマ") || name.contains("電車") -> R.drawable.lumen_rail
    name.contains("在宅") -> R.drawable.lumen_home
    name.contains("出社") || name.contains("仕事") -> R.drawable.lumen_work
    name.contains("休日") || name.contains("週末") -> R.drawable.lumen_rest
    else -> R.drawable.lumen_folder
}

@Composable
private fun GroupCard(
    row: GroupRow,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val status = reservationState(row.isOn, row.nextTriggerAt)
    SectionCard(
        modifier = Modifier.fillMaxWidth(), onClick = onOpen,
        tint = Color.White, contentPadding = 0.dp,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Instrument(groupArt(row.group.name), Modifier.size(68.dp), monochrome = true)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(row.group.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "有効 ${row.enabledCount} / 全 ${row.totalCount} 件",
                        color = OnSurfaceDim, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Switch(
                    checked = row.isOn,
                    onCheckedChange = onToggle,
                    colors = alarmSwitchColors(),
                    modifier = Modifier.semantics { contentDescription = "${row.group.name}の切替" },
                )
            }
            HorizontalDivider(color = OnSurfaceDim.copy(alpha = .115f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                when (status) {
                    ReservationState.NEXT -> Text(
                        "次回 " + TimeFormat.nextTrigger(row.nextTriggerAt),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        color = status.color,
                    )
                    ReservationState.OFF, ReservationState.MISSING, ReservationState.GROUP_OFF -> {
                        StatusPill(status.label, if (status == ReservationState.OFF) PillLevel.OFF else PillLevel.WARN)
                        Spacer(Modifier.weight(1f))
                    }
                }
                IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                    Icon(Icons.Filled.ArrowUpward, contentDescription = "${row.group.name}を上へ移動")
                }
                IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                    Icon(Icons.Filled.ArrowDownward, contentDescription = "${row.group.name}を下へ移動")
                }
                TextButton(onClick = onRename) { Text("名前") }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "削除", tint = Danger) }
            }
        }
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("名前") }) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onConfirm(text.trim()) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}
