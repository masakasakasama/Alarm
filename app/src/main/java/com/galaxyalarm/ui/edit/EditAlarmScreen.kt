package com.galaxyalarm.ui.edit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.galaxyalarm.data.model.SILENT_GROUP_NAME
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.model.VibrationPattern
import com.galaxyalarm.data.model.Weekdays
import com.galaxyalarm.data.model.isSilentGroup
import com.galaxyalarm.data.repo.AlarmSaveResult
import com.galaxyalarm.ui.TimeFormat
import com.galaxyalarm.ui.components.AlarmPeriodBadge
import com.galaxyalarm.ui.components.ConfirmAlarmDeleteDialog
import com.galaxyalarm.ui.components.SectionCard
import com.galaxyalarm.ui.components.WheelTimePicker
import com.galaxyalarm.ui.theme.AmColor
import com.galaxyalarm.ui.theme.Chronograph
import com.galaxyalarm.ui.theme.InstrumentButton
import com.galaxyalarm.ui.theme.Ok
import com.galaxyalarm.ui.theme.PmColor
import com.galaxyalarm.ui.theme.alarmSwitchColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditAlarmScreen(
    alarmId: Long,
    groupId: Long = 0L,
    duplicate: Boolean = false,
    onDone: () -> Unit,
    onOpenExisting: (Long) -> Unit = {},
    vm: EditAlarmViewModel = viewModel(),
) {
    LaunchedEffect(alarmId, groupId, duplicate) { vm.load(alarmId, groupId, duplicate) }
    val draft by vm.draft.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val alarm = draft ?: return
    val isAm = alarm.hour < 12
    val selectedGroupName = groups.firstOrNull { it.id == alarm.groupId }?.name
    val silentGroup = isSilentGroup(selectedGroupName)
    val scope = rememberCoroutineScope()
    var showSilentGroupDialog by rememberSaveable { mutableStateOf(false) }
    var selectingSilentGroup by remember { mutableStateOf(false) }
    var silentGroupError by remember { mutableStateOf(false) }
    var showSoundGroupDialog by rememberSaveable { mutableStateOf(false) }

    var optionsExpanded by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember(alarm.id) { mutableStateOf(false) }
    var duplicateAlarmId by remember { mutableStateOf<Long?>(null) }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            if (alarmId > 0 && !duplicate) "アラームを編集" else "アラームを追加",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold
        )

        // ── 時間 ──
        Chronograph(progress = ((alarm.hour % 12) * 60 + alarm.minute) / 720f, accent = if (isAm) AmColor else PmColor) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        TimeFormat.hourMinuteOnly(alarm.hour, alarm.minute),
                        fontSize = 46.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.alignByBaseline(),
                    )
                    AlarmPeriodBadge(alarm.hour, Modifier.alignByBaseline())
                }
                Spacer(Modifier.height(8.dp))
                WheelTimePicker(hour24 = alarm.hour, minute = alarm.minute) { hour, minute ->
                    vm.update { it.copy(hour = hour, minute = minute) }
                }
            }
        }

        // ── 音モード ──
        SectionCard(Modifier.fillMaxWidth()) {
            Column {
                SoundModeSelector(
                    silent = silentGroup,
                    onSound = {
                        if (!silentGroup) {
                            vm.update { it.copy(soundMode = SoundMode.SOUND, vibrationEnabled = true) }
                        } else if (!vm.restoreSoundGroup()) {
                            showSoundGroupDialog = true
                        }
                    },
                    onSilent = {
                        if (!silentGroup) {
                            silentGroupError = false
                            showSilentGroupDialog = true
                        }
                    },
                )
                if (silentGroup && selectedGroupName != null) {
                    Text(
                        "グループ：$selectedGroupName",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // ── オプション (折りたたみ) ──
        SectionCard(Modifier.fillMaxWidth()) {
            Column {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { optionsExpanded = !optionsExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "オプション",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        if (optionsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                AnimatedVisibility(visible = optionsExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(top = 12.dp)) {

                        OutlinedTextField(
                            value = alarm.label,
                            onValueChange = { value -> vm.update { it.copy(label = value) } },
                            label = { Text("ラベル") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        HorizontalDivider()

                        Column {
                            Text("曜日 (${Weekdays.label(alarm.weekdaysMask)})", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Weekdays.LABELS.forEachIndexed { index, label ->
                                    FilterChip(
                                        selected = Weekdays.has(alarm.weekdaysMask, index),
                                        onClick = { vm.update { it.copy(weekdaysMask = Weekdays.toggle(it.weekdaysMask, index)) } },
                                        label = { Text(label) }
                                    )
                                }
                            }
                            Text("選択なしは一度きり", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                        }

                        HorizontalDivider()

                        var groupExpanded by remember { mutableStateOf(false) }
                        val currentGroup = selectedGroupName ?: "選択"
                        Column {
                            Text("グループ", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            ExposedDropdownMenuBox(expanded = groupExpanded, onExpandedChange = { groupExpanded = it }) {
                                TextField(
                                    value = currentGroup, onValueChange = {}, readOnly = true,
                                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = groupExpanded) },
                                    modifier = Modifier.menuAnchor().fillMaxWidth()
                                )
                                ExposedDropdownMenu(expanded = groupExpanded, onDismissRequest = { groupExpanded = false }) {
                                    groups.forEach { group ->
                                        DropdownMenuItem(text = { Text(group.name) }, onClick = {
                                            vm.update { it.copy(groupId = group.id) }; groupExpanded = false
                                        })
                                    }
                                }
                            }
                        }

                        HorizontalDivider()

                        val vibrationRequired = alarm.soundMode != SoundMode.SOUND
                        Column {
                            ToggleRow("バイブ", alarm.vibrationEnabled || vibrationRequired, enabled = !vibrationRequired) { checked ->
                                vm.update { it.copy(vibrationEnabled = checked) }
                            }
                            if (alarm.vibrationEnabled || vibrationRequired) {
                                Spacer(Modifier.height(6.dp))
                                var vibExpanded by remember { mutableStateOf(false) }
                                ExposedDropdownMenuBox(expanded = vibExpanded, onExpandedChange = { vibExpanded = it }) {
                                    TextField(
                                        value = patternLabel(alarm.vibrationPattern), onValueChange = {}, readOnly = true,
                                        label = { Text("バイブパターン") },
                                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = vibExpanded) },
                                        modifier = Modifier.menuAnchor().fillMaxWidth()
                                    )
                                    ExposedDropdownMenu(expanded = vibExpanded, onDismissRequest = { vibExpanded = false }) {
                                        VibrationPattern.entries.forEach { pattern ->
                                            DropdownMenuItem(text = { Text(patternLabel(pattern)) }, onClick = {
                                                vm.update { it.copy(vibrationPattern = pattern) }; vibExpanded = false
                                            })
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider()

                        Column {
                            ToggleRow("スヌーズ", alarm.snoozeEnabled) { vm.update { it.copy(snoozeEnabled = it.snoozeEnabled.not()) } }
                            if (alarm.snoozeEnabled) {
                                Spacer(Modifier.height(6.dp))
                                Stepper("間隔 (分)", alarm.snoozeMinutes, 1, 60) { v -> vm.update { it.copy(snoozeMinutes = v) } }
                                Stepper("最大回数", alarm.maxSnoozeCount, 0, 20) { v -> vm.update { it.copy(maxSnoozeCount = v) } }
                            }
                        }

                        HorizontalDivider()

                        Stepper("自動停止 (分)", alarm.autoStopMinutes, 1, 60) { v -> vm.update { it.copy(autoStopMinutes = v) } }
                    }
                }
            }
        }

        InstrumentButton(
            "保存",
            onClick = {
                vm.save { result ->
                    when {
                        result.duplicateOf != null -> duplicateAlarmId = result.duplicateOf
                        result.scheduled -> onDone()
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        if (alarmId > 0 && !duplicate) {
            OutlinedButton(
                onClick = { showDeleteConfirm = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) { Text("削除") }
        }
        OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("キャンセル") }
        Spacer(Modifier.height(24.dp))
    }

    if (showSoundGroupDialog) {
        val choices = groups.soundGroupChoices()
        AlertDialog(
            onDismissRequest = { showSoundGroupDialog = false },
            title = { Text("音ありにするグループ") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (choices.isEmpty()) Text("音ありのグループがありません。先にグループを作ってください。")
                    choices.forEach { group ->
                        TextButton(
                            onClick = {
                                vm.update { it.copy(groupId = group.id, vibrationEnabled = true) }
                                showSoundGroupDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(group.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showSoundGroupDialog = false }) { Text("キャンセル") } },
        )
    }

    if (showSilentGroupDialog) {
        AlertDialog(
            onDismissRequest = { if (!selectingSilentGroup) showSilentGroupDialog = false },
            title = { Text("音なしに設定しますか？") },
            text = {
                Text(if (silentGroupError) {
                    "グループを選べませんでした。もう一度お試しください。"
                } else {
                    "「$SILENT_GROUP_NAME」グループに入れ、振動でお知らせします。"
                })
            },
            confirmButton = {
                TextButton(
                    enabled = !selectingSilentGroup,
                    onClick = {
                        selectingSilentGroup = true
                        scope.launch {
                            try {
                                vm.moveDraftToSilentGroup()
                                showSilentGroupDialog = false
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                silentGroupError = true
                            } finally {
                                selectingSilentGroup = false
                            }
                        }
                    },
                ) { Text("OK") }
            },
            dismissButton = {
                TextButton(enabled = !selectingSilentGroup, onClick = { showSilentGroupDialog = false }) {
                    Text("キャンセル")
                }
            },
        )
    }

    if (showDeleteConfirm) {
        ConfirmAlarmDeleteDialog(
            alarm = alarm,
            onConfirm = {
                showDeleteConfirm = false
                vm.delete(onDone)
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }

    duplicateAlarmId?.let { existingId ->
        AlertDialog(
            onDismissRequest = { duplicateAlarmId = null },
            title = { Text("同じ設定のアラームがあります") },
            text = { Text("重複を追加せず、既存のアラームを開きますか？") },
            confirmButton = {
                TextButton(onClick = {
                    duplicateAlarmId = null
                    onOpenExisting(existingId)
                }) { Text("既存を開く") }
            },
            dismissButton = {
                TextButton(onClick = { duplicateAlarmId = null }) { Text("編集に戻る") }
            },
        )
    }
}

@Composable
internal fun SoundModeSelector(
    silent: Boolean,
    onSound: () -> Unit,
    onSilent: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !silent, onClick = onSound, enabled = !silent, label = { Text("音あり") })
        FilterChip(selected = silent, onClick = onSilent, enabled = silent, label = { Text("音なし") })
    }
}

@Composable
private fun SoundChip(label: String, selected: Boolean, accentColor: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center) },
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        border = null,
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accentColor.copy(alpha = 0.14f),
            selectedLabelColor = accentColor,
        )
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, enabled = enabled, onCheckedChange = onChange, colors = alarmSwitchColors())
    }
}

@Composable
private fun Stepper(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { if (value > min) onChange(value - 1) }) { Text("-") }
        Text("$value", modifier = Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = { if (value < max) onChange(value + 1) }) { Text("+") }
    }
}

private fun patternLabel(pattern: VibrationPattern) = when (pattern) {
    VibrationPattern.SHORT -> "短い"
    VibrationPattern.LONG -> "長い"
    VibrationPattern.DOUBLE -> "ダブル"
    VibrationPattern.HEARTBEAT -> "ハートビート"
}
